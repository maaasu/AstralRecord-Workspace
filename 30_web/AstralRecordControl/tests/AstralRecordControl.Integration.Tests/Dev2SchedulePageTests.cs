using System.Net;
using System.Net.Http.Headers;
using System.Text.Json;
using System.Text.RegularExpressions;
using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Inventory;
using Microsoft.AspNetCore.Http.Connections;
using Microsoft.AspNetCore.SignalR.Client;
using Microsoft.Extensions.DependencyInjection;
using Xunit;

namespace AstralRecordControl.Integration.Tests;

public sealed partial class LiveTransportTests
{
    [Fact]
    public async Task Dev2ScheduleUsesTheExistingPageInventoryAcknowledgementAndRunNowHistory()
    {
        await using var fixture = await LiveFixture.StartAsync(enableProcessControl: true, enableSchedules: true);
        using var owner = fixture.CreateClient(fixture.OwnerCookies);
        await fixture.LoginOwnerAsync(owner);
        var host = await fixture.OwnerApiAsync<InventoryHost>(owner, HttpMethod.Post, "/api/control/v1/hosts",
            new HostCreateRequest("dev-01", "DEV-01"), create: true);
        var credential = await fixture.OwnerApiAsync<CredentialIssued>(owner, HttpMethod.Post,
            $"/api/control/v1/hosts/{host.HostId}/credentials", new { });
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(40));
        await using var hub = fixture.CreateHub(ControlProtocol.AgentHubPath, HttpTransportType.WebSockets, credential.Token);
        await hub.StartAsync(timeout.Token);
        var runnerEpoch = Guid.NewGuid();
        var hello = await Invoke<HelloAck>(hub, "Hello", new AgentHello
        {
            AgentVersion = "dev2-schedule-fixture", AgentStoreId = Guid.NewGuid(), RunnerEpoch = runnerEpoch, LocalResources = fixture.Resources,
            Capabilities = ["P0.Inventory", "P1.Operations", "P1.LegacyGate", "P3.Schedules",
                Dev2InteractiveProtocol.Capability, Dev2InteractiveProtocol.SchedulesCapability, Dev2ServerLogsProtocol.Capability]
        }, timeout.Token);
        await Invoke<ReconcileAck>(hub, "Reconcile", new ReconcileRequest { ConnectionEpoch = hello.ConnectionEpoch, RunnerEpoch = runnerEpoch }, timeout.Token);

        var dev2 = await CreateServer("dev2", "99_Dev", Dev2InteractiveProtocol.ListenPort);
        var other = await CreateServer("other-observed", "other", 25575);
        var managed = await CreateServer("managed-java", "managed", 25576, false);
        var path = $"/Servers/{dev2.ServerId}/Schedules";
        var logsPath = $"/Servers/{dev2.ServerId}/GameLogs";
        Assert.Contains(path, await owner.GetStringAsync($"/Servers/{dev2.ServerId}", timeout.Token));
        Assert.Contains(path, await owner.GetStringAsync(logsPath, timeout.Token));
        var page = await owner.GetStringAsync(path, timeout.Token);
        Assert.Contains(logsPath, page);
        Assert.DoesNotContain("name=\"StepsJson\"", page);
        Assert.DoesNotContain("disabled>保存</button>", page);
        using (var otherPage = await owner.GetAsync($"/Servers/{other.ServerId}/Schedules", timeout.Token))
        {
            Assert.Equal(HttpStatusCode.Redirect, otherPage.StatusCode);
            Assert.Equal($"/Servers/{other.ServerId}", otherPage.Headers.Location?.OriginalString);
        }
        using (var saved = await PostForm(path + "?handler=Save", page, new()
        {
            ["RequestKey"] = Guid.NewGuid().ToString(), ["Preset"] = "DailyRestart", ["DailyTime"] = "05:23",
            ["TimeZoneId"] = "Asia/Tokyo", ["Enabled"] = "true"
        }))
            Assert.Equal(HttpStatusCode.Redirect, saved.StatusCode);

