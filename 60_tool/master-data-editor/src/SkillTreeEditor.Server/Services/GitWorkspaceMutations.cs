using System.Text;
using System.Text.RegularExpressions;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

public sealed partial class GitWorkspaceService
{
    private const int SelectionLimit = 200;
    private const int MessageLimit = 4000;
    private const int AiPatchLimit = 24_000;
    private const int RulesLimit = 16_000;
    private const string StaleIndex = "Git の状態が変わりました。変更一覧を更新してコミット対象を確認してください。";
    private const string SelectionConflict = "選択したファイルだけでは処理できません。関連する追加、削除、名前変更を確認してください。";
    private const string IndexError = "Git のステージ済み内容を読み取れませんでした。";
    private const string CommitError = "Git のコミットを作成できませんでした。ユーザー名、メールアドレス、署名の設定を確認してください。";
    private const string FallbackRules = """
        AstralRecord のコミットは、差分の主目的が一目で分かる日本語または英語の命令形・名詞句にする。
        推奨形式は <type>: <summary>。type は feat、fix、docs、refactor、test、build、chore のいずれか。
        """;
    private static readonly HashSet<string> ExcludedDirectories = new(StringComparer.OrdinalIgnoreCase)
    {
        "target", "build", "out", "bin", "obj", ".gradle", "node_modules",
        ".idea", ".vscode", ".vs", ".settings", ".obsidian", ".claude"
    };
    private static readonly HashSet<string> ExcludedFileNames = new(StringComparer.OrdinalIgnoreCase)
    {
        ".classpath", ".project", ".factorypath", ".ds_store", "thumbs.db",
        "local.settings.json", "appsettings.development.json", "appsettings.local.json"
    };

    public async Task SetStagedAsync(GitStageRequest request, CancellationToken token)
    {
        RequireGitPath(request.Path);
        var gitDirectory = await GetGitDirectoryAsync(token);
        await using var workspaceLock = await mutations.EnterAsync(token);
        using var indexLock = LockIndex(gitDirectory);
        var status = await ReadStatusAsync(gitDirectory, token);
        RequireWritable(status);

        var change = FindChange(request.Staged ? status.Unstaged : status.Staged, request.Path);
        var paths = IndexPaths(change);
        using var scratch = new ScratchIndex(gitDirectory);
        var actualIndex = Path.Combine(gitDirectory, "index");
        if (File.Exists(actualIndex)) File.Copy(actualIndex, scratch.Index);
        var before = await ReadIndexAsync(token, scratch.Index);

        string[] command;
        if (request.Staged)
        {
            RequireCommitCandidate(change);
            var fullPaths = paths.Select(RequireWorkspaceFilePath).ToArray();
            if (change.Kind == "D")
                command = ["update-index", "--force-remove", "--", .. paths];
            else if (fullPaths.Any(Directory.Exists))
                throw new GitWorkspaceException(409, SelectionConflict);
            else
                command = ["add", "--", .. paths];
        }
        else
        {
            command = status.Head is null
                ? ["update-index", "--force-remove", "--", .. paths]
                : ["restore", "--staged", $"--source={status.Head}", "--", .. paths];
        }

        var result = await git.RunAsync(command, token, scratch.Index, literalPaths: true);
        RequireSuccess(result, "ステージの更新に失敗しました。対象ファイルの状態を確認してください。");
        var after = await ReadIndexAsync(token, scratch.Index);
        var actualChanges = before.Keys.Concat(after.Keys).Distinct(StringComparer.Ordinal)
            .Where(path => before.GetValueOrDefault(path) != after.GetValueOrDefault(path)).ToArray();
        if (actualChanges.Length == 0)
            throw new GitWorkspaceException(409, "対象ファイルにステージを更新できる変更がありません。");
        if (actualChanges.Any(path => !paths.Contains(path, StringComparer.Ordinal)))
            throw new GitWorkspaceException(409, SelectionConflict);

        await VerifyRevisionAsync(gitDirectory, status.Revision, token);
        token.ThrowIfCancellationRequested();
        File.Move(scratch.Index, actualIndex, overwrite: true);
    }

