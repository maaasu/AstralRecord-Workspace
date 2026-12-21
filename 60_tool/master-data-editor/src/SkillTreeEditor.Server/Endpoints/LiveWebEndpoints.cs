using System.Net;
using System.Text.Json;
using Microsoft.AspNetCore.Mvc;

namespace SkillTreeEditor.Server.Endpoints;

public static class LiveWebEndpoints
{
    private const string Site = @"\\APP-01\app-01\AstralRecordWeb";
    private const string Selection = "appsettings.GameReference.json";
    private static readonly HttpClient Probe = new(new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false })
    {
        Timeout = TimeSpan.FromSeconds(5), MaxResponseContentBufferSize = 8192
    };
    internal sealed record Change(string Target, string Revision);
    private sealed record Snapshot(string Target, string Revision, string DevStatus);

    public static void MapLiveWebEndpoints(this IEndpointRouteBuilder routes)
    {
        var group = routes.MapGroup("/api/live-web");
        group.MapGet("", (HttpContext context, IConfiguration config) => HandleAsync(context, config, null));
        group.MapPut("", (HttpContext context, IConfiguration config, Change change) => HandleAsync(context, config, change))
            .WithMetadata(new RequestSizeLimitAttribute(1024));
    }

    private static async Task<IResult> HandleAsync(HttpContext context, IConfiguration config, Change? change)
    {
        // DesktopSessionBoundaryMiddleware がネイティブホストからのトークンを照合済み。
        context.Response.Headers.CacheControl = "no-store";
        if (string.IsNullOrEmpty(config["SkillTreeEditor:DesktopSessionToken"]))
            return Results.Json(new { message = "デスクトップ版で開いてください。" }, statusCode: 403);
        if (change is not null && (change.Target is not ("dev" or "prod") || change.Revision is null))
            return Results.BadRequest(new { message = "参照先と現在の設定を確認してください。" });
        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(context.RequestAborted);
        deadline.CancelAfter(TimeSpan.FromSeconds(12));
        var ct = deadline.Token;
        try
        {
            // UNC の同期ファイル操作はリクエストを占有しない。書き換え直前にも期限を確認する。
            return await Task.Run(async () =>
            {
                var dev = await CheckDevAsync(ct);
                if (change?.Target == "dev" && dev != "ready")
                    return Results.Conflict(new { message = "Dev API を確認できません。設定と接続を確認してください。" });
                var current = ReadOrChange(Site, change, ct);
                return current is null
                    ? Results.Conflict(new { message = "別の操作で参照先が変わりました。再確認してください。" })
                    : Results.Ok(new Snapshot(current.Target, current.Revision, dev));
            }, ct).WaitAsync(ct);
        }
        catch (Exception error)
        {
            // 例外のメッセージには接続先や設定内容が含まれ得る。
            context.RequestServices.GetRequiredService<ILoggerFactory>().CreateLogger("LiveWeb")
                .LogError("Web 参照先の確認・保存に失敗しました。{Category}", error.GetType().Name);
            return Results.Json(new { message = "Web の設定を確認できません。共有フォルダの権限と配置を確認し、再確認してください。" }, statusCode: 503);
        }
    }

    internal static Change? ReadOrChange(string site, Change? change, CancellationToken ct)
    {
        if (change != null && change.Target is not ("dev" or "prod")) throw new ArgumentException();
        string file = Path.Combine(site, Selection);
        using var lease = change is null ? null : new FileStream(file + ".lock", FileMode.OpenOrCreate, FileAccess.Write,
            FileShare.None, 1, FileOptions.DeleteOnClose);
        Change current;
        try
        {
            using var stream = File.Open(file, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
            current = JsonSerializer.Deserialize<Change>(stream, JsonSerializerOptions.Web) ?? throw new InvalidDataException();
            if (current.Target is not ("dev" or "prod") || !Guid.TryParseExact(current.Revision, "N", out _))
                throw new InvalidDataException();
        }
        catch (FileNotFoundException) { current = new("prod", ""); }
        if (change is null) return current;
        if (change.Revision != current.Revision) return null;
        if (change.Target == current.Target) return current;

        var next = new Change(change.Target, Guid.NewGuid().ToString("N"));
        var temporary = file + "." + next.Revision + ".tmp";
        try
        {
            File.WriteAllText(temporary, JsonSerializer.Serialize(next, JsonSerializerOptions.Web));
            ct.ThrowIfCancellationRequested();
            File.Move(temporary, file, overwrite: true);
        }
        finally { File.Delete(temporary); }
        return next;
    }

    private static async Task<string> CheckDevAsync(CancellationToken ct)
    {
        try
        {
            using var settings = JsonDocument.Parse(File.ReadAllText(Path.Combine(Site, "appsettings.json")),
                new JsonDocumentOptions { AllowTrailingCommas = true, CommentHandling = JsonCommentHandling.Skip });
            if (!settings.RootElement.TryGetProperty("AstralRecordApiDev", out var dev)
                || !dev.TryGetProperty("ApiKey", out var key) || string.IsNullOrWhiteSpace(key.GetString())) return "missing";
            using var request = new HttpRequestMessage(HttpMethod.Get, "https://app-01:1444/api/health");
            request.Headers.Add("X-Api-Key", key.GetString());
            using var response = await Probe.SendAsync(request, ct);
            if (response.StatusCode is HttpStatusCode.Unauthorized or HttpStatusCode.Forbidden) return "denied";
            if (!response.IsSuccessStatusCode) return "unreachable";
            using var result = JsonDocument.Parse(await response.Content.ReadAsByteArrayAsync(ct));
            return result.RootElement.TryGetProperty("status", out var status) && status.GetString() == "ok"
                ? "ready" : "unreachable";
        }
        catch (Exception error) when (error is HttpRequestException or TaskCanceledException)
        {
            return "unreachable";
        }
        catch (Exception error) when (error is FormatException or JsonException or InvalidOperationException
            or IOException or UnauthorizedAccessException)
        {
            return "invalid";
        }
    }
}