        using var agent = fixture.CreateClient();
        agent.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", credential.Token);
        agent.DefaultRequestHeaders.Add("X-Control-Connection-Epoch", hello.ConnectionEpoch.ToString());
        var envelope = await ReadInventory();
        var portConfig = ControlJson.Deserialize<ServerConfig>(dev2.DesiredConfigJson) with
        {
            Revision = dev2.DesiredRevision + 1, ListenPort = 25577
        };
        var portChange = new ServerUpdateRequest(dev2.DisplayName, dev2.EnvironmentId, dev2.RuntimeServerId, portConfig);
        var settingsApi = $"/api/control/v1/servers/{dev2.ServerId}";
        await fixture.OwnerApiAsync<JsonElement>(owner, HttpMethod.Put, settingsApi, portChange,
            match: dev2.DesiredRevision, expectedStatus: HttpStatusCode.Conflict);
        var snapshot = InventoryValidation.ReadEnvelope(envelope, host.HostId);
        Assert.DoesNotContain(snapshot.Servers, server => server.ServerId == dev2.ServerId);
        var definition = ScheduleValidation.Read(Assert.Single(snapshot.Schedules));
        Assert.Equal(ScheduleExecutionTarget.Dev2Interactive, definition.ExecutionTarget);
        Assert.Equal("23 5 * * *", definition.Trigger.Expression);
        Assert.Equal(OperationKind.Restart, Assert.Single(definition.Template.Steps).Kind);
        Assert.Contains("反映待ち", WebUtility.HtmlDecode(await owner.GetStringAsync(path, timeout.Token)));
        var endpoint = "/api/control/v1/schedules";
        var manualPath = $"{endpoint}/{definition.ScheduleId}/run-now";
        await fixture.OwnerApiAsync<JsonElement>(owner, HttpMethod.Post, manualPath, new { }, create: true, expectedStatus: HttpStatusCode.Conflict);
        await fixture.OwnerApiAsync<JsonElement>(owner, HttpMethod.Post, endpoint,
            definition with { ScheduleId = Guid.NewGuid(), ServerId = other.ServerId }, create: true, expectedStatus: HttpStatusCode.Conflict);
        await fixture.OwnerApiAsync<JsonElement>(owner, HttpMethod.Post, endpoint,
            definition with { ScheduleId = Guid.NewGuid(), ServerId = managed.ServerId }, create: true, expectedStatus: HttpStatusCode.Conflict);
        await fixture.OwnerApiAsync<JsonElement>(owner, HttpMethod.Post, endpoint, definition with
        {
            ScheduleId = Guid.NewGuid(), ExecutionTarget = ScheduleExecutionTarget.Runner,
            Template = new() { Steps = [new() { StepKey = "stop", Kind = OperationKind.Stop }] }
        }, create: true, expectedStatus: HttpStatusCode.BadRequest);

        await Acknowledge(envelope);
        var manualId = Guid.NewGuid();
        ScheduleOccurrenceReport? received = null;
        hub.On<RunScheduleNowRequest, RunScheduleNowResponse>("RunScheduleNow", request =>
        {
            Assert.Equal(new RunScheduleNowRequest(hello.ConnectionEpoch, definition.ScheduleId, definition.Revision, manualId), request);
            var now = DateTimeOffset.UtcNow;
            var workflow = ScheduleIdentity.Uuid5(manualId, "workflow");
            received = new ScheduleOccurrenceReport
            {
                ScheduleId = definition.ScheduleId, HostId = host.HostId, ServerId = dev2.ServerId, Revision = definition.Revision,
                ScheduledAtUtc = now, UpdatedAtUtc = now, Manual = true, OperationId = manualId, WorkflowId = workflow,
                ReservationId = ScheduleIdentity.Uuid5(manualId, "reservation"), AppliedInventoryRevision = envelope.Revision,
                DefinitionSha256 = ControlProtocol.Hash(ControlJson.Serialize(definition)), Status = ScheduleOccurrenceStatus.Failed,
                ErrorCode = "Dev2InteractiveUnavailable"
            };
            return new RunScheduleNowResponse(received, null);
        });
        var applied = await owner.GetStringAsync(path, timeout.Token);
        Assert.Contains("適用済み", WebUtility.HtmlDecode(applied));
        using (var heldScope = fixture.Services.CreateScope())
        {
            var db = heldScope.ServiceProvider.GetRequiredService<ControlDbContext>();
            var reservation = new ControlReservation
            {
                ResourceKey = $"server:{dev2.ServerId:D}", ReservationId = Guid.NewGuid(),
                OwnerWorkflowId = Guid.NewGuid(), State = ReservationStatus.Prepared
            };
            db.Reservations.Add(reservation);
            await db.SaveChangesAsync(timeout.Token);
            await fixture.OwnerApiAsync<JsonElement>(owner, HttpMethod.Post, manualPath, new { }, create: true, expectedStatus: HttpStatusCode.Conflict);
            Assert.Null(received);
            db.Reservations.Remove(reservation);
            await db.SaveChangesAsync(timeout.Token);
        }
        using (var ran = await PostForm($"{path}?handler=RunNow&scheduleId={definition.ScheduleId}", applied,
            new() { ["RequestKey"] = manualId.ToString() }))
            Assert.Equal(HttpStatusCode.Redirect, ran.StatusCode);
        var history = WebUtility.HtmlDecode(await owner.GetStringAsync(path, timeout.Token));
        Assert.Contains("DEV-01 の操作受付に接続できませんでした", history);
        Assert.Contains("失敗", history);
        Assert.Contains(manualId.ToString(), history);

