using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Endpoints;

public static class TelemetryEndpoints
{
    public static IEndpointRouteBuilder MapTelemetryEndpoints(this IEndpointRouteBuilder endpoints)
    {
        var api = endpoints.MapGroup("/api/telemetry");

        api.MapGet("/config", (TelemetryQueryService query, CancellationToken token) =>
            query.GetConfigAsync(token));

        api.MapPut("/config", async (TelemetryConfigUpdateRequest request, TelemetryConfigStore store, TelemetryQueryService query, CancellationToken token) =>
        {
            store.SaveSources(request.Sources);
            return Results.Ok(await query.GetConfigAsync(token));
        });

        api.MapPost("/sync", (bool? rebuild, TelemetryIndexService index, CancellationToken token) =>
            index.SyncAsync(rebuild ?? false, token));

        api.MapGet("/overview", (
            string? sourceId, string? from, string? to, string? masterRev,
            bool? excludeAdmin, bool? excludeDummy,
            TelemetryQueryService query, CancellationToken token) =>
            query.GetOverviewAsync(BuildFilter(sourceId, from, to, masterRev, excludeAdmin, excludeDummy), token));

        api.MapGet("/balance/skills", (
            string? sourceId, string? from, string? to, string? masterRev,
            bool? excludeAdmin, bool? excludeDummy,
            string? mobId, string? classId, string? contextType, int? maxLevelDiff,
            int? minSamples, string? partyBucket, string? baseRev, string? compareRev,
            TelemetryQueryService query, CancellationToken token) =>
            query.GetSkillBalanceAsync(
                BuildFilter(sourceId, from, to, masterRev, excludeAdmin, excludeDummy),
                mobId, classId, contextType, maxLevelDiff, minSamples ?? 5, partyBucket, baseRev, compareRev, token));

        api.MapGet("/balance/skills/{skillId}", (
            string skillId, string? sourceId, string? from, string? to, string? masterRev,
            bool? excludeAdmin, bool? excludeDummy, string? classId, string? mobId,
            TelemetryQueryService query, CancellationToken token) =>
            query.GetSkillDetailAsync(
                BuildFilter(sourceId, from, to, masterRev, excludeAdmin, excludeDummy),
                skillId, classId, mobId, token));

        api.MapGet("/balance/meta", (
            string? sourceId, string? from, string? to, string? masterRev,
            bool? excludeAdmin, bool? excludeDummy,
            string? challengeId, string? mobId, string? classId,
            TelemetryQueryService query, CancellationToken token) =>
            query.GetBuildMetaAsync(
                BuildFilter(sourceId, from, to, masterRev, excludeAdmin, excludeDummy),
                challengeId, mobId, classId, token));

        api.MapGet("/chat", (
            string? sourceId, string? from, string? to,
            string? q, string? channel, string? roomId, int? page, int? pageSize,
            TelemetryQueryService query, CancellationToken token) =>
            query.SearchChatAsync(
                BuildFilter(sourceId, from, to, null, excludeAdmin: false, excludeDummy: false),
                q, channel, roomId, page ?? 1, pageSize ?? 50, token));

        api.MapGet("/chat/{rowId:long}/context", async (
            long rowId, int? radius, TelemetryQueryService query, CancellationToken token) =>
        {
            var result = await query.GetChatContextAsync(rowId, radius ?? 30, token);
            return result is null ? Results.NotFound() : Results.Ok(result);
        });

        api.MapGet("/challenges", (
            string? sourceId, string? from, string? to, string? masterRev,
            bool? excludeAdmin, bool? excludeDummy,
            string? challengeId, string? challengeType, string? outcome, int? page, int? pageSize,
            TelemetryQueryService query, CancellationToken token) =>
            query.GetChallengesAsync(
                BuildFilter(sourceId, from, to, masterRev, excludeAdmin, excludeDummy),
                challengeId, challengeType, outcome, page ?? 1, pageSize ?? 30, token));

        api.MapGet("/players", (
            string? sourceId, string? from, string? to, bool? excludeAdmin,
            string? q, int? limit,
            TelemetryQueryService query, CancellationToken token) =>
            query.GetPlayersAsync(
                BuildFilter(sourceId, from, to, null, excludeAdmin, excludeDummy: true),
                q, limit ?? 100, token));

        api.MapGet("/players/{accountId}", async (
            string accountId, string? sourceId, string? from, string? to, bool? excludeAdmin,
            TelemetryQueryService query, CancellationToken token) =>
        {
            var dossier = await query.GetPlayerDossierAsync(
                BuildFilter(sourceId, from, to, null, excludeAdmin, excludeDummy: true),
                accountId, token);
            return dossier is null ? Results.NotFound() : Results.Ok(dossier);
        });

        api.MapGet("/trades", (
            string? sourceId, string? from, string? to,
            string? q, long? minGold, string? sort, int? page, int? pageSize,
            TelemetryQueryService query, CancellationToken token) =>
            query.GetTradesAsync(
                BuildFilter(sourceId, from, to, null, excludeAdmin: false, excludeDummy: false),
                q, minGold, sort, page ?? 1, pageSize ?? 50, token));

        api.MapGet("/same-ip", (
            string? sourceId, string? from, string? to,
            TelemetryQueryService query, CancellationToken token) =>
            query.GetSameIpClustersAsync(
                BuildFilter(sourceId, from, to, null, excludeAdmin: false, excludeDummy: false), token));

        MapPerfEndpoints(api.MapGroup("/perf"));

        return endpoints;
    }

