using System.ComponentModel;
using System.Diagnostics;
using System.Text;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

/// <summary>選択中の作業ツリーで引数を固定して Git を実行する。</summary>
internal sealed class GitWorkspaceCommand(WorkspacePaths workspace)
{
    private const int MaxOutputChars = 16 * 1024 * 1024;
    private static readonly Encoding Utf8 = new UTF8Encoding(false);
    private static readonly string[] RemovedEnvironmentVariables =
    [
        "GIT_DIR", "GIT_COMMON_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_NAMESPACE",
        "GIT_OBJECT_DIRECTORY", "GIT_ALTERNATE_OBJECT_DIRECTORIES", "GIT_QUARANTINE_PATH",
        "GIT_PREFIX", "GIT_SUPER_PREFIX", "GIT_SHALLOW_FILE", "GIT_GRAFT_FILE",
        "GIT_LITERAL_PATHSPECS", "GIT_GLOB_PATHSPECS", "GIT_NOGLOB_PATHSPECS", "GIT_ICASE_PATHSPECS",
        "OPENAI_API_KEY", "SkillTreeEditor__Ai__ApiKey", "SkillTreeEditor:Ai:ApiKey",
        "SkillTreeEditor__DesktopSessionToken", "SkillTreeEditor:DesktopSessionToken", "ASTRALRECORD_CONTROL_GATE_LEASE"
    ];

    internal sealed record Result(int ExitCode, string Text, bool Truncated);

    internal async Task<Result> RunAsync(IReadOnlyList<string> arguments, CancellationToken token,
        string? index = null, string? input = null, int outputLimit = MaxOutputChars, bool literalPaths = false)
    {
        var start = new ProcessStartInfo("git")
        {
            WorkingDirectory = workspace.WorkspaceRoot,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            RedirectStandardInput = true,
            StandardOutputEncoding = Utf8,
            StandardErrorEncoding = Utf8,
            StandardInputEncoding = Utf8
        };
        foreach (var name in RemovedEnvironmentVariables) start.Environment.Remove(name);
        start.Environment["GIT_OPTIONAL_LOCKS"] = "0";
        start.Environment["GIT_NO_LAZY_FETCH"] = "1";
        start.Environment["GIT_TERMINAL_PROMPT"] = "0";
        start.Environment["GIT_EDITOR"] = ":";
        if (index is not null) start.Environment["GIT_INDEX_FILE"] = index;
        string[] options =
        [
            "--no-pager", "-c", "color.ui=false",
            "-c", "core.quotePath=false", "-c", "core.fsmonitor=false", "-c", "i18n.logOutputEncoding=UTF-8",
            "-c", "i18n.commitEncoding=UTF-8"
        ];
        foreach (var option in options) start.ArgumentList.Add(option);
        if (literalPaths) start.ArgumentList.Add("--literal-pathspecs");
        foreach (var argument in arguments) start.ArgumentList.Add(argument);

        using var process = new Process { StartInfo = start };
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
        timeout.CancelAfter(TimeSpan.FromSeconds(45));
        var deadline = timeout.Token;
        deadline.ThrowIfCancellationRequested();
        try
        {
            process.Start();
        }
        catch (Win32Exception)
        {
            throw new GitWorkspaceException(503, "Git を起動できません。エディタを起動する環境の PATH を確認してください。");
        }

        var output = ReadAsync(process.StandardOutput, outputLimit, deadline);
        var errors = ReadAsync(process.StandardError, 0, deadline);
        var sent = WriteAsync(process.StandardInput, input, deadline);
        try
        {
            await Task.WhenAll(output, errors, sent, process.WaitForExitAsync(deadline)).WaitAsync(deadline);
            if (process.ExitCode == 0 && !await sent)
                throw new GitWorkspaceException(503, "Git に入力を渡せませんでした。");
            var (text, truncated) = await output;
            return new(process.ExitCode, text, truncated);
        }
        catch (OperationCanceledException)
        {
            try
            {
                if (!process.HasExited) process.Kill(entireProcessTree: true);
            }
            catch (InvalidOperationException) { }
            catch (Win32Exception) { }
            token.ThrowIfCancellationRequested();
            throw new GitWorkspaceException(504, "Git の処理が時間内に完了しませんでした。");
        }
    }

    private static async Task<(string Text, bool Truncated)> ReadAsync(StreamReader reader, int limit, CancellationToken token)
    {
        var buffer = new char[8192];
        var output = new StringBuilder();
        var truncated = false;
        int read;
        while ((read = await reader.ReadAsync(buffer, token)) > 0)
        {
            var count = Math.Min(read, limit - output.Length);
            output.Append(buffer, 0, count);
            truncated |= count < read;
        }
        if (output.Length > 0 && char.IsHighSurrogate(output[^1])) output.Length--;
        return (output.ToString(), truncated);
    }

    private static async Task<bool> WriteAsync(StreamWriter writer, string? input, CancellationToken token)
    {
        try
        {
            using (writer)
            {
                if (input is not null)
                    await writer.WriteAsync(input.AsMemory(), token);
            }
            return true;
        }
        catch (IOException)
        {
            // Git can close stdin early on a failed operation. Its exit status decides the outcome.
            return false;
        }
    }
}
