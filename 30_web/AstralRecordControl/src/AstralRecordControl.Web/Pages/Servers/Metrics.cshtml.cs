using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Inventory;
using AstralRecordControl.Web.Pages.Shared;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordControl.Web.Pages.Servers;

[Authorize(Policy = "OwnerOnly")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class MetricsModel(ControlDbContext db, TimeProvider? clock = null) : PageModel
{
    public InventoryServer Server { get; private set; } = null!;
    public HostConnectionState ConnectionState { get; private set; } = HostConnectionState.Offline;
    public ProcessState? ProcessState { get; private set; }
    public ControlDisplay.RuntimeStatus ServerStatus { get; private set; } = new("確認不能", "is-warning", "状態を取得できません", null);
    public async Task<IActionResult> OnGetAsync(Guid serverId)
    {
        Server = await db.Servers.AsNoTracking().SingleOrDefaultAsync(s => s.ServerId == serverId)
            ?? throw new InventoryFault(404, "NotFound");
        if (ControlJson.Deserialize<ServerConfig>(Server.DesiredConfigJson).ObserveOnly)
            return RedirectToPage("Edit", new { serverId });
        var host = await db.Hosts.AsNoTracking().SingleAsync(h => h.HostId == Server.HostId);
        ConnectionState = host.ConnectionState;
        var runtime = host.ConnectionState == HostConnectionState.Online
            ? ControlJson.Deserialize<ServerRuntimeSnapshot[]>(host.RuntimeSnapshotJson)
                .SingleOrDefault(s => s.ServerId == serverId)
            : null;
        ProcessState = runtime?.ProcessState;
        ServerStatus = ControlDisplay.ServerState(host, runtime, (clock ?? TimeProvider.System).GetUtcNow());
        return Page();
    }
}
