using System.Data;
using System.Text.Json;
using System.Text.RegularExpressions;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Options;
using AstralRecordApi.Services;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Options;

namespace AstralRecordApi.Repositories;

public sealed class NetworkManagementRepository(
    ManagementDbContext managementDb, AstralRecordDbContext gameDb, TimeProvider clock,
    ServerBoostScope? boostScope = null, IOptions<WebAuthOptions>? webAuthOptions = null, OperationsScope? operations = null) : INetworkManagementRepository
{
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    public async Task<ManagedNetworkSettings?> GetSettingsAsync(bool includePlayers = false)
    {
        var row = await managementDb.NetworkSettings.AsNoTracking().SingleOrDefaultAsync(x => x.Id == 1);
        if (row is null) return null;
        var settings = Deserialize(row);
        if (includePlayers && (settings.AuthorityUsers is null || settings.AuthorityUsers.Count == 0))
        {
            var webAdmins = await managementDb.Players.AsNoTracking()
                .Where(x => x.WebAdmin)
                .Select(x => x.PlayerUuid)
                .OrderBy(x => x)
                .ToArrayAsync();
            if (webAdmins.Length > 0)
            {
                settings = Copy(settings, row.Revision, []);
                settings = new ManagedNetworkSettings
                {
                    Revision = settings.Revision, LobbyServerId = settings.LobbyServerId,
                    TransferCooldownSeconds = settings.TransferCooldownSeconds,
                    TabRefreshSeconds = settings.TabRefreshSeconds,
                    PresenceHeartbeatSeconds = settings.PresenceHeartbeatSeconds,
                    WhitelistUsers = settings.WhitelistUsers,
                    AuthorityUsers = webAdmins,
                    GameAdminUsers = settings.GameAdminUsers.Except(webAdmins).ToArray(),
                    BuilderUsers = settings.BuilderUsers.Except(webAdmins).ToArray(),
                    Channels = settings.Channels,
                };
            }
        }
        return Copy(settings, row.Revision, includePlayers ? await ResolvePlayersAsync(AllUserIds(settings)) : []);
    }

    public Task<(ManagedNetworkSettings Settings, bool Created)> BootstrapAsync(ManagedNetworkSettings request)
        => ExecuteWriteAsync<(ManagedNetworkSettings Settings, bool Created)>(async auditId =>
    {
        var row = await LockSettingsAsync();
        if (row is not null)
        {
            return (Copy(Deserialize(row), row.Revision, []), false);
        }
        var normalized = Normalize(request);
        EnsureCanonicalGameServer(normalized);
        managementDb.NetworkSettings.Add(new ManagedNetworkSettingsEntity
        {
            Id = 1, Revision = 1, SettingsJson = Serialize(normalized), UpdatedAtUtc = Now(),
        });
        AddAudit(auditId, "settings.bootstrap", null, null, null, Serialize(normalized));
        await SaveAsync();
        return ((await GetSettingsAsync())!, true);
    });

    public async Task<ManagedNetworkSettings> UpdateSettingsAsync(ManagedNetworkSettings request, Guid actorUuid)
    {
        var normalized = Normalize(request);
        return await ExecuteWriteAsync(async auditId =>
        {
            var row = await LockSettingsAsync();
            if ((row?.Revision ?? 0) != request.Revision) throw new NetworkManagementConflictException();
            EnsureCanonicalGameServer(normalized);
            var previous = row is null ? null : Deserialize(row);
            var currentWebAdmins = await managementDb.Players.AsNoTracking()
                .Where(player => player.WebAdmin)
                .Select(player => player.PlayerUuid)
                .ToArrayAsync();
            var existingIds = (previous is null ? Enumerable.Empty<Guid>() : AllUserIds(previous))
                .Concat(currentWebAdmins);
            var newUserIds = AllUserIds(normalized).Except(existingIds).ToArray();
            var knownIds = await gameDb.Users.AsNoTracking().Where(user => !user.IsDeleted && newUserIds.Contains(user.Uuid))
                .Select(user => user.Uuid).ToListAsync();
            var missingIds = newUserIds.Except(knownIds).ToArray();
            if (missingIds.Length > 0)
            {
                var registered = await managementDb.Players.AsNoTracking()
                    .Where(p => missingIds.Contains(p.PlayerUuid) && p.FirstWebLoginAt != null)
                    .Select(p => p.PlayerUuid).ToListAsync();
                var deleted = await gameDb.Users.AsNoTracking().Where(u => u.IsDeleted && registered.Contains(u.Uuid))
                    .Select(u => u.Uuid).ToListAsync();
                knownIds.AddRange(registered.Except(deleted));
            }
            if (newUserIds.Except(knownIds).Any()) throw new ArgumentException("追加するプレイヤーは登録済みMCIDの候補から選択してください。");
            // 初回保存の直後に追加 UUID の特例は失効する。保存者自身を有効管理者として残す。
            var bootstrapAdmin = previous is null && currentWebAdmins.Length == 0
                && webAuthOptions?.Value.AdditionalAdminPlayerUuids?.Contains(actorUuid) == true;
            var currentAdmin = currentWebAdmins.Contains(actorUuid);
            if (actorUuid != Guid.Empty && currentWebAdmins.Length > 0 && !currentAdmin)
                throw new ArgumentException("Web 管理者権限が変更されました。再ログインして確認してください。");
            if (actorUuid != Guid.Empty && (bootstrapAdmin || currentAdmin || previous?.AuthorityUsers?.Contains(actorUuid) == true)
                && !normalized.AuthorityUsers.Contains(actorUuid))
                throw new ArgumentException("自分自身を Web 管理者に登録した状態で保存してください。");
            var syncWebAdmins = normalized.AuthorityUsers.Count > 0 || previous is not null;
            var before = row?.SettingsJson;
            if (row is null)
            {
                row = new ManagedNetworkSettingsEntity { Id = 1 };
                managementDb.NetworkSettings.Add(row);
            }
            row.SettingsJson = Serialize(normalized);
            row.Revision++;
            row.UpdatedAtUtc = Now();
            row.UpdatedBy = actorUuid;
            if (syncWebAdmins)
                await SyncWebAdminsAsync(normalized.AuthorityUsers);
            AddAudit(auditId, "settings.update", actorUuid, null, before, row.SettingsJson);
            await SaveAsync();
            return (await GetSettingsAsync(includePlayers: true))!;
        });
    }

    public async Task<IReadOnlyList<NetworkManagedPlayer>> SearchPlayersAsync(string? query)
    {
        var prefix = query?.Trim() ?? string.Empty;
        if (prefix.Length > 100) throw new ArgumentException("MCIDの検索文字列が長すぎます。");
        var players = await gameDb.Users.AsNoTracking().Where(user => !user.IsDeleted && user.Mcid.StartsWith(prefix))
            .OrderBy(user => user.Mcid).ThenBy(user => user.Uuid).Take(20)
            .Select(user => new NetworkManagedPlayer(user.Uuid, user.Mcid)).ToListAsync();
        var shared = await managementDb.Players.AsNoTracking().Where(p => p.FirstWebLoginAt != null && p.Mcid.StartsWith(prefix))
            .OrderBy(p => p.Mcid).ThenBy(p => p.PlayerUuid).Take(20)
            .Select(p => new NetworkManagedPlayer(p.PlayerUuid, p.Mcid)).ToListAsync();
        if (shared.Count == 0) return players;
        var ids = shared.Select(p => p.UserUuid).ToArray();
        var existing = await gameDb.Users.AsNoTracking().Where(u => ids.Contains(u.Uuid)).Select(u => u.Uuid).ToListAsync();
        return players.Concat(shared.Where(p => !existing.Contains(p.UserUuid)))
            .OrderBy(p => p.Mcid).ThenBy(p => p.UserUuid).Take(20).ToArray();
    }

    public async Task<NetworkManagedPlayer?> ResolvePlayerByMcidAsync(string mcid)
    {
        var trimmed = mcid?.Trim() ?? string.Empty;
        if (trimmed.Length == 0 || trimmed.Length > 100) return null;
        var lowered = trimmed.ToLowerInvariant();
        var gameMatches = await gameDb.Users.AsNoTracking()
            .Where(user => !user.IsDeleted && user.Mcid.ToLower() == lowered)
            .Select(user => new NetworkManagedPlayer(user.Uuid, user.Mcid))
            .ToListAsync();
        var managementMatches = await managementDb.Players.AsNoTracking()
            .Where(player => player.Mcid.ToLower() == lowered)
            .Select(player => new NetworkManagedPlayer(player.PlayerUuid, player.Mcid))
            .ToListAsync();
        var byUuid = new Dictionary<Guid, NetworkManagedPlayer>();
        foreach (var match in gameMatches) byUuid.TryAdd(match.UserUuid, match);
        foreach (var match in managementMatches) byUuid.TryAdd(match.UserUuid, match);
        if (byUuid.Count == 0) return null;
        if (byUuid.Count > 1)
            throw new NetworkManagementConflictException("同じMCIDのプレイヤーが複数見つかりました。UUIDで指定してください。");
        return byUuid.Values.Single();
    }

    public async Task<NetworkChannelAccessResponse> GetChannelAccessAsync(Guid userUuid, string serverId)
    {
        AccountBenefitsEntity? state;
        if (operations?.IsDev == true)
        {
            // Dev の仮付与・キャラクター選択を共通の参加資格に使わない。
            var vip = await managementDb.Database.SqlQuery<VipDates>($"""
                SELECT doner_expires_at AS Doner, astralder_expires_at AS Astralder
                FROM [AstralRecord].[dbo].[network_vip] WHERE user_uuid = {userUuid}
                """).SingleOrDefaultAsync();
            state = vip is null ? null : new AccountBenefitsEntity { DonerExpiresAt = vip.Doner, AstralderExpiresAt = vip.Astralder };
        }
        else
        {
            state = await (from user in gameDb.Users.AsNoTracking()
                           join account in gameDb.Accounts.AsNoTracking() on user.AccountId equals account.Uuid
                           join benefit in gameDb.AccountBenefits.AsNoTracking() on account.Uuid equals benefit.AccountId
                           where user.Uuid == userUuid && !user.IsDeleted && account.UserId == userUuid && !account.IsDeleted
                           select benefit).SingleOrDefaultAsync();
        }
        var benefits = state is null ? null : AccountBenefitsPolicy.Describe(state, clock.GetUtcNow().UtcDateTime);
        return NetworkAccessPolicy.Evaluate(userUuid, serverId, await GetSettingsAsync(), benefits);
    }

    private sealed record VipDates(DateTime? Doner, DateTime? Astralder);

    public async Task<bool> CanManageBanFromGameAsync(Guid actorUuid)
    {
        // Existing server console operations use SystemUser's nil UUID. This endpoint is API-key protected.
        if (actorUuid == Guid.Empty) return true;
        var settings = await GetSettingsAsync();
        return settings?.AuthorityUsers.Contains(actorUuid) == true
            || settings?.GameAdminUsers.Contains(actorUuid) == true;
    }

    public async Task<NetworkBanStateResponse?> GetBanAsync(Guid userUuid)
    {
        var row = await managementDb.NetworkBans.AsNoTracking().SingleOrDefaultAsync(x => x.UserUuid == userUuid);
        var user = await gameDb.Users.AsNoTracking().FirstOrDefaultAsync(x => x.Uuid == userUuid && !x.IsDeleted);
        var identity = user?.Mcid ?? await managementDb.Players.AsNoTracking().Where(x => x.PlayerUuid == userUuid).Select(x => x.Mcid).SingleOrDefaultAsync();
        if (identity is null && row is null) return null;
        if (row is not null) return BanResponse(row, identity ?? string.Empty);
        return new NetworkBanStateResponse
        {
            UserUuid = userUuid, Mcid = identity!, Revision = 0, ServerTimeUtc = clock.GetUtcNow(),
        };
    }

    public async Task<IReadOnlyList<NetworkBanStateResponse>> GetActiveBansAsync()
    {
        var now = Now();
        var rows = await managementDb.NetworkBans.AsNoTracking()
            .Where(x => x.IsBanned && (x.ExpiresAtUtc == null || x.ExpiresAtUtc > now)).ToListAsync();
        var names = (await ResolvePlayersAsync(rows.Select(x => x.UserUuid))).ToDictionary(x => x.UserUuid, x => x.Mcid);
        return rows.Select(row => BanResponse(row, names.GetValueOrDefault(row.UserUuid, string.Empty))).ToArray();
    }

    public async Task<NetworkBanStateResponse?> UpdateBanAsync(Guid userUuid, NetworkBanUpdateRequest request, Guid actorUuid)
    {
        if (userUuid == Guid.Empty || request.ExpectedRevision < 0 || request.Reason?.Length > 500)
            throw new ArgumentException("BAN対象・版番号・理由を確認してください（理由は500文字以内）。");
        var fallbackMcid = string.IsNullOrWhiteSpace(request.Mcid) ? null : request.Mcid.Trim();
        if (fallbackMcid is not null && fallbackMcid.Length > 64)
            throw new ArgumentException("MCIDが長すぎます（64文字以内）。");
        if (request.IsBanned && request.ExpiresAtUtc.HasValue && request.ExpiresAtUtc <= clock.GetUtcNow())
            throw new ArgumentException("BANの解除日時は現在より後にしてください。");
        var identity = await gameDb.Users.AsNoTracking().Where(x => x.Uuid == userUuid && !x.IsDeleted).Select(x => x.Mcid).FirstOrDefaultAsync()
            ?? await managementDb.Players.AsNoTracking().Where(x => x.PlayerUuid == userUuid).Select(x => x.Mcid).FirstOrDefaultAsync()
            ?? (request.IsBanned ? fallbackMcid : null);
        if (identity is null) return null;
        return await ExecuteWriteAsync(async auditId =>
        {
            var row = managementDb.Database.IsSqlServer()
                ? await managementDb.NetworkBans.FromSqlInterpolated($"SELECT * FROM dbo.network_ban WITH (UPDLOCK,HOLDLOCK) WHERE user_uuid = {userUuid}").SingleOrDefaultAsync()
                : await managementDb.NetworkBans.SingleOrDefaultAsync(x => x.UserUuid == userUuid);
            if ((row?.Revision ?? 0) != request.ExpectedRevision) throw new NetworkManagementConflictException();
            var before = row is null ? null : Serialize(row);
            if (row is null)
            {
                row = new ManagedNetworkBanEntity { UserUuid = userUuid };
                managementDb.NetworkBans.Add(row);
            }
            row.IsBanned = request.IsBanned;
            row.ExpiresAtUtc = request.IsBanned ? request.ExpiresAtUtc?.UtcDateTime : null;
            row.Reason = string.IsNullOrWhiteSpace(request.Reason) ? null : request.Reason.Trim();
            row.Revision++;
            row.UpdatedAtUtc = Now();
            row.UpdatedBy = actorUuid;
            // Retain identity even for players who have never signed in to the website or after a game reset.
            if (!await managementDb.Players.AnyAsync(x => x.PlayerUuid == userUuid))
                managementDb.Players.Add(new ManagementPlayerEntity { PlayerUuid = userUuid, Mcid = identity, CreatedAt = Now(), UpdatedAt = Now() });
            AddAudit(auditId, request.IsBanned ? "ban.update" : "ban.clear", actorUuid, userUuid, before, Serialize(row));
            await SaveAsync();
            return BanResponse(row, identity);
        });
    }

    // Retry the entire transaction, not individual SQL commands. The stable audit ID also
    // detects a commit whose acknowledgement was lost, so revision/audit are never applied twice.
    private async Task<T> ExecuteWriteAsync<T>(Func<Guid, Task<T>> operation)
    {
        var auditId = Guid.NewGuid();
        T result = default!;
        var hasResult = false;
        return await managementDb.Database.CreateExecutionStrategy().ExecuteAsync(async () =>
        {
            managementDb.ChangeTracker.Clear();
            if (hasResult && await managementDb.NetworkAudits.AsNoTracking().AnyAsync(x => x.AuditId == auditId))
                return result;
            await using var transaction = await managementDb.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            result = await operation(auditId);
            hasResult = true;
            await transaction.CommitAsync();
            return result;
        });
    }

    private Task<ManagedNetworkSettingsEntity?> LockSettingsAsync() => managementDb.Database.IsSqlServer()
        ? managementDb.NetworkSettings.FromSqlRaw("SELECT * FROM dbo.network_settings WITH (UPDLOCK,HOLDLOCK) WHERE id = 1").SingleOrDefaultAsync()
        : managementDb.NetworkSettings.SingleOrDefaultAsync(x => x.Id == 1);

    private async Task SaveAsync()
    {
        try { await managementDb.SaveChangesAsync(); }
        catch (DbUpdateConcurrencyException) { managementDb.ChangeTracker.Clear(); throw new NetworkManagementConflictException(); }
    }

    private async Task<IReadOnlyList<NetworkManagedPlayer>> ResolvePlayersAsync(IEnumerable<Guid> userIds)
    {
        var ids = userIds.Distinct().ToArray();
        var result = await gameDb.Users.AsNoTracking().Where(x => !x.IsDeleted && ids.Contains(x.Uuid))
            .Select(x => new NetworkManagedPlayer(x.Uuid, x.Mcid)).ToListAsync();
        var missing = ids.Except(result.Select(x => x.UserUuid)).ToArray();
        result.AddRange(await managementDb.Players.AsNoTracking().Where(x => missing.Contains(x.PlayerUuid))
            .Select(x => new NetworkManagedPlayer(x.PlayerUuid, x.Mcid)).ToListAsync());
        return result;
    }

    private NetworkBanStateResponse BanResponse(ManagedNetworkBanEntity row, string mcid)
    {
        var expiry = row.ExpiresAtUtc is DateTime date ? new DateTimeOffset(DateTime.SpecifyKind(date, DateTimeKind.Utc)) : (DateTimeOffset?)null;
        return new NetworkBanStateResponse
        {
            UserUuid = row.UserUuid, Mcid = mcid, Revision = row.Revision, IsBanned = row.IsBanned,
            IsActive = row.IsBanned && (expiry is null || expiry > clock.GetUtcNow()),
            IsIndefinite = row.IsBanned && expiry is null, ExpiresAtUtc = expiry, Reason = row.Reason, ServerTimeUtc = clock.GetUtcNow(),
        };
    }

    private void EnsureCanonicalGameServer(ManagedNetworkSettings settings)
    {
        if (boostScope?.CanonicalId is not { } canonicalId) return;
        if (!boostScope.GameChannels(settings).Any())
            throw new ArgumentException($"正規ゲームサーバー（{canonicalId}）をゲーム接続先として残してください。");
    }

    private static ManagedNetworkSettings Normalize(ManagedNetworkSettings source)
    {
        if (source.Revision < 0 || source.AuthorityUsers is null || source.Channels is null || source.Channels.Count is < 1 or > 128
            || source.TransferCooldownSeconds < 0 || source.TabRefreshSeconds < 1
            || source.PresenceHeartbeatSeconds < 1)
            throw new ArgumentException("チャンネルと更新間隔を確認してください。更新間隔は1秒以上です。");
        static Guid[] Members(IReadOnlyList<Guid>? ids)
        {
            if (ids is null || ids.Count > 5000 || ids.Contains(Guid.Empty)) throw new ArgumentException("プレイヤーUUIDの一覧が不正です。");
            return ids.Distinct().Order().ToArray();
        }
        var authorityUsers = Members(source.AuthorityUsers);
        var gameAdminUsers = Members(source.GameAdminUsers ?? []).Except(authorityUsers).ToArray();
        var builderUsers = Members(source.BuilderUsers ?? []).Except(authorityUsers).Except(gameAdminUsers).ToArray();
        var whitelistUsers = Members(source.WhitelistUsers ?? []);
        var channels = source.Channels.Select(channel =>
        {
            if (channel is null || string.IsNullOrEmpty(channel.ServerId) || !Regex.IsMatch(channel.ServerId, "^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$")
                || string.IsNullOrWhiteSpace(channel.DisplayName) || channel.DisplayName.Trim().Length > 100
                || channel.MaxPlayers < 0 || channel.DonorExtraPlayers < 0 || channel.AdminExtraPlayers < 0)
                throw new ArgumentException("接続先ID・チャンネル名・人数を確認してください。");
            return new ManagedNetworkChannel
            {
                ServerId = channel.ServerId, DisplayName = channel.DisplayName.Trim(), IsGame = channel.IsGame,
                NetworkBoostEnabled = channel.IsGame && channel.NetworkBoostEnabled,
                MaxPlayers = channel.MaxPlayers, DonorExtraPlayers = channel.DonorExtraPlayers, AdminExtraPlayers = channel.AdminExtraPlayers,
                DiscordEnabled = channel.DiscordEnabled,
                AllowedRoles = NetworkAccessPolicy.ResolveAllowedRoles(channel, source),
            };
        }).ToArray();
        if (channels.Select(x => x.ServerId).Distinct(StringComparer.OrdinalIgnoreCase).Count() != channels.Length
            || !channels.Any(x => string.Equals(x.ServerId, source.LobbyServerId, StringComparison.OrdinalIgnoreCase) && !x.IsGame))
            throw new ArgumentException("接続先IDは重複できません。ロビーIDと一致する非ゲームチャンネルが必要です。");
        return new ManagedNetworkSettings
        {
            Revision = 0, LobbyServerId = source.LobbyServerId, TransferCooldownSeconds = source.TransferCooldownSeconds,
            TabRefreshSeconds = source.TabRefreshSeconds, PresenceHeartbeatSeconds = source.PresenceHeartbeatSeconds,
            WhitelistUsers = whitelistUsers,
            AuthorityUsers = authorityUsers, GameAdminUsers = gameAdminUsers, BuilderUsers = builderUsers,
            Channels = channels,
        };
    }

    private async Task SyncWebAdminsAsync(IReadOnlyList<Guid> webAdminIds)
    {
        var desired = webAdminIds.ToHashSet();
        var now = Now();
        var currentRows = await managementDb.Players
            .Where(player => player.WebAdmin || desired.Contains(player.PlayerUuid))
            .ToListAsync();
        var byId = currentRows.ToDictionary(player => player.PlayerUuid);
        foreach (var row in currentRows)
        {
            var shouldBeAdmin = desired.Contains(row.PlayerUuid);
            if (row.WebAdmin != shouldBeAdmin)
            {
                row.WebAdmin = shouldBeAdmin;
                row.UpdatedAt = now;
            }
        }
        var missing = desired.Where(id => !byId.ContainsKey(id)).ToArray();
        if (missing.Length == 0) return;
        var names = await gameDb.Users.AsNoTracking()
            .Where(user => !user.IsDeleted && missing.Contains(user.Uuid))
            .ToDictionaryAsync(user => user.Uuid, user => user.Mcid);
        foreach (var id in missing)
        {
            managementDb.Players.Add(new ManagementPlayerEntity
            {
                PlayerUuid = id,
                Mcid = names.GetValueOrDefault(id, string.Empty),
                WebAdmin = true,
                CreatedAt = now,
                UpdatedAt = now,
            });
        }
    }

    private static IEnumerable<Guid> AllUserIds(ManagedNetworkSettings settings) => (settings.AuthorityUsers ?? [])
        .Concat(settings.GameAdminUsers ?? [])
        .Concat(settings.BuilderUsers ?? [])
        .Concat(settings.WhitelistUsers ?? [])
        .Distinct();
    private static ManagedNetworkSettings Copy(ManagedNetworkSettings source, int revision, IReadOnlyList<NetworkManagedPlayer> players) => new()
    {
        Revision = revision, LobbyServerId = source.LobbyServerId, TransferCooldownSeconds = source.TransferCooldownSeconds,
        TabRefreshSeconds = source.TabRefreshSeconds, PresenceHeartbeatSeconds = source.PresenceHeartbeatSeconds,
        WhitelistUsers = source.WhitelistUsers ?? [],
        AuthorityUsers = source.AuthorityUsers ?? [], GameAdminUsers = source.GameAdminUsers ?? [],
        BuilderUsers = source.BuilderUsers ?? [],
        Channels = source.Channels.Select(channel => new ManagedNetworkChannel
        {
            ServerId = channel.ServerId,
            DisplayName = channel.DisplayName,
            IsGame = channel.IsGame,
            NetworkBoostEnabled = channel.NetworkBoostEnabled,
            MaxPlayers = channel.MaxPlayers,
            DonorExtraPlayers = channel.DonorExtraPlayers,
            AdminExtraPlayers = channel.AdminExtraPlayers,
            DiscordEnabled = channel.DiscordEnabled,
            AllowedRoles = NetworkAccessPolicy.ResolveAllowedRoles(channel, source),
        }).ToArray(),
        Players = players,
    };
    private static ManagedNetworkSettings Deserialize(ManagedNetworkSettingsEntity row) => JsonSerializer.Deserialize<ManagedNetworkSettings>(row.SettingsJson, JsonOptions)
        ?? throw new InvalidDataException("Managed network settings are empty.");
    private static string Serialize<T>(T value) => JsonSerializer.Serialize(value, JsonOptions);
    private DateTime Now() => clock.GetUtcNow().UtcDateTime;
    private void AddAudit(Guid auditId, string operation, Guid? actor, Guid? target, string? before, string after) => managementDb.NetworkAudits.Add(new()
    {
        AuditId = auditId, Operation = operation, ActorUuid = actor, TargetUuid = target,
        BeforeJson = before, AfterJson = after, OccurredAtUtc = Now(),
    });
}
