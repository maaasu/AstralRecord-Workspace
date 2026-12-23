using System.Data.Common;
using System.IO;
using System.Net.Http;
using System.Net.Sockets;
using System.Text.Json;

namespace SkillTreeEditor.Desktop;

internal static class ProjectEnvironment
{
    internal sealed record Service(string Id, string State, string Detail);
    internal sealed record Database(string Id, string Key, string Server, string Name, string User,
        string Authentication, bool HasPassword, string Source);
    internal sealed record Snapshot(DateTimeOffset CheckedAt, Service[] Services, Database[] Databases);

    // 設定値やパーサーのエラー文をログへ渡さない。接続先は WebView の入力から組み立てない。
    internal static void Report(string operation, Exception error) =>
        App.RecordFailure(new InvalidOperationException($"プロジェクト構成 {operation} ({error.GetType().Name})"));

    private static bool IsDevMachine => Environment.MachineName.Equals("DEV-01", StringComparison.OrdinalIgnoreCase);

    internal static async Task<Snapshot> CheckAsync(CancellationToken stop)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(stop);
        timeout.CancelAfter(TimeSpan.FromSeconds(3));
        var token = timeout.Token;
        var services = Task.WhenAll(
            // DEV-01 は複数のアダプターを持つため、自機の IPv4 待受は名前解決を経由せず確認する。
            TcpAsync("dev", IsDevMachine ? "127.0.0.1" : "DEV-01", 25574, token),
            TcpAsync("prod", "MC-01", 25575, token),
            TcpAsync("devApi", "APP-01", 1444, token),
            TcpAsync("prodApi", "APP-01", 444, token),
            TcpAsync("sql", "APP-01", 1433, token),
            TcpAsync("proxy", "MC-01", 25565, token),
            TcpAsync("lobby", "MC-01", 25569, token),
            WebAsync("web", "https://astralrecord.com/", token),
            WebAsync("control", "https://control.astralrecord.com/health/live", token),
            DevPlacementAsync(token),
            ProdPlacementAsync(token));
        var databases = await Task.WhenAll(DatabasesAsync("dev", token), DatabasesAsync("prod", token));
        var results = await services;
        stop.ThrowIfCancellationRequested();
        return new(DateTimeOffset.Now, results, databases.SelectMany(rows => rows).ToArray());
    }

    private static Task<Service> DevPlacementAsync(CancellationToken token) =>
        IsDevMachine
            ? PlacementConfigAsync("devPlacement", @"C:\server\AstralRecord-Dev\10_Dev\config\api.json",
                "dev", "dev", 1444, "Dev API（HTTPS 1444）", "DEV-01", token)
            : Task.FromResult(new Service("devPlacement", "unknown", "DEV-01 の配置設定は DEV-01 上でのみ確認できます。"));

    private static Task<Service> ProdPlacementAsync(CancellationToken token) =>
        PlacementConfigAsync("prodPlacement", @"\\MC-01\mc-01\10_Prod\config\api.json",
            "prod", "channels", 444, "本番 API（HTTPS 444）", "MC-01", token);

    private static async Task<Service> PlacementConfigAsync(string id, string path, string expectedServerId,
        string expectedEnvironment, int expectedPort, string apiLabel, string machineLabel, CancellationToken token)
    {
        // 固定した配置設定の適合だけを返す。URL、認証情報、JSON 本文は WebView に渡さない。
        try
        {
            return await Task.Run(() =>
            {
                if ((File.GetAttributes(path) & (FileAttributes.ReparsePoint | FileAttributes.Directory)) != 0)
                    throw new UnauthorizedAccessException();
                using var file = OpenSettings(path);
                return CheckPlacement(file.RootElement, id, expectedServerId, expectedEnvironment, expectedPort, apiLabel);
            }, token).WaitAsync(token);
        }
        catch (Exception error)
        {
            Report(id, error);
            return new(id, "unknown", $"{machineLabel} の配置設定を読み取れませんでした。");
        }
    }

    internal static Service CheckPlacement(JsonElement root, string id = "prodPlacement",
        string expectedServerId = "prod", string expectedEnvironment = "channels", int expectedPort = 444,
        string apiLabel = "本番 API（HTTPS 444）")
    {
        string? Field(string key) => root.TryGetProperty(key, out var field) && field.ValueKind == JsonValueKind.String
            ? field.GetString() : null;
        if (Field("placement_environment") != expectedEnvironment)
            return new(id, "failed", $"placement_environment が未指定または {expectedEnvironment} 以外です。");
        if (!string.Equals(Field("server_id"), expectedServerId, StringComparison.OrdinalIgnoreCase)
            || !Uri.TryCreate(Field("placement_base"), UriKind.Absolute, out var target)
            || target.Scheme != Uri.UriSchemeHttps || target.Port != expectedPort
            || target.UserInfo.Length > 0 || target.Query.Length > 0 || target.Fragment.Length > 0
            || !target.AbsolutePath.TrimEnd('/').Equals("/api", StringComparison.OrdinalIgnoreCase)
            || !target.AbsoluteUri.TrimEnd('/').Equals(Field("api_base")?.TrimEnd('/'), StringComparison.OrdinalIgnoreCase))
            return new(id, "failed", $"server_id と {apiLabel}・配置 API の設定を確認してください。");
        return new(id, "ok", $"{expectedServerId}・{expectedEnvironment}・{apiLabel}の指定を確認しました。");
    }

    private static async Task<Service> TcpAsync(string id, string host, int port, CancellationToken token)
    {
        string endpoint = $"{host}:{port}";
        try
        {
            using var client = new TcpClient();
            await client.ConnectAsync(host, port, token);
            return new(id, "ok", $"{endpoint} に TCP 接続成功（機能は未確認）");
        }
        catch (Exception error)
        {
            if (error is not (SocketException or OperationCanceledException)) Report(id, error);
            if (id is "prod" or "lobby")
                return new(id, "unknown", $"{endpoint} は MC-01 内部で接続。この PC からは TCP 疎通を確認できません");
            if (error is OperationCanceledException) return new(id, "unknown", $"{endpoint} の TCP 接続が時間切れ");
            return error is SocketException { SocketErrorCode: SocketError.ConnectionRefused }
                ? new(id, "failed", $"{endpoint} が TCP 接続を拒否")
                : new(id, "unknown", $"{endpoint} の TCP 疎通を確認できません");
        }
    }

    private static readonly HttpClient Http = new(new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false });

    private static async Task<Service> WebAsync(string id, string url, CancellationToken token)
    {
        try
        {
            using var response = await Http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, token);
            int status = (int)response.StatusCode;
            if (id == "control" && status == 200)
            {
                await response.Content.LoadIntoBufferAsync(8192, token);
                using var result = JsonDocument.Parse(await response.Content.ReadAsByteArrayAsync(token));
                var live = result.RootElement.ValueKind == JsonValueKind.Object
                    && result.RootElement.TryGetProperty("status", out var value)
                    && value.ValueKind == JsonValueKind.String && value.ValueEquals("live");
                return new(id, live ? "ok" : "unknown", live ? "Control の /health/live が live を返しました" : "Control の状態は未確認");
            }
            return new(id, response.IsSuccessStatusCode ? "ok" : status is >= 300 and < 400 ? "unknown" : "failed",
                $"{url} が HTTP {status} を返しました" + (status is >= 300 and < 400 ? "（転送先は未確認）" : ""));
        }
        catch (OperationCanceledException) { return new(id, "unknown", $"{url} の応答が時間切れ"); }
        catch (Exception error)
        {
            Report(id, error);
            return new(id, "unknown", $"{url} の HTTPS 応答を確認できません");
        }
    }

    internal static string ExistingSettings(string id)
    {
        var path = id switch
        {
            "dev" => @"\\APP-01\app-01\AstralRecordApiDev\appsettings.json",
            "prod" => @"\\APP-01\app-01\AstralRecordApi\appsettings.json",
            _ => throw new ArgumentException()
        };
        if ((File.GetAttributes(path) & (FileAttributes.ReparsePoint | FileAttributes.Directory)) != 0)
            throw new UnauthorizedAccessException();
        return path;
    }

    private static bool Allowed(string id, string key) => id switch
    {
        "dev" or "prod" => key is "SqlServer" or "MasterData" or "History" or "Management" or "WorldPlacement" or "WorldPlacementDev",
        _ => false
    };

    // UNC ファイルのオープン中は OS の待ち時間を中断できないため、UI とは別に読み、待機に上限を設ける。
    private static async Task<Database[]> DatabasesAsync(string id, CancellationToken token)
    {
        try
        {
            return await Task.Run(() =>
            {
                var path = ExistingSettings(id);
                using var file = OpenSettings(path);
                List<Database> result = [];
                foreach (var property in file.RootElement.GetProperty("ConnectionStrings").EnumerateObject())
                {
                    if (!Allowed(id, property.Name) || property.Value.ValueKind != JsonValueKind.String) continue;
                    try { result.Add(Parse(id, property.Name, property.Value.GetString()!, path).Database); }
                    catch (ArgumentException error) { Report(id, error); }
                }
                return result.ToArray();
            }, token).WaitAsync(token);
        }
        catch (Exception error)
        {
            Report(id, error);
            return [];
        }
    }

    private static JsonDocument OpenSettings(string path) => JsonDocument.Parse(File.ReadAllText(path),
        new JsonDocumentOptions { AllowTrailingCommas = true, CommentHandling = JsonCommentHandling.Skip });

    // ダイアログ専用。WebView の応答は Database だけを明示して構築する。
    internal sealed class LocalCredential(Database database, string password)
    {
        internal Database Database { get; } = database;
        internal string Password { get; } = password;
    }

    internal static Task<LocalCredential> ReadCredentialAsync(string id, string key, CancellationToken token)
    {
        if (!Allowed(id, key)) throw new ArgumentException();
        return Task.Run(() =>
        {
            var path = ExistingSettings(id);
            using var file = OpenSettings(path);
            var value = file.RootElement.GetProperty("ConnectionStrings").GetProperty(key).GetString();
            var credential = Parse(id, key, value ?? "", path);
            if (!credential.Database.HasPassword) throw new InvalidOperationException();
            return credential;
        }, token).WaitAsync(token);
    }

    internal static LocalCredential Parse(string id, string key, string value, string source)
    {
        var fields = new DbConnectionStringBuilder { ConnectionString = value };
        string Get(params string[] keys)
        {
            foreach (var name in keys)
                if (fields.TryGetValue(name, out var field)) return field.ToString() ?? "";
            return "";
        }

        var password = Get("Password", "Pwd");
        var server = Get("Server", "Data Source", "Address", "Addr", "Network Address");
        var name = Get("Database", "Initial Catalog");
        var user = Get("User ID", "UID", "User");
        if (string.IsNullOrWhiteSpace(server) || string.IsNullOrWhiteSpace(name)
            || new[] { server, name, user }.Any(s => s.Contains(';') || s.Contains('=') || s.Any(char.IsControl)))
            throw new ArgumentException();
        var integrated = Get("Integrated Security", "Trusted_Connection").ToLowerInvariant() is "true" or "yes" or "sspi";
        var authentication = integrated ? "Windows 認証" : user.Length > 0 ? "SQL Server 認証" : "未確認";
        return new(new(id, key, server, name, user, authentication, password.Length > 0, source), password);
    }
}
