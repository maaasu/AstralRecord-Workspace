using System.Diagnostics;
using System.Net;
using System.Net.Http.Json;
using System.Text;
using System.Text.Json;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Hosting.Server;
using Microsoft.AspNetCore.Hosting.Server.Features;
using Microsoft.AspNetCore.Routing;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.DependencyInjection;
using SkillTreeEditor.Server.Endpoints;
using SkillTreeEditor.Server.Options;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Tests;

public sealed class GitWorkspaceEndpointTests : IDisposable
{
    private const string NativeToken = "test-native-session";
    private const string FileName = "master data.yml";
    private const string Rules = "# コミット規約\n変更したマスターの目的を日本語で記述する。\n";
    private readonly string _workspace = Path.Combine(Path.GetTempPath(), $"editor-git-api-{Guid.NewGuid():N}");

    [Fact]
    public async Task DesktopRegistersGitEndpointsAndMobileRequiresOperationsPermission()
    {
        foreach (var folder in new[] { "40_filebase", "10_plugin", "60_tool" })
            Directory.CreateDirectory(Path.Combine(_workspace, folder));
        string[] args = ["--contentRoot", _workspace, "--SkillTreeEditor:WorkspaceRoot", _workspace];
        await using var desktop = EditorApplication.Create(args);
        await using var mobile = EditorApplication.Create([.. args, "--SkillTreeEditor:MobileOrigin", "https://pc.tailnet.ts.net", "--SkillTreeEditor:MobilePort", "5285"]);

        Assert.Contains(Routes(desktop), route => route.RoutePattern.RawText == "/api/git/commit");
        var mobileGitRoutes = Routes(mobile).Where(route => route.RoutePattern.RawText?.StartsWith("/api/git/", StringComparison.Ordinal) == true).ToArray();
        Assert.Contains(mobileGitRoutes, route => route.RoutePattern.RawText == "/api/git/commit");
        Assert.All(mobileGitRoutes, route => Assert.Same(MobileEndpointMetadata.Operations, route.Metadata.GetMetadata<MobileEndpointMetadata>()));
    }

