using AstralRecordWeb.Options;
using AstralRecordWeb.Services;
using AstralRecordWeb.Authorization;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Authentication.Cookies;
using Microsoft.Extensions.FileProviders;
using Microsoft.Extensions.Options;
using System.Threading.RateLimiting;

var builder = WebApplication.CreateBuilder(args);

// Add services to the container.
builder.Services.AddRazorPages();
builder.Services.AddMemoryCache();
builder.Services.AddSingleton<ItemTextureCatalog>();
builder.Services.AddHttpClient<MinecraftAvatarService>(client =>
{
    client.Timeout = TimeSpan.FromSeconds(4);
    client.MaxResponseContentBufferSize = 256 * 1024;
}).ConfigurePrimaryHttpMessageHandler(() => new HttpClientHandler
{
    AllowAutoRedirect = false,
    UseCookies = false
});
builder.Services.AddSingleton(TimeProvider.System);
builder.Services.Configure<DonationOptions>(builder.Configuration.GetSection(DonationOptions.SectionName));
builder.Services.AddHttpClient<DonationApiClient>((services, client) =>
{
    var api = services.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    var donations = services.GetRequiredService<IOptions<DonationOptions>>().Value;
    client.BaseAddress = new Uri(api.BaseUrl);
    client.Timeout = TimeSpan.FromSeconds(30);
    if (!string.IsNullOrWhiteSpace(api.ApiKey)) client.DefaultRequestHeaders.Add("X-Api-Key", api.ApiKey);
    if (!string.IsNullOrWhiteSpace(donations.WebKey)) client.DefaultRequestHeaders.Add("X-Donation-Web-Key", donations.WebKey);
}).RedactLoggedHeaders(new[] { "X-Api-Key", "X-Donation-Web-Key" });
builder.Services.AddHttpClient<PaidServicesApiClient>((services, client) =>
{
    var api = services.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    var donations = services.GetRequiredService<IOptions<DonationOptions>>().Value;
    client.BaseAddress = new Uri(api.BaseUrl);
    client.Timeout = TimeSpan.FromSeconds(30);
    if (!string.IsNullOrWhiteSpace(api.ApiKey)) client.DefaultRequestHeaders.Add("X-Api-Key", api.ApiKey);
    if (!string.IsNullOrWhiteSpace(donations.WebKey)) client.DefaultRequestHeaders.Add("X-Donation-Web-Key", donations.WebKey);
}).RedactLoggedHeaders(new[] { "X-Api-Key", "X-Donation-Web-Key" });
builder.Services.AddHttpClient<DiscordOAuthClient>(client => client.Timeout = TimeSpan.FromSeconds(20));
builder.Services.AddScoped<WebSessionEvents>();
builder.Services.AddRateLimiter(options =>
{
    options.RejectionStatusCode = StatusCodes.Status429TooManyRequests;
    options.AddPolicy("WebAuthentication", context => HttpMethods.IsPost(context.Request.Method)
        ? RateLimitPartition.GetFixedWindowLimiter(context.Connection.RemoteIpAddress?.ToString() ?? "unknown", _ => new FixedWindowRateLimiterOptions
        {
            PermitLimit = 20,
            Window = TimeSpan.FromMinutes(1),
            QueueLimit = 0,
        })
        : RateLimitPartition.GetNoLimiter("read"));
    options.OnRejected = async (context, ct) =>
    {
        context.HttpContext.Response.Headers.RetryAfter = "60";
        context.HttpContext.Response.ContentType = "text/plain; charset=utf-8";
        await context.HttpContext.Response.WriteAsync("試行回数が多すぎます。1分ほど待ってからもう一度お試しください。", ct);
    };
});
builder.Services.AddSingleton<IMinecraftStatusProbe, MinecraftStatusProbe>();
builder.Services.AddSingleton<MinecraftServerStatusService>();
builder.Services
    .AddOptions<PublicSiteOptions>()
    .Bind(builder.Configuration.GetSection(PublicSiteOptions.SectionName))
    .Validate(
        options => Enum.IsDefined(options.Phase),
        $"{PublicSiteOptions.SectionName}:Phase must be OpenAlpha or Release.")
    .Validate(
        options => !string.IsNullOrWhiteSpace(options.JavaServerAddress),
        $"{PublicSiteOptions.SectionName}:JavaServerAddress is required.")
    .Validate(
        options => options.JavaServerPort is >= 1 and <= 65535,
        $"{PublicSiteOptions.SectionName}:JavaServerPort must be between 1 and 65535.")
    .Validate(
        options => options.BedrockServerPort is >= 1 and <= 65535,
        $"{PublicSiteOptions.SectionName}:BedrockServerPort must be between 1 and 65535.")
    .ValidateOnStart();
