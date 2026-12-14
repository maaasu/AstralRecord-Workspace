using AstralRecordApi.Authentication;
using AstralRecordApi.Data;
using AstralRecordApi.Options;
using AstralRecordApi.Repositories;
using AstralRecordApi.Services;
using Microsoft.AspNetCore.Authentication;
using Microsoft.AspNetCore.DataProtection;
using Microsoft.AspNetCore.Diagnostics;
using Microsoft.AspNetCore.Mvc.ApplicationParts;
using Microsoft.AspNetCore.Mvc.Controllers;
using Microsoft.Data.SqlClient;
using Microsoft.EntityFrameworkCore;
using Microsoft.OpenApi;
using Scalar.AspNetCore;

var builder = WebApplication.CreateBuilder(args);

builder.Logging.AddSimpleConsole(options =>
{
    options.TimestampFormat = "yyyy-MM-dd HH:mm:ss ";
});

// Placement-only local development host: no shared DB contexts, seeder, delivery workers,
// Discord notifications, or unrelated controllers are registered.
if (builder.Configuration.GetValue<bool>("WorldPlacements:Standalone"))
{
    builder.WebHost.UseUrls("http://127.0.0.1:5286");
    builder.Services.AddScoped<IWorldPlacementRepository, WorldPlacementRepository>();
    builder.Services.AddAuthentication(ApiKeyAuthenticationHandler.SchemeName)
        .AddScheme<AuthenticationSchemeOptions, ApiKeyAuthenticationHandler>(ApiKeyAuthenticationHandler.SchemeName, _ => { });
    builder.Services.AddAuthorization();
    builder.Services.AddControllers().ConfigureApplicationPartManager(manager =>
        manager.FeatureProviders.Add(new PlacementOnlyControllerFilter()));
    var placementApp = builder.Build();
    placementApp.UseAuthentication();
    placementApp.UseAuthorization();
    placementApp.MapControllers().RequireAuthorization();
    placementApp.Run();
    return;
}

// Add services to the container.
builder.Services.AddDataProtection().SetApplicationName("AstralRecordApi.WebAuthentication");
if (builder.Configuration["DataProtection:KeyPath"] is { Length: > 0 } donationKeyPath)
    builder.Services.AddDataProtection().PersistKeysToFileSystem(new DirectoryInfo(donationKeyPath));
builder.Services.AddSingleton<WebCodeProofProtector>();

builder.Services.Configure<FileDatabaseOptions>(
    builder.Configuration.GetSection(FileDatabaseOptions.SectionName));

builder.Services.Configure<MasterDataOptions>(
    builder.Configuration.GetSection(MasterDataOptions.SectionName));

builder.Services.Configure<WebAuthOptions>(
    builder.Configuration.GetSection(WebAuthOptions.SectionName));

builder.Services.Configure<WebPlayerProfileOptions>(
    builder.Configuration.GetSection(WebPlayerProfileOptions.SectionName));

builder.Services.Configure<ReleaseNoteOptions>(
    builder.Configuration.GetSection(ReleaseNoteOptions.SectionName));

builder.Services.Configure<DiscordReleaseNotificationOptions>(
    builder.Configuration.GetSection(DiscordReleaseNotificationOptions.SectionName));

var databaseCommandTimeoutSeconds = Math.Max(
    1,
    builder.Configuration.GetValue<int?>("Database:CommandTimeoutSeconds") ?? 30);
var databaseRetryCount = Math.Max(
    0,
    builder.Configuration.GetValue<int?>("Database:MaxRetryCount") ?? 3);
var databaseRetryDelayMilliseconds = Math.Max(
    0,
    builder.Configuration.GetValue<int?>("Database:MaxRetryDelayMilliseconds") ?? 250);

builder.Services.AddDbContext<AstralRecordDbContext>(options =>
    options.UseSqlServer(
        builder.Configuration.GetConnectionString("SqlServer")
        ?? throw new InvalidOperationException("Connection string 'SqlServer' is not configured."),
        sqlServerOptions => sqlServerOptions
            .CommandTimeout(databaseCommandTimeoutSeconds)
            .EnableRetryOnFailure(
                databaseRetryCount,
                TimeSpan.FromMilliseconds(databaseRetryDelayMilliseconds),
                errorNumbersToAdd: [1205])));

builder.Services.AddDbContext<MasterDataDbContext>(options =>
    options.UseSqlServer(
        builder.Configuration.GetConnectionString("MasterData")
        ?? throw new InvalidOperationException("Connection string 'MasterData' is not configured."),
        sqlServerOptions => sqlServerOptions.EnableRetryOnFailure()));

