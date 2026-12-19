using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Inventory;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordControl.Web.Operations;

public sealed class ReservationService(ControlDbContext db, InventoryStore store, IAgentOperationTransport agents, IConfiguration config, TimeProvider clock)
{
    public bool Enabled => config.GetValue<bool>("Control:EnableProcessControl");
    private DateTimeOffset Now => clock.GetUtcNow();
    public static string ServerKey(Guid id) => $"server:{id:D}";
    public static string EnvironmentKey(Guid id) => $"environment:{id:D}";
    public static string DirectoryKey(Guid host, Guid root, string path) => $"directory:{host:D}:{root:D}:{path.Trim('/').Replace('\\', '/').ToLowerInvariant()}";

    public Task<GateLease> AcquireAsync(ReservationAcquireRequest request, CancellationToken token = default) =>
        AcquireAsync(request, reserveAllEnvironments: false, token);

    internal async Task<GateLease> AcquireAsync(ReservationAcquireRequest request, bool reserveAllEnvironments, CancellationToken token)
    {
        if (!Enabled) throw new InventoryFault(409, "UnsupportedCapability");
        if (request.WorkflowId == Guid.Empty || request.ResourceKeys == null || request.ResourceKeys.Length == 0 || request.ResourceKeys.Length > 128 || !Enum.IsDefined(request.Mode)) throw new InventoryFault(400, "InvalidInput");
        var resources = request.ResourceKeys.Select(x => x.Trim().ToLowerInvariant()).Order(StringComparer.Ordinal).ToArray();
        if (resources.Any(x => x.Length > 1024 || x.Length == 0) || resources.Distinct(StringComparer.Ordinal).Count() != resources.Length) throw new InventoryFault(400, "InvalidInput");
        if (request.AdapterId != null && request.AdapterId is not ("01" or "02" or "03" or "16" or "17")) throw new InventoryFault(400, "InvalidInput");
        if (request.RunReference is { Length: > 1024 } || request.RunReference?.Any(char.IsControl) == true || request.ServerConditions == null || request.ServerConditions.Any(x => x.ServerId == Guid.Empty || !Enum.IsDefined(x.RequiredState))) throw new InventoryFault(400, "InvalidInput");
        if (request.DevLifecycleServerId is Guid devId)
        {
            if (devId == Guid.Empty || request.Mode != HoldMode.Maintenance || request.AdapterId is not ("01" or "02" or "03") ||
                request.ServerConditions.Length == 0 || request.ServerConditions.Any(x => x.RequiredState != ProcessRequirement.Stopped) ||
                request.ServerConditions.Count(x => x.ServerId == devId) != 1 ||
                request.ServerConditions.Select(x => x.ServerId).Distinct().Count() != request.ServerConditions.Length)
                throw new InventoryFault(400, "InvalidInput");
        }
        var (lease, hostKeys) = await store.WriteAsync(async () =>
        {
            // Expand the current scope under the same writer lock that protects server settings and reservations.
            var expanded = await ExpandServerResourcesAsync(resources);
            if (request.DevLifecycleServerId is Guid lifecycleServerId &&
                ((await db.Servers.AsNoTracking().SingleOrDefaultAsync(x => x.ServerId == lifecycleServerId))?.RuntimeServerId != "Dev" ||
                 !expanded.Where(x => x.StartsWith("server:", StringComparison.Ordinal)).Order(StringComparer.Ordinal)
                     .SequenceEqual(request.ServerConditions.Select(x => ServerKey(x.ServerId)).Order(StringComparer.Ordinal), StringComparer.Ordinal)))
                throw new InventoryFault(400, "InvalidInput");
            var resolvedHosts = await ResolveHostsAsync(expanded);
            if (reserveAllEnvironments)
            {
                // A legacy pending edit may have replaced the running session's unversioned Environment.
                var environmentIds = await db.Environments.AsNoTracking().Select(x => x.EnvironmentId).ToArrayAsync(token);
                expanded = expanded.Union(environmentIds.Select(EnvironmentKey), StringComparer.Ordinal).Order(StringComparer.Ordinal).ToArray();
            }
            if (resolvedHosts.Count == 0 || request.ServerConditions.Any(x => !expanded.Contains(ServerKey(x.ServerId), StringComparer.Ordinal)))
                throw new InventoryFault(400, "InvalidInput");
            var existingWorkflow = await db.Workflows.FindAsync(request.WorkflowId);
            if (existingWorkflow != null)
            {
                if (existingWorkflow.RequestJson != ControlJson.Serialize(request) || existingWorkflow.Status is WorkflowStatus.Succeeded or WorkflowStatus.Failed or WorkflowStatus.Cancelled or WorkflowStatus.RecoveryRequired) throw new InventoryFault(409, "ReservationConflict");
                var existingLease = await GetAsync(request.WorkflowId);
                if (existingLease.Status is ReservationStatus.Released or ReservationStatus.RecoveryRequired || !existingLease.ResourceKeys.SequenceEqual(expanded, StringComparer.Ordinal)) throw new InventoryFault(409, "ReservationConflict");
                return (existingLease, resolvedHosts);
            }
            foreach (var hostId in resolvedHosts.Keys)
            {
                var host = await db.Hosts.AsNoTracking().SingleAsync(x => x.HostId == hostId);
                var capabilities = ControlJson.Deserialize<string[]>(host.CapabilitiesJson);
                if (!host.Enabled || host.RecoveryRequired || host.ConnectionState != HostConnectionState.Online || host.LastSeenAtUtc == null || Now - host.LastSeenAtUtc > TimeSpan.FromSeconds(30)) throw new InventoryFault(503, "HostOffline");
                if (!capabilities.Contains("P1.Operations") || !capabilities.Contains("P1.LegacyGate")) throw new InventoryFault(409, "UnsupportedCapability");
                await EnsureDirectoriesAreManagedAsync(host, resolvedHosts[hostId], token);
            }
            var rows = await db.Reservations.ToArrayAsync();
            foreach (var key in expanded)
                if (rows.Any(row => row.State != ReservationStatus.Released && Conflicts(key, row.ResourceKey))) throw new InventoryFault(409, "ReservationConflict");
            var reservationId = Guid.NewGuid();
            db.Workflows.Add(new ControlWorkflow { WorkflowId = request.WorkflowId, Kind = request.AdapterId == null ? "SingleOperation" : "Maintenance", Status = WorkflowStatus.Reserving, RequestJson = ControlJson.Serialize(request), ResourceKeysJson = ControlJson.Serialize(expanded), CreatedAtUtc = Now, UpdatedAtUtc = Now });
            db.ReservationLeases.Add(new ControlReservationLease { ReservationId = reservationId, WorkflowId = request.WorkflowId, ResourceKeysJson = ControlJson.Serialize(expanded), AdapterId = request.AdapterId, RunReference = request.RunReference, CreatedAtUtc = Now });
            foreach (var key in expanded)
            {
                var row = rows.SingleOrDefault(x => x.ResourceKey == key);
                if (row == null) { row = new ControlReservation { ResourceKey = key }; db.Reservations.Add(row); }
                row.ReservationId = reservationId; row.OwnerWorkflowId = request.WorkflowId; row.Mode = request.Mode; row.State = ReservationStatus.Preparing;
                row.HostId = resolvedHosts.SingleOrDefault(x => x.Value.Contains(key)).Key is var host && host != Guid.Empty ? host : null;
                row.Fence = checked(row.Fence + 1); row.CreatedAtUtc = Now; row.ReleasedAtUtc = null;
            }
            return (new GateLease { WorkflowId = request.WorkflowId, ReservationId = reservationId, ResourceKeys = expanded, Status = ReservationStatus.Preparing, AdapterId = request.AdapterId, RunReference = request.RunReference }, resolvedHosts);
        });
        if (lease.Status == ReservationStatus.Prepared) return lease;
        var fences = new List<HostReservationFence>();
        var prepareOutcomeUnknown = false;
        try
        {
            var beforeSnapshots = new Dictionary<Guid, RunnerSnapshot>();
            foreach (var hostId in hostKeys.Keys.Order())
            {
                var snapshot = await agents.SnapshotAsync(hostId, token);
                beforeSnapshots[hostId] = snapshot;
                await ValidateServerConditionsAsync(request.ServerConditions, hostId, snapshot, request.DevLifecycleServerId);
            }
            foreach (var (hostId, keys) in hostKeys.OrderBy(x => x.Key))
            {
                prepareOutcomeUnknown = true;
                var prepared = await agents.PrepareAsync(hostId, new AcquireHoldRequest(lease.ReservationId, request.WorkflowId, keys, request.Mode), token);
                prepareOutcomeUnknown = false;
                if (prepared.Hold.ReservationId != lease.ReservationId || prepared.Hold.OwnerWorkflowId != request.WorkflowId || prepared.Hold.Fence < 1 || !prepared.Hold.ResourceKeys.Order(StringComparer.Ordinal).SequenceEqual(keys.Order(StringComparer.Ordinal))) throw new InventoryFault(409, "RecoveryRequired");
                fences.Add(new HostReservationFence(hostId, prepared.Hold.Fence));
                await PersistFenceAsync(lease.ReservationId, hostId, prepared.Hold.Fence);
                await ValidateServerConditionsAsync(request.ServerConditions, hostId, prepared.Snapshot, request.DevLifecycleServerId);
                foreach (var condition in request.ServerConditions)
                {
                    var old = beforeSnapshots[hostId].Servers.SingleOrDefault(x => x.ServerId == condition.ServerId);
                    var current = prepared.Snapshot.Servers.SingleOrDefault(x => x.ServerId == condition.ServerId);
                    if (old != null && current != null && (current.StateRevision <= old.StateRevision || current.CurrentSessionId != old.CurrentSessionId || current.ProcessState != old.ProcessState || current.ConfigRevision != old.ConfigRevision)) throw new InventoryFault(409, "StateConflict");
                }
            }
            await store.WriteAsync(async () =>
            {
                var status = await ReadReservationStatusAsync(lease.ReservationId);
                if (status is not (ReservationStatus.Preparing or ReservationStatus.Prepared))
                    throw new InventoryFault(409, "RecoveryRequired");
                var workflow = await db.Workflows.SingleAsync(x => x.WorkflowId == request.WorkflowId);
                workflow.Status = WorkflowStatus.Running; workflow.UpdatedAtUtc = Now;
                var history = await db.ReservationLeases.SingleAsync(x => x.ReservationId == lease.ReservationId);
                history.Status = ReservationStatus.Prepared; history.PreparedOnce = true; history.FencesJson = ControlJson.Serialize(fences.ToArray());
                foreach (var fence in fences)
                    foreach (var row in await db.Reservations.Where(x => x.ReservationId == lease.ReservationId && x.HostId == fence.HostId).ToArrayAsync()) { row.Fence = fence.Fence; row.State = ReservationStatus.Prepared; }
                foreach (var row in await db.Reservations.Where(x => x.ReservationId == lease.ReservationId && x.HostId == null).ToArrayAsync()) row.State = ReservationStatus.Prepared;
                return true;
            });
            return lease with { Status = ReservationStatus.Prepared, Fences = fences.ToArray() };
        }
        catch
        {
            await ReconcilePreparationFailureAsync(lease.ReservationId, request.WorkflowId, hostKeys, prepareOutcomeUnknown);
            throw;
        }
    }

