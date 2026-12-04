using System.Net;
using System.Text.RegularExpressions;
using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using Microsoft.AspNetCore.Http.Connections;
using Microsoft.AspNetCore.SignalR.Client;
using Xunit;

namespace AstralRecordControl.Integration.Tests;

public sealed partial class LiveTransportTests
{
    [Fact]
    public async Task ExternalJavaStatusRemainsReadOnlyWhenGameRespondsOrGoesQuiet()
    {
        await using var fixture = await LiveFixture.StartAsync(enableProcessControl: true);
        using var owner = fixture.CreateClient(fixture.OwnerCookies);
        await fixture.LoginOwnerAsync(owner);
        var host = await fixture.OwnerApiAsync<InventoryHost>(owner, HttpMethod.Post, "/api/control/v1/hosts",
            new HostCreateRequest("status-fixture", "Status fixture"), create: true);
        var credential = await fixture.OwnerApiAsync<CredentialIssued>(owner, HttpMethod.Post, $"/api/control/v1/hosts/{host.HostId}/credentials", new { });
        await using var hub = fixture.CreateHub(ControlProtocol.AgentHubPath, HttpTransportType.WebSockets, credential.Token);
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(25));
        var runnerEpoch = Guid.NewGuid();
        const int port = 25574;
        int? playerCount = 0;
        var connectionEpoch = Guid.Empty;
        hub.On<ExternalJavaStatusRequest, ExternalJavaStatusResponse>(ExternalJavaStatusProtocol.ProbeMethod, request =>
        {
            Assert.Equal(connectionEpoch, request.ConnectionEpoch);
            Assert.Equal(port, request.Port);
            return new ExternalJavaStatusResponse(playerCount);
        });
        await hub.StartAsync(timeout.Token);
        var hello = await Invoke<HelloAck>(hub, "Hello", new AgentHello
        {
            AgentStoreId = Guid.NewGuid(), AgentVersion = "status-fixture", RunnerEpoch = runnerEpoch, LocalResources = fixture.Resources,
            Capabilities = ["P0.Inventory", ExternalJavaStatusProtocol.Capability(port)]
        }, timeout.Token);
        connectionEpoch = hello.ConnectionEpoch;
        await Invoke<ReconcileAck>(hub, "Reconcile", new ReconcileRequest { ConnectionEpoch = connectionEpoch, RunnerEpoch = runnerEpoch }, timeout.Token);

        var serverId = Guid.NewGuid();
        var config = new ServerConfig
        {
            ServerId = serverId, HostId = host.HostId, Revision = 1, Kind = ServerKind.Java, ListenPort = port,
            ManagedRootId = fixture.Resources.Roots.Single().Id, ExecutableId = fixture.Resources.Executables.Single().Id,
            ServerDirectory = "99_Dev"
        };
        await fixture.OwnerApiAsync<InventoryServer>(owner, HttpMethod.Post, "/api/control/v1/servers",
            new ServerCreateRequest(host.HostId, "dev2", "Dev2", config), create: true);
        var route = $"/Servers/{serverId}";
        var edit = await owner.GetStringAsync(route, timeout.Token);
        Assert.Contains("状態監視のみに切り替える", edit);
        await SaveAsync(edit, revision: 1, enableObservation: true);
        var observationSettings = await owner.GetStringAsync(route, timeout.Token);
        Assert.Contains("状態監視のみ。", observationSettings);
        await SaveAsync(observationSettings, revision: 2, enableObservation: false);
        using var operations = await owner.GetAsync(route + "/Operations", timeout.Token);
        Assert.Equal(HttpStatusCode.Redirect, operations.StatusCode);

        var online = await ServerRowAsync();
        Assert.Contains("稼働中", online);
        Assert.Contains("ゲーム応答あり（0人）", online);
        playerCount = null;
        var quiet = await ServerRowAsync();
        Assert.Contains("応答なし", quiet);
        Assert.DoesNotContain("停止中", quiet);
        await hub.StopAsync(timeout.Token);
        Assert.Contains("確認不能", await ServerRowAsync());

        async Task SaveAsync(string form, int revision, bool enableObservation)
        {
            var csrf = WebUtility.HtmlDecode(Regex.Match(form, "name=\"__RequestVerificationToken\"[^>]*value=\"([^\"]+)\"").Groups[1].Value);
            var fields = new Dictionary<string, string>
            {
                ["__RequestVerificationToken"] = csrf, ["serverId"] = serverId.ToString(), ["revision"] = revision.ToString(),
                ["displayName"] = "Dev2", ["listenPort"] = port.ToString()
            };
            if (enableObservation)
            {
                fields.Add("observeOnly", "true");
                fields.Add("serverDirectory", config.ServerDirectory);
            }
            using var request = new HttpRequestMessage(HttpMethod.Post, route) { Content = new FormUrlEncodedContent(fields) };
            request.Headers.Add("Origin", fixture.Origin.GetLeftPart(UriPartial.Authority));
            using var result = await owner.SendAsync(request, timeout.Token);
            Assert.Equal(HttpStatusCode.Redirect, result.StatusCode);
        }

        async Task<string> ServerRowAsync()
        {
            var page = WebUtility.HtmlDecode(await owner.GetStringAsync("/Servers", timeout.Token));
            var match = Assert.Single(Regex.Matches(page, "<tr>.*?</tr>", RegexOptions.Singleline),
                candidate => candidate.Value.Contains("<strong>Dev2</strong>", StringComparison.Ordinal));
            var row = match.Value;
            Assert.Contains("状態監視のみ", row);
            Assert.DoesNotContain("適用待ち", row);
            Assert.DoesNotContain("操作・ログ", row);
            Assert.DoesNotContain("<button", row);
            return row;
        }
    }
}
