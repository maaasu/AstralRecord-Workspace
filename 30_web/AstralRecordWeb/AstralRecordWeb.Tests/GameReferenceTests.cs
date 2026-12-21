using System.Net;
using System.Net.Http.Json;
using System.Text.Json;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Mvc.Testing;
using Microsoft.AspNetCore.TestHost;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.FileProviders;
using Microsoft.Extensions.Logging;
using Xunit;
using static AstralRecordWeb.Tests.SkillTreeEditorTests;

namespace AstralRecordWeb.Tests;

public sealed class GameReferenceTests : IDisposable
{
    private readonly DirectoryInfo folder = Directory.CreateTempSubdirectory();
    private readonly EditorHandler prod = new();
    private readonly EditorHandler dev = new();
    private string Selector => System.IO.Path.Combine(folder.FullName, "appsettings.GameReference.json");
    private string Switch(string target)
    {
        var revision = Guid.NewGuid().ToString("N");
        File.WriteAllText(Selector, JsonSerializer.Serialize(new { target, revision }));
        return revision;
    }

    private WebApplicationFactory<Program> CreateSite(bool configured = true) =>
        new EditorFactory(prod).WithWebHostBuilder(builder => builder.ConfigureTestServices(services =>
        {
            var configuration = new ConfigurationBuilder().AddInMemoryCollection().Build();
            if (configured) configuration["AstralRecordApiDev:ApiKey"] = "fixture-dev-only";
            services.AddScoped(provider => new GameReference(new Site(folder.FullName), configuration, provider,
                provider.GetRequiredService<ILogger<GameReference>>()));
            services.AddHttpClient(GameReference.DevClient).ConfigurePrimaryHttpMessageHandler(() => dev);
        }));

    [Fact]
    public async Task SwitchRoutesEditsAndCancellationAndRejectsOldFormsAcrossRollback()
    {
        await using var app = CreateSite();
        using var client = app.CreateClient(new() { BaseAddress = new("https://localhost"), AllowAutoRedirect = false });
        Switch("dev");
        Assert.Equal(HttpStatusCode.Unauthorized, (await client.GetAsync(SkillTreeEditorTests.Path)).StatusCode);
        Assert.Empty(dev.Calls);
        File.Delete(Selector);
        client.DefaultRequestHeaders.Add("X-Editor-Test-Identity", "yes");
        var original = await client.GetStringAsync(SkillTreeEditorTests.Path);
        Assert.Single(prod.Calls);
        Assert.Empty(dev.Calls);
        client.DefaultRequestHeaders.Add("RequestVerificationToken", Token(original));
        var revision = Switch("dev");
        var operationId = Guid.NewGuid();
        var change = new { operationId, targetServerId = "test", expectedDefinitionGenerationId = "fixture-generation",
            expectedPlayerStateVersion = 4, action = "UNLOCK", nodeId = "power", sourceClassId = "swordsman" };
        var submit = SkillTreeEditorTests.Path + "?handler=Operation";
        Assert.Equal(HttpStatusCode.Conflict, (await client.PostAsJsonAsync(submit, change)).StatusCode);
        Assert.Empty(dev.Calls);
        var html = await client.GetStringAsync(SkillTreeEditorTests.Path);
        Assert.Equal(HttpStatusCode.NotFound, (await client.GetAsync("/appsettings.GameReference.json")).StatusCode);
        Assert.Equal(HttpStatusCode.NotFound, (await client.GetAsync("/appsettings.json")).StatusCode);
        Assert.Contains($"data-game-revision=\"{revision}\"", html);
        Assert.DoesNotContain("fixture-dev-only", html);
        Assert.DoesNotContain("app-01:1444", html);
        client.DefaultRequestHeaders.Add("X-Game-Revision", revision);
        Assert.Equal(HttpStatusCode.OK, (await client.PostAsJsonAsync(submit, change)).StatusCode);
        Assert.Equal(Actor, dev.Submitted!.Value.GetProperty("actorUserId").GetGuid());
        Assert.Null(prod.Submitted);
        var cancel = SkillTreeEditorTests.Path + "?handler=Cancel&operationId=" + operationId;
        Assert.Equal(HttpStatusCode.OK, (await client.PostAsync(cancel, null)).StatusCode);
        Assert.Contains(dev.Calls, c => c.StartsWith("DELETE "));
        Assert.Single(prod.Calls);
        var prodRevision = Switch("prod");
        Assert.Equal(HttpStatusCode.Conflict, (await client.PostAsync(cancel, null)).StatusCode);
        Assert.Equal(HttpStatusCode.Conflict, (await client.GetAsync(SkillTreeEditorTests.Path + "?handler=State")).StatusCode);
        client.DefaultRequestHeaders.Remove("X-Game-Revision");
        Assert.Equal(HttpStatusCode.Conflict, (await client.PostAsJsonAsync(submit, change)).StatusCode);
        client.DefaultRequestHeaders.Add("X-Game-Revision", prodRevision);
        Assert.Equal(HttpStatusCode.OK, (await client.PostAsJsonAsync(submit, change)).StatusCode);
        Assert.NotNull(prod.Submitted);
    }