    private async Task PersistFenceAsync(Guid reservationId, Guid hostId, long fence) => await store.WriteAsync(async () =>
    {
        if (await ReadReservationStatusAsync(reservationId) == ReservationStatus.Released)
            throw new InventoryFault(409, "RecoveryRequired");
        var history = await db.ReservationLeases.SingleAsync(x => x.ReservationId == reservationId);
        var fences = ControlJson.Deserialize<HostReservationFence[]>(history.FencesJson).Where(x => x.HostId != hostId).Append(new HostReservationFence(hostId, fence)).OrderBy(x => x.HostId).ToArray();
        history.FencesJson = ControlJson.Serialize(fences);
        foreach (var row in await db.Reservations.Where(x => x.ReservationId == reservationId && x.HostId == hostId).ToArrayAsync()) row.Fence = fence;
        return true;
    });

    private async Task ReconcilePreparationFailureAsync(Guid reservationId, Guid workflowId, Dictionary<Guid, string[]> hostKeys, bool prepareOutcomeUnknown)
    {
        if (!await MarkRecoveryAsync(workflowId, reservationId)) return;
        try
        {
            var held = new List<HostReservationFence>();
            foreach (var (hostId, keys) in hostKeys.OrderBy(x => x.Key))
            {
                var snapshot = await agents.SnapshotAsync(hostId, CancellationToken.None);
                var matches = snapshot.Holds.Where(x => x.ReservationId == reservationId).ToArray();
                if (matches.Length > 1 || matches.Any(x => x.OwnerWorkflowId != workflowId || x.Fence < 1 || !x.ResourceKeys.Order(StringComparer.Ordinal).SequenceEqual(keys.Order(StringComparer.Ordinal)))) return;
                if (matches.Length == 1)
                {
                    var fence = new HostReservationFence(hostId, matches[0].Fence);
                    await PersistFenceAsync(reservationId, hostId, fence.Fence);
                    held.Add(fence);
                }
            }
            if (prepareOutcomeUnknown || await db.Operations.AnyAsync(x => x.ReservationId == reservationId)) return;
            foreach (var fence in held) await agents.ReleaseAsync(fence.HostId, new ReleaseHoldRequest(reservationId, workflowId, fence.Fence), CancellationToken.None);
            await CompleteInspectedAbortAsync(reservationId, workflowId);
        }
        catch { /* Unknown remote state retains RecoveryRequired and all central resources. */ }
    }

