using System.Runtime.InteropServices;
using System.Runtime.InteropServices.ComTypes;
using System.Security;
using System.Text;
using AstralRecordControl.Contracts;
using Microsoft.Win32.SafeHandles;

namespace AstralRecordControl.Agent;

public sealed class AgentDev2ServerLogs
{
    private const string DefaultLogDirectory = @"C:\server\AstralRecord-Dev\99_Dev\logs";
    private const string LogPrefix = "minestom-deploy-";
    private const string OutputSuffix = ".log";
    private const string ErrorSuffix = ".err.log";
    private const uint OpenExisting = 3;
    private const uint OpenReparsePoint = 0x00200000;
    private static readonly TimeSpan RequestTimeout = TimeSpan.FromSeconds(3);
    private static readonly Encoding StrictUtf8 = new UTF8Encoding(encoderShouldEmitUTF8Identifier: false, throwOnInvalidBytes: true);
    private static readonly Encoding WindowsJapanese = CodePagesEncodingProvider.Instance.GetEncoding(932)!;
    private static readonly Encoding BigEndianUtf32 = new UTF32Encoding(bigEndian: true, byteOrderMark: true);
    private static readonly Dev2ServerLogsSnapshot Empty = new([], null, "", "");

    private readonly string logDirectory;
    public bool Enabled { get; }

    public AgentDev2ServerLogs(AgentConfiguration configuration) : this(
        configuration.EnableDev2Logs && Environment.MachineName.Equals("DEV-01", StringComparison.OrdinalIgnoreCase), DefaultLogDirectory) { }

    internal AgentDev2ServerLogs(bool enabled, string logDirectory)
    {
        Enabled = enabled;
        this.logDirectory = Path.GetFullPath(logDirectory);
    }

    public async Task<Dev2ServerLogsSnapshot> ReadAsync(Dev2ServerLogsRequest? request, Guid activeEpoch, CancellationToken cancellationToken)
    {
        if (request is null || request.RunId is not null && !Dev2ServerLogsProtocol.IsRunId(request.RunId))
            throw new AgentFault(ErrorCode.ProtocolMismatch);
        if (request.ConnectionEpoch == Guid.Empty || request.ConnectionEpoch != activeEpoch)
            throw new AgentFault(ErrorCode.StateConflict);
        if (!Enabled) throw new AgentFault(ErrorCode.UnsupportedCapability);

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(RequestTimeout);
        try
        {
            AgentResourceBoundary.ValidateLocalPath(logDirectory);
            using var directory = OpenDirectory(logDirectory);
            if (directory is null) return Empty;
            var runs = FindRuns(timeout.Token);
            var runId = request.RunId ?? runs.FirstOrDefault();
            if (runId is null) return Empty;

            using var output = TryOpenLog(Path.Combine(logDirectory, LogPrefix + runId + OutputSuffix));
            using var error = TryOpenLog(Path.Combine(logDirectory, LogPrefix + runId + ErrorSuffix));
            if (output is null && error is null)
                return new(runs.Where(id => id != runId).ToArray(), null, "", "");

            var standardOutput = await ReadTailAsync(output, timeout.Token);
            var standardError = await ReadTailAsync(error, timeout.Token);
            return new(runs, runId, standardOutput.Text, standardError.Text, standardOutput.Truncated, standardError.Truncated);
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested) { throw new AgentFault(ErrorCode.Timeout); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or SecurityException or ArgumentException)
        {
            throw new AgentFault(ErrorCode.PathOutsideRoot);
        }
    }

