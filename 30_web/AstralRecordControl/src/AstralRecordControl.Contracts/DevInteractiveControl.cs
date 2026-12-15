namespace AstralRecordControl.Contracts;

public enum DevInteractiveAction { GetState, Start, Stop }

public enum DevInteractiveResult { Unavailable, ReadyToStart, ReadyToStop, Busy, Conflict, Accepted, Failed, Unknown }

public sealed record DevInteractiveRequest(Guid ConnectionEpoch, DevInteractiveAction Action);
public sealed record DevInteractiveResponse(DevInteractiveResult Result);

public static class DevInteractiveProtocol
{
    public const string Capability = "P0.DevInteractiveControl";
    public const string SchedulesCapability = "P3.DevInteractiveSchedules";
    public const string Method = "DevInteractiveControl";
    public const string PipeName = "AstralRecordControl.DevInteractive.v1";
    public const int ListenPort = 25574;
}