    [Fact]
    public async Task LocalDesktopCanDraftAndCommitOnlySelectedStagedChanges()
    {
        await PrepareAsync();
        var options = Microsoft.Extensions.Options.Options.Create(new MasterDataAiOptions());
        var settings = new MasterDataAiSettingsService(new ConfigurationBuilder().Build(), options);
        var handler = new OpenAiStubHandler();
        using var providerHttp = new HttpClient(handler);
        var builder = WebApplication.CreateBuilder(new WebApplicationOptions { ContentRootPath = _workspace });
        builder.WebHost.UseUrls("http://127.0.0.1:0");
        builder.Configuration["SkillTreeEditor:DesktopSessionToken"] = NativeToken;
        builder.Services.AddSingleton(new WorkspacePaths(_workspace));
        builder.Services.AddSingleton<WorkspaceMutationGate>();
        builder.Services.AddSingleton<GitWorkspaceService>();
        builder.Services.AddSingleton(settings);
        builder.Services.AddSingleton(new MasterDataAiProvider(providerHttp, options));
        builder.Services.AddTransient<GitCommitMessageService>();
        await using var app = builder.Build();
        app.Use(async (context, next) =>
        {
            var remoteIp = context.Connection.RemoteIpAddress;
            try
            {
                if (context.Request.Headers.ContainsKey("X-Test-Non-Loopback"))
                    context.Connection.RemoteIpAddress = IPAddress.Parse("192.0.2.10");
                await next();
            }
            finally { context.Connection.RemoteIpAddress = remoteIp; }
        });
        app.UseMiddleware<LocalEditorRequestBoundaryMiddleware>();
        app.UseMiddleware<DesktopSessionBoundaryMiddleware>();
        app.MapGitWorkspaceEndpoints();
        await app.StartAsync();
        var address = app.Services.GetRequiredService<IServer>().Features.Get<IServerAddressesFeature>()!.Addresses.Single();
        using var client = new HttpClient { BaseAddress = new Uri(address) };

        using var noSession = await client.GetAsync("/api/git/status");
        Assert.Equal(HttpStatusCode.Forbidden, noSession.StatusCode);
        client.DefaultRequestHeaders.Add(DesktopSessionBoundaryMiddleware.HeaderName, NativeToken);
        using var remote = new HttpRequestMessage(HttpMethod.Get, "/api/git/status");
        remote.Headers.Add("X-Test-Non-Loopback", "test");
        using var remoteResponse = await client.SendAsync(remote);
        Assert.Equal(HttpStatusCode.Forbidden, remoteResponse.StatusCode);

        using var oversized = await client.PostAsync("/api/git/stage", new StringContent(new string('x', 8193), Encoding.UTF8, "application/json"));
        Assert.Equal(HttpStatusCode.RequestEntityTooLarge, oversized.StatusCode);
        using var unspecifiedStage = await client.PostAsJsonAsync("/api/git/stage", new { path = FileName });
        Assert.Equal(HttpStatusCode.BadRequest, unspecifiedStage.StatusCode);
        using var unstage = await client.PostAsJsonAsync("/api/git/stage", new { path = FileName, staged = false });
        Assert.Equal(HttpStatusCode.NoContent, unstage.StatusCode);
        using var stage = await client.PostAsJsonAsync("/api/git/stage", new { path = FileName, staged = true });
        Assert.Equal(HttpStatusCode.NoContent, stage.StatusCode);
        using var status = await client.GetAsync("/api/git/status");
        Assert.Equal(HttpStatusCode.OK, status.StatusCode);
        Assert.True(status.Headers.CacheControl?.NoStore);
        using var statusBody = JsonDocument.Parse(await status.Content.ReadAsStringAsync());
        var revision = statusBody.RootElement.GetProperty("revision").GetString();
        var selection = new { paths = new[] { FileName }, revision };

        using var crossOrigin = new HttpRequestMessage(HttpMethod.Post, "/api/git/message") { Content = JsonContent.Create(selection) };
        crossOrigin.Headers.Add("Origin", "https://other.example");
        using var blockedResponse = await client.SendAsync(crossOrigin);
        Assert.Equal(HttpStatusCode.Forbidden, blockedResponse.StatusCode);
        using var missingSettings = await client.PostAsJsonAsync("/api/git/message", selection);
        Assert.Equal(HttpStatusCode.Conflict, missingSettings.StatusCode);
        Assert.Null(handler.Payload);

        settings.Update(new("test-key", "configured-model"));
        using var draft = await client.PostAsJsonAsync("/api/git/message", selection);
        var draftJson = await draft.Content.ReadAsStringAsync();
        Assert.True(draft.StatusCode == HttpStatusCode.OK, draftJson);
        Assert.True(draft.Headers.CacheControl?.NoStore);
        using var draftBody = JsonDocument.Parse(draftJson);
        Assert.Equal("feat: マスターを追加", draftBody.RootElement.GetProperty("message").GetString());

        using var providerPayload = JsonDocument.Parse(Assert.IsType<string>(handler.Payload));
        var request = providerPayload.RootElement;
        Assert.Equal("https://api.openai.com/v1/responses", handler.RequestUri);
        Assert.Equal("Bearer test-key", handler.Authorization);
        Assert.Equal("configured-model", request.GetProperty("model").GetString());
        Assert.False(request.GetProperty("store").GetBoolean());
        var format = request.GetProperty("text").GetProperty("format");
        Assert.True(format.GetProperty("strict").GetBoolean());
        Assert.False(format.GetProperty("schema").GetProperty("additionalProperties").GetBoolean());
        var input = request.GetProperty("input")[1].GetProperty("content").GetString()!;
        using var context = JsonDocument.Parse(input);
        Assert.Equal(Rules, context.RootElement.GetProperty("rules").GetString()?.Replace("\r\n", "\n"));
        Assert.Contains("selected-master-data", context.RootElement.GetProperty("patch").GetString());
        Assert.DoesNotContain("unrelated.yml", input);
        Assert.DoesNotContain("unrelated-data", input);
        Assert.Equal("initial", (await GitAsync("log", "-1", "--format=%s")).Trim());
        Assert.Equal(new[] { FileName, "unrelated.yml" }, (await GitAsync("diff", "--cached", "--name-only")).Split('\n', StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries));

        using var committed = await client.PostAsJsonAsync("/api/git/commit", new { selection.paths, revision, message = "feat: マスターを追加" });
        var committedJson = await committed.Content.ReadAsStringAsync();
        Assert.True(committed.StatusCode == HttpStatusCode.OK, committedJson);
        using var committedBody = JsonDocument.Parse(committedJson);
        var head = (await GitAsync("rev-parse", "HEAD")).Trim();
        Assert.Equal(head, committedBody.RootElement.GetProperty("hash").GetString());
        Assert.Equal("feat: マスターを追加", committedBody.RootElement.GetProperty("subject").GetString());
        Assert.Equal(FileName, (await GitAsync("diff-tree", "-r", "--no-commit-id", "--name-only", head)).Trim());
        Assert.Equal("unrelated.yml", (await GitAsync("diff", "--cached", "--name-only")).Trim());
    }

