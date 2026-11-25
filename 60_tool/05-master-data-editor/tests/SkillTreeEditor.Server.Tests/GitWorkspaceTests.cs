using System.Diagnostics;
using System.Text;
using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Tests;

public sealed class GitWorkspaceTests
{
    private static readonly CancellationToken Token = CancellationToken.None;

    [Fact]
    public async Task SelectedStageCommitsExactBlobAndKeepsUnrelatedStageAndWorkingChanges()
    {
        using var repo = new Repository();
        const string selected = "装備 [検証].yml";
        repo.Write(selected, "name: 古い装備\n");
        repo.Write("another.yml", "name: 既存\n");
        repo.Git("add", "--", selected, "another.yml");
        repo.Git("commit", "-m", "初期データ");
        repo.Write(selected, "name: ステージした装備\n");
        repo.Write("another.yml", "name: 別の目的\n");
        repo.Git("add", "--", "another.yml");
        await repo.Service.SetStagedAsync(new(selected, true), Token);

        var first = await repo.Service.GetStatusAsync(Token);
        repo.Write(selected, "name: まだステージしていない装備\n");
        repo.Write("untracked.yml", "name: 独立した変更\n");
        var status = await repo.Service.GetStatusAsync(Token);
        Assert.Equal(first.Revision, status.Revision);
        Assert.Contains(status.Staged, change => change.Path == selected);
        Assert.Contains(status.Unstaged, change => change.Path == selected);
        Assert.Contains(status.Unstaged, change => change is { Kind: "?", Path: "untracked.yml" });

        var staged = await repo.Service.GetDiffAsync("staged", selected, null, Token);
        var unstaged = await repo.Service.GetDiffAsync("unstaged", selected, null, Token);
        var untracked = await repo.Service.GetDiffAsync("unstaged", "untracked.yml", null, Token);
        Assert.Contains("+name: ステージした装備", staged.Text, StringComparison.Ordinal);
        Assert.Contains("+name: まだステージしていない装備", unstaged.Text, StringComparison.Ordinal);
        Assert.Contains("+name: 独立した変更", untracked.Text, StringComparison.Ordinal);

        var context = await repo.Service.GetCommitContextAsync(new([selected], status.Revision), Token);
        Assert.Contains("AstralRecord のテスト規約", context.Rules, StringComparison.Ordinal);
        Assert.Equal(selected, Assert.Single(context.Changes).Path);
        Assert.Contains("+name: ステージした装備", context.Patch, StringComparison.Ordinal);
        Assert.DoesNotContain("別の目的", context.Patch);
        Assert.DoesNotContain("まだステージしていない装備", context.Patch);

        var indexBefore = File.ReadAllBytes(repo.PathOf(".git/index"));
        var result = await repo.Service.CommitAsync(new([selected], status.Revision, "fix: 装備名を更新"), Token);
        Assert.Equal(indexBefore, File.ReadAllBytes(repo.PathOf(".git/index")));
        Assert.Equal("fix: 装備名を更新", result.Subject);
        Assert.Equal(result.Hash, repo.Git("rev-parse", "HEAD").Trim());
        Assert.Equal("name: ステージした装備", repo.Git("show", $"HEAD:{selected}").Trim());

        var after = await repo.Service.GetStatusAsync(Token);
        Assert.Equal("another.yml", Assert.Single(after.Staged).Path);
        Assert.Contains(after.Unstaged, change => change.Path == selected);
        await repo.Service.SetStagedAsync(new("another.yml", false), Token);
        Assert.Empty((await repo.Service.GetStatusAsync(Token)).Staged);
        Assert.Equal("name: 別の目的\n", File.ReadAllText(repo.PathOf("another.yml")));
    }

