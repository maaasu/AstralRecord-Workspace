using System.Security.Claims;
using AstralRecordWeb.Models;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;

namespace AstralRecordWeb.Pages.Builder;

[Authorize(Policy = "BuilderOrAdmin")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
[RequestSizeLimit(16 * 1024 * 1024 + 64 * 1024)]
[RequestFormLimits(MultipartBodyLengthLimit = 16 * 1024 * 1024 + 64 * 1024)]
public sealed class TicketDetailModel(BuildTicketApiClient apiClient) : PageModel
{
    public BuildTicketDetail? Ticket { get; private set; }
    public bool IsOnlineInGame { get; private set; }
    public string? OnlineServerId { get; private set; }
    public bool IsDevServerOnline { get; private set; }
    public string? DevServerId { get; private set; }
    [BindProperty] public string? Title { get; set; }
    [BindProperty] public string? Note { get; set; }
    [BindProperty] public IFormFile? CandidateFile { get; set; }
    [BindProperty] public string? CandidateNote { get; set; }
    public string? ErrorMessage { get; private set; }
    [TempData] public string? StatusMessage { get; set; }

    public async Task<IActionResult> OnGetAsync(string id, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        return await LoadAsync(id, actor, ct);
    }

    public async Task<IActionResult> OnGetPresenceAsync(string id, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Unauthorized();
        var presence = await apiClient.GetPresenceAsync(actor, ct);
        return new JsonResult(new
        {
            online = presence.Online,
            serverId = presence.ServerId,
            devServerOnline = presence.DevServerOnline,
            devServerId = presence.DevServerId,
        });
    }

    public async Task<IActionResult> OnPostApplyRevisionAsync(string id, int? revision, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, result, error) = await apiClient.RequestApplyAsync(id, revision, actor, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        if (result is null)
        {
            ErrorMessage = error ?? "サーバーへの反映要求を送信できませんでした。";
            return await LoadAsync(id, actor, ct);
        }
        if (!result.Queued)
        {
            ErrorMessage = result.Message ?? "dev サーバーが停止中のため反映できませんでした。";
            return await LoadAsync(id, actor, ct);
        }
        StatusMessage = result.Message ?? $"チケット {result.ShortId} (v{result.Revision}) の反映をサーバーへ送信しました。";
        return RedirectToPage(new { id = result.ShortId });
    }

    public async Task<IActionResult> OnPostTeleportAsync(string id, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, result, error) = await apiClient.RequestTeleportAsync(id, actor, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        if (result is null)
        {
            ErrorMessage = error ?? "ゲーム内へテレポートできませんでした。dev サーバーにログイン中か確認してください。";
            return await LoadAsync(id, actor, ct);
        }
        StatusMessage = $"チケット {result.ShortId} の中心座標 ({result.CenterX:F1}, {result.CenterY:F1}, {result.CenterZ:F1}) へテレポートを送信しました（{result.ServerId}）。";
        return RedirectToPage(new { id = result.ShortId });
    }

    public async Task<IActionResult> OnPostUpdateMetadataAsync(string id, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, updated, error) = await apiClient.UpdateMetadataAsync(id, actor, new UpdateBuildTicketMetadataRequest
        {
            UpdateTitle = true, Title = Title,
            UpdateNote = true, Note = Note,
        }, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        if (updated is null)
        {
            ErrorMessage = error ?? "チケット情報を更新できませんでした。";
            return await LoadAsync(id, actor, ct);
        }
        StatusMessage = "チケットの名称・メモを保存しました。";
        return RedirectToPage(new { id = updated.ShortId });
    }

    public async Task<IActionResult> OnPostAssignMeAsync(string id, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, updated, error) = await apiClient.UpdateMetadataAsync(id, actor, new UpdateBuildTicketMetadataRequest
        {
            UpdateAssignee = true, AssignedToUuid = actor,
        }, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        if (updated is null)
        {
            ErrorMessage = error ?? "担当者の引き継ぎに失敗しました。";
            return await LoadAsync(id, actor, ct);
        }
        StatusMessage = "このチケットの担当を引き継ぎました。";
        return RedirectToPage(new { id = updated.ShortId });
    }

    public async Task<IActionResult> OnPostClearAssigneeAsync(string id, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, updated, error) = await apiClient.UpdateMetadataAsync(id, actor, new UpdateBuildTicketMetadataRequest
        {
            UpdateAssignee = true, AssignedToUuid = null,
        }, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        if (updated is null)
        {
            ErrorMessage = error ?? "担当者の解除に失敗しました。";
            return await LoadAsync(id, actor, ct);
        }
        StatusMessage = "担当者を未割当にしました。";
        return RedirectToPage(new { id = updated.ShortId });
    }

    public async Task<IActionResult> OnGetDownloadSourceAsync(string id, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, content, fileName) = await apiClient.DownloadSourceAsync(id, actor, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        return content is null ? NotFound() : File(content, "application/octet-stream", fileName);
    }

    public async Task<IActionResult> OnGetDownloadCandidateAsync(string id, int? revision, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, content, fileName) = await apiClient.DownloadCandidateAsync(id, actor, revision, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        return content is null ? NotFound() : File(content, "application/octet-stream", fileName);
    }

    public async Task<IActionResult> OnPostUploadCandidateAsync(string id, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        if (CandidateFile is null || CandidateFile.Length == 0)
        {
            ErrorMessage = "アップロードする .schem ファイルを選択してください。";
            return await LoadAsync(id, actor, ct);
        }
        if (CandidateFile.Length > 16 * 1024 * 1024)
        {
            ErrorMessage = "ファイルサイズが上限（16 MB）を超えています。";
            return await LoadAsync(id, actor, ct);
        }
        await using var ms = new MemoryStream();
        await CandidateFile.CopyToAsync(ms, ct);
        var (status, updated, error) = await apiClient.SubmitCandidateAsync(
            id, actor, "WEB_UPLOAD", CandidateNote, ms.ToArray(), CandidateFile.FileName, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        if (updated is null)
        {
            ErrorMessage = error ?? "候補のアップロードに失敗しました。";
            return await LoadAsync(id, actor, ct);
        }
        StatusMessage = $"候補 v{updated.LatestRevision} をアップロードしました。ゲーム内で /build ticket apply {updated.ShortId} を実行して反映できます。";
        return RedirectToPage(new { id = updated.ShortId });
    }

    public async Task<IActionResult> OnPostDeleteAsync(string id, CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var status = await apiClient.DeleteTicketAsync(id, actor, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        if (status != System.Net.HttpStatusCode.NoContent)
        {
            ErrorMessage = "チケットを削除できませんでした。";
            return await LoadAsync(id, actor, ct);
        }
        StatusMessage = $"チケット {id} を削除しました。";
        return RedirectToPage("/Builder/Tickets");
    }

    public string Jst(DateTimeOffset utc) => utc.ToOffset(TimeSpan.FromHours(9)).ToString("yyyy/MM/dd HH:mm");

    private async Task<IActionResult> LoadAsync(string id, Guid actor, CancellationToken ct)
    {
        var ticketTask = apiClient.GetTicketAsync(id, actor, ct);
        var presenceTask = apiClient.GetPresenceAsync(actor, ct);
        await Task.WhenAll(ticketTask, presenceTask);
        var (status, detail, error) = await ticketTask;
        var presence = await presenceTask;
        IsOnlineInGame = presence.Online;
        OnlineServerId = presence.ServerId;
        IsDevServerOnline = presence.DevServerOnline;
        DevServerId = presence.DevServerId;
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        if (status == System.Net.HttpStatusCode.NotFound) return NotFound();
        if (detail is null)
        {
            ErrorMessage = error ?? "チケット情報を取得できませんでした。";
            return Page();
        }
        Ticket = detail;
        Title ??= detail.Title;
        Note ??= detail.Note;
        return Page();
    }

    private bool TryGetActor(out Guid actor) => Guid.TryParse(User.FindFirstValue(ClaimTypes.NameIdentifier), out actor);
}
