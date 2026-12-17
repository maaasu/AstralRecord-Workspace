using System.Text.Json;
using System.Text.Json.Serialization;

namespace AstralRecordApi.Models;

public static class SkillTreeOperationStatuses
{
    public const string PendingOnline = "PENDING_ONLINE";
    public const string PendingOffline = "PENDING_OFFLINE";
    public const string Claimed = "CLAIMED";
    public const string Applied = "APPLIED";
    public const string ReconfirmationRequired = "RECONFIRMATION_REQUIRED";
    public const string Failed = "FAILED";
    public const string Canceled = "CANCELED";
    public const string Expired = "EXPIRED";

    public static bool IsActive(string status) => status is PendingOnline or PendingOffline or Claimed;
}

public sealed class SkillTreeServerRegistrationRequest
{
    public Guid ServerSessionId { get; init; }
    /// <summary>同一serverIdで単調増加するPlugin起動時刻。旧bootの遅延registerを拒否するfenceです。</summary>
    public DateTime ServerStartedAtUtc { get; init; }
    public long PublicationRevision { get; init; } = 1;
    public required string PluginVersion { get; init; }
    public required string CompatibilityVersion { get; init; }
    public required string DefinitionGenerationId { get; init; }
    /// <summary>Plugin が正規化済みUTF-8 JSONとしてhash化した、表示・判定に必要な完全snapshot。</summary>
    public required string CanonicalSnapshotJson { get; init; }
    public bool Ready { get; init; }
    public bool? WebServerBoostReady { get; init; }
}

public sealed class SkillTreeServerHeartbeatRequest
{
    public Guid ServerSessionId { get; init; }
    public required string DefinitionGenerationId { get; init; }
    public bool Ready { get; init; }
    public bool? WebServerBoostReady { get; init; }
}

public sealed class SkillTreeServerRuntimeResponse
{
    public required string ServerId { get; init; }
    public Guid ServerSessionId { get; init; }
    /// <summary>Pluginが登録した起動時刻。heartbeat受信時刻と区別して新bootを照合する。</summary>
    public DateTime ServerStartedAtUtc { get; init; }
    /// <summary>同一session内で完了したPluginマスタ再読込のrevision。</summary>
    public long PublicationRevision { get; init; }
    public required string DefinitionGenerationId { get; init; }
    public bool Ready { get; init; }
    public bool WebServerBoostReady { get; init; }
    public string? WebServerBoostCanonicalServerId { get; init; }
    public DateTime LastSeenUtc { get; init; }
}