    [Fact]
    public async Task NewRepositorySupportsFirstCommitAndHistoryInRegisteredWorktree()
    {
        using var repo = new Repository();
        var status = await repo.Service.GetStatusAsync(Token);
        Assert.Null(status.Head);
        Assert.Empty((await repo.Service.GetHistoryAsync("all", 100, Token)).Commits);
        await repo.Service.SetStagedAsync(new("COMMIT_RULES.md", true), Token);
        await repo.Service.SetStagedAsync(new(".gitignore", true), Token);
        status = await repo.Service.GetStatusAsync(Token);
        var staged = await repo.Service.GetDiffAsync("staged", "COMMIT_RULES.md", null, Token, status.Revision);
        Assert.Contains("+AstralRecord のテスト規約", staged.Text);
        var first = await repo.Service.CommitAsync(new(["COMMIT_RULES.md", ".gitignore"], status.Revision, "docs: 規約を追加"), Token);
        var root = await repo.Service.GetCommitDetailsAsync(first.Hash, Token);
        Assert.Empty(root.Commit.Parents);
        Assert.All(root.Files, change => Assert.Equal("A", change.Kind));
        Assert.Contains("+AstralRecord のテスト規約",
            (await repo.Service.GetDiffAsync("commit", "COMMIT_RULES.md", first.Hash, Token)).Text);

        var worktreePath = repo.PathOf("elsewhere");
        repo.Git("worktree", "add", "-b", "editor", worktreePath);
        var workspace = new WorkspacePaths(worktreePath);
        var service = new GitWorkspaceService(workspace, new WorkspaceMutationGate(workspace));
        var linkedStatus = await service.GetStatusAsync(Token);
        Assert.Equal("editor", linkedStatus.Branch);
        File.WriteAllText(Path.Combine(worktreePath, "linked.yml"), "name: 作業ツリー\n");
        await service.SetStagedAsync(new("linked.yml", true), Token);
        var linkedStaged = await service.GetStatusAsync(Token);
        var linked = await service.CommitAsync(new(["linked.yml"], linkedStaged.Revision, "feat: 作業ツリーのデータを追加"), Token);
        Assert.Equal(linked.Hash, repo.Git("rev-parse", "editor").Trim());
        Assert.Equal(first.Hash, repo.Git("rev-parse", "develop").Trim());
    }

    [Fact]
    public async Task HistoryContainsMergeParentsRefsAndFirstParentDiff()
    {
        using var repo = new Repository();
        repo.Write("move.yml", "name: 変更しない行\n");
        repo.Git("add", "--", "move.yml");
        repo.Git("commit", "-m", "chore: 初期データ");
        repo.Git("switch", "-c", "feature");
        repo.Git("mv", "--", "move.yml", "改名後.yml");
        var status = await repo.Service.GetStatusAsync(Token);
        var rename = Assert.Single(status.Staged);
        Assert.Equal(new GitChange("改名後.yml", "move.yml", "R"), rename);
        var feature = await repo.Service.CommitAsync(new([rename.Path], status.Revision, "refactor: ファイル名を更新"), Token);
        repo.Git("update-ref", "refs/remotes/origin/feature", feature.Hash);
        repo.Git("tag", "v1", feature.Hash);
        repo.Git("switch", "develop");
        repo.Git("commit", "--allow-empty", "-m", "chore: ブランチを分岐");
        var previousHead = repo.Git("rev-parse", "HEAD").Trim();
        repo.Git("merge", "--no-ff", "feature", "-m", "merge: 作業を取り込む");

        var history = await repo.Service.GetHistoryAsync("all", 10, Token);
        Assert.False(history.HasMore);
        Assert.Equal([previousHead, feature.Hash], history.Commits[0].Parents);
        Assert.Contains("HEAD -> develop", history.Commits[0].Refs);
        var featureRef = Assert.Single(history.Commits, item => item.Hash == feature.Hash);
        Assert.Contains("origin/feature", featureRef.Refs);
        Assert.Contains("tag: v1", featureRef.Refs);
        Assert.True((await repo.Service.GetHistoryAsync("current", 2, Token)).HasMore);
        var merge = await repo.Service.GetCommitDetailsAsync(history.Commits[0].Hash, Token);
        Assert.Equal("merge: 作業を取り込む", merge.Message);
        Assert.Equal(rename, Assert.Single(merge.Files));
        var diff = await repo.Service.GetDiffAsync("commit", rename.Path, merge.Commit.Hash, Token);
        Assert.Contains("rename from move.yml", diff.Text);
        Assert.Contains("rename to 改名後.yml", diff.Text);
    }

