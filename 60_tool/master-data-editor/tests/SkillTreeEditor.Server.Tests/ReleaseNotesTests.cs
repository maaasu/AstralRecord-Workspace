using System.Net;
using System.Net.Http.Json;
using AstralRecordWeb.Options;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Hosting.Server;
using Microsoft.AspNetCore.Hosting.Server.Features;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Logging.Abstractions;
using Microsoft.Extensions.Options;
using SkillTreeEditor.Server.Endpoints;
using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Tests;

public sealed class ReleaseNotesTests : IDisposable
{
    private readonly DirectoryInfo root = Directory.CreateTempSubdirectory();
    private readonly ReleaseNotesService notes;
    private readonly NoteText draft = new("test-note", "0.3.0", "アップデート", "冒険が始まります。",
        "2026-01-01T00:00:00+09:00", "## 見出し\n\n**説明**と[案内](https://example.com/)",
        [new("Api", new string('a', 64)), new("Minestom", new string('b', 64))]);
    private bool deployed;
    private string Site => Path.Combine(root.FullName, "web");
    private string Live => Path.Combine(Site, "release-notes");
    private string Source => Path.Combine(root.FullName, "00_docs", "70_リリースノート");
    private static readonly NullLogger<ReleaseNoteCatalog> Logger = NullLogger<ReleaseNoteCatalog>.Instance;

    public ReleaseNotesTests()
    {
        Directory.CreateDirectory(Source);
        Directory.CreateDirectory(Live);
        notes = new ReleaseNotesService(new(root.FullName), null!, Logger, _ => Task.FromResult(
            draft.Releases.Select(id => new ReleaseCandidate(id.Kind, id.ReleaseId, "2026-01-01T00:00:00Z", "abc",
                "2026-01-01T01:00:00Z", deployed || id.Kind == "Api" ? "2026-01-01T02:00:00Z" : "")).ToArray()), Site);
    }

    private static ReleaseNoteCatalog Web(string directory) => new(null!,
        Microsoft.Extensions.Options.Options.Create(new ReleaseNoteOptions { ContentRootRelativePath = directory }), Logger);

    [Fact]
    public async Task DraftPublishAndCorrectionRespectTheWebCatalogAndReleaseEvidence()
    {
        var saved = await notes.SaveAsync(new(null, null, draft), default);
        Assert.Empty(await Web(Source).GetPublishedAsync(default));
        Assert.Empty(Directory.GetFiles(Live));
        var preview = await notes.PreviewAsync(draft, default);
        Assert.Contains("<strong>説明</strong>", preview.Html);
        Assert.DoesNotContain("href", preview.Html);
        NotePublish publish = new(saved.FileName, saved.Revision, true, false, null);
        await Assert.ThrowsAsync<InvalidOperationException>(() => notes.PublishAsync(publish, default));
        deployed = true;
        await Assert.ThrowsAsync<ArgumentException>(() => notes.PublishAsync(publish with { Confirmed = false }, default));
        await Assert.ThrowsAsync<ArgumentException>(() => notes.PublishAsync(publish with { NotifyDiscord = true }, default));
        using (File.Open(Path.Combine(Site, ".astralrecord-web-deploy.lock"), FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None))
            await Assert.ThrowsAnyAsync<IOException>(() => notes.PublishAsync(publish, default));
        Assert.Empty(Directory.GetFiles(Live));
        var published = await notes.PublishAsync(publish, default);
        var document = Assert.Single(await Web(Live).GetPublishedAsync(default));
        Assert.Equal(document.ContentSha256, Assert.Single(await Web(Source).GetPublishedAsync(default)).ContentSha256);
        Assert.False(document.NotifyDiscord);
        Assert.Equal(2, published.Text.Releases.Length);
        var edit = await notes.SaveAsync(new(saved.FileName, published.Revision, draft with { Title = "訂正" }), default);
        Assert.Equal(draft.Title, Assert.Single(await Web(Source).GetPublishedAsync(default)).Title);
        await Assert.ThrowsAsync<InvalidOperationException>(() => notes.PublishAsync(publish, default));
        await notes.PublishAsync(new(edit.FileName, edit.Revision, true, true, draft.Slug), default);
        var corrected = Assert.Single(await Web(Live).GetPublishedAsync(default));
        Assert.Equal("訂正", corrected.Title);
        Assert.True(corrected.NotifyDiscord);
    }

    [Fact]
    public async Task RejectsCollisionsTamperingAndUnsafeMarkdown()
    {
        await Assert.ThrowsAsync<ArgumentException>(() => notes.SaveAsync(new("../x.md", "", draft), default));
        foreach (var content in new[] { draft with { Slug = "../x" }, draft with { Title = "a\nstatus: published" },
            draft with { PublishedAt = "2026-02-30T00:00:00+09:00" }, draft with { Body = "<script>alert(1)</script>" },
            draft with { Body = "![追跡](https://example.com/a.png)" }, draft with { Body = "[実行](javascript:alert)" },
            draft with { Body = "## 見出し {onclick=alert}" } })
            await Assert.ThrowsAsync<ArgumentException>(() => notes.PreviewAsync(content, default));
        var first = await notes.SaveAsync(new(null, null, draft), default);
        await Assert.ThrowsAsync<InvalidOperationException>(() => notes.SaveAsync(new(null, null, draft), default));
        await Assert.ThrowsAsync<InvalidOperationException>(() => notes.SaveAsync(new(null, null, draft with { Version = "0.4.0" }), default));
        deployed = true;
        var modified = Path.Combine(Live, first.FileName);
        File.WriteAllText(modified, ReleaseNoteMarkdown.Format(draft with { Title = "別の記事" }, true, false));
        await Assert.ThrowsAsync<InvalidOperationException>(() => notes.PublishAsync(new(first.FileName, first.Revision, true, false, null), default));
        Assert.Equal("別の記事", Assert.Single(await Web(Live).GetPublishedAsync(default)).Title);
    }

    [Fact]
    public async Task DesktopSessionRequiredEvenForDrafts()
    {
        var builder = WebApplication.CreateBuilder();
        builder.WebHost.UseUrls("http://127.0.0.1:0");
        builder.Configuration["SkillTreeEditor:DesktopSessionToken"] = "test-session";
        builder.Services.AddSingleton(new WorkspacePaths(root.FullName));
        builder.Services.AddSingleton<ToolJobService>(sp => new(sp.GetRequiredService<WorkspacePaths>(), builder.Configuration, null!));
        await using var app = builder.Build();
        app.UseMiddleware<DesktopSessionBoundaryMiddleware>();
        app.MapReleaseNotesEndpoints();
        await app.StartAsync();
        var address = Assert.Single(app.Services.GetRequiredService<IServer>().Features.Get<IServerAddressesFeature>()!.Addresses);
        using var client = new HttpClient { BaseAddress = new(address) };
        const string path = "/api/release-notes/draft";
        NoteSave request = new(null, null, draft);
        Assert.Equal(HttpStatusCode.Forbidden, (await client.PutAsJsonAsync(path, request)).StatusCode);
        client.DefaultRequestHeaders.Add(DesktopSessionBoundaryMiddleware.HeaderName, "test-session");
        Assert.Equal(HttpStatusCode.OK, (await client.PutAsJsonAsync(path, request)).StatusCode);
        Assert.Single(notes.List());
    }

    public void Dispose() => root.Delete(true);
}
