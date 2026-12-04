namespace AstralRecordControl.Contracts;

public static class ExternalJavaStatusProtocol
{
    public const string ProbeMethod = "GetExternalJavaStatus";

    public static string Capability(int port) => FormattableString.Invariant($"P0.ExternalJavaStatus.{port}");
}

public sealed record ExternalJavaStatusRequest(Guid ConnectionEpoch, int Port);
public sealed record ExternalJavaStatusResponse(int? PlayerCount);