    private async Task CompleteInspectedAbortAsync(Guid reservationId, Guid workflowId, bool requireEmptySingleOperation = false) => await store.WriteAsync(async () =>
    {
        var status = await ReadReservationStatusAsync(reservationId);
        if (status == ReservationStatus.Released) return true;
        var history = await db.ReservationLeases.SingleAsync(x => x.ReservationId == reservationId);
        if (requireEmptySingleOperation)
        {
            if (status != ReservationStatus.RecoveryRequired ||
                await db.Operations.AnyAsync(x => x.WorkflowId == workflowId || x.ReservationId == reservationId))
                throw new InventoryFault(409, "RecoveryRequired");
        }
        foreach (var row in await db.Reservations.Where(x => x.ReservationId == reservationId).ToArrayAsync()) { row.State = ReservationStatus.Released; row.ReleasedAtUtc = Now; }
        history.Status = ReservationStatus.Released; history.ReleasedAtUtc = Now;
        var workflow = await db.Workflows.SingleAsync(x => x.WorkflowId == workflowId);
        workflow.Status = WorkflowStatus.Failed; workflow.RecoveryRequired = false; workflow.UpdatedAtUtc = Now;
        return true;
    });

    public async Task<GateLease> GetAsync(Guid workflowId)
    {
        var history = await db.ReservationLeases.AsNoTracking().SingleOrDefaultAsync(x => x.WorkflowId == workflowId) ?? throw new InventoryFault(404, "NotFound");
        return Lease(history);
    }

    public async Task<GateLease> GetByReservationAsync(Guid reservationId)
    {
        var history = await db.ReservationLeases.AsNoTracking().SingleOrDefaultAsync(x => x.ReservationId == reservationId) ?? throw new InventoryFault(404, "NotFound");
        return Lease(history);
    }

    public async Task<Guid> GetDevLifecycleServerIdAsync(Guid reservationId, GateDevScopeRequest scope, bool allowRecovery = false)
    {
        var lease = await GetByReservationAsync(reservationId);
        if (scope.WorkflowId == Guid.Empty || scope.ExpectedFences is null ||
            lease.WorkflowId != scope.WorkflowId || lease.ReservationId != reservationId ||
            (lease.RunReference ?? "") != scope.RunReference ||
            lease.Fences.Length != scope.ExpectedFences.Length || lease.Fences.Any(x => !scope.ExpectedFences.Contains(x)) ||
            (lease.Status != ReservationStatus.Prepared && !(allowRecovery && lease.Status == ReservationStatus.RecoveryRequired)))
            throw new InventoryFault(409, "ReservationConflict");
        var workflow = await db.Workflows.AsNoTracking().SingleAsync(x => x.WorkflowId == scope.WorkflowId);
        var original = ControlJson.Deserialize<ReservationAcquireRequest>(workflow.RequestJson);
        if (workflow.Kind != "Maintenance" || lease.AdapterId is not ("01" or "02" or "03") ||
            original.DevLifecycleServerId is not Guid devId || devId == Guid.Empty ||
            !lease.ResourceKeys.Contains(ServerKey(devId))) throw new InventoryFault(409, "ReservationConflict");
        var server = await db.Servers.AsNoTracking().SingleOrDefaultAsync(x => x.ServerId == devId);
        if (server?.RuntimeServerId != "Dev") throw new InventoryFault(409, "ReservationConflict");
        return devId;
    }

    private static GateLease Lease(ControlReservationLease history) => new()
    {
        WorkflowId = history.WorkflowId, ReservationId = history.ReservationId,
        ResourceKeys = ControlJson.Deserialize<string[]>(history.ResourceKeysJson),
        Fences = ControlJson.Deserialize<HostReservationFence[]>(history.FencesJson),
        Status = history.Status, AdapterId = history.AdapterId, RunReference = history.RunReference
    };

