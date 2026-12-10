using System.Net;
using System.Text.RegularExpressions;
using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Operations;
using Microsoft.AspNetCore.Http.Connections;
using Microsoft.AspNetCore.SignalR.Client;
using Microsoft.Extensions.DependencyInjection;
using Xunit;

namespace AstralRecordControl.Integration.Tests;

public sealed partial class LiveTransportTests
{
    [Fact]
    public async Task Dev2InteractiveButtonsOnlySendFixedActionsForTheConfiguredServer()
    {
        await using var fixture = await LiveFixture.StartAsync(enableProcessControl: true);
        using var owner = fixture.CreateClient(fixture.OwnerCookies);
        await fixture.LoginOwnerAsync(owner);
        var host = await fixture.OwnerApiAsync<InventoryHost>(owner, HttpMethod.Post, "/api/control/v1/hosts",
            new HostCreateRequest("dev-01", "DEV-01"), create: true);
        var credential = await fixture.OwnerApiAsync<CredentialIssued>(owner, HttpMethod.Post,
            $"/api/control/v1/hosts/{host.HostId}/credentials", new { });
        await using var hub = fixture.CreateHub(ControlProtocol.AgentHubPath, HttpTransportType.WebSockets, credential.Token);
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(40));
        var runnerEpoch = Guid.NewGuid();
        var connectionEpoch = Guid.Empty;
        var state = Dev2InteractiveResult.ReadyToStart;
        var actions = new List<Dev2InteractiveAction>();
        hub.On<Dev2InteractiveRequest, Dev2InteractiveResponse>(Dev2InteractiveProtocol.Method, request =>
        {
            Assert.Equal(connectionEpoch, request.ConnectionEpoch);
            if (request.Action == Dev2InteractiveAction.GetState) return new Dev2InteractiveResponse(state);
            actions.Add(request.Action);
            return new Dev2InteractiveResponse(Dev2InteractiveResult.Accepted);
        });
        await hub.StartAsync(timeout.Token);
        var hello = await Invoke<HelloAck>(hub, "Hello", new AgentHello
        {
            AgentStoreId = Guid.NewGuid(), AgentVersion = "dev2-interactive-fixture", RunnerEpoch = runnerEpoch, LocalResources = fixture.Resources,
            Capabilities = ["P0.Inventory", Dev2InteractiveProtocol.Capability, Dev2ServerLogsProtocol.Capability]
        }, timeout.Token);
        connectionEpoch = hello.ConnectionEpoch;
        await Invoke<ReconcileAck>(hub, "Reconcile", new ReconcileRequest { ConnectionEpoch = connectionEpoch, RunnerEpoch = runnerEpoch }, timeout.Token);

        var target = await CreateServerAsync("dev2", "Dev2", "99_Dev", 25574);
        var other = await CreateServerAsync("other", "Other", "other", 25575);
        var managed = await CreateServerAsync("dev", "Dev", "dev", 25565, observeOnly: false);
        var firstPage = await owner.GetStringAsync("/Servers", timeout.Token);
        var ready = ServerRow(firstPage, "Dev2");
        Assert.DoesNotContain("DEV-01で運転", ready);
        Assert.Contains(">登録済み<", ready);
        Assert.Contains("版を表示", ready);
        Assert.Contains($"登録版 {target.DesiredRevision}", ready);
        Assert.DoesNotContain("適用", ready);
        Assert.Contains("停止中。起動できます。", ready);
        Assert.Contains("state-badge is-offline\">停止中<", ready);
        Assert.DoesNotContain("応答なし", ready);
        Assert.Contains($"href=\"/Servers/{target.ServerId}/GameLogs\"", ActionLinks(ready));
        Assert.Contains($"href=\"/Servers/{target.ServerId}\"", ActionLinks(ready));
        var managedLinks = ActionLinks(ServerRow(firstPage, "Dev"));
        Assert.Contains($"href=\"/Servers/{managed.ServerId}/Operations\"", managedLinks);
        Assert.Contains($"href=\"/Servers/{managed.ServerId}\"", managedLinks);
        Assert.DoesNotContain("disabled", Button(ready, "Start"));
        Assert.Contains("disabled", Button(ready, "Stop"));
        var observation = ServerRow(firstPage, "Other");
        Assert.Contains("状態監視のみ", observation);
        Assert.DoesNotContain("版を表示", observation);
        Assert.DoesNotContain("<button", observation);
        var settings = WebUtility.HtmlDecode(await owner.GetStringAsync($"/Servers/{target.ServerId}", timeout.Token));
        Assert.Contains("既存システムのサーバーID（任意） <input name=\"runtimeServerId\"", settings);
        Assert.Contains(">設定を保存</button>", settings);
        Assert.Contains("操作受付が稼働して Agent が Control に接続している必要があります。", settings);
        var csrf = WebUtility.HtmlDecode(Regex.Match(firstPage, "name=\"__RequestVerificationToken\"[^>]*value=\"([^\"]+)\"").Groups[1].Value);
        var startKey = Guid.NewGuid();

