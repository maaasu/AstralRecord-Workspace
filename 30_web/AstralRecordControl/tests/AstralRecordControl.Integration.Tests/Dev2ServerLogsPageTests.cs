using System.Net;
using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using Microsoft.AspNetCore.Http.Connections;
using Microsoft.AspNetCore.SignalR.Client;
using Xunit;

namespace AstralRecordControl.Integration.Tests;

public sealed partial class LiveTransportTests
{
    [Fact]
    public async Task Dev2GameLogsAreOwnerOnlyAndReadSelectedRunsWithoutInteractiveControl()
    {
        await using var fixture = await LiveFixture.StartAsync();
        using var owner = fixture.CreateClient(fixture.OwnerCookies);
        await fixture.LoginOwnerAsync(owner);
        var host = await fixture.OwnerApiAsync<InventoryHost>(owner, HttpMethod.Post, "/api/control/v1/hosts",
            new HostCreateRequest("dev-01", "DEV-01"), create: true);
        var credential = await fixture.OwnerApiAsync<CredentialIssued>(owner, HttpMethod.Post,
            $"/api/control/v1/hosts/{host.HostId}/credentials", new { });
        await using var hub = fixture.CreateHub(ControlProtocol.AgentHubPath, HttpTransportType.WebSockets, credential.Token);
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(40));
        const string latest = "20261205-135748-378";
        const string previous = "20261205-130233-720";
        const string output = "日本語の起動ログ <script>本文</script>";
        var requests = 0;
        var connectionEpoch = Guid.Empty;
        var runnerEpoch = Guid.NewGuid();
        hub.On<Dev2ServerLogsRequest, Dev2ServerLogsSnapshot>(Dev2ServerLogsProtocol.Method, request =>
        {
            Assert.Equal(connectionEpoch, request.ConnectionEpoch);
            Interlocked.Increment(ref requests);
            string[] runs = [latest, previous];
            var run = request.RunId ?? latest;
            return runs.Contains(run)
                ? new Dev2ServerLogsSnapshot(runs, run, output, run == latest ? "current stderr" : "previous stderr", true)
                : new Dev2ServerLogsSnapshot(runs, null, "", "");
        });
        await hub.StartAsync(timeout.Token);
        var hello = await Invoke<HelloAck>(hub, "Hello", new AgentHello
        {
            AgentStoreId = Guid.NewGuid(), AgentVersion = "dev2-logs-fixture", RunnerEpoch = runnerEpoch,
            LocalResources = fixture.Resources, Capabilities = ["P0.Inventory", Dev2ServerLogsProtocol.Capability]
        }, timeout.Token);
        connectionEpoch = hello.ConnectionEpoch;
        await Invoke<ReconcileAck>(hub, "Reconcile", new ReconcileRequest { ConnectionEpoch = connectionEpoch, RunnerEpoch = runnerEpoch }, timeout.Token);

        var target = await CreateServerAsync("dev2", "Dev2", "99_Dev", 25574);
        var other = await CreateServerAsync("other", "Other", "other", 25575);
        var route = $"/Servers/{target.ServerId}/GameLogs";
        using var anonymous = fixture.CreateClient();
        using (var denied = await anonymous.GetAsync(route + "?handler=Snapshot", timeout.Token))
            Assert.Contains(denied.StatusCode, new[] { HttpStatusCode.Redirect, HttpStatusCode.Unauthorized });
        using (var wrongServer = await owner.GetAsync($"/Servers/{other.ServerId}/GameLogs", timeout.Token))
            Assert.Equal(HttpStatusCode.NotFound, wrongServer.StatusCode);
        using (var invalidRun = await owner.GetAsync(route + "?handler=Snapshot&runId=..%2Foutside.log", timeout.Token))
            Assert.Equal(HttpStatusCode.BadRequest, invalidRun.StatusCode);
        Assert.Equal(0, Volatile.Read(ref requests));

        var list = await owner.GetStringAsync("/Servers", timeout.Token);
        Assert.Contains(route, list);
        Assert.DoesNotContain($"href=\"/Servers/{other.ServerId}/GameLogs\"", list);
        var page = await owner.GetStringAsync(route, timeout.Token);
        Assert.Contains("<h1>Dev2 · 操作・ログ</h1>", page);
        Assert.Contains("<h2>ライブログ</h2>", page);
        Assert.Contains("<h3 id=\"dev2-stdout-heading\">標準出力</h3>", page);
        Assert.Contains("<h3 id=\"dev2-stderr-heading\">標準エラー</h3>", page);
        Assert.Matches("""<pre id="dev2-stdout"[^>]*><!--email_off-->[^<]*&lt;script&gt;[^<]*<!--/email_off--></pre>""", page);
        Assert.Matches("""<pre id="dev2-stderr"[^>]*><!--email_off-->current stderr<!--/email_off--></pre>""", page);
        Assert.Contains("ファイル末尾を表示しています", page);
        Assert.Contains("&lt;script&gt;", page);
        Assert.DoesNotContain("<script>本文</script>", page);
        Assert.Contains(output, WebUtility.HtmlDecode(page));

        var snapshot = ControlJson.Deserialize<Dev2ServerLogsSnapshot>(await owner.GetStringAsync(
            route + "?handler=Snapshot&runId=" + previous, timeout.Token));
        Assert.Equal(previous, snapshot.RunId);
        Assert.Equal("previous stderr", snapshot.StandardError);

        var missing = ControlJson.Deserialize<Dev2ServerLogsSnapshot>(await owner.GetStringAsync(
            route + "?handler=Snapshot&runId=20240102-123456-000", timeout.Token));
        Assert.Null(missing.RunId);

        await hub.StopAsync(timeout.Token);
        using var offline = await owner.GetAsync(route + "?handler=Snapshot", timeout.Token);
        Assert.Equal(HttpStatusCode.ServiceUnavailable, offline.StatusCode);

        async Task<InventoryServer> CreateServerAsync(string key, string name, string directory, int port)
        {
            var config = new ServerConfig
            {
                ServerId = Guid.NewGuid(), HostId = host.HostId, Revision = 1, Kind = ServerKind.Java, ListenPort = port,
                ManagedRootId = fixture.Resources.Roots.Single().Id, ExecutableId = fixture.Resources.Executables.Single().Id,
                ServerDirectory = directory, ObserveOnly = true
            };
            return await fixture.OwnerApiAsync<InventoryServer>(owner, HttpMethod.Post, "/api/control/v1/servers",
                new ServerCreateRequest(host.HostId, key, name, config), create: true);
        }
    }
}
