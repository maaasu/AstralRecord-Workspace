namespace AstralRecordApi.Models;

public static class BuildTicketStatus
{
    public const string Open = "OPEN";
    public const string CandidateReady = "CANDIDATE_READY";
    public const string Applied = "APPLIED";
}

public static class BuildTicketSourceType
{
    public const string HumanMod = "HUMAN_MOD";
    public const string WebUpload = "WEB_UPLOAD";
    public const string ArchitectAi = "ARCHITECT_AI";

    public static bool IsValid(string? value) =>
        value is HumanMod or WebUpload or ArchitectAi;
}

public sealed record BuildTicketBounds(int MinX, int MinY, int MinZ, int MaxX, int MaxY, int MaxZ)
{
    public long SizeX => (long)MaxX - MinX + 1;
    public long SizeY => (long)MaxY - MinY + 1;
    public long SizeZ => (long)MaxZ - MinZ + 1;
    public long Volume => SizeX <= 0 || SizeY <= 0 || SizeZ <= 0 ? 0
        : SizeX > 65535 || SizeY > 65535 || SizeZ > 65535 ? long.MaxValue
        : SizeX * SizeY * SizeZ;

    public bool Overlaps(BuildTicketBounds other) =>
        MinX <= other.MaxX && MaxX >= other.MinX
        && MinY <= other.MaxY && MaxY >= other.MinY
        && MinZ <= other.MaxZ && MaxZ >= other.MinZ;
}

public sealed record BuildTicketRevisionSummary(
    int Revision,
    string SourceType,
    Guid? SubmittedByUuid,
    string? SubmittedByMcid,
    string? Note,
    string Sha256,
    int ByteLength,
    DateTimeOffset CreatedAtUtc);

public sealed record BuildTicketSummary(
    Guid TicketId,
    string ShortId,
    string? Title,
    string Status,
    string WorldId,
    BuildTicketBounds Bounds,
    int DataVersion,
    Guid OwnerUuid,
    string OwnerMcid,
    Guid? AssignedToUuid,
    string? AssignedToMcid,
    string? Note,
    int LatestRevision,
    DateTimeOffset CreatedAtUtc,
    DateTimeOffset UpdatedAtUtc,
    DateTimeOffset ExpiresAtUtc);

public sealed record BuildTicketDetail(
    Guid TicketId,
    string ShortId,
    string? Title,
    string Status,
    string WorldId,
    BuildTicketBounds Bounds,
    int DataVersion,
    Guid OwnerUuid,
    string OwnerMcid,
    Guid? AssignedToUuid,
    string? AssignedToMcid,
    string? Note,
    string SourceSha256,
    int SourceByteLength,
    int LatestRevision,
    DateTimeOffset CreatedAtUtc,
    DateTimeOffset UpdatedAtUtc,
    DateTimeOffset ExpiresAtUtc,
    IReadOnlyList<BuildTicketRevisionSummary> Revisions);

public sealed class UpdateBuildTicketMetadataRequest
{
    public string? Title { get; init; }
    public bool UpdateTitle { get; init; }
    public string? Note { get; init; }
    public bool UpdateNote { get; init; }
    public Guid? AssignedToUuid { get; init; }
    public bool UpdateAssignee { get; init; }
}

public sealed record BuilderTokenStatusResponse(bool HasToken, DateTimeOffset? CreatedAtUtc, DateTimeOffset? LastUsedAtUtc);
public sealed record IssueBuilderTokenResponse(string Token, DateTimeOffset CreatedAtUtc);
public sealed record ResolveBuilderTokenRequest(string Token);
public sealed record ResolveBuilderTokenResponse(Guid UserUuid, string Mcid, bool IsWebAdmin, bool IsBuilder);

public sealed record BuildTicketBinaryResult(string FileName, string Sha256, byte[] Content);

public sealed record BuilderOnlinePresenceResponse(
    bool Online,
    string? ServerId,
    DateTimeOffset? LastSeenUtc,
    bool DevServerOnline = false,
    string? DevServerId = null);
public sealed record BuilderServerStatusResponse(bool Online, string? ServerId, DateTimeOffset? LastSeenUtc);
public sealed record BuilderTeleportCommand(
    Guid RequestId,
    Guid UserUuid,
    Guid TicketId,
    string ShortId,
    string WorldId,
    BuildTicketBounds Bounds);
public sealed record BuilderApplyCommand(
    Guid RequestId,
    Guid TicketId,
    string ShortId,
    string WorldId,
    BuildTicketBounds Bounds,
    int Revision,
    string SourceLabel);
public sealed record BuilderRuntimeSyncRequest(
    string ServerId,
    IReadOnlyList<Guid>? OnlineBuilderUuids,
    IReadOnlyList<BuilderRuntimeWorldReport>? LoadedWorlds = null);
public sealed record BuilderRuntimeSyncResponse(
    IReadOnlyList<BuilderTeleportCommand> TeleportCommands,
    IReadOnlyList<string> OpenTicketShortIds,
    IReadOnlyList<BuilderApplyCommand> ApplyCommands,
    IReadOnlyList<BuilderWorldActionCommand>? WorldActionCommands = null,
    IReadOnlyList<BuilderWorldTeleportCommand>? WorldTeleportCommands = null);
public sealed record RequestBuildTicketTeleportResponse(
    Guid RequestId,
    string ShortId,
    string WorldId,
    double CenterX,
    double CenterY,
    double CenterZ,
    string ServerId);