        using (var scope = fixture.Services.CreateScope())
        {
            var db = scope.ServiceProvider.GetRequiredService<ControlDbContext>();
            var reservation = new ControlReservation
            {
                ResourceKey = ReservationService.ServerKey(target.ServerId), ReservationId = Guid.NewGuid(),
                OwnerWorkflowId = Guid.NewGuid(), State = ReservationStatus.Prepared
            };
            db.Reservations.Add(reservation);
            await db.SaveChangesAsync(timeout.Token);
            var held = ServerRow(await owner.GetStringAsync("/Servers", timeout.Token), "Dev2");
            Assert.Contains("disabled", Button(held, "Start"));
            using var rejected = await SubmitAsync(target, Guid.NewGuid(), "Start", csrf);
            Assert.Equal(HttpStatusCode.Redirect, rejected.StatusCode);
            Assert.Empty(actions);
            db.Reservations.Remove(reservation);
            await db.SaveChangesAsync(timeout.Token);
        }

        using (var response = await SubmitAsync(target, startKey, "Start", null))
            Assert.Equal(HttpStatusCode.BadRequest, response.StatusCode);
        using (var response = await SubmitAsync(other, startKey, "Start", csrf))
            Assert.Equal(HttpStatusCode.NotFound, response.StatusCode);
        using (var response = await SubmitAsync(target, startKey, "Start", csrf))
            Assert.Equal(HttpStatusCode.Redirect, response.StatusCode);
        Assert.Contains("Dev2の起動を受け付けました", WebUtility.HtmlDecode(await owner.GetStringAsync("/Servers", timeout.Token)));

        using (var response = await SubmitAsync(target, startKey, "Start", csrf))
            Assert.Equal(HttpStatusCode.Redirect, response.StatusCode);
        using (var response = await SubmitAsync(target, startKey, "Stop", csrf))
            Assert.Equal(HttpStatusCode.Redirect, response.StatusCode);
        Assert.Equal(new[] { Dev2InteractiveAction.Start }, actions);

        state = Dev2InteractiveResult.ReadyToStop;
        var running = ServerRow(await owner.GetStringAsync("/Servers", timeout.Token), "Dev2");
        Assert.Contains("稼働中。正常停止できます。", running);
        Assert.Contains("state-badge is-pending\">起動中<", running);
        Assert.Contains("disabled", Button(running, "Start"));
        Assert.DoesNotContain("disabled", Button(running, "Stop"));
        using (var response = await SubmitAsync(target, Guid.NewGuid(), "Stop", csrf))
            Assert.Equal(HttpStatusCode.Redirect, response.StatusCode);
        Assert.Equal(new[] { Dev2InteractiveAction.Start, Dev2InteractiveAction.Stop }, actions);

        state = Dev2InteractiveResult.Unavailable;
        var unavailable = ServerRow(await owner.GetStringAsync("/Servers", timeout.Token), "Dev2");
        Assert.Contains("state-badge is-warning\">確認不能<", unavailable);
        Assert.Contains("起動・停止を利用できません。DEV-01 のサインインと接続を確認してください。", unavailable);
        Assert.Contains("disabled", Button(unavailable, "Start"));
        Assert.Contains("disabled", Button(unavailable, "Stop"));

        async Task<InventoryServer> CreateServerAsync(string key, string displayName, string directory, int port, bool observeOnly = true)
        {
            var config = new ServerConfig
            {
                ServerId = Guid.NewGuid(), HostId = host.HostId, Revision = 1, Kind = ServerKind.Java, ListenPort = port,
                ManagedRootId = fixture.Resources.Roots.Single().Id, ExecutableId = fixture.Resources.Executables.Single().Id,
                ServerDirectory = directory, ObserveOnly = observeOnly
            };
            return await fixture.OwnerApiAsync<InventoryServer>(owner, HttpMethod.Post, "/api/control/v1/servers",
                new ServerCreateRequest(host.HostId, key, displayName, config), create: true);
        }

        async Task<HttpResponseMessage> SubmitAsync(InventoryServer targetServer, Guid key, string action, string? token)
        {
            var fields = new Dictionary<string, string>
            {
                ["serverId"] = targetServer.ServerId.ToString(), ["requestKey"] = key.ToString(),
                ["configRevision"] = targetServer.DesiredRevision.ToString(), ["kind"] = action
            };
            if (token != null) fields.Add("__RequestVerificationToken", token);
            using var request = new HttpRequestMessage(HttpMethod.Post, "/Servers?handler=OperateDev2") { Content = new FormUrlEncodedContent(fields) };
            request.Headers.Add("Origin", fixture.Origin.GetLeftPart(UriPartial.Authority));
            return await owner.SendAsync(request, timeout.Token);
        }

        static string ServerRow(string page, string displayName) => Assert.Single(Regex.Matches(WebUtility.HtmlDecode(page), "<tr>.*?</tr>", RegexOptions.Singleline),
            candidate => candidate.Value.Contains($"<strong>{displayName}</strong>", StringComparison.Ordinal)).Value;
        static string ActionLinks(string row) => Assert.Single(Regex.Matches(row, "<div class=\"server-action-links\">.*?</div>", RegexOptions.Singleline)).Value;
        static string Button(string row, string action) => Assert.Single(Regex.Matches(row, "<button[^>]*>"),
            candidate => candidate.Value.Contains($"value=\"{action}\"", StringComparison.Ordinal)).Value;
    }
}
