using System.IO.Pipes;
using System.Security.AccessControl;
using System.Security.Principal;
using AstralRecordControl.Agent;
using AstralRecordControl.Contracts;
using Xunit;

namespace AstralRecordControl.Agent.Tests;

public sealed partial class DevInteractiveControlTests
{
    private static AgentConfiguration Configuration() => new() { HostId = Guid.NewGuid(), ServerUrl = "https://control.test/" };

    [Fact]
    public async Task OptionalSettingStaysAbsentAndMakesTheBrokerUnavailable()
    {
        var configuration = ControlJson.Deserialize<AgentConfiguration>(ControlJson.Serialize(Configuration()));
        configuration.Validate();
        Assert.Null(configuration.DevInteractiveUserSid);
        Assert.DoesNotContain("devInteractiveUserSid", ControlJson.Serialize(configuration), StringComparison.Ordinal);
        var control = new AgentDevInteractiveControl(configuration);
        var epoch = Guid.NewGuid();
        using var canceled = new CancellationTokenSource();
        canceled.Cancel();

        Assert.Equal(DevInteractiveResult.Unavailable, (await control.ExecuteAsync(new(epoch, DevInteractiveAction.Start), epoch, canceled.Token)).Result);
    }

    [Theory]
    [InlineData("")]
    [InlineData("invalid")]
    [InlineData("s-1-5-18")]
    public void ConfigurationRejectsInvalidOrNoncanonicalSid(string sid)
    {
        var configuration = Configuration() with { DevInteractiveUserSid = sid };
        Assert.ThrowsAny<ArgumentException>(() => configuration.Validate());
    }

    [Fact]
    public async Task RejectsNullOrUnknownActionAndMissingOrStaleEpoch()
    {
        var control = new AgentDevInteractiveControl(Configuration());
        var epoch = Guid.NewGuid();
        var bad = await Assert.ThrowsAsync<AgentFault>(() => control.ExecuteAsync(null, epoch, CancellationToken.None));
        Assert.Equal(ErrorCode.ProtocolMismatch, bad.Code);
        var unknown = await Assert.ThrowsAsync<AgentFault>(() => control.ExecuteAsync(new(epoch, (DevInteractiveAction)123), epoch, CancellationToken.None));
        Assert.Equal(ErrorCode.ProtocolMismatch, unknown.Code);
        var empty = await Assert.ThrowsAsync<AgentFault>(() => control.ExecuteAsync(new(Guid.Empty, DevInteractiveAction.Start), Guid.Empty, CancellationToken.None));
        Assert.Equal(ErrorCode.StateConflict, empty.Code);
        var stale = await Assert.ThrowsAsync<AgentFault>(() => control.ExecuteAsync(new(Guid.NewGuid(), DevInteractiveAction.Stop), epoch, CancellationToken.None));
        Assert.Equal(ErrorCode.StateConflict, stale.Code);
    }

    [Theory]
    [InlineData(DevInteractiveAction.GetState, '?', '0', DevInteractiveResult.ReadyToStart)]
    [InlineData(DevInteractiveAction.GetState, '?', '1', DevInteractiveResult.ReadyToStop)]
    [InlineData(DevInteractiveAction.GetState, '?', 'A', DevInteractiveResult.Unavailable)]
    [InlineData(DevInteractiveAction.Start, 'S', 'A', DevInteractiveResult.Accepted)]
    [InlineData(DevInteractiveAction.Stop, 'T', 'A', DevInteractiveResult.Accepted)]
    [InlineData(DevInteractiveAction.Stop, 'T', 'B', DevInteractiveResult.Busy)]
    [InlineData(DevInteractiveAction.Stop, 'T', 'C', DevInteractiveResult.Conflict)]
    [InlineData(DevInteractiveAction.Stop, 'T', 'F', DevInteractiveResult.Failed)]
    [InlineData(DevInteractiveAction.Stop, 'T', '!', DevInteractiveResult.Unknown)]
    public async Task SendsOnlyTheFixedByteAndInterpretsTheResponse(DevInteractiveAction action, char command, char reply, DevInteractiveResult result)
    {
        using var fixture = new PipeFixture();
        var server = fixture.ReplyAsync((byte)command, (byte)reply);
        Assert.Equal(result, await fixture.ExecuteAsync(action));
        await server;
    }

