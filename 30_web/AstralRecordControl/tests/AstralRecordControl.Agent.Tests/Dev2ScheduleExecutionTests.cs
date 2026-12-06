using AstralRecordControl.Agent;
using AstralRecordControl.Contracts;
using Xunit;

namespace AstralRecordControl.Agent.Tests;

public sealed partial class Dev2InteractiveControlTests
{
    [Fact]
    public async Task AcknowledgedDev2ScheduleRecordsRestartBeforeSendingAndReportsCompletion()
    {
        using var fixture = new Dev2ScheduleFixture();
        using var store = fixture.OpenStore();
        var at = fixture.Clock.GetUtcNow();
        var definition = fixture.Definition(at);
        fixture.Apply(store, 1, definition);
        using var service = fixture.Service(store);
        await service.TickAsync();
        Assert.Empty(store.ReadScheduleReports());

        store.MarkScheduleInventoryAcknowledged(1);
        var occurrenceId = ScheduleIdentity.Occurrence(definition.ScheduleId, definition.Revision, at);
        var accepted = ReplyToNewRestartAsync(fixture.Pipe, occurrenceId, (byte)'A', () =>
        {
            var running = store.GetScheduleReport(occurrenceId)!;
            Assert.Equal(ScheduleOccurrenceStatus.Running, running.Status);
            var stepId = ScheduleIdentity.Child(running.WorkflowId, "restart", 1);
            Assert.Equal(stepId, Assert.Single(running.Steps).OperationId);
            Assert.Null(running.Fence);
        });
        await service.TickAsync();
        await accepted;

        fixture.Clock.Advance(TimeSpan.FromSeconds(330));
        var stillRunning = fixture.Pipe.ReplyAsync(ScheduleCommand('Q', occurrenceId), (byte)'A');
        await service.TickAsync();
        await stillRunning;
        Assert.Equal(ScheduleOccurrenceStatus.Running, store.GetScheduleReport(occurrenceId)!.Status);

        var completed = fixture.Pipe.ReplyAsync(ScheduleCommand('Q', occurrenceId), (byte)'D');
        await service.TickAsync();
        await completed;
        var report = store.GetScheduleReport(occurrenceId)!;
        Assert.Equal(ScheduleOccurrenceStatus.Succeeded, report.Status);
        Assert.Equal(OperationStatus.Succeeded, Assert.Single(report.Steps).Status);
        Assert.Empty(report.ReservedResourceKeys);
    }

    [Theory]
    [InlineData('0', ScheduleOccurrenceStatus.Skipped, "StateConflict")]
    [InlineData('B', ScheduleOccurrenceStatus.Skipped, "ReservationConflict")]
    [InlineData('C', ScheduleOccurrenceStatus.Failed, "StateConflict")]
    [InlineData('F', ScheduleOccurrenceStatus.Failed, "Dev2RestartFailed")]
    public async Task Dev2RestartRefusalIsRecordedAndDoesNotRunAgain(char reply, ScheduleOccurrenceStatus status, string error)
    {
        using var fixture = new Dev2ScheduleFixture();
        using var store = fixture.OpenStore();
        using var service = fixture.Service(store);
        var occurrenceId = await fixture.RunNowAsync(service, store);
        var refused = ReplyToNewRestartAsync(fixture.Pipe, occurrenceId, (byte)reply);
        await service.TickAsync();
        await refused;
        await service.TickAsync();
        var report = Assert.Single(store.ReadScheduleReports()).Report;
        Assert.Equal(status, report.Status);
        Assert.Equal(error, report.ErrorCode);
        Assert.Equal(error, Assert.Single(report.Steps).ErrorCode);
        Assert.Equal(1, fixture.Runner.CapabilityChecks);
    }

    [Theory]
    [InlineData('M', ScheduleOccurrenceStatus.Failed, "RecoveryRequired")]
    [InlineData('D', ScheduleOccurrenceStatus.Succeeded, null)]
    [InlineData('F', ScheduleOccurrenceStatus.Failed, "Dev2RestartFailed")]
    public async Task LostRestartReplyOnlyQueriesTheRecordedIdAfterAgentRestart(char reply, ScheduleOccurrenceStatus status, string? error)
    {
        using var fixture = new Dev2ScheduleFixture();
        Guid occurrenceId;
        using (var store = fixture.OpenStore())
        using (var service = fixture.Service(store))
        {
            occurrenceId = await fixture.RunNowAsync(service, store);
            var dropped = ReplyToNewRestartAsync(fixture.Pipe, occurrenceId, null);
            await service.TickAsync();
            await dropped;
            Assert.Equal(ScheduleOccurrenceStatus.Running, store.GetScheduleReport(occurrenceId)!.Status);
        }

        using var reopened = fixture.OpenStore();
        using var resumed = fixture.Service(reopened);
        var reconciled = fixture.Pipe.ReplyAsync(ScheduleCommand('Q', occurrenceId), (byte)reply);
        await resumed.TickAsync();
        await reconciled;
        await resumed.TickAsync();
        var report = reopened.GetScheduleReport(occurrenceId)!;
        Assert.Equal(status, report.Status);
        Assert.Equal(error, report.ErrorCode);
        Assert.Equal(1, fixture.Runner.CapabilityChecks);
    }

