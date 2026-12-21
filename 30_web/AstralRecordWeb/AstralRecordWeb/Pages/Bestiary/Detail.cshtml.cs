using System.ComponentModel.DataAnnotations;
using System.Net;
using System.Security.Claims;
using AstralRecordWeb.Models;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;

namespace AstralRecordWeb.Pages.Bestiary;

[Authorize]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class DetailModel(BestiaryApiClient bestiary, GameReference game) : PageModel
{
    public GameReference Game => game;
    [BindProperty(SupportsGet = true)] public Guid? AccountId { get; set; }
    [BindProperty(SupportsGet = true), StringLength(100)] public string? Query { get; set; }
    [BindProperty(SupportsGet = true)] public string? Source { get; set; }
    [BindProperty(SupportsGet = true)] public string? Category { get; set; }
    [BindProperty(SupportsGet = true)] public string? Sort { get; set; }
    [BindProperty(SupportsGet = true), Range(1, 100000)] public int PageNumber { get; set; } = 1;
    public WebBestiaryDetailResponse? Record { get; private set; }
    public Guid ViewerUserUuid { get; private set; }
    public string? ErrorMessage { get; private set; }

    public async Task<IActionResult> OnGetAsync(string mobId, CancellationToken ct)
    {
        if (!Guid.TryParse(User.FindFirstValue(ClaimTypes.NameIdentifier), out var viewer)) return Challenge();
        ViewerUserUuid = viewer;
        if (!ModelState.IsValid || string.IsNullOrWhiteSpace(mobId) || mobId.Length > 128) return BadRequest();
        if (Source is not (null or "" or "FIELD" or "DUNGEON" or "BOSS_INSTANCE" or "ALL")
            || Category is not (null or "" or "ENEMY" or "BOSS")
            || Sort is not (null or "recent" or "count" or "name")) return BadRequest();
        if (!game.Available) { ErrorMessage = game.Error; return Page(); }
        var result = await game.Bestiary(bestiary).GetDetailAsync(viewer, AccountId, mobId, ct);
        if (result.Status == HttpStatusCode.NotFound) return NotFound();
        if (!result.Succeeded) ErrorMessage = "モブの記録を取得できませんでした。時間をおいて再読み込みしてください。";
        else { Record = result.Value!; AccountId = Record.AccountId; }
        return Page();
    }
}
