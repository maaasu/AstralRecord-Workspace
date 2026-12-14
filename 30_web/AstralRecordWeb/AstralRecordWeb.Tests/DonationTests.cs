using System.Net;
using System.Net.Http.Json;
using System.Text.RegularExpressions;
using AstralRecordWeb.Models;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Mvc.Testing;
using Microsoft.AspNetCore.TestHost;
using Microsoft.AspNetCore.WebUtilities;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.DependencyInjection;
using Xunit;

namespace AstralRecordWeb.Tests;

public sealed class DonationTests
{
    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task DetailDisplaysPaymentValues_OrBasicInformationWithUnavailableMessage(bool entriesAvailable)
    {
        var api = new DonationHandler
        {
            Admin = true,
            Entries = entriesAvailable
                ? [new() { Method = "amazon", Value = "ABC12345-GIFT", DeclaredAmount = 300 },
                   new() { Method = "paypay", Value = "https://pay.paypay.ne.jp/fixture-link", DeclaredAmount = 200 }]
                : [],
        };
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        await Login(client);
        var response = await client.GetAsync("/Admin/Donations/Detail/" + DonationHandler.Id);
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        var html = WebUtility.HtmlDecode(await response.Content.ReadAsStringAsync());
        Assert.Contains("TestPlayer", html);
        Assert.Contains("申告額：500", html);
        Assert.Contains("確認中", html);
        Assert.True(response.Headers.CacheControl!.NoStore);
        Assert.Equal("no-referrer", Assert.Single(response.Headers.GetValues("Referrer-Policy")));
        Assert.Equal(entriesAvailable, html.Contains("ABC12345-GIFT", StringComparison.Ordinal));
        Assert.Equal(entriesAvailable, html.Contains("https://pay.paypay.ne.jp/fixture-link", StringComparison.Ordinal));
        Assert.Equal(!entriesAvailable, html.Contains("支払い情報を読み出せません。", StringComparison.Ordinal));
    }

    [Theory]
    [InlineData(true, true, 27, true, true)]
    [InlineData(true, true, 0, true, false)]
    [InlineData(true, true, 27, false, false)]
    [InlineData(true, false, 27, true, false)]
    [InlineData(false, true, 27, true, false)]
    public async Task MenuPendingBadgeRequiresVerifiedAdmin_AndSuccessfulPositiveCount(bool admin, bool verified, int pendingCount, bool available, bool visible)
    {
        var api = new DonationHandler { Admin = admin, Verified = verified, PendingCount = pendingCount, CountAvailable = available };
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        Assert.DoesNotContain("ar-menu-badge", await client.GetStringAsync("/Login"));
        Assert.Equal(0, api.CountCalls);
        await Login(client);
        var html = await client.GetStringAsync("/Donations");
        Assert.Equal(visible, html.Contains("class=\"ar-menu-badge\"", StringComparison.Ordinal));
        Assert.Equal(admin && verified ? 1 : 0, api.CountCalls);
        if (visible)
        {
            Assert.Contains("</span>27<span", html);
            Assert.Equal(DonationHandler.Actor, api.LastActor);
            Assert.Equal("fixture-donation-key", api.LastWebKey);
        }
    }

    [Fact]
    public async Task OAuth_ExpiredLoginDoesNotCopyCodeIntoLoginReturnUrl()
    {
        await using var factory = new DonationFactory(new DonationHandler());
        using var client = Client(factory);
        var response = await client.GetAsync("/Donations/Discord?code=sensitive-code&state=sensitive-state");
        Assert.Equal(HttpStatusCode.Found, response.StatusCode);
        Assert.DoesNotContain("sensitive", response.Headers.Location!.OriginalString);
        Assert.DoesNotContain("Discord", response.Headers.Location.OriginalString);
        Assert.Equal("no-referrer", Assert.Single(response.Headers.GetValues("Referrer-Policy")));
        Assert.True(response.Headers.CacheControl!.NoStore);
    }

