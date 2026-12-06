namespace AstralRecordControl.Contracts;

public enum Dev2InteractiveAction { GetState, Start, Stop }

public enum Dev2InteractiveResult { Unavailable, ReadyToStart, ReadyToStop, Busy, Conflict, Accepted, Failed, Unknown }

public sealed record Dev2InteractiveRequest(Guid ConnectionEpoch, Dev2InteractiveAction Action);
public sealed record Dev2InteractiveResponse(Dev2InteractiveResult Result);

public static class Dev2InteractiveProtocol
{
    public const string Capability = "P0.Dev2InteractiveControl";
    public const string SchedulesCapability = "P3.Dev2InteractiveSchedules";
    public const string Method = "Dev2InteractiveControl";
    public const string PipeName = "AstralRecordControl.Dev2Interactive.v1";
    public const int ListenPort = 25574;
}