    public async Task ValidateAsync(Guid reservationId, GateValidateRequest request, CancellationToken token = default)
    {
        var lease = await GetByReservationAsync(reservationId);
        RequireLease(lease, request.WorkflowId, request.ExpectedFences, request.RunReference);
        var workflow = await db.Workflows.AsNoTracking().SingleAsync(x => x.WorkflowId == request.WorkflowId);
        var history = await db.ReservationLeases.AsNoTracking().SingleAsync(x => x.ReservationId == reservationId);
        var original = ControlJson.Deserialize<ReservationAcquireRequest>(workflow.RequestJson);
        if (request.StepKey is not ("Resume" or "StopForDeploy" or "Deploy" or "Restore" or "Seed" or "WaitForStartup" or "Publish" or "Preview" or "Commit")) throw new InventoryFault(400, "InvalidInput");
        var expectedHostKeys = await ResolveHostsAsync(lease.ResourceKeys);
        var snapshots = new Dictionary<Guid, RunnerSnapshot>();
        foreach (var fence in lease.Fences)
        {
            var snapshot = await agents.SnapshotAsync(fence.HostId, token);
            if (!expectedHostKeys.TryGetValue(fence.HostId, out var hostKeys) || !snapshot.Holds.Any(x => x.ReservationId == reservationId && x.OwnerWorkflowId == request.WorkflowId && x.Fence == fence.Fence && x.ResourceKeys.Order(StringComparer.Ordinal).SequenceEqual(hostKeys.Order(StringComparer.Ordinal)))) throw new InventoryFault(409, "RecoveryRequired");
            snapshots[fence.HostId] = snapshot;
        }
        if (request.StepKey == "Resume") return;
        var lifecycle = original.DevLifecycleServerId is not null;
        if (request.StepKey == "StopForDeploy" && (!lifecycle || history.LastStepKey is not (null or "StopForDeploy"))) throw new InventoryFault(409, "ReservationConflict");
        if (lifecycle && request.StepKey is ("Deploy" or "Restore" or "Seed") && history.LastStepKey is not ("StopForDeploy" or "Deploy" or "Restore" or "Seed")) throw new InventoryFault(409, "ReservationConflict");
        if (lifecycle && request.StepKey == "WaitForStartup" && history.LastStepKey is not ("Deploy" or "Restore" or "Seed" or "WaitForStartup")) throw new InventoryFault(409, "ReservationConflict");
        if (request.StepKey == "WaitForStartup" && (lease.AdapterId is not ("01" or "02" or "03" or "16") || (!lifecycle && lease.AdapterId == "02") || history.LastStepKey == "Publish")) throw new InventoryFault(409, "ReservationConflict");
        if (request.StepKey == "Publish" && (lease.AdapterId is ("01" or "03" or "16") || lifecycle && lease.AdapterId == "02") &&
            (history.LastStepKey is not ("WaitForStartup" or "Publish") || workflow.Status is not (WorkflowStatus.WaitingForStartup or WorkflowStatus.Running))) throw new InventoryFault(409, "StateConflict");
        foreach (var condition in original.ServerConditions)
        {
            var server = await db.Servers.AsNoTracking().SingleOrDefaultAsync(x => x.ServerId == condition.ServerId) ?? throw new InventoryFault(404, "NotFound");
            var snapshot = snapshots[server.HostId];
            var actual = snapshot.Servers.SingleOrDefault(x => x.ServerId == condition.ServerId) ?? throw new InventoryFault(409, "StateConflict");
            if (lifecycle)
            {
                var dev = condition.ServerId == original.DevLifecycleServerId;
                var allowed = dev && request.StepKey is ("StopForDeploy" or "WaitForStartup")
                    ? actual.ProcessState is ProcessState.Stopped or ProcessState.Running
                    : actual.ProcessState == (dev && request.StepKey == "Publish" ? ProcessState.Running : ProcessState.Stopped);
                if (!allowed || actual.ConfigRevision != server.AppliedRevision || server.AppliedRevision != server.DesiredRevision ||
                    (actual.ProcessState == ProcessState.Running && actual.CurrentSessionId is null) ||
                    (actual.ProcessState == ProcessState.Stopped && actual.CurrentSessionId is not null)) throw new InventoryFault(409, "StateConflict");
            }
            else
            {
                if (request.StepKey == "WaitForStartup" && actual.ProcessState is not (ProcessState.Stopped or ProcessState.Running)) throw new InventoryFault(409, "StateConflict");
                var required = request.StepKey == "Publish" ? ProcessRequirement.Running : condition.RequiredState;
                if (request.StepKey != "WaitForStartup" && actual.ProcessState != (required == ProcessRequirement.Running ? ProcessState.Running : ProcessState.Stopped)) throw new InventoryFault(409, "StateConflict");
            }
            if (!snapshot.Holds.Any(x => x.ReservationId == reservationId && x.OwnerWorkflowId == request.WorkflowId && lease.Fences.Any(f => f.HostId == server.HostId && f.Fence == x.Fence))) throw new InventoryFault(409, "RecoveryRequired");
        }
        if ((request.StepKey is ("WaitForStartup" or "Publish") && (lease.AdapterId is ("01" or "03" or "16") || lifecycle && lease.AdapterId == "02")) ||
            (lifecycle && request.StepKey is ("StopForDeploy" or "Deploy" or "Restore" or "Seed")))
            await store.WriteAsync(async () =>
            {
                var state = await db.Workflows.SingleAsync(x => x.WorkflowId == request.WorkflowId);
                state.Status = request.StepKey == "WaitForStartup" ? WorkflowStatus.WaitingForStartup : WorkflowStatus.Running;
                state.UpdatedAtUtc = Now;
                (await db.ReservationLeases.SingleAsync(x => x.ReservationId == reservationId)).LastStepKey = request.StepKey;
                return true;
            });
    }

    public Task ReleaseAsync(Guid reservationId, GateReleaseRequest request, CancellationToken token = default) =>
        ReleaseCoreAsync(reservationId, request, inspected: false, token);

