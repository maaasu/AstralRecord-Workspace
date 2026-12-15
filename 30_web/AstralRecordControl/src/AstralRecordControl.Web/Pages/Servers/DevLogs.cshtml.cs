using System.Globalization;
using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Operations;
using AstralRecordControl.Web.Pages.Shared;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordControl.Web.Pages.Servers;

[Authorize(Policy = "OwnerOnly")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class DevLogsModel(ControlDbContext db, IAgentOperationTransport agents, TimeProvider? clock = null, IConfiguration? configuration = null) : PageModel
{
    public InventoryServer Server { get; private set; } = null!;
    public string? RequestedRun { get; private set; }
    public DevServerLogsSnapshot? Snapshot { get; private set; }
    public ControlDisplay.RuntimeStatus ServerStatus { get; private set; } = new("確認不能", "is-warning", "状態を取得できません", null);

    public async Task<IActionResult> OnGetAsync(Guid serverId, string? runId)
    {
        var error = await LoadAsync(serverId, runId, includeStatus: true);
        if (error != null) return error;
        return Page();
    }

    public async Task<IActionResult> OnGetSnapshotAsync(Guid serverId, string? runId)
    {
        var error = await LoadAsync(serverId, runId, includeStatus: false);
        if (error != null) return error;
        if (Snapshot == null) return StatusCode(503);
        return new JsonResult(Snapshot);
    }

    public async Task<IActionResult> OnGetStatusAsync(Guid serverId)
    {
        var token = HttpContext.RequestAborted;
        var resolved = await ResolveTargetAsync(serverId, token);
        if (resolved is null) return NotFound();
        var (server, config, host) = resolved.Value;
        var status = await ComputeStatusAsync(server, config, host, token);
        return new JsonResult(new
        {
            label = status.Label,
            cssClass = status.CssClass,
            barState = ControlDisplay.StatusBarState(status.CssClass),
            detail = status.Detail
        });
    }

    private async Task<(InventoryServer Server, ServerConfig Config, InventoryHost Host)?> ResolveTargetAsync(Guid serverId, CancellationToken token)
    {
        var server = await db.Servers.AsNoTracking().SingleOrDefaultAsync(row => row.ServerId == serverId, token);
        if (server == null) return null;
        var host = await db.Hosts.AsNoTracking().SingleOrDefaultAsync(row => row.HostId == server.HostId, token);
        var config = ControlJson.Deserialize<ServerConfig>(server.DesiredConfigJson);
        if (host == null || !ProcessControlAvailability.IsDevExternal(server, config, host)) return null;
        return (server, config, host);
    }

    private async Task<IActionResult?> LoadAsync(Guid serverId, string? runId, bool includeStatus)
    {
        if (!ModelState.IsValid || runId != null && !DevServerLogsProtocol.IsRunId(runId)) return BadRequest();
        var token = HttpContext.RequestAborted;
        var resolved = await ResolveTargetAsync(serverId, token);
        if (resolved is null) return NotFound();
        var (server, config, host) = resolved.Value;
        Server = server;
        RequestedRun = runId;
        Snapshot = await agents.ReadDevServerLogsAsync(host, runId, token);
        if (includeStatus)
            ServerStatus = await ComputeStatusAsync(server, config, host, token);
        return null;
    }

    private async Task<ControlDisplay.RuntimeStatus> ComputeStatusAsync(InventoryServer server, ServerConfig config, InventoryHost host, CancellationToken token)
    {
        var hostOnline = ProcessControlAvailability.HasCurrentReport(host, (clock ?? TimeProvider.System).GetUtcNow());
        var observed = config.ListenPort is int port ? await agents.ObserveExternalJavaAsync(host, port, token) : null;
        var devInteractive = server.ServerKey is "dev" or "dev2"
            && ProcessControlAvailability.SupportsDevInteractive(server, config, host, configuration?.GetValue<bool>("Control:EnableProcessControl") == true);
        if (!devInteractive) return ControlDisplay.ExternalJavaState(observed);

        var activeReservations = await ProcessControlAvailability.ActiveReservations(db).ToArrayAsync(token);
        var devState = ProcessControlAvailability.ConflictingReservations(server, config, activeReservations).Any()
            ? DevInteractiveResult.Busy
            : await agents.ControlDevAsync(host, DevInteractiveAction.GetState, token);
        return ControlDisplay.DevInteractiveState(devState, observed, hostOnline);
    }

    public static string FormatRunId(string runId) => DateTime.ParseExact(runId, "yyyyMMdd-HHmmss-fff", CultureInfo.InvariantCulture)
        .ToString("yyyy/MM/dd HH:mm:ss.fff", CultureInfo.InvariantCulture);
}
