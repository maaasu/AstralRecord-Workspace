using System.IO.Pipes;
using System.Security;
using System.Security.Principal;
using AstralRecordControl.Contracts;

namespace AstralRecordControl.Agent;

internal enum Dev2ScheduledRestartResult { Unavailable, Stopped, Busy, Conflict, Accepted, Succeeded, Failed, Missing, Unknown }
internal enum Dev2ScheduledRestartSupport { Unavailable, Supported, UpdateRequired, Unknown }

public sealed class AgentDev2InteractiveControl
{
    private const int ConnectTimeoutMilliseconds = 400;
    private static readonly TimeSpan RequestTimeout = TimeSpan.FromMilliseconds(1400);
    private const PipeAccessRights ClientRights = PipeAccessRights.ReadData | PipeAccessRights.WriteData |
        PipeAccessRights.ReadAttributes | PipeAccessRights.ReadPermissions | PipeAccessRights.Synchronize;

    private readonly SecurityIdentifier? expectedOwner;
    private readonly string pipeName;

    public AgentDev2InteractiveControl(AgentConfiguration configuration) : this(configuration, Dev2InteractiveProtocol.PipeName) { }

    internal AgentDev2InteractiveControl(AgentConfiguration configuration, string pipeName)
    {
        expectedOwner = configuration.Dev2InteractiveUserSid is { } sid ? new SecurityIdentifier(sid) : null;
        this.pipeName = pipeName;
    }

    public async Task<Dev2InteractiveResponse> ExecuteAsync(Dev2InteractiveRequest? request, Guid activeEpoch, CancellationToken cancellationToken)
    {
        if (request is null) throw new AgentFault(ErrorCode.ProtocolMismatch);
        if (request.ConnectionEpoch == Guid.Empty || request.ConnectionEpoch != activeEpoch)
            throw new AgentFault(ErrorCode.StateConflict);
        var command = request.Action switch
        {
            Dev2InteractiveAction.GetState => (byte)'?',
            Dev2InteractiveAction.Start => (byte)'S',
            Dev2InteractiveAction.Stop => (byte)'T',
            _ => throw new AgentFault(ErrorCode.ProtocolMismatch)
        };
        var (reply, operationAttempted) = await ExchangeAsync([command], request.Action is not Dev2InteractiveAction.GetState, cancellationToken);
        return new(reply switch
        {
            (byte)'0' when !operationAttempted => Dev2InteractiveResult.ReadyToStart,
            (byte)'1' when !operationAttempted => Dev2InteractiveResult.ReadyToStop,
            (byte)'B' => Dev2InteractiveResult.Busy,
            (byte)'C' => Dev2InteractiveResult.Conflict,
            (byte)'A' when operationAttempted => Dev2InteractiveResult.Accepted,
            (byte)'F' => Dev2InteractiveResult.Failed,
            _ => operationAttempted ? Dev2InteractiveResult.Unknown : Dev2InteractiveResult.Unavailable
        });
    }

    internal Task<Dev2ScheduledRestartResult> RestartAsync(Guid operationId, CancellationToken cancellationToken) =>
        ExchangeScheduledAsync((byte)'R', operationId, cancellationToken);

    internal Task<Dev2ScheduledRestartResult> QueryRestartAsync(Guid operationId, CancellationToken cancellationToken) =>
        ExchangeScheduledAsync((byte)'Q', operationId, cancellationToken);

    internal async Task<Dev2ScheduledRestartSupport> ProbeRestartSupportAsync(CancellationToken cancellationToken)
    {
        var (reply, _) = await ExchangeAsync([(byte)'V'], mutating: false, cancellationToken);
        return reply switch
        {
            (byte)'V' => Dev2ScheduledRestartSupport.Supported,
            (byte)'F' => Dev2ScheduledRestartSupport.UpdateRequired,
            null => Dev2ScheduledRestartSupport.Unavailable,
            _ => Dev2ScheduledRestartSupport.Unknown
        };
    }

    private async Task<Dev2ScheduledRestartResult> ExchangeScheduledAsync(byte command, Guid operationId, CancellationToken cancellationToken)
    {
        if (operationId == Guid.Empty) throw new ArgumentException("Restart ID is required.", nameof(operationId));
        var request = new byte[17];
        request[0] = command;
        operationId.TryWriteBytes(request.AsSpan(1));
        var (reply, operationAttempted) = await ExchangeAsync(request, command == (byte)'R', cancellationToken);
        return (command, reply) switch
        {
            ((byte)'R', (byte)'0') => Dev2ScheduledRestartResult.Stopped,
            ((byte)'R', (byte)'B') => Dev2ScheduledRestartResult.Busy,
            ((byte)'R', (byte)'C') => Dev2ScheduledRestartResult.Conflict,
            ((byte)'Q', (byte)'D') => Dev2ScheduledRestartResult.Succeeded,
            ((byte)'Q', (byte)'M') => Dev2ScheduledRestartResult.Missing,
            (_, (byte)'A') => Dev2ScheduledRestartResult.Accepted,
            (_, (byte)'F') => Dev2ScheduledRestartResult.Failed,
            (_, null) when !operationAttempted => Dev2ScheduledRestartResult.Unavailable,
            _ => Dev2ScheduledRestartResult.Unknown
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