builder.Services.AddDbContext<HistoryDbContext>(options =>
    options.UseSqlServer(
        builder.Configuration.GetConnectionString("History")
        ?? throw new InvalidOperationException("Connection string 'History' is not configured."),
        sqlServerOptions => sqlServerOptions.EnableRetryOnFailure()));

builder.Services.AddDbContext<ManagementDbContext>(options =>
    options.UseSqlServer(
        ResolveManagementConnectionString(builder.Configuration),
        sqlServerOptions => sqlServerOptions
            .CommandTimeout(databaseCommandTimeoutSeconds)
            .EnableRetryOnFailure(
                databaseRetryCount,
                TimeSpan.FromMilliseconds(databaseRetryDelayMilliseconds),
                errorNumbersToAdd: [1205])));

builder.Services.AddProblemDetails();

// マスタデータ参照系は MasterDataDB から取得するため Scoped で登録する。
builder.Services.AddScoped<IBuffRepository, BuffRepository>();
builder.Services.AddScoped<IClassRepository, ClassRepository>();
builder.Services.AddScoped<IItemRepository, ItemRepository>();
builder.Services.AddScoped<IEnchantRepository, EnchantRepository>();
builder.Services.AddScoped<ILootRepository, LootRepository>();
builder.Services.AddScoped<IRecipeRepository, RecipeRepository>();
builder.Services.AddScoped<ISetEffectRepository, SetEffectRepository>();
builder.Services.AddScoped<ISkillRepository, SkillRepository>();
builder.Services.AddScoped<IMobRepository, MobRepository>();
builder.Services.AddScoped<IGatheringRepository, GatheringRepository>();
builder.Services.AddScoped<IGatheringSpawnerRepository, GatheringSpawnerRepository>();
builder.Services.AddScoped<IWorldRepository, WorldRepository>();
builder.Services.AddScoped<IWorldPlacementRepository, WorldPlacementRepository>();
builder.Services.AddScoped<IFishingRepository, FishingRepository>();
builder.Services.AddScoped<IMailRepository, MailRepository>();
builder.Services.AddScoped<IDonationRepository, DonationRepository>();
builder.Services.Configure<DonationDiscordOptions>(builder.Configuration.GetSection(DonationDiscordOptions.SectionName));
builder.Services.AddHttpClient<DiscordDonationClient>();
builder.Services.AddScoped<IDonationDiscordRepository, DonationDiscordRepository>();
builder.Services.AddHostedService<DonationDeliveryHostedService>();
builder.Services.AddScoped<IGuideRepository, GuideRepository>();
builder.Services.AddScoped<IUserRepository, UserRepository>();
builder.Services.AddScoped<IGeyserHeadRepository, GeyserHeadRepository>();
builder.Services.AddScoped<IPlayerSettingRepository, PlayerSettingRepository>();
builder.Services.AddScoped<IAdventureRecordRepository, AdventureRecordRepository>();
builder.Services.AddScoped<IServerRecordsRepository, ServerRecordsRepository>();
builder.Services.AddScoped<IAccountSkillTreeStateRepository, AccountSkillTreeStateRepository>();
builder.Services.AddScoped<ISkillTreeOperationRepository, SkillTreeOperationRepository>();
builder.Services.AddScoped<IAccountQuestStateRepository, AccountQuestStateRepository>();
builder.Services.AddScoped<IAccountWaystoneRepository, AccountWaystoneRepository>();
builder.Services.AddScoped<IAccountGuideProgressRepository, AccountGuideProgressRepository>();
builder.Services.AddScoped<IAccountGuideCompletionRewardRepository, AccountGuideCompletionRewardRepository>();
builder.Services.AddScoped<ILoginBonusClaimRepository, LoginBonusClaimRepository>();
builder.Services.AddScoped<ISkillBindPresetRepository, SkillBindPresetRepository>();
builder.Services.AddScoped<IAccountLearnedSkillRepository, AccountLearnedSkillRepository>();
builder.Services.AddScoped<AccountRepository>();
builder.Services.AddScoped<IAccountRepository>(services => services.GetRequiredService<AccountRepository>());
builder.Services.AddScoped<IAccountBenefitsRepository, AccountBenefitsRepository>();
builder.Services.AddSingleton(new ServerBoostScope(
    builder.Configuration["ServerBoost:CanonicalGameServerId"],
    builder.Configuration.GetSection("ServerBoost:LegacyChannelIds").Get<string[]>() ?? [],
    builder.Configuration.GetValue<bool>("ServerBoost:RestrictNewWebOffersToBoosts"),
    builder.Configuration.GetValue<bool>("ServerBoost:PauseNewWebServerBoostPurchases")));