    private async Task ReleaseCoreAsync(Guid reservationId, GateReleaseRequest request, bool inspected, CancellationToken token)
    {
        var lease = await store.WriteAsync(async () =>
        {
            var history = await db.ReservationLeases.AsNoTracking().SingleOrDefaultAsync(x => x.ReservationId == reservationId)
                ?? throw new InventoryFault(404, "NotFound");
            var current = Lease(history);
            var sameLease = current.WorkflowId == request.WorkflowId && (current.RunReference ?? "") == request.RunReference &&
                request.ExpectedFences != null && current.Fences.Length == request.ExpectedFences.Length && current.Fences.All(request.ExpectedFences.Contains);
            var beginInspectedRelease = inspected && current.Status == ReservationStatus.RecoveryRequired && history.ReleaseOutcome == null;
            if (inspected)
            {
                if (!sameLease || current.Status is not (ReservationStatus.RecoveryRequired or ReservationStatus.Releasing or ReservationStatus.Released))
                    throw new InventoryFault(409, "ReservationConflict");
                if (!await db.Workflows.AnyAsync(x => x.WorkflowId == request.WorkflowId && x.Kind == "SingleOperation", token))
                    throw new InventoryFault(409, "UnsupportedCapability");
            }
            if (!beginInspectedRelease && current.Status is (ReservationStatus.Released or ReservationStatus.Releasing or ReservationStatus.RecoveryRequired))
            {
                if (!sameLease || history.ReleaseOutcome != request.Outcome) throw new InventoryFault(409, "ReservationConflict");
                if (current.Status == ReservationStatus.Released) return current;
            }
            else if (!beginInspectedRelease) RequireLease(current, request.WorkflowId, request.ExpectedFences!, request.RunReference);
            var pending = await db.Operations.AsNoTracking().Where(x => x.ReservationId == reservationId).ToArrayAsync();
            if (pending.Any(x => !OperationValidation.IsTerminal(x.Status)) ||
                (inspected && (pending.Length == 0 || pending.Any(x => x.WorkflowId != request.WorkflowId))))
                throw new InventoryFault(409, "RecoveryRequired");
            if (current.Status == ReservationStatus.Prepared || beginInspectedRelease)
            {
                var row = await db.ReservationLeases.SingleAsync(x => x.ReservationId == reservationId);
                row.ReleaseOutcome = request.Outcome; row.Status = ReservationStatus.Releasing;
                foreach (var reservation in await db.Reservations.Where(x => x.ReservationId == reservationId).ToArrayAsync()) reservation.State = ReservationStatus.Releasing;
            }
            return current;
        });
        if (lease.Status == ReservationStatus.Released) return;
        try
        {
            foreach (var fence in lease.Fences.OrderBy(x => x.HostId)) await agents.ReleaseAsync(fence.HostId, new ReleaseHoldRequest(reservationId, request.WorkflowId, fence.Fence), token);
            await store.WriteAsync(async () =>
            {
                if (await ReadReservationStatusAsync(reservationId) == ReservationStatus.Released) return true;
                foreach (var row in await db.Reservations.Where(x => x.ReservationId == reservationId).ToArrayAsync()) { row.State = ReservationStatus.Released; row.ReleasedAtUtc = Now; }
                var history = await db.ReservationLeases.SingleAsync(x => x.ReservationId == reservationId);
                history.Status = ReservationStatus.Released; history.ReleasedAtUtc = Now;
                var workflow = await db.Workflows.SingleAsync(x => x.WorkflowId == request.WorkflowId);
                workflow.Status = request.Outcome == GateOutcome.Succeeded ? WorkflowStatus.Succeeded : WorkflowStatus.Failed;
                workflow.RecoveryRequired = false; workflow.UpdatedAtUtc = Now;
                return true;
            });
        }
        catch { await MarkRecoveryAsync(request.WorkflowId, reservationId); throw; }
    }

    public Task ReleaseInspectedAsync(Guid reservationId, Guid workflowId, HostReservationFence[] fences, GateOutcome outcome, CancellationToken token = default) =>
        ReleaseCoreAsync(reservationId, new GateReleaseRequest(workflowId, fences, outcome, ""), inspected: true, token);

    public async Task ReleaseMaintenanceAfterInspectionAsync(Guid workflowId, CancellationToken token = default)
    {
        var lease = await GetAsync(workflowId);
        var history = await db.ReservationLeases.AsNoTracking().SingleAsync(x => x.ReservationId == lease.ReservationId, token);
        var workflow = await db.Workflows.AsNoTracking().SingleAsync(x => x.WorkflowId == workflowId, token);
        var childOperations = await db.Operations.AsNoTracking().Where(x => x.ReservationId == lease.ReservationId).ToArrayAsync(token);
        if (workflow.Kind != "Maintenance"
            || lease.Status is not (ReservationStatus.Prepared or ReservationStatus.Releasing or ReservationStatus.RecoveryRequired)
            || childOperations.Any(x => !OperationValidation.IsTerminal(x.Status)))
            throw new InventoryFault(409, "StateConflict");

        if (lease.Status == ReservationStatus.RecoveryRequired)
        {
            var hostKeys = await ResolveHostsAsync(lease.ResourceKeys);
            var original = ControlJson.Deserialize<ReservationAcquireRequest>(workflow.RequestJson);
            var held = new List<HostReservationFence>();
            foreach (var (hostId, keys) in hostKeys.OrderBy(x => x.Key))
            {
                var snapshot = await agents.SnapshotAsync(hostId, token);
                var matches = snapshot.Holds.Where(x => x.ReservationId == lease.ReservationId).ToArray();
                if (matches.Length > 1 || matches.Any(x => x.OwnerWorkflowId != workflowId || x.Fence < 1 || !x.ResourceKeys.Order(StringComparer.Ordinal).SequenceEqual(keys.Order(StringComparer.Ordinal))))
                    throw new InventoryFault(409, "RecoveryRequired");
                if (matches.Length == 1)
                {
                    await PersistFenceAsync(lease.ReservationId, hostId, matches[0].Fence);
                    held.Add(new HostReservationFence(hostId, matches[0].Fence));
                }
            }
            foreach (var (hostId, keys) in hostKeys.OrderBy(x => x.Key))
                await ReleasePreparationHoldAsync(lease, hostId, keys, original.Mode, held.SingleOrDefault(x => x.HostId == hostId), token);
            await CompleteInspectedAbortAsync(lease.ReservationId, workflowId);
            return;
        }

        var outcome = history.ReleaseOutcome ?? GateOutcome.Failed;
        await ReleaseAsync(lease.ReservationId, new GateReleaseRequest(workflowId, lease.Fences, outcome, lease.RunReference ?? ""), token);
    }

    public async Task RetryReleasingSingleOperationAsync(Guid workflowId, CancellationToken token = default)
    {
        var lease = await GetAsync(workflowId);
        var history = await db.ReservationLeases.AsNoTracking().SingleAsync(x => x.ReservationId == lease.ReservationId, token);
        var workflow = await db.Workflows.AsNoTracking().SingleAsync(x => x.WorkflowId == workflowId, token);
        var childOperations = await db.Operations.AsNoTracking().Where(x => x.ReservationId == lease.ReservationId).ToArrayAsync(token);
        if (workflow.Kind != "SingleOperation"
            || lease.Status != ReservationStatus.Releasing
            || childOperations.Any(x => !OperationValidation.IsTerminal(x.Status)))
            throw new InventoryFault(409, "StateConflict");
        var outcome = history.ReleaseOutcome ?? GateOutcome.Failed;
        await ReleaseAsync(lease.ReservationId, new GateReleaseRequest(workflowId, lease.Fences, outcome, lease.RunReference ?? ""), token);
    }

