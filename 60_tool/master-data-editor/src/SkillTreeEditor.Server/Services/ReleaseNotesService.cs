using System.Globalization;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;
using AstralRecordWeb.Services;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

internal sealed record EditorNote(string FileName, string Revision, bool Published, bool Draft, bool NotifyDiscord, NoteText Text);
[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record NoteSave(string? FileName, string? Revision, NoteText Text);
[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record NotePublish(string FileName, string Revision, bool Confirmed, bool NotifyDiscord, string? DiscordSlug);

internal sealed class ReleaseNotesService(WorkspacePaths workspace, IWebHostEnvironment host,
    ILogger<ReleaseNoteCatalog> logger, Func<CancellationToken, Task<ReleaseCandidate[]>> releases,
    string webRoot = @"\\APP-01\app-01\AstralRecordWeb")
{
    private readonly string root = Path.Combine(workspace.WorkspaceRoot, "00_docs", "70_リリースノート");
    private static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web);
    private sealed record Binding(string SourceHash, ReleaseConfirmation[] Releases, NoteText? Pending);
    private static string Hash(string text) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(text.ReplaceLineEndings("\n"))));

    internal Task<NotePreview> PreviewAsync(NoteText text, CancellationToken token) =>
        ReleaseNoteMarkdown.PreviewAsync(text, host, logger, token);

    internal EditorNote[] List()
    {
        new MasterDataPaths(workspace).RequireNoLinks(root);
        return Directory.EnumerateFiles(root, "*.md")
            .Where(file => !Path.GetFileName(file).Equals("README.md", StringComparison.OrdinalIgnoreCase))
            .Select(file => Read(Path.GetFileName(file)))
            .OrderByDescending(note => note.Text.PublishedAt).ToArray();
    }

    private string PathFor(string fileName)
    {
        if (string.IsNullOrWhiteSpace(fileName) || !Regex.IsMatch(fileName, @"\A[0-9]{4}-[0-9]{2}-[0-9]{2}-v[0-9]+\.[0-9]+\.[0-9]+\.md\z")
            || !DateOnly.TryParseExact(fileName[..10], "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out _))
            throw new ArgumentException("リリースノートのファイル名を確認してください。");
        var path = SafePath.UnderRoot(root, fileName);
        var guard = new MasterDataPaths(workspace);
        guard.RequireNoLinks(path);
        guard.RequireNoLinks(path + ".json");
        return path;
    }

    private EditorNote Read(string name)
    {
        string path = PathFor(name);
        var markdown = File.ReadAllText(path);
        var (text, published, notify) = ReleaseNoteMarkdown.Parse(markdown);
        var raw = File.Exists(path + ".json") ? File.ReadAllText(path + ".json") : "";
        var binding = raw.Length == 0 ? null : JsonSerializer.Deserialize<Binding>(raw, Json) ?? throw new InvalidDataException();
        if (binding != null && binding.SourceHash != Hash(markdown))
            throw new InvalidOperationException($"{name} の原本が版の紐付け後に変更されました。整合性を確認してください。");
        var editing = binding?.Pending ?? text with { Releases = binding?.Releases ?? [] };
        if (editing.Slug != text.Slug || editing.Version != text.Version) throw new InvalidDataException();
        return new(name, Hash(markdown + "\0" + raw), published, !published || binding?.Pending != null, notify, editing);
    }

    internal async Task<EditorNote> SaveAsync(NoteSave request, CancellationToken token)
    {
        var text = request.Text ?? throw new ArgumentException("公開情報を入力してください。");
        var at = ReleaseNoteMarkdown.Validate(text);
        await PreviewAsync(text, token);
        await using var gate = await new WorkspaceMutationGate(workspace).EnterAsync(token);
        var name = request.FileName ?? $"{at:yyyy-MM-dd}-v{text.Version}.md";
        var path = PathFor(name);
        var items = List();
        var previous = items.SingleOrDefault(entry => entry.FileName == name);
        if (request.FileName is null)
        {
            if (previous != null || request.Revision != null || File.Exists(path + ".json"))
                throw new InvalidOperationException("同じファイル名が存在します。既存のノートを確認してください。");
        }
        else
        {
            RequireCurrent(previous, request.Revision);
            if (previous!.Text.Version != text.Version || previous.Published && previous.Text.Slug != text.Slug)
                throw new InvalidOperationException("保存済みの公開バージョンや公開後の URL は変更できません。");
        }
        if (items.Any(item => item.FileName != name && (item.Text.Slug.Equals(text.Slug, StringComparison.OrdinalIgnoreCase)
            || item.Text.Version == text.Version))) throw new InvalidOperationException("公開 URL またはバージョンが重複しています。");

        token.ThrowIfCancellationRequested();
        if (previous?.Published == true)
        {
            // 公開中の記事を下書きへ戻すと次回の Web 更新で消える。修正途中の本文は Web 対象外に保存する。
            var existing = File.Exists(path + ".json")
                ? JsonSerializer.Deserialize<Binding>(File.ReadAllText(path + ".json"), Json)!.Releases : [];
            AtomicWrite(path + ".json", JsonSerializer.Serialize(new Binding(Hash(File.ReadAllText(path)), existing, text), Json));
        }
        else
        {
            WriteSource(path, ReleaseNoteMarkdown.Format(text, false, false), text.Releases);
        }
        return Read(name);
    }

    internal async Task<EditorNote> PublishAsync(NotePublish request, CancellationToken token)
    {
        if (!request.Confirmed) throw new ArgumentException("公開の確認が必要です。");
        var entry = Read(request.FileName);
        RequireCurrent(entry, request.Revision);
        if (!entry.Draft) throw new InvalidOperationException("下書きを保存してから公開してください。");
        var text = entry.Text;
        if (request.NotifyDiscord && request.DiscordSlug != text.Slug)
            throw new ArgumentException("Discord 通知の対象 URL を確認してください。");
        if (ReleaseNoteMarkdown.Validate(text) > DateTimeOffset.UtcNow)
            throw new ArgumentException("公開日時を過ぎてから公開してください。未来の日時は下書きで保存できます。");
        await PreviewAsync(text, token);
        if (text.Releases.Length == 0) throw new ArgumentException("本番配布済みの版を選んでください。");
        var latest = await releases(token);
        if (text.Releases.Any(link => !latest.Any(r => r.Kind == link.Kind && r.ReleaseId == link.ReleaseId
                && !string.IsNullOrWhiteSpace(r.ConfirmedAtUtc) && !string.IsNullOrWhiteSpace(r.DeployedAtUtc))))
            throw new InvalidOperationException("紐付けたすべての版について動作確認と本番配布の記録が必要です。");
        await using var gate = await new WorkspaceMutationGate(workspace).EnterAsync(token);
        var notes = List();
        RequireCurrent(notes.SingleOrDefault(n => n.FileName == entry.FileName), request.Revision);
        if (notes.Any(n => n.FileName != entry.FileName && (n.Text.Slug == text.Slug || n.Text.Version == text.Version)))
            throw new InvalidOperationException("ほかのノートと URL またはバージョンが重複しています。");
        return await Task.Run(() => PublishFiles(entry, request.NotifyDiscord, token), token);
    }

    private EditorNote PublishFiles(EditorNote entry, bool discord, CancellationToken token)
    {
        var source = PathFor(entry.FileName);
        var live = Path.Combine(webRoot, "release-notes");
        var destination = Path.Combine(live, entry.FileName);
        var deployLock = Path.Combine(webRoot, ".astralrecord-web-deploy.lock");
        var boundary = new MasterDataPaths(new WorkspacePaths(webRoot));
        boundary.RequireNoLinks(deployLock);
        boundary.RequireNoLinks(destination);
        // WebDeployment.ps1 の Enter-DotNetDeploymentLock と共通の排他。
        using var lease = File.Open(deployLock, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
        if (!Directory.Exists(live) || File.Exists(Path.Combine(webRoot, "app_offline.htm")))
            throw new InvalidOperationException("Web が停止中または配置先が未準備です。公開できません。");
        var original = File.ReadAllText(source);
        var published = ReleaseNoteMarkdown.Format(entry.Text, true, discord);
        foreach (var file in Directory.EnumerateFiles(live, "*.md"))
        {
            if (Path.GetFileName(file).Equals("README.md", StringComparison.OrdinalIgnoreCase)) continue;
            boundary.RequireNoLinks(file);
            var raw = File.ReadAllText(file);
            var (other, isPublished, _) = ReleaseNoteMarkdown.Parse(raw);
            if (file.Equals(destination, StringComparison.OrdinalIgnoreCase))
            {
                if (Hash(raw) != Hash(original) && Hash(raw) != Hash(published)
                    && (isPublished || entry.Published || other.Slug != entry.Text.Slug || other.Version != entry.Text.Version))
                    throw new InvalidOperationException("Web の記事と原本が異なります。上書きせず停止しました。");
            }
            else if (other.Slug == entry.Text.Slug || other.Version == entry.Text.Version)
                throw new InvalidOperationException("Web に同じ URL またはバージョンの記事があります。");
        }

        // 先に両方の書き込みを準備する。Web の最終置換が失敗したら原本と紐付けを元へ戻す。
        var staged = destination + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.WriteAllText(staged, published);
            RequireCurrent(Read(entry.FileName), entry.Revision);
            var binding = File.ReadAllText(source + ".json");
            token.ThrowIfCancellationRequested();
            WriteSource(source, published, entry.Text.Releases);
            try { File.Move(staged, destination, overwrite: true); }
            catch
            {
                AtomicWrite(source, original);
                AtomicWrite(source + ".json", binding);
                throw;
            }
        }
        finally { File.Delete(staged); }
        return Read(entry.FileName);
    }

    private static void RequireCurrent(EditorNote? item, string? revision)
    {
        if (item == null || item.Revision != revision)
            throw new InvalidOperationException("原本が更新されました。一覧を再読込してください。");
    }

    private static void WriteSource(string path, string markdown, ReleaseConfirmation[] releases)
    {
        var original = File.Exists(path) ? File.ReadAllText(path) : null;
        AtomicWrite(path, markdown, original is not null);
        try { AtomicWrite(path + ".json", JsonSerializer.Serialize(new Binding(Hash(markdown), releases, null), Json)); }
        catch
        {
            if (original == null) File.Delete(path);
            else AtomicWrite(path, original);
            throw;
        }
    }

    private static void AtomicWrite(string path, string text, bool overwrite = true)
    {
        var temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.WriteAllText(temp, text);
            File.Move(temp, path, overwrite);
        }
        finally { File.Delete(temp); }
    }
}