    [Theory]
    [InlineData(true, true, true)]
    [InlineData(true, false, true)]
    [InlineData(false, false, true)]
    [InlineData(false, false, false)]
    public async Task LoginSettings_ShowsDiscordStatusAndAppropriateAction(bool linked, bool guildMember, bool statusAvailable)
    {
        var api = new DonationHandler { HasDiscordLink = linked, IsGuildMember = guildMember, DiscordStatusAvailable = statusAvailable };
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        await Login(client);

        var html = WebUtility.HtmlDecode(await client.GetStringAsync("/LoginSettings?actor_user_uuid=" + Guid.NewGuid()));

        Assert.Contains("<h1>ログイン・連携設定</h1>", html);
        Assert.Contains("ID・パスワードでのログイン", html);
        Assert.Contains("id=\"discord\"", html);
        Assert.Contains("rel=\"noopener noreferrer\"", html);
        Assert.Contains("公式Discordに参加", html);
        Assert.Equal(DonationHandler.Actor, api.LastActor);
        Assert.Equal("fixture-donation-key", api.LastWebKey);
        if (!statusAvailable)
        {
            Assert.Contains("連携状態を確認できませんでした", html);
            Assert.DoesNotContain("未連携", html);
            return;
        }

        Assert.Contains("action=\"/Donations/Discord\"", html);
        Assert.Contains("name=\"returnUrl\" value=\"/LoginSettings\"", html);
        if (linked)
        {
            Assert.Contains("連携済み", html);
            Assert.Contains("Fixture", html);
            Assert.Contains("100000000000000001", html);
            Assert.Contains(guildMember ? "参加を確認済み" : "参加を確認できていません", html);
            Assert.Contains("2026/11/28 02:30（日本時間）", html);
            Assert.Contains("連携情報を更新する", html);
            Assert.DoesNotContain("Discordを連携する", html);
        }
        else
        {
            Assert.Contains("未連携", html);
            Assert.Contains("Discordを連携する", html);
            Assert.DoesNotContain("Discordユーザー ID", html);
            Assert.DoesNotContain("連携情報を更新する", html);
        }
    }

    [Theory]
    [InlineData(true, true, true)]
    [InlineData(true, false, false)]
    [InlineData(false, false, false)]
    public async Task Donations_ShowsShortDiscordNoticeAndOnlyShowsFormForGuildMembers(bool linked, bool guildMember, bool canApply)
    {
        await using var factory = new DonationFactory(new DonationHandler { HasDiscordLink = linked, IsGuildMember = guildMember });
        using var client = Client(factory);
        await Login(client);

        var html = WebUtility.HtmlDecode(await client.GetStringAsync("/Donations"));

        Assert.Contains("<h1>寄付</h1>", html);
        Assert.Matches(@"href=""/Donations""[^>]*>[\s\S]*?寄付[\s\S]*?</a>", html);
        Assert.Matches(@"href=""/LoginSettings""[^>]*>[\s\S]*?ログイン・連携設定[\s\S]*?</a>", html);
        Assert.DoesNotContain("寄付とDiscord連携", html);
        Assert.DoesNotContain("<h2>Discord連携</h2>", html);
        Assert.Contains("href=\"/LoginSettings#discord\"", html);
        Assert.Equal(canApply, html.Contains("data-donation-form", StringComparison.Ordinal));
        if (canApply)
        {
            Assert.Contains("Discord連携中：Fixture", html);
            Assert.Contains("ログイン・連携設定で確認・変更", html);
        }
        else
        {
            Assert.Contains("寄付の申請には、Discord連携と公式Discordサーバーへの参加が必要です。", html);
            Assert.Contains("ログイン・連携設定で連携する", html);
        }
    }

