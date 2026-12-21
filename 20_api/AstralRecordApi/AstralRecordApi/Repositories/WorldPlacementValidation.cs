using AstralRecordApi.Models;
using System.Globalization;
using System.Text.RegularExpressions;

namespace AstralRecordApi.Repositories;

public static class WorldPlacementValidation
{
    public static void Validate(IReadOnlyList<WorldPlacement>? placements)
    {
        if (placements is null || placements.Count > 100_000)
            throw new ArgumentException("Placement list is missing or too large.");
        var gatheringLocations = new HashSet<(string World, double X, double Y, double Z)>();
        var displayIds = new HashSet<(string Kind, string Id)>();
        var ids = new HashSet<string>(StringComparer.Ordinal);
        var waystoneIds = new HashSet<string>(StringComparer.Ordinal);
        var dummyIds = new HashSet<string>(StringComparer.Ordinal);
        var spawnerLocations = new HashSet<(string World, double X, double Y, double Z)>();
        var npcLocations = new HashSet<(string World, double X, double Y, double Z)>();
        foreach (var placement in placements)
        {
            if (placement is null || !ValidId(placement.PlacementId) || !ids.Add(placement.PlacementId)
                || placement.Kind is not ("spawner" or "npc" or "waystone" or "dummy" or "gathering_spawner" or "text_display" or "server_record")
                || !ValidWorld(placement.WorldId) || !ValidWorld(placement.WorldName)
                || (placement.Kind is "spawner" or "npc" or "gathering_spawner" && !ValidId(placement.TemplateId))
                || (placement.Kind is "waystone" or "dummy" or "text_display" or "server_record" && placement.TemplateId is not null)
                || !double.IsFinite(placement.X) || !double.IsFinite(placement.Y) || !double.IsFinite(placement.Z)
                || !float.IsFinite(placement.Yaw) || !float.IsFinite(placement.Pitch)
                || Math.Abs(placement.X) > 30_000_000 || Math.Abs(placement.Z) > 30_000_000
                || Math.Abs(placement.Y) > 100_000 || Math.Abs(placement.Pitch) > 90)
                throw new ArgumentException("Invalid world placement.");
            if (placement.Kind is "text_display" or "server_record")
            {
                var display = placement.Display;
                if (display is null || !ValidId(display.Id) || !displayIds.Add((placement.Kind, display.Id))
                    || display.Value is null || display.Value.Length > 32768
                    || placement.Kind == "server_record" && display.Value.ToLowerInvariant() is not
                        ("level" or "gold" or "play_time" or "dungeon_clears" or "boss_defeats" or "mob_defeats" or "dungeon_types" or "quest_types"))
                    throw new ArgumentException("表示の ID・内容・ランキング種別が不正または重複しています。");
            }
            else if (placement.Display is not null)
                throw new ArgumentException("表示以外の配置に表示設定を保存できません。");
            if (placement.Kind == "gathering_spawner" &&
                (placement.X != Math.Floor(placement.X) || placement.Y != Math.Floor(placement.Y)
                 || placement.Z != Math.Floor(placement.Z)
                 || !gatheringLocations.Add((placement.WorldId, placement.X, placement.Y, placement.Z))))
                throw new ArgumentException("採集スポナーのブロック座標が不正または重複しています。");
            if (placement.Kind == "waystone")
            {
                var waystone = placement.Waystone;
                if (waystone is null || !ValidId(waystone.Id) || !waystoneIds.Add(waystone.Id)
                    || string.IsNullOrWhiteSpace(waystone.Name) || waystone.Name.Length > 128
                    || waystone.UnlockGold < 0 || waystone.Icon?.Length > 256
                    || (waystone.CreatedAt is not null && (waystone.CreatedAt.Length > 64
                        || !Regex.IsMatch(waystone.CreatedAt,
                            @"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:\d{2})$")
                        || !DateTimeOffset.TryParse(waystone.CreatedAt, CultureInfo.InvariantCulture,
                            DateTimeStyles.None, out _)))
                    || waystone.CreatedBy?.Length > 128)
                    throw new ArgumentException("Invalid waystone placement.");
            }
            else if (placement.Waystone is not null)
                throw new ArgumentException("Only waystone placements may contain waystone metadata.");
            if (placement.Kind == "dummy")
            {
                var dummy = placement.Dummy;
                if (dummy is null || !ValidDummyId(dummy.Id)
                    || !dummyIds.Add(dummy.Id.Trim().ToLowerInvariant())
                    || !double.IsFinite(dummy.Defense) || dummy.Defense < 0
                    || !double.IsFinite(dummy.MagicDefense) || dummy.MagicDefense < 0
                    || !double.IsFinite(dummy.ShieldMax) || dummy.ShieldMax < 0
                    || dummy.RecoveryIntervalTicks < 20)
                    throw new ArgumentException("Invalid dummy placement.");
            }
            else if (placement.Dummy is not null)
                throw new ArgumentException("Only dummy placements may contain dummy metadata.");
            if (placement.Kind == "spawner")
            {
                if (placement.X != Math.Floor(placement.X) || placement.Y != Math.Floor(placement.Y)
                    || placement.Z != Math.Floor(placement.Z)
                    || placement.Enabled && !spawnerLocations.Add((placement.WorldName, placement.X, placement.Y, placement.Z)))
                    throw new ArgumentException("Spawner coordinates must be distinct block integers.");
            }
            if (placement.Kind == "npc" && placement.Enabled
                && !npcLocations.Add((placement.WorldName, placement.X, placement.Y, placement.Z)))
                throw new ArgumentException("Enabled NPC coordinates must be distinct.");
        }
    }

