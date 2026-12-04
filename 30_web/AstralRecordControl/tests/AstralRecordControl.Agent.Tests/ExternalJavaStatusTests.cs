using AstralRecordControl.Agent;
using AstralRecordControl.Contracts;
using Xunit;

namespace AstralRecordControl.Agent.Tests;

public sealed class ExternalJavaStatusTests
{
    private static AgentConfiguration Configuration() => new() { HostId = Guid.NewGuid(), ServerUrl = "https://control.test/" };

    [Fact]
    public void ExistingConfigurationWithoutTheOptionKeepsThePortListEmpty()
    {
        var config = ControlJson.Deserialize<AgentConfiguration>(ControlJson.Serialize(new
        {
            hostId = Guid.NewGuid(),
            serverUrl = "https://control.test/"
        }));

        Assert.Empty(config.ExternalJavaStatusPorts);
        Assert.Equal("https://control.test/", config.Validate().AbsoluteUri);
    }

    [Theory]
    [InlineData(0)]
    [InlineData(65536)]
    public void ConfigurationRejectsOutOfRangePort(int port)
    {
        var config = Configuration() with { ExternalJavaStatusPorts = [port] };
        Assert.Throws<ArgumentException>(() => config.Validate());
    }

    [Fact]
    public void ConfigurationRequiresAUniqueBoundedPortList()
    {
        var config = Configuration();
        Assert.Throws<ArgumentException>(() => (config with { ExternalJavaStatusPorts = null! }).Validate());
        Assert.Throws<ArgumentException>(() => (config with { ExternalJavaStatusPorts = [25574, 25574] }).Validate());
        Assert.Throws<ArgumentException>(() => (config with { ExternalJavaStatusPorts = Enumerable.Range(1, 33).ToArray() }).Validate());
        Assert.Equal("https://control.test/", (config with { ExternalJavaStatusPorts = [25574] }).Validate().AbsoluteUri);
        Assert.Equal("P0.ExternalJavaStatus.25574", ExternalJavaStatusProtocol.Capability(25574));
    }

    [Fact]
    public async Task ProbeRejectsMissingOrStaleEpochAndUnlistedPortBeforeConnecting()
    {
        var probe = new RecordingProbe(0);
        var status = new AgentExternalJavaStatus(Configuration() with { ExternalJavaStatusPorts = [25574] }, probe);
        var epoch = Guid.NewGuid();
        var missingEpoch = await Assert.ThrowsAsync<AgentFault>(() => status.QueryAsync(new(Guid.Empty, 25574), Guid.Empty, CancellationToken.None));
        var stale = await Assert.ThrowsAsync<AgentFault>(() => status.QueryAsync(new(Guid.NewGuid(), 25574), epoch, CancellationToken.None));
        var unlisted = await Assert.ThrowsAsync<AgentFault>(() => status.QueryAsync(new(epoch, 25565), epoch, CancellationToken.None));

        Assert.Equal(ErrorCode.StateConflict, missingEpoch.Code);
        Assert.Equal(ErrorCode.StateConflict, stale.Code);
        Assert.Equal(ErrorCode.UnsupportedCapability, unlisted.Code);
        Assert.Empty(probe.Ports);
    }

    [Theory]
    [InlineData(0)]
    [InlineData(null)]
    public async Task ProbePreservesZeroPlayersAndNoResponse(int? count)
    {
        var probe = new RecordingProbe(count);
        var status = new AgentExternalJavaStatus(Configuration() with { ExternalJavaStatusPorts = [25574] }, probe);
        var epoch = Guid.NewGuid();
        var result = await status.QueryAsync(new(epoch, 25574), epoch, CancellationToken.None);

        Assert.Equal(count, result.PlayerCount);
        Assert.Equal(25574, Assert.Single(probe.Ports));
    }

    private sealed class RecordingProbe(int? result) : IJavaServerStatusProbe
    {
        public List<int> Ports { get; } = [];

        public Task<int?> QueryPlayerCountAsync(int port, CancellationToken cancellationToken)
        {
            Ports.Add(port);
            return Task.FromResult(result);
        }
    }
}
