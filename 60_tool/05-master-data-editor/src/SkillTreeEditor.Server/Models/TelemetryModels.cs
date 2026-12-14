namespace SkillTreeEditor.Server.Models;

// =========================================================================
// Config & Sync DTOs
// =========================================================================

public sealed record TelemetrySourceConfigItem(
    string Id,
    string Label,
    string Path,
    bool Enabled);

public sealed record TelemetrySourceStatusDto(
    string Id,
    string Label,
    string Path,
    string ResolvedPath,
    bool Enabled,
    bool Reachable,
    string? Error,
    string? ServerId,
    string? ChannelName,
    int FileCount,
    string? EarliestDate,
    string? LatestDate,
    string? LastWriteAtUtc,
    long CachedEncounters,
    long CachedChatMessages,
    long CachedChallenges,
    long CachedActivities,
    long CachedSnapshots);

public sealed record TelemetryDetectedCandidateDto(
    string SuggestedId,
    string SuggestedLabel,
    string Path,
    bool HasManifest,
    int FileCount,
    bool AlreadyConfigured);

public sealed record TelemetryConfigResponse(
    string SettingsFilePath,
    string CacheDatabasePath,
    long CacheSizeBytes,
    string? LastSyncedAtUtc,
    IReadOnlyList<TelemetrySourceStatusDto> Sources,
    IReadOnlyList<TelemetryDetectedCandidateDto> DetectedCandidates);

public sealed record TelemetryConfigUpdateRequest(
    IReadOnlyList<TelemetrySourceConfigItem> Sources);

public sealed record TelemetrySourceSyncResultDto(
    string SourceId,
    string Label,
    bool Reachable,
    string? Error,
    int FilesScanned,
    int FilesUpdated,
    long RowsInserted,
    long ElapsedMs);

public sealed record TelemetrySyncResponse(
    string SyncedAtUtc,
    bool Rebuilt,
    IReadOnlyList<TelemetrySourceSyncResultDto> Results);

// =========================================================================
// Shared Filter Parameters
// =========================================================================

public sealed record TelemetryFilter(
    string? SourceId,
    string? FromDate,
    string? ToDate,
    string? MasterRev,
    bool ExcludeAdmin,
    bool ExcludeDummy);

// =========================================================================
// Overview Dashboard DTOs
// =========================================================================

public sealed record TelemetryOverviewKpis(
    int ActivePlayers,
    double AvgDailyActivePlayers,
    int TotalEncounters,
    int TotalChallenges,
    double ChallengeClearRatePct,
    double MedianTtkSeconds,
    int TotalChatMessages,
    int OpSkillCount,
    int UnusedSkillCount,
    int HighFailureChallengeCount);

public sealed record TelemetryDailyTrendPoint(
    string DateJst,
    int ActivePlayers,
    int Encounters,
    int Challenges,
    double ChallengeClearRatePct,
    int ChatMessages,
    string? MasterRev);

public sealed record TelemetryAlertItem(
    string Kind,
    string Severity,
    string Title,
    string Subtitle,
    string MetricText,
    string? ClassId,
    string? SkillId,
    string? MobId,
    string? ChallengeId,
    string? MasterPath);

public sealed record TelemetryRevisionInfo(
    string MasterRev,
    string FirstSeenDate,
    string LastSeenDate,
    int Encounters);

public sealed record TelemetryOverviewResponse(
    TelemetryOverviewKpis Kpis,
    IReadOnlyList<TelemetryDailyTrendPoint> DailyTrend,
    IReadOnlyList<TelemetryAlertItem> OpSkillAlerts,
    IReadOnlyList<TelemetryAlertItem> UnusedSkillAlerts,
    IReadOnlyList<TelemetryAlertItem> ContentAlerts,
    IReadOnlyList<TelemetryRevisionInfo> Revisions);

// =========================================================================
// Balance & Skill DPS (Slay the Spire 2 style) DTOs
// =========================================================================

public sealed record TelemetryMobOption(
    string MobId,
    string MobName,
    string? MasterPath,
    int MobLevel,
    bool IsBoss,
    int Encounters);

public sealed record TelemetryClassOption(
    string ClassId,
    string ClassName,
    string? MasterPath,
    string? Role,
    int ActivePlayers);

public sealed record SkillDpsRowDto(
    string ClassId,
    string ClassName,
    string SkillId,
    string SkillName,
    string? SkillPath,
    string SourceType,
    string SkillKind,
    string StatusFlag,
    string StatusReason,
    int ActiveClassPlayers,
    double LearnRatePct,
    double EquipRatePct,
    int CastCount,
    int CastDeniedCount,
    int UniqueUsers,
    int EncounterCount,
    double MedianDps,
    double P90Dps,
    double MeanDps,
    double? TargetDpsBaseline,
    double? TargetDpsRatioPct,
    double? PeerMedianRatioPct,
    double DamageSharePct,
    double Dpc,
    double Dpct,
    double Dpr,
    double HitRatePct,
    double CritRatePct,
    double SuperCritRatePct,
    double? DiffMedianDpsPct,
    double? DiffCastCountPct);