    // 新しい種類を送らない旧クライアントの全置換で、移行済み配置を消さない。
    public static WorldPlacement[] MergeSnapshot(WorldPlacement[] previous, WorldPlacementReplaceRequest request)
    {
        var byId = request.Placements.ToDictionary(x => x.PlacementId, StringComparer.Ordinal);
        var result = request.Placements.ToList();
        foreach (var row in previous)
        {
            if (byId.TryGetValue(row.PlacementId, out var replacement) && replacement.Kind != row.Kind)
                throw new ArgumentException("別種の配置 ID と衝突しています。");
            if (request.IncludeDisplayAndGathering || row.Kind is not ("text_display" or "server_record" or "gathering_spawner")) continue;
            if (replacement is null) result.Add(row);
            else if (replacement != row) throw new ArgumentException("新しい配置に対応したエディタで再読込してください。");
        }
        return result.ToArray();
    }

    public static void ValidateStableWaystoneIds(IReadOnlyList<WorldPlacement> previous, IReadOnlyList<WorldPlacement> next)
    {
        var oldIds = previous.Where(x => x.Kind == "waystone")
            .ToDictionary(x => x.PlacementId, x => x.Waystone?.Id, StringComparer.Ordinal);
        foreach (var placement in next)
        {
            if (oldIds.TryGetValue(placement.PlacementId, out var oldId)
                && (placement.Kind != "waystone" || placement.Waystone?.Id != oldId))
                throw new ArgumentException("An existing waystone ID cannot be changed. Delete the placement explicitly if its identity must be retired.");
        }
    }

    private static bool ValidId(string? value) => !string.IsNullOrWhiteSpace(value) && value.Length <= 128
        && value.All(c => c is >= 'A' and <= 'Z' or >= 'a' and <= 'z' or >= '0' and <= '9' or '_' or '-' or '.' or ':');

    private static bool ValidDummyId(string? value) => !string.IsNullOrEmpty(value) && value.Length <= 128
        && value.All(c => !char.IsWhiteSpace(c) && !char.IsControl(c));

    private static bool ValidWorld(string? value) => !string.IsNullOrWhiteSpace(value) && value.Length <= 512
        && value.All(c => !char.IsControl(c));
}