    private static void MapPerfEndpoints(RouteGroupBuilder perf)
    {
        perf.MapGet("/timeline", (
            string? sourceId, string? from, string? to,
            TelemetryPerfService service, CancellationToken token) =>
            service.GetTimelineAsync(BuildPerfFilter(sourceId, from, to), token));

        perf.MapGet("/sections", (
            string? sourceId, string? from, string? to, string? kind, string? q, int? limit,
            TelemetryPerfService service, CancellationToken token) =>
            service.GetSectionsAsync(BuildPerfFilter(sourceId, from, to), kind, q, limit ?? 200, token));

        perf.MapGet("/spikes", (
            string? sourceId, string? from, string? to, string? sort, int? limit,
            TelemetryPerfService service, CancellationToken token) =>
            service.GetSpikesAsync(BuildPerfFilter(sourceId, from, to), sort, limit ?? 200, token));

        perf.MapGet("/spikes/{id:long}", async (
            long id, TelemetryPerfService service, CancellationToken token) =>
        {
            var detail = await service.GetSpikeDetailAsync(id, token);
            return detail is null ? Results.NotFound() : Results.Ok(detail);
        });

        perf.MapGet("/profiles", (
            string? sourceId, string? from, string? to, int? limit,
            TelemetryPerfService service, CancellationToken token) =>
            service.GetProfilesAsync(BuildPerfFilter(sourceId, from, to), limit ?? 200, token));

        perf.MapGet("/profiles/{profileId}", async (
            string profileId, string? sourceId,
            TelemetryPerfService service, CancellationToken token) =>
        {
            var result = await service.GetProfileDetailAsync(NormalizeSourceId(sourceId), profileId, token);
            return result.Status switch
            {
                TelemetryPerfService.ProfileLoadStatus.Ok => Results.Ok(result.Profile),
                TelemetryPerfService.ProfileLoadStatus.InvalidId => Results.Problem(result.Message, statusCode: StatusCodes.Status400BadRequest),
                TelemetryPerfService.ProfileLoadStatus.NotFound => Results.Problem(result.Message, statusCode: StatusCodes.Status404NotFound),
                _ => Results.Problem(result.Message, statusCode: StatusCodes.Status503ServiceUnavailable)
            };
        });

        perf.MapGet("/ai-summary", (
            string? sourceId, string? from, string? to,
            TelemetryPerfService service, CancellationToken token) =>
            service.GetAiSummaryAsync(BuildPerfFilter(sourceId, from, to), token));
    }

    private static string? NormalizeSourceId(string? sourceId)
        => string.IsNullOrWhiteSpace(sourceId) || string.Equals(sourceId, "ALL", StringComparison.OrdinalIgnoreCase) ? null : sourceId.Trim();

    private static TelemetryPerfFilter BuildPerfFilter(string? sourceId, string? from, string? to)
        => new(
            NormalizeSourceId(sourceId),
            string.IsNullOrWhiteSpace(from) ? null : from.Trim(),
            string.IsNullOrWhiteSpace(to) ? null : to.Trim());

    private static TelemetryFilter BuildFilter(
        string? sourceId, string? from, string? to, string? masterRev,
        bool? excludeAdmin, bool? excludeDummy)
        => new(
            string.IsNullOrWhiteSpace(sourceId) || string.Equals(sourceId, "ALL", StringComparison.OrdinalIgnoreCase) ? null : sourceId.Trim(),
            string.IsNullOrWhiteSpace(from) ? null : from.Trim(),
            string.IsNullOrWhiteSpace(to) ? null : to.Trim(),
            string.IsNullOrWhiteSpace(masterRev) || string.Equals(masterRev, "ALL", StringComparison.OrdinalIgnoreCase) ? null : masterRev.Trim(),
            excludeAdmin ?? true,
            excludeDummy ?? true);
}