    [Fact]
    public async Task Submission_RequiresLoginCsrfConsentAndMatchingAmounts_UsesCookieActor()
    {
        var api = new DonationHandler();
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        Assert.Equal(HttpStatusCode.Found, (await client.GetAsync("/Donations")).StatusCode);
        await Login(client);
        var html = await client.GetStringAsync("/Donations");
        Assert.Contains("Input.Entries[0].Value", html);
        Assert.Equal(HttpStatusCode.BadRequest, (await client.PostAsync("/Donations", new FormUrlEncodedContent(Form()))).StatusCode);
        var fields = Form(Token(html));
        fields["Input.DeclaredAmount"] = "600";
        await client.PostAsync("/Donations", new FormUrlEncodedContent(fields));
        Assert.Equal(0, api.Creates);
        fields["Input.DeclaredAmount"] = "500";
        fields["Input.Agree"] = "false";
        await client.PostAsync("/Donations", new FormUrlEncodedContent(fields));
        Assert.Equal(0, api.Creates);
        fields["Input.Agree"] = "true";
        var saved = await client.PostAsync("/Donations?actor_user_uuid=" + Guid.NewGuid(), new FormUrlEncodedContent(fields));
        Assert.Equal(HttpStatusCode.Found, saved.StatusCode);
        Assert.Equal(1, api.Creates);
        Assert.Equal(DonationHandler.Actor, api.LastActor);
        Assert.Equal("fixture-donation-key", api.LastWebKey);
        Assert.Contains("2026-09-26", api.LastBody);
    }

    [Theory]
    [InlineData("0")]
    [InlineData("-1")]
    [InlineData(" ")]
    [InlineData("one")]
    [InlineData("1000001")]
    public async Task Approval_InvalidOverrideNeverFallsBackToDeclaredAmount(string amount)
    {
        var api = new DonationHandler { Admin = true };
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        await Login(client);
        var url = "/Admin/Donations/Detail/" + DonationHandler.Id;
        var html = await client.GetStringAsync(url);
        var response = await client.PostAsync(url + "?handler=Approve", new FormUrlEncodedContent(new Dictionary<string, string>
        { ["__RequestVerificationToken"] = Token(html), ["ApprovedAmount"] = amount, ["ConfirmReceived"] = "true" }));
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        Assert.Equal(0, api.Approvals);
    }

    [Theory]
    [InlineData("", "null")]
    [InlineData("400", "400")]
    public async Task Approval_EmptyMeansDeclared_ExplicitAmountIsForwarded(string amount, string expectedJson)
    {
        var api = new DonationHandler { Admin = true };
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        await Login(client);
        var url = "/Admin/Donations/Detail/" + DonationHandler.Id;
        var html = await client.GetStringAsync(url);
        var response = await client.PostAsync(url + "?handler=Approve", new FormUrlEncodedContent(new Dictionary<string, string>
        { ["__RequestVerificationToken"] = Token(html), ["ApprovedAmount"] = amount, ["ConfirmReceived"] = "true" }));
        Assert.Equal(HttpStatusCode.Found, response.StatusCode);
        Assert.Equal(1, api.Approvals);
        Assert.Equal("{\"approvedAmount\":" + expectedJson + "}", api.LastBody);
    }

    [Fact]
    public async Task AdminPermissionIsRechecked_AndOAuthCallbackRejectsMissingState()
    {
        var api = new DonationHandler();
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        await Login(client);
        Assert.Equal(HttpStatusCode.Found, (await client.GetAsync("/Admin/Donations")).StatusCode);
        Assert.Equal(0, api.AdminLists);
        var callback = await client.GetAsync("/Donations/Discord?code=untrusted&state=forged");
        Assert.Equal(HttpStatusCode.Found, callback.StatusCode);
        Assert.Equal(0, api.Links);
        var html = await client.GetStringAsync("/Donations");
        var start = await client.PostAsync("/Donations/Discord", new FormUrlEncodedContent(new Dictionary<string, string> { ["__RequestVerificationToken"] = Token(html) }));
        Assert.Equal(HttpStatusCode.Found, start.StatusCode);
        Assert.Equal("discord.com", start.Headers.Location!.Host);
        var query = QueryHelpers.ParseQuery(start.Headers.Location.Query);
        Assert.Equal("identify guilds.members.read", query["scope"].ToString());
        Assert.Equal("S256", query["code_challenge_method"].ToString());
        var cookie = start.Headers.GetValues("Set-Cookie").Single(x => x.StartsWith("__Host-AstralRecordDiscord="));
        Assert.Contains("secure", cookie);
        Assert.Contains("httponly", cookie);
        Assert.Contains("samesite=lax", cookie);
    }