    public async Task RecoverMaintenancePreparationAsync(Guid workflowId, WorkflowRecoveryAction action, CancellationToken token = default)
    {
        if (action is not (WorkflowRecoveryAction.Resume or WorkflowRecoveryAction.AbortAfterInspection)) throw new InventoryFault(409, "UnsupportedCapability");
        var lease = await GetAsync(workflowId);
        var history = await db.ReservationLeases.AsNoTracking().SingleAsync(x => x.ReservationId == lease.ReservationId);
        var workflow = await db.Workflows.AsNoTracking().SingleAsync(x => x.WorkflowId == workflowId);
        if (workflow.Kind != "Maintenance" || history.PreparedOnce || lease.Status != ReservationStatus.RecoveryRequired || await db.Operations.AnyAsync(x => x.ReservationId == lease.ReservationId)) throw new InventoryFault(409, "RecoveryRequired");
        var original = ControlJson.Deserialize<ReservationAcquireRequest>(workflow.RequestJson);
        var hostKeys = await ResolveHostsAsync(lease.ResourceKeys);
        var held = new List<HostReservationFence>();
        var beforeSnapshots = new Dictionary<Guid, RunnerSnapshot>();
        foreach (var (hostId, keys) in hostKeys.OrderBy(x => x.Key))
        {
            var snapshot = await agents.SnapshotAsync(hostId, token);
            beforeSnapshots[hostId] = snapshot;
            var matches = snapshot.Holds.Where(x => x.ReservationId == lease.ReservationId).ToArray();
            if (matches.Length > 1 || matches.Any(x => x.OwnerWorkflowId != workflowId || x.Fence < 1 || !x.ResourceKeys.Order(StringComparer.Ordinal).SequenceEqual(keys.Order(StringComparer.Ordinal)))) throw new InventoryFault(409, "RecoveryRequired");
            if (matches.Length == 1)
            {
                await PersistFenceAsync(lease.ReservationId, hostId, matches[0].Fence);
                held.Add(new HostReservationFence(hostId, matches[0].Fence));
            }
            if (action == WorkflowRecoveryAction.Resume) await ValidateServerConditionsAsync(original.ServerConditions, hostId, snapshot, original.DevLifecycleServerId);
        }
        if (action == WorkflowRecoveryAction.AbortAfterInspection)
        {
            foreach (var (hostId, keys) in hostKeys.OrderBy(x => x.Key))
                await ReleasePreparationHoldAsync(lease, hostId, keys, original.Mode, held.SingleOrDefault(x => x.HostId == hostId), token);
            await CompleteInspectedAbortAsync(lease.ReservationId, workflowId);
            return;
        }
        foreach (var (hostId, keys) in hostKeys.OrderBy(x => x.Key))
        {
            if (held.Any(x => x.HostId == hostId)) continue;
            var prepared = await agents.PrepareAsync(hostId, new AcquireHoldRequest(lease.ReservationId, workflowId, keys, original.Mode), token);
            if (prepared.Hold.ReservationId != lease.ReservationId || prepared.Hold.OwnerWorkflowId != workflowId || prepared.Hold.Fence < 1 || !prepared.Hold.ResourceKeys.Order(StringComparer.Ordinal).SequenceEqual(keys.Order(StringComparer.Ordinal))) throw new InventoryFault(409, "RecoveryRequired");
            await PersistFenceAsync(lease.ReservationId, hostId, prepared.Hold.Fence);
            await ValidateServerConditionsAsync(original.ServerConditions, hostId, prepared.Snapshot, original.DevLifecycleServerId);
            foreach (var key in keys.Where(x => x.StartsWith("server:", StringComparison.Ordinal)))
            {
                var serverId = Guid.Parse(key[7..]);
                var old = beforeSnapshots[hostId].Servers.SingleOrDefault(x => x.ServerId == serverId);
                var current = prepared.Snapshot.Servers.SingleOrDefault(x => x.ServerId == serverId);
                if (old == null || current == null || current.StateRevision <= old.StateRevision || current.CurrentSessionId != old.CurrentSessionId || current.ProcessState != old.ProcessState || current.ConfigRevision != old.ConfigRevision) throw new InventoryFault(409, "StateConflict");
            }
            held.Add(new HostReservationFence(hostId, prepared.Hold.Fence));
        }
        await store.WriteAsync(async () =>
        {
            var current = await db.ReservationLeases.SingleAsync(x => x.ReservationId == lease.ReservationId);
            current.Status = ReservationStatus.Prepared; current.PreparedOnce = true;
            foreach (var row in await db.Reservations.Where(x => x.ReservationId == lease.ReservationId).ToArrayAsync()) row.State = ReservationStatus.Prepared;
            var state = await db.Workflows.SingleAsync(x => x.WorkflowId == workflowId);
            state.Status = WorkflowStatus.Running; state.RecoveryRequired = false; state.UpdatedAtUtc = Now;
            return true;
        });
    }

