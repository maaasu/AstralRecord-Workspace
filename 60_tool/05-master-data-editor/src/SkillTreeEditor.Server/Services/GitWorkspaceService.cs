using System.Security.Cryptography;
using System.Text;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

public sealed partial class GitWorkspaceService(WorkspacePaths workspace, WorkspaceMutationGate mutations)
{
    private const int DiffOutputLimit = 200_000;
    private const int HistoryLimit = 500;
    private const string DiffError = "Git の差分を読み取れませんでした。変更一覧を更新してください。";
    private static readonly string[] DiffOptions =
        ["--no-color", "--no-ext-diff", "--no-textconv", "--src-prefix=a/", "--dst-prefix=b/", "--submodule=short"];
    private readonly GitWorkspaceCommand git = new(workspace);
    private readonly MasterDataPaths boundaries = new(workspace);

    public async Task<GitStatus> GetStatusAsync(CancellationToken token)
    {
        var gitDirectory = await GetGitDirectoryAsync(token);
        return await ReadStatusAsync(gitDirectory, token);
    }

    public async Task<GitDiff> GetDiffAsync(string source, string path, string? commit, CancellationToken token,
        string? revision = null)
    {
        RequireGitPath(path);
        var gitDirectory = await GetGitDirectoryAsync(token);
        if (source == "commit")
        {
            var details = await ReadCommitAsync(commit, token);
            var file = FindChange(await ReadCommitFilesAsync(details.Commit, token), path);
            var patch = await git.RunAsync(["diff-tree", "-r", "--root", "--no-commit-id", "-p", "--find-renames",
                .. DiffOptions, .. CommitRange(details.Commit), "--", .. ChangePaths(file)], token, outputLimit: DiffOutputLimit, literalPaths: true);
            RequireSuccess(patch, DiffError, allowTruncation: true);
            return new(patch.Text, patch.Truncated);
        }

        if (source is not ("staged" or "unstaged"))
            throw new GitWorkspaceException(400, "差分の種類を指定してください。");
        var expectedRevision = source == "staged" ? revision : null;
        using var indexLock = expectedRevision is null ? null : LockIndex(gitDirectory);
        var status = await ReadStatusAsync(gitDirectory, token);
        if (expectedRevision is not null) RequireSameRevision(status, expectedRevision);
        var change = FindChange(source == "staged" ? status.Staged : status.Unstaged, path);
        if (change.Kind == "?")
        {
            var fullPath = RequireWorkspaceFilePath(path);
            if (!File.Exists(fullPath))
                throw new GitWorkspaceException(409, "ファイルを読み取れません。変更一覧を更新してください。");
            var added = await git.RunAsync(["diff", "--no-index", .. DiffOptions, "--", "/dev/null", path],
                token, outputLimit: DiffOutputLimit, literalPaths: true);
            if (added.ExitCode is not (0 or 1)) RequireSuccess(added, DiffError, allowTruncation: true);
            return new(added.Text, added.Truncated);
        }

        string[] mode = source == "staged" ? ["--cached", status.Head ?? await ReadEmptyTreeAsync(token)] : [];
        var result = await git.RunAsync(["diff", .. mode, "--find-renames", .. DiffOptions, "--", .. ChangePaths(change)],
            token, outputLimit: DiffOutputLimit, literalPaths: true);
        if (expectedRevision is not null)
            RequireSameRevision(await ReadStatusAsync(gitDirectory, token), expectedRevision);
        RequireSuccess(result, DiffError, allowTruncation: true);
        return new(result.Text, result.Truncated);
    }

