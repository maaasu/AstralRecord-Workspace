using AstralRecordApi.Models;

namespace AstralRecordApi.Repositories;

public interface IRuntimeFilebaseRepository
{
    Task<RuntimeFilebaseSnapshotResponse> GetSnapshotAsync(
        CancellationToken cancellationToken = default, IReadOnlyList<string>? categories = null);

    /// <summary>category を送らない旧 Dev2 向けに、旧契約の固定カテゴリを従来の応答形式で返す。</summary>
    Task<RuntimeFilebaseSnapshotResponse> GetLegacyDev2SnapshotAsync(CancellationToken cancellationToken = default);
}
