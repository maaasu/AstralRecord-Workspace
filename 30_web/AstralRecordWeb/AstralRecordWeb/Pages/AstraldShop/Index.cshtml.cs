using System.Security.Claims;
using AstralRecordWeb.Models;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;

namespace AstralRecordWeb.Pages.AstraldShop;

[Authorize]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class IndexModel(PaidServicesApiClient paid, PlayerProfileApiClient profiles) : PageModel
{
    public static string OfferSummary(AstraldShopItem item) => item.EffectType switch
    {
        "INSTANCE_PRIORITY" => $"優先予約 {item.EffectValue:0} 回分",
        "VIP_DONER" or "VIP_ASTRALDER" => $"VIP特典 {item.EffectValue:0} 日分",
        "CHANNEL_EXP_BOOST" => $"EXP {item.EffectValue:0.#} 倍",
        "CHANNEL_DROP_BOOST" => $"ドロップ {item.EffectValue:0.#} 倍",
        "CHANNEL_SPECIAL_BOOST" => $"EXP・ドロップ {item.EffectValue:0.#} 倍",
        _ => item.Name,
    };

    public static IReadOnlyList<string> OfferDetails(AstraldShopItem item) => item.EffectType switch
    {
        "INSTANCE_PRIORITY" =>
        ["ボス・ダンジョンのインスタンスで待機が発生した際、リーダー本人の回数を1回消費して優先予約します。",
         "通常枠ですぐに入れる場合は回数を消費しません。購入した回数は現在のアカウントに加算されます。"],
        "VIP_DONER" =>
        ["有効期間中、ゲームサーバーのVIP追加接続枠を利用でき、アカウント名が水色になります。",
         "期間は現在のアカウントに加算されます。ASTRALDERも有効な場合はそちらが優先され、DONER期間はその後に適用されます。"],
        "VIP_ASTRALDER" =>
        ["有効期間中、ゲームサーバーのVIP追加接続枠を利用でき、アカウント名が金色・太字になります。",
         "期間は現在のアカウントに加算されます。ログインした日は優先接続回数を1回、日本時間で1日1回加算します。未ログイン日の分は繰り越されません。"],
        "CHANNEL_EXP_BOOST" =>
        ["ゲームサーバーの全プレイヤーのEXP獲得量増加率の最終値に表示倍率を掛けます。効果は1時間です。",
         "ゲームサーバーでEXPブーストが有効な間は購入できません。ドロップブーストとは併用できます。"],
        "CHANNEL_DROP_BOOST" =>
        ["ゲームサーバーの全プレイヤーのドロップ増加率の最終値に表示倍率を掛けます。効果は1時間です。",
         "ゲームサーバーでドロップブーストが有効な間は購入できません。EXPブーストとは併用できます。"],
        "CHANNEL_SPECIAL_BOOST" =>
        ["ゲームサーバーの全プレイヤーのEXP獲得量増加率とドロップ増加率の最終値の両方に表示倍率を掛けます。効果は1時間です。",
         "ゲームサーバーでEXP・ドロップのどちらかが有効な間は購入できません。"],
        _ => [],
    };

    public AstraldShopCatalog? Catalog { get; private set; }
    public WebPlayerAccountProfileResponse? Account { get; private set; }
    public AccountBenefits? Benefits { get; private set; }
    public ChannelBoostSnapshot? Boosts { get; private set; }
    // この環境の対象をAPIが一意に返した場合だけブーストを購入できる。
    public AstraldShopChannel? BoostServer => Catalog?.Channels is [var server]
        && !string.IsNullOrWhiteSpace(server.ChannelId) ? server : null;
    public AstraldPurchase? PurchaseResult { get; private set; }
    public string? ErrorMessage { get; private set; }
    [BindProperty] public Guid AccountId { get; set; }
    [BindProperty] public Guid OperationId { get; set; }
    [BindProperty] public string ItemId { get; set; } = "";
    [BindProperty] public long ExpectedPricePaidAstrald { get; set; }
    [BindProperty] public string? ChannelId { get; set; }
    [BindProperty(SupportsGet = true)] public Guid? PurchaseId { get; set; }

    public async Task<IActionResult> OnGetAsync(CancellationToken ct)
    {
        if (!Actor(out var actor)) return Challenge();
        await LoadAsync(actor, ct);
        if (PurchaseId is { } purchaseId && purchaseId != Guid.Empty)
        {
            var result = await paid.PurchaseResultAsync(actor, purchaseId, ct);
            if (result.Succeeded && result.Value?.AccountId == Account?.AccountId) PurchaseResult = result.Value;
            else ErrorMessage ??= "購入結果を確認できませんでした。時間をおいて再読み込みしてください。";
        }
        return Page();
    }

    public async Task<IActionResult> OnPostPurchaseAsync(CancellationToken ct)
    {
        if (!Actor(out var actor)) return Challenge();
        await LoadAsync(actor, ct);
        if (Account is null || Catalog is null)
        {
            ErrorMessage ??= "現在のアカウントと商品を確認できません。再読み込みしてください。";
            return Page();
        }
        var item = Catalog.Items.FirstOrDefault(x => x.ItemId == ItemId);
        var boostServer = BoostServer;
        if (item is { RequiresChannel: true } && boostServer is null)
        {
            ErrorMessage = "現在、Prodでブーストを受け付けていません。";
            return Page();
        }
        if (OperationId == Guid.Empty || AccountId != Account.AccountId || item is null || ExpectedPricePaidAstrald <= 0
            || (item.RequiresChannel && boostServer!.ChannelId != ChannelId)
            || (!item.RequiresChannel && !string.IsNullOrEmpty(ChannelId)))
        {
            ErrorMessage = "購入内容または現在のアカウントが変わりました。ページを再読み込みしてください。";
            return Page();
        }
        var result = await paid.PurchaseAsync(actor, OperationId, Account.AccountId, ItemId, item.RequiresChannel ? boostServer!.ChannelId : null, ExpectedPricePaidAstrald, ct);
        if (result.Succeeded || result.Status == System.Net.HttpStatusCode.ServiceUnavailable)
            return RedirectToPage(new { PurchaseId = OperationId });
        if (result.Value is { Status: "REJECTED" } rejected)
        {
            PurchaseResult = rejected;
            return Page();
        }
        ErrorMessage = result.Status switch
        {
            System.Net.HttpStatusCode.Forbidden => "現在のアカウントで購入できません。再ログインして確認してください。",
            System.Net.HttpStatusCode.Conflict => "購入できませんでした。残高や効果の重複を確認してください。",
            _ => "購入できませんでした。商品とサーバーの状態を確認してください。",
        };
        return Page();
    }

    public static string PurchaseStatus(AstraldPurchase purchase) => purchase.Status switch
    {
        "COMPLETED" => "購入が完了し、効果を直接適用しました。",
        "PENDING" => "購入を受け付けました。処理中です。ページを更新して結果を確認してください。",
        "REJECTED" => purchase.Reason switch
        {
            "insufficient_paid_astrald" => "有償アストラルドの残高が不足しています。購入は成立していません。",
            "boost_already_active" => "サーバーでは同種のブーストが有効です。購入は成立していません。",
            "network_boost_disabled" => "このサーバーではWebからブーストを発動できません。購入は成立していません。",
            "server_boost_unavailable" => "現在、Prodでブーストを受け付けていません。購入は成立していません。",
            "account_not_current" => "ゲーム内で選択中のアカウントが変わりました。購入は成立していません。ページを更新してください。",
            "unknown_channel" or "channel_not_allowed" => "対象サーバーの設定が変わりました。ページを再読み込みしてください。購入は成立していません。",
            "price_changed" or "offer_changed" => "商品価格または内容が変わりました。購入は成立していません。ページを更新してください。",
            "currency_inventory_missing" => "有償アストラルドの残高を確認できませんでした。購入は成立していません。",
            "item_unavailable" => "この商品は現在購入できません。購入は成立していません。",
            "operation_conflict" => "同じ操作IDで異なる購入内容が送信されました。購入履歴を確認してください。",
            _ => "購入は成立しませんでした。商品と残高を確認してください。",
        },
        _ => "購入状態を確認できません。時間をおいて更新してください。",
    };

    public bool IsServerBoostBlocked(AstraldShopItem item, string serverId)
    {
        var state = Boosts?.Channels.FirstOrDefault(channel => channel.ChannelId == serverId);
        if (state is null) return false;
        var now = DateTimeOffset.UtcNow;
        var expActive = state.Exp?.ExpiresAt > now;
        var dropActive = state.Drop?.ExpiresAt > now;
        return item.EffectType switch
        {
            "CHANNEL_EXP_BOOST" => expActive,
            "CHANNEL_DROP_BOOST" => dropActive,
            "CHANNEL_SPECIAL_BOOST" => expActive || dropActive,
            _ => false,
        };
    }

    private bool Actor(out Guid actor) => Guid.TryParse(User.FindFirstValue(ClaimTypes.NameIdentifier), out actor);

    private async Task LoadAsync(Guid actor, CancellationToken ct)
    {
        var profile = await profiles.GetMeAsync(actor, ct);
        if (!profile.Succeeded || profile.Value?.UserUuid != actor || profile.Value.CurrentAccount is null)
        {
            ErrorMessage = "現在のアカウントを確認できません。ゲーム内でアカウントを選択してから再読み込みしてください。";
            return;
        }
        Account = profile.Value.CurrentAccount;
        var catalog = await paid.CatalogAsync(ct);
        if (catalog.Succeeded) Catalog = catalog.Value;
        else ErrorMessage = "商品一覧を取得できませんでした。時間をおいて再読み込みしてください。";
        var benefits = await paid.BenefitsAsync(actor, Account.AccountId, ct);
        if (benefits.Succeeded && benefits.Value?.AccountId == Account.AccountId) Benefits = benefits.Value;
        var boosts = await paid.ChannelBoostsAsync(ct);
        if (boosts.Succeeded) Boosts = boosts.Value;
    }
}
