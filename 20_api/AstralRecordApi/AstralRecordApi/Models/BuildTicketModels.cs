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
public sealed record BuilderRuntimeSyncRequest(string ServerId, IReadOnlyList<Guid>? OnlineBuilderUuids);
public sealed record BuilderRuntimeSyncResponse(
    IReadOnlyList<BuilderTeleportCommand> TeleportCommands,
    IReadOnlyList<string> OpenTicketShortIds,
    IReadOnlyList<BuilderApplyCommand> ApplyCommands);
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

public sealed class BuildTicketConflictException(string message) : Exception(message);