    [Theory]
    [InlineData(true, "StaleRevision")]
    [InlineData(false, "DeadlineExpired")]
    public async Task Dev2RestartRechecksPendingRevisionAndDeadlineAfterBrokerProbe(bool replaceInventory, string error)
    {
        using var fixture = new Dev2ScheduleFixture();
        using var store = fixture.OpenStore();
        using var service = fixture.Service(store);
        var occurrenceId = await fixture.RunNowAsync(service, store);
        var lookup = fixture.Pipe.ReplyAsync([(byte)'V'], (byte)'V', () =>
        {
            if (replaceInventory) fixture.Apply(store, 2, fixture.Definition(fixture.Clock.GetUtcNow()) with { Enabled = false });
            else fixture.Clock.Advance(TimeSpan.FromSeconds(61));
        });

        await service.TickAsync();
        await lookup;
        var report = store.GetScheduleReport(occurrenceId)!;
        Assert.Equal(ScheduleOccurrenceStatus.Skipped, report.Status);
        Assert.Equal(error, report.ErrorCode);
        Assert.Empty(report.Steps);
    }

    [Fact]
    public async Task MissingDev2BrokerIsReportedWithoutDispatchingThroughRunner()
    {
        using var fixture = new Dev2ScheduleFixture();
        using var store = fixture.OpenStore();
        using var service = fixture.Service(store, new AgentDev2InteractiveControl(fixture.Pipe.Config, UniquePipeName()));
        var occurrenceId = await fixture.RunNowAsync(service, store);
        await service.TickAsync();
        var report = store.GetScheduleReport(occurrenceId)!;
        Assert.Equal(ScheduleOccurrenceStatus.Failed, report.Status);
        Assert.Equal("Dev2InteractiveUnavailable", report.ErrorCode);
    }

    [Fact]
    public async Task LegacyDev2BrokerRequiresUpdateWithoutReceivingRestart()
    {
        using var fixture = new Dev2ScheduleFixture();
        using var store = fixture.OpenStore();
        using var service = fixture.Service(store);
        var occurrenceId = await fixture.RunNowAsync(service, store);
        var legacyReply = fixture.Pipe.ReplyAsync((byte)'V', (byte)'F');
        await service.TickAsync();
        await legacyReply;
        await service.TickAsync();

        var report = store.GetScheduleReport(occurrenceId)!;
        Assert.Equal(ScheduleOccurrenceStatus.Failed, report.Status);
        Assert.Equal("Dev2InteractiveUpdateRequired", report.ErrorCode);
        Assert.Empty(report.Steps);
        Assert.Equal(1, fixture.Runner.CapabilityChecks);
    }

    [Fact]
    public async Task RunnerIpcTimeoutPreservesPendingRestartWhileOtherOccurrencesContinue()
    {
        using var fixture = new Dev2ScheduleFixture();
        using var store = fixture.OpenStore();
        using var service = fixture.Service(store);
        var definition = fixture.Definition(fixture.Clock.GetUtcNow().AddHours(1));
        fixture.Apply(store, 1, definition);
        store.MarkScheduleInventoryAcknowledged(1);
        var epoch = Guid.NewGuid();
        var first = new RunScheduleNowRequest(epoch, definition.ScheduleId, definition.Revision, Guid.NewGuid());
        var second = first with { OperationId = Guid.NewGuid() };
        await service.RunNowAsync(first, epoch, CancellationToken.None);
        fixture.Clock.Advance(TimeSpan.FromSeconds(1));
        await service.RunNowAsync(second, epoch, CancellationToken.None);

        using var ipcDeadline = new CancellationTokenSource();
        ipcDeadline.Cancel();
        fixture.Runner.OnCapabilityCheck = () =>
        {
            if (fixture.Runner.CapabilityChecks == 1) ipcDeadline.Token.ThrowIfCancellationRequested();
        };
        var secondReply = ReplyToNewRestartAsync(fixture.Pipe, second.OperationId, (byte)'0');
        await service.TickAsync();
        await secondReply;
        Assert.Equal(ScheduleOccurrenceStatus.Pending, store.GetScheduleReport(first.OperationId)!.Status);
        Assert.Equal(ScheduleOccurrenceStatus.Skipped, store.GetScheduleReport(second.OperationId)!.Status);

        var firstReply = ReplyToNewRestartAsync(fixture.Pipe, first.OperationId, (byte)'0');
        await service.TickAsync();
        await firstReply;
        Assert.Equal(ScheduleOccurrenceStatus.Skipped, store.GetScheduleReport(first.OperationId)!.Status);
    }

