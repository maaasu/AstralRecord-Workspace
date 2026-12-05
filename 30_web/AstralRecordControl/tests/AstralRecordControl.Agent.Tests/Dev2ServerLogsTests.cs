using System.Diagnostics;
using System.Globalization;
using System.Runtime.InteropServices;
using System.Text;
using AstralRecordControl.Agent;
using AstralRecordControl.Contracts;
using Xunit;

namespace AstralRecordControl.Agent.Tests;

public sealed class Dev2ServerLogsTests
{
    private const string Run = "20261205-031036-019";
    private static readonly Encoding Cp932 = CodePagesEncodingProvider.Instance.GetEncoding(932)!;

    [Fact]
    public async Task OnlyTheCurrentConnectionCanReadAfterLocalOptIn()
    {
        var original = new AgentConfiguration { HostId = Guid.NewGuid(), ServerUrl = "https://control.test/" };
        var legacyJson = ControlJson.Serialize(original);
        Assert.DoesNotContain("enableDev2Logs", legacyJson, StringComparison.Ordinal);
        Assert.False(new AgentDev2ServerLogs(ControlJson.Deserialize<AgentConfiguration>(legacyJson)).Enabled);

        using var fixture = new Fixture();
        var disabled = new AgentDev2ServerLogs(false, fixture.Logs);
        await Fault(ErrorCode.UnsupportedCapability, () => disabled.ReadAsync(new(fixture.Epoch), fixture.Epoch, CancellationToken.None));
        await Fault(ErrorCode.StateConflict, () => fixture.Reader.ReadAsync(new(Guid.Empty), Guid.Empty, CancellationToken.None));
        await Fault(ErrorCode.StateConflict, () => fixture.Reader.ReadAsync(new(Guid.NewGuid()), fixture.Epoch, CancellationToken.None));
        await Fault(ErrorCode.ProtocolMismatch, () => fixture.ReadAsync(@"..\confidential"));
    }

    [Theory]
    [InlineData(Run, true)]
    [InlineData("20240229-235959-001", true)]
    [InlineData("20261205-031036-19", false)]
    [InlineData("20261205-246000-019", false)]
    [InlineData("20230229-031036-019", false)]
    [InlineData("20261205-031036-０19", false)]
    [InlineData("20261205-031036-019 ", false)]
    [InlineData(null, false)]
    public void RunIdRequiresTheExactAsciiTimestamp(string? value, bool valid) =>
        Assert.Equal(valid, Dev2ServerLogsProtocol.IsRunId(value));

    [Fact]
    public async Task ListsTheLatestThirtyDistinctRunsAndReturnsNullForMissingSelection()
    {
        using var fixture = new Fixture();
        static string Id(int index) => "20261205-031036-" + index.ToString("000", CultureInfo.InvariantCulture);
        for (var index = 0; index < 35; index++) File.WriteAllText(fixture.PathFor(Id(index)), "output " + index);
        File.WriteAllText(fixture.PathFor(Id(34), error: true), "paired error");
        File.WriteAllText(fixture.PathFor(Id(35), error: true), "error only");
        File.WriteAllText(fixture.PathFor("20261232-031036-999"), "invalid date");
        File.WriteAllText(Path.Combine(fixture.Logs, "configuration.log"), "private");

        var latest = await fixture.ReadAsync();
        var expected = Enumerable.Range(6, 30).Reverse().Select(Id);
        Assert.Equal(expected, latest.Runs);
        Assert.Equal(Id(35), latest.RunId);
        Assert.Empty(latest.StandardOutput);
        Assert.Equal("error only", latest.StandardError);
        var pair = await fixture.ReadAsync(Id(34));
        Assert.Equal("output 34", pair.StandardOutput);
        Assert.Equal("paired error", pair.StandardError);
        Assert.Equal("output 0", (await fixture.ReadAsync(Id(0))).StandardOutput);
        File.Delete(fixture.PathFor(Id(34)));
        File.Delete(fixture.PathFor(Id(34), error: true));
        var missing = await fixture.ReadAsync(Id(34));
        Assert.Null(missing.RunId);
        Assert.Empty(missing.StandardOutput);
        Assert.Empty(missing.StandardError);
    }

    [Fact]
    public async Task ReadsJapaneseOutputAndErrorWhileTheWriterRemainsOpen()
    {
        using var fixture = new Fixture();
        File.WriteAllText(fixture.PathFor(Run, error: true), "起動エラー\n", new UTF8Encoding(true));
        await using var writer = new FileStream(fixture.PathFor(Run), FileMode.CreateNew, FileAccess.Write,
            FileShare.ReadWrite | FileShare.Delete, 4096, FileOptions.Asynchronous);
        await writer.WriteAsync(Cp932.GetBytes("サーバーを開始しました\r\n"));
        await writer.FlushAsync();
        var result = await fixture.ReadAsync();

        Assert.Equal("サーバーを開始しました\r\n", result.StandardOutput);
        Assert.Equal("起動エラー\n", result.StandardError);
        Assert.False(result.StandardOutputTruncated);
        Assert.False(result.StandardErrorTruncated);
        await writer.WriteAsync(Cp932.GetBytes("追記\r\n"));
        await writer.FlushAsync();
        Assert.EndsWith("追記\r\n", (await fixture.ReadAsync()).StandardOutput, StringComparison.Ordinal);
    }

