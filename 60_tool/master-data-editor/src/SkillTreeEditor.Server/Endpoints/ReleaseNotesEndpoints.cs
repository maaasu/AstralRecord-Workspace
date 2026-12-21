using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Mvc;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Endpoints;

public static class ReleaseNotesEndpoints
{
    public static void MapReleaseNotesEndpoints(this IEndpointRouteBuilder endpoints)
    {
        var group = endpoints.MapGroup("/api/release-notes")
            .WithMetadata(new RequestSizeLimitAttribute(512 * 1024));
        group.AddEndpointFilter(async (invocation, next) =>
        {
            var http = invocation.HttpContext;
            http.Response.Headers.CacheControl = "no-store";
            // DesktopSessionBoundaryMiddleware による照合に加え、単体起動やモバイルでは無効化する。
            if (string.IsNullOrEmpty(http.RequestServices.GetRequiredService<IConfiguration>()["SkillTreeEditor:DesktopSessionToken"])
                || http.RequestServices.GetRequiredService<ToolJobService>().RunsOnMobileHost)
                return Results.Json(new { message = "デスクトップ版で操作してください。" }, statusCode: 403);
            try { return await next(invocation); }
            catch (ToolJobException) { return Results.Conflict(new { message = "リリース管理の配布記録を照合できませんでした。" }); }
            catch (ArgumentException error) { return Results.BadRequest(new { message = error.Message }); }
            catch (InvalidOperationException error) { return Results.Conflict(new { message = error.Message }); }
            catch (Exception error) when (error is not OperationCanceledException)
            {
                http.RequestServices.GetRequiredService<ILoggerFactory>().CreateLogger("ReleaseNotes")
                    .LogError(error, "リリースノートを処理できませんでした。");
                return Results.Problem(statusCode: 503, detail: "原本の形式・ファイルの権限・Web の配布状況を確認して一覧を再読込してください。");
            }
        });
        group.MapGet("", (HttpContext context) => Create(context).List());
        group.MapPost("/preview", (HttpContext context, NoteText text, CancellationToken token) =>
            Create(context).PreviewAsync(text, token));
        group.MapPut("/draft", (HttpContext context, NoteSave request, CancellationToken token) =>
            Create(context).SaveAsync(request, token));
        group.MapPost("/publish", (HttpContext context, NotePublish request, CancellationToken token) =>
            Create(context).PublishAsync(request, token));
    }

    private static ReleaseNotesService Create(HttpContext context) => new(
        context.RequestServices.GetRequiredService<WorkspacePaths>(),
        context.RequestServices.GetRequiredService<IWebHostEnvironment>(),
        context.RequestServices.GetRequiredService<ILogger<ReleaseNoteCatalog>>(),
        context.RequestServices.GetRequiredService<ToolJobService>().GetReleasesAsync);
}
