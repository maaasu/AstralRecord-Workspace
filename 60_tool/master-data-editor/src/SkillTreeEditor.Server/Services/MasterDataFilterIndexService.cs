using System.Text.Json.Nodes;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

/// <summary>Filebase の一覧用ファセット、ドロップ元、タグを一度の解析で索引化する。</summary>
public sealed class MasterDataFilterIndexService(MasterDataPaths paths, MasterDataCodec codec, MasterTagCatalog tagCatalog,
    FilebaseSnapshotCache? snapshots = null)
{
    private readonly FilebaseSnapshotCache _snapshots = snapshots ?? new(paths, codec);
    // Filebase が変わらない間は、前回組み立てた索引をそのまま返す。
    private volatile Latest? _latest;

    private sealed record Latest(FilebaseSnapshot Snapshot, MasterDataFilterIndex Index);

    public async Task<MasterDataFilterIndex> ReadAsync(CancellationToken token, bool reload = false)
    {
        var snapshot = await _snapshots.GetAsync(token, reload: reload, includeSchemas: false);
        if (!reload && _latest is { } latest && ReferenceEquals(latest.Snapshot, snapshot)) return latest.Index;
        var index = await BuildAsync(snapshot, token);
        _latest = new(snapshot, index);
        return index;
    }

    private async Task<MasterDataFilterIndex> BuildAsync(FilebaseSnapshot snapshot, CancellationToken token)
    {
        var documents = new List<(string Path, JsonObject Content)>();
        var pools = new Dictionary<string, JsonObject>(StringComparer.Ordinal);
        var tables = new Dictionary<string, JsonObject>(StringComparer.Ordinal);
        foreach (var source in snapshot.Documents.OrderBy(document => document.FullPath, StringComparer.Ordinal))
        {
            token.ThrowIfCancellationRequested();
            // UTF-8 として不正なファイルは、従来どおり寛容に読み直した結果を使う。
            var obj = source.DecodeError is null ? source.Content as JsonObject : await ReadObjectAsync(source.FullPath, token);
            if (obj is null) continue;
            var path = source.Path;
            documents.Add((path, obj));
            if (Text(obj["id"]) is not { Length: > 0 } id) continue;
            if (path.StartsWith("80.shared.loot/pool/", StringComparison.Ordinal)) pools[id] = obj;
            else if (path.StartsWith("80.shared.loot/table/", StringComparison.Ordinal)) tables[id] = obj;
        }
        var skillLearnableClasses = BuildSkillLearnableClasses(documents);

        var sources = new List<MasterDataDropSource>();
        var skillTags = new List<MasterDataSkillTags>();
        var entries = new List<MasterDataFilterEntry>();
        var usedTags = new HashSet<string>(StringComparer.Ordinal);
        foreach (var (path, obj) in documents)
        {
            var tags = StringArray(obj["tags"]);
            usedTags.UnionWith(tags);
            if (path.StartsWith("30.features.skill/", StringComparison.Ordinal))
                skillTags.Add(new(path, tags));

            var facets = new Dictionary<string, IReadOnlyList<string>>(StringComparer.Ordinal);
            var numbers = new Dictionary<string, IReadOnlyList<double>>(StringComparer.Ordinal);
            AddScalar(facets, "category", obj["category"]);
            AddScalar(facets, "type", obj["type"]);
            AddValues(facets, "tags", tags);
            AddScalar(facets, "rarity", obj["rarity"]);
            AddScalar(facets, "slot", (obj["equipment"] as JsonObject)?["slot"]);
            AddScalar(facets, "entityType", obj["entityType"]);
            AddScalar(facets, "role", obj["role"]);
            AddScalar(facets, "worldType", obj["worldType"]);
            AddValues(facets, "requiredToolTags", StringArray(obj["requiredToolTags"]));
            var world = ReferenceId((obj["entry"] as JsonObject)?["worldRef"], "world", "wo")
                ?? ReferenceId(obj["worldRef"], "world", "wo")
                ?? ReferenceId(obj["worldId"], "world", "wo")
                ?? ReferenceId(obj["world"], "world", "wo");
            if (world is not null) facets["world"] = [world];
            if (obj["enabled"] is JsonValue enabled && enabled.GetValueKind() is System.Text.Json.JsonValueKind.True or System.Text.Json.JsonValueKind.False)
                facets["enabled"] = [enabled.GetValue<bool>() ? "true" : "false"];
            if (path.StartsWith("30.features.skill/", StringComparison.Ordinal))
            {
                facets["passiveConfigured"] = [obj["passive"] is JsonObject ? "true" : "false"];
                if (Text(obj["id"]) is { Length: > 0 } skillId
                    && skillLearnableClasses.TryGetValue(skillId, out var classes) && classes.Count > 0)
                    facets["learnableClasses"] = classes.Order(StringComparer.Ordinal).ToArray();
            }
            if (path.StartsWith("40.features.mob/", StringComparison.Ordinal))
            {
                var levels = new List<double>();
                if (Number(obj["level"]) is { } level) levels.Add(level);
                if (obj["levels"] is JsonArray profiles)
                    levels.AddRange(profiles.OfType<JsonObject>().Select(profile => Number(profile["level"]))
                        .OfType<double>());
                if (levels.Count > 0) numbers["mobLevel"] = levels.Distinct().Order().ToArray();
            }
            if (path.StartsWith("10.features.item/", StringComparison.Ordinal)
                && !path.StartsWith("10.features.item/20.equipment/set_effect/", StringComparison.Ordinal))
                AddItemFilters(obj, facets, numbers);
            entries.Add(new(path, facets, numbers));

            var kind = path.StartsWith("40.features.mob/", StringComparison.Ordinal) ? "mob"
                : path.StartsWith("42.features.gathering/", StringComparison.Ordinal) ? "gathering" : null;
            if (kind is not null && Text(obj["id"]) is { Length: > 0 } id)
            {
                var items = new HashSet<string>(StringComparer.Ordinal);
                CollectDrops(obj["drops"], items, tables, pools);
                if (kind == "mob" && obj["levels"] is JsonArray levels)
                    foreach (var level in levels.OfType<JsonObject>())
                        CollectDrops(level["drops"], items, tables, pools);
                sources.Add(new(path, id, Text(obj["name"]) ?? id, kind,
                    items.Order(StringComparer.Ordinal).ToArray()));
            }
        }

        var names = (await tagCatalog.ReadAllAsync(token)).ToDictionary(tag => tag.Id, tag => tag.DisplayName, StringComparer.Ordinal);
        var tagsForFilter = usedTags.Order(StringComparer.Ordinal)
            .Select(id => new MasterDataFilterTag(id, names.GetValueOrDefault(id) ?? id)).ToArray();
        return new(sources.OrderBy(source => source.Path, StringComparer.Ordinal).ToArray(),
            skillTags.OrderBy(skill => skill.Path, StringComparer.Ordinal).ToArray(), tagsForFilter,
            entries.OrderBy(entry => entry.Path, StringComparer.Ordinal).ToArray());
    }

    private static Dictionary<string, HashSet<string>> BuildSkillLearnableClasses(List<(string Path, JsonObject Content)> documents)
    {
        var canonicalClasses = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        var childrenByParent = new Dictionary<string, List<string>>(StringComparer.Ordinal);
        var rawParents = new List<(string ClassId, string RawParent)>();
        var skillClasses = new Dictionary<string, HashSet<string>>(StringComparer.OrdinalIgnoreCase);

        static void AddClass(Dictionary<string, HashSet<string>> map, string skillId, string classId)
        {
            if (!map.TryGetValue(skillId, out var set))
                map[skillId] = set = new HashSet<string>(StringComparer.Ordinal);
            set.Add(classId);
        }

        // 1. クラス定義から全クラスの正規 ID、継承関係、usableSkills を収集する。
        foreach (var (path, obj) in documents)
        {
            if (!path.StartsWith("20.features.class/", StringComparison.Ordinal)) continue;
            if (Text(obj["id"]) is not { Length: > 0 } classId) continue;
            canonicalClasses.TryAdd(classId, classId);
            if (obj["unlockClassLevel"] is JsonArray requirements)
            {
                foreach (var req in requirements.OfType<JsonObject>())
                {
                    var parent = ReferenceId(req["class"] ?? req["classId"], "class", "cl");
                    if (parent is { Length: > 0 }) rawParents.Add((classId, parent));
                }
            }
            if (obj["usableSkills"] is JsonArray usable)
            {
                foreach (var entry in usable)
                {
                    if (ReferenceId(entry, "skill", "sk") is { Length: > 0 } skillId)
                        AddClass(skillClasses, skillId, classId);
                }
            }
        }

        foreach (var (classId, rawParent) in rawParents)
        {
            if (!canonicalClasses.TryGetValue(rawParent, out var parent)) continue;
            if (!childrenByParent.TryGetValue(parent, out var list))
                childrenByParent[parent] = list = [];
            list.Add(classId);
        }

        var allClasses = canonicalClasses.Values.Distinct(StringComparer.Ordinal).ToArray();
        var descendantsCache = new Dictionary<string, HashSet<string>>(StringComparer.Ordinal);
        HashSet<string> DescendantsOf(string rootClass)
        {
            if (descendantsCache.TryGetValue(rootClass, out var cached)) return cached;
            var result = new HashSet<string>(StringComparer.Ordinal) { rootClass };
            var queue = new Queue<string>();
            queue.Enqueue(rootClass);
            while (queue.Count > 0)
            {
                var current = queue.Dequeue();
                if (!childrenByParent.TryGetValue(current, out var children)) continue;
                foreach (var child in children)
                    if (result.Add(child)) queue.Enqueue(child);
            }
            descendantsCache[rootClass] = result;
            return result;
        }

        // 2. スキルツリーノードの unlockCondition.classId（祖先職を含む）と条件なしノードを統合する。
        foreach (var (path, obj) in documents)
        {
            if (!path.StartsWith("35.features.skilltree/nodes/", StringComparison.Ordinal)) continue;
            if (obj["effects"] is not JsonArray effects) continue;
            var nodeSkills = new List<string>();
            foreach (var effect in effects.OfType<JsonObject>())
            {
                if (!string.Equals(Text(effect["type"]), "skill", StringComparison.OrdinalIgnoreCase)) continue;
                if (ReferenceId(effect["skillId"] ?? effect["skill"], "skill", "sk") is { Length: > 0 } skillId)
                    nodeSkills.Add(skillId);
            }
            if (nodeSkills.Count == 0) continue;

            var hasCondition = false;
            var conditionClasses = new List<string>();
            if (obj["unlockCondition"] is JsonObject condition)
            {
                if (ReferenceId(condition["classId"], "class", "cl") is { Length: > 0 } single)
                {
                    hasCondition = true;
                    if (canonicalClasses.TryGetValue(single, out var resolved)) conditionClasses.Add(resolved);
                }
                if (condition["classIds"] is JsonArray many)
                {
                    foreach (var rawId in many.Select(v => ReferenceId(v, "class", "cl")).OfType<string>().Where(v => v.Length > 0))
                    {
                        hasCondition = true;
                        if (canonicalClasses.TryGetValue(rawId, out var resolved)) conditionClasses.Add(resolved);
                    }
                }
            }
            var targetClasses = hasCondition
                ? conditionClasses.SelectMany(DescendantsOf).Distinct(StringComparer.Ordinal)
                : allClasses;
            foreach (var skillId in nodeSkills)
                foreach (var classId in targetClasses)
                    AddClass(skillClasses, skillId, classId);
        }

        // 3. スキルブック等の装備 usableSkills と requiredClasses を統合する。
        foreach (var (path, obj) in documents)
        {
            if (!path.StartsWith("10.features.item/", StringComparison.Ordinal)) continue;
            if (obj["equipment"] is not JsonObject equipment) continue;
            if (equipment["usableSkills"] is not JsonArray usable || usable.Count == 0) continue;
            var rawRequired = equipment["requiredClasses"] is JsonArray reqArray
                ? reqArray.Select(v => ReferenceId(v is JsonObject r ? r["classId"] ?? r["class"] : v, "class", "cl"))
                    .OfType<string>().Where(v => v.Length > 0).ToArray()
                : [];
            var targetClasses = rawRequired.Length > 0
                ? rawRequired.Select(id => canonicalClasses.TryGetValue(id, out var resolved) ? resolved : null)
                    .OfType<string>().Distinct(StringComparer.Ordinal)
                : allClasses;
            foreach (var entry in usable)
            {
                if (ReferenceId(entry, "skill", "sk") is not { Length: > 0 } skillId) continue;
                foreach (var classId in targetClasses)
                    AddClass(skillClasses, skillId, classId);
            }
        }

        return skillClasses;
    }

    private static string[] StringArray(JsonNode? node)
    {
        if (node is not JsonArray values || values.Any(value => Text(value) is null)) return [];
        return values.Select(Text).OfType<string>().Where(value => value.Length > 0)
            .Distinct(StringComparer.Ordinal).Order(StringComparer.Ordinal).ToArray();
    }

    private static void AddScalar(Dictionary<string, IReadOnlyList<string>> facets, string key, JsonNode? node)
    {
        if (Text(node) is { Length: > 0 } value) facets[key] = [value];
    }

    private static void AddValues(Dictionary<string, IReadOnlyList<string>> facets, string key, string[] values)
    {
        if (values.Length > 0) facets[key] = values;
    }

    private static void AddItemFilters(JsonObject obj, Dictionary<string, IReadOnlyList<string>> facets,
        Dictionary<string, IReadOnlyList<double>> numbers)
    {
        // Defaults mirror ItemResponse / ItemRepository; these are master flags, not instance transfer checks.
        AddBooleanDefault(facets, "unTradeable", obj["unTradeable"], false);
        AddBooleanDefault(facets, "unSellable", obj["unSellable"], false);
        AddNumber(numbers, "saleValue", obj["saleValue"], 0);
        AddNumber(numbers, "maxStack", obj["maxStack"], 64);
        if (obj["equipment"] is not JsonObject equipment) return;
        AddNumber(numbers, "requiredLevel", equipment["requiredLevel"], 0);
        AddScalar(facets, "equipmentTag", equipment["tag"]);
        AddScalar(facets, "setId", equipment["setId"]);
        // Hand type has meaning only for held equipment.
        if (Text(equipment["slot"])?.Trim().ToUpperInvariant() is "WEAPON" or "TOOL")
            facets["handType"] = [Text(equipment["handType"]) ?? "ONE"];
        var classes = equipment["requiredClasses"] is JsonArray requirements
            ? requirements.Select(value => ReferenceId(value is JsonObject requirement ? requirement["classId"] ?? requirement["class"] : value, "class", "cl"))
                .OfType<string>().Where(value => value.Length > 0).Distinct(StringComparer.Ordinal).Order(StringComparer.Ordinal).ToArray()
            : [];
        AddValues(facets, "requiredClasses", classes);
        AddBoolean(facets, "classRestricted", classes.Length > 0);
        var enhance = equipment["enhance"] as JsonObject;
        var enchant = equipment["enchant"] as JsonObject;
        // Limits describe the initial equipment state, before transcendence overrides.
        AddNumber(numbers, "enhanceMaxLevel", enhance?["maxLevel"], 0);
        AddNumber(numbers, "enchantMaxSlots", enchant?["maxSlots"], enchant is null ? 0 : 1);
        if (numbers.TryGetValue("enhanceMaxLevel", out var enhanceMax))
            AddBoolean(facets, "enhanceEnabled", enhanceMax[0] > 0);
        if (numbers.TryGetValue("enchantMaxSlots", out var enchantMax))
            AddBoolean(facets, "enchantEnabled", enchantMax[0] > 0);
        if (equipment["durability"] is JsonObject durability)
            AddNumber(numbers, "durabilityMax", durability["max"]);
    }

    private static void AddBooleanDefault(Dictionary<string, IReadOnlyList<string>> facets, string key,
        JsonNode? node, bool fallback)
    {
        if (node is null) AddBoolean(facets, key, fallback);
        else if (node is JsonValue value && value.TryGetValue<bool>(out var boolean)) AddBoolean(facets, key, boolean);
    }

    private static void AddBoolean(Dictionary<string, IReadOnlyList<string>> facets, string key, bool value) =>
        facets[key] = [value ? "true" : "false"];

    private static void AddNumber(Dictionary<string, IReadOnlyList<double>> numbers, string key,
        JsonNode? node, double? fallback = null)
    {
        if ((Number(node) ?? (node is null ? fallback : null)) is { } number) numbers[key] = [number];
    }

    private static double? Number(JsonNode? node) => node is JsonValue value
        && value.GetValueKind() == System.Text.Json.JsonValueKind.Number
        && double.TryParse(value.ToJsonString(), System.Globalization.NumberStyles.Float,
            System.Globalization.CultureInfo.InvariantCulture, out var number) && double.IsFinite(number) ? number : null;

    private async Task<JsonObject?> ReadObjectAsync(string path, CancellationToken token)
    {
        paths.RequireNoLinks(path);
        var raw = await File.ReadAllTextAsync(path, token);
        return codec.Parse(path, raw).Content as JsonObject;
    }

    private static void CollectDrops(JsonNode? node, HashSet<string> items,
        IReadOnlyDictionary<string, JsonObject> tables, IReadOnlyDictionary<string, JsonObject> pools)
    {
        if (node is not JsonObject drops) return;
        CollectItems(drops["items"], items);
        var tableId = ReferenceId(drops["lootTable"], "loot_table", "lt");
        if (tableId is null || !tables.TryGetValue(tableId, out var table) || table["pools"] is not JsonArray references) return;
        foreach (var reference in references)
        {
            var poolId = ReferenceId(reference, "loot_pool", "lp");
            if (poolId is not null && pools.TryGetValue(poolId, out var pool))
                CollectItems(pool["contents"], items);
        }
    }

    private static void CollectItems(JsonNode? node, HashSet<string> items)
    {
        if (node is not JsonArray contents) return;
        foreach (var content in contents.OfType<JsonObject>())
            if (ReferenceId(content["itemId"], "item", "im") is { Length: > 0 } id)
                items.Add(id);
    }

    private static string? ReferenceId(JsonNode? node, string prefix, string alias)
    {
        var value = Text(node is JsonObject obj ? obj["ref"] : node);
        if (string.IsNullOrWhiteSpace(value)) return null;
        var colon = value.IndexOf(':');
        if (colon < 0) return value;
        var kind = value[..colon];
        return kind == prefix || kind == alias ? value[(colon + 1)..] : null;
    }

    private static string? Text(JsonNode? node) => node is JsonValue value && value.TryGetValue<string>(out var text)
        ? text : null;
}
