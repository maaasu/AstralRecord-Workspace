using System.Security.Cryptography;
using System.Text;
using AstralRecordApi.Authentication;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;

namespace AstralRecordApi.Controllers;

/// <summary>ビルダー向けのワールド一覧（マスター・Dev テンポラリ）およびテンポラリワールド操作 API。</summary>
[ApiController]
[Authorize]
[Route("api/builder-worlds")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class BuilderWorldsController(
    IBuildTicketRepository repository,
    IWorldRepository worldRepository,
    INetworkManagementRepository networkManagement,
    IWebAuthRepository webAuth,
    IConfiguration configuration) : ControllerBase
{
    /// <summary>現在 Dev サーバーにロード中のテンポラリワールドおよびマスターワールド一覧を返します。</summary>
    [HttpGet]
    public async Task<IActionResult> GetOverview([FromQuery(Name = "actor_user_uuid")] Guid? actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);

        var (server, snapshots) = repository.GetWorldSnapshots();
        var loadedById = snapshots.ToDictionary(w => w.WorldId, StringComparer.OrdinalIgnoreCase);

        var masterDefinitions = worldRepository.GetAll();
        var masterIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var masterItems = new List<BuilderMasterWorldItem>();

        foreach (var def in masterDefinitions.OrderBy(d => CategoryOrder(d.WorldType)).ThenBy(d => d.Id, StringComparer.OrdinalIgnoreCase))
        {
            masterIds.Add(def.Id);
            var loaded = loadedById.ContainsKey(def.Id);
            var icon = ResolveMasterIcon(def.GuiIconMaterial, def.WorldType);
            masterItems.Add(new BuilderMasterWorldItem(
                def.Id,
                string.IsNullOrWhiteSpace(def.DisplayName) ? def.Id : def.DisplayName,
                def.WorldType,
                def.Description ?? string.Empty,
                icon,
                def.AutoLoad,
                def.InstanceEnabled,
                loaded,
                def.SpawnLocation?.X ?? 0,
                def.SpawnLocation?.Y ?? 64,
                def.SpawnLocation?.Z ?? 0));
        }

        // マスター未定義だが非テンポラリとしてロードされているワールド（挑戦受付など）があれば補完
        foreach (var snap in snapshots.Where(s => !s.IsTemporary && !masterIds.Contains(s.WorldId)))
        {
            masterItems.Add(new BuilderMasterWorldItem(
                snap.WorldId,
                snap.DisplayName,
                snap.Category,
                snap.Description ?? string.Empty,
                ResolveMasterIcon(snap.IconMaterial, snap.Category),
                false,
                false,
                true,
                snap.SpawnX,
                snap.SpawnY,
                snap.SpawnZ));
        }

        var tempItems = snapshots
            .Where(s => s.IsTemporary)
            .OrderByDescending(s => s.CreatedAtUtc ?? DateTimeOffset.MinValue)
            .ThenBy(s => s.WorldId, StringComparer.OrdinalIgnoreCase)
            .Select(s => new BuilderTemporaryWorldItem(
                s.WorldId,
                s.DisplayName,
                s.Description ?? string.Empty,
                ResolveTempIcon(s.IconMaterial, s.GeneratorType, s.Dimension),
                s.GeneratorType ?? BuilderWorldGeneratorType.Superflat,
                s.Dimension ?? BuilderWorldDimension.Overworld,
                s.Seed,
                s.FlatPreset,
                s.FlatLayers,
                s.SourceWorldId,
                s.DaylightCycle,
                s.FixedTime,
                s.Weather,
                s.SpawnX,
                s.SpawnY,
                s.SpawnZ,
                s.CreatedAtUtc,
                server.LastSeenUtc ?? DateTimeOffset.UtcNow))
            .ToArray();

        return Ok(new BuilderWorldsOverviewResponse(
            server.Online,
            server.ServerId,
            server.LastSeenUtc,
            tempItems,
            masterItems));
    }

    /// <summary>Dev サーバー上に新しいテンポラリワールドを作成する要求を登録します。</summary>
    [HttpPost("temp")]
    public async Task<IActionResult> CreateTemporaryWorld(
        [FromQuery(Name = "actor_user_uuid")] Guid? actor,
        [FromBody] CreateTemporaryWorldRequest request)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        try
        {
            var result = repository.QueueCreateTemporaryWorld(actor, request);
            return Ok(result);
        }
        catch (BuildTicketConflictException ex) { return Conflict(new { message = ex.Message }); }
        catch (ArgumentException ex) { return BadRequest(new { message = ex.Message }); }
    }

    /// <summary>既存のテンポラリワールドを複製する要求を登録します。</summary>
    [HttpPost("temp/{worldId}/clone")]
    public async Task<IActionResult> CloneTemporaryWorld(
        string worldId,
        [FromQuery(Name = "actor_user_uuid")] Guid? actor,
        [FromBody] CloneTemporaryWorldRequest request)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        try
        {
            var result = repository.QueueCloneTemporaryWorld(worldId, actor, request);
            return result is null ? NotFound(new { message = "対象のテンポラリワールドが見つかりません。" }) : Ok(result);
        }
        catch (BuildTicketConflictException ex) { return Conflict(new { message = ex.Message }); }
        catch (ArgumentException ex) { return BadRequest(new { message = ex.Message }); }
    }

    /// <summary>指定したテンポラリワールドを削除する要求を登録します。</summary>
    [HttpDelete("temp/{worldId}")]
    public async Task<IActionResult> DeleteTemporaryWorld(
        string worldId,
        [FromQuery(Name = "actor_user_uuid")] Guid? actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        try
        {
            var result = repository.QueueDeleteTemporaryWorld(worldId, actor);
            return result is null ? NotFound(new { message = "対象のテンポラリワールドが見つかりません。" }) : Ok(result);
        }
        catch (ArgumentException ex) { return BadRequest(new { message = ex.Message }); }
    }

    /// <summary>テンポラリワールドの作成・複製・削除要求の処理状態を返します。</summary>
    [HttpGet("actions/{requestId:guid}")]
    public async Task<IActionResult> GetWorldAction(Guid requestId, [FromQuery(Name = "actor_user_uuid")] Guid? actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        var status = repository.GetWorldAction(requestId);
        return status is null ? NotFound() : Ok(status);
    }

    /// <summary>Dev サーバーからワールド操作要求の完了結果を報告します。</summary>
    [HttpPost("actions/{requestId:guid}/complete")]
    public IActionResult CompleteWorldAction(Guid requestId, [FromBody] CompleteBuilderWorldActionRequest request)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!HasValidDevKey()) return Unauthorized();
        var updated = repository.CompleteWorldAction(requestId, request);
        return updated is null ? NotFound() : Ok(updated);
    }

    /// <summary>ログイン中のビルダーを指定ワールド（テンポラリまたはロード中マスター）へテレポートさせる要求を登録します。</summary>
    [HttpPost("{worldId}/teleport")]
    public async Task<IActionResult> RequestWorldTeleport(string worldId, [FromQuery(Name = "actor_user_uuid")] Guid actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await IsBuilderOrWebAdminAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        try
        {
            var queued = repository.RequestWorldTeleport(worldId, actor);
            return queued is null ? NotFound(new { message = "対象ワールドは現在開発サーバーにロードされていません。" }) : Ok(queued);
        }
        catch (BuildTicketConflictException ex) { return Conflict(new { message = ex.Message }); }
        catch (ArgumentException ex) { return BadRequest(new { message = ex.Message }); }
    }

    private async Task<bool> CanAccessAsBuilderOrDevAsync(Guid? actor)
    {
        if (HasValidDevKey()) return true;
        if (actor is not Guid userId || userId == Guid.Empty) return false;
        return await IsBuilderOrWebAdminAsync(userId);
    }

    private async Task<bool> IsBuilderOrWebAdminAsync(Guid userUuid)
    {
        if (userUuid == Guid.Empty) return false;
        var isWebAdmin = await webAuth.IsWebAdminAsync(userUuid);
        var settings = await networkManagement.GetSettingsAsync();
        var isBuilder = settings?.BuilderUsers?.Contains(userUuid) == true;
        return isWebAdmin || isBuilder;
    }

    private bool HasValidDevKey()
    {
        if (!repository.IsDevRuntime) return false;
        var expected = configuration["BuilderSchematics:DevKey"];
        var sharedApiKey = configuration["ApiKey:Key"];
        if (string.IsNullOrWhiteSpace(expected) || string.Equals(expected, sharedApiKey, StringComparison.Ordinal))
            return false;
        if (!Request.Headers.TryGetValue(BuilderSchematicAccessAttribute.DevKeyHeader, out var values) || values.Count != 1)
            return false;
        var supplied = values[0];
        if (string.IsNullOrEmpty(supplied)) return false;
        return CryptographicOperations.FixedTimeEquals(
            SHA256.HashData(Encoding.UTF8.GetBytes(expected)),
            SHA256.HashData(Encoding.UTF8.GetBytes(supplied)));
    }

    private static int CategoryOrder(string? worldType) => (worldType ?? string.Empty).ToUpperInvariant() switch
    {
        "BASE" => 0,
        "HUB" => 1,
        "OVERWORLD" => 2,
        "BOSS_FIELD" => 3,
        "DUNGEON" => 4,
        _ => 5,
    };

    private static string ResolveMasterIcon(string? guiIconMaterial, string? worldType)
    {
        if (!string.IsNullOrWhiteSpace(guiIconMaterial))
            return guiIconMaterial.Trim().ToLowerInvariant();
        return (worldType ?? string.Empty).ToUpperInvariant() switch
        {
            "BASE" => "beacon",
            "HUB" => "nether_star",
            "OVERWORLD" => "grass_block",
            "BOSS_FIELD" => "netherite_sword",
            "DUNGEON" => "mossy_stone_bricks",
            _ => "grass_block",
        };
    }

    private static string ResolveTempIcon(string? iconMaterial, string? generatorType, string? dimension)
    {
        if (!string.IsNullOrWhiteSpace(iconMaterial))
            return iconMaterial.Trim().ToLowerInvariant();
        if (string.Equals(dimension, BuilderWorldDimension.TheNether, StringComparison.OrdinalIgnoreCase))
            return "netherrack";
        if (string.Equals(dimension, BuilderWorldDimension.TheEnd, StringComparison.OrdinalIgnoreCase))
            return "end_stone";
        return (generatorType ?? string.Empty).ToUpperInvariant() switch
        {
            BuilderWorldGeneratorType.Void => "barrier",
            BuilderWorldGeneratorType.Noise => "oak_sapling",
            BuilderWorldGeneratorType.Clone => "structure_block",
            _ => "clock",
        };
    }
}
