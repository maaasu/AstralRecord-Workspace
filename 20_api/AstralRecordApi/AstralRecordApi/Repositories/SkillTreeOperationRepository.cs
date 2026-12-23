using System.Data;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Options;
using AstralRecordApi.Services;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

/// <summary>Pluginのアカウント処理権限と同じ保存境界でWeb変更要求を確定します。</summary>
public sealed partial class SkillTreeOperationRepository(AstralRecordDbContext dbContext, INetworkRuntimeService networkRuntimeService, ServerBoostScope? serverBoostScope = null) : ISkillTreeOperationRepository
{
    private readonly ServerBoostScope boostScope = serverBoostScope ?? ServerBoostScope.Legacy;
    private static readonly TimeSpan RuntimeTtl = TimeSpan.FromSeconds(45);
    private static readonly TimeSpan LeaseTtl = TimeSpan.FromSeconds(30);
    private static readonly TimeSpan OperationTtl = TimeSpan.FromDays(7);
    private static readonly string[] ActiveStatuses = [SkillTreeOperationStatuses.PendingOnline, SkillTreeOperationStatuses.PendingOffline, SkillTreeOperationStatuses.Claimed];
    private const string SupportedCompatibility = "skilltree-operation-v1";
    private const string BatchCompatibility = "skilltree-operation-v2";
    private const int MaxViewJsonLength = 512 * 1024;
    internal const string ViewConfirmationReason = "最後に参加したサーバーではWeb編集用の情報を確定しません。スキルツリーの編集に対応したサーバーに一度参加して退出してから、再取得してください。";