    [Fact]
    public async Task HookFailureAndModifiedHookIndexLeaveBranchAndIndexIntact()
    {
        using var repo = new Repository();
        repo.CommitFixture();
        repo.Write("selected.yml", "name: 選択した変更\n");
        repo.Write("hook.yml", "name: フックで追加する変更\n");
        repo.Git("add", "--", "selected.yml");
        var status = await repo.Service.GetStatusAsync(Token);
        GitCommitRequest request = new(["selected.yml"], status.Revision, "feat: データを追加");

        repo.Hook("pre-commit", "exit 7");
        var rejected = await Assert.ThrowsAsync<GitWorkspaceException>(() => repo.Service.CommitAsync(request, Token));
        Assert.Contains("pre-commit", rejected.Message);
        Assert.Equal(status.Head, repo.Git("rev-parse", "HEAD").Trim());

        repo.Hook("pre-commit", "git add -- hook.yml");
        var modified = await Assert.ThrowsAsync<GitWorkspaceException>(() => repo.Service.CommitAsync(request, Token));
        Assert.Contains("ステージ済み内容を変更", modified.Message);
        Assert.Equal(status.Head, repo.Git("rev-parse", "HEAD").Trim());
        Assert.Equal(status.Revision, (await repo.Service.GetStatusAsync(Token)).Revision);

        repo.Hook("pre-commit", """
            test -z "$OPENAI_API_KEY" &&
            test -z "$ASTRALRECORD_CONTROL_GATE_LEASE" &&
            test "$(git diff --cached --name-only -- ':(literal)selected.yml')" = "selected.yml"
            """);
        repo.Hook("commit-msg", "printf '\\nフックで追加した補足\\n' >> \"$1\"");
        var committed = await repo.Service.CommitAsync(request, Token);
        var detail = await repo.Service.GetCommitDetailsAsync(committed.Hash, Token);
        Assert.Contains("フックで追加した補足", detail.Message);
        Assert.Equal("selected.yml", Assert.Single(detail.Files).Path);
        Assert.Contains((await repo.Service.GetStatusAsync(Token)).Unstaged, change => change.Path == "hook.yml");
    }

    [Fact]
    public async Task StaleDetachedAndLockedOperationsDoNotCommit()
    {
        using var repo = new Repository();
        repo.CommitFixture();
        repo.Write("value.yml", "value: one\n");
        repo.Git("add", "--", "value.yml");
        var first = await repo.Service.GetStatusAsync(Token);
        repo.Write("value.yml", "value: two\n");
        repo.Git("add", "--", "value.yml");
        var latest = await repo.Service.GetStatusAsync(Token);

        Assert.NotEqual(first.Revision, latest.Revision);
        var staleDiff = await Assert.ThrowsAsync<GitWorkspaceException>(
            () => repo.Service.GetDiffAsync("staged", "value.yml", null, Token, first.Revision));
        Assert.Equal(409, staleDiff.StatusCode);
        Assert.Contains("状態が変わりました", staleDiff.Message);
        var currentDiff = await repo.Service.GetDiffAsync("staged", "value.yml", null, Token, latest.Revision);
        Assert.Contains("+value: two", currentDiff.Text);
        var request = new GitCommitRequest(["value.yml"], first.Revision, "fix: 値を更新");
        Assert.Contains("状態が変わりました", (await Assert.ThrowsAsync<GitWorkspaceException>(
            () => repo.Service.CommitAsync(request, Token))).Message);

        using (File.Create(repo.PathOf(".git/index.lock")))
        {
            var locked = await Assert.ThrowsAsync<GitWorkspaceException>(
                () => repo.Service.CommitAsync(request with { Revision = latest.Revision }, Token));
            Assert.Contains("別の Git 操作", locked.Message);
        }
        File.Delete(repo.PathOf(".git/index.lock"));
        repo.Git("switch", "--detach");
        var detached = await repo.Service.GetStatusAsync(Token);
        Assert.Null(detached.Branch);
        Assert.NotNull(detached.CommitBlockedReason);
        var detachedDiff = await repo.Service.GetDiffAsync("staged", "value.yml", null, Token, detached.Revision);
        Assert.Contains("+value: two", detachedDiff.Text);
        await Assert.ThrowsAsync<GitWorkspaceException>(
            () => repo.Service.CommitAsync(request with { Revision = detached.Revision }, Token));
        Assert.Equal(first.Head, repo.Git("rev-parse", "HEAD").Trim());
    }

