using Microsoft.Data.SqlClient;

namespace AstralRecordApi.Data;

/// <summary>起動時に接続先と環境を照合し、稼働中の設定再読込で配布先が混ざるのを防ぐ。</summary>
public sealed class OperationsScope
{
    private readonly Dictionary<string, string> connections = [];
    public bool IsDev { get; }
    public string Connection(string key) => connections[key];

    public OperationsScope(IConfiguration config, string site)
    {
        string? server = null;
        string Check(string key, params string[] allowed)
        {
            var value = config.GetConnectionString(key) ?? throw new InvalidOperationException($"接続設定 {key} がありません。");
            SqlConnectionStringBuilder builder;
            try { builder = new SqlConnectionStringBuilder(value); }
            catch (Exception error) when (error is ArgumentException or FormatException or OverflowException)
            {
                throw new InvalidOperationException($"接続設定 {key} の形式が不正です。");
            }
            var name = builder.InitialCatalog;
            server ??= builder.DataSource;
            if (string.IsNullOrWhiteSpace(server) || !server.Equals(builder.DataSource, StringComparison.OrdinalIgnoreCase)
                || !allowed.Contains(name, StringComparer.OrdinalIgnoreCase))
                throw new InvalidOperationException($"接続設定 {key} の SQL Server または DB が運用環境と一致しません。");
            connections.Add(key, value);
            return name;
        }

        IsDev = Check("SqlServer", "AstralRecord", "AstralRecord_Dev").EndsWith("_Dev", StringComparison.OrdinalIgnoreCase);
        var suffix = IsDev ? "_Dev" : "";
        Check("MasterData", "MasterDataDB" + suffix);
        Check("History", "HistoryDB" + suffix);
        Check("Management", "ManagementDB");
        if (site.Equals(IsDev ? "AstralRecordApi" : "AstralRecordApiDev", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("配置先の API とゲーム DB の環境が一致しません。");
    }
}