    internal async Task AbortSingleOperationPreparationAsync(Guid workflowId, CancellationToken token)
    {
        var lease = await GetAsync(workflowId);
        var workflow = await db.Workflows.AsNoTracking().SingleAsync(x => x.WorkflowId == workflowId, token);
        if (workflow.Kind != "SingleOperation" || workflow.Status != WorkflowStatus.RecoveryRequired ||
            lease.Status != ReservationStatus.RecoveryRequired || lease.AdapterId is not null ||
            await db.Operations.AnyAsync(x => x.WorkflowId == workflowId || x.ReservationId == lease.ReservationId, token))
            throw new InventoryFault(409, "RecoveryRequired");

        var original = ControlJson.Deserialize<ReservationAcquireRequest>(workflow.RequestJson);
        var serverKeys = lease.ResourceKeys.Where(x => x.StartsWith("server:", StringComparison.Ordinal)).ToArray();
        var hostKeys = await ResolveHostsAsync(lease.ResourceKeys);
        if (original.WorkflowId != workflowId || original.Mode != HoldMode.Exclusive || original.RunReference is not null ||
            serverKeys.Length != 1 || hostKeys.Count != 1 ||
            !Guid.TryParse(serverKeys[0].AsSpan(7), out var serverId))
            throw new InventoryFault(409, "RecoveryRequired");
        var (hostId, keys) = hostKeys.Single();
        if (lease.Fences.Length > 1 || lease.Fences.Any(x => x.HostId != hostId || x.Fence < 1))
            throw new InventoryFault(409, "RecoveryRequired");

        var snapshot = await agents.SnapshotAsync(hostId, token);
        var matchingHolds = snapshot.Holds.Where(x => x.ReservationId == lease.ReservationId).ToArray();
        if (matchingHolds.Length > 1) throw new InventoryFault(409, "RecoveryRequired");
        var hold = matchingHolds.SingleOrDefault();
        HostReservationFence? observed = null;
        if (hold is not null)
        {
            if (hold.OwnerWorkflowId != workflowId || hold.Mode != original.Mode || hold.Fence < 1 ||
                !hold.ResourceKeys.Order(StringComparer.Ordinal).SequenceEqual(keys.Order(StringComparer.Ordinal)) ||
                lease.Fences.Any(x => x.Fence != hold.Fence))
                throw new InventoryFault(409, "RecoveryRequired");
            observed = new HostReservationFence(hostId, hold.Fence);
        }
        RequireSafeRecoveryInspection(serverId, await agents.InspectRecoveryAsync(hostId, serverId, token));
        if (observed is not null && lease.Fences.Length == 0)
            await PersistFenceAsync(lease.ReservationId, hostId, observed.Fence);
        await ReleasePreparationHoldAsync(lease, hostId, keys, original.Mode, observed, token);
        await CompleteInspectedAbortAsync(lease.ReservationId, workflowId, requireEmptySingleOperation: true);
    }

    internal static void RequireSafeRecoveryInspection(Guid serverId, RecoveryInspection inspected)
    {
        if (inspected.Runtime.ServerId != serverId || inspected.RecoveryRequired ||
            (inspected.ProcessAlive && (!inspected.IdentityMatches || inspected.Runtime.ProcessState != ProcessState.Running || inspected.Runtime.CurrentSessionId != inspected.Session?.ServerSessionId)) ||
            (!inspected.ProcessAlive && (inspected.Runtime.ProcessState != ProcessState.Stopped || inspected.Runtime.CurrentSessionId != null)))
            throw new InventoryFault(409, "RecoveryRequired");
    }

    private async Task ReleasePreparationHoldAsync(GateLease lease, Guid hostId, string[] keys, HoldMode mode, HostReservationFence? observed, CancellationToken token)
    {
        var fence = observed ?? lease.Fences.SingleOrDefault(x => x.HostId == hostId);
        if (fence == null)
        {
            // Force a hold/release tombstone even when a delayed Prepare has
            // not reached the Runner yet. The Agent serializes both calls.
            var prepared = await agents.PrepareAsync(hostId, new AcquireHoldRequest(lease.ReservationId, lease.WorkflowId, keys, mode), token);
            if (prepared.Hold.ReservationId != lease.ReservationId || prepared.Hold.OwnerWorkflowId != lease.WorkflowId ||
                prepared.Hold.Mode != mode || prepared.Hold.Fence < 1 ||
                !prepared.Hold.ResourceKeys.Order(StringComparer.Ordinal).SequenceEqual(keys.Order(StringComparer.Ordinal)))
                throw new InventoryFault(409, "RecoveryRequired");
            fence = new HostReservationFence(hostId, prepared.Hold.Fence);
            await PersistFenceAsync(lease.ReservationId, hostId, fence.Fence);
        }
        await agents.ReleaseAsync(hostId, new ReleaseHoldRequest(lease.ReservationId, lease.WorkflowId, fence.Fence), token);
    }

    private Task<ReservationStatus> ReadReservationStatusAsync(Guid reservationId) =>
        db.ReservationLeases.Where(x => x.ReservationId == reservationId).Select(x => x.Status).SingleAsync();

    public async Task<bool> MarkRecoveryAsync(Guid workflowId, Guid reservationId) => await store.WriteAsync(async () =>
    {
        if (await ReadReservationStatusAsync(reservationId) == ReservationStatus.Released) return false;
        var workflow = await db.Workflows.SingleAsync(x => x.WorkflowId == workflowId);
        workflow.Status = WorkflowStatus.RecoveryRequired; workflow.RecoveryRequired = true; workflow.UpdatedAtUtc = Now;
        foreach (var row in await db.Reservations.Where(x => x.ReservationId == reservationId).ToArrayAsync()) row.State = ReservationStatus.RecoveryRequired;
        (await db.ReservationLeases.SingleAsync(x => x.ReservationId == reservationId)).Status = ReservationStatus.RecoveryRequired;
        return true;
    });

    private static void RequireLease(GateLease lease, Guid workflowId, HostReservationFence[] fences, string runReference)
    {
        if (lease.Status != ReservationStatus.Prepared || lease.WorkflowId != workflowId || (lease.RunReference ?? "") != runReference || fences == null || lease.Fences.Length != fences.Length || lease.Fences.Any(f => !fences.Contains(f))) throw new InventoryFault(409, "ReservationConflict");
    }

