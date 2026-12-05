using AstralRecordApi.Models;

namespace AstralRecordApi.Repositories;

public enum RuntimeFilebaseScope
{
    Full,
    Dev2,
}

public interface IRuntimeFilebaseRepository
{
    Task<RuntimeFilebaseSnapshotResponse> GetSnapshotAsync(
        CancellationToken cancellationToken = default, RuntimeFilebaseScope scope = RuntimeFilebaseScope.Full);
}