    [Fact]
    public async Task DoesNotSendACommandToTheWrongPipeOwner()
    {
        var otherOwner = new SecurityIdentifier(WellKnownSidType.WorldSid, null);
        using var fixture = new PipeFixture(otherOwner);
        var server = fixture.ExpectDisconnectAsync();
        Assert.Equal(DevInteractiveResult.Unavailable, await fixture.ExecuteAsync(DevInteractiveAction.Stop));
        await server;
    }

    [Theory]
    [InlineData(DevInteractiveAction.GetState, '?', DevInteractiveResult.Unavailable)]
    [InlineData(DevInteractiveAction.Start, 'S', DevInteractiveResult.Unknown)]
    public async Task AbsenceOfReplyClosesTheConnectionWithoutResending(DevInteractiveAction action, char command, DevInteractiveResult result)
    {
        using var fixture = new PipeFixture();
        var server = fixture.ReplyAsync((byte)command, reply: null);
        Assert.Equal(result, await fixture.ExecuteAsync(action));
        await server;
    }

    [Fact]
    public async Task MissingBrokerLeavesTheOperationUnavailable()
    {
        using var identity = WindowsIdentity.GetCurrent();
        var configuration = Configuration() with { DevInteractiveUserSid = identity.User!.Value };
        var control = new AgentDevInteractiveControl(configuration, UniquePipeName());
        var epoch = Guid.NewGuid();
        Assert.Equal(DevInteractiveResult.Unavailable, (await control.ExecuteAsync(new(epoch, DevInteractiveAction.Start), epoch, CancellationToken.None)).Result);
    }

    private static string UniquePipeName() => "AstralRecordControl.Tests.Dev2." + Guid.NewGuid().ToString("N");

    private sealed class PipeFixture : IDisposable
    {
        private readonly NamedPipeServerStream server;
        public AgentDevInteractiveControl Control { get; }
        public AgentConfiguration Config { get; }
        private readonly Guid epoch = Guid.NewGuid();
        private readonly CancellationTokenSource timeout = new(TimeSpan.FromSeconds(8));

        public PipeFixture(SecurityIdentifier? expectedOwner = null)
        {
            using var identity = WindowsIdentity.GetCurrent();
            var owner = identity.User!;
            var acl = new PipeSecurity();
            acl.SetOwner(owner);
            acl.SetAccessRuleProtection(true, false);
            acl.AddAccessRule(new PipeAccessRule(owner, PipeAccessRights.ReadData | PipeAccessRights.WriteData |
                PipeAccessRights.ReadAttributes | PipeAccessRights.ReadPermissions | PipeAccessRights.Synchronize, AccessControlType.Allow));
            var name = UniquePipeName();
            server = NamedPipeServerStreamAcl.Create(name, PipeDirection.InOut, 1, PipeTransmissionMode.Byte,
                PipeOptions.Asynchronous | PipeOptions.FirstPipeInstance, 0, 0, acl);
            Config = Configuration() with { DevInteractiveUserSid = (expectedOwner ?? owner).Value };
            Config.Validate();
            Control = new AgentDevInteractiveControl(Config, name);
        }

        public async Task<DevInteractiveResult> ExecuteAsync(DevInteractiveAction action) =>
            (await Control.ExecuteAsync(new(epoch, action), epoch, timeout.Token)).Result;

        public Task ReplyAsync(byte command, byte? reply) => ReplyAsync([command], reply);

        public async Task ReplyAsync(byte[] command, byte? reply, Action? received = null)
        {
            await server.WaitForConnectionAsync(timeout.Token);
            var request = new byte[command.Length];
            await server.ReadExactlyAsync(request, timeout.Token);
            Assert.Equal(command, request);
            received?.Invoke();
            if (reply.HasValue) await server.WriteAsync(new byte[] { reply.Value }, timeout.Token);
            Assert.Equal(0, await server.ReadAsync(new byte[1], timeout.Token));
            server.Disconnect();
        }

        public async Task ExpectDisconnectAsync()
        {
            await server.WaitForConnectionAsync(timeout.Token);
            Assert.Equal(0, await server.ReadAsync(new byte[1], timeout.Token));
        }

        public void Dispose()
        {
            server.Dispose();
            timeout.Dispose();
        }
    }
}
