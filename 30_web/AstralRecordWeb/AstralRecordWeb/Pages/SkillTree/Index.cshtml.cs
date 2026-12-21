using System.Net;
using System.Security.Claims;
using System.Text.Json;
using AstralRecordWeb.Models;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;

namespace AstralRecordWeb.Pages.SkillTree;

[Authorize]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class IndexModel(SkillTreeEditorApiClient production, GameReference game) : PageModel
{
    public GameReference Game => game;
    private SkillTreeEditorApiClient Editor => game.SkillTree(production);

    [BindProperty(SupportsGet = true)] public Guid AccountId { get; set; }
    public JsonElement? EditorState { get; private set; }
    public WebSkillTreeProfileResponse? Tree { get; private set; }
    public string? ErrorMessage { get; private set; }

    /// <summary>就職中クラス。スキルツリーの初期表示クラスに使う。</summary>
    public string? CurrentClassId => EditorState is { ValueKind: JsonValueKind.Object } state
        && state.TryGetProperty("currentClassId", out var classId) && classId.ValueKind == JsonValueKind.String
            ? classId.GetString() : null;

    public async Task<IActionResult> OnGetAsync(CancellationToken ct)
    {
        if (!TryActor(out var actor)) return Challenge();
        if (!ModelState.IsValid || AccountId == Guid.Empty) return BadRequest();
        if (!game.Available) { ErrorMessage = game.Error; return Page(); }
        var result = await Editor.GetStateAsync(actor, AccountId, ct);
        if (result.Status is HttpStatusCode.NotFound or HttpStatusCode.Forbidden)
            return game.IsDev ? RedirectToPage("/MyPage") : NotFound();
        if (result.Succeeded)
        {
            if (!result.Value.TryGetProperty("accountId", out var id) || id.ValueKind != JsonValueKind.String
                || !id.TryGetGuid(out var account) || account != AccountId) return NotFound();
            EditorState = result.Value;
            if (result.Value.TryGetProperty("tree", out var tree) && tree.ValueKind == JsonValueKind.Object)
            {
                try { Tree = tree.Deserialize<WebSkillTreeProfileResponse>(new JsonSerializerOptions(JsonSerializerDefaults.Web)); }
                catch (JsonException) { ErrorMessage = "サーバーの更新待ちです。最新の状態を再取得してください。"; }
            }
            Tree ??= new WebSkillTreeProfileResponse { StructureId = "", Name = "", RootNodeId = "", Nodes = [], Edges = [] };
        }
        else ErrorMessage = game.Error;
        return Page();
    }

    public async Task<IActionResult> OnGetStateAsync(CancellationToken ct)
    {
        if (!TryActor(out var actor)) return Challenge();
        if (!ModelState.IsValid || AccountId == Guid.Empty) return BadRequest();
        if (!game.Matches(Request.Headers["X-Game-Revision"])) return ChangedTarget();
        return ApiResult(await Editor.GetStateAsync(actor, AccountId, ct));
    }

    /// <summary>クラス切替用に、解放済みクラスの一覧と選択した系統の閲覧専用ノードを返す。</summary>
    public async Task<IActionResult> OnGetClassTreesAsync(string? generationId, string? classId, CancellationToken ct)
    {
        if (!TryActor(out var actor)) return Challenge();
        if (!ModelState.IsValid || AccountId == Guid.Empty || string.IsNullOrWhiteSpace(generationId)) return BadRequest();
        if (!game.Matches(Request.Headers["X-Game-Revision"])) return ChangedTarget();
        return ApiResult(await Editor.GetClassTreesAsync(actor, AccountId, generationId, classId, ct));
    }

    public async Task<IActionResult> OnPostOperationAsync([FromBody] SkillTreeOperationInput input, CancellationToken ct)
    {
        if (!TryActor(out var actor)) return Challenge();
        if (!ModelState.IsValid || AccountId == Guid.Empty || input.OperationId == Guid.Empty) return BadRequest();
        if (!game.Matches(Request.Headers["X-Game-Revision"])) return ChangedTarget();
        return ApiResult(await Editor.SubmitAsync(actor, AccountId, input, ct));
    }

    public async Task<IActionResult> OnGetOperationAsync(Guid operationId, CancellationToken ct)
    {
        if (!TryActor(out var actor)) return Challenge();
        if (!ModelState.IsValid || AccountId == Guid.Empty || operationId == Guid.Empty) return BadRequest();
        if (!game.Matches(Request.Headers["X-Game-Revision"])) return ChangedTarget();
        return ApiResult(await Editor.GetOperationAsync(actor, AccountId, operationId, ct));
    }

    public async Task<IActionResult> OnPostCancelAsync(Guid operationId, CancellationToken ct)
    {
        if (!TryActor(out var actor)) return Challenge();
        if (!ModelState.IsValid || AccountId == Guid.Empty || operationId == Guid.Empty) return BadRequest();
        if (!game.Matches(Request.Headers["X-Game-Revision"])) return ChangedTarget();
        return ApiResult(await Editor.CancelAsync(actor, AccountId, operationId, ct));
    }

    private IActionResult ChangedTarget()
    {
        Response.Headers["X-Game-Reference-Changed"] = "1";
        return StatusCode(StatusCodes.Status409Conflict, new { message = "参照先が変更されました。ページを再読み込みしてください。" });
    }

    private bool TryActor(out Guid actor) => Guid.TryParse(User.FindFirstValue(ClaimTypes.NameIdentifier), out actor);

    private IActionResult ApiResult(ProfileApiResult<JsonElement> result) => result.Succeeded
        ? new JsonResult(result.Value)
        : new JsonResult(new { message = result.Status == HttpStatusCode.Conflict
            ? "最新の状態を再取得してください。条件が変わったため、変更は確定していません。"
            : "操作結果を確認できませんでした。再取得して状態を確認してください。" }) { StatusCode = (int)result.Status };
}