    private async Task PrepareAsync()
    {
        Directory.CreateDirectory(_workspace);
        await GitAsync("init", "--initial-branch=develop");
        var info = Directory.CreateDirectory(Path.Combine(_workspace, ".git", "info"));
        await File.AppendAllTextAsync(Path.Combine(info.FullName, "exclude"), "\n.backups/\n");
        await GitAsync("config", "user.name", "Git API Test");
        await GitAsync("config", "user.email", "test@example.com");
        await GitAsync("config", "commit.gpgSign", "false");
        await GitAsync("config", "core.hooksPath", ".git/test-hooks");
        await File.WriteAllTextAsync(Path.Combine(_workspace, "COMMIT_RULES.md"), Rules);
        await GitAsync("add", "--", "COMMIT_RULES.md");
        await GitAsync("commit", "-m", "initial");
        await File.WriteAllTextAsync(Path.Combine(_workspace, FileName), "name: selected-master-data\n");
        await File.WriteAllTextAsync(Path.Combine(_workspace, "unrelated.yml"), "name: unrelated-data\n");
        await GitAsync("add", "--", FileName, "unrelated.yml");
    }

    private async Task<string> GitAsync(params string[] arguments)
    {
        var start = new ProcessStartInfo("git")
        {
            WorkingDirectory = _workspace, UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true
        };
        foreach (var argument in arguments) start.ArgumentList.Add(argument);
        using var process = Process.Start(start)!;
        var output = process.StandardOutput.ReadToEndAsync();
        var error = process.StandardError.ReadToEndAsync();
        await process.WaitForExitAsync();
        var standardError = await error;
        Assert.True(process.ExitCode == 0, standardError);
        return await output;
    }

    private static IEnumerable<RouteEndpoint> Routes(WebApplication app) =>
        ((IEndpointRouteBuilder)app).DataSources.SelectMany(source => source.Endpoints).OfType<RouteEndpoint>();

    public void Dispose()
    {
        if (!Directory.Exists(_workspace)) return;
        if (OperatingSystem.IsWindows())
        {
            foreach (var file in Directory.EnumerateFiles(_workspace, "*", SearchOption.AllDirectories))
            {
                var attributes = File.GetAttributes(file);
                if ((attributes & FileAttributes.ReadOnly) != 0)
                    File.SetAttributes(file, attributes & ~FileAttributes.ReadOnly);
            }
        }
        Directory.Delete(_workspace, recursive: true);
    }

    private sealed class OpenAiStubHandler : HttpMessageHandler
    {
        public string? Payload { get; private set; }
        public string? RequestUri { get; private set; }
        public string? Authorization { get; private set; }

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            Payload = await request.Content!.ReadAsStringAsync(cancellationToken);
            RequestUri = request.RequestUri?.AbsoluteUri;
            Authorization = request.Headers.Authorization?.ToString();
            return new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = JsonContent.Create(new
                {
                    status = "completed", output = new[]
                    {
                        new { type = "message", content = new[]
                        {
                            new { type = "output_text", text = """{"message":"feat: マスターを追加"}""" }
                        } }
                    }
                })
            };
        }
    }
}