        using var scope = fixture.Services.CreateScope();
        var store = scope.ServiceProvider.GetRequiredService<InventoryStore>();
        var conflict = await Assert.ThrowsAsync<InventoryFault>(() => store.WriteAsync(async () =>
        {
            await store.StageScheduleReportAsync(host.HostId, Assert.IsType<ScheduleOccurrenceReport>(received) with { Fence = 1 });
            return true;
        }));
        Assert.Equal("OperationConflict", conflict.Code);

        await fixture.OwnerApiAsync<ScheduleDefinition>(owner, HttpMethod.Put, $"{endpoint}/{definition.ScheduleId}",
            definition with { Revision = definition.Revision + 1, Enabled = false }, match: definition.Revision);
        await fixture.OwnerApiAsync<JsonElement>(owner, HttpMethod.Put, settingsApi, portChange,
            match: dev2.DesiredRevision, expectedStatus: HttpStatusCode.Conflict);
        await Acknowledge(await ReadInventory());
        var amended = await fixture.OwnerApiAsync<InventoryServer>(owner, HttpMethod.Put, settingsApi, portChange, match: dev2.DesiredRevision);
        Assert.Equal(portConfig.ListenPort, ControlJson.Deserialize<ServerConfig>(amended.DesiredConfigJson).ListenPort);

        async Task<InventoryEnvelope> ReadInventory() =>
            ControlJson.Deserialize<InventoryEnvelope>(await agent.GetStringAsync("/api/agent/v1/inventory", timeout.Token));

        Task Acknowledge(InventoryEnvelope inventory) =>
            hub.InvokeAsync("InventoryApplied", new InventoryApplied(hello.ConnectionEpoch, inventory.Revision, inventory.Sha256, true), timeout.Token);

        async Task<InventoryServer> CreateServer(string key, string directory, int port, bool observeOnly = true)
        {
            var config = new ServerConfig
            {
                ServerId = Guid.NewGuid(), HostId = host.HostId, Revision = 1, Kind = ServerKind.Java, ListenPort = port,
                ManagedRootId = fixture.Resources.Roots.Single().Id, ExecutableId = fixture.Resources.Executables.Single().Id,
                ServerDirectory = directory, ObserveOnly = observeOnly
            };
            return await fixture.OwnerApiAsync<InventoryServer>(owner, HttpMethod.Post, "/api/control/v1/servers",
                new ServerCreateRequest(host.HostId, key, key, config), create: true);
        }

        async Task<HttpResponseMessage> PostForm(string url, string html, Dictionary<string, string> fields)
        {
            var token = Regex.Match(html, "name=\"__RequestVerificationToken\"[^>]*value=\"([^\"]+)\"");
            Assert.True(token.Success);
            fields["__RequestVerificationToken"] = WebUtility.HtmlDecode(token.Groups[1].Value);
            using var request = new HttpRequestMessage(HttpMethod.Post, url) { Content = new FormUrlEncodedContent(fields) };
            request.Headers.Add("Origin", fixture.Origin.GetLeftPart(UriPartial.Authority));
            return await owner.SendAsync(request, timeout.Token);
        }
    }
}