    [Fact]
    public async Task TickStillPropagatesCallerCancellation()
    {
        using var fixture = new Dev2ScheduleFixture();
        using var store = fixture.OpenStore();
        using var service = fixture.Service(store);
        var id = await fixture.RunNowAsync(service, store);
        using var cancellation = new CancellationTokenSource();
        fixture.Runner.OnCapabilityCheck = () =>
        {
            cancellation.Cancel();
            cancellation.Token.ThrowIfCancellationRequested();
        };

        var error = await Assert.ThrowsAnyAsync<OperationCanceledException>(() => service.TickAsync(cancellation.Token));
        Assert.Equal(cancellation.Token, error.CancellationToken);
        Assert.Equal(ScheduleOccurrenceStatus.Pending, store.GetScheduleReport(id)!.Status);
    }

    private static byte[] ScheduleCommand(char command, Guid operationId) => [(byte)command, .. operationId.ToByteArray()];

    private static async Task ReplyToNewRestartAsync(PipeFixture pipe, Guid occurrenceId, byte? reply, Action? received = null)
    {
        await pipe.ReplyAsync((byte)'V', (byte)'V');
        await pipe.ReplyAsync(ScheduleCommand('R', occurrenceId), reply, received);
    }

    private sealed class Dev2ScheduleFixture : IDisposable
    {
        private readonly string root = Path.Combine(Path.GetTempPath(), "control-dev2-schedule-" + Guid.NewGuid().ToString("N"));
        private readonly AgentProcessControlGate gate;
        private readonly Guid serverId = Guid.NewGuid();
        public PipeFixture Pipe { get; } = new();
        private AgentConfiguration Configuration => Pipe.Config with
        {
            EnableSchedules = true, ExternalJavaStatusPorts = [Dev2InteractiveProtocol.ListenPort]
        };
        public Dev2Clock Clock { get; } = new();
        public ScheduleCapabilityRunner Runner { get; } = new();

        public Dev2ScheduleFixture()
        {
            Directory.CreateDirectory(root);
            var marker = Path.Combine(root, "test-marker");
            File.WriteAllText(marker, "fixture");
            gate = new AgentProcessControlGate(marker);
        }

        public ScheduleDefinition Definition(DateTimeOffset at) => new()
        {
            ScheduleId = Guid.NewGuid(), HostId = Configuration.HostId, ServerId = serverId, Revision = 1, Enabled = true,
            ExecutionTarget = ScheduleExecutionTarget.Dev2Interactive,
            Trigger = new ScheduleTrigger { Kind = ScheduleTriggerKind.Once, AtUtc = at },
            Template = new ScheduleTemplate { ActionType = ScheduleActionType.Operation,
                Steps = [new ScheduleStep { StepKey = "restart", Kind = OperationKind.Restart }] }
        };

        public AgentStore OpenStore() => new(root, Configuration.HostId);

        public AgentScheduleService Service(AgentStore store, AgentDev2InteractiveControl? control = null) => new(Configuration, store, Runner,
            new AgentOperationHandler(Configuration, store, Runner, gate), gate, Clock, control ?? Pipe.Control);

        public void Apply(AgentStore store, long revision, ScheduleDefinition definition)
        {
            var snapshot = new InventorySnapshot { HostId = Configuration.HostId, Revision = revision, Schedules = [ControlJson.Element(definition)] };
            var json = ControlJson.Serialize(snapshot);
            var envelope = new InventoryEnvelope(ControlProtocol.Version, snapshot.HostId, revision, json, ControlProtocol.Hash(json));
            store.PrepareInventory(envelope);
            store.CommitInventory(envelope);
        }

        public async Task<Guid> RunNowAsync(AgentScheduleService service, AgentStore store)
        {
            var definition = Definition(Clock.GetUtcNow().AddHours(1));
            Apply(store, 1, definition);
            store.MarkScheduleInventoryAcknowledged(1);
            var epoch = Guid.NewGuid();
            var id = Guid.NewGuid();
            var report = await service.RunNowAsync(new(epoch, definition.ScheduleId, definition.Revision, id), epoch, CancellationToken.None);
            Assert.Equal(ScheduleOccurrenceStatus.Pending, report.Status);
            return id;
        }

        public void Dispose()
        {
            Pipe.Dispose();
            Directory.Delete(root, true);
        }
    }

    private sealed class Dev2Clock : TimeProvider
    {
        private DateTimeOffset now = new(2026, 10, 18, 12, 0, 0, TimeSpan.Zero);
        public override DateTimeOffset GetUtcNow() => now;
        public void Advance(TimeSpan period) => now += period;
    }

    private sealed class ScheduleCapabilityRunner : IRunnerClient
    {
        public int CapabilityChecks { get; private set; }
        public Action? OnCapabilityCheck { get; set; }

        public Task<string[]> GetCapabilitiesAsync(CancellationToken cancellationToken)
        {
            CapabilityChecks++;
            OnCapabilityCheck?.Invoke();
            return Task.FromResult<string[]>([Dev2InteractiveProtocol.SchedulesCapability]);
        }

        public Task<RunnerSnapshot> GetSnapshotAsync(CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<RunnerSnapshot> ApplyInventoryAsync(InventoryEnvelope inventory, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<ResourceHold> AcquireHoldAsync(AcquireHoldRequest request, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<ExecutionSnapshot> ExecuteAsync(ExecuteRequest request, CancellationToken cancellationToken) => throw new NotSupportedException();
    }
}