builder.Services.AddScoped<IChannelBoostRepository, ChannelBoostRepository>();
builder.Services.AddScoped<IAstraldShopRepository, AstraldShopRepository>();
builder.Services.AddScoped<IWebMailRepository, WebMailRepository>();
builder.Services.AddScoped<IInventoryRepository, InventoryRepository>();
builder.Services.AddScoped<IPlayerAdminEditRepository, PlayerAdminEditRepository>();
builder.Services.AddHostedService<PlayerAdminAuditProjectionHostedService>();
builder.Services.AddScoped<IPetRepository, PetRepository>();
builder.Services.AddScoped<IPlayerStateSnapshotRepository, PlayerStateSnapshotRepository>();
builder.Services.AddScoped<IEquipmentRepository, EquipmentRepository>();
builder.Services.AddScoped<IEquipmentOrbOperationRepository, EquipmentOrbOperationRepository>();
builder.Services.AddScoped<IEquipmentNexusOperationRepository, EquipmentNexusOperationRepository>();
builder.Services.AddScoped<IEquipmentLoadoutRepository, EquipmentLoadoutRepository>();
builder.Services.AddScoped<IMarketRepository, MarketRepository>();
builder.Services.AddHostedService<MarketExpirationHostedService>();
builder.Services.AddOptions<ItemRetentionOptions>()
    .Bind(builder.Configuration.GetSection(ItemRetentionOptions.SectionName))
    .Validate(options => options.RetentionDays is >= 1 and <= 3650
        && options.SweepIntervalMinutes is >= 1 and <= 10080
        && options.BatchSize is >= 1 and <= 500
        && options.MaxBatchesPerSweep is >= 1 and <= 30, "ItemRetention settings are out of range.")
    .ValidateOnStart();
builder.Services.AddScoped<IItemRetentionRepository, ItemRetentionRepository>();
builder.Services.AddHostedService<ItemRetentionHostedService>();
builder.Services.AddScoped<ITradeRepository, TradeRepository>();
builder.Services.AddScoped<IPlayerActivityRepository, PlayerActivityRepository>();
builder.Services.AddScoped<IWebAuthRepository, WebAuthRepository>();
builder.Services.AddScoped<INetworkManagementRepository, NetworkManagementRepository>();
builder.Services.AddScoped<IDefenseRepository, DefenseRepository>();
builder.Services.AddHostedService<DefenseRewardDeliveryHostedService>();
builder.Services.AddScoped<IWebPlayerProfileRepository, WebPlayerProfileRepository>();
builder.Services.AddScoped<IWebBestiaryRepository, WebBestiaryRepository>();
builder.Services.AddScoped<IReleaseNoteRepository, ReleaseNoteRepository>();
builder.Services.AddScoped<IEquipmentService, EquipmentService>();
builder.Services.AddScoped<IMarketPriceService, MarketPriceService>();
builder.Services.AddScoped<IMarketListingLimitService, MarketListingLimitService>();
builder.Services.AddScoped<IMasterDataRepository, MasterDataRepository>();
builder.Services.AddScoped<IRuntimeFilebaseRepository, RuntimeFilebaseRepository>();
builder.Services.AddScoped<IMasterDataSeeder, MasterDataSeeder>();
builder.Services.AddSingleton<IMasterDataFileService, MasterDataFileService>();
builder.Services.AddSingleton(TimeProvider.System);
builder.Services.AddSingleton<IBuilderSchematicRepository, BuilderSchematicRepository>();
builder.Services.AddSingleton<IBuildTicketRepository, BuildTicketRepository>();
builder.Services.AddSingleton<ServerRecordsCache>();
builder.Services.AddSingleton<MasterDataCache>();
builder.Services.AddSingleton<INetworkRuntimeService, NetworkRuntimeService>();
builder.Services.AddHostedService<MasterDataSeedHostedService>();
builder.Services.AddHttpClient<IDiscordReleaseNotificationSender, DiscordReleaseNotificationSender>(httpClient =>
{
    httpClient.BaseAddress = new Uri("https://discord.com/api/v10/");
});
builder.Services.AddHostedService<ReleaseNotificationHostedService>();

builder.Services.AddAuthentication(ApiKeyAuthenticationHandler.SchemeName)
    .AddScheme<AuthenticationSchemeOptions, ApiKeyAuthenticationHandler>(
        ApiKeyAuthenticationHandler.SchemeName, _ => { });

builder.Services.AddAuthorization();