    [Theory]
    [InlineData("https://pay.paypay.ne.jp/example", true)]
    [InlineData("https://pay.paypay.ne.jp.evil.test/example", false)]
    [InlineData("http://pay.paypay.ne.jp/example", false)]
    [InlineData("https://attacker@pay.paypay.ne.jp/example", false)]
    public void PayPayUrlAllowsOnlyOfficialHttpsHost(string value, bool valid) =>
        Assert.Equal(valid, AstralRecordWeb.Pages.Donations.IndexModel.IsPayPayUrl(value));

    [Theory]
    [InlineData("/LoginSettings", "/LoginSettings")]
    [InlineData("/Donations", "/Donations")]
    [InlineData(null, "/LoginSettings")]
    [InlineData("https://example.test/Donations", "/LoginSettings")]
    [InlineData("//example.test/Donations", "/LoginSettings")]
    [InlineData("/Donations?next=https://example.test", "/LoginSettings")]
    public async Task OAuth_ValidCallbackUsesAllowedReturnPageAndConsumedStateCannotReplay(string? returnUrl, string destination)
    {
        var api = new DonationHandler();
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        await Login(client);
        var state = await StartDiscordLink(client, returnUrl);
        var callbackUrl = "/Donations/Discord?code=fixture-code&returnUrl=https://example.test&state=" + state;
        var callback = await client.GetAsync(callbackUrl);
        Assert.Equal(HttpStatusCode.Found, callback.StatusCode);
        Assert.Equal(destination, callback.Headers.Location?.OriginalString);
        Assert.Equal(1, api.TokenExchanges);
        Assert.Equal(1, api.Links);
        Assert.Contains("fixture-access", api.LastBody);
        Assert.DoesNotContain("fixture-access", callback.Headers.ToString());
        Assert.Contains("Discordを連携し、公式サーバーへの参加を確認しました。", WebUtility.HtmlDecode(await client.GetStringAsync(destination)));
        await client.GetAsync(callbackUrl);
        Assert.Equal(1, api.TokenExchanges);
        Assert.Equal(1, api.Links);
    }

    [Theory]
    [InlineData("/LoginSettings")]
    [InlineData("/Donations")]
    public async Task OAuth_DeniedCallbackUsesSavedReturnPageAndShowsMessage(string destination)
    {
        var api = new DonationHandler();
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        await Login(client);

        var state = await StartDiscordLink(client, destination);
        var callback = await client.GetAsync("/Donations/Discord?error=access_denied&state=" + state);

        Assert.Equal(HttpStatusCode.Found, callback.StatusCode);
        Assert.Equal(destination, callback.Headers.Location?.OriginalString);
        Assert.Equal(0, api.TokenExchanges);
        Assert.Equal(0, api.Links);
        Assert.Contains("Discord連携は完了していません。", WebUtility.HtmlDecode(await client.GetStringAsync(destination)));
    }

