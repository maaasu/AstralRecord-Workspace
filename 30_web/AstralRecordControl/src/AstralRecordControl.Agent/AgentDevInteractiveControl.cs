using System.IO.Pipes;
using System.Security;
using System.Security.Principal;
using AstralRecordControl.Contracts;

namespace AstralRecordControl.Agent;

internal enum DevScheduledRestartResult { Unavailable, Stopped, Busy, Conflict, Accepted, Succeeded, Failed, Missing, Unknown }
internal enum DevScheduledRestartSupport { Unavailable, Supported, UpdateRequired, Unknown }

public sealed class AgentDevInteractiveControl
{
    private const int ConnectTimeoutMilliseconds = 400;
    private static readonly TimeSpan RequestTimeout = TimeSpan.FromMilliseconds(1400);
    private const PipeAccessRights ClientRights = PipeAccessRights.ReadData | PipeAccessRights.WriteData |
        PipeAccessRights.ReadAttributes | PipeAccessRights.ReadPermissions | PipeAccessRights.Synchronize;

    private readonly SecurityIdentifier? expectedOwner;
    private readonly string pipeName;

    public AgentDevInteractiveControl(AgentConfiguration configuration) : this(configuration, DevInteractiveProtocol.PipeName) { }

    internal AgentDevInteractiveControl(AgentConfiguration configuration, string pipeName)
    {
        expectedOwner = configuration.DevInteractiveUserSid is { } sid ? new SecurityIdentifier(sid) : null;
        this.pipeName = pipeName;
    }

    public async Task<DevInteractiveResponse> ExecuteAsync(DevInteractiveRequest? request, Guid activeEpoch, CancellationToken cancellationToken)
    {
        if (request is null) throw new AgentFault(ErrorCode.ProtocolMismatch);
        if (request.ConnectionEpoch == Guid.Empty || request.ConnectionEpoch != activeEpoch)
            throw new AgentFault(ErrorCode.StateConflict);
        var command = request.Action switch
        {
            DevInteractiveAction.GetState => (byte)'?',
            DevInteractiveAction.Start => (byte)'S',
            DevInteractiveAction.Stop => (byte)'T',
            _ => throw new AgentFault(ErrorCode.ProtocolMismatch)
        };
        var (reply, operationAttempted) = await ExchangeAsync([command], request.Action is not DevInteractiveAction.GetState, cancellationToken);
        return new(reply switch
        {
            (byte)'0' when !operationAttempted => DevInteractiveResult.ReadyToStart,
            (byte)'1' when !operationAttempted => DevInteractiveResult.ReadyToStop,
            (byte)'B' => DevInteractiveResult.Busy,
            (byte)'C' => DevInteractiveResult.Conflict,
            (byte)'A' when operationAttempted => DevInteractiveResult.Accepted,
            (byte)'F' => DevInteractiveResult.Failed,
            _ => operationAttempted ? DevInteractiveResult.Unknown : DevInteractiveResult.Unavailable
        });
    }

    internal Task<DevScheduledRestartResult> RestartAsync(Guid operationId, CancellationToken cancellationToken) =>
        ExchangeScheduledAsync((byte)'R', operationId, cancellationToken);

    internal Task<DevScheduledRestartResult> QueryRestartAsync(Guid operationId, CancellationToken cancellationToken) =>
        ExchangeScheduledAsync((byte)'Q', operationId, cancellationToken);

    internal async Task<DevScheduledRestartSupport> ProbeRestartSupportAsync(CancellationToken cancellationToken)
    {
        var (reply, _) = await ExchangeAsync([(byte)'V'], mutating: false, cancellationToken);
        return reply switch
        {
            (byte)'V' => DevScheduledRestartSupport.Supported,
            (byte)'F' => DevScheduledRestartSupport.UpdateRequired,
            null => DevScheduledRestartSupport.Unavailable,
            _ => DevScheduledRestartSupport.Unknown
        };
    }

    private async Task<DevScheduledRestartResult> ExchangeScheduledAsync(byte command, Guid operationId, CancellationToken cancellationToken)
    {
        if (operationId == Guid.Empty) throw new ArgumentException("Restart ID is required.", nameof(operationId));
        var request = new byte[17];
        request[0] = command;
        operationId.TryWriteBytes(request.AsSpan(1));
        var (reply, operationAttempted) = await ExchangeAsync(request, command == (byte)'R', cancellationToken);
        return (command, reply) switch
        {
            ((byte)'R', (byte)'0') => DevScheduledRestartResult.Stopped,
            ((byte)'R', (byte)'B') => DevScheduledRestartResult.Busy,
            ((byte)'R', (byte)'C') => DevScheduledRestartResult.Conflict,
            ((byte)'Q', (byte)'D') => DevScheduledRestartResult.Succeeded,
            ((byte)'Q', (byte)'M') => DevScheduledRestartResult.Missing,
            (_, (byte)'A') => DevScheduledRestartResult.Accepted,
            (_, (byte)'F') => DevScheduledRestartResult.Failed,
            (_, null) when !operationAttempted => DevScheduledRestartResult.Unavailable,
            _ => DevScheduledRestartResult.Unknown
        };
    }

    private async Task<(byte? Reply, bool OperationAttempted)> ExchangeAsync(byte[] request, bool mutating, CancellationToken cancellationToken)
    {
        if (expectedOwner is null) return (null, false);
        var operationAttempted = false;
        using var pipe = new NamedPipeClientStream(".", pipeName, ClientRights, PipeOptions.Asynchronous,
            TokenImpersonationLevel.Identification, HandleInheritability.None);
        try
        {
            await pipe.ConnectAsync(ConnectTimeoutMilliseconds, cancellationToken);
            if (!expectedOwner.Equals(pipe.GetAccessControl().GetOwner(typeof(SecurityIdentifier))))
                return (null, false);

            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            timeout.CancelAfter(RequestTimeout);
            timeout.Token.ThrowIfCancellationRequested();
            operationAttempted = mutating;
            await pipe.WriteAsync(request, timeout.Token);
            var response = new byte[1];
            if (await pipe.ReadAsync(response, timeout.Token) == 1)
                return (response[0], operationAttempted);
        }
        catch (OperationCanceledException) when (operationAttempted || !cancellationToken.IsCancellationRequested) { }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or TimeoutException or InvalidOperationException or SecurityException) { }

        // The broker may already have accepted an operation even when its reply was lost.
        return (null, operationAttempted);
    }
}
