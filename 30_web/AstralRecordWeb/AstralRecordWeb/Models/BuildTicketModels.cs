namespace AstralRecordWeb.Models;

public sealed record BuildTicketBounds(int MinX, int MinY, int MinZ, int MaxX, int MaxY, int MaxZ)
{
    public int SizeX => MaxX - MinX + 1;
    public int SizeY => MaxY - MinY + 1;
    public int SizeZ => MaxZ - MinZ + 1;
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
public sealed record ResolveBuilderTokenResponse(Guid UserUuid, string Mcid, bool IsWebAdmin, bool IsBuilder);
public sealed record BuilderAccessResponse(bool Allowed, bool IsWebAdmin, bool IsBuilder);
public sealed record BuilderOnlinePresenceResponse(
    bool Online,
    string? ServerId,
    DateTimeOffset? LastSeenUtc,
    bool DevServerOnline = false,
    string? DevServerId = null);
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
    public string GeneratorType { get; init; } = "SUPERFLAT";
    public string? Dimension { get; init; } = "OVERWORLD";
    public long? Seed { get; init; }
    public string? FlatPreset { get; init; } = "CLASSIC";
    public string? FlatLayers { get; init; }
    public string? SourceWorldId { get; init; }
    public bool DaylightCycle { get; init; }
    public int? FixedTime { get; init; } = 6000;
    public string? Weather { get; init; } = "CLEAR";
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
