using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Options;
using AstralRecordApi.Repositories;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Diagnostics;
using Microsoft.EntityFrameworkCore.Storage;
using System.Data.Common;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed class NetworkManagementRepositoryTests
{
    [Fact]
    public async Task NetworkBoostDefaultsOffAndPersistsExplicitGameChannelOptIn()
    {
        await using var f = await Fixture.Create();
        Assert.False(System.Text.Json.JsonSerializer.Deserialize<ManagedNetworkChannel>("{}")!.NetworkBoostEnabled);
        var saved = await f.Repository.UpdateSettingsAsync(new()
        {
            Channels = [
                new() { ServerId = "lobby", DisplayName = "Lobby", NetworkBoostEnabled = true },
                new() { ServerId = "enabled", DisplayName = "Enabled", IsGame = true, NetworkBoostEnabled = true },
                new() { ServerId = "unset", DisplayName = "Unset", IsGame = true },
            ],
        }, f.UserId);
        var loaded = (await f.Repository.GetSettingsAsync())!;
        Assert.False(loaded.Channels.Single(x => x.ServerId == "lobby").NetworkBoostEnabled);
        Assert.True(loaded.Channels.Single(x => x.ServerId == "enabled").NetworkBoostEnabled);
        Assert.False(loaded.Channels.Single(x => x.ServerId == "unset").NetworkBoostEnabled);
        Assert.Equal(saved.Revision, loaded.Revision);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task CanonicalGameServerCannotBeRemovedOrConvertedToNonGame(bool retainAsNonGame)
    {
        await using var f = await Fixture.Create();
        f.BoostScope = new("game", ["old-game"]);
        var initial = await f.Repository.BootstrapAsync(CanonicalNetworkSettings());

        var changed = new ManagedNetworkSettings
        {
            Revision = initial.Settings.Revision,
            Channels = retainAsNonGame
                ? [.. Settings().Channels, new() { ServerId = "GAME", DisplayName = "Not a game" }]
                : Settings().Channels,
        };

        var error = await Assert.ThrowsAsync<ArgumentException>(
            () => f.Repository.UpdateSettingsAsync(changed, f.UserId));
        Assert.Equal("正規ゲームサーバー（game）をゲーム接続先として残してください。", error.Message);
        var saved = (await f.Repository.GetSettingsAsync())!;
        Assert.Equal(initial.Settings.Revision, saved.Revision);
        Assert.True(saved.Channels.Single(x => x.ServerId == "GAME").IsGame);
        Assert.Contains(saved.Channels, x => x.ServerId == "old-game");
        Assert.Single(await f.Management.NetworkAudits.ToListAsync());
    }

    [Fact]
    public async Task CanonicalGameServerAllowsLegacyRowsAndSeparateBoostOptOut()
    {
        await using var f = await Fixture.Create();
        f.BoostScope = new("gAmE", ["old-game"]);
        await f.Repository.BootstrapAsync(CanonicalNetworkSettings());

        var updated = await f.Repository.UpdateSettingsAsync(CanonicalNetworkSettings(1, enableBoost: false), f.UserId);

        Assert.Equal(2, updated.Revision);
        var canonical = updated.Channels.Single(x => x.ServerId == "GAME");
        Assert.True(canonical.IsGame);
        Assert.False(canonical.NetworkBoostEnabled);
        Assert.Contains(updated.Channels, x => x.ServerId == "old-game" && x.IsGame);
    }

    [Fact]
    public async Task InitialBootstrapRequiresCanonicalGameButRetryDoesNotOverwriteSavedSettings()
    {
        await using var f = await Fixture.Create();
        f.BoostScope = new("game", ["old-game"]);

        await Assert.ThrowsAsync<ArgumentException>(() => f.Repository.BootstrapAsync(Settings()));
        Assert.Null(await f.Repository.GetSettingsAsync());
        Assert.Empty(await f.Management.NetworkAudits.ToListAsync());
        Assert.True((await f.Repository.BootstrapAsync(CanonicalNetworkSettings())).Created);
        Assert.False((await f.Repository.BootstrapAsync(Settings())).Created);
        Assert.Single(await f.Management.NetworkAudits.ToListAsync());
    }

    [Fact]
    public async Task VipAdmissionUsesOnlySelectedOwnedActiveAccountAndExpiresImmediately()
    {
        await using var f = await Fixture.Create();
        await f.Repository.BootstrapAsync(new ManagedNetworkSettings
        {
            Channels = [
                new() { ServerId = "lobby", DisplayName = "Lobby" },
                new()
                {
                    ServerId = "vip", DisplayName = "VIP", IsGame = true, DonorExtraPlayers = 3,
                    AllowedRoles = [NetworkJoinRoles.WebAdmin, NetworkJoinRoles.GameAdmin, NetworkJoinRoles.Builder, NetworkJoinRoles.Whitelist, NetworkJoinRoles.Vip],
                },
            ],
        });
        var vipId = Guid.NewGuid(); var normalId = Guid.NewGuid(); var now = f.Clock.GetUtcNow().UtcDateTime;
        f.Game.Accounts.AddRange(new AccountEntity { Uuid = vipId, UserId = f.UserId, AccountName = "Vip", SlotIndex = 1 },
            new AccountEntity { Uuid = normalId, UserId = f.UserId, AccountName = "Normal", SlotIndex = 2 });
        f.Game.AccountBenefits.Add(new() { AccountId = vipId, DonerExpiresAt = now.AddDays(15) });
        var user = await f.Game.Users.SingleAsync(); user.AccountId = normalId; user.Permission = 5;
        await f.Game.SaveChangesAsync();
        Assert.False((await f.Repository.GetChannelAccessAsync(f.UserId, "vip")).Allowed);
        user.AccountId = vipId; await f.Game.SaveChangesAsync();
        var access = await f.Repository.GetChannelAccessAsync(f.UserId, "vip");
        Assert.True(access.Allowed); Assert.True(access.IsVip); Assert.Equal("DONER", access.VipTier);
        Assert.Equal(0, access.Permission);
        Assert.Equal(
            [NetworkJoinRoles.WebAdmin, NetworkJoinRoles.GameAdmin, NetworkJoinRoles.Builder, NetworkJoinRoles.Whitelist, NetworkJoinRoles.Vip],
            (await f.Repository.GetSettingsAsync())!.Channels.Single(c => c.ServerId == "vip").AllowedRoles);
        (await f.Game.AccountBenefits.SingleAsync()).DonerExpiresAt = now;
        await f.Game.SaveChangesAsync();
        Assert.False((await f.Repository.GetChannelAccessAsync(f.UserId, "vip")).Allowed);
    }

    [Fact]
    public async Task Bootstrap_DoesNotOverwriteWebEdits_AndStaleRevisionDoesNotAudit()
    {
        await using var fixture = await Fixture.Create();
        var repo = fixture.Repository;
        var initial = await repo.BootstrapAsync(Settings());
        Assert.True(initial.Created);
        Assert.Equal(1, initial.Settings.Revision);
        var edited = await repo.UpdateSettingsAsync(Settings(1, "新しいロビー"), fixture.UserId);
        Assert.Equal(2, edited.Revision);
        var repeated = await repo.BootstrapAsync(Settings());
        Assert.False(repeated.Created);
        Assert.Equal("新しいロビー", repeated.Settings.Channels[0].DisplayName);
        await Assert.ThrowsAsync<NetworkManagementConflictException>(() => repo.UpdateSettingsAsync(Settings(1), fixture.UserId));
        Assert.Equal(2, await fixture.Management.NetworkAudits.CountAsync());
    }

    [Fact]
    public async Task Membership_UsesRegisteredGameUuid_AndResponseNamesAreNeverTrusted()
    {
        await using var fixture = await Fixture.Create();
        var saved = await fixture.Repository.UpdateSettingsAsync(new ManagedNetworkSettings
        {
            Channels = Settings().Channels,
            AuthorityUsers = [fixture.UserId, fixture.UserId],
            Players = [new(fixture.UserId, "ForgedName")],
        }, fixture.UserId);
        Assert.Equal([fixture.UserId], saved.AuthorityUsers);
        Assert.Equal("Tester", Assert.Single(saved.Players).Mcid);
        Assert.Empty((await fixture.Repository.GetSettingsAsync())!.Players);
        Assert.DoesNotContain("ForgedName", (await fixture.Management.NetworkSettings.SingleAsync()).SettingsJson);
        Assert.Equal(fixture.UserId, Assert.Single(await fixture.Repository.SearchPlayersAsync("Tes")).UserUuid);
        await Assert.ThrowsAsync<ArgumentException>(() => fixture.Repository.UpdateSettingsAsync(new ManagedNetworkSettings
        {
            Revision = 1, Channels = Settings().Channels, AuthorityUsers = [Guid.NewGuid()],
        }, fixture.UserId));
        Assert.Single(await fixture.Management.NetworkAudits.ToListAsync());
    }

    [Fact]
    public async Task NetworkRolesAndWhitelist_AreUnifiedAcrossChannels_AndSyncWebAdminFlag()
    {
        await using var fixture = await Fixture.Create();
        var gameAdminId = Guid.NewGuid();
        var builderId = Guid.NewGuid();
        var whitelistedId = Guid.NewGuid();
        var plainId = Guid.NewGuid();
        fixture.Game.Users.AddRange(
            new UserEntity { Uuid = gameAdminId, Mcid = "GameAdmin" },
            new UserEntity { Uuid = builderId, Mcid = "BuilderUser" },
            new UserEntity { Uuid = whitelistedId, Mcid = "Whitelisted" },
            new UserEntity { Uuid = plainId, Mcid = "PlainPlayer" });
        await fixture.Game.SaveChangesAsync();

        await fixture.Repository.UpdateSettingsAsync(new ManagedNetworkSettings
        {
            WhitelistUsers = [whitelistedId],
            AuthorityUsers = [fixture.UserId],
            GameAdminUsers = [gameAdminId, fixture.UserId],
            BuilderUsers = [builderId, gameAdminId],
            Channels = [
                Settings().Channels[0],
                new()
                {
                    ServerId = "dev", DisplayName = "開発", IsGame = true,
                    AllowedRoles = [NetworkJoinRoles.WebAdmin, NetworkJoinRoles.GameAdmin, NetworkJoinRoles.Builder, NetworkJoinRoles.Whitelist],
                },
            ],
        }, fixture.UserId);

        var loaded = (await fixture.Repository.GetSettingsAsync(includePlayers: true))!;
        Assert.Equal([fixture.UserId], loaded.AuthorityUsers);
        Assert.Equal([gameAdminId], loaded.GameAdminUsers);
        Assert.Equal([builderId], loaded.BuilderUsers);
        Assert.Equal([whitelistedId], loaded.WhitelistUsers);
        Assert.Equal(
            [NetworkJoinRoles.WebAdmin, NetworkJoinRoles.GameAdmin, NetworkJoinRoles.Builder, NetworkJoinRoles.Whitelist],
            loaded.Channels.Single(c => c.ServerId == "dev").AllowedRoles);

        var webAdmin = await fixture.Repository.GetChannelAccessAsync(fixture.UserId, "dev");
        Assert.True(webAdmin.Allowed);
        Assert.True(webAdmin.IsAuthority);
        Assert.True(webAdmin.WebAdmin);
        Assert.False(webAdmin.Builder);
        Assert.Equal(99, webAdmin.Permission);

        var gameAdmin = await fixture.Repository.GetChannelAccessAsync(gameAdminId, "dev");
        Assert.True(gameAdmin.Allowed);
        Assert.True(gameAdmin.IsAuthority);
        Assert.False(gameAdmin.WebAdmin);
        Assert.False(gameAdmin.Builder);
        Assert.Equal(99, gameAdmin.Permission);
        Assert.True(await fixture.Repository.CanManageBanFromGameAsync(gameAdminId));

        var builder = await fixture.Repository.GetChannelAccessAsync(builderId, "dev");
        Assert.True(builder.Allowed);
        Assert.False(builder.IsAuthority);
        Assert.False(builder.WebAdmin);
        Assert.True(builder.Builder);
        Assert.Equal(10, builder.Permission);
        Assert.False(await fixture.Repository.CanManageBanFromGameAsync(builderId));

        var whitelisted = await fixture.Repository.GetChannelAccessAsync(whitelistedId, "dev");
        Assert.True(whitelisted.Allowed);
        Assert.True(whitelisted.Whitelisted);
        Assert.Equal(0, whitelisted.Permission);

        var plain = await fixture.Repository.GetChannelAccessAsync(plainId, "dev");
        Assert.False(plain.Allowed);
        Assert.False((await fixture.Repository.GetChannelAccessAsync(plainId, "unknown")).ChannelKnown);

        // Web有効管理者のみ許可したサーバーは Web無効管理者・ビルダーを拒否する
        await fixture.Repository.UpdateSettingsAsync(new ManagedNetworkSettings
        {
            Revision = loaded.Revision,
            WhitelistUsers = [whitelistedId],
            AuthorityUsers = [fixture.UserId],
            GameAdminUsers = [gameAdminId],
            BuilderUsers = [builderId],
            Channels = [
                Settings().Channels[0],
                new() { ServerId = "dev", DisplayName = "開発", IsGame = true, AllowedRoles = [NetworkJoinRoles.WebAdmin] },
            ],
        }, fixture.UserId);
        Assert.True((await fixture.Repository.GetChannelAccessAsync(fixture.UserId, "dev")).Allowed);
        Assert.False((await fixture.Repository.GetChannelAccessAsync(gameAdminId, "dev")).Allowed);
        Assert.False((await fixture.Repository.GetChannelAccessAsync(builderId, "dev")).Allowed);

        // Web有効管理者フラグが ManagementDB.Players に同期され、Web無効管理者は false のまま
        var managementPlayers = await fixture.Management.Players.AsNoTracking().ToDictionaryAsync(x => x.PlayerUuid);
        Assert.True(managementPlayers[fixture.UserId].WebAdmin);
        Assert.False(managementPlayers.ContainsKey(gameAdminId) && managementPlayers[gameAdminId].WebAdmin);

        // 自分自身の Web 有効管理者権限を外す操作は拒否される
        var latest = (await fixture.Repository.GetSettingsAsync())!;
        await Assert.ThrowsAsync<ArgumentException>(() => fixture.Repository.UpdateSettingsAsync(new ManagedNetworkSettings
        {
            Revision = latest.Revision,
            AuthorityUsers = [],
            GameAdminUsers = [fixture.UserId],
            Channels = latest.Channels,
        }, fixture.UserId));
    }

    [Fact]
    public async Task LegacyWhitelistAndDonorOnlyJson_AreAutomaticallyMigratedToAllowedRoles()
    {
        await using var fixture = await Fixture.Create();
        var legacyJson = """
            {
              "lobbyServerId": "lobby",
              "whitelistEnabled": true,
              "channels": [
                { "serverId": "lobby", "displayName": "ロビー", "isGame": false },
                { "serverId": "vip", "displayName": "VIP", "isGame": true, "donorOnly": true }
              ]
            }
            """;
        fixture.Management.NetworkSettings.Add(new ManagedNetworkSettingsEntity
        {
            Id = 1, Revision = 3, SettingsJson = legacyJson, UpdatedAtUtc = fixture.Clock.GetUtcNow().UtcDateTime,
        });
        await fixture.Management.SaveChangesAsync();

        var loaded = (await fixture.Repository.GetSettingsAsync())!;
        Assert.Equal(
            [NetworkJoinRoles.WebAdmin, NetworkJoinRoles.GameAdmin, NetworkJoinRoles.Builder, NetworkJoinRoles.Whitelist],
            loaded.Channels.Single(c => c.ServerId == "lobby").AllowedRoles);
        Assert.Equal(
            [NetworkJoinRoles.WebAdmin, NetworkJoinRoles.GameAdmin, NetworkJoinRoles.Builder, NetworkJoinRoles.Whitelist],
            loaded.Channels.Single(c => c.ServerId == "vip").AllowedRoles);

        // whitelistEnabled=false & donorOnly=true のケース
        var row = await fixture.Management.NetworkSettings.SingleAsync();
        row.SettingsJson = """
            {
              "lobbyServerId": "lobby",
              "whitelistEnabled": false,
              "channels": [
                { "serverId": "lobby", "displayName": "ロビー", "isGame": false },
                { "serverId": "vip", "displayName": "VIP", "isGame": true, "donorOnly": true }
              ]
            }
            """;
        await fixture.Management.SaveChangesAsync();
        var reloaded = (await fixture.Repository.GetSettingsAsync())!;
        Assert.Equal(NetworkJoinRoles.All, reloaded.Channels.Single(c => c.ServerId == "lobby").AllowedRoles);
        Assert.Equal(
            [NetworkJoinRoles.WebAdmin, NetworkJoinRoles.GameAdmin, NetworkJoinRoles.Builder, NetworkJoinRoles.Whitelist, NetworkJoinRoles.Vip],
            reloaded.Channels.Single(c => c.ServerId == "vip").AllowedRoles);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task FirstWebSaveRequiresActorAsWebAdmin(bool alreadyAdmin)
    {
        await using var fixture = await Fixture.Create();
        var otherId = Guid.NewGuid();
        fixture.Game.Users.Add(new UserEntity { Uuid = otherId, Mcid = "OtherAdmin" });
        await fixture.Game.SaveChangesAsync();
        fixture.Management.Players.Add(new ManagementPlayerEntity
        {
            PlayerUuid = fixture.UserId, Mcid = "Tester", WebAdmin = alreadyAdmin,
            CreatedAt = fixture.Clock.GetUtcNow().UtcDateTime, UpdatedAt = fixture.Clock.GetUtcNow().UtcDateTime,
        });
        await fixture.Management.SaveChangesAsync();
        var options = Microsoft.Extensions.Options.Options.Create(new WebAuthOptions { AdditionalAdminPlayerUuids = [fixture.UserId] });
        var authorization = new WebAuthRepository(fixture.Game, fixture.Management, options,
            new AstralRecordApi.Authentication.WebCodeProofProtector(new Microsoft.AspNetCore.DataProtection.EphemeralDataProtectionProvider()));
        var repository = new NetworkManagementRepository(fixture.Management, fixture.Game, fixture.Clock, null, options);
        var controller = new AstralRecordApi.Controllers.NetworkManagementController(repository, authorization);
        Assert.True(await authorization.IsWebAdminAsync(fixture.UserId));
        Assert.IsType<Microsoft.AspNetCore.Mvc.BadRequestObjectResult>(await controller.UpdateSettings(fixture.UserId, Settings()));
        Assert.IsType<Microsoft.AspNetCore.Mvc.BadRequestObjectResult>(await controller.UpdateSettings(fixture.UserId,
            new ManagedNetworkSettings { Channels = Settings().Channels, AuthorityUsers = [otherId] }));
        Assert.False(await fixture.Management.NetworkSettings.AnyAsync());
        Assert.False(await fixture.Management.NetworkAudits.AnyAsync());

        Assert.IsType<Microsoft.AspNetCore.Mvc.OkObjectResult>(await controller.UpdateSettings(fixture.UserId,
            new ManagedNetworkSettings { Channels = Settings().Channels, AuthorityUsers = [fixture.UserId] }));
        Assert.True(await authorization.IsWebAdminAsync(fixture.UserId));
        Assert.True(await fixture.Management.Players.AnyAsync(p => p.PlayerUuid == fixture.UserId && p.WebAdmin));
        Assert.IsType<Microsoft.AspNetCore.Mvc.BadRequestObjectResult>(await controller.UpdateSettings(fixture.UserId, Settings(1)));
        Assert.Equal(1, (await repository.GetSettingsAsync())!.Revision);
    }

    [Fact]
    public async Task InitialMigrationFromLegacyWebAdmin_PreventsSelfLockout_AndAdditionalAdminCannotClearSettings()
    {
        await using var fixture = await Fixture.Create();
        var otherId = Guid.NewGuid();
        var superAdminId = Guid.NewGuid();
        fixture.Game.Users.Add(new UserEntity { Uuid = otherId, Mcid = "OtherAdmin" });
        await fixture.Game.SaveChangesAsync();
        fixture.Management.Players.Add(new ManagementPlayerEntity
        {
            PlayerUuid = fixture.UserId, Mcid = "Tester", WebAdmin = true,
            CreatedAt = fixture.Clock.GetUtcNow().UtcDateTime, UpdatedAt = fixture.Clock.GetUtcNow().UtcDateTime,
        });
        await fixture.Management.SaveChangesAsync();
        await fixture.Repository.BootstrapAsync(Settings());

        // 初回移行直後、既存 WebAdmin が自分を外して別ユーザーを入れる保存は拒否される
        await Assert.ThrowsAsync<ArgumentException>(() => fixture.Repository.UpdateSettingsAsync(new ManagedNetworkSettings
        {
            Revision = 1,
            AuthorityUsers = [otherId],
            Channels = Settings().Channels,
        }, fixture.UserId));

        // 既に初期化されている場合、追加 UUID には管理者を外す特例がない。
        var repoWithSuper = new NetworkManagementRepository(fixture.Management, fixture.Game, fixture.Clock, null,
            Microsoft.Extensions.Options.Options.Create(new WebAuthOptions { AdditionalAdminPlayerUuids = [superAdminId] }));
        await Assert.ThrowsAsync<ArgumentException>(() => repoWithSuper.UpdateSettingsAsync(new ManagedNetworkSettings
        {
            Revision = 1,
            AuthorityUsers = [],
            Channels = Settings().Channels,
        }, superAdminId));
        Assert.True((await fixture.Management.Players.AsNoTracking().SingleAsync(x => x.PlayerUuid == fixture.UserId)).WebAdmin);
    }

    [Fact]
    public async Task LegacyBanIsIgnoredAndManagedClearPersistsWithoutGameUser()
    {
        await using var fixture = await Fixture.Create();
        var user = await fixture.Game.Users.SingleAsync();
        user.BanIndefinite = true;
        await fixture.Game.SaveChangesAsync();
        Assert.False((await fixture.Repository.GetBanAsync(fixture.UserId))!.IsActive);
        var cleared = await fixture.Repository.UpdateBanAsync(fixture.UserId, new() { IsBanned = false }, fixture.UserId);
        Assert.False(cleared!.IsActive);
        Assert.True((await fixture.Game.Users.SingleAsync()).BanIndefinite);
        Assert.False((await fixture.Repository.GetBanAsync(fixture.UserId))!.IsActive);
        var identity = await fixture.Management.Players.SingleAsync();
        Assert.False(identity.WebAdmin);
        Assert.False(identity.IsProfilePublic);
        Assert.Null(identity.FirstWebLoginAt);
        await fixture.Game.Users.ExecuteDeleteAsync();
        var permanent = await fixture.Repository.UpdateBanAsync(fixture.UserId, new()
        {
            ExpectedRevision = 1, IsBanned = true, Reason = "  確認済みの理由  ",
        }, fixture.UserId);
        Assert.True(permanent!.IsIndefinite);
        Assert.Equal("Tester", permanent.Mcid);
        Assert.Equal("確認済みの理由", permanent.Reason);
        Assert.Single(await fixture.Repository.GetActiveBansAsync());
        Assert.Equal(2, await fixture.Management.NetworkAudits.CountAsync());
    }

    [Fact]
    public async Task TimedBan_ExpiresAtExactUtcBoundary_AndRejectsLostUpdate()
    {
        await using var fixture = await Fixture.Create();
        var expiry = fixture.Clock.GetUtcNow().AddDays(2);
        var saved = await fixture.Repository.UpdateBanAsync(fixture.UserId, new()
        {
            IsBanned = true, ExpiresAtUtc = expiry.ToOffset(TimeSpan.FromHours(9)), Reason = "期限付き",
        }, fixture.UserId);
        Assert.True(saved!.IsActive);
        Assert.False(saved.IsIndefinite);
        Assert.Equal(expiry, saved.ExpiresAtUtc);
        await Assert.ThrowsAsync<NetworkManagementConflictException>(() => fixture.Repository.UpdateBanAsync(fixture.UserId, new() { IsBanned = false }, fixture.UserId));
        Assert.True((await fixture.Repository.GetBanAsync(fixture.UserId))!.IsActive);
        fixture.Clock.UtcNow = expiry;
        Assert.False((await fixture.Repository.GetBanAsync(fixture.UserId))!.IsActive);
        Assert.Empty(await fixture.Repository.GetActiveBansAsync());
        await Assert.ThrowsAsync<ArgumentException>(() => fixture.Repository.UpdateBanAsync(fixture.UserId, new()
        {
            ExpectedRevision = 1, IsBanned = true, ExpiresAtUtc = expiry,
        }, fixture.UserId));
        Assert.Single(await fixture.Management.NetworkAudits.ToListAsync());
    }

    [Fact]
    public async Task BootstrapPreservesLegacyLargeIntervalsAndCapacities()
    {
        await using var fixture = await Fixture.Create();
        var imported = await fixture.Repository.BootstrapAsync(new()
        {
            LobbyServerId = "LOBBY", TransferCooldownSeconds = 7200, TabRefreshSeconds = 90, PresenceHeartbeatSeconds = 60,
            Channels = [new() { ServerId = "lobby", DisplayName = "ロビー", MaxPlayers = int.MaxValue, DonorExtraPlayers = int.MaxValue }],
        });
        Assert.Equal(60, imported.Settings.PresenceHeartbeatSeconds);
        Assert.Equal(7200, imported.Settings.TransferCooldownSeconds);
        Assert.Equal(int.MaxValue, imported.Settings.Channels[0].MaxPlayers);
        Assert.True((await fixture.Repository.GetChannelAccessAsync(fixture.UserId, "LoBbY")).Allowed);
    }

    [Fact]
    public async Task AdminEndpointsRecheckManagementFlag_AndGamePermissionDoesNotGrantWebAccess()
    {
        await using var fixture = await Fixture.Create();
        var authorization = new WebAuthRepository(fixture.Game, fixture.Management,
            Microsoft.Extensions.Options.Options.Create(new AstralRecordApi.Options.WebAuthOptions()),
            new AstralRecordApi.Authentication.WebCodeProofProtector(new Microsoft.AspNetCore.DataProtection.EphemeralDataProtectionProvider()));
        var controller = new AstralRecordApi.Controllers.NetworkManagementController(fixture.Repository, authorization);
        Assert.Equal(403, Assert.IsType<Microsoft.AspNetCore.Mvc.StatusCodeResult>(await controller.GetSettings(fixture.UserId)).StatusCode);
        fixture.Management.Players.Add(new ManagementPlayerEntity
        {
            PlayerUuid = fixture.UserId, Mcid = "Tester", WebAdmin = true,
            CreatedAt = fixture.Clock.GetUtcNow().UtcDateTime, UpdatedAt = fixture.Clock.GetUtcNow().UtcDateTime,
        });
        await fixture.Management.SaveChangesAsync();
        Assert.IsType<Microsoft.AspNetCore.Mvc.OkObjectResult>(await controller.UpdateSettings(fixture.UserId,
            new ManagedNetworkSettings { Channels = Settings().Channels, AuthorityUsers = [fixture.UserId] }));
        Assert.IsType<Microsoft.AspNetCore.Mvc.OkObjectResult>(await controller.UpdateBan(fixture.UserId, fixture.UserId, new() { IsBanned = true }));
        (await fixture.Management.Players.SingleAsync()).WebAdmin = false;
        (await fixture.Game.Users.SingleAsync()).Permission = 99;
        await fixture.Management.SaveChangesAsync();
        await fixture.Game.SaveChangesAsync();
        Assert.Equal(403, Assert.IsType<Microsoft.AspNetCore.Mvc.StatusCodeResult>(await controller.UpdateBan(fixture.UserId, fixture.UserId, new() { ExpectedRevision = 1 })).StatusCode);
        Assert.True((await fixture.Repository.GetBanAsync(fixture.UserId))!.IsActive);
    }

    [Theory]
    [InlineData("bootstrap", false)]
    [InlineData("settings", false)]
    [InlineData("ban", false)]
    [InlineData("bootstrap", true)]
    [InlineData("settings", true)]
    [InlineData("ban", true)]
    public async Task RetryingTransaction_DoesNotDuplicateRevisionOrAudit(string operation, bool loseCommitAcknowledgement)
    {
        var fault = new TransientFault();
        await using var fixture = await Fixture.Create(loseCommitAcknowledgement
            ? new LoseCommitAcknowledgement(fault) : new FailAfterSave(fault));
        Assert.True(fixture.Management.Database.CreateExecutionStrategy().RetriesOnFailure);
        if (operation == "settings") await fixture.Repository.BootstrapAsync(Settings());
        fault.Armed = true;
        switch (operation)
        {
            case "bootstrap":
                var created = await fixture.Repository.BootstrapAsync(Settings());
                Assert.True(created.Created);
                Assert.Equal(1, created.Settings.Revision);
                break;
            case "settings":
                var updated = await fixture.Repository.UpdateSettingsAsync(Settings(1, "更新済み"), fixture.UserId);
                Assert.Equal(2, updated.Revision);
                Assert.Equal("更新済み", updated.Channels[0].DisplayName);
                break;
            default:
                var banned = await fixture.Repository.UpdateBanAsync(fixture.UserId, new() { IsBanned = true }, fixture.UserId);
                Assert.Equal(1, banned!.Revision);
                Assert.True(banned.IsActive);
                Assert.Single(await fixture.Management.Players.ToListAsync());
                break;
        }
        Assert.Equal(1, fault.Failures);
        Assert.Equal(operation == "settings" ? 2 : 1, await fixture.Management.NetworkAudits.CountAsync());
    }

    [Fact]
    public async Task ResolvePlayerByMcidFindsGameAndManagementPlayersCaseInsensitively()
    {
        await using var fixture = await Fixture.Create();
        var webOnlyId = Guid.NewGuid();
        fixture.Management.Players.Add(new ManagementPlayerEntity
        {
            PlayerUuid = webOnlyId, Mcid = "LobbyOnlyUser",
            CreatedAt = fixture.Clock.GetUtcNow().UtcDateTime, UpdatedAt = fixture.Clock.GetUtcNow().UtcDateTime,
        });
        await fixture.Management.SaveChangesAsync();

        var fromGame = await fixture.Repository.ResolvePlayerByMcidAsync("tester");
        var fromManagement = await fixture.Repository.ResolvePlayerByMcidAsync("lobbyonlyuser");
        var missing = await fixture.Repository.ResolvePlayerByMcidAsync("no-such-player");

        Assert.Equal(new NetworkManagedPlayer(fixture.UserId, "Tester"), fromGame);
        Assert.Equal(new NetworkManagedPlayer(webOnlyId, "LobbyOnlyUser"), fromManagement);
        Assert.Null(missing);
    }

    [Fact]
    public async Task ResolvePlayerByMcidReturnsConflictWhenMultipleUuidsMatch()
    {
        await using var fixture = await Fixture.Create();
        var duplicateId = Guid.NewGuid();
        fixture.Management.Players.Add(new ManagementPlayerEntity
        {
            PlayerUuid = duplicateId, Mcid = "tester",
            CreatedAt = fixture.Clock.GetUtcNow().UtcDateTime, UpdatedAt = fixture.Clock.GetUtcNow().UtcDateTime,
        });
        await fixture.Management.SaveChangesAsync();

        await Assert.ThrowsAsync<NetworkManagementConflictException>(
            () => fixture.Repository.ResolvePlayerByMcidAsync("Tester"));
    }

    [Fact]
    public async Task UpdateBanAcceptsFallbackMcidForUnregisteredLobbyPlayer()
    {
        await using var fixture = await Fixture.Create();
        var newcomerId = Guid.NewGuid();

        var banned = await fixture.Repository.UpdateBanAsync(newcomerId, new NetworkBanUpdateRequest
        {
            ExpectedRevision = 0,
            IsBanned = true,
            Reason = "迷惑行為",
            Mcid = "Newcomer",
        }, Guid.Empty);

        Assert.NotNull(banned);
        Assert.Equal(newcomerId, banned!.UserUuid);
        Assert.Equal("Newcomer", banned.Mcid);
        Assert.True(banned.IsActive);
        Assert.True(banned.IsIndefinite);
        Assert.Equal("迷惑行為", banned.Reason);

        var resolved = await fixture.Repository.ResolvePlayerByMcidAsync("newcomer");
        Assert.Equal(new NetworkManagedPlayer(newcomerId, "Newcomer"), resolved);

        var unbanned = await fixture.Repository.UpdateBanAsync(newcomerId, new NetworkBanUpdateRequest
        {
            ExpectedRevision = banned.Revision,
            IsBanned = false,
        }, Guid.Empty);

        Assert.NotNull(unbanned);
        Assert.False(unbanned!.IsBanned);
        Assert.False(unbanned.IsActive);
    }

    private sealed class TransientFaultException : Exception;
    private sealed class TransientFault
    {
        public bool Armed { get; set; }
        public int Failures { get; private set; }
        public void ThrowOnce()
        {
            if (!Armed) return;
            Armed = false;
            Failures++;
            throw new TransientFaultException();
        }
    }
    private sealed class FailAfterSave(TransientFault fault) : SaveChangesInterceptor
    {
        public override ValueTask<int> SavedChangesAsync(SaveChangesCompletedEventData eventData, int result, CancellationToken cancellationToken = default)
        {
            fault.ThrowOnce();
            return ValueTask.FromResult(result);
        }
    }
    private sealed class LoseCommitAcknowledgement(TransientFault fault) : DbTransactionInterceptor
    {
        public override Task TransactionCommittedAsync(DbTransaction transaction, TransactionEndEventData eventData, CancellationToken cancellationToken = default)
        {
            fault.ThrowOnce();
            return Task.CompletedTask;
        }
    }
    private sealed class RetryingStrategyFactory(ExecutionStrategyDependencies dependencies) : IExecutionStrategyFactory
    {
        public IExecutionStrategy Create() => new RetryingStrategy(dependencies);
    }
    private sealed class RetryingStrategy(ExecutionStrategyDependencies dependencies) : ExecutionStrategy(dependencies, 3, TimeSpan.Zero)
    {
        protected override bool ShouldRetryOn(Exception exception) => exception is TransientFaultException;
    }

    private static ManagedNetworkSettings Settings(int revision = 0, string name = "ロビー") => new()
    {
        Revision = revision, Channels = [new() { ServerId = "lobby", DisplayName = name }],
    };

    private static ManagedNetworkSettings CanonicalNetworkSettings(int revision = 0, bool enableBoost = true) => new()
    {
        Revision = revision,
        Channels =
        [
            .. Settings().Channels,
            new() { ServerId = "GAME", DisplayName = "Game", IsGame = true, NetworkBoostEnabled = enableBoost },
            new() { ServerId = "old-game", DisplayName = "Old game", IsGame = true },
        ],
    };

    private sealed class Clock : TimeProvider
    {
        public DateTimeOffset UtcNow { get; set; } = new(2026, 9, 16, 0, 0, 0, TimeSpan.Zero);
        public override DateTimeOffset GetUtcNow() => UtcNow;
        public override TimeZoneInfo LocalTimeZone => TimeZoneInfo.Utc;
    }

    private sealed class Fixture : IAsyncDisposable
    {
        private readonly SqliteConnection gameConnection = new("Data Source=:memory:");
        private readonly SqliteConnection managementConnection = new("Data Source=:memory:");
        public Guid UserId { get; } = Guid.NewGuid();
        public Clock Clock { get; } = new();
        public AstralRecordDbContext Game { get; private set; } = null!;
        public ManagementDbContext Management { get; private set; } = null!;
        public ServerBoostScope? BoostScope { get; set; }
        public NetworkManagementRepository Repository => new(Management, Game, Clock, BoostScope);

        public static async Task<Fixture> Create(params IInterceptor[] interceptors)
        {
            var fixture = new Fixture();
            await fixture.gameConnection.OpenAsync();
            await fixture.managementConnection.OpenAsync();
            fixture.Game = new(new DbContextOptionsBuilder<AstralRecordDbContext>().UseSqlite(fixture.gameConnection).Options);
            fixture.Management = new(new DbContextOptionsBuilder<ManagementDbContext>().UseSqlite(fixture.managementConnection)
                .ReplaceService<IExecutionStrategyFactory, RetryingStrategyFactory>().AddInterceptors(interceptors).Options);
            await fixture.Management.Database.EnsureCreatedAsync();
            await fixture.Game.Database.EnsureCreatedAsync();
            fixture.Game.Users.Add(new UserEntity
            {
                Uuid = fixture.UserId, Mcid = "Tester", GlobalIp = "127.0.0.1",
                JoinDate = fixture.Clock.GetUtcNow().UtcDateTime, LastJoinDate = fixture.Clock.GetUtcNow().UtcDateTime,
                CreatedAt = fixture.Clock.GetUtcNow().UtcDateTime, UpdatedAt = fixture.Clock.GetUtcNow().UtcDateTime,
                CreatedBy = fixture.UserId, UpdatedBy = fixture.UserId,
            });
            await fixture.Game.SaveChangesAsync();
            return fixture;
        }

        public async ValueTask DisposeAsync()
        {
            await Game.DisposeAsync();
            await Management.DisposeAsync();
            await gameConnection.DisposeAsync();
            await managementConnection.DisposeAsync();
        }
    }
}
