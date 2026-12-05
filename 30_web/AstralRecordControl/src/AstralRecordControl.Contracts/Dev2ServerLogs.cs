using System.Globalization;

namespace AstralRecordControl.Contracts;

public sealed record Dev2ServerLogsRequest(Guid ConnectionEpoch, string? RunId = null);

public sealed record Dev2ServerLogsSnapshot(string[] Runs, string? RunId, string StandardOutput, string StandardError,
    bool StandardOutputTruncated = false, bool StandardErrorTruncated = false);

public static class Dev2ServerLogsProtocol
{
    public const string Capability = "P0.Dev2ServerLogs";
    public const string Method = "ReadDev2ServerLogs";
    public const int MaximumRuns = 30;
    public const int MaximumTailBytes = 32 * 1024;

    public static bool IsRunId(string? value) => value is { Length: 19 } &&
        value.All(character => char.IsAsciiDigit(character) || character == '-') &&
        DateTime.TryParseExact(value, "yyyyMMdd-HHmmss-fff", CultureInfo.InvariantCulture, DateTimeStyles.None, out _);
}