builder.Services.Configure<AstralRecordApiOptions>(
    builder.Configuration.GetSection(AstralRecordApiOptions.SectionName));
builder.Services
    .AddOptions<ReleaseNoteOptions>()
    .Bind(builder.Configuration.GetSection(ReleaseNoteOptions.SectionName))
    .Validate(
        options => Uri.TryCreate(options.PublicBaseUrl, UriKind.Absolute, out var uri)
            && uri.Scheme == Uri.UriSchemeHttps,
        $"{ReleaseNoteOptions.SectionName}:PublicBaseUrl must be an HTTPS URL.")
    .ValidateOnStart();
builder.Services.PostConfigure<ReleaseNoteOptions>(options =>
{
    if (builder.Environment.IsDevelopment())
        options.SyncOnStartup = false;
});
builder.Services
    .AddAuthentication(CookieAuthenticationDefaults.AuthenticationScheme)
    .AddCookie(options =>
    {
        options.LoginPath = "/Login";
        options.LogoutPath = "/Logout";
        options.AccessDeniedPath = "/Login";
        options.ExpireTimeSpan = TimeSpan.FromHours(12);
        options.SlidingExpiration = false;
        options.Cookie.HttpOnly = true;
        options.Cookie.SameSite = SameSiteMode.Lax;
        options.Cookie.SecurePolicy = CookieSecurePolicy.Always;
        options.EventsType = typeof(WebSessionEvents);
    });
builder.Services.AddAuthorization(options =>
{
    options.AddPolicy("WebAdminVisible", policy =>
    {
        policy.RequireAuthenticatedUser();
        policy.Requirements.Add(new WebAdminRequirement(requireRecentCode: false));
    });
    options.AddPolicy("WebAdminOnly", policy =>
    {
        policy.RequireAuthenticatedUser();
        policy.Requirements.Add(new WebAdminRequirement());
    });
    options.AddPolicy("BuilderOrAdmin", policy =>
    {
        policy.RequireAuthenticatedUser();
        policy.Requirements.Add(new BuilderAccessRequirement());
    });
});
builder.Services.AddScoped<IAuthorizationHandler, WebAdminAuthorizationHandler>();
builder.Services.AddScoped<IAuthorizationHandler, BuilderAccessAuthorizationHandler>();
builder.Services.AddScoped<GameReference>();
builder.Services.AddHttpClient(GameReference.DevClient, client =>
{
    client.BaseAddress = new Uri("https://app-01:1444/");
    client.Timeout = TimeSpan.FromSeconds(10);
}).ConfigurePrimaryHttpMessageHandler(() => new HttpClientHandler
{
    AllowAutoRedirect = false,
    UseCookies = false
}).RemoveAllLoggers();
builder.Services.AddHttpClient<SkillTreeEditorApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);
    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
});
builder.Services.AddHttpClient<PlayerProfileApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);
    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
});
builder.Services.AddHttpClient<BestiaryApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);
    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
});
builder.Services.AddHttpClient<WebAuthApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);

    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
});
builder.Services.AddHttpClient<BuilderSchematicApiClient>((services, client) =>
{
    var api = services.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    client.BaseAddress = new Uri(api.BaseUrl);
    client.Timeout = TimeSpan.FromSeconds(20);
    client.MaxResponseContentBufferSize = 64 * 1024;
    if (!string.IsNullOrWhiteSpace(api.ApiKey)) client.DefaultRequestHeaders.Add("X-Api-Key", api.ApiKey);
}).ConfigurePrimaryHttpMessageHandler(() => new HttpClientHandler
{
    AllowAutoRedirect = false,
    UseCookies = false
}).RemoveAllLoggers();
builder.Services.AddHttpClient<BuildTicketApiClient>((services, client) =>
{
    var api = services.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    client.BaseAddress = new Uri(api.BaseUrl);
    client.Timeout = TimeSpan.FromSeconds(60);
    if (!string.IsNullOrWhiteSpace(api.ApiKey))
        client.DefaultRequestHeaders.Add("X-Api-Key", api.ApiKey);
}).RedactLoggedHeaders(new[] { "X-Api-Key" });
builder.Services.AddHttpClient<NetworkManagementApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);
    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
});
builder.Services.AddHttpClient<DefenseManagementApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);
    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
    var defenseWebKey = serviceProvider.GetRequiredService<IConfiguration>()["Defense:WebKey"];
    if (!string.IsNullOrWhiteSpace(defenseWebKey))
        httpClient.DefaultRequestHeaders.Add("X-Defense-Web-Key", defenseWebKey);
});
builder.Services.AddHttpClient<PlayerAdminApiClient>((serviceProvider, httpClient) =>
{
    var api = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(api.BaseUrl);
    httpClient.Timeout = TimeSpan.FromSeconds(30);
    if (!string.IsNullOrWhiteSpace(api.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", api.ApiKey);
}).RedactLoggedHeaders(new[] { "X-Api-Key" });
builder.Services.AddHttpClient<ActivityHistoryApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);
    httpClient.Timeout = TimeSpan.FromSeconds(20);
    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
});
builder.Services.AddHttpClient<ItemMasterApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);
    httpClient.Timeout = TimeSpan.FromSeconds(20);

    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
});
builder.Services.AddHttpClient<MarketApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    var donations = serviceProvider.GetRequiredService<IOptions<DonationOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);

    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
    if (!string.IsNullOrWhiteSpace(donations.WebKey))
        httpClient.DefaultRequestHeaders.Add("X-Donation-Web-Key", donations.WebKey);
}).RedactLoggedHeaders(new[] { "X-Api-Key", "X-Donation-Web-Key" });
builder.Services.AddHttpClient<ReleaseNoteApiClient>((serviceProvider, httpClient) =>
{
    var options = serviceProvider.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    httpClient.BaseAddress = new Uri(options.BaseUrl);

    if (!string.IsNullOrWhiteSpace(options.ApiKey))
        httpClient.DefaultRequestHeaders.Add("X-Api-Key", options.ApiKey);
});
builder.Services.AddHttpClient<ResourcePackApiClient>((services, client) =>
{
    var api = services.GetRequiredService<IOptions<AstralRecordApiOptions>>().Value;
    client.BaseAddress = new Uri(api.BaseUrl);
    client.Timeout = TimeSpan.FromSeconds(20);
    client.MaxResponseContentBufferSize = 250 * 1024 * 1024;
    if (!string.IsNullOrWhiteSpace(api.ApiKey))
        client.DefaultRequestHeaders.Add("X-Api-Key", api.ApiKey);
}).ConfigurePrimaryHttpMessageHandler(() => new HttpClientHandler
{
    AllowAutoRedirect = false,
    UseCookies = false
}).RedactLoggedHeaders(new[] { "X-Api-Key" });
builder.Services.AddSingleton<ReleaseNoteCatalog>();
builder.Services.AddHostedService<ReleaseNotePublicationHostedService>();