builder.Services.AddControllers();
builder.Services.AddMemoryCache();
builder.Services.AddOpenApi(options =>
{
    options.AddDocumentTransformer((document, _, _) =>
    {
        document.Info.Title = "Astral Record API";
        document.Info.Version = "v1";
        document.Info.Description = "Minecraft Purpur サーバー向け MMO RPG プラグイン Astral Record の Web API";

        // API キー認証スキームを OpenAPI ドキュメントに追加
        document.Components ??= new OpenApiComponents();
        document.Components.SecuritySchemes ??= new Dictionary<string, IOpenApiSecurityScheme>();
        document.Components.SecuritySchemes[ApiKeyAuthenticationHandler.SchemeName] = new OpenApiSecurityScheme
        {
            Type = SecuritySchemeType.ApiKey,
            In = ParameterLocation.Header,
            Name = ApiKeyAuthenticationHandler.HeaderName,
            Description = "リクエストヘッダー `X-Api-Key` に API キーを指定してください。"
        };

        document.Security ??= [];
        document.Security.Add(new OpenApiSecurityRequirement
        {
            [new OpenApiSecuritySchemeReference(ApiKeyAuthenticationHandler.SchemeName, document)] = []
        });

        return Task.CompletedTask;
    });
});

var app = builder.Build();

var logger = app.Services.GetRequiredService<ILoggerFactory>().CreateLogger("Startup");

app.UseExceptionHandler(handler =>
{
    handler.Run(async context =>
    {
        var exception = context.Features.Get<IExceptionHandlerFeature>()?.Error;

        if (exception is PlayerAdminEditConflictException)
        {
            context.Response.StatusCode = StatusCodes.Status409Conflict;
            await Results.Problem(
                title: "Player edit in progress",
                detail: exception.Message,
                statusCode: StatusCodes.Status409Conflict).ExecuteAsync(context);
            return;
        }

        if (IsDatabaseUnavailable(exception))
        {
            logger.LogError(exception, "データベース接続に失敗しました");
            context.Response.StatusCode = StatusCodes.Status503ServiceUnavailable;
            await Results.Problem(
                title: "Database unavailable",
                detail: "SQL Server に接続できないため、リクエストを処理できません。接続文字列と DB 状態を確認してください。",
                statusCode: StatusCodes.Status503ServiceUnavailable).ExecuteAsync(context);
            return;
        }

        logger.LogError(exception, "未処理の例外が発生しました");
        context.Response.StatusCode = StatusCodes.Status500InternalServerError;
        await Results.Problem(
            title: "Internal server error",
            detail: "サーバー内部で予期しないエラーが発生しました。",
            statusCode: StatusCodes.Status500InternalServerError).ExecuteAsync(context);
    });
});

// OpenAPI ドキュメント (/openapi/v1.json)
app.MapOpenApi();

// Scalar API ドキュメント UI (/scalar)
app.MapScalarApiReference("/scalar");

// Swagger UI (/swagger)
app.UseSwaggerUI(options =>
{
    options.SwaggerEndpoint("/openapi/v1.json", "Astral Record API v1");
    options.RoutePrefix = "swagger";
});

app.UseHttpsRedirection();

app.UseAuthentication();
app.UseAuthorization();

app.MapControllers().RequireAuthorization();

// マスタデータは MasterDataSeeder（filebase → MasterDataDB）経由で投入されるため、
// 起動時の事前ロードは行わない。各 Repository はリクエスト毎に MasterDataDB を参照する。

app.Run();

static string ResolveManagementConnectionString(IConfiguration configuration)
{
    var explicitlyConfigured = configuration.GetConnectionString("Management");
    if (!string.IsNullOrWhiteSpace(explicitlyConfigured))
        return explicitlyConfigured;

    var gameDatabaseConnection = configuration.GetConnectionString("SqlServer")
        ?? throw new InvalidOperationException("Connection string 'SqlServer' is not configured.");
    var connectionBuilder = new SqlConnectionStringBuilder(gameDatabaseConnection)
    {
        InitialCatalog = "ManagementDB",
    };
    return connectionBuilder.ConnectionString;
}

static bool IsDatabaseUnavailable(Exception? exception)
{
    if (exception is null)
        return false;

    if (exception is SqlException sqlException)
    {
        return sqlException.Number is 4060 or 18456 or -2 or 53;
    }

    if (exception is Microsoft.EntityFrameworkCore.Storage.RetryLimitExceededException retryLimitExceededException)
        return IsDatabaseUnavailable(retryLimitExceededException.InnerException);

    if (exception is DbUpdateException dbUpdateException)
        return IsDatabaseUnavailable(dbUpdateException.InnerException);

    if (exception is InvalidOperationException invalidOperationException)
        return IsDatabaseUnavailable(invalidOperationException.InnerException);

    return IsDatabaseUnavailable(exception.InnerException);
}

internal sealed class PlacementOnlyControllerFilter : IApplicationFeatureProvider<ControllerFeature>
{
    public void PopulateFeature(IEnumerable<ApplicationPart> parts, ControllerFeature feature)
    {
        foreach (var controller in feature.Controllers
                     .Where(x => x.Name is not ("WorldPlacementsController" or "HealthController")).ToArray())
            feature.Controllers.Remove(controller);
    }
}
