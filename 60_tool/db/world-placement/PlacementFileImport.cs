using System.Data;
using System.Globalization;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.Data.SqlClient;
using YamlDotNet.Serialization;

internal static class PlacementFileImport
{
    internal sealed class ImportError(string reason) : Exception(reason);
    private static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web);
    private static readonly IDeserializer Yaml = new DeserializerBuilder().WithDuplicateKeyChecking().Build();
    private static readonly (string File, string List, string Kind, string? Value)[] Files =
    [
        ("gathering_spawners.yml", "spawners", "gathering_spawner", null),
        ("text_displays.yml", "textDisplays", "text_display", "text"),
        ("server_records.yml", "placements", "server_record", "type"),
    ];

    public static async Task<int> RunAsync(string[] args)
    {
        if (args.Length is not (6 or 8) || args[0] is not ("--settings" or "--snapshot") || args[4] != "--worlds"
            || args.Length == 8 && (args[6] != "--apply" || args[0] == "--snapshot"))
            throw new ImportError("--settings <appsettings.json> --import <data> --worlds <60.features.world> [--apply <確認ハッシュ>]");
        var rows = ReadFiles(args[3], args[5]);
        if (args[0] == "--snapshot")
        {
            var snapshot = JsonNode.Parse(File.ReadAllText(args[1]))!;
            Plan(snapshot["placements"]!.AsArray(), snapshot["revision"]!.ToString(), rows);
            return 0;
        }
        using var settings = JsonDocument.Parse(File.ReadAllText(args[1]));
        var configured = settings.RootElement.GetProperty("ConnectionStrings").GetProperty("WorldPlacementDev").GetString();
        var connection = new SqlConnectionStringBuilder(configured);
        if (!connection.InitialCatalog.Equals("WorldPlacementDevDB", StringComparison.OrdinalIgnoreCase))
            throw new ImportError("移行先は WorldPlacementDevDB に限定しています。");
        await using var db = new SqlConnection(connection.ConnectionString);
        await db.OpenAsync();
        await using var transaction = (SqlTransaction)await db.BeginTransactionAsync(IsolationLevel.Serializable);
        await using var command = db.CreateCommand();
        command.Transaction = transaction;
        command.CommandText = "SELECT revision, placements_json FROM dbo.world_placement_snapshot WHERE id = 1";
        long revision;
        JsonArray original;
        await using (var reader = await command.ExecuteReaderAsync())
        {
            if (!await reader.ReadAsync()) throw new ImportError("配置 DB が未初期化です。");
            revision = reader.GetInt64(0);
            original = JsonNode.Parse(reader.GetString(1))!.AsArray();
        }
        var (plan, digest) = Plan(original, revision.ToString(CultureInfo.InvariantCulture), rows);
        if (args.Length == 6 || plan.Count == original.Count) return 0;
        if (digest != args[7]) throw new ImportError("配置または移行元が確認時から変化しました。");
        command.CommandText = """
            UPDATE dbo.world_placement_snapshot SET revision = revision + 1,
            placements_json = @json, updated_at_utc = SYSUTCDATETIME()
            WHERE id = 1 AND revision = @revision
            """;
        command.Parameters.Add("@json", SqlDbType.NVarChar, -1).Value = plan.ToJsonString();
        command.Parameters.Add("@revision", SqlDbType.BigInt).Value = revision;
        if (await command.ExecuteNonQueryAsync() != 1) throw new ImportError("配置の更新競合です。");
        await transaction.CommitAsync();
        Console.WriteLine($"Dev に {plan.Count - original.Count} 件を追加しました。元ファイルは保持しています。");
        return 0;
    }

    private static (JsonArray Plan, string Digest) Plan(JsonArray original, string revision, List<WorldPlacement> rows)
    {
        var current = original.Deserialize<WorldPlacement[]>(Json)!;
        try { WorldPlacementValidation.Validate(current); }
        catch (ArgumentException) { throw new ImportError("既存の配置に重複または形式不正があります。先に配置 DB を確認してください。"); }
        var byId = current.ToDictionary(row => row.PlacementId);
        var displayKeys = current.Where(x => x.Display is not null).ToDictionary(x => (x.Kind, x.Display!.Id));
        var blocks = current.Where(x => x.Kind == "gathering_spawner").ToDictionary(x => (x.WorldId, x.X, x.Y, x.Z));
        var merged = (JsonArray)original.DeepClone();
        foreach (var row in rows)
        {
            if (byId.TryGetValue(row.PlacementId, out var previous))
            {
                if (previous != row) throw new ImportError($"{Describe(row)} は同じ配置 ID の登録内容と異なります。先に DB と元ファイルの差分を解決してください。");
                continue;
            }
            if (row.Display is not null && displayKeys.ContainsKey((row.Kind, row.Display.Id))
                || row.Kind == "gathering_spawner" && blocks.ContainsKey((row.WorldId, row.X, row.Y, row.Z)))
                throw new ImportError($"{Describe(row)} と同じ表示 ID または採集座標が別の配置 ID で登録済みです。差分を確認してください。");
            merged.Add(JsonSerializer.SerializeToNode(row, Json));
        }
        WorldPlacementValidation.Validate(merged.Deserialize<WorldPlacement[]>(Json));
        var digest = Hash(revision + "\n" + merged.ToJsonString());
        Console.WriteLine($"現行 revision {revision}、登録済み {original.Count} 件、追加 {merged.Count - original.Count} 件。確認ハッシュ {digest}");
        return (merged, digest);
    }

    private static string Describe(WorldPlacement row)
    {
        var kind = row.Kind switch { "gathering_spawner" => "採集スポナー", "server_record" => "記録看板", _ => "固定テキスト" };
        return $"{kind}（{row.WorldId} X={row.X}, Y={row.Y}, Z={row.Z}）";
    }

    private static string Hash(string input) => Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(input)));

    private static List<WorldPlacement> ReadFiles(string directory, string definitions)
    {
        var worlds = new Dictionary<string, (string Id, string Name)>(StringComparer.OrdinalIgnoreCase);
        foreach (var path in Directory.EnumerateFiles(definitions, "v1.*.yml"))
        {
            var definition = Yaml.Deserialize<Dictionary<string, object>>(File.ReadAllText(path));
            var id = (string)definition["id"];
            var name = ((string)definition["baseWorldPath"]).Replace('\\', '/');
            foreach (var alias in new[] { id, name }.Distinct(StringComparer.OrdinalIgnoreCase))
                worlds.Add(alias, (id, name));
        }
        var result = new List<WorldPlacement>();
        var keys = new Dictionary<string, int>();
        foreach (var group in Files)
        {
            var path = Path.Combine(directory, group.File);
            if (!File.Exists(path)) { Console.WriteLine($"{group.File} なし"); continue; }
            Dictionary<string, List<Dictionary<string, string>>> source;
            try { source = Yaml.Deserialize<Dictionary<string, List<Dictionary<string, string>>>>(File.ReadAllText(path)); }
            catch (YamlDotNet.Core.YamlException invalid)
            {
                throw new ImportError($"{group.File} の {invalid.Start.Line} 行目付近の書式やキーの重複を確認してください。");
            }
            if (source is null || !source.TryGetValue(group.List, out var rows) || rows is null)
                throw new ImportError($"{group.File} の {group.List} を確認してください。");
            for (int index = 0; index < rows.Count; index++)
            {
                try
                {
                    var row = rows[index];
                    var id = row["id"];
                    var world = worlds[row["world"].Replace('\\', '/')];
                    double Number(string key) => double.Parse(row[key], NumberStyles.Float, CultureInfo.InvariantCulture);
                    float Direction(string key) => group.Kind != "server_record" && !row.ContainsKey(key) ? 0 : (float)Number(key);
                    var x = Number("x"); var y = Number("y"); var z = Number("z");
                    var identity = group.Value == null ? FormattableString.Invariant($"{world.Id}:{x:R}:{y:R}:{z:R}") : id;
                    var placement = new WorldPlacement($"{group.Kind}:{Hash(identity)}", group.Kind, world.Id, world.Name,
                        group.Value == null ? id : null, x, y, z, Direction("yaw"), Direction("pitch"), true, null, null,
                        group.Value == null ? null : new WorldPlacementDisplay(id, row[group.Value]));
                    WorldPlacementValidation.Validate([placement]);
                    if (!keys.TryAdd(placement.PlacementId, index + 1))
                        throw new ImportError($"{group.File} の {keys[placement.PlacementId]} 件目と {index + 1} 件目で {Describe(placement)} の座標または表示 ID が重複しています。重複を解消し、再確認してください。");
                    result.Add(placement);
                }
                catch (Exception error) when (error is FormatException or KeyNotFoundException or ArgumentException or NullReferenceException or OverflowException)
                {
                    throw new ImportError($"{group.File} の {index + 1} 件目に不正な値があります。ワールド定義、ID、表示内容、座標を確認してください。");
                }
            }
            Console.WriteLine($"{group.File} {rows.Count} 件");
        }
        if (result.Count == 0) throw new ImportError("移行対象がありません。");
        return result;
    }
}
