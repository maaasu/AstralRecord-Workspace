using System.Net;
using System.Net.Http.Json;
using System.Text.Json;
using System.Text.RegularExpressions;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Mvc.Testing;
using Microsoft.AspNetCore.TestHost;
using Microsoft.Extensions.DependencyInjection;
using Xunit;

namespace AstralRecordWeb.Tests;

public sealed class PlayerProfileTests
{
    [Fact]
    public async Task MyPageKeepsWorldAndPresenceWithoutPublishingAClusterChannel()
    {
        var api = new ProfileHandler();
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);
        var body = WebUtility.HtmlDecode(await client.GetStringAsync("/MyPage"));
        Assert.Contains("ログイン中", body);
        Assert.Contains("アルネリア", body);
        Assert.DoesNotContain("fixture-private-shard", body);
    }

    [Fact]
    public async Task Bestiary_RequiresLogin_UsesCookieIdentity_AndOwnedAccountLinks()
    {
        var api = new ProfileHandler();
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        foreach (var path in new[] { "/bestiary", "/bestiary/zombie" })
        {
            using var anonymous = await client.GetAsync(path);
            Assert.Equal(HttpStatusCode.Found, anonymous.StatusCode);
            Assert.StartsWith("https://localhost/Login", anonymous.Headers.Location?.ToString());
        }
        Assert.DoesNotContain(api.Calls, uri => uri.StartsWith("/api/web-bestiary"));
        await Login(client);
        using var list = await client.GetAsync($"/bestiary?viewer_user_uuid={Guid.NewGuid()}&userUuid={Guid.NewGuid()}");
        var body = WebUtility.HtmlDecode(await list.Content.ReadAsStringAsync());
        Assert.True(list.StatusCode == HttpStatusCode.OK, body);
        Assert.Contains("no-store", list.Headers.CacheControl?.ToString());
        Assert.Contains("森のゾンビ", body);
        Assert.Contains("1,234", body);
        Assert.Contains($"/bestiary/zombie?accountId={ProfileHandler.FirstAccountId}", body);
        Assert.Contains(api.Calls, uri => uri == $"/api/web-bestiary?viewer_user_uuid={ProfileHandler.UserId}");
        using var detail = await client.GetAsync($"/bestiary/zombie?accountId={ProfileHandler.FirstAccountId}&viewer_user_uuid={Guid.NewGuid()}");
        var detailBody = WebUtility.HtmlDecode(await detail.Content.ReadAsStringAsync());
        Assert.Equal(HttpStatusCode.OK, detail.StatusCode);
        Assert.Contains("no-store", detail.Headers.CacheControl?.ToString());
        Assert.Contains("1,234", detailBody);
        Assert.Contains("25%", detailBody);
        Assert.Contains("100 ～ 200", detailBody);
        Assert.Contains("2026/09/15 21:34", detailBody);
        Assert.Contains("森のかけら", detailBody);
        Assert.Contains("選択中のレベル（Lv. 5）", detailBody);
        Assert.Contains("data-mob-viewer", detailBody);
        var header = Regex.Match(body, "<div[^>]*class=\"ar-nav-explore\"[\\s\\S]*?</div>").Value;
        Assert.Contains("マイページ", header);
        Assert.DoesNotContain("ログイン", header);
        Assert.Matches("class=\"ar-menu-player\">CookiePlayer</span>", body);
        using var module = await client.GetAsync("/js/mob-viewer.mjs");
        Assert.Equal(HttpStatusCode.OK, module.StatusCode);
        Assert.Contains(module.Content.Headers.ContentType!.MediaType, new[] { "text/javascript", "application/javascript" });
        using var image = await client.GetAsync("/images/mobs/zombie.png");
        Assert.Equal(HttpStatusCode.OK, image.StatusCode);
        Assert.Equal("image/png", image.Content.Headers.ContentType!.MediaType);
        Assert.Contains(api.Calls, uri => uri == $"/api/web-bestiary/zombie?viewer_user_uuid={ProfileHandler.UserId}&account_id={ProfileHandler.FirstAccountId}");
    }

    [Fact]
    public async Task Bestiary_RendersEquipmentInListAndEachDetailLevel()
    {
        var api = new ProfileHandler { BestiaryEquipment = true, ManyBestiaryMobs = true };
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);

        var list = await client.GetStringAsync("/bestiary?sort=count");
        Assert.Contains("data-mob-id=\"zombie\"", list);
        var icons = Assert.Single(Regex.Matches(list, "<ul class=\"ar-mob-card-equipment\"[\\s\\S]+?</ul>")).Value;
        Assert.Contains("data-material=\"IRON_SWORD\"", icons);
        Assert.Contains("data-material=\"SHIELD\"", icons);
        Assert.Contains("src=\"/images/minecraft/iron_sword.png\"", icons);

        var detail = WebUtility.HtmlDecode(await client.GetStringAsync("/bestiary/zombie"));
        Assert.Contains("data-mob-id=\"zombie\"", detail);
        var panels = Regex.Matches(detail, "class=\"ar-mob-equipment-panel\"[\\s\\S]+?</section>");
        Assert.Equal(2, panels.Count);
        Assert.Contains("data-mob-standard-equipment=\"true\"", panels[0].Value);
        Assert.Contains("data-mob-equipment-name=\"DIAMOND_HELMET\"", panels[0].Value);
        Assert.Contains("data-item-icon-fallback", panels[0].Value);
        Assert.Contains("data-mob-trim-material=\"EMERALD\"", panels[0].Value);
        Assert.Contains("data-mob-trim-pattern=\"WILD\"", panels[0].Value);
        Assert.Equal(6, Regex.Matches(panels[0].Value, "class=\"ar-mob-equipment-slot\"").Count);
        Assert.Contains("data-mob-equipment-name=\"BOW\"", panels[1].Value);
        Assert.Contains("data-mob-standard-equipment=\"false\"", panels[1].Value);
        Assert.Contains("ar-mob-slot is-empty", panels[1].Value);
    }

    [Fact]
    public async Task Bestiary_RendersDropIconMetadata_AndServesPackTexture()
    {
        var api = new ProfileHandler();
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);
        const string texturePath = "/images/items/nox_sword.png";

        var detail = await client.GetStringAsync("/bestiary/zombie");
        var script = Regex.Match(detail, "src=\"(/js/item-icons(?:\\.[a-z0-9]+)?\\.js(?:\\?[^\"]*)?)\"");
        Assert.True(script.Success);
        Assert.Contains($"data-material=\"WOODEN_SWORD\" data-pack-texture=\"{texturePath}\"", detail);
        Assert.Contains($"data-head-texture=\"{ProfileHandler.HeadTexture}\"", detail);
        Assert.Contains("data-material=\"EMERALD\"", detail);
        Assert.Single(Regex.Matches(detail, "data-pack-texture=\"/images/items/"));
        Assert.DoesNotContain(api.Calls, uri => uri.StartsWith("/api/item/", StringComparison.Ordinal));

        using var module = await client.GetAsync(WebUtility.HtmlDecode(script.Groups[1].Value));
        module.EnsureSuccessStatusCode();
        using var image = await client.GetAsync(texturePath);
        image.EnsureSuccessStatusCode();
        Assert.Equal("image/png", image.Content.Headers.ContentType?.MediaType);
    }

    [Fact]
    public async Task Bestiary_DeniesUnknownMobAndForeignAccount_AndSeparatesFailureFromEmpty()
    {
        var api = new ProfileHandler();
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);
        foreach (var path in new[] { "/bestiary/undefeated", $"/bestiary?accountId={Guid.NewGuid()}", $"/bestiary/zombie?accountId={Guid.NewGuid()}" })
        {
            using var response = await client.GetAsync(path);
            Assert.Equal(HttpStatusCode.NotFound, response.StatusCode);
        }
        var filtered = WebUtility.HtmlDecode(await client.GetStringAsync("/bestiary?query=notfound"));
        Assert.Contains("条件に一致するモブがいません", filtered);
        api.EmptyBestiary = true;
        var empty = WebUtility.HtmlDecode(await client.GetStringAsync("/bestiary"));
        Assert.Contains("まだ討伐したモブの記録はありません", empty);
        api.FailProfiles = true;
        var failed = WebUtility.HtmlDecode(await client.GetStringAsync("/bestiary"));
        Assert.Contains("冒険記録を取得できませんでした", failed);
        Assert.DoesNotContain("まだ討伐したモブの記録はありません", failed);
        using var invalid = await client.GetAsync("/bestiary?accountId=invalid");
        Assert.Equal(HttpStatusCode.BadRequest, invalid.StatusCode);
    }

    [Fact]
    public async Task Bestiary_DetailAndBackLink_PreserveFilteredSecondPage()
    {
        var api = new ProfileHandler { ManyBestiaryMobs = true };
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);

        var list = WebUtility.HtmlDecode(await client.GetStringAsync("/bestiary?query=%E6%A3%AE&category=ENEMY&sort=name&pageNumber=2"));
        var detailPath = Link(list, "ar-mob-card");
        Assert.Contains("/bestiary/zombie?", detailPath);
        AssertBestiaryState(detailPath);

        var detail = WebUtility.HtmlDecode(await client.GetStringAsync(detailPath));
        var backPath = Link(detail, "ar-bestiary-back");
        Assert.Equal("/bestiary", new Uri(client.BaseAddress!, backPath).AbsolutePath);
        AssertBestiaryState(backPath);
        Assert.Contains("森のゾンビ", WebUtility.HtmlDecode(await client.GetStringAsync(backPath)));

        using var foreignAccount = await client.GetAsync($"/bestiary/zombie?accountId={Guid.NewGuid():D}&query=%E6%A3%AE&category=ENEMY&sort=name&pageNumber=2");
        Assert.Equal(HttpStatusCode.NotFound, foreignAccount.StatusCode);
    }

    [Fact]
    public async Task Bestiary_FiltersBySpawnSourceUpfront_AndPreservesSourceAcrossDetail()
    {
        var api = new ProfileHandler { VariedSpawnSources = true };
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);

        // 初期表示ではフィールドモブへ最初から絞り込まれる
        var defaultList = WebUtility.HtmlDecode(await client.GetStringAsync("/bestiary"));
        Assert.Contains("森のゾンビ", defaultList);
        Assert.DoesNotContain("遺跡スケルトン", defaultList);
        Assert.DoesNotContain("冥河の渡し守カロン", defaultList);
        Assert.Contains("ar-bestiary-source-tab is-active is-field", defaultList);

        // ダンジョンタブへ切り替え
        var dungeonList = WebUtility.HtmlDecode(await client.GetStringAsync("/bestiary?source=DUNGEON"));
        Assert.DoesNotContain("森のゾンビ", dungeonList);
        Assert.Contains("遺跡スケルトン", dungeonList);
        Assert.DoesNotContain("冥河の渡し守カロン", dungeonList);
        Assert.Contains("ar-bestiary-source-tab is-active is-dungeon", dungeonList);

        // ボスインスタンスタブへ切り替え
        var bossList = WebUtility.HtmlDecode(await client.GetStringAsync("/bestiary?source=BOSS_INSTANCE"));
        Assert.DoesNotContain("森のゾンビ", bossList);
        Assert.DoesNotContain("遺跡スケルトン", bossList);
        Assert.Contains("冥河の渡し守カロン", bossList);
        Assert.Contains("ar-bestiary-source-tab is-active is-boss-instance", bossList);

        // 詳細ページと戻りリンクで source パラメータが維持される
        var detailPath = Link(defaultList, "ar-mob-card");
        var explicitList = WebUtility.HtmlDecode(await client.GetStringAsync("/bestiary?source=FIELD"));
        var explicitDetailPath = Link(explicitList, "ar-mob-card");
        Assert.Contains("source=FIELD", explicitDetailPath);
        var detail = WebUtility.HtmlDecode(await client.GetStringAsync(explicitDetailPath));
        Assert.Contains("ar-mob-source is-field", detail);
        var backPath = Link(detail, "ar-bestiary-back");
        Assert.Contains("source=FIELD", backPath);
        Assert.NotEmpty(detailPath);

        // 不正な source は 400
        using var invalidSource = await client.GetAsync("/bestiary?source=INVALID");
        Assert.Equal(HttpStatusCode.BadRequest, invalidSource.StatusCode);
    }

    [Fact]
    public async Task MyPage_UsesLiveSelectedAccount_AndOnlyVisibilityCanBeChanged()
    {
        var api = new ProfileHandler();
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);
        using var response = await client.GetAsync("/MyPage?viewer_user_uuid=ffffffff-ffff-ffff-ffff-ffffffffffff");
        var body = WebUtility.HtmlDecode(await response.Content.ReadAsStringAsync());
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        Assert.Contains("no-store", response.Headers.CacheControl?.ToString());
        Assert.Contains("LivePlayer", body);
        Assert.Contains("選択中の冒険者", body);
        Assert.Contains("543,210", body);
        Assert.Contains("剣士", body);
        Assert.Contains("権限レベル", body);
        Assert.Contains("プロフィールを公開する", body);
        Assert.Contains("スキルツリーを開く", body);
        Assert.DoesNotContain("data-tree-json", body);
        Assert.Contains("/css/player.", body);
        Assert.DoesNotContain("/css/admin.", body);
        Assert.DoesNotContain("stale-account-name", body);
        Assert.Contains(api.Calls, uri => uri.Contains($"/me?viewer_user_uuid={ProfileHandler.UserId:D}"));

        using var changed = await client.PostAsync("/MyPage?handler=Visibility", new FormUrlEncodedContent(new Dictionary<string, string>
        {
            ["__RequestVerificationToken"] = Token(body), ["IsPublic"] = "true", ["viewer_user_uuid"] = Guid.NewGuid().ToString(),
        }));
        Assert.Equal(HttpStatusCode.Found, changed.StatusCode);
        Assert.True(api.Published);
        Assert.Equal(ProfileHandler.UserId.ToString(), api.LastVisibilityViewer);
        using var published = await client.GetAsync("/MyPage");
        var publishedBody = WebUtility.HtmlDecode(await published.Content.ReadAsStringAsync());
        Assert.Contains("非公開にする", publishedBody);
        using var hidden = await client.PostAsync("/MyPage?handler=Visibility", new FormUrlEncodedContent(new Dictionary<string, string>
        {
            ["__RequestVerificationToken"] = Token(publishedBody), ["IsPublic"] = "false",
        }));
        Assert.Equal(HttpStatusCode.Found, hidden.StatusCode);
        Assert.False(api.Published);
    }

    [Fact]
    public async Task Visibility_RequiresLoginAndAntiforgery()
    {
        var api = new ProfileHandler();
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        using var anonymous = await client.GetAsync("/MyPage");
        Assert.Equal(HttpStatusCode.Found, anonymous.StatusCode);
        await Login(client);
        using var noToken = await client.PostAsync("/MyPage?handler=Visibility", new FormUrlEncodedContent(new Dictionary<string, string> { ["IsPublic"] = "true" }));
        Assert.Equal(HttpStatusCode.BadRequest, noToken.StatusCode);
        Assert.False(api.Published);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task NonAdminCannotRequestPrivateProfiles_EvenWithForgedViewer(bool signedIn)
    {
        var api = new ProfileHandler();
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        if (signedIn) await Login(client);
        foreach (var path in new[] { "/players", $"/players/{Guid.NewGuid():D}" })
        {
            using var response = await client.GetAsync(path + "?includePrivate=true&viewer_user_uuid=ffffffff-ffff-ffff-ffff-ffffffffffff");
            Assert.Equal(HttpStatusCode.Found, response.StatusCode);
        }
        Assert.DoesNotContain(api.Calls, uri => uri.Contains("/api/web-profiles"));
    }

    [Fact]
    public async Task PublicDirectory_AndOtherProfile_HidePrivateControls()
    {
        var api = new ProfileHandler { Published = true };
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        using var anonymousDirectory = await client.GetAsync("/players");
        Assert.Equal(HttpStatusCode.Found, anonymousDirectory.StatusCode);
        await Login(client);
        var body = WebUtility.HtmlDecode(await client.GetStringAsync("/players?mcid=Live&classId=swordsman&sort=level_asc&pageNumber=2"));
        Assert.DoesNotContain("すべてのプレイヤーの情報を検索", body);
        Assert.Contains("LivePlayer", body);
        Assert.Contains(api.Calls, uri => uri.Contains("sort=level_asc") && uri.Contains("page=2") && uri.Contains("mcid=Live") && uri.Contains("class_id=swordsman"));
        var detail = WebUtility.HtmlDecode(await client.GetStringAsync($"/players/{ProfileHandler.UserId}"));
        Assert.Contains("プレイヤーのプロフィール", detail);
        Assert.DoesNotContain("プロフィールを公開する", detail);
        Assert.DoesNotContain("権限レベル", detail);
        Assert.Contains("総討伐数", detail);
        Assert.Contains("1,234", detail);
        Assert.DoesNotContain($"/bestiary?accountId={ProfileHandler.FirstAccountId}", detail);
        Assert.DoesNotContain("自分の図鑑を開く", detail);
    }

    [Fact]
    public async Task PlayerDirectoryDetailAndBackLink_PreserveSearchState_WithoutGrantingPrivateAccess()
    {
        var api = new ProfileHandler { Published = true };
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);

        var publicDirectory = WebUtility.HtmlDecode(await client.GetStringAsync("/players?mcid=Live%20Player&classId=swordsman&sort=level_asc&pageNumber=2"));
        var publicDetailPath = Link(publicDirectory, "ar-player-card");
        AssertSearchState(publicDetailPath, "Live Player", "swordsman", "level_asc", "2", "false");
        Assert.DoesNotContain("includePrivate=true", publicDetailPath, StringComparison.OrdinalIgnoreCase);

        api.Admin = true;
        var adminDirectory = WebUtility.HtmlDecode(await client.GetStringAsync("/players?mcid=Live%20Player&classId=swordsman&sort=level_asc&pageNumber=2&includePrivate=true"));
        var adminDetailPath = Link(adminDirectory, "ar-player-card");
        AssertSearchState(adminDetailPath, "Live Player", "swordsman", "level_asc", "2", "true");

        var adminDetail = WebUtility.HtmlDecode(await client.GetStringAsync(adminDetailPath));
        var backPath = Link(adminDetail, "ar-btn-outline");
        Assert.Equal("/players", new Uri(client.BaseAddress!, backPath).AbsolutePath);
        AssertSearchState(backPath, "Live Player", "swordsman", "level_asc", "2", "true");
    }

    [Fact]
    public async Task PlayerDetail_UsesReadonlyOwnedAccountSelection_AndDisablesSingleSlot()
    {
        var api = new ProfileHandler { Published = true, MultiSlot = true };
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);

        var multiSlot = WebUtility.HtmlDecode(await client.GetStringAsync($"/players/{ProfileHandler.UserId:D}?accountId={ProfileHandler.SecondAccountId:D}&mcid=Live&classId=swordsman&sort=level_asc&pageNumber=2"));
        Assert.Contains("選択中の冒険者（Lv. 37 / 剣士 / #0）", multiSlot);
        Assert.Contains("別の冒険者（Lv. 21 / 剣士 / #1）", multiSlot);
        Assert.DoesNotContain("スロット 0", multiSlot);
        var idxAdv = multiSlot.IndexOf("冒険者</span>", StringComparison.Ordinal);
        var idxSwd = multiSlot.IndexOf("剣士</span>", StringComparison.Ordinal);
        var idxSage = multiSlot.IndexOf("アークセージ</span>", StringComparison.Ordinal);
        Assert.True(idxAdv >= 0 && idxSwd > idxAdv && idxSage > idxSwd, "Classes must render Starter -> 1st -> 3rd tier order");
        Assert.Contains("aria-valuemax=\"30\"", multiSlot);
        Assert.Contains("aria-valuemax=\"60\"", multiSlot);
        Assert.Contains("aria-valuemax=\"150\"", multiSlot);
        Assert.Contains("別の冒険者", multiSlot);
        Assert.DoesNotContain("onchange=", Regex.Match(multiSlot, "<select id=\"account-select\"[^>]*>").Value);
        Assert.Contains("表示する</button>", multiSlot);
        Assert.DoesNotContain(HttpMethod.Put, api.Methods);

        api.MultiSlot = false;
        var singleSlot = WebUtility.HtmlDecode(await client.GetStringAsync($"/players/{ProfileHandler.UserId:D}?accountId={ProfileHandler.FirstAccountId:D}"));
        Assert.Contains("id=\"account-select\"", singleSlot);
        Assert.Contains("disabled", singleSlot);
    }

    [Fact]
    public async Task AdminDirectory_UsesRecheckedWebAdmin_AndLosesAccessWhenRevoked()
    {
        var api = new ProfileHandler { Admin = true };
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);
        var body = WebUtility.HtmlDecode(await client.GetStringAsync("/players?includePrivate=true"));
        Assert.Contains("すべてのプレイヤーの情報を検索", body);
        Assert.Contains("非公開・管理者閲覧", body);
        Assert.Contains(api.Calls, uri => uri.Contains("include_private=true"));
        api.Admin = false;
        using var revoked = await client.GetAsync("/players?includePrivate=true");
        Assert.Equal(HttpStatusCode.Found, revoked.StatusCode);
    }

    [Fact]
    public async Task ApiFailure_ShowsRetryMessage_AndNotInventedZeroValues()
    {
        var api = new ProfileHandler { FailProfiles = true };
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);
        var body = WebUtility.HtmlDecode(await client.GetStringAsync("/MyPage"));
        Assert.Contains("プレイヤー情報を取得できませんでした", body);
        Assert.DoesNotContain("ar-stats", body);
    }

    [Fact]
    public async Task Logout_IsConfirmed_AndGetDoesNotSignOut()
    {
        var api = new ProfileHandler();
        await using var factory = new ProfileFactory(api);
        using var client = Client(factory);
        await Login(client);
        var body = WebUtility.HtmlDecode(await client.GetStringAsync("/Logout"));
        Assert.Contains("logout-confirm", body);
        Assert.Contains("ログアウトしますか？", body);
        Assert.Contains("キャンセル", body);
        using var stillLoggedIn = await client.GetAsync("/MyPage");
        Assert.Equal(HttpStatusCode.OK, stillLoggedIn.StatusCode);
        using var logout = await client.PostAsync("/Logout", new FormUrlEncodedContent(new Dictionary<string, string> { ["__RequestVerificationToken"] = Token(body) }));
        Assert.Equal(HttpStatusCode.Found, logout.StatusCode);
        using var after = await client.GetAsync("/MyPage");
        Assert.Equal(HttpStatusCode.Found, after.StatusCode);
    }

    private static HttpClient Client(ProfileFactory factory) => factory.CreateClient(new WebApplicationFactoryClientOptions { BaseAddress = new Uri("https://localhost"), AllowAutoRedirect = false });
    private static string Link(string body, string className) => Regex.Match(body, $"<a[^>]*class=\"[^\"]*{className}[^\"]*\"[^>]*href=\"([^\"]+)\"").Groups[1].Value;
    private static void AssertSearchState(string path, string mcid, string classId, string sort, string pageNumber, string includePrivate)
    {
        Assert.NotEmpty(path);
        var query = Microsoft.AspNetCore.WebUtilities.QueryHelpers.ParseQuery(new Uri("https://localhost" + path).Query);
        Assert.Equal(mcid, query["mcid"].ToString());
        Assert.Equal(classId, query["classId"].ToString());
        Assert.Equal(sort, query["sort"].ToString());
        Assert.Equal(pageNumber, query["pageNumber"].ToString());
        Assert.Equal(includePrivate, query["includePrivate"].ToString(), ignoreCase: true);
    }
    private static void AssertBestiaryState(string path)
    {
        Assert.NotEmpty(path);
        var query = Microsoft.AspNetCore.WebUtilities.QueryHelpers.ParseQuery(new Uri("https://localhost" + path).Query);
        Assert.Equal(ProfileHandler.FirstAccountId.ToString(), query["accountId"].ToString());
        Assert.Equal("森", query["query"].ToString());
        Assert.Equal("ENEMY", query["category"].ToString());
        Assert.Equal("name", query["sort"].ToString());
        Assert.Equal("2", query["pageNumber"].ToString());
    }
    private static string Token(string body) => WebUtility.HtmlDecode(Regex.Match(body, "name=\"__RequestVerificationToken\"[^>]*value=\"([^\"]+)\"").Groups[1].Value);
    private static async Task Login(HttpClient client)
    {
        var body = await client.GetStringAsync("/Login");
        using var response = await client.PostAsync("/Login", new FormUrlEncodedContent(new Dictionary<string, string> { ["__RequestVerificationToken"] = Token(body), ["LoginCode"] = "TEST-CODE" }));
        Assert.Equal(HttpStatusCode.Found, response.StatusCode);
    }

    private sealed class ProfileFactory(ProfileHandler handler) : WebApplicationFactory<Program>
    {
        protected override void ConfigureWebHost(IWebHostBuilder builder) => builder.WithIsolatedWebDependencies().ConfigureTestServices(services =>
        {
            services.AddHttpClient<WebAuthApiClient>().ConfigurePrimaryHttpMessageHandler(() => handler);
            services.AddHttpClient<PlayerProfileApiClient>().ConfigurePrimaryHttpMessageHandler(() => handler);
            services.AddHttpClient<BestiaryApiClient>().ConfigurePrimaryHttpMessageHandler(() => handler);
            services.AddHttpClient<NetworkManagementApiClient>().ConfigurePrimaryHttpMessageHandler(() => handler);
        });
    }

    private sealed class ProfileHandler : HttpMessageHandler
    {
        public bool BestiaryEquipment { get; init; }
        public const string HeadTexture = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHBzOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlL2FiYyJ9fX0=";
        public static readonly Guid UserId = Guid.Parse("11111111-1111-1111-1111-111111111111");
        public static readonly Guid FirstAccountId = Guid.Parse("22222222-2222-2222-2222-222222222222");
        public static readonly Guid SecondAccountId = Guid.Parse("33333333-3333-3333-3333-333333333333");
        public List<string> Calls { get; } = [];
        public List<HttpMethod> Methods { get; } = [];
        public bool Published { get; set; }
        public bool Admin { get; set; }
        public bool FailProfiles { get; set; }
        public bool EmptyBestiary { get; set; }
        public bool MultiSlot { get; set; }
        public bool ManyBestiaryMobs { get; set; }
        public bool VariedSpawnSources { get; set; }
        public string? LastVisibilityViewer { get; private set; }

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            var uri = request.RequestUri!;
            Calls.Add(uri.PathAndQuery);
            Methods.Add(request.Method);
            if (uri.AbsolutePath.EndsWith("challenges/consume")) return Json(new { codeAuthenticatedAt = DateTimeOffset.UtcNow, codeAuthenticationProof = "fixture-proof", sessionVersion = UserId, userUuid = UserId, mcid = "CookiePlayer", permission = 99, accountIds = Array.Empty<Guid>() });
            if (uri.AbsolutePath.EndsWith("credentials")) return Json(new { sessionVersion = UserId, enabled = false });
            if (uri.AbsolutePath.EndsWith("authorization")) return Json(new { webAdmin = Admin });
            if (uri.AbsolutePath.StartsWith("/api/network-management/bans/", StringComparison.Ordinal))
                return Json(new { userUuid = UserId, mcid = "LivePlayer", revision = 1, isBanned = false, isActive = false, isIndefinite = false, serverTimeUtc = "2026-09-16T00:00:00Z" });
            if (FailProfiles) return new(HttpStatusCode.ServiceUnavailable);
            if (uri.AbsolutePath.StartsWith("/api/web-bestiary"))
            {
                var bestiaryQuery = Microsoft.AspNetCore.WebUtilities.QueryHelpers.ParseQuery(uri.Query);
                var accountId = bestiaryQuery.GetValueOrDefault("account_id").ToString();
                if (accountId.Length > 0 && accountId != FirstAccountId.ToString()) return new(HttpStatusCode.NotFound);
                if (uri.AbsolutePath != "/api/web-bestiary" && uri.AbsolutePath != "/api/web-bestiary/zombie") return new(HttpStatusCode.NotFound);
                var account = new { accountId = FirstAccountId, accountName = "選択中の冒険者", slotIndex = 0 };
                var equipment = BestiaryEquipment
                    ? new
                    {
                        mainHand = "IRON_SWORD", offHand = "SHIELD", helmet = "DIAMOND_HELMET",
                        boots = "TEST_ITEM_WITHOUT_PNG", trim = new { material = "EMERALD", pattern = "WILD" },
                    }
                    : null;
                var mob = new
                {
                    mobId = "zombie", name = "森のゾンビ", category = "ENEMY", level = 5, entityType = "ZOMBIE", defeatCount = 1234L,
                    firstDefeatedAt = "2026-09-01T00:00:00Z", lastDefeatedAt = "2026-09-15T12:34:56Z", lore = new[] { "森を彷徨う敵。" },
                    equipment,
                    spawnSources = VariedSpawnSources ? new[] { "FIELD" } : Array.Empty<string>(),
                    levels = BestiaryEquipment ? new object[]
                    {
                        new { level = 5, name = "森のゾンビ", equipment },
                        new { level = 8, name = "森のゾンビ", equipment = new { mainHand = "BOW" } },
                    } : [],
                    baseStats = new[] { new { status = "HP", displayName = "体力", value = 120, displayValue = "120" } },
                    drops = new
                    {
                        exp = 40, money = new { min = 100, max = 200 }, hasAdditionalDrops = true,
                        items = new object[]
                        {
                            new { itemId = "fragment", name = "森のかけら", icon = "EMERALD", rate = 25.0, amount = "1-2", luckAffected = true },
                            new { itemId = "nox_sword", name = "ノクスソード", icon = "WOODEN_SWORD", customModelData = 21001, rate = 10.0 },
                            new { itemId = "forest_head", name = "森の頭像", icon = "PLAYER_HEAD", iconTexture = HeadTexture, rate = 1.0 },
                        },
                    },
                };
                var mobs = EmptyBestiary ? Array.Empty<object>() : ManyBestiaryMobs
                    ? Enumerable.Range(0, 24).Select(i => (object)new { mobId = $"other-{i}", name = "森のゾンビ", category = "ENEMY", level = 5, entityType = "ZOMBIE", defeatCount = 1L, lastDefeatedAt = "2026-09-15T12:34:56Z" }).Append(mob).ToArray()
                    : VariedSpawnSources
                    ? new object[]
                    {
                        mob,
                        new { mobId = "dungeon_skeleton", name = "遺跡スケルトン", category = "ENEMY", level = 15, entityType = "SKELETON", spawnSources = new[] { "DUNGEON" }, defeatCount = 12L, lastDefeatedAt = "2026-09-15T11:00:00Z" },
                        new { mobId = "boss_charon", name = "冥河の渡し守カロン", category = "BOSS", level = 20, entityType = "BOGGED", spawnSources = new[] { "BOSS_INSTANCE" }, defeatCount = 2L, lastDefeatedAt = "2026-09-15T10:00:00Z" },
                    }
                    : new object[] { mob };
                return uri.AbsolutePath == "/api/web-bestiary"
                    ? Json(new { currentAccount = account, accounts = new[] { account }, mobs, totalDefeats = EmptyBestiary ? 0L : 1234L })
                    : Json(new { currentAccount = account, accounts = new[] { account }, mob, totalDefeats = 1234L });
            }
            if (request.Method == HttpMethod.Put)
            {
                var data = await request.Content!.ReadFromJsonAsync<JsonElement>(ct);
                Published = data.GetProperty("isPublic").GetBoolean();
                LastVisibilityViewer = Microsoft.AspNetCore.WebUtilities.QueryHelpers.ParseQuery(uri.Query)["viewer_user_uuid"];
                return Json(new { isPublic = Published });
            }
            var requestedAccountId = Microsoft.AspNetCore.WebUtilities.QueryHelpers.ParseQuery(uri.Query).GetValueOrDefault("account_id").ToString();
            var secondSelected = MultiSlot && string.Equals(requestedAccountId, SecondAccountId.ToString(), StringComparison.OrdinalIgnoreCase);
            var currentAccount = new
            {
                accountId = secondSelected ? SecondAccountId : FirstAccountId, accountName = secondSelected ? "別の冒険者" : "選択中の冒険者", slotIndex = secondSelected ? 1 : 0, playerLevel = secondSelected ? 21 : 37,
                classId = "swordsman", className = "剣士", classLevel = 12, gold = 543210L, totalMobDefeats = 1234L, updatedAt = "2026-09-15T12:34:56Z",
                classProgresses = new[]
                {
                    new { classId = "adventurer", className = "冒険者", level = 16 },
                    new { classId = "arc_sage", className = "アークセージ", level = 1 },
                    new { classId = "swordsman", className = "剣士", level = 12 },
                },
                connection = new { status = "online", channelName = "fixture-private-shard", worldName = "アルネリア",
                    x = 1.5, y = 64.0, z = 8.0, observedAtUtc = DateTime.UtcNow },
                skillTree = new { structureId = "main", name = "冒険の始まり", rootNodeId = "1000", nodes = new[] { new { nodeId = "1000", name = "力の覚醒", icon = "DIAMOND_SWORD", pointType = "PP", pointCost = 1, x = 0, y = 0, z = 0, isUnlocked = true } }, edges = Array.Empty<object>() },
            };
            var accounts = MultiSlot
                ? new[] { new { accountId = FirstAccountId, accountName = "選択中の冒険者", slotIndex = 0, playerLevel = 37, classId = "swordsman", className = "剣士" }, new { accountId = SecondAccountId, accountName = "別の冒険者", slotIndex = 1, playerLevel = 21, classId = "swordsman", className = "剣士" } }
                : new[] { new { accountId = FirstAccountId, accountName = "選択中の冒険者", slotIndex = 0, playerLevel = 37, classId = "swordsman", className = "剣士" } };
            var profile = new { userUuid = UserId, mcid = "LivePlayer", permission = 0, isPublic = Published, currentAccount, accounts };
            return uri.AbsolutePath == "/api/web-profiles"
                ? Json(new { profiles = new[] { new { userUuid = UserId, mcid = "LivePlayer", isPublic = Published, account = accounts[0] } }, classes = new[] { new { id = "swordsman", name = "剣士" } }, page = 1, pageSize = 20, totalCount = 40 })
                : Json(profile);
        }
        private static HttpResponseMessage Json(object data) => new(HttpStatusCode.OK) { Content = JsonContent.Create(data) };
    }
}