    [Fact]
    public async Task TrimsPartialLinesButRetainsAnExactBoundaryAndCapsTheResponse()
    {
        using var fixture = new Fixture();
        var limit = Dev2ServerLogsProtocol.MaximumTailBytes;
        File.WriteAllText(fixture.PathFor(Run), new string('x', limit + 100) + "\r\n最新の行\n", Encoding.Unicode);
        var completeTail = new string('<', limit - 1) + "\n";
        File.WriteAllText(fixture.PathFor(Run, error: true), "first line\n" + completeTail);

        var result = await fixture.ReadAsync();
        Assert.Equal("最新の行\n", result.StandardOutput);
        Assert.Equal(completeTail, result.StandardError);
        Assert.True(result.StandardOutputTruncated);
        Assert.True(result.StandardErrorTruncated);
        Assert.True(Encoding.UTF8.GetByteCount(ControlJson.Serialize(result)) < ControlProtocol.MaxMessageBytes);
        File.WriteAllText(fixture.PathFor(Run), new string('x', limit + 1));
        Assert.Empty((await fixture.ReadAsync()).StandardOutput);
    }

    [Fact]
    public async Task KeepsTheWholePayloadWhenOnlyABomExceedsTheByteLimitAndIgnoresAnIncompleteLastCharacter()
    {
        using var fixture = new Fixture();
        var text = new string('x', Dev2ServerLogsProtocol.MaximumTailBytes);
        File.WriteAllText(fixture.PathFor(Run), text, new UTF8Encoding(true));
        File.WriteAllBytes(fixture.PathFor(Run, error: true), [.. Encoding.UTF8.GetBytes("日本語"), 0xf0, 0x9f]);
        var result = await fixture.ReadAsync();
        Assert.Equal(text, result.StandardOutput);
        Assert.False(result.StandardOutputTruncated);
        Assert.Equal("日本語", result.StandardError);
    }

    [Fact]
    public async Task RejectsHardLinkedFilesAndReparsedAncestorsWithoutReturningAnOutsidePath()
    {
        using var fixture = new Fixture();
        var outside = Path.Combine(fixture.Root, "outside");
        Directory.CreateDirectory(outside);
        var original = Path.Combine(outside, "sensitive.txt");
        File.WriteAllText(original, "sensitive");
        Assert.True(CreateHardLinkW(fixture.PathFor(Run), original, IntPtr.Zero));
        var result = await fixture.ReadAsync(Run);
        Assert.Empty(result.Runs);
        Assert.Null(result.RunId);
        Assert.Empty(result.StandardOutput);

        Directory.CreateDirectory(Path.Combine(outside, "logs"));
        var redirectedParent = Path.Combine(fixture.Root, "redirect");
        using var process = Process.Start(new ProcessStartInfo("cmd.exe")
        {
            UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true,
            ArgumentList = { "/d", "/c", "mklink", "/J", redirectedParent, outside }
        })!;
        await process.WaitForExitAsync();
        Assert.Equal(0, process.ExitCode);
        try
        {
            var redirected = new AgentDev2ServerLogs(true, Path.Combine(redirectedParent, "logs"));
            await Fault(ErrorCode.PathOutsideRoot, () => redirected.ReadAsync(new(fixture.Epoch), fixture.Epoch, CancellationToken.None));
        }
        finally { Directory.Delete(redirectedParent); }
    }

    private static async Task Fault(ErrorCode code, Func<Task> action)
    {
        var error = await Assert.ThrowsAsync<AgentFault>(action);
        Assert.Equal(code, error.Code);
        Assert.Equal(code.ToString(), error.Message);
    }

    [DllImport("kernel32.dll", ExactSpelling = true, CharSet = CharSet.Unicode, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CreateHardLinkW(string name, string existing, IntPtr security);

    private sealed class Fixture : IDisposable
    {
        public string Root { get; } = Path.Combine(Path.GetTempPath(), "control-dev2-logs-" + Guid.NewGuid().ToString("N"));
        public string Logs => Path.Combine(Root, "logs");
        public Guid Epoch { get; } = Guid.NewGuid();
        public AgentDev2ServerLogs Reader { get; }

        public Fixture()
        {
            Directory.CreateDirectory(Logs);
            Reader = new AgentDev2ServerLogs(true, Logs);
        }

        public string PathFor(string id, bool error = false) => Path.Combine(Logs, $"minestom-deploy-{id}{(error ? ".err" : "")}.log");

        public Task<Dev2ServerLogsSnapshot> ReadAsync(string? runId = null) =>
            Reader.ReadAsync(new(Epoch, runId), Epoch, CancellationToken.None);

        public void Dispose() => Directory.Delete(Root, recursive: true);
    }
}
