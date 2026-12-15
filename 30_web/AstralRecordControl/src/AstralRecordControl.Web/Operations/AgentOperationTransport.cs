using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Hubs;
using AstralRecordControl.Web.Inventory;
using AstralRecordControl.Web.Pages.Shared;
using Microsoft.AspNetCore.SignalR;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordControl.Web.Operations;

public interface IAgentOperationTransport
{
    Task<ScheduleOccurrenceReport> RunScheduleNowAsync(Guid hostId, Guid scheduleId, long revision, Guid operationId, CancellationToken cancellationToken) => throw new InventoryFault(409, "UnsupportedCapability");
    Task<PreparedHold> PrepareAsync(Guid hostId, AcquireHoldRequest request, CancellationToken cancellationToken);
    Task ReleaseAsync(Guid hostId, ReleaseHoldRequest request, CancellationToken cancellationToken);
    Task<ExecutionSnapshot> DispatchAsync(Guid hostId, Guid operationId, string commandJson, string hash, CancellationToken cancellationToken);
    Task<ExecutionSnapshot> QueryAsync(Guid hostId, Guid operationId, CancellationToken cancellationToken);
    Task<RunnerSnapshot> SnapshotAsync(Guid hostId, CancellationToken cancellationToken);
    Task<ExternalJavaStatusResponse?> ObserveExternalJavaAsync(InventoryHost host, int port, CancellationToken cancellationToken)
        => Task.FromResult<ExternalJavaStatusResponse?>(null);
    Task<DevInteractiveResult> ControlDevAsync(InventoryHost host, DevInteractiveAction action, CancellationToken cancellationToken)
        => Task.FromResult(DevInteractiveResult.Unavailable);
    Task<DevServerLogsSnapshot?> ReadDevServerLogsAsync(InventoryHost host, string? runId, CancellationToken cancellationToken)
        => Task.FromResult<DevServerLogsSnapshot?>(null);
    Task<LogBatch> ReadLogsAsync(Guid hostId, ReadLogsRequest request, CancellationToken cancellationToken);
    Task<RecoveryInspection> InspectRecoveryAsync(Guid hostId, Guid serverId, CancellationToken cancellationToken);
    Task<RecoveryInspection> RecoverAsync(Guid hostId, RunnerRecoveryRequest request, CancellationToken cancellationToken) => throw new InventoryFault(409, "UnsupportedCapability");
    Task<BackupPage> ListBackupsAsync(Guid hostId, Guid serverId, CancellationToken cancellationToken, Guid? cursor = null, int limit = 100, Guid? backupId = null) => throw new InventoryFault(409, "UnsupportedCapability");
    Task<ExecutionSnapshot> ResumeDataAsync(Guid hostId, Guid operationId, string reason, CancellationToken cancellationToken) => throw new InventoryFault(409, "UnsupportedCapability");
}