var app = builder.Build();

// Configure the HTTP request pipeline.
if (!app.Environment.IsDevelopment())
{
    app.UseExceptionHandler("/Error");
    // The default HSTS value is 30 days. You may want to change this for production scenarios, see https://aka.ms/aspnetcore-hsts.
    app.UseHsts();
}

// Upload links can also appear inside the login ReturnUrl, including on authorization redirects.
app.Use((context, next) =>
{
    if (context.Request.Path.StartsWithSegments("/Builder/Schematics") ||
        context.Request.Path.StartsWithSegments("/Login"))
    {
        context.Response.Headers["Referrer-Policy"] = "no-referrer";
        context.Response.Headers.CacheControl = "no-store";
    }
    return next(context);
});

app.UseHttpsRedirection();

app.UseStaticFiles();

var itemTextureDirectory = Path.Combine(AppContext.BaseDirectory, "item-textures");
using var itemTextureFiles = Directory.Exists(itemTextureDirectory) ? new PhysicalFileProvider(itemTextureDirectory) : null;
if (itemTextureFiles is not null)
{
    app.UseStaticFiles(new StaticFileOptions
    {
        FileProvider = itemTextureFiles,
        RequestPath = "/images/items",
    });
}

app.UseRouting();
app.UseRateLimiter();

app.UseAuthentication();
app.UseAuthorization();

app.MapStaticAssets();
app.MapGet("/resource-packs/java/{sha1}.zip",
    (string sha1, ResourcePackApiClient api, HttpContext context, CancellationToken cancellationToken) =>
        api.GetJavaAsync(sha1, context, cancellationToken))
    .AllowAnonymous();

