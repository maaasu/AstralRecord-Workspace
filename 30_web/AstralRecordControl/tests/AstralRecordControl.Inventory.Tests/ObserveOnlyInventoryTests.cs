using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Inventory;
using AstralRecordControl.Web.Operations;
using AstralRecordControl.Web.Pages.Shared;
using AstralRecordControl.Web.Transfers;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Configuration;
using Xunit;

namespace AstralRecordControl.Inventory.Tests;

public sealed class ObserveOnlyInventoryTests
{
    [Fact]
    public async Task MovingAnUnappliedEntryToObservationKeepsItsIdentityAndExcludesItFromLaterSnapshots()
    {
        await using var fixture = await Fixture.CreateAsync();
        var other = await fixture.CreateServerAsync("dev", "10_Dev", 25567);
        await fixture.AcknowledgeAsync(await fixture.EnvelopeAsync());
        var environment = await fixture.Store.CreateEnvironmentAsync(new("shared", "Shared"), Guid.NewGuid(), "shared");
        var dev2 = await fixture.CreateServerAsync("dev2", "canary/99_Dev", 25574, environment.EnvironmentId);
        var unapplied = await fixture.EnvelopeAsync();

        var observation = Config(dev2) with { Revision = 2, ObserveOnly = true };
        var observed = await fixture.UpdateServerAsync(dev2, observation, "Dev2");
        var next = await fixture.EnvelopeAsync();
        Assert.True(InventoryStore.IsObserveOnly(observed));
        Assert.Equal(dev2.ServerId, observed.ServerId);
        Assert.Equal(environment.EnvironmentId, observed.EnvironmentId);
        Assert.Equal("canary/99_Dev", Config(observed).ServerDirectory);
        Assert.Equal(other.ServerId, Assert.Single(InventoryValidation.ReadEnvelope(next, fixture.Host.HostId).Servers).ServerId);
        Assert.DoesNotContain("observeOnly", next.SnapshotJson, StringComparison.Ordinal);
        Assert.Throws<ArgumentException>(() => InventoryValidation.Validate(
            new InventorySnapshot { HostId = fixture.Host.HostId, Revision = next.Revision, Servers = [observation] },
            fixture.Host.HostId));

        await fixture.AcknowledgeAsync(unapplied);
        Assert.Equal(0, (await fixture.Store.ServerAsync(dev2.ServerId)).AppliedRevision);
        await fixture.AcknowledgeAsync(next);
        Assert.Equal(0, (await fixture.Store.ServerAsync(dev2.ServerId)).AppliedRevision);
        Assert.Equal(1, (await fixture.Store.ServerAsync(other.ServerId)).AppliedRevision);

        await fixture.UpdateServerAsync(observed, observation with { Revision = 3, ListenPort = 25575 }, "Dev2 preview");
        Assert.Equal(other.ServerId, Assert.Single((await fixture.SnapshotAsync()).Servers).ServerId);
        await fixture.UpdateServerAsync(other, Config(other) with { Revision = 2 }, "Dev preview");
        await fixture.Store.SaveBackupProfileAsync(fixture.BackupProfile(other.ServerId), null, Guid.NewGuid());
        var later = await fixture.SnapshotAsync();
        Assert.Equal(2, Assert.Single(later.Servers).Revision);
        Assert.Single(later.BackupProfiles);
        var persisted = await fixture.Store.ServerAsync(dev2.ServerId);
        Assert.True(Config(persisted).ObserveOnly);
        Assert.Equal(25575, Config(persisted).ListenPort);
        await FaultAsync("UnsupportedCapability", () => fixture.UpdateServerAsync(
            persisted, Config(persisted) with { Revision = 4, ObserveOnly = false }, "Dev2 preview"));
    }

