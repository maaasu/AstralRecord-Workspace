using AstralRecordApi.Models;

namespace AstralRecordApi.Repositories;

public interface IWorldRepository
{
    IReadOnlyList<WorldSummaryResponse> GetAllSummaries();

    IReadOnlyList<WorldResponse> GetAll();

    WorldResponse? GetById(string worldId);
}