    // 本番DbContextのEnableRetryOnFailureとユーザーtransactionを同じ再実行境界に置く。
    private Task<T> ExecuteRuntimeTransactionAsync<T>(Func<Task<T>> action) =>
        dbContext.Database.CreateExecutionStrategy().ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            return await action();
        });

    public Task<string?> GetDefinitionAsync(string generationId) => dbContext.SkillTreeDefinitionGenerations
        .Where(x => x.DefinitionGenerationId == generationId).Select(x => (string?)x.CanonicalSnapshotJson).SingleOrDefaultAsync();

    public Task<SkillTreeServerRuntimeResponse?> RegisterServerAsync(string serverId, SkillTreeServerRegistrationRequest request) =>
        ExecuteRuntimeTransactionAsync(() => RegisterServerCoreAsync(serverId, request));

    private async Task<SkillTreeServerRuntimeResponse?> RegisterServerCoreAsync(string serverId, SkillTreeServerRegistrationRequest request)
    {
        if (!ValidServer(serverId) || request.ServerSessionId == Guid.Empty || request.ServerStartedAtUtc == default || request.PublicationRevision < 1
            || !ValidHash(request.DefinitionGenerationId) || string.IsNullOrWhiteSpace(request.PluginVersion)
            || request.PluginVersion.Length > 100 || request.CompatibilityVersion?.Length > 100
            || !MatchesGeneration(request.DefinitionGenerationId, request.CanonicalSnapshotJson)) return null;
        await using var tx = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
        var isSqlServer = dbContext.Database.IsSqlServer();
        var runtime = isSqlServer
            ? await dbContext.SkillTreeServerRuntimes.FromSqlInterpolated($"SELECT * FROM [dbo].[skilltree_server_runtime] WITH (UPDLOCK,HOLDLOCK) WHERE [server_id] = {serverId}").SingleOrDefaultAsync()
            : await dbContext.SkillTreeServerRuntimes.FindAsync(serverId);
        // 大小を区別しない照合順序では別表記の既存行を取得するため、更新前に表記の一致を確認する。
        if (runtime is not null && !string.Equals(runtime.ServerId, serverId, StringComparison.Ordinal)) return null;
        // SQL Server 以外は大小を区別して検索するため、別表記の行を作らないように候補を確認する。
        // SQL Server では表全体の範囲ロックが同時起動時のデッドロックを招くので、上の UPDLOCK 取得に任せる。
        if (!isSqlServer)
        {
            var normalizedServerId = serverId.ToLowerInvariant();
            var matchingServerIds = await dbContext.SkillTreeServerRuntimes
                .Where(x => x.ServerId.ToLower() == normalizedServerId).Select(x => x.ServerId).ToListAsync();
            if (matchingServerIds.Any(id => !string.Equals(id, serverId, StringComparison.Ordinal))) return null;
        }
        if (runtime is not null && runtime.ServerSessionId != request.ServerSessionId
            && request.ServerStartedAtUtc <= runtime.ServerStartedAtUtc) return null;
        if (runtime is not null && runtime.ServerSessionId == request.ServerSessionId
            && (request.PublicationRevision < runtime.PublicationRevision
                || request.PublicationRevision == runtime.PublicationRevision && runtime.DefinitionGenerationId != request.DefinitionGenerationId)) return null;
        var patchCatalog = await ReadPatchCatalogForUpdateAsync();
        var generation = await dbContext.SkillTreeDefinitionGenerations.FindAsync(request.DefinitionGenerationId);
        if (generation is null)
            dbContext.SkillTreeDefinitionGenerations.Add(new() { DefinitionGenerationId = request.DefinitionGenerationId, CanonicalSnapshotJson = request.CanonicalSnapshotJson,
                CreatedAtUtc = DateTime.UtcNow, IntroducedAfterPatchVersion = patchCatalog.Select(x => x.PatchVersion ?? 0).DefaultIfEmpty(0).Max() });
        else if (generation.CanonicalSnapshotJson != request.CanonicalSnapshotJson) return null;
        if (runtime is null)
        {
            runtime = new() { ServerId = serverId };
            dbContext.SkillTreeServerRuntimes.Add(runtime);
        }
        runtime.ServerSessionId = request.ServerSessionId;
        runtime.ServerStartedAtUtc = request.ServerStartedAtUtc;
        runtime.PublicationRevision = request.PublicationRevision;
        runtime.PluginVersion = request.PluginVersion.Trim();
        runtime.CompatibilityVersion = request.CompatibilityVersion ?? "";
        runtime.DefinitionGenerationId = request.DefinitionGenerationId;
        runtime.Ready = request.Ready && (request.CompatibilityVersion == SupportedCompatibility || request.CompatibilityVersion == BatchCompatibility);
        runtime.WebServerBoostReady = runtime.Ready && request.WebServerBoostReady == true;
        runtime.LastSeenUtc = DateTime.UtcNow;
        await dbContext.SaveChangesAsync();
        await tx.CommitAsync();
        return Runtime(runtime);
    }

    public async Task<SkillTreeServerRuntimeResponse?> HeartbeatServerAsync(string serverId, SkillTreeServerHeartbeatRequest request)
    {
        var now = DateTime.UtcNow;
        var webServerBoostReady = request.Ready && request.WebServerBoostReady == true;
        var count = await dbContext.SkillTreeServerRuntimes.Where(x => x.ServerId == serverId && x.ServerSessionId == request.ServerSessionId
                && x.DefinitionGenerationId == request.DefinitionGenerationId && (x.CompatibilityVersion == SupportedCompatibility || x.CompatibilityVersion == BatchCompatibility))
            .ExecuteUpdateAsync(s => s.SetProperty(x => x.LastSeenUtc, now)
                .SetProperty(x => x.Ready, request.Ready)
                .SetProperty(x => x.WebServerBoostReady, webServerBoostReady));
        if (count == 0) return null;
        var runtime = await dbContext.SkillTreeServerRuntimes.AsNoTracking().SingleAsync(x => x.ServerId == serverId);
        return Runtime(runtime);
    }

    public Task<SkillTreeEditorResponse?> RegisterPlayerViewAsync(string serverId, Guid accountId, SkillTreePlayerViewRegistrationRequest request) =>
        ExecuteRuntimeTransactionAsync(async () =>
        {
            var registered = await RegisterPlayerViewCoreAsync(serverId, accountId, request);
            return registered.HasValue ? await BuildEditorAsync(registered.Value.Account, registered.Value.State) : null;
        });

    public Task<bool> RegisterPlayerViewAckAsync(string serverId, Guid accountId, SkillTreePlayerViewRegistrationRequest request) =>
        ExecuteRuntimeTransactionAsync(async () => await RegisterPlayerViewCoreAsync(serverId, accountId, request) is not null);

    private async Task<(AccountEntity Account, AccountSkillTreeStateEntity? State)?> RegisterPlayerViewCoreAsync(string serverId, Guid accountId, SkillTreePlayerViewRegistrationRequest request)
    {
        if (accountId == Guid.Empty || !IsValidView(request)) return null;
        await using var tx = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
        var account = await LockAccountAsync(accountId);
        var runtime = await VerifyRuntimeAsync(serverId, request.ServerSessionId);
        var owner = await MatchingSessionAsync(accountId, serverId, request.ServerSessionId, request.AccountSessionId, request.AccountLeaseToken);
        if (account is null || runtime is null || owner is null || runtime.DefinitionGenerationId != request.DefinitionGenerationId) return null;
        var state = await dbContext.AccountSkillTreeStates.SingleOrDefaultAsync(x => x.AccountId == accountId && !x.IsDeleted);
        if ((state?.Version ?? 0) != request.PlayerStateVersion || state?.DefinitionGenerationId != request.DefinitionGenerationId
            || request.ViewSequence <= owner.ViewSequence) return null;
        owner.ViewSequence = request.ViewSequence;
        owner.ExpiresAtUtc = DateTime.UtcNow + RuntimeTtl;
        await UpsertViewAsync(runtime, accountId, request.PlayerStateVersion, request.EvaluationFingerprint, request.EditEligible, request.View, DateTime.UtcNow);
        var view = await dbContext.SkillTreeServerPlayerViews.FindAsync(serverId, accountId);
        view!.AccountSessionId = owner.AccountSessionId;
        view.OfflineConfirmed = false;
        await dbContext.SkillTreeOperations.Where(x => x.AccountId == accountId && x.TargetServerId != serverId && ActiveStatuses.Contains(x.Status))
            .ExecuteUpdateAsync(s => s.SetProperty(x => x.Status, SkillTreeOperationStatuses.ReconfirmationRequired)
                .SetProperty(x => x.Reason, "参加先が変わったため再確認してください。").SetProperty(x => x.CompletedAtUtc, DateTime.UtcNow)
                .SetProperty(x => x.LeaseTokenHash, (string?)null));
        await dbContext.SaveChangesAsync();
        await tx.CommitAsync();
        return (account, state);
    }

    public async Task<SkillTreeEditorResponse?> GetEditorAsync(Guid accountId, Guid actorUserId, string? targetServerId = null)
    {
        var account = await dbContext.Accounts.AsNoTracking().SingleOrDefaultAsync(x => x.Uuid == accountId && !x.IsDeleted && x.UserId == actorUserId);
        if (account is null) return null;
        var state = await dbContext.AccountSkillTreeStates.AsNoTracking().SingleOrDefaultAsync(x => x.AccountId == accountId && !x.IsDeleted);
        return await BuildEditorAsync(account, state);
    }

    public Task<SkillTreeOperationResponse?> CreateAsync(Guid accountId, SkillTreeOperationCreateRequest request) =>
        ExecuteRuntimeTransactionAsync(() => CreateCoreAsync(accountId, request));

    private async Task<SkillTreeOperationResponse?> CreateCoreAsync(Guid accountId, SkillTreeOperationCreateRequest request)
    {
        if (!ValidOperation(request)) return null;
        await using var tx = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
        var account = await LockAccountAsync(accountId);
        if (account is null || account.UserId != request.ActorUserId) return null;
        var hash = Hash(JsonSerializer.Serialize(request));
        var existing = await dbContext.SkillTreeOperations.SingleOrDefaultAsync(x => x.OperationId == request.OperationId);
        if (existing is not null) return existing.AccountId == accountId && existing.RequestHash == hash ? Map(existing) : null;
        var state = await dbContext.AccountSkillTreeStates.SingleOrDefaultAsync(x => x.AccountId == accountId && !x.IsDeleted);
        var editor = await BuildEditorAsync(account, state);
        if (!editor.CanEdit || editor.Connection.ServerId != request.TargetServerId
            || editor.GenerationId != request.ExpectedDefinitionGenerationId || editor.StateRevision != request.ExpectedPlayerStateVersion
            || await dbContext.SkillTreeOperations.AnyAsync(x => x.AccountId == accountId && ActiveStatuses.Contains(x.Status))) return null;
        var view = await dbContext.SkillTreeServerPlayerViews.FindAsync(request.TargetServerId, accountId);
        if (view is null) return null;
        if (request.Action == "BATCH" && !editor.SupportsBatch) return null;
        var now = DateTime.UtcNow;
        var item = new SkillTreeOperationEntity
        {
            OperationId = request.OperationId, AccountId = accountId, ActorUserId = request.ActorUserId, RequestHash = hash,
            TargetServerId = request.TargetServerId, ExpectedDefinitionGenerationId = request.ExpectedDefinitionGenerationId,
            ExpectedPlayerStateVersion = request.ExpectedPlayerStateVersion, ExpectedEvaluationFingerprint = view.EvaluationFingerprint,
            Action = request.Action, NodeId = request.NodeId.Trim(), SourceClassId = BlankToNull(request.SourceClassId),
            SelectedStatus = request.SelectedStatus,
            ChangesJson = request.Changes is null ? null : JsonSerializer.Serialize(request.Changes),
            Status = editor.Connection.Status == "online" ? SkillTreeOperationStatuses.PendingOnline : SkillTreeOperationStatuses.PendingOffline,
            CreatedAtUtc = now, ExpiresAtUtc = now + OperationTtl,
        };
        dbContext.SkillTreeOperations.Add(item);
        await dbContext.SaveChangesAsync();
        await tx.CommitAsync();
        return Map(item);
    }

    public async Task<SkillTreeOperationResponse?> FindAsync(Guid accountId, Guid operationId, Guid actorUserId)
    {
        if (!await dbContext.Accounts.AnyAsync(x => x.Uuid == accountId && x.UserId == actorUserId && !x.IsDeleted)) return null;
        await ExpireAsync(accountId);
        var item = await dbContext.SkillTreeOperations.AsNoTracking().SingleOrDefaultAsync(x => x.AccountId == accountId && x.OperationId == operationId && x.ActorUserId == actorUserId);
        return item is null ? null : Map(item);
    }

    public Task<SkillTreeOperationResponse?> CancelAsync(Guid accountId, Guid operationId, Guid actorUserId) =>
        ExecuteRuntimeTransactionAsync(() => CancelCoreAsync(accountId, operationId, actorUserId));

    private async Task<SkillTreeOperationResponse?> CancelCoreAsync(Guid accountId, Guid operationId, Guid actorUserId)
    {
        await using var tx = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
        var account = await LockAccountAsync(accountId);
        if (account is null || account.UserId != actorUserId) return null;
        var item = await dbContext.SkillTreeOperations.SingleOrDefaultAsync(x => x.AccountId == accountId && x.OperationId == operationId && x.ActorUserId == actorUserId);
        if (item is null) return null;
        if (SkillTreeOperationStatuses.IsActive(item.Status))
        {
            item.Status = SkillTreeOperationStatuses.Canceled;
            item.Reason = "ユーザーが取消しました。";
            item.CompletedAtUtc = DateTime.UtcNow;
            item.LeaseTokenHash = null;
            item.LeaseExpiresAtUtc = null;
            await dbContext.SaveChangesAsync();
        }
        await tx.CommitAsync();
        return Map(item);
    }

    public async Task<IReadOnlyList<SkillTreeOperationResponse>?> GetClaimableAsync(string serverId, Guid serverSessionId, Guid accountId)
    {
        var runtime = await VerifyRuntimeAsync(serverId, serverSessionId);
        var owner = await ActiveSessionAsync(accountId);
        if (runtime is null || owner?.ServerId != serverId || owner.ServerSessionId != serverSessionId) return null;
        await ExpireAsync(accountId);
        var rows = await dbContext.SkillTreeOperations.AsNoTracking().Where(x => x.AccountId == accountId && x.TargetServerId == serverId
            && (x.Status == SkillTreeOperationStatuses.PendingOnline || x.Status == SkillTreeOperationStatuses.PendingOffline)).ToListAsync();
        return rows.Select(Map).ToArray();
    }

    public Task<SkillTreeOperationClaimResponse?> ClaimAsync(string serverId, Guid operationId, SkillTreeOperationClaimRequest request) =>
        ExecuteRuntimeTransactionAsync(() => ClaimCoreAsync(serverId, operationId, request));

    private async Task<SkillTreeOperationClaimResponse?> ClaimCoreAsync(string serverId, Guid operationId, SkillTreeOperationClaimRequest request)
    {
        await using var tx = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
        if (await LockAccountAsync(request.AccountId) is null) return null;
        var runtime = await VerifyRuntimeAsync(serverId, request.ServerSessionId);
        var owner = await MatchingSessionAsync(request.AccountId, serverId, request.ServerSessionId, request.AccountSessionId, request.AccountLeaseToken);
        if (runtime is null || owner is null) return null;
        var view = await CurrentViewAsync(runtime, request.AccountId);
        if (view is null || view.AccountSessionId != owner.AccountSessionId) return null;
        var item = await dbContext.SkillTreeOperations.SingleOrDefaultAsync(x => x.OperationId == operationId && x.AccountId == request.AccountId && x.TargetServerId == serverId);
        if (item is null || item.ExpiresAtUtc <= DateTime.UtcNow
            || item.Status is not (SkillTreeOperationStatuses.PendingOnline or SkillTreeOperationStatuses.PendingOffline)) return null;
        if (item.Action == "BATCH" && (runtime.CompatibilityVersion != BatchCompatibility || GetDecimalProperty(view.ViewJson, "editorVersion") != 2)) return null;
        if (item.ExpectedDefinitionGenerationId != runtime.DefinitionGenerationId || item.ExpectedPlayerStateVersion != view.PlayerStateVersion
            || item.ExpectedEvaluationFingerprint != view.EvaluationFingerprint || !view.EditEligible)
        {
            item.Status = SkillTreeOperationStatuses.ReconfirmationRequired;
            item.Reason = "定義、状態、残高、条件または現在地が変わりました。";
            item.CompletedAtUtc = DateTime.UtcNow;
            await dbContext.SaveChangesAsync();
            await tx.CommitAsync();
            return null;
        }
        var token = Convert.ToHexString(RandomNumberGenerator.GetBytes(32)).ToLowerInvariant();
        item.Status = SkillTreeOperationStatuses.Claimed;
        item.ClaimedServerSessionId = request.ServerSessionId;
        item.ClaimedAccountSessionId = owner.AccountSessionId;
        item.LeaseTokenHash = Hash(token);
        item.LeaseExpiresAtUtc = DateTime.UtcNow + LeaseTtl;
        await dbContext.SaveChangesAsync();
        await tx.CommitAsync();
        return new() { LeaseToken = token, LeaseExpiresAtUtc = item.LeaseExpiresAtUtc.Value, Operation = Map(item) };
    }

    public async Task<bool> ValidateRuntimeStateSaveAsync(Guid accountId, string serverId, Guid serverSessionId, string definitionGenerationId, Guid accountSessionId, string accountLeaseToken, bool allowCapturedDrain = false)
    {
        if (!ValidServer(serverId) || !ValidHash(definitionGenerationId)) return false;
        var runtime = await VerifyRuntimeAsync(serverId, serverSessionId);
        if (runtime is null) return false;
        var owner = await MatchingSessionAsync(accountId, serverId, serverSessionId, accountSessionId, accountLeaseToken);
        if (owner is not null) return owner.DefinitionGenerationId == definitionGenerationId;
        if (!allowCapturedDrain) return false;
        // An expired lease is never proof of logout. During the edit drain only,
        // an exact pre-edit, still-open account session may finish its snapshot.
        var userUuid = await dbContext.Accounts.AsNoTracking().Where(x => x.Uuid == accountId)
            .Select(x => (Guid?)x.UserId).SingleOrDefaultAsync();
        if (!userUuid.HasValue || !await PlayerAdminEditWriteGuard.AllowsCapturedRuntimeFinalizationAsync(
                dbContext, accountId, userUuid.Value, serverId, serverSessionId,
                accountSessionId, accountLeaseToken)) return false;
        return await SkillTreeSessionReads.Query(dbContext).AsNoTracking().AnyAsync(x =>
            x.AccountSessionId == accountSessionId && x.AccountId == accountId
            && x.DefinitionGenerationId == definitionGenerationId);
    }

    public async Task<bool> CompleteFromSnapshotAsync(Guid accountId, PlayerStateSkillTreeOperationSection section, DateTime now)
    {
        now = DateTime.UtcNow;
        if (dbContext.Database.CurrentTransaction is null) throw new InvalidOperationException("Operation completion requires the player-state transaction.");
        if (await LockAccountAsync(accountId) is null || section.OperationId == Guid.Empty || string.IsNullOrWhiteSpace(section.LeaseToken)
            || !ValidHash(section.FinalEvaluationFingerprint)
            || section.FinalStatus is not (SkillTreeOperationStatuses.Applied or SkillTreeOperationStatuses.ReconfirmationRequired or SkillTreeOperationStatuses.Failed or SkillTreeOperationStatuses.Canceled)) return false;
        var item = await dbContext.SkillTreeOperations.SingleOrDefaultAsync(x => x.OperationId == section.OperationId && x.AccountId == accountId);
        var runtime = await VerifyRuntimeAsync(section.ServerId, section.ServerSessionId);
        var owner = await ActiveSessionAsync(accountId);
        if (item is null || runtime is null || owner is null || owner.ServerId != section.ServerId || owner.ServerSessionId != section.ServerSessionId
            || item.ClaimedAccountSessionId != owner.AccountSessionId || item.Status != SkillTreeOperationStatuses.Claimed
            || item.ClaimedServerSessionId != section.ServerSessionId || item.LeaseExpiresAtUtc is null || item.LeaseExpiresAtUtc <= now
            || item.ExpiresAtUtc <= now || !FixedEquals(item.LeaseTokenHash, Hash(section.LeaseToken))) return false;
        var state = await dbContext.AccountSkillTreeStates.SingleOrDefaultAsync(x => x.AccountId == accountId && !x.IsDeleted);
        if ((state?.Version ?? 0) != section.FinalPlayerStateVersion) return false;
        if (section.FinalStatus == SkillTreeOperationStatuses.Applied
            && (state?.DefinitionGenerationId != section.DefinitionGenerationId || runtime.DefinitionGenerationId != section.DefinitionGenerationId
                || item.ExpectedDefinitionGenerationId != section.DefinitionGenerationId
                || section.FinalPlayerStateVersion != item.ExpectedPlayerStateVersion + 1)) return false;
        if (section.EvaluatedView.HasValue && IsViewPayload(section.EvaluatedView.Value) && state is not null)
        {
            await UpsertViewAsync(runtime, accountId, state.Version, section.FinalEvaluationFingerprint, true, section.EvaluatedView.Value, now);
            var view = await dbContext.SkillTreeServerPlayerViews.FindAsync(runtime.ServerId, accountId);
            view!.AccountSessionId = owner.AccountSessionId;
            view.OfflineConfirmed = false;
        }
        item.Status = section.FinalStatus;
        item.Reason = BlankToNull(section.FailureReason);
        item.CompletedAtUtc = now;
        item.LeaseTokenHash = null;
        item.LeaseExpiresAtUtc = null;
        return true;
    }

    private async Task<SkillTreeEditorResponse> BuildEditorAsync(AccountEntity account, AccountSkillTreeStateEntity? state)
    {
        await ExpireAsync(account.Uuid);
        var owner = await ActiveSessionAsync(account.Uuid);
        var networkPresence = networkRuntimeService.GetPlayers().FirstOrDefault(x => x.Uuid == account.UserId);
        var selected = owner?.ServerId ?? await dbContext.SkillTreeServerPlayerViews.AsNoTracking()
            .Where(x => x.AccountId == account.Uuid).OrderByDescending(x => x.LastSeenUtc).Select(x => x.ServerId).FirstOrDefaultAsync();
        var runtime = selected is null ? null : await CurrentRuntimeAsync(selected);
        var view = selected is null ? null : await dbContext.SkillTreeServerPlayerViews.AsNoTracking().SingleOrDefaultAsync(x => x.ServerId == selected && x.AccountId == account.Uuid);
        var online = owner is not null && runtime?.ServerSessionId == owner.ServerSessionId && view?.AccountSessionId == owner.AccountSessionId
            && view.ServerSessionId == owner.ServerSessionId && view.LastSeenUtc >= DateTime.UtcNow - RuntimeTtl && view.DefinitionGenerationId == runtime.DefinitionGenerationId;
        var offline = owner is null && networkPresence is null && view?.OfflineConfirmed == true;
        // 保存済みの案には稼働中serverを要求しない。確定権限はclaim時に別途検証する。
        var batchCompatibility = runtime?.CompatibilityVersion;
        if (offline && batchCompatibility is null && selected is not null)
            batchCompatibility = await dbContext.SkillTreeServerRuntimes.AsNoTracking()
                .Where(x => x.ServerId == selected).Select(x => x.CompatibilityVersion).SingleOrDefaultAsync();
        var usable = (online || offline) && view is not null && state?.DefinitionGenerationId == view.DefinitionGenerationId && state.Version == view.PlayerStateVersion;
        if (offline && usable && (account.UpdatedAt > view!.LastSeenUtc
            || await dbContext.InventoryEntries.AnyAsync(entry => entry.UpdatedAt > view.LastSeenUtc
                && dbContext.Inventories.Any(inventory => inventory.InventoryId == entry.InventoryId && inventory.AccountId == account.Uuid))))
            usable = false;
        // Dev2はviewを確定しないため、参加でPaperのOfflineConfirmedが外れたままになる。確定できるserverへの参加を案内する。
        var requiresViewConfirmation = owner is null && networkPresence is null && !usable && view is { OfflineConfirmed: false }
            && await dbContext.SkillTreeAccountSessions.AsNoTracking().Where(x => x.AccountId == account.Uuid)
                .OrderByDescending(x => x.CreatedAtUtc).Select(x => x.ServerId).FirstOrDefaultAsync() is { } lastServer
            && lastServer != selected;
        var status = online ? "online" : offline ? "offline" : owner is not null ? "stale" : "unknown";
        var pending = await dbContext.SkillTreeOperations.AsNoTracking().Where(x => x.AccountId == account.Uuid && ActiveStatuses.Contains(x.Status)).OrderByDescending(x => x.CreatedAtUtc).ToListAsync();
        // Plugin が view を送信しないサーバー（Minestom 等）またはオフライン未確定時は、DB の正本定義と保存データから直接表示を組み立てる。
        // 既に Plugin が view を送信した進行中セッションが期限切れになった場合（stale）は、旧契約どおり未確認扱いを維持する。
        DirectViewResult? direct = null;
        if (!usable && !(owner is not null && owner.ViewSequence > 0))
        {
            var preferredGeneration = state?.DefinitionGenerationId ?? owner?.DefinitionGenerationId ?? runtime?.DefinitionGenerationId;
            direct = await TryBuildDirectViewAsync(account, state, preferredGeneration);
        }
        if (direct is not null)
        {
            var directStatus = owner is not null && runtime?.ServerSessionId == owner.ServerSessionId ? "online"
                : owner is null && networkPresence is null ? "offline" : status;
            return new()
            {
                AccountId = account.Uuid, AccountName = account.AccountName,
                CurrentClassId = direct.CurrentClassId,
                GenerationId = direct.GenerationId,
                StateRevision = state?.Version ?? 0, CanEdit = false,
                SupportsBatch = false,
                HasFreshState = false, BalanceKind = "SAVED",
                RequiresViewConfirmation = requiresViewConfirmation,
                Reason = requiresViewConfirmation ? ViewConfirmationReason : DirectViewReadOnlyReason,
                Connection = new()
                {
                    Status = directStatus, ServerId = owner?.ServerId ?? selected, CanEdit = false,
                    ObservedAtUtc = directStatus == "online" ? DateTime.UtcNow : state?.UpdatedAt ?? account.UpdatedAt,
                },
                Tree = direct.Tree,
                Points = direct.Points,
                RelockGoldCost = direct.RelockGoldCost,
                PendingOperation = pending.Select(Map).FirstOrDefault(), PendingOperations = pending.Select(Map).ToArray(),
            };
        }
        return new()
        {
            AccountId = account.Uuid, AccountName = account.AccountName,
            CurrentClassId = (usable ? BlankToNull(GetStringProperty(view?.ViewJson, "currentClassId")) : null) ?? account.ClassId,
            GenerationId = usable ? view?.DefinitionGenerationId : null,
            StateRevision = state?.Version ?? 0, CanEdit = usable && (offline || view!.EditEligible),
            SupportsBatch = batchCompatibility == BatchCompatibility && GetDecimalProperty(view?.ViewJson, "editorVersion") == 2,
            HasFreshState = online && usable, BalanceKind = usable ? online ? "LIVE" : "SAVED" : "UNKNOWN",
            RequiresViewConfirmation = requiresViewConfirmation,
            Reason = usable && batchCompatibility == BatchCompatibility && GetDecimalProperty(view?.ViewJson, "editorVersion") != 2 ? "一括編集の情報を更新するため、一度ゲームに参加してから再取得してください。" : requiresViewConfirmation ? ViewConfirmationReason : !usable ? "サーバーの更新待ち、または状態の再確認が必要です。" : online && !view!.EditEligible ? "拠点またはスキルツリーワールドで編集してください。" : null,
            Connection = new()
            {
                Status = status, ServerId = selected, CanEdit = online && view!.EditEligible,
                ChannelName = online ? GetStringProperty(view?.ViewJson, "channelName") : null,
                WorldName = online ? GetNestedString(view?.ViewJson, "location", "worldDisplayName") : null,
                X = online ? GetNestedDouble(view?.ViewJson, "location", "x") : null,
                Y = online ? GetNestedDouble(view?.ViewJson, "location", "y") : null,
                Z = online ? GetNestedDouble(view?.ViewJson, "location", "z") : null,
                ObservedAtUtc = view?.LastSeenUtc,
            },
            Tree = usable ? GetProperty(view?.ViewJson, "tree") : null,
            Points = usable ? GetProperty(view?.ViewJson, "points") : null,
            RelockGoldCost = usable ? GetDecimalProperty(view?.ViewJson, "relockGoldCost") : null,
            PendingOperation = pending.Select(Map).FirstOrDefault(), PendingOperations = pending.Select(Map).ToArray(),
        };
    }

    private async Task<SkillTreeServerPlayerViewEntity?> CurrentViewAsync(SkillTreeServerRuntimeEntity runtime, Guid accountId)
    {
        var view = await dbContext.SkillTreeServerPlayerViews.SingleOrDefaultAsync(x => x.ServerId == runtime.ServerId && x.AccountId == accountId);
        return view is not null && view.ServerSessionId == runtime.ServerSessionId && view.DefinitionGenerationId == runtime.DefinitionGenerationId
            && view.LastSeenUtc >= DateTime.UtcNow - RuntimeTtl ? view : null;
    }

    private async Task UpsertViewAsync(SkillTreeServerRuntimeEntity runtime, Guid accountId, int version, string fingerprint, bool eligible, JsonElement view, DateTime now)
    {
        var item = await dbContext.SkillTreeServerPlayerViews.FindAsync(runtime.ServerId, accountId);
        if (item is null) { item = new() { ServerId = runtime.ServerId, AccountId = accountId }; dbContext.SkillTreeServerPlayerViews.Add(item); }
        item.ServerSessionId = runtime.ServerSessionId;
        item.DefinitionGenerationId = runtime.DefinitionGenerationId;
        item.PlayerStateVersion = version;
        item.EvaluationFingerprint = fingerprint;
        item.EditEligible = eligible;
        item.ViewJson = view.GetRawText();
        item.LastSeenUtc = now;
    }

    private async Task<SkillTreeServerRuntimeEntity?> CurrentRuntimeAsync(string serverId)
    {
        var runtime = await dbContext.SkillTreeServerRuntimes.SingleOrDefaultAsync(x => x.ServerId == serverId);
        return IsReadyAndCurrent(runtime, DateTime.UtcNow) ? runtime : null;
    }
    private async Task<SkillTreeServerRuntimeEntity?> VerifyRuntimeAsync(string serverId, Guid sessionId)
    {
        var runtime = await CurrentRuntimeAsync(serverId);
        return runtime?.ServerSessionId == sessionId ? runtime : null;
    }
    private async Task ExpireAsync(Guid accountId)
    {
        var now = DateTime.UtcNow;
        await dbContext.SkillTreeOperations.Where(x => x.AccountId == accountId && ActiveStatuses.Contains(x.Status) && x.ExpiresAtUtc <= now)
            .ExecuteUpdateAsync(s => s.SetProperty(x => x.Status, SkillTreeOperationStatuses.Expired).SetProperty(x => x.CompletedAtUtc, now));
        await dbContext.SkillTreeOperations.Where(x => x.AccountId == accountId && x.Status == SkillTreeOperationStatuses.Claimed && x.LeaseExpiresAtUtc <= now)
            .ExecuteUpdateAsync(s => s.SetProperty(x => x.Status, SkillTreeOperationStatuses.ReconfirmationRequired).SetProperty(x => x.CompletedAtUtc, now).SetProperty(x => x.LeaseTokenHash, (string?)null));
    }
    internal static bool IsReadyAndCurrent(SkillTreeServerRuntimeEntity? runtime, DateTime nowUtc) =>
        runtime is { Ready: true } && (runtime.CompatibilityVersion == SupportedCompatibility
            || runtime.CompatibilityVersion == BatchCompatibility) && runtime.LastSeenUtc >= nowUtc - RuntimeTtl;
    internal static bool IsWebServerBoostReadyAndCurrent(SkillTreeServerRuntimeEntity? runtime, DateTime nowUtc) =>
        IsReadyAndCurrent(runtime, nowUtc) && runtime!.WebServerBoostReady;
    private static bool ValidServer(string? value) => !string.IsNullOrWhiteSpace(value) && value.Length <= 64 && value == value.Trim();
    private static bool ValidHash(string? value) => value?.Length == 64 && value.All(c => c is >= '0' and <= '9' or >= 'a' and <= 'f');
    private static bool MatchesGeneration(string id, string json)
    {
        if (string.IsNullOrWhiteSpace(json) || json.Length > 4 * 1024 * 1024 || id != Hash(json)) return false;
        try { using var doc = JsonDocument.Parse(json); return doc.RootElement.ValueKind == JsonValueKind.Object; } catch (JsonException) { return false; }
    }
    private static bool ValidOperation(SkillTreeOperationCreateRequest request)
    {
        if (request.OperationId == Guid.Empty || request.ActorUserId == Guid.Empty
            || !ValidServer(request.TargetServerId) || !ValidHash(request.ExpectedDefinitionGenerationId)
            || request.ExpectedPlayerStateVersion < 0 || request.SourceClassId?.Length > 100
            || !ValidSelectedStatus(request.Action, request.SelectedStatus))
            return false;

        if (request.Action != "BATCH")
            return (request.Action is "UNLOCK" or "RELOCK") && request.Changes is null
                && !string.IsNullOrWhiteSpace(request.NodeId) && request.NodeId.Trim().Length <= 200;

        return request.NodeId == "batch" && request.Changes is { Count: >= 1 and <= 512 } changes
            && changes.All(change => change is not null && (change.Action is "UNLOCK" or "RELOCK")
                && !string.IsNullOrWhiteSpace(change.NodeId) && change.NodeId.Trim().Length <= 200
                && change.SourceClassId?.Length is not > 100 && ValidSelectedStatus(change.Action, change.SelectedStatus))
            && changes.Select(change => change.NodeId.Trim()).Distinct(StringComparer.OrdinalIgnoreCase).Count() == changes.Count;
    }

    private static bool ValidSelectedStatus(string action, string? status) =>
        status is null || action == "UNLOCK" && status.Length is > 0 and <= 64 && status == status.Trim();
    private static bool IsValidView(SkillTreePlayerViewRegistrationRequest x) => x.ServerSessionId != Guid.Empty && ValidHash(x.DefinitionGenerationId)
        && ValidHash(x.EvaluationFingerprint) && x.PlayerStateVersion >= 0 && IsViewPayload(x.View);
    private static bool IsViewPayload(JsonElement x) => x.ValueKind == JsonValueKind.Object && x.GetRawText().Length <= MaxViewJsonLength
        && x.TryGetProperty("tree", out var tree) && tree.ValueKind == JsonValueKind.Object && x.TryGetProperty("points", out var points) && points.ValueKind == JsonValueKind.Object;
    private static string Hash(string value) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(value))).ToLowerInvariant();
    private static bool FixedEquals(string? left, string right) => left is not null && CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(left), Encoding.UTF8.GetBytes(right));
    private static string? BlankToNull(string? value) => string.IsNullOrWhiteSpace(value) ? null : value.Trim();
    private SkillTreeServerRuntimeResponse Runtime(SkillTreeServerRuntimeEntity x) => new()
    {
        ServerId = x.ServerId,
        ServerSessionId = x.ServerSessionId,
        ServerStartedAtUtc = DateTime.SpecifyKind(x.ServerStartedAtUtc, DateTimeKind.Utc),
        PublicationRevision = x.PublicationRevision,
        DefinitionGenerationId = x.DefinitionGenerationId,
        Ready = x.Ready,
        WebServerBoostReady = x.WebServerBoostReady,
        WebServerBoostCanonicalServerId = boostScope.CanonicalId,
        LastSeenUtc = x.LastSeenUtc,
    };
    private static SkillTreeOperationResponse Map(SkillTreeOperationEntity x) => new() { OperationId = x.OperationId, AccountId = x.AccountId, TargetServerId = x.TargetServerId, ExpectedDefinitionGenerationId = x.ExpectedDefinitionGenerationId, ExpectedPlayerStateVersion = x.ExpectedPlayerStateVersion, ExpectedEvaluationFingerprint = x.ExpectedEvaluationFingerprint, Action = x.Action, NodeId = x.NodeId, SourceClassId = x.SourceClassId, SelectedStatus = x.SelectedStatus, Changes = x.ChangesJson is null ? null : JsonSerializer.Deserialize<SkillTreeOperationChange[]>(x.ChangesJson), Status = x.Status, Reason = x.Reason, CreatedAtUtc = x.CreatedAtUtc, ExpiresAtUtc = x.ExpiresAtUtc, CompletedAtUtc = x.CompletedAtUtc };
    private static JsonElement? GetProperty(string? json, string name) { if (json is null) return null; try { using var doc = JsonDocument.Parse(json); return doc.RootElement.TryGetProperty(name, out var value) ? value.Clone() : null; } catch (JsonException) { return null; } }
    private static decimal? GetDecimalProperty(string? json, string name) { var value = GetProperty(json, name); return value is { ValueKind: JsonValueKind.Number } && value.Value.TryGetDecimal(out var result) ? result : null; }
    private static string? GetStringProperty(string? json, string name) { var value = GetProperty(json, name); return value is { ValueKind: JsonValueKind.String } ? value.Value.GetString() : null; }
    private static string? GetNestedString(string? json, string parent, string name) { var value = GetProperty(json, parent); return value is { ValueKind: JsonValueKind.Object } && value.Value.TryGetProperty(name, out var nested) && nested.ValueKind == JsonValueKind.String ? nested.GetString() : null; }
    private static double? GetNestedDouble(string? json, string parent, string name) { var value = GetProperty(json, parent); return value is { ValueKind: JsonValueKind.Object } && value.Value.TryGetProperty(name, out var nested) && nested.TryGetDouble(out var number) ? number : null; }
}
