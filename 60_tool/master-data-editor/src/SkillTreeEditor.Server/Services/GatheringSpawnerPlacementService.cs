using System.Text.Json;

namespace SkillTreeEditor.Server.Services;

public sealed record GatheringSpawnerMarker(string Id, int X, int Y, int Z);

/// <summary>ゲームと同じ Dev 配置から有効な採集スポナーだけを地図に重ねます。</summary>
public sealed class GatheringSpawnerPlacementService
{
    public IReadOnlyList<GatheringSpawnerMarker> List(string worldId, JsonElement snapshot)
    {
        if (snapshot.GetProperty("schemaVersion").GetInt32() != 1 ||
            string.IsNullOrWhiteSpace(snapshot.GetProperty("revision").GetString()))
            throw new InvalidOperationException("配置スナップショットが無効です。");
        var result = new List<GatheringSpawnerMarker>();
        foreach (var row in snapshot.GetProperty("placements").EnumerateArray())
        {
            if (row.GetProperty("kind").GetString() != "gathering_spawner"
                || row.GetProperty("worldId").GetString() != worldId || !row.GetProperty("enabled").GetBoolean()) continue;
            var id = row.GetProperty("templateId").GetString();
            if (string.IsNullOrWhiteSpace(id)) throw new InvalidOperationException("採集スポナー ID がありません。");
            result.Add(new(id, row.GetProperty("x").GetInt32(), row.GetProperty("y").GetInt32(), row.GetProperty("z").GetInt32()));
        }
        return result;
    }
}
