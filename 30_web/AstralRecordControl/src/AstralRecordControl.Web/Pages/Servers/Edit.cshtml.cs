using System.Text.Json;
using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using AstralRecordControl.Web.Hubs;
using AstralRecordControl.Web.Inventory;
using AstralRecordControl.Web.Operations;
using AstralRecordControl.Web.Pages.Shared;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordControl.Web.Pages.Servers;

[Authorize(Policy = "OwnerOnly")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class EditModel(ControlDbContext db, InventoryStore store, InventoryNotifier notifier, IConfiguration configuration, TimeProvider? clock = null, IAgentOperationTransport? agents = null) : PageModel
{
    public InventoryServer Server { get; private set; } = null!;
    public ServerConfig Config { get; private set; } = null!;
    public HostResources Resources { get; private set; } = new();
    public ControlDisplay.RuntimeStatus ServerStatus { get; private set; } = new("確認不能", "is-warning", "状態を取得できません", null);
    public bool DevInteractive { get; private set; }
    public bool DevLogsAvailable { get; private set; }
    public bool DevScheduleTarget { get; private set; }
    public InventoryEnvironment[] Environments { get; private set; } = [];
    public string? Error { get; private set; }
    public ServerUpdateRequest? Submitted { get; private set; }
    public async Task<IActionResult> OnGetAsync(Guid serverId) => await LoadAsync(serverId, includeStatus: true) ? Page() : NotFound();
    public async Task<IActionResult> OnPostAsync(Guid serverId, long revision, string displayName, Guid? environmentId, string? runtimeServerId, Guid managedRootId, Guid executableId, string? serverDirectory, string? arguments, string? stopCommand, int? listenPort, int? stopTimeoutSeconds, bool observeOnly)
    {
        if (!await LoadAsync(serverId, includeStatus: false)) return NotFound();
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
            await LoadAsync(serverId, includeStatus: true);
            return Page();
        }
        catch (Exception exception) when (exception is InventoryFault or ArgumentException or JsonException or OverflowException)
        {
            Error = exception.Message;
            await LoadAsync(serverId, includeStatus: true);
            return Page();
        }
    }
    private async Task<bool> LoadAsync(Guid serverId, bool includeStatus)
    {
        var row = await db.Servers.AsNoTracking().SingleOrDefaultAsync(x => x.ServerId == serverId);
        if (row == null) return false;
        Server = row; Config = ControlJson.Deserialize<ServerConfig>(row.DesiredConfigJson);
        var host = await store.HostAsync(row.HostId);
        Resources = ControlJson.Deserialize<HostResources>(host.ResourcesJson);
        DevLogsAvailable = ProcessControlAvailability.SupportsDevLogs(row, Config, host);
        DevScheduleTarget = ProcessControlAvailability.IsDevExternal(row, Config, host);
        DevInteractive = ProcessControlAvailability.SupportsDevInteractive(row, Config, host,
            configuration.GetValue<bool>("Control:EnableProcessControl"));
        if (includeStatus)
        {
            var now = (clock ?? TimeProvider.System).GetUtcNow();
            if (Config.ObserveOnly)
            {
                var token = HttpContext?.RequestAborted ?? CancellationToken.None;
                var observed = agents is not null && Config.ListenPort is int port ? await agents.ObserveExternalJavaAsync(host, port, token) : null;
                if (DevInteractive)
                {
                    var active = await ProcessControlAvailability.ActiveReservations(db).ToArrayAsync(token);
                    var devState = ProcessControlAvailability.ConflictingReservations(row, Config, active).Any()
                        ? DevInteractiveResult.Busy
                        : agents is not null ? await agents.ControlDevAsync(host, DevInteractiveAction.GetState, token) : DevInteractiveResult.Unavailable;
                    ServerStatus = ControlDisplay.DevInteractiveState(devState, observed, ProcessControlAvailability.HasCurrentReport(host, now));
                }
                else
                {
                    ServerStatus = ControlDisplay.ExternalJavaState(observed);
                }
            }
            else
            {
                var runtime = ControlJson.Deserialize<ServerRuntimeSnapshot[]>(host.RuntimeSnapshotJson)
                    .SingleOrDefault(x => x.ServerId == row.ServerId);
                ServerStatus = ControlDisplay.ServerState(host, runtime, now);
            }
        }
        Environments = await db.Environments.AsNoTracking().OrderBy(x => x.EnvironmentKey).ToArrayAsync(); return true;
    }
}