    public async Task<GitCommitContext> GetCommitContextAsync(GitSelectionRequest request, CancellationToken token)
    {
        var gitDirectory = await GetGitDirectoryAsync(token);
        await using var workspaceLock = await mutations.EnterAsync(token);
        using var indexLock = LockIndex(gitDirectory);
        var status = await ReadStatusAsync(gitDirectory, token);
        var selected = SelectChanges(request.Paths, request.Revision, status);
        using var scratch = new ScratchIndex(gitDirectory);
        var comparison = await PopulateSelectionIndexAsync(scratch.Index, status.Head, selected, token);
        var patch = await git.RunAsync(["diff", "--cached", "--find-renames", "--unified=1", .. DiffOptions, comparison, "--"],
            token, scratch.Index, outputLimit: AiPatchLimit);
        RequireSuccess(patch, DiffError, allowTruncation: true);
        var rules = await ReadRulesAsync(token);
        await VerifyRevisionAsync(gitDirectory, status.Revision, token);
        if (LikelySecret().IsMatch(patch.Text) || selected.SelectMany(ChangePaths).Any(IsPrivateKeyFile))
            return new(rules, selected, null, false, "認証情報を含む可能性があるため差分本文を省略しました。");
        return new(rules, selected, patch.Text, patch.Truncated, null);
    }

    public async Task<GitCommitResult> CommitAsync(GitCommitRequest request, CancellationToken token)
    {
        var message = RequireMessage(request.Message);
        var gitDirectory = await GetGitDirectoryAsync(token);
        await using var workspaceLock = await mutations.EnterAsync(token);
        using var indexLock = LockIndex(gitDirectory);
        var status = await ReadStatusAsync(gitDirectory, token);
        var selected = SelectChanges(request.Paths, request.Revision, status);
        using var scratch = new ScratchIndex(gitDirectory);
        await PopulateSelectionIndexAsync(scratch.Index, status.Head, selected, token);

        var treeResult = await git.RunAsync(["write-tree"], token, scratch.Index);
        RequireSuccess(treeResult, CommitError);
        var tree = treeResult.Text.Trim();
        if (!IsObjectId(tree)) throw new GitWorkspaceException(409, CommitError);

        // Git's commit hooks see the selected index and may edit the message. The tree must
        // still match the selection the editor reviewed.
        await File.WriteAllTextAsync(scratch.Message, message + "\n", new UTF8Encoding(false), token);
        await RequireHookAsync("pre-commit", scratch.Index, [], token);
        await RequireHookAsync("prepare-commit-msg", scratch.Index, [scratch.Message, "message"], token);
        await RequireHookAsync("commit-msg", scratch.Index, [scratch.Message], token);
        var hookTree = await git.RunAsync(["write-tree"], token, scratch.Index);
        RequireSuccess(hookTree, IndexError);
        if (hookTree.Text.Trim() != tree)
            throw new GitWorkspaceException(409, "Git フックがステージ済み内容を変更しました。差分を確認して再実行してください。");
        var hookMessage = await ReadAtMostAsync(scratch.Message, MessageLimit + 3, token);
        if (hookMessage.Length > MessageLimit + 2)
            throw new GitWorkspaceException(400, $"コミットメッセージは {MessageLimit} 文字以内で入力してください。");
        message = RequireMessage(hookMessage.TrimEnd('\r', '\n'));

        var signing = await git.RunAsync(["config", "--bool", "--get", "commit.gpgSign"], token);
        if (signing.ExitCode is not (0 or 1)) RequireSuccess(signing, CommitError);
        string[] signature = signing.Text.Trim() == "true" ? ["-S"] : [];
        string[] parent = status.Head is null ? [] : ["-p", status.Head];
        var created = await git.RunAsync(["commit-tree", tree, .. signature, .. parent, "-F", "-"],
            token, index: scratch.Index, input: message + "\n");
        RequireSuccess(created, CommitError);
        var hash = created.Text.Trim();
        if (!IsObjectId(hash)) throw new GitWorkspaceException(409, CommitError);
        var subject = message.Split('\n', 2)[0];

        await VerifyRevisionAsync(gitDirectory, status.Revision, token);
        var old = status.Head ?? new string('0', hash.Length);
        var updated = await git.RunAsync(["update-ref", "--no-deref", "-m", "commit: " + subject,
            $"refs/heads/{status.Branch}", hash, old], token, scratch.Index);
        RequireSuccess(updated, "ブランチの先端が更新されました。変更一覧を更新してください。");

        // Git does not roll back an existing commit if a post-commit hook exits unsuccessfully.
        try
        {
            await git.RunAsync(["hook", "run", "--ignore-missing", "post-commit"], token, scratch.Index);
        }
        catch (GitWorkspaceException) { }
        catch (OperationCanceledException) { }
        return new(hash, subject);
    }

