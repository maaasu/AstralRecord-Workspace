using AstralRecordControl.Contracts;

namespace AstralRecordControl.Agent;

public sealed class AgentExternalJavaStatus(AgentConfiguration configuration, IJavaServerStatusProbe probe)
{
    public async Task<ExternalJavaStatusResponse> QueryAsync(ExternalJavaStatusRequest request, Guid activeEpoch, CancellationToken cancellationToken)
    {
        if (request.ConnectionEpoch == Guid.Empty || request.ConnectionEpoch != activeEpoch)
            throw new AgentFault(ErrorCode.StateConflict);
        if (!configuration.ExternalJavaStatusPorts.Contains(request.Port))
            throw new AgentFault(ErrorCode.UnsupportedCapability);

        return new(await probe.QueryPlayerCountAsync(request.Port, cancellationToken));
    }
}