    private async Task<Dictionary<Guid, string[]>> ResolveHostsAsync(string[] keys)
    {
        var hostKeys = new Dictionary<Guid, List<string>>();
        foreach (var key in keys)
        {
            if (key.StartsWith("environment:", StringComparison.Ordinal))
            {
                if (!Guid.TryParse(key[12..], out var id) || !await db.Environments.AnyAsync(x => x.EnvironmentId == id)) throw new InventoryFault(400, "InvalidInput");
            }
            else if (key.StartsWith("server:", StringComparison.Ordinal))
            {
                if (!Guid.TryParse(key[7..], out var id)) throw new InventoryFault(400, "InvalidInput");
                var server = await db.Servers.AsNoTracking().SingleOrDefaultAsync(x => x.ServerId == id) ?? throw new InventoryFault(404, "NotFound");
                if (!hostKeys.TryGetValue(server.HostId, out var list)) hostKeys[server.HostId] = list = [];
                list.Add(key);
            }
            else if (key.StartsWith("directory:", StringComparison.Ordinal))
            {
                var parts = key.Split(':', 4);
                if (parts.Length != 4 || !Guid.TryParse(parts[1], out var host) || !Guid.TryParse(parts[2], out _) || !ControlProtocol.IsRelativePath(parts[3])) throw new InventoryFault(400, "InvalidInput");
                if (!await db.Hosts.AnyAsync(x => x.HostId == host)) throw new InventoryFault(404, "NotFound");
                if (!hostKeys.TryGetValue(host, out var list)) hostKeys[host] = list = [];
                list.Add(key);
            }
            else throw new InventoryFault(400, "InvalidInput");
        }
        return hostKeys.ToDictionary(x => x.Key, x => x.Value.ToArray());
    }

    private async Task<string[]> ExpandServerResourcesAsync(string[] keys)
    {
        var expanded = new HashSet<string>(keys, StringComparer.Ordinal);
        foreach (var key in keys.Where(x => x.StartsWith("server:", StringComparison.Ordinal)))
        {
            if (!Guid.TryParse(key[7..], out var id)) throw new InventoryFault(400, "InvalidInput");
            var server = await db.Servers.AsNoTracking().SingleOrDefaultAsync(x => x.ServerId == id) ?? throw new InventoryFault(404, "NotFound");
            var config = ControlJson.Deserialize<ServerConfig>(server.DesiredConfigJson);
            if (config.ObserveOnly) throw new InventoryFault(409, "UnsupportedCapability");
            expanded.Add(DirectoryKey(server.HostId, config.ManagedRootId, config.ServerDirectory));
            if (server.EnvironmentId.HasValue) expanded.Add(EnvironmentKey(server.EnvironmentId.Value));
        }
        return expanded.Order(StringComparer.Ordinal).ToArray();
    }

    private async Task EnsureDirectoriesAreManagedAsync(InventoryHost host, string[] keys, CancellationToken token)
    {
        if (!keys.Any(key => key.StartsWith("directory:", StringComparison.Ordinal))) return;

        var configurations = await db.Servers.AsNoTracking().Where(server => server.HostId == host.HostId)
            .Select(server => server.DesiredConfigJson).ToArrayAsync(token);
        foreach (var json in configurations.Where(json => json.Length != 0))
        {
            var config = ControlJson.Deserialize<ServerConfig>(json);
            if (config.ObserveOnly && ConflictsWithServerDirectory(host, config, keys))
                throw new InventoryFault(409, "UnsupportedCapability");
        }
    }

    internal static bool ConflictsWithServerDirectory(InventoryHost host, ServerConfig config, string[] keys)
    {
        var directory = DirectoryKey(host.HostId, config.ManagedRootId, config.ServerDirectory);
        var prefix = $"directory:{host.HostId:D}:";
        var localKeys = keys.Where(key => key.StartsWith(prefix, StringComparison.Ordinal)).ToArray();
        if (localKeys.Any(key => Conflicts(key, directory))) return true;
        if (localKeys.Length == 0) return false;

        var roots = ControlJson.Deserialize<HostResources>(host.ResourcesJson).Roots;
        var serverPath = PhysicalDirectory(config.ManagedRootId, config.ServerDirectory);
        if (serverPath is null) return false;

        foreach (var key in localKeys)
        {
            var parts = key.Split(':', 4);
            if (parts.Length != 4 || !Guid.TryParse(parts[2], out var rootId)) continue;
            var path = PhysicalDirectory(rootId, parts[3]);
            if (path is not null && (path.Equals(serverPath, StringComparison.OrdinalIgnoreCase)
                || path.StartsWith(serverPath + "/", StringComparison.OrdinalIgnoreCase)
                || serverPath.StartsWith(path + "/", StringComparison.OrdinalIgnoreCase)))
                return true;
        }
        return false;

        string? PhysicalDirectory(Guid rootId, string relativePath)
        {
            var root = roots.SingleOrDefault(item => item.Id == rootId)?.Path;
            if (string.IsNullOrEmpty(root)) return null;
            var path = Path.IsPathFullyQualified(root) ? Path.GetFullPath(root) : root;
            return path.Replace('\\', '/').TrimEnd('/') + "/" + relativePath;
        }
    }

    private async Task ValidateServerConditionsAsync(GateServerCondition[] conditions, Guid hostId, RunnerSnapshot snapshot, Guid? devLifecycleServerId = null)
    {
        foreach (var condition in conditions)
        {
            var server = await db.Servers.AsNoTracking().SingleAsync(x => x.ServerId == condition.ServerId);
            if (server.HostId != hostId) continue;
            var actual = snapshot.Servers.SingleOrDefault(x => x.ServerId == condition.ServerId) ?? throw new InventoryFault(409, "StateConflict");
            var required = condition.RequiredState == ProcessRequirement.Stopped ? ProcessState.Stopped : ProcessState.Running;
            if (condition.ServerId == devLifecycleServerId && actual.ProcessState is (ProcessState.Stopped or ProcessState.Running)) required = actual.ProcessState;
            if (actual.ProcessState != required || actual.ConfigRevision != server.AppliedRevision || server.AppliedRevision != server.DesiredRevision) throw new InventoryFault(409, "StateConflict");
            if (condition.RequiredState == ProcessRequirement.Running && actual.CurrentSessionId == null) throw new InventoryFault(409, "StateConflict");
            if (condition.ServerId == devLifecycleServerId &&
                (actual.ProcessState == ProcessState.Running && actual.CurrentSessionId is null || actual.ProcessState == ProcessState.Stopped && actual.CurrentSessionId is not null)) throw new InventoryFault(409, "StateConflict");
        }
    }

    public static bool Conflicts(string left, string right)
    {
        if (left == right) return true;
        if (!left.StartsWith("directory:", StringComparison.Ordinal) || !right.StartsWith("directory:", StringComparison.Ordinal)) return false;
        return left.StartsWith(right + "/", StringComparison.Ordinal) || right.StartsWith(left + "/", StringComparison.Ordinal);
    }
}