    private async Task<string> PopulateSelectionIndexAsync(string index, string? head, IReadOnlyList<GitChange> selected, CancellationToken token)
    {
        var init = await git.RunAsync(["read-tree", head ?? "--empty"], token, index);
        RequireSuccess(init, IndexError);
        var source = await ReadIndexAsync(token);
        var paths = selected.SelectMany(IndexPaths).ToHashSet(StringComparer.Ordinal);
        var comparison = head ?? await ReadEmptyTreeAsync(token);
        var zeros = new string('0', comparison.Length);
        var entries = new StringBuilder();
        foreach (var path in paths) entries.Append($"0 {zeros}\t{path}\0");
        foreach (var path in paths)
            if (source.TryGetValue(path, out var entry)) entries.Append(entry).Append('\0');
        var update = await git.RunAsync(["update-index", "-z", "--index-info"], token, index, entries.ToString());
        RequireSuccess(update, SelectionConflict);

        var changed = await git.RunAsync(["diff", "--cached", "--name-only", "--no-renames", "-z",
            .. DiffOptions, comparison, "--"], token, index);
        RequireSuccess(changed, IndexError);
        if (!paths.SetEquals(GitWorkspaceFormats.Records(changed.Text)))
            throw new GitWorkspaceException(409, SelectionConflict);
        return comparison;
    }

    private async Task<Dictionary<string, string>> ReadIndexAsync(CancellationToken token, string? index = null)
    {
        var result = await git.RunAsync(["ls-files", "--stage", "-z"], token, index);
        RequireSuccess(result, IndexError);
        var entries = new Dictionary<string, string>(StringComparer.Ordinal);
        foreach (var entry in GitWorkspaceFormats.Records(result.Text))
        {
            var tab = entry.IndexOf('\t');
            if (tab < 0 || !entry.AsSpan(0, tab).EndsWith(" 0", StringComparison.Ordinal)
                || !entries.TryAdd(entry[(tab + 1)..], entry))
                throw new GitWorkspaceException(409, IndexError);
        }
        return entries;
    }

    private static void RequireWritable(GitStatus status)
    {
        if (status.CommitBlockedReason is { } reason) throw new GitWorkspaceException(409, reason);
    }

    private static void RequireRevision(GitStatus status, string revision)
    {
        RequireWritable(status);
        RequireSameRevision(status, revision);
    }

    private static void RequireSameRevision(GitStatus status, string revision)
    {
        if (status.Revision != revision) throw new GitWorkspaceException(409, StaleIndex);
    }

    private async Task VerifyRevisionAsync(string gitDirectory, string revision, CancellationToken token)
    {
        RequireRevision(await ReadStatusAsync(gitDirectory, token), revision);
    }

    private static IReadOnlyList<GitChange> SelectChanges(IReadOnlyList<string>? paths, string revision, GitStatus status)
    {
        if (paths is null || paths.Count is < 1 or > SelectionLimit || paths.Distinct(StringComparer.Ordinal).Count() != paths.Count)
            throw new GitWorkspaceException(400, $"コミット対象を 1〜{SelectionLimit} ファイル選択してください。");
        RequireRevision(status, revision);
        var selected = new List<GitChange>(paths.Count);
        foreach (var path in paths)
        {
            RequireGitPath(path);
            var change = FindChange(status.Staged, path);
            RequireCommitCandidate(change);
            selected.Add(change);
        }
        return selected;
    }

