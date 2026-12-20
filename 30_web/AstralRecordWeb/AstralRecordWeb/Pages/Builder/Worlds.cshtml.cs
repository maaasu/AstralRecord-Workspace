using System.Net;
using System.Security.Claims;
using AstralRecordWeb.Models;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;

namespace AstralRecordWeb.Pages.Builder;

[Authorize(Policy = "BuilderOrAdmin")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class WorldsModel(BuildTicketApiClient apiClient) : PageModel
{
    public BuilderWorldsOverviewResponse? Overview { get; private set; }
    public BuilderOnlinePresenceResponse Presence { get; private set; } = new(false, null, null);
    public string? ErrorMessage { get; private set; }
    [TempData] public string? StatusMessage { get; set; }
    [TempData] public string? ActionErrorMessage { get; set; }

    [BindProperty] public CreateForm Input { get; set; } = new();

    public sealed class CreateForm
    {
        public string DisplayName { get; set; } = string.Empty;
        public string? WorldId { get; set; }
        public string? Description { get; set; }
        public string GeneratorType { get; set; } = "SUPERFLAT";
        public string Dimension { get; set; } = "OVERWORLD";
        public string? SeedText { get; set; }
        public string FlatPreset { get; set; } = "CLASSIC";
        public string? FlatLayers { get; set; }
        public string? SourceWorldId { get; set; }
        public bool DaylightCycle { get; set; }
        public int FixedTime { get; set; } = 6000;
        public string Weather { get; set; } = "CLEAR";
        public double? SpawnX { get; set; }
        public double? SpawnY { get; set; }
        public double? SpawnZ { get; set; }
        public bool TeleportCreator { get; set; } = true;
    }

    public async Task<IActionResult> OnGetAsync(CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var overviewTask = apiClient.GetWorldsOverviewAsync(actor, ct);
        var presenceTask = apiClient.GetPresenceAsync(actor, ct);
        await Task.WhenAll(overviewTask, presenceTask);

        var (status, overview, error) = overviewTask.Result;
        if (status == HttpStatusCode.Forbidden) return Forbid();
        Presence = presenceTask.Result;
        if (overview is null)
        {
            ErrorMessage = error ?? "ワールド一覧を取得できませんでした。";
            return Page();
        }
        Overview = overview;
        return Page();
    }

    public async Task<IActionResult> OnPostCreateAsync(CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        long? parsedSeed = null;
        if (!string.IsNullOrWhiteSpace(Input.SeedText))
        {
            if (long.TryParse(Input.SeedText.Trim(), out var numericSeed))
                parsedSeed = numericSeed;
            else
                parsedSeed = StringSeedHash(Input.SeedText.Trim());
        }

        var req = new CreateTemporaryWorldRequest
        {
            WorldId = Input.WorldId,
            DisplayName = Input.DisplayName,
            Description = Input.Description,
            GeneratorType = Input.GeneratorType,
            Dimension = Input.Dimension,
            Seed = parsedSeed,
            FlatPreset = Input.FlatPreset,
            FlatLayers = Input.FlatLayers,
            SourceWorldId = Input.SourceWorldId,
            DaylightCycle = Input.DaylightCycle,
            FixedTime = Input.FixedTime,
            Weather = Input.Weather,
            SpawnX = Input.SpawnX,
            SpawnY = Input.SpawnY,
            SpawnZ = Input.SpawnZ,
            TeleportCreator = Input.TeleportCreator,
        };

        var (status, queued, error) = await apiClient.CreateTemporaryWorldAsync(actor, req, ct);
        if (status == HttpStatusCode.Forbidden) return Forbid();
        if (queued is null)
        {
            ActionErrorMessage = error ?? "テンポラリワールドの作成に失敗しました。";
            return RedirectToPage();
        }
        if (!queued.Queued || queued.RequestId is null)
        {
            ActionErrorMessage = queued.Message ?? "開発サーバー（dev）が起動していないため作成できません。";
            return RedirectToPage();
        }

        var finished = await WaitForActionAsync(queued.RequestId.Value, actor, ct);
        if (finished is null)
        {
            StatusMessage = $"テンポラリワールド「{Input.DisplayName}」の作成を要求しました（ID: {queued.WorldId}）。数秒後に再読込して確認してください。";
        }
        else if (finished.Status == "SUCCEEDED")
        {
            StatusMessage = $"テンポラリワールド「{Input.DisplayName}」({finished.ResultWorldId ?? queued.WorldId}) を作成しました。";
        }
        else
        {
            ActionErrorMessage = finished.ErrorMessage ?? "テンポラリワールドの作成に失敗しました。";
        }
        return RedirectToPage();
    }

    public async Task<IActionResult> OnPostCloneAsync(string sourceWorldId, string newDisplayName, string? newWorldId, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var req = new CloneTemporaryWorldRequest
        {
            NewWorldId = newWorldId,
            NewDisplayName = newDisplayName,
            TeleportCreator = false,
        };
        var (status, queued, error) = await apiClient.CloneTemporaryWorldAsync(sourceWorldId, actor, req, ct);
        if (status == HttpStatusCode.Forbidden) return Forbid();
        if (queued is null)
        {
            ActionErrorMessage = error ?? "テンポラリワールドの複製に失敗しました。";
            return RedirectToPage();
        }
        if (!queued.Queued || queued.RequestId is null)
        {
            ActionErrorMessage = queued.Message ?? "開発サーバー（dev）が起動していないため複製できません。";
            return RedirectToPage();
        }

        var finished = await WaitForActionAsync(queued.RequestId.Value, actor, ct);
        if (finished is null)
        {
            StatusMessage = $"「{sourceWorldId}」の複製を要求しました（新ID: {queued.WorldId}）。数秒後に再読込してください。";
        }
        else if (finished.Status == "SUCCEEDED")
        {
            StatusMessage = $"テンポラリワールドを複製しました: {finished.ResultWorldId ?? queued.WorldId}";
        }
        else
        {
            ActionErrorMessage = finished.ErrorMessage ?? "テンポラリワールドの複製に失敗しました。";
        }
        return RedirectToPage();
    }

    public async Task<IActionResult> OnPostDeleteAsync(string worldId, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, queued, error) = await apiClient.DeleteTemporaryWorldAsync(worldId, actor, ct);
        if (status == HttpStatusCode.Forbidden) return Forbid();
        if (queued is null)
        {
            ActionErrorMessage = error ?? "テンポラリワールドの削除に失敗しました。";
            return RedirectToPage();
        }
        if (!queued.Queued || queued.RequestId is null)
        {
            ActionErrorMessage = queued.Message ?? "開発サーバー（dev）が起動していないため削除できません。";
            return RedirectToPage();
        }

        var finished = await WaitForActionAsync(queued.RequestId.Value, actor, ct);
        if (finished is null)
        {
            StatusMessage = $"テンポラリワールド「{worldId}」の削除を要求しました。数秒後に再読込してください。";
        }
        else if (finished.Status == "SUCCEEDED")
        {
            StatusMessage = $"テンポラリワールド「{worldId}」を削除しました。";
        }
        else
        {
            ActionErrorMessage = finished.ErrorMessage ?? "テンポラリワールドの削除に失敗しました。";
        }
        return RedirectToPage();
    }

    public async Task<IActionResult> OnPostTeleportAsync(string worldId, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, result, error) = await apiClient.RequestWorldTeleportAsync(worldId, actor, ct);
        if (status == HttpStatusCode.Forbidden) return Forbid();
        if (result is null)
        {
            ActionErrorMessage = error ?? "テレポート要求を送信できませんでした。";
            return RedirectToPage();
        }
        StatusMessage = $"ワールド「{result.WorldId}」へのテレポートを送信しました（サーバー: {result.ServerId}）。";
        return RedirectToPage();
    }

    public string GeneratorLabel(string? generatorType) => (generatorType ?? string.Empty).ToUpperInvariant() switch
    {
        "VOID" => "ボイド（虚無）",
        "SUPERFLAT" => "スーパーフラット",
        "NOISE" => "簡易ノイズ地形",
        "CLONE" => "複製ワールド",
        _ => generatorType ?? "—",
    };

    public string DimensionLabel(string? dimension) => (dimension ?? string.Empty).ToUpperInvariant() switch
    {
        "THE_NETHER" => "ネザー",
        "THE_END" => "エンド",
        _ => "オーバーワールド",
    };

    public string WorldTypeLabel(string? worldType) => (worldType ?? string.Empty).ToUpperInvariant() switch
    {
        "BASE" => "拠点",
        "HUB" => "ハブ",
        "OVERWORLD" => "オーバーワールド",
        "BOSS_FIELD" => "ボスフィールド",
        "DUNGEON" => "ダンジョン",
        "TEMP" => "テンポラリ",
        _ => worldType ?? "—",
    };

    public string WeatherLabel(string? weather) => (weather ?? string.Empty).ToUpperInvariant() switch
    {
        "RAIN" => "雨",
        "THUNDER" => "雷雨",
        _ => "晴れ",
    };

    public string Jst(DateTimeOffset? utc) =>
        utc.HasValue ? utc.Value.ToOffset(TimeSpan.FromHours(9)).ToString("yyyy/MM/dd HH:mm") : "—";

    private async Task<BuilderWorldActionStatusResponse?> WaitForActionAsync(Guid requestId, Guid actor, CancellationToken ct)
    {
        for (var i = 0; i < 16; i++)
        {
            await Task.Delay(500, ct);
            var (_, action, _) = await apiClient.GetWorldActionAsync(requestId, actor, ct);
            if (action is not null && action.Status is "SUCCEEDED" or "FAILED")
            {
                if (action.Status == "SUCCEEDED")
                {
                    // 次回 sync でスナップショットが更新されるのをわずかに待つ
                    await Task.Delay(600, ct);
                }
                return action;
            }
        }
        return null;
    }

    private static long StringSeedHash(string text)
    {
        // バニラ Minecraft / Java String.hashCode() 互換の 32-bit ハッシュ
        int h = 0;
        foreach (var ch in text) h = unchecked(h * 31 + ch);
        return h;
    }

    private bool TryGetActor(out Guid actor) => Guid.TryParse(User.FindFirstValue(ClaimTypes.NameIdentifier), out actor);
}
