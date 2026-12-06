using AstralRecordControl.Contracts;
using Microsoft.Extensions.Hosting;

namespace AstralRecordControl.Agent;

public sealed class AgentScheduleService(AgentConfiguration configuration, AgentStore store, IRunnerClient runner,
    AgentOperationHandler operations, AgentProcessControlGate processGate, TimeProvider? clock = null,
    AgentDev2InteractiveControl? dev2Interactive = null) : BackgroundService
{
    // Allow time for the graceful stop, startup, and registration of the replacement.
    private static readonly TimeSpan Dev2RestartObservationWindow = TimeSpan.FromMinutes(6);
    private readonly TimeProvider clock = clock ?? TimeProvider.System;
    private readonly SemaphoreSlim tickGate = new(1, 1);
    private readonly Guid localEpoch = Guid.NewGuid();
    private DateTimeOffset nextRetentionAtUtc = DateTimeOffset.MinValue;

    public async Task RefreshHeldReportsAsync(CancellationToken cancellationToken = default)
    {
        if (!configuration.EnableSchedules || !processGate.Enabled) return;
        await tickGate.WaitAsync(cancellationToken);
        try
        {
            var holds = (await runner.GetSnapshotAsync(cancellationToken)).Holds;
            foreach (var (definition, report) in store.ReadScheduleReports(nonterminalOnly: true))
            {
                if (definition.ExecutionTarget != ScheduleExecutionTarget.Runner) continue;
                var hold = holds.SingleOrDefault(h => h.ReservationId == report.ReservationId);
                if (hold is null) continue;
                if (hold.OwnerWorkflowId != report.WorkflowId || report.Fence is long prior && prior != hold.Fence)
                    throw new AgentFault(ErrorCode.RecoveryRequired);
                if (report.Fence is null)
                    store.SaveScheduleReport(report with { Status = ScheduleOccurrenceStatus.Running, Fence = hold.Fence,
                        ReservedResourceKeys = hold.ResourceKeys, UpdatedAtUtc = clock.GetUtcNow() });
            }
        }
        finally { tickGate.Release(); }
    }

    internal bool SupportsDev2InteractiveSchedules(string[] runnerCapabilities) =>
        configuration.EnableSchedules && processGate.Enabled && dev2Interactive is not null &&
        configuration.Dev2InteractiveUserSid is not null &&
        configuration.ExternalJavaStatusPorts.Contains(Dev2InteractiveProtocol.ListenPort) &&
        runnerCapabilities.Contains(Dev2InteractiveProtocol.SchedulesCapability);

    public Task<ScheduleOccurrenceReport> RunNowAsync(RunScheduleNowRequest request, Guid activeEpoch, CancellationToken cancellationToken)
    {
        if (request.ConnectionEpoch == Guid.Empty || request.ConnectionEpoch != activeEpoch || request.OperationId == Guid.Empty)
            throw new AgentFault(ErrorCode.StateConflict);
        if (!configuration.EnableSchedules || !processGate.Enabled) throw new AgentFault(ErrorCode.UnsupportedCapability);
        cancellationToken.ThrowIfCancellationRequested();
        // ACK/definition validation and acceptance share the same local lock as inventory commit.
        return Task.FromResult(store.ClaimManualScheduleOccurrence(request, clock.GetUtcNow()));
    }

    public async Task TickAsync(CancellationToken cancellationToken = default)
    {
        if (clock.GetUtcNow() >= nextRetentionAtUtc)
        {
            store.RetireScheduleHistory(clock.GetUtcNow().AddDays(-90));
            nextRetentionAtUtc = clock.GetUtcNow().AddHours(1);
        }
        if (!configuration.EnableSchedules || !processGate.Enabled) return;
        await tickGate.WaitAsync(cancellationToken);
        try
        {
            var now = clock.GetUtcNow();
            var (inventoryRevision, definitions) = store.GetAcknowledgedScheduleDefinitions();
            foreach (var definition in definitions.Where(s => s.Enabled && inventoryRevision == store.GetState().AppliedInventoryRevision))
            {
                var after = store.GetScheduleCursor(definition.ScheduleId, definition.Revision) ?? AgentSchedulePlanner.InitialCursor(definition, now);
                foreach (var due in AgentSchedulePlanner.DueBetween(definition, after, now))
                {
                    var id = ScheduleIdentity.Occurrence(definition.ScheduleId, definition.Revision, due);
                    var report = NewReport(definition, inventoryRevision, due, manual: false, id);
                    if (now - due > TimeSpan.FromSeconds(60)) report = report with { Status = ScheduleOccurrenceStatus.Skipped, ErrorCode = "DeadlineExpired" };
                    store.ClaimScheduleOccurrence(definition, report);
                }
                store.AdvanceScheduleCursor(definition.ScheduleId, definition.Revision, now);
            }
            foreach (var (definition, report) in store.ReadScheduleReports(nonterminalOnly: true))
            {
                try
                {
                    if (report.Status == ScheduleOccurrenceStatus.NeedsAttention)
                        await ReconcileGeyserAttentionAsync(definition, report, cancellationToken);
                    else if (definition.ExecutionTarget == ScheduleExecutionTarget.Dev2Interactive)
                        await ProcessDev2ScheduleAsync(definition, report, cancellationToken);
                    else await ProcessAsync(definition, report, cancellationToken);
                }
                catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested) { throw; }
                catch (Exception exception) when (exception is OperationCanceledException or AgentFault or IOException or ArgumentException or InvalidOperationException)
                {
                    // An IPC deadline cancels its own token. Recheck the persisted report on the next tick.
                }
            }
        }
        finally { tickGate.Release(); }
    }

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromSeconds(5), clock);
        do
        {
            try { await TickAsync(stoppingToken); }
            catch (OperationCanceledException) when (stoppingToken.IsCancellationRequested) { break; }
            catch (Exception exception) when (exception is AgentFault or IOException or ArgumentException or InvalidOperationException) { }
        }
        while (await timer.WaitForNextTickAsync(stoppingToken));
    }

    private ScheduleOccurrenceReport NewReport(ScheduleDefinition definition, long inventoryRevision, DateTimeOffset scheduledAtUtc, bool manual, Guid operationId) => new()
    {
        ScheduleId = definition.ScheduleId, HostId = definition.HostId, ServerId = definition.ServerId!.Value,
        Revision = definition.Revision, ScheduledAtUtc = scheduledAtUtc, Manual = manual, OperationId = operationId,
        WorkflowId = ScheduleIdentity.Uuid5(operationId, "workflow"), ReservationId = ScheduleIdentity.Uuid5(operationId, "reservation"),
        AppliedInventoryRevision = inventoryRevision, DefinitionSha256 = ControlProtocol.Hash(ControlJson.Serialize(definition)),
        Status = ScheduleOccurrenceStatus.Pending, UpdatedAtUtc = clock.GetUtcNow()
    };

    private async Task ProcessDev2ScheduleAsync(ScheduleDefinition definition, ScheduleOccurrenceReport report, CancellationToken cancellationToken)
    {
        var starting = report.Status == ScheduleOccurrenceStatus.Pending;
        if (starting)
        {
            var supported = SupportsDev2InteractiveSchedules(await runner.GetCapabilitiesAsync(cancellationToken));
            var brokerSupport = supported && dev2Interactive is not null
                ? await dev2Interactive.ProbeRestartSupportAsync(cancellationToken)
                : (Dev2ScheduledRestartSupport?)null;
            var preflightError = brokerSupport switch
            {
                Dev2ScheduledRestartSupport.Supported => null,
                Dev2ScheduledRestartSupport.UpdateRequired => "Dev2InteractiveUpdateRequired",
                Dev2ScheduledRestartSupport.Unavailable => "Dev2InteractiveUnavailable",
                null => "UnsupportedCapability",
                _ => "RecoveryRequired"
            };
            cancellationToken.ThrowIfCancellationRequested();
            var started = store.TryBeginDev2Schedule(report.OperationId, definition.Template.Steps.Single(), preflightError, clock);
            if (started is null) return;
            report = started;
        }

        // A crash or lost reply after the durable Running record always leads to a query, never a second restart.
        var step = report.Steps.Single();
        var result = dev2Interactive is null ? Dev2ScheduledRestartResult.Unavailable : starting
            ? await dev2Interactive.RestartAsync(report.OperationId, cancellationToken)
            : await dev2Interactive.QueryRestartAsync(report.OperationId, cancellationToken);
        if ((result is Dev2ScheduledRestartResult.Accepted or Dev2ScheduledRestartResult.Unknown
                || !starting && result == Dev2ScheduledRestartResult.Unavailable)
            && clock.GetUtcNow() - report.UpdatedAtUtc <= Dev2RestartObservationWindow) return;

        (ScheduleOccurrenceStatus status, OperationStatus stepStatus, string? error) = result switch
        {
            Dev2ScheduledRestartResult.Stopped => (ScheduleOccurrenceStatus.Skipped, OperationStatus.Rejected, "StateConflict"),
            Dev2ScheduledRestartResult.Busy => (ScheduleOccurrenceStatus.Skipped, OperationStatus.Rejected, "ReservationConflict"),
            Dev2ScheduledRestartResult.Conflict => (ScheduleOccurrenceStatus.Failed, OperationStatus.Rejected, "StateConflict"),
            Dev2ScheduledRestartResult.Failed => (ScheduleOccurrenceStatus.Failed, OperationStatus.Failed, "Dev2RestartFailed"),
            Dev2ScheduledRestartResult.Succeeded => (ScheduleOccurrenceStatus.Succeeded, OperationStatus.Succeeded, null),
            Dev2ScheduledRestartResult.Unavailable when starting => (ScheduleOccurrenceStatus.Failed, OperationStatus.Rejected, "Dev2InteractiveUnavailable"),
            _ => (ScheduleOccurrenceStatus.Failed, OperationStatus.Failed, "RecoveryRequired")
        };
        store.SaveScheduleReport(report with { Status = status, ErrorCode = error,
            Steps = [step with { Status = stepStatus, ErrorCode = error }], UpdatedAtUtc = clock.GetUtcNow() });
    }

    private async Task ProcessAsync(ScheduleDefinition definition, ScheduleOccurrenceReport report, CancellationToken cancellationToken)
    {
        if (report.Status == ScheduleOccurrenceStatus.Pending && report.Fence is null &&
            report.AppliedInventoryRevision != store.GetState().AppliedInventoryRevision)
        {
            var existingHold = (await runner.GetSnapshotAsync(cancellationToken)).Holds.SingleOrDefault(h => h.ReservationId == report.ReservationId);
            if (existingHold is null)
            {
                store.SaveScheduleReport(report with { Status = ScheduleOccurrenceStatus.Skipped, ErrorCode = "StaleRevision", UpdatedAtUtc = clock.GetUtcNow() });
                return;
            }
            if (existingHold.OwnerWorkflowId != report.WorkflowId) throw new AgentFault(ErrorCode.RecoveryRequired);
            report = store.SaveScheduleReport(report with { Status = ScheduleOccurrenceStatus.Running,
                Fence = existingHold.Fence, ReservedResourceKeys = existingHold.ResourceKeys, UpdatedAtUtc = clock.GetUtcNow() });
        }
        if (report.Status == ScheduleOccurrenceStatus.Pending && clock.GetUtcNow() - report.ScheduledAtUtc > TimeSpan.FromSeconds(60))
        {
            store.SaveScheduleReport(report with { Status = ScheduleOccurrenceStatus.Skipped, ErrorCode = "DeadlineExpired", UpdatedAtUtc = clock.GetUtcNow() });
            return;
        }
        ResourceHold hold;
        try
        {
            hold = await runner.AcquireHoldAsync(new AcquireHoldRequest(report.ReservationId, report.WorkflowId,
                report.Fence.HasValue ? report.ReservedResourceKeys : ReservationKeys(definition), HoldMode.Exclusive), cancellationToken);
        }
        catch (AgentFault fault) when (fault.Code == ErrorCode.ReservationConflict && report.Fence is null)
        {
            store.SaveScheduleReport(report with { Status = ScheduleOccurrenceStatus.Skipped, ErrorCode = "ReservationConflict", UpdatedAtUtc = clock.GetUtcNow() });
            return;
        }
        catch (AgentFault fault) when (fault.Code == ErrorCode.ReservationConflict && report.Fence is not null)
        {
            var holds = (await runner.GetSnapshotAsync(cancellationToken)).Holds;
            if (holds.Any(h => h.ReservationId == report.ReservationId)) throw;
            var failed = report.Steps.FirstOrDefault(s => OperationValidation.IsTerminal(s.Status) && s.Status != OperationStatus.Succeeded);
            var allSteps = report.Steps.Length == definition.Template.Steps.Length && report.Steps.All(s => s.Status == OperationStatus.Succeeded);
            if (failed == null && !allSteps) throw new AgentFault(ErrorCode.RecoveryRequired);
            store.SaveScheduleReport(report with { Status = failed is null ? ScheduleOccurrenceStatus.Succeeded : ScheduleOccurrenceStatus.Failed,
                ErrorCode = failed?.ErrorCode, UpdatedAtUtc = clock.GetUtcNow() });
            return;
        }
        if (report.Fence is long expected && expected != hold.Fence) throw new AgentFault(ErrorCode.RecoveryRequired);
        report = store.SaveScheduleReport(report with
        {
            Status = ScheduleOccurrenceStatus.Running, Fence = hold.Fence, ReservedResourceKeys = hold.ResourceKeys,
            NextStepNotBeforeUtc = report.NextStepNotBeforeUtc ?? clock.GetUtcNow().AddSeconds(definition.Template.Steps[0].DelaySeconds),
            UpdatedAtUtc = clock.GetUtcNow()
        });
        for (var index = 0; index < definition.Template.Steps.Length; index++)
        {
            var step = definition.Template.Steps[index];
            if (report.NextStepNotBeforeUtc is DateTimeOffset notBefore && clock.GetUtcNow() < notBefore) return;
            var childId = ScheduleIdentity.Child(report.WorkflowId, step.StepKey, 1);
            var prior = report.Steps.SingleOrDefault(s => s.OperationId == childId);
            if (prior?.Status == OperationStatus.Succeeded) continue;
            if (prior?.Status is OperationStatus.Failed or OperationStatus.Rejected or OperationStatus.Expired or OperationStatus.Cancelled)
            {
                await FinishAsync(report, ScheduleOccurrenceStatus.Failed, prior.ErrorCode, hold, cancellationToken);
                return;
            }
            var runnerSnapshot = await runner.GetSnapshotAsync(cancellationToken);
            var runtime = runnerSnapshot.Servers.SingleOrDefault(s => s.ServerId == report.ServerId);
            if (runtime is null) { await FinishAsync(report, ScheduleOccurrenceStatus.Failed, "StateConflict", hold, cancellationToken); return; }
            if (prior is null && definition.Template.Steps.Length == 1 && step.Kind == OperationKind.Restart &&
                runtime.ProcessState == ProcessState.Stopped && runtime.CurrentSessionId is null)
            {
                await FinishAsync(report, ScheduleOccurrenceStatus.Skipped, "StateConflict", hold, cancellationToken);
                return;
            }
            var inventory = store.GetAppliedInventory();
            var server = inventory.Servers.SingleOrDefault(s => s.ServerId == report.ServerId);
            if (server is null || server.Revision != runtime.ConfigRevision)
            {
                await FinishAsync(report, ScheduleOccurrenceStatus.Failed, "StaleRevision", hold, cancellationToken); return;
            }
            var payload = step.Kind == OperationKind.CreateBackup
                ? ControlJson.Element(FileOperationValidation.Read<CreateBackupPayload>(step.Payload) with { BackupId = ScheduleIdentity.Uuid5(childId, "backup") })
                : step.Payload;
            var command = new OperationCommand
            {
                OperationId = childId, HostId = configuration.HostId, ServerId = report.ServerId, WorkflowId = report.WorkflowId,
                ReservationId = report.ReservationId, ReservationFence = hold.Fence, Kind = step.Kind, Payload = payload,
                ConfigRevision = server.Revision, ExpectedStateRevision = runtime.StateRevision, ExpectedServerSessionId = runtime.CurrentSessionId,
                StartBeforeUtc = clock.GetUtcNow().AddSeconds(60), ExecutionTimeoutSeconds = 3600
            };
            var json = ControlJson.Serialize(command);
            var hash = ControlProtocol.Hash(json);
            if (prior is null)
            {
                var added = new ScheduleStepReport(step.StepKey, 1, childId, OperationStatus.Accepted, null);
                store.RegisterScheduleChild(report.OperationId, added);
                report = store.SaveScheduleReport(report with { Steps = [.. report.Steps, added], NextStepNotBeforeUtc = null, UpdatedAtUtc = clock.GetUtcNow() });
            }
            ExecutionSnapshot result;
            try
            {
                if (store.GetOperation(childId) is null)
                    result = await operations.DispatchAsync(new DispatchOperationRequest(ControlProtocol.Version, localEpoch, childId, json, hash), localEpoch, cancellationToken);
                else result = await operations.QueryAsync(new AgentExecutionRequest(localEpoch, childId), localEpoch, cancellationToken);
            }
            catch (AgentFault fault) when (fault.Code is ErrorCode.StateConflict or ErrorCode.StaleRevision or ErrorCode.DeadlineExpired or ErrorCode.UnsupportedCapability or ErrorCode.ReservationConflict)
            {
                report = store.SaveScheduleReport(report with
                {
                    Steps = report.Steps.Select(s => s.OperationId == childId ? s with { Status = OperationStatus.Rejected, ErrorCode = fault.Code.ToString() } : s).ToArray(),
                    UpdatedAtUtc = clock.GetUtcNow()
                });
                await FinishAsync(report, ScheduleOccurrenceStatus.Failed, fault.Code.ToString(), hold, cancellationToken);
                return;
            }
            report = store.SaveScheduleReport(report with
            {
                Steps = report.Steps.Select(s => s.OperationId == childId ? s with { Status = result.Status, ErrorCode = result.ErrorCode } : s).ToArray(),
                UpdatedAtUtc = clock.GetUtcNow()
            });
            if (result.Status == OperationStatus.NeedsAttention)
            {
                store.SaveScheduleReport(report with { Status = ScheduleOccurrenceStatus.NeedsAttention, ErrorCode = result.ErrorCode, UpdatedAtUtc = clock.GetUtcNow() });
                return;
            }
            if (!result.IsTerminal) return;
            if (result.Status != OperationStatus.Succeeded)
            {
                await FinishAsync(report, ScheduleOccurrenceStatus.Failed, result.ErrorCode ?? result.Status.ToString(), hold, cancellationToken);
                return;
            }
            if (index + 1 < definition.Template.Steps.Length)
                report = store.SaveScheduleReport(report with { NextStepNotBeforeUtc = clock.GetUtcNow().AddSeconds(definition.Template.Steps[index + 1].DelaySeconds), UpdatedAtUtc = clock.GetUtcNow() });
        }
        await FinishAsync(report, ScheduleOccurrenceStatus.Succeeded, null, hold, cancellationToken);
    }

    private async Task FinishAsync(ScheduleOccurrenceReport report, ScheduleOccurrenceStatus status, string? error, ResourceHold hold, CancellationToken cancellationToken)
    {
        await runner.ReleaseHoldAsync(new ReleaseHoldRequest(hold.ReservationId, hold.OwnerWorkflowId, hold.Fence), cancellationToken);
        store.SaveScheduleReport(report with { Status = status, ErrorCode = error, UpdatedAtUtc = clock.GetUtcNow() });
    }

    private async Task ReconcileGeyserAttentionAsync(ScheduleDefinition definition, ScheduleOccurrenceReport report, CancellationToken cancellationToken)
    {
        var step = report.Steps.LastOrDefault(s => s.Status == OperationStatus.NeedsAttention);
        if (step is null || definition.Template.Steps.SingleOrDefault(s => s.StepKey == step.StepKey)?.Kind != OperationKind.UpdateGeyser)
            return;
        var result = await operations.QueryAsync(new AgentExecutionRequest(localEpoch, step.OperationId), localEpoch, cancellationToken);
        if (!result.IsTerminal) return;
        var inspected = await runner.InspectRecoveryAsync(report.ServerId, cancellationToken);
        if (inspected.RecoveryRequired || inspected.Runtime.ServerId != report.ServerId) return;
        var hold = (await runner.GetSnapshotAsync(cancellationToken)).Holds.SingleOrDefault(h => h.ReservationId == report.ReservationId);
        if (hold is null || hold.OwnerWorkflowId != report.WorkflowId || hold.Fence != report.Fence)
            throw new AgentFault(ErrorCode.RecoveryRequired);
        report = store.SaveScheduleReport(report with
        {
            Steps = report.Steps.Select(s => s.OperationId == step.OperationId ? s with { Status = result.Status, ErrorCode = result.ErrorCode } : s).ToArray(),
            UpdatedAtUtc = clock.GetUtcNow()
        });
        await FinishAsync(report, ScheduleOccurrenceStatus.Failed, result.ErrorCode ?? result.Status.ToString(), hold, cancellationToken);
    }

    private string[] ReservationKeys(ScheduleDefinition definition)
    {
        var keys = new HashSet<string>(StringComparer.Ordinal) { "server:" + definition.ServerId!.Value.ToString("D") };
        if (definition.Template.Steps.Any(s => s.Kind is OperationKind.CreateBackup or OperationKind.PruneBackups))
        {
            var inventory = store.GetAppliedInventory();
            foreach (var step in definition.Template.Steps.Where(s => s.Kind is OperationKind.CreateBackup or OperationKind.PruneBackups))
            {
                var profileId = step.Kind == OperationKind.CreateBackup
                    ? FileOperationValidation.Read<CreateBackupPayload>(step.Payload).BackupProfileId
                    : FileOperationValidation.Read<PruneBackupsPayload>(step.Payload).BackupProfileId;
                var profile = inventory.BackupProfiles.Select(p => ControlJson.Deserialize<BackupProfile>(p.GetRawText()))
                    .SingleOrDefault(p => p.BackupProfileId == profileId && p.ServerId == definition.ServerId) ?? throw new AgentFault(ErrorCode.StaleRevision);
                keys.Add($"directory:{configuration.HostId:D}:{profile.DestinationRootId:D}:control-backups/{definition.ServerId.Value:N}");
            }
        }
        return keys.Order(StringComparer.Ordinal).ToArray();
    }
}