    [Fact]
    public async Task SensitiveFilesAreRejectedAndSelectedPatchWithLikelyCredentialsIsOmitted()
    {
        using var repo = new Repository();
        repo.CommitFixture();
        repo.Write(".env", "API_KEY=excluded\n");
        repo.Write("settings.yml", "apiKey: credential-marker\n");
        repo.Git("add", "--", ".env", "settings.yml");
        var status = await repo.Service.GetStatusAsync(Token);
        Assert.NotNull(Assert.Single(status.Staged, change => change.Path == ".env").BlockedReason);
        await Assert.ThrowsAsync<GitWorkspaceException>(
            () => repo.Service.GetCommitContextAsync(new([".env"], status.Revision), Token));
        await Assert.ThrowsAsync<GitWorkspaceException>(
            () => repo.Service.CommitAsync(new([".env"], status.Revision, "fix: 設定を更新"), Token));
        var context = await repo.Service.GetCommitContextAsync(new(["settings.yml"], status.Revision), Token);
        Assert.Null(context.Patch);
        Assert.NotNull(context.PatchOmittedReason);
        await repo.Service.SetStagedAsync(new(".env", false), Token);
        Assert.NotNull(Assert.Single((await repo.Service.GetStatusAsync(Token)).Unstaged).BlockedReason);
    }

    [Fact]
    public async Task FileDirectoryReplacementRequiresBothSelectedPaths()
    {
        using var repo = new Repository();
        repo.Write("data", "before\n");
        repo.Git("add", "--", "data");
        repo.Git("commit", "-m", "chore: 初期データ");
        File.Delete(repo.PathOf("data"));
        repo.Write("data/value.yml", "name: after\n");
        repo.Git("add", "--", "data");
        var status = await repo.Service.GetStatusAsync(Token);
        Assert.Contains(status.Staged, change => change is { Kind: "D", Path: "data" });
        Assert.Contains(status.Staged, change => change is { Kind: "A", Path: "data/value.yml" });
        await Assert.ThrowsAsync<GitWorkspaceException>(() =>
            repo.Service.CommitAsync(new(["data/value.yml"], status.Revision, "fix: データを移動"), Token));
        var result = await repo.Service.CommitAsync(
            new(["data", "data/value.yml"], status.Revision, "fix: データを移動"), Token);
        Assert.Equal(2, (await repo.Service.GetCommitDetailsAsync(result.Hash, Token)).Files.Count);
    }

    private sealed class Repository : IDisposable
    {
        private readonly string root = Directory.CreateTempSubdirectory("astral-editor-git-").FullName;

        public Repository()
        {
            var workspace = new WorkspacePaths(root);
            Service = new(workspace, new WorkspaceMutationGate(workspace));
            Git("init", "-b", "develop");
            Git("config", "user.name", "Git テスト");
            Git("config", "user.email", "git-test@example.invalid");
            Git("config", "core.autocrlf", "false");
            Git("config", "core.hooksPath", PathOf(".git/hooks"));
            Git("config", "commit.gpgSign", "false");
            Write(".gitignore", ".backups/\n");
            Write("COMMIT_RULES.md", "AstralRecord のテスト規約\n");
        }

        public GitWorkspaceService Service { get; }

        public void CommitFixture()
        {
            Git("add", "--", ".gitignore", "COMMIT_RULES.md");
            Git("commit", "-m", "chore: 初期データ");
        }

        public void Hook(string name, string command)
        {
            var file = $".git/hooks/{name}";
            Write(file, $"#!/bin/sh\n{command}\n");
            if (!OperatingSystem.IsWindows())
                File.SetUnixFileMode(PathOf(file), UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute);
        }

        public string PathOf(string relative) => Path.Combine(root, relative);
        public void Write(string relative, string contents)
        {
            var path = PathOf(relative);
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            File.WriteAllText(path, contents);
        }

        public string Git(params string[] args)
        {
            var start = new ProcessStartInfo("git")
            {
                WorkingDirectory = root,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                StandardOutputEncoding = Encoding.UTF8,
                StandardErrorEncoding = Encoding.UTF8
            };
            start.Environment["GIT_OPTIONAL_LOCKS"] = "0";
            start.ArgumentList.Add("-c");
            start.ArgumentList.Add("core.quotePath=false");
            foreach (var arg in args) start.ArgumentList.Add(arg);
            using var process = Process.Start(start)!;
            var output = process.StandardOutput.ReadToEndAsync();
            var errors = process.StandardError.ReadToEndAsync();
            Assert.True(process.WaitForExit(15_000), $"git {string.Join(' ', args)} timed out");
            Assert.True(process.ExitCode == 0, $"git {string.Join(' ', args)}: {errors.GetAwaiter().GetResult()}");
            return output.GetAwaiter().GetResult();
        }

        public void Dispose()
        {
            foreach (var file in Directory.EnumerateFiles(root, "*", SearchOption.AllDirectories))
                File.SetAttributes(file, FileAttributes.Normal);
            Directory.Delete(root, recursive: true);
        }
    }
}