public sealed class AgentOperationTransport(IHubContext<AgentHub> hub, AgentConnectionRegistry connections, ControlDbContext db, TimeProvider clock) : IAgentOperationTransport
{
    public async Task<ScheduleOccurrenceReport> RunScheduleNowAsync(Guid hostId, Guid scheduleId, long revision, Guid operationId, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        var result = await hub.Clients.Client(current.ConnectionId).InvokeAsync<RunScheduleNowResponse>("RunScheduleNow", new RunScheduleNowRequest(current.Epoch, scheduleId, revision, operationId), timeout.Token);
        if (result.ErrorCode.HasValue) throw new InventoryFault(409, result.ErrorCode.Value.ToString());
        return result.Report ?? throw new InventoryFault(409, "ProtocolMismatch");
    }
    private async Task<AgentConnection> RequireAsync(Guid hostId)
    {
        var active = connections.Current(hostId) ?? throw new InventoryFault(503, "HostOffline");
        var host = await db.Hosts.AsNoTracking().SingleOrDefaultAsync(x => x.HostId == hostId) ?? throw new InventoryFault(404, "NotFound");
        if (!host.Enabled || host.RecoveryRequired || host.ConnectionState != HostConnectionState.Online || host.ConnectionEpoch != active.Epoch || host.LastSeenAtUtc == null || clock.GetUtcNow() - host.LastSeenAtUtc > TimeSpan.FromSeconds(30)) throw new InventoryFault(503, "HostOffline");
        if (!await db.AgentCredentials.AsNoTracking().AnyAsync(x => x.HostId == hostId && x.CredentialId == active.CredentialId && x.RevokedAtUtc == null)) throw new InventoryFault(401, "AgentDisabled");
        return active;
    }
    private static CancellationTokenSource Deadline(CancellationToken token)
    {
        var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
        timeout.CancelAfter(TimeSpan.FromSeconds(5));
        return timeout;
    }
    public async Task<PreparedHold> PrepareAsync(Guid hostId, AcquireHoldRequest request, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        return await hub.Clients.Client(current.ConnectionId).InvokeAsync<PreparedHold>("PrepareHold", new PrepareHoldRequest(current.Epoch, request), timeout.Token);
    }
    public async Task ReleaseAsync(Guid hostId, ReleaseHoldRequest request, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        var response = await hub.Clients.Client(current.ConnectionId).InvokeAsync<ReleasePreparedHoldResponse>("ReleaseHold", new ReleasePreparedHoldRequest(current.Epoch, request), timeout.Token);
        if (response.ReservationId != request.ReservationId || !response.Released) throw new InventoryFault(409, "RecoveryRequired");
    }
    public async Task<ExecutionSnapshot> DispatchAsync(Guid hostId, Guid operationId, string commandJson, string hash, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        return await hub.Clients.Client(current.ConnectionId).InvokeAsync<ExecutionSnapshot>("DispatchOperation", new DispatchOperationRequest(1, current.Epoch, operationId, commandJson, hash), timeout.Token);
    }
    public async Task<ExecutionSnapshot> QueryAsync(Guid hostId, Guid operationId, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        return await hub.Clients.Client(current.ConnectionId).InvokeAsync<ExecutionSnapshot>("GetExecution", new AgentExecutionRequest(current.Epoch, operationId), timeout.Token);
    }
    public async Task<RunnerSnapshot> SnapshotAsync(Guid hostId, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        return await hub.Clients.Client(current.ConnectionId).InvokeAsync<RunnerSnapshot>("GetSnapshot", new AgentSnapshotRequest(current.Epoch), timeout.Token);
    }
    public async Task<ExternalJavaStatusResponse?> ObserveExternalJavaAsync(InventoryHost host, int port, CancellationToken cancellationToken)
    {
        var connection = connections.Current(host.HostId);
        if (connection == null || host.RecoveryRequired || host.ConnectionEpoch != connection.Epoch ||
            !ProcessControlAvailability.HasCurrentReport(host, clock.GetUtcNow()) ||
            !ControlJson.Deserialize<string[]>(host.CapabilitiesJson).Contains(ExternalJavaStatusProtocol.Capability(port)))
            return null;

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromSeconds(2));
        try
        {
            var response = await hub.Clients.Client(connection.ConnectionId).InvokeAsync<ExternalJavaStatusResponse>(
                ExternalJavaStatusProtocol.ProbeMethod, new ExternalJavaStatusRequest(connection.Epoch, port), timeout.Token);
            return connections.Current(host.HostId) == connection && response is { PlayerCount: not < 0 } ? response : null;
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested) { return null; }
        catch (Exception error) when (error is HubException or IOException or InvalidOperationException or TimeoutException) { return null; }
    }
    public async Task<DevInteractiveResult> ControlDevAsync(InventoryHost host, DevInteractiveAction action, CancellationToken cancellationToken)
    {
        var connection = connections.Current(host.HostId);
        if (connection == null || host.RecoveryRequired || host.ConnectionEpoch != connection.Epoch ||
            !ProcessControlAvailability.HasCurrentReport(host, clock.GetUtcNow()) ||
            !ControlJson.Deserialize<string[]>(host.CapabilitiesJson).Contains(DevInteractiveProtocol.Capability))
            return DevInteractiveResult.Unavailable;
        if (action != DevInteractiveAction.GetState && (await RequireAsync(host.HostId)).Epoch != connection.Epoch)
            return DevInteractiveResult.Unavailable;

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromSeconds(3));
        var unconfirmed = action == DevInteractiveAction.GetState ? DevInteractiveResult.Unavailable : DevInteractiveResult.Unknown;
        try
        {
            var response = await hub.Clients.Client(connection.ConnectionId).InvokeAsync<DevInteractiveResponse>(
                DevInteractiveProtocol.Method, new DevInteractiveRequest(connection.Epoch, action), timeout.Token);
            return connections.Current(host.HostId) == connection && response != null && Enum.IsDefined(response.Result)
                ? response.Result : unconfirmed;
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested) { return unconfirmed; }
        catch (Exception error) when (error is HubException or IOException or InvalidOperationException or TimeoutException) { return unconfirmed; }
    }
    public async Task<DevServerLogsSnapshot?> ReadDevServerLogsAsync(InventoryHost host, string? runId, CancellationToken cancellationToken)
    {
        if (!ControlJson.Deserialize<string[]>(host.CapabilitiesJson).Contains(DevServerLogsProtocol.Capability))
            return null;
        try
        {
            var connection = await RequireAsync(host.HostId);
            if (host.ConnectionEpoch != connection.Epoch) return null;
            using var timeout = Deadline(cancellationToken);
            var snapshot = await hub.Clients.Client(connection.ConnectionId).InvokeAsync<DevServerLogsSnapshot>(
                DevServerLogsProtocol.Method, new DevServerLogsRequest(connection.Epoch, runId), timeout.Token);
            if (connections.Current(host.HostId) != connection ||
                snapshot is not { Runs.Length: <= DevServerLogsProtocol.MaximumRuns,
                    StandardOutput.Length: <= DevServerLogsProtocol.MaximumTailBytes, StandardError.Length: <= DevServerLogsProtocol.MaximumTailBytes } ||
                !snapshot.Runs.All(DevServerLogsProtocol.IsRunId) ||
                (snapshot.RunId != null && (!DevServerLogsProtocol.IsRunId(snapshot.RunId) || runId != null && snapshot.RunId != runId)))
                return null;
            return snapshot;
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested) { return null; }
        catch (Exception error) when (error is InventoryFault or HubException or IOException or InvalidOperationException or TimeoutException) { return null; }
    }
    public async Task<LogBatch> ReadLogsAsync(Guid hostId, ReadLogsRequest request, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        return await hub.Clients.Client(current.ConnectionId).InvokeAsync<LogBatch>("ReadLogs", new AgentReadLogsRequest(current.Epoch, request), timeout.Token);
    }
    public async Task<RecoveryInspection> InspectRecoveryAsync(Guid hostId, Guid serverId, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        return await hub.Clients.Client(current.ConnectionId).InvokeAsync<RecoveryInspection>("InspectRecovery", new AgentInspectRecoveryRequest(current.Epoch, serverId), timeout.Token);
    }
    public async Task<RecoveryInspection> RecoverAsync(Guid hostId, RunnerRecoveryRequest request, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromSeconds(35));
        try
        {
            return await hub.Clients.Client(current.ConnectionId).InvokeAsync<RecoveryInspection>("Recover", new AgentRecoverRequest(current.Epoch, request), timeout.Token);
        }
        catch (HubException fault) when (Enum.TryParse<ErrorCode>(fault.Message, out _))
        {
            throw new InventoryFault(409, fault.Message);
        }
    }
    public async Task<BackupPage> ListBackupsAsync(Guid hostId, Guid serverId, CancellationToken cancellationToken, Guid? cursor = null, int limit = 100, Guid? backupId = null)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        return await hub.Clients.Client(current.ConnectionId).InvokeAsync<BackupPage>("ListBackups", new AgentListBackupsRequest(current.Epoch, serverId, cursor, limit, backupId), timeout.Token);
    }
    public async Task<ExecutionSnapshot> ResumeDataAsync(Guid hostId, Guid operationId, string reason, CancellationToken cancellationToken)
    {
        var current = await RequireAsync(hostId);
        using var timeout = Deadline(cancellationToken);
        return await hub.Clients.Client(current.ConnectionId).InvokeAsync<ExecutionSnapshot>("ResumeDataOperation", new AgentResumeDataOperationRequest(current.Epoch, operationId, reason), timeout.Token);
    }
}