public sealed class SkillTreeOperationCreateRequest
{
    public Guid OperationId { get; init; }
    public Guid ActorUserId { get; init; }
    public required string TargetServerId { get; init; }
    public required string ExpectedDefinitionGenerationId { get; init; }
    public int ExpectedPlayerStateVersion { get; init; }
    /// <summary>Gold、PP/CP、class、条件を含むPlugin評価入力の正規化fingerprintです。</summary>
    /// <summary>後方互換用。APIはPlugin登録済みviewから期待fingerprintを固定し、Web入力を信頼しません。</summary>
    public string? ExpectedEvaluationFingerprint { get; init; }
    public required string Action { get; init; }
    public required string NodeId { get; init; }
    public string? SourceClassId { get; init; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? SelectedStatus { get; init; }
    public IReadOnlyList<SkillTreeOperationChange>? Changes { get; init; }
}
public sealed class SkillTreeOperationChange
{
    public required string Action { get; init; }
    public required string NodeId { get; init; }
    public string? SourceClassId { get; init; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? SelectedStatus { get; init; }
}

/// <summary>
/// 実際にロード済みの Plugin が評価した表示情報。Web はこの値から変更案を見積もり、確定時には Plugin が既存条件・費用を再検証します。
/// </summary>
public sealed class SkillTreePlayerViewRegistrationRequest
{
    public Guid AccountSessionId { get; init; }
    public string AccountLeaseToken { get; init; } = "";
    public long ViewSequence { get; init; }
    public Guid ServerSessionId { get; init; }
    public required string DefinitionGenerationId { get; init; }
    public int PlayerStateVersion { get; init; }
    public required string EvaluationFingerprint { get; init; }
    /// <summary>拠点またはスキルツリーワールドでのみ true。位置判定は Plugin が正本です。</summary>
    public bool EditEligible { get; init; }
    /// <summary>Pluginが明示logoutを確認したcached viewだけoffline案に利用できます。</summary>
    public bool OfflineConfirmed { get; init; }
    /// <summary>tree, points, relockGoldCost, connection を含む Plugin 評価済み JSON。</summary>
    public JsonElement View { get; init; }
}

public sealed class SkillTreeOperationResponse
{
    public Guid OperationId { get; init; }
    public Guid AccountId { get; init; }
    public required string TargetServerId { get; init; }
    public required string ExpectedDefinitionGenerationId { get; init; }
    public int ExpectedPlayerStateVersion { get; init; }
    public required string ExpectedEvaluationFingerprint { get; init; }
    public required string Action { get; init; }
    public required string NodeId { get; init; }
    public string? SourceClassId { get; init; }
    public string? SelectedStatus { get; init; }
    public IReadOnlyList<SkillTreeOperationChange>? Changes { get; init; }
    public required string Status { get; init; }
    public string? Reason { get; init; }
    public DateTime ExpiresAtUtc { get; init; }
    public DateTime CreatedAtUtc { get; init; }
    public DateTime? CompletedAtUtc { get; init; }
}

public sealed class SkillTreeOperationClaimRequest
{
    public Guid AccountSessionId { get; init; }
    public string AccountLeaseToken { get; init; } = "";
    public Guid ServerSessionId { get; init; }
    public Guid AccountId { get; init; }
}

/// <summary>アカウントのロード前に取得する、終了後に再利用できない処理権限です。</summary>
public sealed class SkillTreeAccountSessionRequest
{
    public Guid ServerSessionId { get; init; }
    public Guid AccountSessionId { get; init; }
    public required string AccountLeaseToken { get; init; }
    public required string DefinitionGenerationId { get; init; }
}

/// <summary>最大32件の既存account session更新・view更新・pending照会を束ねます。sessionは新規取得しません。</summary>
public sealed class SkillTreeAccountHeartbeatBatchRequest
{
    public required IReadOnlyList<SkillTreeAccountHeartbeatItemRequest> Items { get; init; }
}

public sealed class SkillTreeAccountHeartbeatItemRequest
{
    public Guid AccountId { get; init; }
    public required SkillTreeAccountSessionRequest Session { get; init; }
    public SkillTreePlayerViewRegistrationRequest? View { get; init; }
    /// <summary>直前のACK済みview全体が同一の場合だけtrue。View.Viewを省略して鮮度だけ更新します。</summary>
    public bool ViewUnchanged { get; init; }
    /// <summary>省略したviewのUTF-8 JSON全体SHA-256。APIの保存済みJSONと照合します。</summary>
    public string? ViewContentHash { get; init; }
}

public sealed class SkillTreeAccountHeartbeatItemResponse
{
    public Guid AccountId { get; init; }
    public bool Renewed { get; init; }
    public bool ViewAccepted { get; init; }
    public IReadOnlyList<SkillTreeOperationResponse> Operations { get; set; } = [];
}

public sealed class SkillTreeOperationClaimResponse
{
    public required string LeaseToken { get; init; }
    public DateTime LeaseExpiresAtUtc { get; init; }
    public required SkillTreeOperationResponse Operation { get; init; }
}

/// <summary>nonempty legacy採用または廃止node除去だけを許可する明示移行です。</summary>
public sealed class SkillTreeMigrationRequest
{
    public Guid OperationId { get; init; }
    public int ExpectedStateVersion { get; init; }
    public string? FromGenerationId { get; init; }
    public required string ToGenerationId { get; init; }
    public required IReadOnlyList<string> LegacyBaselineNodeIds { get; init; }
    public required IReadOnlyList<string> RemoveNodeIds { get; init; }
    /// <summary>保存値が欠損しているCPノードだけに、旧新定義の固定classIdと一致する消費元を明示します。</summary>
    public IReadOnlyList<SkillTreeMigrationConsumedClassAssignment> ConsumedClassAssignments { get; init; } = [];
    public bool ConfirmLegacyBaseline { get; init; }
    public bool PreviewOnly { get; init; }
}
public sealed class SkillTreeMigrationResponse { public Guid OperationId { get; init; } public required string Status { get; init; } public int StateVersion { get; init; } public required IReadOnlyList<string> RemovedNodeIds { get; init; } public IReadOnlyList<SkillTreeMigrationRefund> Refunds { get; init; } = []; public IReadOnlyList<SkillTreeMigrationConsumedClassAssignment> ConsumedClassAssignments { get; init; } = []; }
public sealed class SkillTreeMigrationRefund { public required string NodeId { get; init; } public required string PointType { get; init; } public int Points { get; init; } public string? ClassId { get; init; } }
public sealed class SkillTreeMigrationConsumedClassAssignment { public required string NodeId { get; init; } public required string ConsumedClassId { get; init; } }

public static class SkillTreeMigrationBatchModes
{
    public const string Preview = "PREVIEW";
    public const string Commit = "COMMIT";
}

/// <summary>運用者が明示移行対象をページ単位で確認するための候補です。</summary>
public sealed class SkillTreeMigrationCandidate
{
    public Guid AccountId { get; init; }
    public Guid UserId { get; init; }
    public required string AccountName { get; init; }
    public string? FromGenerationId { get; init; }
    public int ExpectedStateVersion { get; init; }
    public required IReadOnlyList<string> LegacyBaselineNodeIds { get; init; }
}

/// <summary>現在稼働中の移行先runtimeと、明示移行候補の1ページです。</summary>
public sealed class SkillTreeMigrationCandidatePageResponse
{
    public required SkillTreeServerRuntimeResponse Runtime { get; init; }
    public int Page { get; init; }
    public int PageSize { get; init; }
    public int TotalCount { get; init; }
    public required IReadOnlyList<SkillTreeMigrationCandidate> Items { get; init; }
}

/// <summary>既存の単一アカウント移行契約を一括実行する1件分の入力です。</summary>
public sealed class SkillTreeMigrationBatchItemRequest
{
    public Guid AccountId { get; init; }
    public required SkillTreeMigrationRequest Migration { get; init; }
}

/// <summary>同じpreviewまたはcommitモードで逐次実行する移行要求です。</summary>
public sealed class SkillTreeMigrationBatchRequest
{
    public required string Mode { get; init; }
    public required IReadOnlyList<SkillTreeMigrationBatchItemRequest> Items { get; init; }
}

public sealed class SkillTreeMigrationBatchItemResponse
{
    public Guid AccountId { get; init; }
    public Guid OperationId { get; init; }
    public required string Status { get; init; }
    public SkillTreeMigrationResponse? Migration { get; init; }
}

public sealed class SkillTreeMigrationBatchResponse
{
    public required string Mode { get; init; }
    public int AcceptedCount { get; init; }
    public int RejectedCount { get; init; }
    public required IReadOnlyList<SkillTreeMigrationBatchItemResponse> Items { get; init; }
}

/// <summary>Plugin の既存player-state snapshotと同一transactionで確定する操作結果です。</summary>
public sealed class PlayerStateSkillTreeOperationSection
{
    public Guid OperationId { get; init; }
    public required string ServerId { get; init; }
    public Guid ServerSessionId { get; init; }
    public required string LeaseToken { get; init; }
    public required string FinalStatus { get; init; }
    public string? FailureReason { get; init; }
    public required string DefinitionGenerationId { get; init; }
    public int FinalPlayerStateVersion { get; init; }
    public required string FinalEvaluationFingerprint { get; init; }
    /// <summary>legacy state を Plugin が同一世代で検証した場合だけ明示移行を許可します。</summary>
    public bool MigrateLegacyState { get; init; }
    public JsonElement? EvaluatedView { get; init; }
}

public sealed class SkillTreeEditorConnectionResponse
{
    public required string Status { get; init; }
    public string? ServerId { get; init; }
    public string? ChannelName { get; init; }
    public string? WorldName { get; init; }
    public double? X { get; init; }
    public double? Y { get; init; }
    public double? Z { get; init; }
    public DateTime? ObservedAtUtc { get; init; }
    public bool CanEdit { get; init; }
}

/// <summary>Web editor用。tree/pointsはPlugin登録済みのプレイヤー別評価結果です。</summary>
public sealed class SkillTreeEditorResponse
{
    public Guid AccountId { get; init; }
    public required string AccountName { get; init; }
    public string? CurrentClassId { get; init; }
    public required SkillTreeEditorConnectionResponse Connection { get; init; }
    public string? GenerationId { get; init; }
    public int StateRevision { get; init; }
    public bool CanEdit { get; init; }
    public bool SupportsBatch { get; init; }
    /// <summary>現在接続先Pluginで確認済みの残高・条件を返している場合だけtrueです。</summary>
    public bool HasFreshState { get; init; }
    /// <summary>LIVE、SAVED、UNKNOWN。SAVEDはoffline編集案の基準であり確定残高ではありません。</summary>
    public required string BalanceKind { get; init; }
    public string? Reason { get; init; }
    /// <summary>Web編集用viewを確定しないserver(Dev2)へ最後に参加したため、確定できるserverへの参加・退出が必要な場合だけtrueです。</summary>
    public bool RequiresViewConfirmation { get; init; }
    public JsonElement? Tree { get; init; }
    public JsonElement? Points { get; init; }
    public decimal? RelockGoldCost { get; init; }
    public SkillTreeOperationResponse? PendingOperation { get; init; }
    public IReadOnlyList<SkillTreeOperationResponse> PendingOperations { get; init; } = [];
}

/// <summary>就職中以外のクラスを閲覧するための、公開済み定義から作るクラス別ツリーです。</summary>
public sealed class SkillTreeClassTreesResponse
{
    public required string GenerationId { get; init; }
    public required IReadOnlyList<SkillTreeClassSummaryResponse> Classes { get; init; }
    /// <summary>閲覧ツリーを返したクラスのIDです。</summary>
    public string? ClassId { get; init; }
    public IReadOnlyList<SkillTreeClassNodeResponse> Nodes { get; init; } = [];
    public IReadOnlyList<WebSkillTreeEdgeResponse> Edges { get; init; } = [];
}

public sealed class SkillTreeClassSummaryResponse
{
    public required string ClassId { get; init; }
    public required string ClassName { get; init; }
    /// <summary>クラス自身と、転職前提を再帰的にたどった全クラスのIDです。</summary>
    public required IReadOnlyList<string> ScopeClassIds { get; init; }
    public int NodeCount { get; init; }
    public int UnlockedCount { get; init; }
}

/// <summary>閲覧専用のノード。解放可否や残高は含めず、保存済みの解放有無だけを返します。</summary>
public sealed class SkillTreeClassNodeResponse
{
    public required string NodeId { get; init; }
    public required string Name { get; init; }
    public string? Icon { get; init; }
    public required string PointType { get; init; }
    public int PointCost { get; init; }
    public required string CostText { get; init; }
    public double X { get; init; }
    public double Y { get; init; }
    public double Z { get; init; }
    public required JsonElement UnlockCondition { get; init; }
    public required string RequirementText { get; init; }
    public required IReadOnlyList<string> DisplayEffects { get; init; }
    public bool IsUnlocked { get; init; }
}