    [Fact]
    public async Task DevProfileAndBestiaryUseTheSameActorWithoutMovingProdVisibility()
    {
        await using var app = CreateSite();
        using var client = app.CreateClient(new() { BaseAddress = new("https://localhost"), AllowAutoRedirect = false });
        client.DefaultRequestHeaders.Add("X-Editor-Test-Identity", "yes");
        var revision = Switch("dev");
        var html = await client.GetStringAsync("/MyPage");
        Assert.Contains($"data-hub-page=\"/SkillTree/Index\"", html);
        Assert.Contains(dev.Calls, c => c == $"GET /api/web-profiles/me?viewer_user_uuid={Actor}");
        Assert.Contains(dev.Calls, c => c == $"GET /api/skilltree/editor/{AccountId}?actor_user_id={Actor}");
        Assert.DoesNotContain(prod.Calls, c => c.Contains("skilltree"));
        await client.GetAsync("/bestiary");
        Assert.Contains(dev.Calls, c => c == $"GET /api/web-bestiary?viewer_user_uuid={Actor}");
        using var form = new FormUrlEncodedContent(new Dictionary<string, string>
        {
            ["__RequestVerificationToken"] = Token(html), ["IsPublic"] = "true", ["GameRevision"] = revision
        });
        await client.PostAsync("/MyPage?handler=Visibility", form);
        Assert.Contains(prod.Calls, c => c.StartsWith("PUT /api/web-profiles/me/visibility"));
        Assert.DoesNotContain(dev.Calls, c => c.StartsWith("PUT "));
    }

    [Fact]
    public async Task InvalidOrUnconfiguredReferenceCannotSilentlyFallBackToProd()
    {
        await using var app = CreateSite(configured: false);
        using var client = app.CreateClient(new() { BaseAddress = new("https://localhost") });
        client.DefaultRequestHeaders.Add("X-Editor-Test-Identity", "yes");
        foreach (var target in new[] { "dev", "other" })
        {
            Switch(target);
            Assert.DoesNotContain("data-editor-state", await client.GetStringAsync(SkillTreeEditorTests.Path));
        }
        Assert.Empty(dev.Calls);
        Assert.Empty(prod.Calls);
    }

    private sealed class Site(string root) : IWebHostEnvironment
    {
        public string ContentRootPath { get; set; } = root;
        public string WebRootPath { get; set; } = "";
        public string ApplicationName { get; set; } = "";
        public string EnvironmentName { get; set; } = "";
        public IFileProvider WebRootFileProvider { get; set; } = new NullFileProvider();
        public IFileProvider ContentRootFileProvider { get; set; } = new NullFileProvider();
    }

    public void Dispose() => folder.Delete(recursive: true);
}
