using AstralRecordApi.Models;

namespace AstralRecordApi.Repositories;

public interface IBuildTicketRepository
{
    bool IsEnabled { get; }
    int PurgeExpired();
    IReadOnlyList<BuildTicketSummary> ListTickets(IReadOnlyDictionary<Guid, string> playerNames);
    BuildTicketDetail? GetTicket(string idOrShortId, IReadOnlyDictionary<Guid, string> playerNames);
    BuildTicketDetail CreateTicket(
        Guid ownerUuid,
        string? title,
        string worldId,
        BuildTicketBounds bounds,
        int dataVersion,
        byte[] sourceSchem,
        IReadOnlyDictionary<Guid, string> playerNames);
    BuildTicketDetail? UpdateMetadata(
        string idOrShortId,
        UpdateBuildTicketMetadataRequest request,
        IReadOnlyDictionary<Guid, string> playerNames);
    BuildTicketDetail? SubmitCandidate(
        string idOrShortId,
        string sourceType,
        Guid? submittedByUuid,
        string? note,
        byte[] candidateSchem,
        IReadOnlyDictionary<Guid, string> playerNames);
    BuildTicketDetail? MarkApplied(string idOrShortId, IReadOnlyDictionary<Guid, string> playerNames);
    bool DeleteTicket(string idOrShortId);
    BuildTicketBinaryResult? GetSourceBinary(string idOrShortId);
    BuildTicketBinaryResult? GetCandidateBinary(string idOrShortId, int? revision = null);
    BuilderTokenStatusResponse GetTokenStatus(Guid userUuid);
    IssueBuilderTokenResponse IssueToken(Guid userUuid);
    bool RevokeToken(Guid userUuid);
    Guid? ResolveTokenOwner(string token);
    BuilderRuntimeSyncResponse SyncRuntime(string serverId, IReadOnlyCollection<Guid> onlineBuilderUuids);
    BuilderOnlinePresenceResponse GetOnlinePresence(Guid userUuid);
    BuilderServerStatusResponse GetServerStatus();
    RequestBuildTicketTeleportResponse? RequestTeleport(string idOrShortId, Guid userUuid);
    RequestBuildTicketApplyResponse? RequestApply(string idOrShortId, int? revision, Guid? requestedByUuid, string sourceLabel);
    BuildTicketApplyStatusResponse? GetApplyRequest(Guid requestId);
    BuildTicketApplyStatusResponse? CompleteApplyRequest(Guid requestId, CompleteBuildTicketApplyRequest request);
}