    [Fact]
    public async Task OAuth_CookieWithMismatchedStateNeverExchangesCode()
    {
        var api = new DonationHandler();
        await using var factory = new DonationFactory(api);
        using var client = Client(factory);
        await Login(client);
        var state = await StartDiscordLink(client, "/Donations");
        var mismatchedState = (state[0] == 'A' ? 'B' : 'A') + state[1..];
        var callback = await client.GetAsync("/Donations/Discord?code=fixture-code&state=" + mismatchedState);
        Assert.Equal("/Donations", callback.Headers.Location?.OriginalString);
        Assert.Equal(0, api.TokenExchanges);
        Assert.Equal(0, api.Links);
    }

    private static async Task<string> StartDiscordLink(HttpClient client, string? returnUrl)
    {
        var html = await client.GetStringAsync("/LoginSettings");
        var fields = new Dictionary<string, string> { ["__RequestVerificationToken"] = Token(html) };
        if (returnUrl is not null) fields["returnUrl"] = returnUrl;
        var response = await client.PostAsync("/Donations/Discord", new FormUrlEncodedContent(fields));
        Assert.Equal(HttpStatusCode.Found, response.StatusCode);
        return QueryHelpers.ParseQuery(response.Headers.Location!.Query)["state"].ToString();
    }