public sealed record SkillFunnelRowDto(
    string ClassId,
    string ClassName,
    string SkillId,
    string SkillName,
    string? SkillPath,
    string SkillKind,
    int ActiveClassPlayers,
    int LearnedCount,
    double LearnRatePct,
    int EquippedCount,
    double EquipRatePct,
    int UsedCount,
    double UseRatePct,
    int TotalCasts,
    int CastDeniedCount,
    string Category);

public sealed record ClassMobMatrixCellDto(
    string ClassId,
    string ClassName,
    string MobId,
    string MobName,
    string? MobPath,
    int MobLevel,
    bool IsBoss,
    int Encounters,
    double MedianTotalDps,
    double MedianTtkSeconds,
    double WinRatePct,
    double AvgDeaths,
    double? TargetDpsRatioPct);

public sealed record TelemetrySkillBalanceResponse(
    IReadOnlyList<SkillDpsRowDto> Rows,
    IReadOnlyList<SkillFunnelRowDto> Funnel,
    IReadOnlyList<ClassMobMatrixCellDto> Matrix,
    IReadOnlyList<TelemetryMobOption> Mobs,
    IReadOnlyList<TelemetryClassOption> Classes,
    IReadOnlyList<TelemetryRevisionInfo> Revisions,
    double? PeerMedianDps,
    double? TargetDpsAtSelectedLevel);

public sealed record HistogramBucketDto(
    double From,
    double To,
    int Count);

public sealed record BreakdownMetricDto(
    string Key,
    string Label,
    string? MasterPath,
    int Encounters,
    int Casts,
    double MedianDps,
    double P90Dps,
    double MeanDps,
    double Dpc);

public sealed record TelemetrySkillDetailResponse(
    string SkillId,
    string SkillName,
    string? SkillPath,
    string? ClassId,
    int TotalEncounters,
    double MedianDps,
    double P90Dps,
    IReadOnlyList<HistogramBucketDto> DpsHistogram,
    IReadOnlyList<BreakdownMetricDto> BySigil,
    IReadOnlyList<BreakdownMetricDto> ByWeapon,
    IReadOnlyList<BreakdownMetricDto> ByRevision,
    IReadOnlyList<BreakdownMetricDto> ByMob);

public sealed record BuildMetaAdoptionRowDto(
    string Key,
    string Label,
    string? MasterPath,
    string? ClassId,
    int AdoptedRuns,
    double AdoptRatePct,
    double AdoptedWinRatePct,
    double WinRateLiftPct,
    double MedianDps);

public sealed record TelemetryBuildMetaResponse(
    string? ChallengeId,
    string? ChallengeName,
    int TotalRuns,
    int Victories,
    double WinRatePct,
    IReadOnlyList<BuildMetaAdoptionRowDto> Skills,
    IReadOnlyList<BuildMetaAdoptionRowDto> Weapons,
    IReadOnlyList<BuildMetaAdoptionRowDto> Sigils);

// =========================================================================
// Discord-style Chat Search DTOs
// =========================================================================

public sealed record ChatRecipientDto(
    string? UserUuid,
    string? AccountId,
    string Mcid,
    string? AccountName);

public sealed record ChatMessageDto(
    long RowId,
    string? MsgId,
    string SourceId,
    string TimestampUtc,
    string DateJst,
    string Channel,
    string RoomId,
    string? WorldId,
    string? SenderUuid,
    string? SenderAccountId,
    string? SenderMcid,
    string? SenderAccountName,
    string? SenderClassId,
    string? SenderClassName,
    int? SenderLevel,
    bool SenderIsAdmin,
    IReadOnlyList<ChatRecipientDto> Recipients,
    string Text,
    string? MetaJson);

public sealed record ChatChannelCountDto(string Channel, int Count);
public sealed record ChatRoomShortcutDto(string RoomId, string Channel, string Label, int MessageCount, string LastTimestampUtc);

public sealed record TelemetryChatSearchResponse(
    int TotalCount,
    int Page,
    int PageSize,
    IReadOnlyList<string> HighlightTerms,
    IReadOnlyList<ChatMessageDto> Messages,
    IReadOnlyList<ChatChannelCountDto> Channels,
    IReadOnlyList<ChatRoomShortcutDto> Rooms);

public sealed record TelemetryChatContextResponse(
    long AnchorRowId,
    string Channel,
    string RoomId,
    IReadOnlyList<ChatMessageDto> Messages);

// =========================================================================
// Challenges & Mob Lethality DTOs
// =========================================================================

