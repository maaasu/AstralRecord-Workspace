using System.Net;
using System.Text.Json;
using AstralRecordWeb.Models;

namespace AstralRecordWeb.Services;

/// <summary>公開サイト全体で一つの参照先を使う。選択と世代は各リクエスト内で固定する。</summary>
public sealed class GameReference
{
    public const string DevClient = "DevPlayerGame";
    private readonly IServiceProvider services;
    private readonly string? key;
    public bool IsDev { get; }
    public string Revision { get; } = "";
    public bool Available { get; }
    public string Label => IsDev ? "Dev（開発）" : "Prod（本番）";
    public string Error => Available ? $"{Label} のプレイヤー情報を取得できませんでした。接続状況とアカウントを確認してください。"
        : IsDev ? "Dev の接続設定がありません。管理者にご連絡ください。" : "ゲームの参照先設定を読み取れませんでした。";

    public GameReference(IWebHostEnvironment host, IConfiguration configuration,
        IServiceProvider services, ILogger<GameReference> logger)
    {
        this.services = services;
        try
        {
            using var file = File.Open(Path.Combine(host.ContentRootPath, "appsettings.GameReference.json"),
                FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
            using var settings = JsonDocument.Parse(file);
            var root = settings.RootElement;
            string? target = root.GetProperty("target").GetString();
            var revision = root.GetProperty("revision").GetString() ?? "";
            if (target is not ("dev" or "prod") || !Guid.TryParseExact(revision, "N", out _))
                throw new InvalidDataException();
            Revision = revision;
            IsDev = target == "dev";
            if (IsDev) key = configuration["AstralRecordApiDev:ApiKey"];
            Available = !IsDev || (!string.IsNullOrWhiteSpace(key) && !key.Any(char.IsControl));
        }
        catch (FileNotFoundException) { Available = true; } // 既存の配布先では Prod。
        catch (Exception ex) when (ex is JsonException or KeyNotFoundException or IOException or UnauthorizedAccessException or InvalidOperationException or InvalidDataException)
        {
            logger.LogError("ゲームの参照先設定を読み取れませんでした。{Category}", ex.GetType().Name);
        }
    }

    public bool Matches(string? revision) => Available && Revision == (revision ?? "");

    // 共通機能の DI は変更しない。本人のゲームデータを扱うページだけが、検証後に Dev を指定する。
    private T ForGame<T>(T prod) where T : class
    {
        if (!Available) throw new InvalidOperationException(Error);
        if (!IsDev) return prod;
        var client = services.GetRequiredService<IHttpClientFactory>().CreateClient(DevClient);
        client.DefaultRequestHeaders.Add("X-Api-Key", key);
        return ActivatorUtilities.CreateInstance<T>(services, client);
    }

    public SkillTreeEditorApiClient SkillTree(SkillTreeEditorApiClient prod) => ForGame(prod);
    public BestiaryApiClient Bestiary(BestiaryApiClient prod) => ForGame(prod);

    public async Task<ProfileApiResult<WebPlayerProfileResponse>> GetMeAsync(Guid actor, CancellationToken ct)
    {
        if (!Available || actor == Guid.Empty) return new(null, HttpStatusCode.ServiceUnavailable);
        var result = await ForGame(services.GetRequiredService<PlayerProfileApiClient>()).GetMeAsync(actor, ct);
        return result.Value is { } profile && profile.UserUuid != actor
            ? new(null, HttpStatusCode.Forbidden) : result;
    }
}
