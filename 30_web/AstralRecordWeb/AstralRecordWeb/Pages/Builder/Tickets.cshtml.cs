using System.Security.Claims;
using AstralRecordWeb.Models;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;

namespace AstralRecordWeb.Pages.Builder;

[Authorize(Policy = "BuilderOrAdmin")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class TicketsModel(BuildTicketApiClient apiClient) : PageModel
{
    public IReadOnlyList<BuildTicketSummary> Tickets { get; private set; } = [];
    public string? ErrorMessage { get; private set; }
    [TempData] public string? StatusMessage { get; set; }

    public async Task<IActionResult> OnGetAsync(CancellationToken ct)
    {
        if (!TryGetActor(out var actor)) return Challenge();
        var (status, tickets, error) = await apiClient.ListTicketsAsync(actor, ct);
        if (status == System.Net.HttpStatusCode.Forbidden) return Forbid();
        if (tickets is null)
        {
            ErrorMessage = error ?? "建築チケット一覧を取得できませんでした。";
            return Page();
        }
        Tickets = tickets;
        return Page();
    }

    public string StatusLabel(string status) => status switch
    {
        "OPEN" => "作業中",
        "CANDIDATE_READY" => "候補提出済み",
        "APPLIED" => "適用済み（削除待ち）",
        _ => status,
    };

    public string Jst(DateTimeOffset utc) => utc.ToOffset(TimeSpan.FromHours(9)).ToString("yyyy/MM/dd HH:mm");

    private bool TryGetActor(out Guid actor) => Guid.TryParse(User.FindFirstValue(ClaimTypes.NameIdentifier), out actor);
}