public sealed record ChallengeSummaryDto(
    string ChallengeId,
    string ChallengeName,
    string ChallengeType,
    string? MasterPath,
    int Attempts,
    int Victories,
    int Defeats,
    int Timeouts,
    int Abandons,
    double ClearRatePct,
    double MinDurationSec,
    double MedianDurationSec,
    double P90DurationSec,
    double AvgDeaths,
    double AvgPartyDps);

public sealed record ChallengeParticipantDto(
    string? UserUuid,
    string? AccountId,
    string? Mcid,
    string? AccountName,
    string? ClassId,
    string? ClassName,
    int? PlayerLevel,
    double DamageDealt,
    double Dps,
    double DamageSharePct,
    double DamageTaken,
    double HealingDone,
    int Deaths,
    double? DistanceMeters,
    int? MovementSamples,
    bool LeftEarly);

public sealed record ChallengeRunDto(
    long RowId,
    string SourceId,
    string RunId,
    string TimestampUtc,
    string ChallengeType,
    string ChallengeId,
    string ChallengeName,
    string? MasterPath,
    string Outcome,
    double DurationSec,
    int ReachedStage,
    int PartySize,
    string? MasterRev,
    IReadOnlyList<ChallengeParticipantDto> Participants);

public sealed record MobLethalityDto(
    string MobId,
    string MobName,
    string? MasterPath,
    int MobLevel,
    int PlayerDeaths,
    double TotalDamageToPlayers,
    int Encounters,
    string TopVictimClass);

public sealed record TelemetryChallengesResponse(
    IReadOnlyList<ChallengeSummaryDto> Summaries,
    int TotalRuns,
    int Page,
    int PageSize,
    IReadOnlyList<ChallengeRunDto> Runs,
    IReadOnlyList<MobLethalityDto> DeadliestMobs);

// =========================================================================
// Players, Unified Dossier, Trades & Same-IP DTOs
// =========================================================================

public sealed record TelemetryPlayerListItemDto(
    string AccountId,
    string? UserUuid,
    string Mcid,
    string AccountName,
    string? ClassId,
    string? ClassName,
    int PlayerLevel,
    int ClassLevel,
    int CharacterMode,
    string LastSeenUtc,
    int Encounters,
    int Challenges,
    int Deaths,
    int ChatMessages,
    int Trades);

public sealed record TelemetryPlayersResponse(
    int TotalCount,
    IReadOnlyList<TelemetryPlayerListItemDto> Players);

public sealed record PlayerTimelineEntryDto(
    string TimestampUtc,
    string Category,
    string EventType,
    string Title,
    string Detail,
    string? RefId,
    string? MasterPath);

public sealed record PlayerSkillComparisonDto(
    string SkillId,
    string SkillName,
    string? SkillPath,
    string SourceType,
    int Encounters,
    int Casts,
    double PlayerMedianDps,
    double GlobalMedianDps,
    double RatioPct);

public sealed record PlayerBuildSummaryDto(
    string? CapturedAtUtc,
    string? ClassId,
    string? ClassName,
    int PlayerLevel,
    int ClassLevel,
    IReadOnlyList<string> ActiveRingSkills,
    string? LeftClickSkill,
    IReadOnlyList<string> PassiveSkills,
    IReadOnlyList<string> LearnedSkills,
    IReadOnlyDictionary<string, string> Equipment);

public sealed record TelemetryPlayerDossierResponse(
    TelemetryPlayerListItemDto Summary,
    PlayerBuildSummaryDto? LatestBuild,
    IReadOnlyList<PlayerTimelineEntryDto> Timeline,
    IReadOnlyList<PlayerSkillComparisonDto> SkillComparison,
    IReadOnlyList<string> SameIpPeerAccounts);

public sealed record TelemetryTradeItemDto(
    string ItemId,
    string ItemName,
    string? MasterPath,
    long Quantity);

public sealed record TelemetryTradeDto(
    long RowId,
    string SourceId,
    string TimestampUtc,
    string? OperationId,
    string? FromAccountId,
    string FromMcid,
    string FromAccountName,
    string? ToAccountId,
    string ToMcid,
    string ToAccountName,
    long Gold,
    IReadOnlyList<TelemetryTradeItemDto> Items);

public sealed record TelemetryTradesResponse(
    int TotalCount,
    int Page,
    int PageSize,
    long TotalGoldVolume,
    IReadOnlyList<TelemetryTradeDto> Trades);

public sealed record SameIpAccountDto(
    string UserUuid,
    string? AccountId,
    string Mcid,
    string AccountName,
    int LoginCount,
    string LastSeenUtc);

public sealed record SameIpClusterDto(
    string IpHashShort,
    int AccountCount,
    string FirstSeenUtc,
    string LastSeenUtc,
    int InternalTradeCount,
    IReadOnlyList<SameIpAccountDto> Accounts);

public sealed record TelemetrySameIpResponse(
    IReadOnlyList<SameIpClusterDto> Clusters);