    [Fact]
    public async Task AppliedOrReservedEntriesCannotSwitchToObservation()
    {
        await using var fixture = await Fixture.CreateAsync();
        var managed = await fixture.CreateServerAsync("dev", "10_Dev", 25567);
        await fixture.AcknowledgeAsync(await fixture.EnvelopeAsync());
        await FaultAsync("StateConflict", () => fixture.UpdateServerAsync(
            managed, Config(managed) with { Revision = 2, ObserveOnly = true }, "Dev"));
        var dev2 = await fixture.CreateServerAsync("dev2", "canary/99_Dev", 25574);
        fixture.Db.Reservations.Add(new ControlReservation
        {
            ResourceKey = ReservationService.DirectoryKey(fixture.Host.HostId, fixture.AliasRootId, "99_Dev/config"),
            ReservationId = Guid.NewGuid(),
            OwnerWorkflowId = Guid.NewGuid(),
            State = ReservationStatus.Prepared
        });
        await fixture.Db.SaveChangesAsync();
        await FaultAsync("ReservationConflict", () => fixture.UpdateServerAsync(
            dev2, Config(dev2) with { Revision = 2, ObserveOnly = true }, "Dev2"));
        await FaultAsync("ReservationConflict", () => fixture.CreateServerAsync(
            "observed-child", "canary/99_Dev/config/child", 25575, observeOnly: true));
    }

    [Fact]
    public async Task OlderPendingSnapshotsWithSchedulesOrBackupProfilesPreventSwitching()
    {
        await using var fixture = await Fixture.CreateAsync();
        var scheduled = await fixture.CreateServerAsync("scheduled", "scheduled", 25567);
        await fixture.Store.SaveScheduleAsync(fixture.Schedule(scheduled.ServerId), null, Guid.NewGuid());
        await FaultAsync("StateConflict", () => fixture.UpdateServerAsync(
            scheduled, Config(scheduled) with { Revision = 2, ObserveOnly = true }, "Scheduled"));
        var backup = await fixture.CreateServerAsync("backup", "backup", 25574);
        await fixture.Store.SaveBackupProfileAsync(fixture.BackupProfile(backup.ServerId), null, Guid.NewGuid());
        await FaultAsync("StateConflict", () => fixture.UpdateServerAsync(
            backup, Config(backup) with { Revision = 2, ObserveOnly = true }, "Backup"));
    }

    [Fact]
    public async Task ObservedServersCannotBeUsedForOperationsTransfersOrReservations()
    {
        await using var fixture = await Fixture.CreateAsync();
        var server = await fixture.CreateServerAsync("dev2", "canary/99_Dev", 25574, observeOnly: true);
        var config = Config(server);
        Assert.Empty((await fixture.SnapshotAsync()).Servers);
        var other = config with
        {
            ServerId = Guid.NewGuid(), ManagedRootId = fixture.AliasRootId, ServerDirectory = "99_Dev/child",
            ListenPort = 25575, ObserveOnly = false, AutoStart = true
        };
        var create = new ServerCreateRequest(fixture.Host.HostId, "overlap", "Overlap", other);
        await FaultAsync("OperationConflict", () => fixture.Store.CreateServerAsync(
            create, Guid.NewGuid(), ControlJson.Serialize(create), ControlJson.Serialize(other)));
        var reservations = new ReservationService(fixture.Db, fixture.Store, null!, fixture.Configuration, TimeProvider.System);
        var operations = new ControlOperationsService(fixture.Db, fixture.Store, reservations, null!, TimeProvider.System, fixture.Configuration);
        var transfers = new TransferRelay(fixture.Db, new ControlStorage(fixture.TempRoot), fixture.Gate, TimeProvider.System);

        await FaultAsync("UnsupportedCapability", () => operations.CreateAsync(server.ServerId, new ServerOperationRequest
        {
            Kind = OperationKind.Start,
            ConfigRevision = 1,
            Payload = ControlJson.Element(new { })
        }, Guid.NewGuid()));
        await FaultAsync("UnsupportedCapability", () => fixture.Store.SaveBackupProfileAsync(
            fixture.BackupProfile(server.ServerId), null, Guid.NewGuid()));
        await FaultAsync("UnsupportedCapability", () => fixture.Store.SaveScheduleAsync(
            fixture.Schedule(server.ServerId), null, Guid.NewGuid()));
        await FaultAsync("UnsupportedCapability", () => transfers.CreateAsync(new TransferCreateRequest
        {
            ServerId = server.ServerId,
            OperationId = Guid.NewGuid(),
            DestinationHostId = fixture.Host.HostId,
            SizeBytes = 1,
            Sha256 = ControlProtocol.Hash("fixture")
        }, Guid.NewGuid(), CancellationToken.None));
        await FaultAsync("UnsupportedCapability", () => Reserve(ReservationService.ServerKey(server.ServerId)));
        await FaultAsync("UnsupportedCapability", () => Reserve(
            ReservationService.DirectoryKey(fixture.Host.HostId, config.ManagedRootId, "canary")));
        await FaultAsync("UnsupportedCapability", () => Reserve(
            ReservationService.DirectoryKey(fixture.Host.HostId, fixture.AliasRootId, "99_Dev/config")));

        var actions = ProcessControlAvailability.For(server, config, fixture.Host,
            new() { ServerId = server.ServerId, ProcessState = ProcessState.Stopped, ConfigRevision = 1 },
            TimeProvider.System.GetUtcNow(), true, null, null);
        Assert.False(actions.CanStart);
        Assert.False(actions.CanStop);
        Assert.Null(actions.Runtime);
        Assert.Empty(await fixture.Db.Reservations.ToArrayAsync());

        Task<GateLease> Reserve(string key) => reservations.AcquireAsync(new ReservationAcquireRequest
        {
            WorkflowId = Guid.NewGuid(),
            Mode = HoldMode.Maintenance,
            ResourceKeys = [key]
        });
    }

