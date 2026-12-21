namespace AstralRecordApi.Models;

public sealed record WorldPlacementSnapshot(int SchemaVersion, string Revision, IReadOnlyList<WorldPlacement> Placements,
    string? ContentSha256 = null);

public sealed record WorldPlacement(
    string PlacementId, string Kind, string WorldId, string WorldName, string? TemplateId,
    double X, double Y, double Z, float Yaw, float Pitch, bool Enabled, WorldPlacementWaystone? Waystone,
    WorldPlacementDummy? Dummy = null, WorldPlacementDisplay? Display = null);

public sealed record WorldPlacementDisplay(string Id, string Value);

public sealed record WorldPlacementWaystone(
    string Id, string Name, bool LockEnabled, long UnlockGold, string? Icon,
    string? CreatedAt, string? CreatedBy);

public sealed record WorldPlacementDummy(
    string Id, double Defense, double MagicDefense, bool ShieldEnabled, double ShieldMax, long RecoveryIntervalTicks);

public sealed record WorldPlacementReplaceRequest(string ExpectedRevision, IReadOnlyList<WorldPlacement> Placements,
    bool IncludeDisplayAndGathering = false);
public sealed record WorldPlacementUpsertRequest(string ExpectedRevision, WorldPlacement Placement);
public sealed record WorldPlacementSyncRequest(string ExpectedDevRevision, string ExpectedChannelRevision,
    string? ExpectedDevSha256 = null, string? ExpectedChannelSha256 = null);
