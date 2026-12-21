using System.Globalization;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;
using System.Xml;
using System.Xml.Linq;
using AstralRecordWeb.Options;
using AstralRecordWeb.Services;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed record NoteText(string Slug, string Version, string Title, string Summary, string PublishedAt,
    string Body, ReleaseConfirmation[] Releases);
internal sealed record NotePreview(string Html, string ReleaseUrl);

internal static class ReleaseNoteMarkdown
{
    private const string DateFormat = "yyyy-MM-dd'T'HH:mm:sszzz";

    internal static DateTimeOffset Validate(NoteText note)
    {
        if (note.Slug is not { Length: <= 80 } || !Regex.IsMatch(note.Slug, @"\A[a-z0-9]+(?:-[a-z0-9]+)*\z"))
            throw new ArgumentException("公開 URL の末尾には半角小文字・数字と単語間のハイフンを使ってください。");
        if (note.Version is not { Length: <= 64 } || !Regex.IsMatch(note.Version, @"\A[0-9]+\.[0-9]+\.[0-9]+\z"))
            throw new ArgumentException("公開バージョンは 0.1.0 の形式で入力してください。");
        if (!DateTimeOffset.TryParseExact(note.PublishedAt, DateFormat, CultureInfo.InvariantCulture,
                DateTimeStyles.None, out var date) || date.Offset != TimeSpan.FromHours(9))
            throw new ArgumentException("公開日時は日本時間で指定してください。");
        if (!SingleLine(note.Title, 200) || !SingleLine(note.Summary, 500))
            throw new ArgumentException("タイトルは200文字、概要は500文字までの1行で入力してください。改行と区切り記号 --- は使えません。");
        if (string.IsNullOrWhiteSpace(note.Body) || note.Body.Length > 50000
            || note.Body.Contains('\0') || Regex.IsMatch(note.Body, @"</?[a-zA-Z!][^>]*>"))
            throw new ArgumentException("本文は HTML タグを含まない5万文字以内の Markdown で入力してください。");
        if (note.Releases is null || note.Releases.Length > 5
            || note.Releases.Any(r => r is null || r.Kind is not ("Api" or "Minestom" or "Filebase" or "World" or "Web")
                || r.ReleaseId is not { Length: 64 } || !Regex.IsMatch(r.ReleaseId, @"\A[0-9a-f]{64}\z"))
            || note.Releases.DistinctBy(r => r.Kind).Count() != note.Releases.Length)
            throw new ArgumentException("リリース管理の版を種類ごとに1件ずつ指定してください。");
        return date;
    }

    private static bool SingleLine(string value, int max) =>
        !string.IsNullOrWhiteSpace(value) && value.Length <= max && !value.Any(char.IsControl)
        && !value.Contains("---", StringComparison.Ordinal);

    public static string Format(NoteText text, bool publish, bool discord) =>
        $"""
        ---
        slug: {text.Slug}
        version: {text.Version}
        title: "{text.Title.Trim()}"
        summary: "{text.Summary.Trim()}"
        publishedAt: {text.PublishedAt}
        status: {(publish ? "published" : "draft")}
        notifyDiscord: {(publish && discord ? "true" : "false")}
        ---

        {text.Body.TrimEnd()}
        """ + "\n";

    internal static (NoteText Text, bool Published, bool Notify) Parse(string source)
    {
        using var reader = new StringReader(source);
        if (reader.ReadLine() != "---") throw new InvalidDataException();
        var fields = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        while (true)
        {
            var line = reader.ReadLine() ?? throw new InvalidDataException();
            if (line == "---") break;
            if (string.IsNullOrWhiteSpace(line)) continue;
            var split = line.IndexOf(':');
            if (split < 1) throw new InvalidDataException();
            var value = line[(split + 1)..].Trim();
            if (value.Length >= 2 && value[0] is '"' or '\'' && value[^1] == value[0]) value = value[1..^1];
            if (!fields.TryAdd(line[..split].Trim(), value)) throw new InvalidDataException();
        }
        if (fields.Count != 7 || !bool.TryParse(fields.GetValueOrDefault("notifyDiscord"), out var notify)
            || fields.GetValueOrDefault("status") is not ("published" or "draft")) throw new InvalidDataException();
        var text = new NoteText(fields["slug"], fields["version"], fields["title"], fields["summary"],
            fields["publishedAt"], reader.ReadToEnd().TrimStart('\n', '\r').TrimEnd(), []);
        return (text, fields["status"] == "published", notify);
    }

    // 公開前の一時ファイルは Web の監視先・正本の外に置き、実際の Web と同じパーサーで検査する。
    internal static async Task<NotePreview> PreviewAsync(NoteText note, IWebHostEnvironment host,
        ILogger<ReleaseNoteCatalog> logger, CancellationToken token)
    {
        var date = Validate(note);
        var temp = Directory.CreateTempSubdirectory("astral-note-");
        var file = Path.Combine(temp.FullName, "preview.md");
        try
        {
            // Web は未来日を一覧から除外するため、下書きの検査時だけ公開済み日時を使う。
            var sample = date <= DateTimeOffset.UtcNow ? note : note with { PublishedAt = "2000-01-01T00:00:00+09:00" };
            await File.WriteAllTextAsync(file, Format(sample, true, false), token);
            var options = Microsoft.Extensions.Options.Options.Create(new ReleaseNoteOptions { ContentRootRelativePath = temp.FullName });
            var catalog = new ReleaseNoteCatalog(host, options, logger);
            var document = (await catalog.GetPublishedAsync(token)).SingleOrDefault();
            if (document is null || document.Slug != note.Slug || document.Version != note.Version)
                throw new ArgumentException("Web の形式で読み取れません。公開情報を確認してください。");
            return new(SafePreview(document.Html), document.ReleaseUrl);
        }
        finally
        {
            File.Delete(file);
            temp.Delete();
        }
    }

    // Web 側での Markdown 拡張も含めて確認する。プレビューには属性・リンク先を一切渡さない。
    private static string SafePreview(string html)
    {
        const string invalid = "本文の形式が安全に表示できません。見出し・段落・箇条書き・強調・HTTPS リンクをお使いください。";
        XElement root;
        try { root = XElement.Parse("<article>" + html + "</article>", LoadOptions.PreserveWhitespace); }
        catch (XmlException) { throw new ArgumentException(invalid); }
        foreach (var tag in root.Descendants())
        {
            if (tag.Name.Namespace != XNamespace.None || tag.Name.LocalName is not
                ("p" or "ul" or "ol" or "li" or "strong" or "em" or "del" or "blockquote" or "code" or "pre"
                or "hr" or "br" or "h1" or "h2" or "h3" or "h4" or "h5" or "h6" or "a"
                or "table" or "thead" or "tbody" or "tr" or "th" or "td"))
                throw new ArgumentException(invalid);
            foreach (var attr in tag.Attributes())
            {
                if (attr.Name == "id" && tag.Name.LocalName.StartsWith('h')) continue;
                if (tag.Name == "a" && (attr.Name == "title" || attr.Name == "href"
                    && Uri.TryCreate(attr.Value, UriKind.Absolute, out var url) && url.Scheme == Uri.UriSchemeHttps
                    && url.UserInfo.Length == 0)) continue;
                throw new ArgumentException(invalid);
            }
            tag.RemoveAttributes();
        }
        return root.ToString(SaveOptions.DisableFormatting);
    }
}