    private static GitChange AttachPathRestriction(GitChange change)
    {
        foreach (var path in ChangePaths(change))
        {
            if (!IsGitPath(path))
                return change with { BlockedReason = "エディタからステージやコミットを行えないパスです。" };
            if (IsExcludedPath(path))
                return change with { BlockedReason = "プロジェクトのコミット規約で対象外になっているファイルです。" };
        }
        return change;
    }

    private static bool IsExcludedPath(string path)
    {
        var segments = path.Split('/');
        var name = segments[^1].ToLowerInvariant();
        return segments.SkipLast(1).Any(ExcludedDirectories.Contains) || ExcludedFileNames.Contains(name)
            || name == ".env" || (name.StartsWith(".env.", StringComparison.Ordinal) && name != ".env.example")
            || name.Contains(".secret.", StringComparison.Ordinal)
            || (name.Contains("secrets", StringComparison.Ordinal) && name.EndsWith(".json", StringComparison.Ordinal))
            || Path.GetExtension(name) is ".log" or ".tmp" or ".bak";
    }

    private static bool IsPrivateKeyFile(string path) =>
        Path.GetExtension(path).ToLowerInvariant() is ".pem" or ".pfx" or ".p12" or ".key";

    private static void RequireCommitCandidate(GitChange change)
    {
        if (change.BlockedReason is { } reason) throw new GitWorkspaceException(400, reason);
    }

    private static FileStream LockIndex(string gitDirectory)
    {
        try
        {
            return new FileStream(Path.Combine(gitDirectory, "index.lock"), FileMode.CreateNew,
                FileAccess.Write, FileShare.Read, 1, FileOptions.DeleteOnClose);
        }
        catch (IOException)
        {
            throw new GitWorkspaceException(409, "別の Git 操作がステージを使用しています。完了してから再実行してください。");
        }
    }

    private async Task RequireHookAsync(string name, string index, string[] arguments, CancellationToken token)
    {
        var result = await git.RunAsync(["hook", "run", "--ignore-missing", name, "--", .. arguments], token, index);
        RequireSuccess(result, $"Git フック ({name}) でコミットを続行できませんでした。");
    }

    private async Task<string> ReadRulesAsync(CancellationToken token)
    {
        var path = RequireWorkspaceFilePath("COMMIT_RULES.md");
        return File.Exists(path) ? await ReadAtMostAsync(path, RulesLimit, token) : FallbackRules;
    }

    private static async Task<string> ReadAtMostAsync(string path, int length, CancellationToken token)
    {
        using var input = File.OpenText(path);
        var chars = new char[length];
        var count = await input.ReadBlockAsync(chars.AsMemory(), token);
        return new string(chars, 0, count);
    }

    private static string RequireMessage(string? message)
    {
        if (message is null || message.Length > MessageLimit)
            throw new GitWorkspaceException(400, $"コミットメッセージは {MessageLimit} 文字以内で入力してください。");
        var normalized = message.ReplaceLineEndings("\n").Trim();
        if (normalized.Length == 0 || normalized.Any(c => char.IsControl(c) && c is not ('\n' or '\t')))
            throw new GitWorkspaceException(400, "有効なコミットメッセージを入力してください。");
        return normalized;
    }

    [GeneratedRegex("""(?im)(?:\b(?:password|passwd|api[-_]?key|access[-_]?key|client[-_]?secret|token|secret)\b['"]?\s*[:=]|-----BEGIN [^\r\n]*PRIVATE KEY-----|\b(?:sk-(?:proj-)?[a-z0-9_-]{16,}|gh[pousr]_[a-z0-9]{16,}|github_pat_[a-z0-9_]{16,}|AKIA[a-z0-9]{16}|Bearer [a-z0-9._~+-]{16,}))""",
        RegexOptions.CultureInvariant | RegexOptions.NonBacktracking)]
    private static partial Regex LikelySecret();

    private sealed class ScratchIndex(string gitDirectory) : IDisposable
    {
        public string Index { get; } = Path.Combine(gitDirectory, $"editor-index-{Guid.NewGuid():N}");
        public string Message => Index + ".message";

        public void Dispose()
        {
            foreach (var path in new[] { Index, Index + ".lock", Message })
            {
                try { File.Delete(path); }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
            }
        }
    }
}