// Fabric クライアント MOD 向け BFF（インターネット越しに内部 API を直接公開しない）
var builderModGroup = app.MapGroup("/api/builder-mod").AllowAnonymous();
builderModGroup.MapGet("/tickets", async (HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    var (status, tickets, error) = await api.ListTicketsAsync(resolved.UserUuid, ct);
    return tickets is null ? Results.Problem(detail: error, statusCode: (int)status) : Results.Ok(tickets);
});
builderModGroup.MapGet("/tickets/{id}", async (string id, HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    var (status, detail, error) = await api.GetTicketAsync(id, resolved.UserUuid, ct);
    if (status == System.Net.HttpStatusCode.NotFound) return Results.NotFound();
    return detail is null ? Results.Problem(detail: error, statusCode: (int)status) : Results.Ok(detail);
});
builderModGroup.MapGet("/tickets/{id}/source", async (string id, HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    var (status, content, fileName) = await api.DownloadSourceAsync(id, resolved.UserUuid, ct);
    if (status == System.Net.HttpStatusCode.NotFound) return Results.NotFound();
    return content is null ? Results.StatusCode((int)status) : Results.File(content, "application/octet-stream", fileName);
});
builderModGroup.MapPut("/tickets/{id}/candidate", async (string id, HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    if (!ctx.Request.HasFormContentType) return Results.BadRequest(new { message = "multipart/form-data が必要です。" });
    var form = await ctx.Request.ReadFormAsync(new Microsoft.AspNetCore.Http.Features.FormOptions
    {
        MultipartBodyLengthLimit = 16 * 1024 * 1024 + 64 * 1024,
    }, ct);
    var file = form.Files.GetFile("file");
    if (file is null || file.Length <= 0 || file.Length > 16 * 1024 * 1024)
        return Results.BadRequest(new { message = "candidate.schem ファイルが不正です。" });
    var note = form["note"].FirstOrDefault();
    await using var ms = new MemoryStream();
    await file.CopyToAsync(ms, ct);
    var (status, updated, error) = await api.SubmitCandidateAsync(id, resolved.UserUuid, "HUMAN_MOD", note, ms.ToArray(), file.FileName, ct);
    if (status == System.Net.HttpStatusCode.NotFound) return Results.NotFound();
    return updated is null ? Results.Problem(detail: error, statusCode: (int)status) : Results.Ok(updated);
}).WithMetadata(new Microsoft.AspNetCore.Mvc.RequestSizeLimitAttribute(16 * 1024 * 1024 + 64 * 1024));
builderModGroup.MapGet("/worlds", async (HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    var (status, overview, error) = await api.GetWorldsOverviewAsync(resolved.UserUuid, ct);
    return overview is null ? Results.Problem(detail: error, statusCode: (int)status) : Results.Ok(overview);
});
builderModGroup.MapPost("/worlds/temp", async (AstralRecordWeb.Models.CreateTemporaryWorldRequest req, HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    var (status, result, error) = await api.CreateTemporaryWorldAsync(resolved.UserUuid, req, ct);
    return result is null ? Results.Problem(detail: error, statusCode: (int)status) : Results.Ok(result);
});
builderModGroup.MapPost("/worlds/temp/{worldId}/clone", async (string worldId, AstralRecordWeb.Models.CloneTemporaryWorldRequest req, HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    var (status, result, error) = await api.CloneTemporaryWorldAsync(worldId, resolved.UserUuid, req, ct);
    if (status == System.Net.HttpStatusCode.NotFound) return Results.NotFound(new { message = error });
    return result is null ? Results.Problem(detail: error, statusCode: (int)status) : Results.Ok(result);
});
builderModGroup.MapDelete("/worlds/temp/{worldId}", async (string worldId, HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    var (status, result, error) = await api.DeleteTemporaryWorldAsync(worldId, resolved.UserUuid, ct);
    if (status == System.Net.HttpStatusCode.NotFound) return Results.NotFound(new { message = error });
    return result is null ? Results.Problem(detail: error, statusCode: (int)status) : Results.Ok(result);
});
builderModGroup.MapGet("/worlds/actions/{requestId:guid}", async (Guid requestId, HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    var (status, action, error) = await api.GetWorldActionAsync(requestId, resolved.UserUuid, ct);
    if (status == System.Net.HttpStatusCode.NotFound) return Results.NotFound();
    return action is null ? Results.Problem(detail: error, statusCode: (int)status) : Results.Ok(action);
});
builderModGroup.MapPost("/worlds/{worldId}/teleport", async (string worldId, HttpContext ctx, BuildTicketApiClient api, CancellationToken ct) =>
{
    var token = ctx.Request.Headers["X-Builder-Token"].FirstOrDefault();
    if (string.IsNullOrWhiteSpace(token)) return Results.Unauthorized();
    var resolved = await api.ResolveTokenAsync(token, ct);
    if (resolved is null) return Results.Unauthorized();
    var (status, result, error) = await api.RequestWorldTeleportAsync(worldId, resolved.UserUuid, ct);
    if (status == System.Net.HttpStatusCode.NotFound) return Results.NotFound(new { message = error });
    return result is null ? Results.Problem(detail: error, statusCode: (int)status) : Results.Ok(result);
});

app.MapRazorPages()
   .WithStaticAssets();

app.Run();

public partial class Program;