    [Fact]
    public async Task ObservationRequiresAJavaPortAndDisablesAutomatedOperatingSettings()
    {
        await using var fixture = await Fixture.CreateAsync();
        var dev2 = await fixture.CreateServerAsync("dev2", "canary/99_Dev", 25574);
        var observation = Config(dev2) with { Revision = 2, ObserveOnly = true };
        foreach (var invalid in new ServerConfig[]
        {
            observation with { Kind = ServerKind.Bedrock },
            observation with { ListenPort = null },
            observation with { ListenPort = 0 },
            observation with { AutoStart = true },
            observation with { RestartOnCrash = true },
            observation with { DependsOnServerIds = [Guid.NewGuid()] }
        })
            await Assert.ThrowsAsync<ArgumentException>(() => fixture.UpdateServerAsync(dev2, invalid, "Dev2"));
        Assert.Equal(dev2.ServerId, Assert.Single((await fixture.SnapshotAsync()).Servers).ServerId);
    }

    private static ServerConfig Config(InventoryServer server) => ControlJson.Deserialize<ServerConfig>(server.DesiredConfigJson);

    private static async Task FaultAsync(string code, Func<Task> action) =>
        Assert.Equal(code, (await Assert.ThrowsAsync<InventoryFault>(action)).Code);

    private sealed class Fixture : IAsyncDisposable
    {
        private readonly SqliteConnection connection = new("Data Source=:memory:");
        private AgentIdentity identity = null!;
        private Guid epoch;
        public InventoryWriteGate Gate { get; } = new();
        public string TempRoot { get; } = Path.Combine(Path.GetTempPath(), $"control-observe-only-{Guid.NewGuid():N}");
        public ControlDbContext Db { get; private set; } = null!;
        public InventoryStore Store { get; private set; } = null!;
        public AgentProtocolService Protocol { get; private set; } = null!;
        public InventoryHost Host { get; private set; } = null!;
        public IConfiguration Configuration { get; private set; } = null!;
        private Guid RootId { get; } = Guid.NewGuid();
        public Guid AliasRootId { get; } = Guid.NewGuid();
        private Guid ExecutableId { get; } = Guid.NewGuid();

