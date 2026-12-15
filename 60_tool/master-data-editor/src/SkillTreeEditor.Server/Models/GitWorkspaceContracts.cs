namespace SkillTreeEditor.Server.Models;

public sealed record GitStatus(string WorkspaceRoot, string? Branch, string? Head, string? CommitBlockedReason,
    IReadOnlyList<GitChange> Staged, IReadOnlyList<GitChange> Unstaged, string Revision);
public sealed record GitChange(string Path, string? OriginalPath, string Kind, string? BlockedReason = null);
public sealed record GitDiff(string Text, bool Truncated);
public sealed record GitHistory(IReadOnlyList<GitCommitInfo> Commits, bool HasMore);
public sealed record GitCommitInfo(string Hash, IReadOnlyList<string> Parents, IReadOnlyList<string> Refs,
    string Subject, string Author, string AuthoredAt);
public sealed record GitCommitDetails(GitCommitInfo Commit, string Message, IReadOnlyList<GitChange> Files);
public sealed record GitStageRequest(string Path, [property: System.Text.Json.Serialization.JsonRequired] bool Staged);
public sealed record GitSelectionRequest(IReadOnlyList<string> Paths, string Revision);
public sealed record GitCommitRequest(IReadOnlyList<string> Paths, string Revision, string Message);
public sealed record GitCommitResult(string Hash, string Subject);
public sealed record GitCommitContext(string Rules, IReadOnlyList<GitChange> Changes, string? Patch,
    bool PatchTruncated, string? PatchOmittedReason);

public sealed class GitWorkspaceException(int statusCode, string message) : Exception(message)
{
    public int StatusCode { get; } = statusCode;
}
