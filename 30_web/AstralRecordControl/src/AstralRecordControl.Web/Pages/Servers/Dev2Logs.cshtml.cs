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
public sealed class Dev2LogsModel(ControlDbContext db, IAgentOperationTransport agents) : PageModel
{
    public InventoryServer Server { get; private set; } = null!;
    public string? RequestedRun { get; private set; }
    public Dev2ServerLogsSnapshot? Snapshot { get; private set; }

    public async Task<IActionResult> OnGetAsync(Guid serverId, string? runId)
    {
        var error = await LoadAsync(serverId, runId);
        if (error != null) return error;
        return Page();
    }

    public async Task<IActionResult> OnGetSnapshotAsync(Guid serverId, string? runId)
    {
        var error = await LoadAsync(serverId, runId);
        if (error != null) return error;
        if (Snapshot == null) return StatusCode(503);
        return new JsonResult(Snapshot);
    }

    private async Task<IActionResult?> LoadAsync(Guid serverId, string? runId)
    {
        if (!ModelState.IsValid || runId != null && !Dev2ServerLogsProtocol.IsRunId(runId)) return BadRequest();
        var token = HttpContext.RequestAborted;
        var server = await db.Servers.AsNoTracking().SingleOrDefaultAsync(row => row.ServerId == serverId, token);
        if (server == null) return NotFound();
        var host = await db.Hosts.AsNoTracking().SingleOrDefaultAsync(row => row.HostId == server.HostId, token);
        var config = ControlJson.Deserialize<ServerConfig>(server.DesiredConfigJson);
        if (host == null || !ProcessControlAvailability.IsDev2External(server, config, host)) return NotFound();
        Server = server;
        RequestedRun = runId;
        Snapshot = await agents.ReadDev2ServerLogsAsync(host, runId, token);
        return null;
    }

    public static string FormatRunId(string runId) => DateTime.ParseExact(runId, "yyyyMMdd-HHmmss-fff", CultureInfo.InvariantCulture)
        .ToString("yyyy/MM/dd HH:mm:ss.fff", CultureInfo.InvariantCulture);
}