    private static Dictionary<string, string> Form(string? token = null)
    {
        var fields = new Dictionary<string, string>
        {
            ["Input.OperationId"] = Guid.NewGuid().ToString(), ["Input.DeclaredAmount"] = "500", ["Input.Agree"] = "true",
            ["Input.Entries[0].Method"] = "amazon", ["Input.Entries[0].Value"] = "fixture-gift-code", ["Input.Entries[0].DeclaredAmount"] = "500",
        };
        if (token is not null) fields["__RequestVerificationToken"] = token;
        return fields;
    }
    private static string Token(string html) => WebUtility.HtmlDecode(Regex.Match(html, "name=\"__RequestVerificationToken\"[^>]*value=\"([^\"]+)\"").Groups[1].Value);
    private static HttpClient Client(DonationFactory factory) => factory.CreateClient(new WebApplicationFactoryClientOptions { BaseAddress = new Uri("https://localhost"), AllowAutoRedirect = false });
    private static async Task Login(HttpClient client)
    {
        var html = await client.GetStringAsync("/Login");
        Assert.Equal(HttpStatusCode.Found, (await client.PostAsync("/Login", new FormUrlEncodedContent(new Dictionary<string, string>
        { ["__RequestVerificationToken"] = Token(html), ["LoginCode"] = "TEST-CODE" }))).StatusCode);
    }
    private sealed class DonationFactory(DonationHandler handler) : WebApplicationFactory<Program>
    {
        protected override void ConfigureWebHost(IWebHostBuilder builder)
        {
            builder.ConfigureAppConfiguration((_, config) => config.AddInMemoryCollection(new Dictionary<string, string?>
            {
                ["Donations:WebKey"] = "fixture-donation-key", ["Donations:DiscordClientId"] = "fixture-client",
                ["Donations:DiscordClientSecret"] = "fixture-secret", ["Donations:DiscordRedirectUri"] = "https://localhost/Donations/Discord",
            }));
            builder.WithIsolatedWebDependencies().ConfigureTestServices(services =>
            {
                services.AddHttpClient<WebAuthApiClient>().ConfigurePrimaryHttpMessageHandler(() => handler);
                services.AddHttpClient<DonationApiClient>().ConfigurePrimaryHttpMessageHandler(() => handler);
                services.AddHttpClient<DiscordOAuthClient>().ConfigurePrimaryHttpMessageHandler(() => handler);
            });
        }
    }
    private sealed class DonationHandler : HttpMessageHandler
    {
        public static readonly Guid Actor = Guid.Parse("11111111-1111-1111-1111-111111111111");
        public static readonly Guid Id = Guid.Parse("22222222-2222-2222-2222-222222222222");
        public bool Admin { get; init; }
        public IReadOnlyList<DonationEntry> Entries { get; init; } = [];
        public bool Verified { get; init; } = true;
        public bool HasDiscordLink { get; init; } = true;
        public bool IsGuildMember { get; init; } = true;
        public bool DiscordStatusAvailable { get; init; } = true;
        public int PendingCount { get; init; }
        public bool CountAvailable { get; init; } = true;
        public int CountCalls { get; private set; }
        public int Creates { get; private set; }
        public int Approvals { get; private set; }
        public int Links { get; private set; }
        public int TokenExchanges { get; private set; }
        public int AdminLists { get; private set; }
        public Guid? LastActor { get; private set; }
        public string? LastWebKey { get; private set; }
        public string LastBody { get; private set; } = "";
        private DiscordLink? DiscordProfile => HasDiscordLink ? new()
        {
            DiscordUserId = "100000000000000001", DiscordName = "Fixture", IsGuildMember = IsGuildMember,
            VerifiedAtUtc = new DateTimeOffset(2026, 11, 27, 17, 30, 0, TimeSpan.Zero),
        } : null;

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            var path = request.RequestUri!.AbsolutePath;
            if (path == "/api/oauth2/token")
            {
                TokenExchanges++;
                var form = await request.Content!.ReadAsStringAsync(ct);
                Assert.Contains("code_verifier=", form);
                Assert.Contains("client_secret=fixture-secret", form);
                return Json(new { access_token = "fixture-access", refresh_token = "fixture-refresh" });
            }
            if (path.EndsWith("/challenges/consume")) return Json(new { codeAuthenticatedAt = DateTimeOffset.UtcNow, codeAuthenticationProof = Verified ? "fixture-proof" : null, sessionVersion = Actor, userUuid = Actor, mcid = "TestPlayer", permission = 0, accountIds = Array.Empty<Guid>() });
            if (path.EndsWith("/credentials")) return Json(new { sessionVersion = Actor, enabled = false });
            if (path.EndsWith("/authorization")) return Json(new { webAdmin = Admin });
            var query = QueryHelpers.ParseQuery(request.RequestUri.Query);
            if (query.TryGetValue("actor_user_uuid", out var value) && Guid.TryParse(value, out var actor)) LastActor = actor;
            LastWebKey = request.Headers.TryGetValues("X-Donation-Web-Key", out var keys) ? keys.Single() : null;
            if (request.Content is not null) LastBody = await request.Content.ReadAsStringAsync(ct);
            if (path == "/api/donations/admin/pending-count")
            {
                CountCalls++;
                return CountAvailable ? Json(new { pendingCount = PendingCount }) : new(HttpStatusCode.ServiceUnavailable);
            }
            if (path == "/api/donations/discord")
            {
                if (request.Method == HttpMethod.Get)
                {
                    if (!DiscordStatusAvailable) return new(HttpStatusCode.ServiceUnavailable);
                    return DiscordProfile is { } profile ? Json(profile) : new(HttpStatusCode.NotFound);
                }
                Links++;
                return Json(DiscordProfile!);
            }
            if (path.EndsWith("/approve")) { Approvals++; return Json(Donation()); }
            if (path == "/api/donations" && request.Method == HttpMethod.Post) { Creates++; return Json(Donation()); }
            if (path == "/api/donations" || path == "/api/donations/admin")
            {
                if (path.EndsWith("/admin")) AdminLists++;
                return Json(new { totalApprovedAmount = 500, totalCount = 1, requests = new[] { Donation() }, discordLink = DiscordProfile });
            }
            if (path == "/api/donations/" + Id) return Json(Donation());
            return new(HttpStatusCode.NotFound);
        }
        private object Donation() => new { id = Id, userUuid = Actor, mcid = "TestPlayer", declaredAmount = 500, status = "Reviewing", createdAtUtc = DateTimeOffset.UtcNow, entries = Entries };
        private static HttpResponseMessage Json(object body) => new(HttpStatusCode.OK) { Content = JsonContent.Create(body) };
    }
}
