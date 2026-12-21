using System.Security.Cryptography;
using System.Text;
using AstralRecordApi.Authentication;
using AstralRecordApi.Data;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Controllers;

/// <summary>建築チケット（範囲・source.schem・candidate.schem・個人トークン）を管理する内部 API。</summary>
[ApiController]
[Authorize]
[Route("api/build-tickets")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class BuildTicketsController(
    IBuildTicketRepository repository,
    INetworkManagementRepository networkManagement,
    IWebAuthRepository webAuth,
    AstralRecordDbContext gameDb,
    ManagementDbContext managementDb,
    IConfiguration configuration) : ControllerBase
{
    private const int MaxMultipartBytes = BuildTicketRepository.MaxSchemBytes + 64 * 1024;

    /// <summary>有効な建築チケット一覧を返します（7日間未更新のチケットは自動削除）。</summary>
    [HttpGet]
    public async Task<IActionResult> ListTickets([FromQuery(Name = "actor_user_uuid")] Guid? actor, CancellationToken ct)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        var names = await LoadPlayerNamesAsync(ct);
        return Ok(repository.ListTickets(names));
    }

    /// <summary>指定チケットの詳細と提出履歴を返します。</summary>
    [HttpGet("{idOrShortId}")]
    public async Task<IActionResult> GetTicket(string idOrShortId, [FromQuery(Name = "actor_user_uuid")] Guid? actor, CancellationToken ct)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        var names = await LoadPlayerNamesAsync(ct);
        var detail = repository.GetTicket(idOrShortId, names);
        return detail is null ? NotFound() : Ok(detail);
    }

    /// <summary>開発サーバーから選択範囲と source.schem を受け取り、新しい建築チケットを作成します。</summary>
    [HttpPost]
    [Consumes("multipart/form-data")]
    [RequestSizeLimit(MaxMultipartBytes)]
    [RequestFormLimits(MultipartBodyLengthLimit = MaxMultipartBytes)]
    public async Task<IActionResult> CreateTicket(
        [FromForm] Guid ownerUuid,
        [FromForm] string? title,
        [FromForm] string worldId,
        [FromForm] int minX,
        [FromForm] int minY,
        [FromForm] int minZ,
        [FromForm] int maxX,
        [FromForm] int maxY,
        [FromForm] int maxZ,
        [FromForm] int dataVersion,
        [FromForm] IFormFile file,
        CancellationToken ct)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!HasValidDevKey()) return Unauthorized();
        if (file is null || file.Length <= 0 || file.Length > BuildTicketRepository.MaxSchemBytes)
            return BadRequest(new { message = "source.schem ファイルが不正です。" });

        var content = new byte[(int)file.Length];
        await using (var stream = file.OpenReadStream())
            await stream.ReadExactlyAsync(content, ct);

        try
        {
            var names = await LoadPlayerNamesAsync(ct);
            var created = repository.CreateTicket(
                ownerUuid, title, worldId, new BuildTicketBounds(minX, minY, minZ, maxX, maxY, maxZ),
                dataVersion, content, names);
            return StatusCode(StatusCodes.Status201Created, created);
        }
        catch (BuildTicketConflictException ex) { return Conflict(new { message = ex.Message }); }
        catch (ArgumentException ex) { return BadRequest(new { message = ex.Message }); }
    }

    /// <summary>チケットの名称（日本語・null可）、メモ、担当者を更新します。</summary>
    [HttpPatch("{idOrShortId}")]
    public async Task<IActionResult> UpdateMetadata(
        string idOrShortId,
        [FromQuery(Name = "actor_user_uuid")] Guid? actor,
        [FromBody] UpdateBuildTicketMetadataRequest request,
        CancellationToken ct)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        try
        {
            var names = await LoadPlayerNamesAsync(ct);
            var updated = repository.UpdateMetadata(idOrShortId, request, names);
            return updated is null ? NotFound() : Ok(updated);
        }
        catch (ArgumentException ex) { return BadRequest(new { message = ex.Message }); }
    }

    /// <summary>元地形の source.schem バイナリを返します。</summary>
    [HttpGet("{idOrShortId}/source")]
    public async Task<IActionResult> DownloadSource(string idOrShortId, [FromQuery(Name = "actor_user_uuid")] Guid? actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        var binary = repository.GetSourceBinary(idOrShortId);
        return binary is null ? NotFound() : File(binary.Content, "application/octet-stream", binary.FileName);
    }

    /// <summary>編集後の candidate.schem を新しいリビジョンとして提出します。</summary>
    [HttpPut("{idOrShortId}/candidate")]
    [Consumes("multipart/form-data")]
    [RequestSizeLimit(MaxMultipartBytes)]
    [RequestFormLimits(MultipartBodyLengthLimit = MaxMultipartBytes)]
    public async Task<IActionResult> SubmitCandidate(
        string idOrShortId,
        [FromQuery(Name = "actor_user_uuid")] Guid? actor,
        [FromForm] string? sourceType,
        [FromForm] string? note,
        [FromForm] IFormFile file,
        CancellationToken ct)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        if (file is null || file.Length <= 0 || file.Length > BuildTicketRepository.MaxSchemBytes)
            return BadRequest(new { message = "candidate.schem ファイルが不正です。" });

        var content = new byte[(int)file.Length];
        await using (var stream = file.OpenReadStream())
            await stream.ReadExactlyAsync(content, ct);

        try
        {
            var names = await LoadPlayerNamesAsync(ct);
            var updated = repository.SubmitCandidate(
                idOrShortId,
                string.IsNullOrWhiteSpace(sourceType) ? BuildTicketSourceType.HumanMod : sourceType.Trim(),
                actor,
                note,
                content,
                names);
            return updated is null ? NotFound() : Ok(updated);
        }
        catch (ArgumentException ex) { return BadRequest(new { message = ex.Message }); }
    }

    /// <summary>最新または指定リビジョンの candidate.schem バイナリを返します。</summary>
    [HttpGet("{idOrShortId}/candidate")]
    public async Task<IActionResult> DownloadCandidate(
        string idOrShortId,
        [FromQuery(Name = "actor_user_uuid")] Guid? actor,
        [FromQuery] int? revision = null)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        var binary = repository.GetCandidateBinary(idOrShortId, revision);
        return binary is null ? NotFound() : File(binary.Content, "application/octet-stream", binary.FileName);
    }

    /// <summary>開発サーバーへの適用完了を記録します。</summary>
    [HttpPost("{idOrShortId}/mark-applied")]
    public async Task<IActionResult> MarkApplied(string idOrShortId, CancellationToken ct)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!HasValidDevKey()) return Unauthorized();
        var names = await LoadPlayerNamesAsync(ct);
        var updated = repository.MarkApplied(idOrShortId, names);
        return updated is null ? NotFound() : Ok(updated);
    }

    /// <summary>建築チケットと関連リビジョンを削除します。</summary>
    [HttpDelete("{idOrShortId}")]
    public async Task<IActionResult> DeleteTicket(string idOrShortId, [FromQuery(Name = "actor_user_uuid")] Guid? actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        return repository.DeleteTicket(idOrShortId) ? NoContent() : NotFound();
    }

    /// <summary>対象ユーザーの MOD 連携トークン発行状態を返します。</summary>
    [HttpGet("tokens/me")]
    public async Task<IActionResult> GetTokenStatus([FromQuery(Name = "actor_user_uuid")] Guid actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await IsBuilderOrWebAdminAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        return Ok(repository.GetTokenStatus(actor));
    }

    /// <summary>対象ユーザーの MOD 連携トークンを発行・再発行します。</summary>
    [HttpPost("tokens/me")]
    public async Task<IActionResult> IssueToken([FromQuery(Name = "actor_user_uuid")] Guid actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await IsBuilderOrWebAdminAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        return Ok(repository.IssueToken(actor));
    }

    /// <summary>対象ユーザーの MOD 連携トークンを失効させます。</summary>
    [HttpDelete("tokens/me")]
    public async Task<IActionResult> RevokeToken([FromQuery(Name = "actor_user_uuid")] Guid actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await IsBuilderOrWebAdminAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        repository.RevokeToken(actor);
        return NoContent();
    }

    /// <summary>Web BFF から渡されたビルダー個人トークンを検証し、対象ユーザーと権限を返します。</summary>
    [HttpPost("tokens/resolve")]
    public async Task<IActionResult> ResolveToken([FromBody] ResolveBuilderTokenRequest request, CancellationToken ct)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        var owner = repository.ResolveTokenOwner(request.Token);
        if (owner is null) return Unauthorized();
        var (isWebAdmin, isBuilder) = await GetRoleFlagsAsync(owner.Value);
        if (!isWebAdmin && !isBuilder) return StatusCode(StatusCodes.Status403Forbidden);
        var names = await LoadPlayerNamesAsync(ct);
        return Ok(new ResolveBuilderTokenResponse(
            owner.Value,
            names.GetValueOrDefault(owner.Value, owner.Value.ToString("D")),
            isWebAdmin,
            isBuilder));
    }

    /// <summary>対象ユーザーが建築チケット（Web画面・MOD）を利用可能か返します。</summary>
    [HttpGet("access/{userUuid:guid}")]
    public async Task<IActionResult> GetBuilderAccess(Guid userUuid)
    {
        var (isWebAdmin, isBuilder) = await GetRoleFlagsAsync(userUuid);
        return Ok(new { allowed = isWebAdmin || isBuilder, isWebAdmin, isBuilder });
    }

    /// <summary>Dev API 上で実行先 dev のみがオンライン情報を同期し、待機中の要求を受け取れます。</summary>
    [HttpPost("runtime/sync")]
    public IActionResult SyncRuntime([FromBody] BuilderRuntimeSyncRequest request)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!HasValidDevKey()) return Unauthorized();
        if (!string.Equals(request.ServerId, "dev", StringComparison.OrdinalIgnoreCase)) return Forbid();
        return Ok(repository.SyncRuntime(request.ServerId, request.OnlineBuilderUuids ?? [], request.LoadedWorlds));
    }

    /// <summary>対象ビルダーが現在ゲームサーバー（dev）にログイン中かどうかを返します。</summary>
    [HttpGet("presence")]
    public async Task<IActionResult> GetPresence([FromQuery(Name = "actor_user_uuid")] Guid actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await IsBuilderOrWebAdminAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        return Ok(repository.GetOnlinePresence(actor));
    }

    /// <summary>開発サーバー（dev）の稼働状態を返します。</summary>
    [HttpGet("server-status")]
    public async Task<IActionResult> GetServerStatus([FromQuery(Name = "actor_user_uuid")] Guid? actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        return Ok(repository.GetServerStatus());
    }

    /// <summary>指定チケット（任意リビジョン）を稼働中の dev サーバーへ適用する要求を登録します。</summary>
    [HttpPost("{idOrShortId}/apply")]
    public async Task<IActionResult> RequestApply(
        string idOrShortId,
        [FromQuery(Name = "actor_user_uuid")] Guid? actor,
        [FromQuery] int? revision = null,
        [FromQuery(Name = "source_label")] string? sourceLabel = null)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        var label = !string.IsNullOrWhiteSpace(sourceLabel)
            ? sourceLabel.Trim()
            : (HasValidDevKey() ? BuildTicketSourceType.ArchitectAi : "WEB");
        try
        {
            var result = repository.RequestApply(idOrShortId, revision, actor, label);
            return result is null ? NotFound() : Ok(result);
        }
        catch (ArgumentException ex) { return BadRequest(new { message = ex.Message }); }
    }

    /// <summary>自動適用要求の進行・完了状態を返します。</summary>
    [HttpGet("apply-requests/{requestId:guid}")]
    public async Task<IActionResult> GetApplyRequest(Guid requestId, [FromQuery(Name = "actor_user_uuid")] Guid? actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await CanAccessAsBuilderOrDevAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        var status = repository.GetApplyRequest(requestId);
        return status is null ? NotFound() : Ok(status);
    }

    /// <summary>開発サーバーから自動適用の完了結果（成功・ブロック数／失敗理由）を報告します。</summary>
    [HttpPost("apply-requests/{requestId:guid}/complete")]
    public IActionResult CompleteApplyRequest(Guid requestId, [FromBody] CompleteBuildTicketApplyRequest request)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!HasValidDevKey()) return Unauthorized();
        var updated = repository.CompleteApplyRequest(requestId, request);
        return updated is null ? NotFound() : Ok(updated);
    }

    /// <summary>ログイン中のビルダーを指定チケットの中心座標へテレポートさせる要求を登録します。</summary>
    [HttpPost("{idOrShortId}/teleport")]
    public async Task<IActionResult> RequestTeleport(string idOrShortId, [FromQuery(Name = "actor_user_uuid")] Guid actor)
    {
        if (!repository.IsEnabled) return StatusCode(StatusCodes.Status503ServiceUnavailable);
        if (!await IsBuilderOrWebAdminAsync(actor)) return StatusCode(StatusCodes.Status403Forbidden);
        try
        {
            var queued = repository.RequestTeleport(idOrShortId, actor);
            return queued is null ? NotFound() : Ok(queued);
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
        var (isWebAdmin, isBuilder) = await GetRoleFlagsAsync(userUuid);
        return isWebAdmin || isBuilder;
    }

    private async Task<(bool IsWebAdmin, bool IsBuilder)> GetRoleFlagsAsync(Guid userUuid)
    {
        var isWebAdmin = await webAuth.IsWebAdminAsync(userUuid);
        var settings = await networkManagement.GetSettingsAsync();
        var isBuilder = settings?.BuilderUsers?.Contains(userUuid) == true;
        return (isWebAdmin, isBuilder);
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

    private async Task<IReadOnlyDictionary<Guid, string>> LoadPlayerNamesAsync(CancellationToken ct)
    {
        var result = new Dictionary<Guid, string>();
        foreach (var row in await managementDb.Players.AsNoTracking().Select(x => new { x.PlayerUuid, x.Mcid }).ToListAsync(ct))
        {
            if (!string.IsNullOrWhiteSpace(row.Mcid)) result[row.PlayerUuid] = row.Mcid;
        }
        foreach (var row in await gameDb.Users.AsNoTracking().Where(x => !x.IsDeleted).Select(x => new { x.Uuid, x.Mcid }).ToListAsync(ct))
        {
            if (!string.IsNullOrWhiteSpace(row.Mcid)) result[row.Uuid] = row.Mcid;
        }
        return result;
    }
}
