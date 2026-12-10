using System.Buffers.Binary;
using System.IO.Pipes;
using System.Text;
using AstralRecordControl.Contracts;

namespace AstralRecordControl.Agent;

public interface IRunnerClient
{
    Task<string[]> GetCapabilitiesAsync(CancellationToken cancellationToken) => Task.FromResult(Array.Empty<string>());
    Task<RunnerMetricsSnapshot> ReadMetricsAsync(CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<RunnerSnapshot> GetSnapshotAsync(CancellationToken cancellationToken);
    Task<RunnerSnapshot> ApplyInventoryAsync(InventoryEnvelope inventory, CancellationToken cancellationToken);
    Task<ResourceHold> AcquireHoldAsync(AcquireHoldRequest request, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<bool> ReleaseHoldAsync(ReleaseHoldRequest request, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<ExecutionSnapshot> ExecuteAsync(ExecuteRequest request, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<ExecutionSnapshot> GetExecutionAsync(Guid operationId, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<LogBatch> ReadLogsAsync(ReadLogsRequest request, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<RecoveryInspection> InspectRecoveryAsync(Guid serverId, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<RecoveryInspection> RecoverAsync(RunnerRecoveryRequest request, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<ExecutionSnapshot> BeginDataOperationAsync(ExecuteRequest request, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<ExecutionSnapshot> VerifyDataOperationAsync(Guid operationId, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<ExecutionSnapshot> MarkDataReadyForRestartAsync(Guid operationId, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<ExecutionSnapshot> FinishDataOperationAsync(FinishDataOperationRequest request, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<ExecutionSnapshot> GetDataOperationAsync(Guid operationId, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
    Task<ExecutionSnapshot> ResumeDataOperationAsync(AgentResumeDataOperationRequest request, CancellationToken cancellationToken) => throw new AgentFault(ErrorCode.UnsupportedCapability);
}

public sealed class RunnerClient(AgentConfiguration configuration) : IRunnerClient
{
    public async Task<string[]> GetCapabilitiesAsync(CancellationToken cancellationToken)
    {
        try { return await SendAsync<string[]>("GetCapabilities", new { }, cancellationToken); }
        catch (AgentFault fault) when (fault.Code == ErrorCode.UnsupportedCapability) { return []; }
    }
    public Task<RunnerMetricsSnapshot> ReadMetricsAsync(CancellationToken cancellationToken) => SendAsync<RunnerMetricsSnapshot>("ReadMetrics", new { }, cancellationToken);
    public Task<RunnerSnapshot> GetSnapshotAsync(CancellationToken cancellationToken) => SendAsync<RunnerSnapshot>("GetSnapshot", new { }, cancellationToken);
    public Task<RunnerSnapshot> ApplyInventoryAsync(InventoryEnvelope inventory, CancellationToken cancellationToken) => SendAsync<RunnerSnapshot>("ApplyInventory", new ApplyInventoryRequest(inventory), cancellationToken);
    public Task<ResourceHold> AcquireHoldAsync(AcquireHoldRequest request, CancellationToken cancellationToken) => SendAsync<ResourceHold>("AcquireHold", request, cancellationToken);
    public async Task<bool> ReleaseHoldAsync(ReleaseHoldRequest request, CancellationToken cancellationToken) { await SendAsync<System.Text.Json.JsonElement>("ReleaseHold", request, cancellationToken); return true; }
    public Task<ExecutionSnapshot> ExecuteAsync(ExecuteRequest request, CancellationToken cancellationToken) => SendAsync<ExecutionSnapshot>("Execute", request, cancellationToken);
    public Task<ExecutionSnapshot> GetExecutionAsync(Guid operationId, CancellationToken cancellationToken) => SendAsync<ExecutionSnapshot>("GetExecution", new GetExecutionRequest(operationId), cancellationToken);
    public Task<LogBatch> ReadLogsAsync(ReadLogsRequest request, CancellationToken cancellationToken) => SendAsync<LogBatch>("ReadLogs", request, cancellationToken);
    public Task<RecoveryInspection> InspectRecoveryAsync(Guid serverId, CancellationToken cancellationToken) => SendAsync<RecoveryInspection>("InspectRecovery", new InspectRecoveryRequest(serverId), cancellationToken);
    public Task<RecoveryInspection> RecoverAsync(RunnerRecoveryRequest request, CancellationToken cancellationToken) => SendAsync<RecoveryInspection>("Recover", request, cancellationToken);
    public Task<ExecutionSnapshot> BeginDataOperationAsync(ExecuteRequest request, CancellationToken cancellationToken) => SendAsync<ExecutionSnapshot>("BeginDataOperation", request, cancellationToken);
    public Task<ExecutionSnapshot> VerifyDataOperationAsync(Guid operationId, CancellationToken cancellationToken) => SendAsync<ExecutionSnapshot>("VerifyDataOperation", new VerifyDataOperationRequest(operationId), cancellationToken);
    public Task<ExecutionSnapshot> MarkDataReadyForRestartAsync(Guid operationId, CancellationToken cancellationToken) => SendAsync<ExecutionSnapshot>("MarkDataReadyForRestart", new MarkDataReadyForRestartRequest(operationId), cancellationToken);
    public Task<ExecutionSnapshot> FinishDataOperationAsync(FinishDataOperationRequest request, CancellationToken cancellationToken) => SendAsync<ExecutionSnapshot>("FinishDataOperation", request, cancellationToken);
    public Task<ExecutionSnapshot> GetDataOperationAsync(Guid operationId, CancellationToken cancellationToken) => SendAsync<ExecutionSnapshot>("GetDataOperation", new GetExecutionRequest(operationId), cancellationToken);
    public Task<ExecutionSnapshot> ResumeDataOperationAsync(AgentResumeDataOperationRequest request, CancellationToken cancellationToken) => SendAsync<ExecutionSnapshot>("ResumeDataOperation", request, cancellationToken);
    private async Task<T> SendAsync<T>(string method, object body, CancellationToken cancellationToken)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromSeconds(method == "Recover" ? 35 : 5));
        using var pipe = new NamedPipeClientStream(".", configuration.RunnerPipeName, PipeDirection.InOut, PipeOptions.Asynchronous,
            method == "Recover" ? System.Security.Principal.TokenImpersonationLevel.Impersonation : System.Security.Principal.TokenImpersonationLevel.Identification);
        await pipe.ConnectAsync(timeout.Token);
        var request = new IpcRequest(ControlProtocol.Version, Guid.NewGuid(), method, ControlJson.Element(body));
        var json = Encoding.UTF8.GetBytes(ControlJson.Serialize(request));
        if (json.Length > ControlProtocol.MaxMessageBytes) throw new AgentFault(ErrorCode.ProtocolMismatch);
        var header = new byte[4]; BinaryPrimitives.WriteUInt32LittleEndian(header, (uint)json.Length);
        await pipe.WriteAsync(header, timeout.Token);
        await pipe.WriteAsync(json, timeout.Token);
        await pipe.FlushAsync(timeout.Token);
        await pipe.ReadExactlyAsync(header, timeout.Token);
        var length = BinaryPrimitives.ReadUInt32LittleEndian(header);
        if (length is 0 or > ControlProtocol.MaxMessageBytes) throw new AgentFault(ErrorCode.ProtocolMismatch);
        var responseBytes = new byte[(int)length];
        await pipe.ReadExactlyAsync(responseBytes, timeout.Token);
        var response = ControlJson.Deserialize<IpcResponse>(new UTF8Encoding(false, true).GetString(responseBytes));
        if (response.RequestId != request.RequestId) throw new AgentFault(ErrorCode.ProtocolMismatch);
        if (!response.Ok) throw new AgentFault(Enum.TryParse<ErrorCode>(response.ErrorCode, out var code) ? code : ErrorCode.ProtocolMismatch);
        return ControlJson.Deserialize<T>(response.Body.GetRawText());
    }
}

public sealed class InventoryApplier(AgentConfiguration configuration, AgentStore store, IRunnerClient runner)
{
    public async Task ApplyAsync(InventoryEnvelope envelope, CancellationToken cancellationToken)
    {
        var inventory = InventoryValidation.ReadEnvelope(envelope, configuration.HostId);
        AgentResourceBoundary.ValidateInventory(inventory, configuration.LocalResources);
        store.PrepareInventory(envelope);
        var snapshot = await runner.ApplyInventoryAsync(envelope, cancellationToken);
        if (snapshot.AppliedInventoryRevision != envelope.Revision || snapshot.RunnerEpoch == Guid.Empty) throw new AgentFault(ErrorCode.RecoveryRequired);
        store.CommitInventory(envelope);
    }
}
