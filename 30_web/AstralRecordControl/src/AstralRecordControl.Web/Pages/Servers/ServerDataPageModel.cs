using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Inventory;
using AstralRecordControl.Web.Pages.Shared;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordControl.Web.Pages.Servers;

public abstract class ServerDataPageModel(ControlDbContext db, IConfiguration configuration, TimeProvider? clock = null) : PageModel
{
    public InventoryServer Server { get; private set; } = null!;
    public ServerConfig Config { get; private set; } = null!;
    public HostResources Resources { get; private set; } = new();
    public ControlDisplay.RuntimeStatus ServerStatus { get; private set; } = new("確認不能", "is-warning", "状態を取得できません", null);
    public bool Enabled { get; private set; }
    public async Task<IActionResult> OnGetAsync(Guid serverId)
    {
        Server = await db.Servers.AsNoTracking().SingleOrDefaultAsync(s => s.ServerId == serverId) ?? throw new InventoryFault(404, "NotFound");
        Config = ControlJson.Deserialize<ServerConfig>(Server.DesiredConfigJson);
        if (Config.ObserveOnly) return RedirectToPage("Edit", new { serverId });
        var host = await db.Hosts.AsNoTracking().SingleAsync(h => h.HostId == Server.HostId);
        Resources = ControlJson.Deserialize<HostResources>(host.ResourcesJson);
        var runtime = ControlJson.Deserialize<ServerRuntimeSnapshot[]>(host.RuntimeSnapshotJson)
            .SingleOrDefault(s => s.ServerId == serverId);
        ServerStatus = ControlDisplay.ServerState(host, runtime, (clock ?? TimeProvider.System).GetUtcNow());
        var capabilities = ControlJson.Deserialize<string[]>(host.CapabilitiesJson);
        Enabled = configuration.GetValue<bool>("Control:EnableProcessControl") && configuration.GetValue<bool>("Control:EnableFileControl") && capabilities.Contains("P2.Files") && capabilities.Contains("P2.Backups") && host.ConnectionState == HostConnectionState.Online;
        return Page();
    }
}