    public async Task<GitHistory> GetHistoryAsync(string scope, int limit, CancellationToken token)
    {
        if (scope is not ("all" or "current") || limit is < 1 or > HistoryLimit)
            throw new GitWorkspaceException(400, "履歴の範囲または取得件数が正しくありません。");
        await GetGitDirectoryAsync(token);
        var head = await git.RunAsync(["rev-parse", "--verify", "--quiet", "HEAD^{commit}"], token);
        if (head.ExitCode is not (0 or 1)) RequireSuccess(head, "Git の HEAD を読み取れませんでした。");
        if (scope == "current" && head.ExitCode == 1) return new([], false);
        string[] refs = scope == "all" ? ["--branches", "--remotes", "--tags"] : [];
        string[] headRef = head.ExitCode == 0 ? [head.Text.Trim()] : [];
        var result = await git.RunAsync(["log", "-z", "--topo-order", "--decorate=short", "--no-notes", "--no-show-signature",
            $"--max-count={limit + 1}", $"--format={GitWorkspaceFormats.LogFormat}", .. refs, .. headRef, "--"], token);
        RequireSuccess(result, "Git の履歴を読み取れませんでした。");
        var commits = GitWorkspaceFormats.ReadHistory(result.Text);
        return new(commits.Take(limit).ToArray(), commits.Count > limit);
    }

    public async Task<GitCommitDetails> GetCommitDetailsAsync(string hash, CancellationToken token)
    {
        await GetGitDirectoryAsync(token);
        var details = await ReadCommitAsync(hash, token);
        return new(details.Commit, details.Message, await ReadCommitFilesAsync(details.Commit, token));
    }

    private async Task<string> ReadEmptyTreeAsync(CancellationToken token)
    {
        var result = await git.RunAsync(["hash-object", "-t", "tree", "--stdin"], token, input: "");
        RequireSuccess(result, DiffError);
        var hash = result.Text.Trim();
        if (!IsObjectId(hash)) throw new GitWorkspaceException(409, DiffError);
        return hash;
    }

    private async Task<string> GetGitDirectoryAsync(CancellationToken token)
    {
        if (!Directory.Exists(workspace.WorkspaceRoot))
            throw new GitWorkspaceException(404, "エディタの作業ツリーが見つかりません。");
        boundaries.RequireNoLinks(Path.Combine(workspace.WorkspaceRoot, ".git"));
        var result = await git.RunAsync(["rev-parse", "--show-toplevel", "--absolute-git-dir"], token);
        var paths = result.Text.TrimEnd('\r', '\n').Split('\n', StringSplitOptions.TrimEntries);
        if (result.ExitCode != 0 || paths.Length != 2
            || !string.Equals(Path.TrimEndingDirectorySeparator(Path.GetFullPath(paths[0])),
                Path.TrimEndingDirectorySeparator(workspace.WorkspaceRoot), MasterDataPaths.Comparison))
            throw new GitWorkspaceException(409, "Git の作業ツリーのルートをエディタで開いてください。");
        return Path.GetFullPath(paths[1]);
    }