        public static async Task<Fixture> CreateAsync()
        {
            var fixture = new Fixture();
            await fixture.connection.OpenAsync();
            fixture.Db = new ControlDbContext(new DbContextOptionsBuilder<ControlDbContext>()
                .UseSqlite(fixture.connection).Options);
            await fixture.Db.Database.EnsureCreatedAsync();
            fixture.Configuration = new ConfigurationBuilder().AddInMemoryCollection(new Dictionary<string, string?>
            {
                ["Control:EnableProcessControl"] = "true",
                ["Control:EnableFileControl"] = "true",
                ["Control:EnableSchedules"] = "true"
            }).Build();
            fixture.Store = new InventoryStore(fixture.Db, fixture.Gate, TimeProvider.System, fixture.Configuration);
            fixture.Host = await fixture.Store.CreateHostAsync(new("dev-01", "DEV-01"), Guid.NewGuid(), "dev-01");
            var registry = new AgentConnectionRegistry();
            var credentials = new AgentCredentialService(fixture.Db, fixture.Store, registry, TimeProvider.System);
            fixture.Protocol = new AgentProtocolService(fixture.Db, fixture.Store, credentials, registry, TimeProvider.System);
            var credential = await credentials.IssueAsync(fixture.Host.HostId);
            fixture.identity = new AgentIdentity(fixture.Host.HostId, credential.CredentialId);
            var hello = new AgentHello
            {
                AgentVersion = "test",
                AgentStoreId = Guid.NewGuid(),
                RunnerEpoch = Guid.NewGuid(),
                Capabilities = ["P0.Inventory", "P1.Operations", "P1.LegacyGate", "P2.Files", "P2.Backups", "P3.Schedules"],
                LocalResources = new HostResources
                {
                    Roots =
                    [
                        new() { Id = fixture.RootId, DisplayName = "Games", Path = @"C:\Games" },
                        new() { Id = fixture.AliasRootId, DisplayName = "Canary", Path = @"C:\Games\canary" }
                    ],
                    Executables = [new() { Id = fixture.ExecutableId, DisplayName = "Java", Path = @"C:\Java\java.exe", Kind = ServerKind.Java }]
                }
            };
            fixture.epoch = (await fixture.Protocol.HelloAsync(fixture.identity, hello, "dev", () => { })).ConnectionEpoch;
            await fixture.Protocol.ReconcileAsync(fixture.identity, new()
            {
                ConnectionEpoch = fixture.epoch,
                RunnerEpoch = hello.RunnerEpoch
            }, "dev");
            return fixture;
        }

        public Task<InventoryServer> CreateServerAsync(string key, string directory, int port, Guid? environmentId = null, bool observeOnly = false)
        {
            var config = new ServerConfig
            {
                ServerId = Guid.NewGuid(), HostId = Host.HostId, Revision = 1, ManagedRootId = RootId,
                ExecutableId = ExecutableId, ServerDirectory = directory, ListenPort = port, ObserveOnly = observeOnly
            };
            var request = new ServerCreateRequest(Host.HostId, key, key, environmentId, null, config);
            return Store.CreateServerAsync(request, Guid.NewGuid(), ControlJson.Serialize(request), ControlJson.Serialize(config));
        }

        public Task<InventoryServer> UpdateServerAsync(InventoryServer server, ServerConfig config, string displayName)
        {
            var request = new ServerUpdateRequest(displayName, server.EnvironmentId, server.RuntimeServerId, config);
            return Store.UpdateServerAsync(server.ServerId, request, config.Revision - 1, ControlJson.Serialize(config));
        }

        public Task<InventoryEnvelope> EnvelopeAsync() => Store.InventoryAsync(Host.HostId);

        public async Task<InventorySnapshot> SnapshotAsync() =>
            InventoryValidation.ReadEnvelope(await EnvelopeAsync(), Host.HostId);

        public Task AcknowledgeAsync(InventoryEnvelope envelope) =>
            Protocol.ApplyAckAsync(identity, new InventoryApplied(epoch, envelope.Revision, envelope.Sha256, true), "dev");

        public BackupProfile BackupProfile(Guid serverId) => new()
        {
            BackupProfileId = Guid.NewGuid(), Revision = 1, ServerId = serverId, DestinationRootId = RootId
        };

        public ScheduleDefinition Schedule(Guid serverId) => new()
        {
            ScheduleId = Guid.NewGuid(), Revision = 1, Enabled = true, HostId = Host.HostId, ServerId = serverId,
            Trigger = new ScheduleTrigger { Kind = ScheduleTriggerKind.Interval, AnchorUtc = DateTimeOffset.UnixEpoch, Seconds = 120 },
            Template = new ScheduleTemplate
            {
                Steps = [new() { StepKey = "restart", Kind = OperationKind.Restart, Payload = ControlJson.Element(new { }) }]
            }
        };

        public async ValueTask DisposeAsync()
        {
            await Db.DisposeAsync();
            await connection.DisposeAsync();
            if (Directory.Exists(TempRoot)) Directory.Delete(TempRoot);
        }
    }
}