    private string[] FindRuns(CancellationToken cancellationToken)
    {
        var latest = new SortedSet<string>(StringComparer.Ordinal);
        foreach (var path in Directory.EnumerateFiles(logDirectory, LogPrefix + "*.log"))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var name = Path.GetFileName(path);
            if (!name.StartsWith(LogPrefix, StringComparison.Ordinal) || !name.EndsWith(OutputSuffix, StringComparison.Ordinal))
                continue;
            var suffix = name.EndsWith(ErrorSuffix, StringComparison.Ordinal) ? ErrorSuffix : OutputSuffix;
            var runId = name[LogPrefix.Length..^suffix.Length];
            if (!Dev2ServerLogsProtocol.IsRunId(runId) || latest.Contains(runId) ||
                latest.Count == Dev2ServerLogsProtocol.MaximumRuns && StringComparer.Ordinal.Compare(runId, latest.Min) <= 0)
                continue;
            using var file = TryOpenLog(path);
            if (file is null) continue;
            latest.Add(runId);
            if (latest.Count > Dev2ServerLogsProtocol.MaximumRuns) latest.Remove(latest.Min!);
        }
        return latest.Reverse().ToArray();
    }

    private static FileStream? TryOpenLog(string path)
    {
        const uint genericRead = 0x80000000;
        SafeFileHandle? handle = null;
        try
        {
            AgentResourceBoundary.ValidateLocalPath(path);
            // Open the leaf itself even if it was replaced with a reparse point after the attribute check.
            handle = CreateFileW(path, genericRead, FileShare.ReadWrite | FileShare.Delete, IntPtr.Zero, OpenExisting,
                OpenReparsePoint | (uint)(FileOptions.Asynchronous | FileOptions.RandomAccess), IntPtr.Zero);
            if (handle.IsInvalid || !IsExpectedPath(handle, path, directory: false)) return null;
            var stream = new FileStream(handle, FileAccess.Read, bufferSize: 1, isAsync: true);
            handle = null; // The stream owns the verified handle.
            return stream;
        }
        catch (Exception error) when (error is AgentFault or IOException or UnauthorizedAccessException or SecurityException) { return null; }
        finally { handle?.Dispose(); }
    }

    private static async Task<(string Text, bool Truncated)> ReadTailAsync(FileStream? stream, CancellationToken token)
    {
        if (stream is null) return ("", false);
        var length = stream.Length;
        var header = new byte[(int)Math.Min(length, 4)];
        var headerLength = await stream.ReadAtLeastAsync(header, header.Length, false, token);
        var (encoding, preamble, unit, bigEndian) = DetectEncoding(header.AsSpan(0, headerLength));

        var offset = Math.Max(preamble, length - Dev2ServerLogsProtocol.MaximumTailBytes);
        var remainder = (offset - preamble) % unit;
        if (remainder != 0) offset += unit - remainder;
        var truncated = offset > preamble;
        var count = (int)Math.Max(0, length - offset);
        var bytes = new byte[count];
        var previous = new byte[unit];
        if (truncated)
        {
            stream.Position = offset - unit;
            await stream.ReadAtLeastAsync(previous, unit, false, token);
        }
        stream.Position = offset;
        var read = await stream.ReadAtLeastAsync(bytes, count, false, token);
        var first = truncated ? SkipPartialLine(bytes.AsSpan(0, read), previous, unit, bigEndian) : 0;
        return (Decode(bytes.AsSpan(first, read - first), encoding), truncated);
    }

    private static (Encoding? Encoding, int Preamble, int Unit, bool BigEndian) DetectEncoding(ReadOnlySpan<byte> header)
    {
        if (header.StartsWith(new byte[] { 0xef, 0xbb, 0xbf })) return (Encoding.UTF8, 3, 1, false);
        if (header.StartsWith(new byte[] { 0xff, 0xfe, 0, 0 })) return (Encoding.UTF32, 4, 4, false);
        if (header.StartsWith(new byte[] { 0, 0, 0xfe, 0xff })) return (BigEndianUtf32, 4, 4, true);
        if (header.StartsWith(new byte[] { 0xff, 0xfe })) return (Encoding.Unicode, 2, 2, false);
        if (header.StartsWith(new byte[] { 0xfe, 0xff })) return (Encoding.BigEndianUnicode, 2, 2, true);
        return (null, 0, 1, false);
    }

    private static int SkipPartialLine(ReadOnlySpan<byte> bytes, ReadOnlySpan<byte> previous, int unit, bool bigEndian)
    {
        if (IsLineCharacter(previous, (byte)'\n', bigEndian)) return 0;
        if (IsLineCharacter(previous, (byte)'\r', bigEndian))
            return bytes.Length >= unit && IsLineCharacter(bytes[..unit], (byte)'\n', bigEndian) ? unit : 0;
        for (var offset = 0; offset <= bytes.Length - unit; offset += unit)
        {
            var character = bytes.Slice(offset, unit);
            if (IsLineCharacter(character, (byte)'\n', bigEndian)) return offset + unit;
            if (IsLineCharacter(character, (byte)'\r', bigEndian))
            {
                var next = offset + unit;
                return next <= bytes.Length - unit && IsLineCharacter(bytes.Slice(next, unit), (byte)'\n', bigEndian)
                    ? next + unit : next;
            }
        }
        return bytes.Length;
    }

    private static bool IsLineCharacter(ReadOnlySpan<byte> unit, byte character, bool bigEndian)
    {
        if (bigEndian) return unit[^1] == character && unit[..^1].IndexOfAnyExcept((byte)0) < 0;
        return unit[0] == character && unit[1..].IndexOfAnyExcept((byte)0) < 0;
    }

    private static string Decode(ReadOnlySpan<byte> bytes, Encoding? encoding)
    {
        if (bytes.IsEmpty) return "";
        var decoder = (encoding ?? StrictUtf8).GetDecoder();
        var output = new char[bytes.Length];
        try { return new(output, 0, decoder.GetChars(bytes, output, flush: false)); }
        catch (DecoderFallbackException) when (encoding is null)
        {
            return new(output, 0, WindowsJapanese.GetDecoder().GetChars(bytes, output, flush: false));
        }
    }

    private static SafeFileHandle? OpenDirectory(string path)
    {
        // Do not share deletion while enumerating the verified directory.
        const uint readAttributes = 0x80, backupSemantics = 0x02000000;
        var handle = CreateFileW(path, readAttributes, FileShare.Read | FileShare.Write, IntPtr.Zero,
            OpenExisting, backupSemantics | OpenReparsePoint, IntPtr.Zero);
        if (handle.IsInvalid)
        {
            var error = Marshal.GetLastPInvokeError();
            handle.Dispose();
            if (error is 2 or 3) return null;
            throw new AgentFault(ErrorCode.PathOutsideRoot);
        }
        if (IsExpectedPath(handle, path, directory: true)) return handle;
        handle.Dispose();
        throw new AgentFault(ErrorCode.PathOutsideRoot);
    }

    private static bool IsExpectedPath(SafeFileHandle handle, string path, bool directory)
    {
        if (!GetFileInformationByHandle(handle, out var information) ||
            (information.Attributes & (FileAttributes.ReparsePoint | FileAttributes.Device)) != 0 ||
            information.Attributes.HasFlag(FileAttributes.Directory) != directory ||
            !directory && information.LinkCount != 1)
            return false;
        var finalPath = new StringBuilder(path.Length + 5);
        var length = GetFinalPathNameByHandleW(handle, finalPath, (uint)finalPath.Capacity, 0);
        return length > 0 && length < finalPath.Capacity &&
            finalPath.ToString().Equals(@"\\?\" + path, StringComparison.OrdinalIgnoreCase);
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct FileInformation
    {
        public FileAttributes Attributes;
        public FILETIME Created, Accessed, Written;
        public uint Volume, LengthHigh, LengthLow, LinkCount, IndexHigh, IndexLow;
    }

    [DllImport("kernel32.dll", ExactSpelling = true, CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern SafeFileHandle CreateFileW(string name, uint access, FileShare share, IntPtr security,
        uint disposition, uint flags, IntPtr template);

    [DllImport("kernel32.dll", ExactSpelling = true, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetFileInformationByHandle(SafeFileHandle handle, out FileInformation information);

    [DllImport("kernel32.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern uint GetFinalPathNameByHandleW(SafeFileHandle handle, StringBuilder path, uint length, uint flags);
}