public sealed record RequestBuildTicketApplyResponse(
    Guid? RequestId,
    bool Queued,
    bool ServerOnline,
    string Status,
    string ShortId,
    int Revision,
    string? ServerId,
    string? Message);
public sealed record CompleteBuildTicketApplyRequest(
    bool Succeeded,
    int ChangedBlocks,
    int AppliedBlockEntities,
    int AppliedEntities,
    string? ErrorMessage);
public sealed record BuildTicketApplyStatusResponse(
    Guid RequestId,
    string ShortId,
    int Revision,
    string SourceLabel,
    string Status,
    int? ChangedBlocks,
    int? AppliedBlockEntities,
    int? AppliedEntities,
    string? ErrorMessage,
    DateTimeOffset CreatedAtUtc,
    DateTimeOffset UpdatedAtUtc);

public static class BuilderWorldActionType
{
    public const string Create = "CREATE";
    public const string Clone = "CLONE";
    public const string Delete = "DELETE";
}

public static class BuilderWorldGeneratorType
{
    public const string Void = "VOID";
    public const string Superflat = "SUPERFLAT";
    public const string Noise = "NOISE";
    public const string Clone = "CLONE";

    public static bool IsValid(string? value) =>
        value is Void or Superflat or Noise or Clone;
}

public static class BuilderWorldDimension
{
    public const string Overworld = "OVERWORLD";
    public const string TheNether = "THE_NETHER";
    public const string TheEnd = "THE_END";

    public static bool IsValid(string? value) =>
        value is Overworld or TheNether or TheEnd;
}

public static class BuilderWorldWeather
{
    public const string Clear = "CLEAR";
    public const string Rain = "RAIN";
    public const string Thunder = "THUNDER";

    public static bool IsValid(string? value) =>
        value is Clear or Rain or Thunder;
}

public sealed record BuilderRuntimeWorldReport(
    string WorldId,
    string DisplayName,
    string Category,
    bool IsTemporary,
    string? IconMaterial,
    string? Description,
    string? GeneratorType,
    string? Dimension,
    long? Seed,
    string? FlatPreset,
    string? FlatLayers,
    string? SourceWorldId,
    bool DaylightCycle,
    int FixedTime,
    string Weather,
    double SpawnX,
    double SpawnY,
    double SpawnZ,
    DateTimeOffset? CreatedAtUtc);

public sealed record BuilderWorldActionCommand(
    Guid RequestId,
    string ActionType,
    string WorldId,
    Guid? RequestedByUuid,
    string PayloadJson);

public sealed record BuilderWorldTeleportCommand(
    Guid RequestId,
    Guid UserUuid,
    string WorldId);

public sealed record BuilderMasterWorldItem(
    string WorldId,
    string DisplayName,
    string WorldType,
    string Description,
    string IconMaterial,
    bool AutoLoad,
    bool InstanceEnabled,
    bool Loaded,
    double SpawnX,
    double SpawnY,
    double SpawnZ);

public sealed record BuilderTemporaryWorldItem(
    string WorldId,
    string DisplayName,
    string Description,
    string IconMaterial,
    string GeneratorType,
    string Dimension,
    long? Seed,
    string? FlatPreset,
    string? FlatLayers,
    string? SourceWorldId,
    bool DaylightCycle,
    int FixedTime,
    string Weather,
    double SpawnX,
    double SpawnY,
    double SpawnZ,
    DateTimeOffset? CreatedAtUtc,
    DateTimeOffset UpdatedAtUtc);

public sealed record BuilderWorldsOverviewResponse(
    bool ServerOnline,
    string? ServerId,
    DateTimeOffset? LastSeenUtc,
    IReadOnlyList<BuilderTemporaryWorldItem> TemporaryWorlds,
    IReadOnlyList<BuilderMasterWorldItem> MasterWorlds);

public sealed class CreateTemporaryWorldRequest
{
    public string? WorldId { get; init; }
    public string DisplayName { get; init; } = string.Empty;
    public string? Description { get; init; }
    public string GeneratorType { get; init; } = BuilderWorldGeneratorType.Superflat;
    public string? Dimension { get; init; }
    public long? Seed { get; init; }
    public string? FlatPreset { get; init; }
    public string? FlatLayers { get; init; }
    public string? SourceWorldId { get; init; }
    public bool DaylightCycle { get; init; }
    public int? FixedTime { get; init; }
    public string? Weather { get; init; }
    public double? SpawnX { get; init; }
    public double? SpawnY { get; init; }
    public double? SpawnZ { get; init; }
    public bool TeleportCreator { get; init; } = true;
}

public sealed class CloneTemporaryWorldRequest
{
    public string? NewWorldId { get; init; }
    public string NewDisplayName { get; init; } = string.Empty;
    public bool TeleportCreator { get; init; }
}

public sealed record QueueBuilderWorldActionResponse(
    Guid? RequestId,
    bool Queued,
    bool ServerOnline,
    string Status,
    string ActionType,
    string WorldId,
    string? ServerId,
    string? Message);

public sealed record CompleteBuilderWorldActionRequest(
    bool Succeeded,
    string? ResultWorldId,
    string? ErrorMessage);

public sealed record BuilderWorldActionStatusResponse(
    Guid RequestId,
    string ActionType,
    string WorldId,
    string Status,
    string? ResultWorldId,
    string? ErrorMessage,
    DateTimeOffset CreatedAtUtc,
    DateTimeOffset UpdatedAtUtc);

public sealed record RequestBuilderWorldTeleportResponse(
    Guid RequestId,
    string WorldId,
    string ServerId);

public sealed class BuildTicketConflictException(string message) : Exception(message);
