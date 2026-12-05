using System.IO.Pipes;
using System.Security;
using System.Security.Principal;
using AstralRecordControl.Contracts;

namespace AstralRecordControl.Agent;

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
        if (expectedOwner is null) return new(Dev2InteractiveResult.Unavailable);

        var operationAttempted = false;
        using var pipe = new NamedPipeClientStream(".", pipeName, ClientRights, PipeOptions.Asynchronous,
            TokenImpersonationLevel.Identification, HandleInheritability.None);
        try
        {
            await pipe.ConnectAsync(ConnectTimeoutMilliseconds, cancellationToken);
            if (!expectedOwner.Equals(pipe.GetAccessControl().GetOwner(typeof(SecurityIdentifier))))
                return new(Dev2InteractiveResult.Unavailable);

            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            timeout.CancelAfter(RequestTimeout);
            timeout.Token.ThrowIfCancellationRequested();
            operationAttempted = request.Action is not Dev2InteractiveAction.GetState;
            await pipe.WriteAsync(new byte[] { command }, timeout.Token);
            var response = new byte[1];
            if (await pipe.ReadAsync(response, timeout.Token) == 1)
            {
                return new(response[0] switch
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
        }
        catch (OperationCanceledException) when (operationAttempted || !cancellationToken.IsCancellationRequested) { }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or TimeoutException or InvalidOperationException or SecurityException) { }

        // The broker may already have accepted an operation even when its reply was lost.
        return new(operationAttempted ? Dev2InteractiveResult.Unknown : Dev2InteractiveResult.Unavailable);
    }
}