    private async Task<GitStatus> ReadStatusAsync(string gitDirectory, CancellationToken token)
    {
        var result = await git.RunAsync(["status", "--porcelain=v2", "-z", "--branch",
            "--untracked-files=all", "--renames", "--ignore-submodules=none"], token);
        RequireSuccess(result, "Git の変更一覧を読み取れませんでした。");
        var (branch, head, staged, unstaged, indexState) = GitWorkspaceFormats.ReadStatus(result.Text);
        var reason = GetCommitBlockedReason(gitDirectory, branch, unstaged);
        var revision = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes($"{head}\0{branch}\0{indexState}")));
        return new(workspace.WorkspaceRoot, branch, head, reason,
            staged.Select(AttachPathRestriction).ToArray(), unstaged.Select(AttachPathRestriction).ToArray(), revision);
    }

    private static string? GetCommitBlockedReason(string gitDirectory, string? branch, IReadOnlyList<GitChange> unstaged)
    {
        string[] gitOperations = ["MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "rebase-apply", "rebase-merge", "sequencer"];
        if (unstaged.Any(change => change.Kind == "U")
            || gitOperations.Any(name => Path.Exists(Path.Combine(gitDirectory, name))))
            return "Git の競合または進行中の操作があります。Git 側で操作を完了してください。";
        return branch is null ? "HEAD がブランチから分離しています。ブランチを開いてから操作してください。" : null;
    }

    private async Task<(GitCommitInfo Commit, string Message)> ReadCommitAsync(string? hash, CancellationToken token)
    {
        if (!IsObjectId(hash))
            throw new GitWorkspaceException(400, "コミット ID を確認してください。");
        var result = await git.RunAsync(["log", "-1", "-z", "--decorate=short", "--no-notes", "--no-show-signature",
            $"--format={GitWorkspaceFormats.LogFormat}%x00%B", hash!, "--"], token);
        if (result.ExitCode != 0)
            throw new GitWorkspaceException(404, "指定したコミットが見つかりません。");
        RequireSuccess(result, "コミットの詳細を読み取れませんでした。");
        var details = GitWorkspaceFormats.ReadCommitDetails(result.Text);
        if (!string.Equals(hash, details.Commit.Hash, StringComparison.OrdinalIgnoreCase))
            throw new GitWorkspaceException(404, "指定したコミットが見つかりません。");
        return details;
    }

    private async Task<IReadOnlyList<GitChange>> ReadCommitFilesAsync(GitCommitInfo commit, CancellationToken token)
    {
        var result = await git.RunAsync(["diff-tree", "-r", "--root", "--no-commit-id", "--name-status", "-z",
            "--find-renames", .. DiffOptions, .. CommitRange(commit), "--"], token);
        RequireSuccess(result, DiffError);
        return GitWorkspaceFormats.ReadFileChanges(result.Text);
    }

    private static string[] CommitRange(GitCommitInfo commit) =>
        commit.Parents.Count == 0 ? [commit.Hash] : [commit.Parents[0], commit.Hash];

    private static GitChange FindChange(IReadOnlyList<GitChange> changes, string path) =>
        changes.FirstOrDefault(change => change.Path == path)
        ?? throw new GitWorkspaceException(404, "対象の変更が見つかりません。変更一覧を更新してください。");

    private static string[] ChangePaths(GitChange change) =>
        change.OriginalPath is null ? [change.Path] : [change.Path, change.OriginalPath];

    private static string[] IndexPaths(GitChange change) =>
        change.Kind == "R" && change.OriginalPath is not null ? [change.Path, change.OriginalPath] : [change.Path];

    private static bool IsObjectId(string? value) =>
        value is { Length: 40 or 64 } && value.All(char.IsAsciiHexDigit);

    private static bool IsGitPath(string? path) =>
        path is { Length: > 0 and <= 4096 } && !path.Contains('\0')
        && path.Split('/').All(segment => segment is not ("" or "." or "..")
            && !segment.Equals(".git", StringComparison.OrdinalIgnoreCase));

    private static void RequireGitPath(string? path)
    {
        if (!IsGitPath(path))
            throw new GitWorkspaceException(400, "Git の変更一覧にあるファイルを指定してください。");
    }

    private string RequireWorkspaceFilePath(string path)
    {
        RequireGitPath(path);
        if (OperatingSystem.IsWindows() && path.Split('/').Any(segment =>
            segment.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 || segment.EndsWith('.') || segment.EndsWith(' ')))
            throw new GitWorkspaceException(409, "現在の環境で扱えないファイル名です。");
        var fullPath = SafePath.UnderRoot(workspace.WorkspaceRoot, path);
        boundaries.RequireNoLinks(fullPath);
        return fullPath;
    }

    private static void RequireSuccess(GitWorkspaceCommand.Result result, string message, bool allowTruncation = false)
    {
        if (result.ExitCode != 0) throw new GitWorkspaceException(409, message);
        if (result.Truncated && !allowTruncation)
            throw new GitWorkspaceException(413, "Git の出力が大きすぎます。表示する範囲を絞ってください。");
    }
}
