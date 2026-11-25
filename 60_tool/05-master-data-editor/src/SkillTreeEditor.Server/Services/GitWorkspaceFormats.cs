using System.Text;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

internal static class GitWorkspaceFormats
{
    internal const string LogFormat = "%H%x00%P%x00%D%x00%s%x00%an%x00%aI";
    private const string BranchPrefix = "# branch.head ";
    private const string HeadPrefix = "# branch.oid ";

    internal static (string? Branch, string? Head, List<GitChange> Staged, List<GitChange> Unstaged, string IndexState)
        ReadStatus(string text)
    {
        string? branch = null, head = null;
        List<GitChange> staged = [], unstaged = [];
        var indexState = new StringBuilder();
        var records = Records(text);
        for (var index = 0; index < records.Length; index++)
        {
            var line = records[index];
            if (line.StartsWith(BranchPrefix, StringComparison.Ordinal))
                branch = line[BranchPrefix.Length..] == "(detached)" ? null : line[BranchPrefix.Length..];
            else if (line.StartsWith(HeadPrefix, StringComparison.Ordinal))
                head = line[HeadPrefix.Length..] == "(initial)" ? null : line[HeadPrefix.Length..];
            else if (line.StartsWith("? ", StringComparison.Ordinal))
                unstaged.Add(new(line[2..], null, "?"));
            else if (line[0] == 'u')
            {
                var fields = line.Split(' ', 11);
                if (fields.Length != 11) throw InvalidOutput();
                unstaged.Add(new(fields[10], null, "U"));
            }
            else if (line[0] is '1' or '2')
            {
                var rename = line[0] == '2';
                var fieldCount = rename ? 10 : 9;
                var fields = line.Split(' ', fieldCount);
                if (fields.Length != fieldCount || fields[1].Length != 2 || (rename && index + 1 >= records.Length))
                    throw InvalidOutput();
                var path = fields[^1];
                var original = rename ? records[++index] : null;
                var stagedKind = fields[1][0];
                var unstagedKind = fields[1][1];
                var stagedPath = stagedKind is not ('R' or 'C') && unstagedKind is 'R' or 'C'
                    ? original ?? path : path;
                AddChange(staged, stagedKind, stagedPath, original);
                AddChange(unstaged, unstagedKind, path, original);
                if (stagedKind != '.')
                {
                    indexState.Append(stagedKind).Append('\0').Append(fields[4]).Append('\0')
                        .Append(fields[7]).Append('\0').Append(stagedPath).Append('\0');
                    if (stagedKind is 'R' or 'C') indexState.Append(original).Append('\0');
                }
            }
        }
        return (branch, head, staged, unstaged, indexState.ToString());
    }

    private static void AddChange(List<GitChange> changes, char kind, string path, string? original)
    {
        if (kind == '.') return;
        changes.Add(new(path, kind is 'R' or 'C' ? original : null, kind.ToString()));
    }

    internal static IReadOnlyList<GitChange> ReadFileChanges(string text)
    {
        List<GitChange> changes = [];
        var records = Records(text);
        for (var index = 0; index < records.Length;)
        {
            var kind = records[index++][..1];
            if (index >= records.Length) throw InvalidOutput();
            var path = records[index++];
            if (kind is "R" or "C")
            {
                if (index >= records.Length) throw InvalidOutput();
                changes.Add(new(records[index++], path, kind));
            }
            else changes.Add(new(path, null, kind));
        }
        return changes;
    }

    internal static IReadOnlyList<GitCommitInfo> ReadHistory(string text)
    {
        var records = text.Split('\0');
        if ((records.Length - 1) % 6 != 0 || records[^1] != "") throw InvalidOutput();
        List<GitCommitInfo> commits = [];
        for (var index = 0; index < records.Length - 1; index += 6)
            commits.Add(ReadCommit(records, index));
        return commits;
    }

    internal static (GitCommitInfo Commit, string Message) ReadCommitDetails(string text)
    {
        var records = text.Split('\0');
        if (records.Length != 8 || records[^1] != "") throw InvalidOutput();
        return (ReadCommit(records, 0), records[6].TrimEnd('\n'));
    }

    private static GitCommitInfo ReadCommit(string[] records, int offset) => new(
        records[offset], records[offset + 1].Split(' ', StringSplitOptions.RemoveEmptyEntries),
        records[offset + 2].Split(", ", StringSplitOptions.RemoveEmptyEntries), records[offset + 3],
        records[offset + 4], records[offset + 5]);

    internal static string[] Records(string text) => text.Split('\0', StringSplitOptions.RemoveEmptyEntries);

    private static GitWorkspaceException InvalidOutput() => new(503, "Git の一覧を読み取れませんでした。");
}
