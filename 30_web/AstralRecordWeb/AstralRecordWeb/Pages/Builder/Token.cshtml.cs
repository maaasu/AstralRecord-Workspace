using System.Security.Claims;
using System.Text.Json;
using AstralRecordWeb.Models;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;

namespace AstralRecordWeb.Pages.Builder;

[Authorize(Policy = "BuilderOrAdmin")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class TokenModel(BuildTicketApiClient apiClient) : PageModel
{
    public BuilderTokenStatusResponse? TokenStatus { get; private set; }
    public string? IssuedToken { get; private set; }
    public string? ModConfigJson { get; private set; }
    public string? ErrorMessage { get; private set; }
    [TempData] public string? StatusMessage { get; set; }

    public async Task<IActionResult> OnGetAsync(CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        TokenStatus = await apiClient.GetTokenStatusAsync(actor, ct);
        return Page();
    }

    public async Task<IActionResult> OnPostIssueAsync(CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var issued = await apiClient.IssueTokenAsync(actor, ct);
        if (issued is null)
        {
            ErrorMessage = "トークンを発行できませんでした。";
            TokenStatus = await apiClient.GetTokenStatusAsync(actor, ct);
            return Page();
        }
        IssuedToken = issued.Token;
        var baseUrl = $"{Request.Scheme}://{Request.Host}";
        ModConfigJson = JsonSerializer.Serialize(new
        {
            webBaseUrl = baseUrl,
            builderToken = issued.Token,
        }, new JsonSerializerOptions { WriteIndented = true });
        TokenStatus = new BuilderTokenStatusResponse(true, issued.CreatedAtUtc, null);
        StatusMessage = "新しい MOD 連携トークンを発行しました。この画面を閉じると再表示できないため、今のうちに保存してください。";
        return Page();
    }

    public async Task<IActionResult> OnPostRevokeAsync(CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        if (!await apiClient.RevokeTokenAsync(actor, ct))
        {
            ErrorMessage = "トークンを失効できませんでした。時間をおいて再試行してください。";
            TokenStatus = await apiClient.GetTokenStatusAsync(actor, ct);
            return Page();
        }
        StatusMessage = "MOD 連携トークンを失効させました。";
        return RedirectToPage();
    }

    public string Jst(DateTimeOffset? utc) => utc.HasValue
        ? utc.Value.ToOffset(TimeSpan.FromHours(9)).ToString("yyyy/MM/dd HH:mm")
        : "—";

    private bool TryGetActor(out Guid actor) => Guid.TryParse(User.FindFirstValue(ClaimTypes.NameIdentifier), out actor);
}
