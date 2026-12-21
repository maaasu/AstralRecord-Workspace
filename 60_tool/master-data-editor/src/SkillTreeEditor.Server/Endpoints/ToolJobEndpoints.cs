using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Endpoints;

public static class ToolJobEndpoints
{
    public static IEndpointRouteBuilder MapToolJobEndpoints(this IEndpointRouteBuilder endpoints) =>
        MapToolJobEndpoints(endpoints, limitPlanningRequests: false);

    internal static IEndpointRouteBuilder MapToolJobEndpoints(this IEndpointRouteBuilder endpoints, bool limitPlanningRequests)
    {
        var api = endpoints.MapGroup("/api/tool-jobs");
        api.AddEndpointFilter(async (context, next) =>
        {
            context.HttpContext.Response.Headers.CacheControl = "no-store";
            try
            {
                return await next(context);
            }
            catch (ToolJobException error)
            {
                return Problem(error);
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException
                or System.Text.Json.JsonException or System.ComponentModel.Win32Exception)
            {
                return Results.Problem(statusCode: StatusCodes.Status503ServiceUnavailable,
                    detail: "ツール実行の記録にアクセスできないか、PowerShell を起動できません。");
            }
        });

        var planning = api.MapGroup("");
        if (limitPlanningRequests) planning.RequireRateLimiting(MobileEditorEndpoints.ToolPlanningRate);

        api.MapGet("/capabilities", (ToolJobService jobs) => Results.Ok(jobs.GetCapabilities())).AllowMobileOperations();
        planning.MapGet("/releases", async (ToolJobService jobs, CancellationToken token)
            => Results.Ok(await jobs.GetReleasesAsync(token))).AllowMobileOperations();
        planning.MapPost("/releases/world", async (ToolJobService jobs, HttpContext context, CancellationToken token) =>
        {
            GetLaunchAuthorization(context)?.Invoke();
            return Results.Ok(await jobs.CaptureWorldAsync(token));
        }).AllowMobileOperations();
        planning.MapPost("/releases/confirm", async (ReleaseConfirmation confirmation, ToolJobService jobs, HttpContext context, CancellationToken token) =>
        {
            GetLaunchAuthorization(context)?.Invoke();
            return Results.Ok(await jobs.ConfirmReleaseAsync(confirmation, token));
        }).AllowMobileOperations();
        planning.MapGet("/maintenance-options", async (ToolJobService jobs, CancellationToken token)
            => Results.Ok(await jobs.GetMaintenanceOptionsAsync(token))).AllowMobileOperations();
        planning.MapPost("/plans", async (ToolJobPlanRequest request, ToolJobService jobs, CancellationToken token)
            => Results.Ok(await jobs.CreatePlanAsync(request, token))).AllowMobileOperations();
        api.MapGet("/runs", (ToolJobService jobs) => Results.Ok(jobs.GetRuns())).AllowMobileOperations();
        api.MapGet("/runs/{id:guid}", (Guid id, ToolJobService jobs) => Results.Ok(jobs.GetRun(id))).AllowMobileOperations();
        planning.MapPost("/runs", async (ToolJobStartRequest request, ToolJobService jobs, HttpContext context, CancellationToken token) =>
        {
            var run = await jobs.StartAsync(request, token, GetLaunchAuthorization(context));
            return Results.Accepted($"/api/tool-jobs/runs/{run.Id}", run);
        }).AllowMobileOperations();
        planning.MapPost("/runs/direct", async (ToolJobDirectStartRequest request, ToolJobService jobs, HttpContext context, CancellationToken token) =>
        {
            var run = await jobs.StartDirectAsync(request, token, GetLaunchAuthorization(context));
            return Results.Accepted($"/api/tool-jobs/runs/{run.Id}", run);
        }).AllowMobileOperations();
        api.MapGet("/runs/{id:guid}/logs", (Guid id, long? after, ToolJobService jobs)
            => Results.Ok(jobs.GetLogs(id, after ?? 0))).AllowMobileOperations();
        api.MapPost("/runs/{id:guid}/input", (Guid id, ToolJobInputRequest request, ToolJobService jobs) =>
        {
            jobs.SubmitInput(id, request);
            return Results.NoContent();
        }).AllowMobileOperations();
        return endpoints;
    }

    internal static IResult Problem(ToolJobException error) =>
        Results.Problem(statusCode: error.StatusCode, detail: error.Message,
            extensions: error.Code is null ? null : new Dictionary<string, object?> { ["code"] = error.Code });

    private static Action? GetLaunchAuthorization(HttpContext context)
    {
        if (context.Features.Get<MobileDevice>() is null) return null;

        var authentication = context.RequestServices.GetRequiredService<MobileAuthentication>();
        var token = context.Request.Cookies[MobileRequestBoundaryMiddleware.SessionCookieName];
        return () =>
        {
            if (authentication.Authenticate(token) is not { } device)
                throw new ToolJobException(StatusCodes.Status401Unauthorized, "端末の登録または接続を確認してください。");
            if (!device.OperationsAllowed)
                throw new ToolJobException(StatusCodes.Status403Forbidden, "この端末のGit・ビルド・配布の許可が解除されました。");
        };
    }
}
