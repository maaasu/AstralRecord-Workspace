using System.Text.Json;
using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Hubs;
using AstralRecordControl.Web.Inventory;
using AstralRecordControl.Web.Pages.Shared;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordControl.Web.Pages.Servers;

[Authorize(Policy = "OwnerOnly")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class EditModel(ControlDbContext db, InventoryStore store, InventoryNotifier notifier, IConfiguration configuration) : PageModel
{
    public InventoryServer Server { get; private set; } = null!;
    public ServerConfig Config { get; private set; } = null!;
    public HostResources Resources { get; private set; } = new();
    public bool Dev2Interactive { get; private set; }
    public bool Dev2LogsAvailable { get; private set; }
    public bool Dev2ScheduleTarget { get; private set; }
    public InventoryEnvironment[] Environments { get; private set; } = [];
    public string? Error { get; private set; }
    public ServerUpdateRequest? Submitted { get; private set; }
    public async Task<IActionResult> OnGetAsync(Guid serverId) => await LoadAsync(serverId) ? Page() : NotFound();
    public async Task<IActionResult> OnPostAsync(Guid serverId, long revision, string displayName, Guid? environmentId, string? runtimeServerId, Guid managedRootId, Guid executableId, string? serverDirectory, string? arguments, string? stopCommand, int? listenPort, int? stopTimeoutSeconds, bool observeOnly)
    {
        if (!await LoadAsync(serverId)) return NotFound();
        ServerUpdateRequest? update = null;
        try
        {
            if (!ModelState.IsValid) throw new InventoryFault(400, "InvalidInput");
            var config = Config with { Revision = checked(revision + 1), ListenPort = listenPort, ObserveOnly = Config.ObserveOnly || observeOnly };
            if (!config.ObserveOnly)
            {
                config = config with
                {
                    ManagedRootId = managedRootId, ExecutableId = executableId,
                    ServerDirectory = serverDirectory ?? "", StopCommand = stopCommand ?? "",
                    ArgumentList = string.IsNullOrEmpty(arguments) ? [] : arguments.Replace("\r\n", "\n").Split('\n'),
                    StopTimeoutSeconds = stopTimeoutSeconds ?? Config.StopTimeoutSeconds
                };
            }
            update = new(displayName, config.ObserveOnly ? Server.EnvironmentId : environmentId, runtimeServerId, config);
            var row = await store.UpdateServerAsync(serverId, update, revision, ControlJson.Serialize(config));
            await notifier.InventoryChangedAsync(row.HostId); return RedirectToPage(new { serverId });
        }
        catch (InventoryFault fault) when (fault.Code is "ReservationConflict" or "StateConflict")
        {
            Error = fault.Code switch
            {
                "ReservationConflict" => "保守または運転操作が対象を使用中です。完了後に設定を保存してください。入力内容を保持しています。",
                _ when Config.ObserveOnly && Config.ListenPort != listenPort => "定期再起動・予約を無効にして、変更が適用されてから待受ポートを変更してください。",
                _ when observeOnly => "このサーバーは状態監視のみに切り替えられません。設定の適用記録や保守、予約を確認してください。",
                _ => "Environmentを変更するにはサーバーを正常停止し、停止状態を確認してください。入力内容を保持しています。"
            };
            Submitted = update;
            return Page();
        }
        catch (Exception exception) when (exception is InventoryFault or ArgumentException or JsonException or OverflowException)
        {
            Error = exception.Message;
            await LoadAsync(serverId);
            return Page();
        }
    }
    private async Task<bool> LoadAsync(Guid serverId)
    {
        var row = await db.Servers.AsNoTracking().SingleOrDefaultAsync(x => x.ServerId == serverId);
        if (row == null) return false;
        Server = row; Config = ControlJson.Deserialize<ServerConfig>(row.DesiredConfigJson);
        var host = await store.HostAsync(row.HostId);
        Resources = ControlJson.Deserialize<HostResources>(host.ResourcesJson);
        Dev2LogsAvailable = ProcessControlAvailability.SupportsDev2Logs(row, Config, host);
        Dev2ScheduleTarget = ProcessControlAvailability.IsDev2External(row, Config, host);
        Dev2Interactive = ProcessControlAvailability.SupportsDev2Interactive(row, Config, host,
            configuration.GetValue<bool>("Control:EnableProcessControl"));
        Environments = await db.Environments.AsNoTracking().OrderBy(x => x.EnvironmentKey).ToArrayAsync(); return true;
    }
}
