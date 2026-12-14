using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace SkillTreeEditor.Server.Services;

/// <summary>
/// <see cref="FilebaseSnapshotCache"/> から職業・スキル・スキルツリー・モブ・ダンジョン・アイテムの
/// 高速参照辞書と、公式 DPS 指標曲線を構築・キャッシュする。
/// </summary>
public sealed class TelemetryMasterLookupService(FilebaseSnapshotCache snapshots)
{
    public sealed record ClassEntry(
        string Id,
        string Name,
        string Path,
        string? Role,
        IReadOnlySet<string> UsableSkills);

    public sealed record SkillEntry(
        string Id,
        string Name,
        string Path,
        string Kind,
        string? ImplementationId,
        IReadOnlySet<string> RequiredClasses,
        IReadOnlySet<string> Tags);

    public sealed record MobEntry(
        string Id,
        string Name,
        string Path,
        string? Category,
        int Level,
        bool IsBoss);

    public sealed record SimpleMasterEntry(string Id, string Name, string Path);

    public sealed class Catalog
    {
        public required FilebaseSnapshot Snapshot { get; init; }
        public required IReadOnlyDictionary<string, ClassEntry> Classes { get; init; }
        public required IReadOnlyDictionary<string, SkillEntry> Skills { get; init; }
        public required IReadOnlyDictionary<string, IReadOnlySet<string>> ClassObtainableSkills { get; init; }
        public required IReadOnlyDictionary<string, MobEntry> Mobs { get; init; }
        public required IReadOnlyDictionary<string, SimpleMasterEntry> Dungeons { get; init; }
        public required IReadOnlyDictionary<string, SimpleMasterEntry> Items { get; init; }

        public string ClassName(string? id)
        {
            var norm = NormalizeRefId(id);
            return norm is not null && Classes.TryGetValue(norm, out var c) ? c.Name : (id ?? "不明");
        }

        public string? ClassPath(string? id)
            => NormalizeRefId(id) is { } norm && Classes.TryGetValue(norm, out var c) ? c.Path : null;

        public string SkillName(string? id, string? sourceType = null)
        {
            if (string.Equals(sourceType, "NORMAL_ATTACK", StringComparison.OrdinalIgnoreCase)
                || string.Equals(id, "__weapon_normal_attack__", StringComparison.OrdinalIgnoreCase))
                return "通常攻撃";
            if (string.Equals(id, "pet_basic_attack", StringComparison.OrdinalIgnoreCase))
                return "ペット通常攻撃";
            if (string.Equals(id, "starweave_followup", StringComparison.OrdinalIgnoreCase))
                return "スターウィーブ追撃";
            var norm = NormalizeRefId(id);
            if (norm is not null && Skills.TryGetValue(norm, out var s)) return s.Name;
            return id ?? sourceType ?? "不明";
        }

        public string? SkillPath(string? id)
            => NormalizeRefId(id) is { } norm && Skills.TryGetValue(norm, out var s) ? s.Path : null;

        public string SkillKind(string? id, string? sourceType = null)
        {
            if (string.Equals(sourceType, "NORMAL_ATTACK", StringComparison.OrdinalIgnoreCase)) return "NORMAL";
            if (string.Equals(sourceType, "DOT", StringComparison.OrdinalIgnoreCase)) return "DOT";
            if (string.Equals(sourceType, "PET", StringComparison.OrdinalIgnoreCase)) return "PET";
            var norm = NormalizeRefId(id);
            if (norm is not null && Skills.TryGetValue(norm, out var s)) return s.Kind;
            return sourceType ?? "ACTIVE";
        }

        public string MobName(string? id, string? fallback = null)
        {
            if (string.Equals(id, "__training_dummy__", StringComparison.OrdinalIgnoreCase))
                return "トレーニングダミー";
            var norm = NormalizeRefId(id);
            if (norm is not null && Mobs.TryGetValue(norm, out var m)) return m.Name;
            return !string.IsNullOrWhiteSpace(fallback) ? StripMinecraftColor(fallback) : (id ?? "不明");
        }

        public string? MobPath(string? id)
            => NormalizeRefId(id) is { } norm && Mobs.TryGetValue(norm, out var m) ? m.Path : null;

        public string ChallengeName(string? id, string? fallback = null)
        {
            var norm = NormalizeRefId(id);
            if (norm is not null && Dungeons.TryGetValue(norm, out var d)) return d.Name;
            if (norm is not null && Mobs.TryGetValue(norm, out var m)) return m.Name;
            return !string.IsNullOrWhiteSpace(fallback) ? StripMinecraftColor(fallback) : (id ?? "不明");
        }

        public string? ChallengePath(string? id)
        {
            var norm = NormalizeRefId(id);
            if (norm is not null && Dungeons.TryGetValue(norm, out var d)) return d.Path;
            if (norm is not null && Mobs.TryGetValue(norm, out var m)) return m.Path;
            return null;
        }

        public string ItemName(string? id, string? fallback = null)
        {
            var norm = NormalizeRefId(id);
            if (norm is not null && Items.TryGetValue(norm, out var item)) return item.Name;
            return !string.IsNullOrWhiteSpace(fallback) ? StripMinecraftColor(fallback) : (id ?? "不明");
        }

        public string? ItemPath(string? id)
            => NormalizeRefId(id) is { } norm && Items.TryGetValue(norm, out var item) ? item.Path : null;
    }

    // 公式設計書 00_docs/20_ゲームデザイン設計書/01-DPS指標.html のアンカー曲線と同一
    private static readonly (int Level, double Dps)[] TargetDpsAnchors =
    [
        (1, 10d),
        (25, 500d),
        (50, 850d),
        (100, 1200d)
    ];

    private static readonly Regex ColorCodeRegex = new(@"[&§][0-9a-fk-orx]|&#[0-9a-fA-F]{6}", RegexOptions.IgnoreCase | RegexOptions.Compiled);

    private volatile Catalog? _cached;

    public static double TargetStandardDps(int level)
    {
        var lv = Math.Clamp(level, 1, 100);
        for (var i = 0; i < TargetDpsAnchors.Length; i++)
        {
            if (TargetDpsAnchors[i].Level >= lv)
            {
                if (i == 0) return TargetDpsAnchors[0].Dps;
                var left = TargetDpsAnchors[i - 1];
                var right = TargetDpsAnchors[i];
                return left.Dps + (right.Dps - left.Dps) * (lv - left.Level) / (right.Level - left.Level);
            }
        }
        return TargetDpsAnchors[^1].Dps;
    }

    public static string StripMinecraftColor(string? text)
        => string.IsNullOrWhiteSpace(text) ? "" : ColorCodeRegex.Replace(text, "").Trim();

    public async Task<Catalog> GetCatalogAsync(CancellationToken token)
    {
        var snapshot = await snapshots.GetAsync(token, includeSchemas: false);
        var current = _cached;
        if (current is not null && ReferenceEquals(current.Snapshot, snapshot))
            return current;

        var classes = new Dictionary<string, ClassEntry>(StringComparer.OrdinalIgnoreCase);
        var skills = new Dictionary<string, SkillEntry>(StringComparer.OrdinalIgnoreCase);
        var mobs = new Dictionary<string, MobEntry>(StringComparer.OrdinalIgnoreCase);
        var dungeons = new Dictionary<string, SimpleMasterEntry>(StringComparer.OrdinalIgnoreCase);
        var items = new Dictionary<string, SimpleMasterEntry>(StringComparer.OrdinalIgnoreCase);
        var nodeSkills = new Dictionary<string, List<string>>(StringComparer.OrdinalIgnoreCase);
        var nodeClassSkills = new Dictionary<string, HashSet<string>>(StringComparer.OrdinalIgnoreCase);
        var structureClassNodes = new Dictionary<string, HashSet<string>>(StringComparer.OrdinalIgnoreCase);

        foreach (var doc in snapshot.Documents)
        {
            if (doc.Content is not JsonObject obj) continue;
            var kind = MasterDataService.Kind(doc.Path);
            switch (kind)
            {
                case "class":
                {
                    var id = NormalizeRefId(Str(obj, "id"));
                    if (id is null) break;
                    var name = StripMinecraftColor(MasterDataService.DisplayName(obj)) is { Length: > 0 } n ? n : id;
                    var usable = RefIdSet(obj, "usableSkills");
                    classes[id] = new ClassEntry(id, name, doc.Path, Str(obj, "role"), usable);
                    break;
                }
                case "skill":
                {
                    var id = NormalizeRefId(Str(obj, "id"));
                    if (id is null) break;
                    var name = StripMinecraftColor(MasterDataService.DisplayName(obj)) is { Length: > 0 } n ? n : id;
                    var resolvedKind = ResolveSkillKind(obj);
                    var reqClasses = RefIdSet(obj, "requiredClasses");
                    var tags = StrSet(obj, "tags");
                    skills[id] = new SkillEntry(id, name, doc.Path, resolvedKind,
                        Str(obj, "implementationId"), reqClasses, tags);
                    break;
                }
                case "node":
                {
                    var nodeId = Str(obj, "nodeId") ?? Str(obj, "id");
                    var list = new List<string>();
                    if (obj["effects"] is JsonArray effects)
                    {
                        foreach (var eff in effects)
                        {
                            if (eff is JsonObject effObj)
                            {
                                var effType = Str(effObj, "type");
                                if (effType is not null && !string.Equals(effType, "skill", StringComparison.OrdinalIgnoreCase))
                                    continue;
                                var sk = NormalizeRefId(Str(effObj, "skillId") ?? Str(effObj, "skill"));
                                if (sk is not null) list.Add(sk);
                            }
                        }
                    }
                    if (list.Count > 0)
                    {
                        if (nodeId is not null) nodeSkills[nodeId] = list;
                        // 実 40_filebase のスキルツリーは共通 structure + ノード側 unlockCondition.classId で職業紐付けされる。
                        if (obj["unlockCondition"] is JsonObject uc)
                        {
                            var ucClass = NormalizeRefId(Str(uc, "classId"));
                            if (ucClass is not null)
                            {
                                if (!nodeClassSkills.TryGetValue(ucClass, out var set))
                                    nodeClassSkills[ucClass] = set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                                foreach (var sk in list) set.Add(sk);
                            }
                            foreach (var ucCls in RefIdSet(uc, "classIds"))
                            {
                                if (!nodeClassSkills.TryGetValue(ucCls, out var set))
                                    nodeClassSkills[ucCls] = set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                                foreach (var sk in list) set.Add(sk);
                            }
                        }
                    }
                    break;
                }
                case "structure":
                {
                    var classId = NormalizeRefId(Str(obj, "classId"));
                    if (classId is null) break;
                    var set = structureClassNodes.TryGetValue(classId, out var existing)
                        ? existing
                        : structureClassNodes[classId] = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                    CollectNodeIds(obj, set);
                    break;
                }
                case "mob":
                {
                    var id = Str(obj, "id");
                    if (id is null) break;
                    var name = StripMinecraftColor(MasterDataService.DisplayName(obj)) is { Length: > 0 } n ? n : id;
                    var category = Str(obj, "category");
                    var level = Int(obj, "level") ?? FirstLevel(obj) ?? 1;
                    var isBoss = doc.Path.Contains("/boss/", StringComparison.OrdinalIgnoreCase)
                        || string.Equals(category, "BOSS", StringComparison.OrdinalIgnoreCase);
                    mobs[id] = new MobEntry(id, name, doc.Path, category, level, isBoss);
                    break;
                }
                case "dungeon":
                {
                    var id = Str(obj, "id");
                    if (id is null) break;
                    var name = StripMinecraftColor(MasterDataService.DisplayName(obj)) is { Length: > 0 } n ? n : id;
                    dungeons[id] = new SimpleMasterEntry(id, name, doc.Path);
                    break;
                }
                case "item":
                {
                    var id = Str(obj, "id");
                    if (id is null) break;
                    var name = StripMinecraftColor(MasterDataService.DisplayName(obj)) is { Length: > 0 } n ? n : id;
                    items[id] = new SimpleMasterEntry(id, name, doc.Path);
                    break;
                }
            }
        }

        // 職業ごとの習得可能スキル集合を、class.usableSkills + node.unlockCondition.classId + structure + skill.requiredClasses から統合する。
        var obtainable = new Dictionary<string, HashSet<string>>(StringComparer.OrdinalIgnoreCase);
        foreach (var cls in classes.Values)
        {
            var set = new HashSet<string>(cls.UsableSkills, StringComparer.OrdinalIgnoreCase);
            if (nodeClassSkills.TryGetValue(cls.Id, out var unlockedByNode))
                foreach (var sk in unlockedByNode) set.Add(sk);
            if (structureClassNodes.TryGetValue(cls.Id, out var nodes))
            {
                foreach (var nodeId in nodes)
                {
                    if (nodeSkills.TryGetValue(nodeId, out var unlocked))
                        foreach (var sk in unlocked) set.Add(sk);
                }
            }
            obtainable[cls.Id] = set;
        }
        foreach (var (clsId, unlocked) in nodeClassSkills)
        {
            if (!obtainable.TryGetValue(clsId, out var set))
                obtainable[clsId] = set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var sk in unlocked) set.Add(sk);
        }
        foreach (var sk in skills.Values)
        {
            foreach (var req in sk.RequiredClasses)
            {
                if (!obtainable.TryGetValue(req, out var set))
                    obtainable[req] = set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                set.Add(sk.Id);
            }
        }

        var readonlyObtainable = obtainable.ToDictionary(
            kv => kv.Key,
            kv => (IReadOnlySet<string>)kv.Value,
            StringComparer.OrdinalIgnoreCase);

        var built = new Catalog
        {
            Snapshot = snapshot,
            Classes = classes,
            Skills = skills,
            ClassObtainableSkills = readonlyObtainable,
            Mobs = mobs,
            Dungeons = dungeons,
            Items = items
        };
        _cached = built;
        return built;
    }

    private static void CollectNodeIds(JsonNode? node, HashSet<string> target)
    {
        if (node is JsonObject obj)
        {
            foreach (var key in new[] { "nodeId", "rootNodeId", "sourceNodeId", "targetNodeId" })
            {
                var value = Str(obj, key);
                if (value is not null) target.Add(value);
            }
            foreach (var pair in obj) CollectNodeIds(pair.Value, target);
        }
        else if (node is JsonArray arr)
        {
            foreach (var item in arr) CollectNodeIds(item, target);
        }
    }

    private static string? Str(JsonObject obj, string key)
        => obj[key] is JsonValue v && v.TryGetValue<string>(out var s) && !string.IsNullOrWhiteSpace(s) ? s.Trim() : null;

    private static bool Bool(JsonObject obj, string key)
        => obj[key] is JsonValue v && v.TryGetValue<bool>(out var b) && b;

    private static int? Int(JsonObject obj, string key)
        => obj[key] is JsonValue v && v.TryGetValue<int>(out var n) ? n : null;

    private static int? FirstLevel(JsonObject obj)
    {
        if (obj["levels"] is JsonArray arr && arr.Count > 0)
        {
            if (arr[0] is JsonValue v && v.TryGetValue<int>(out var n)) return n;
            if (arr[0] is JsonObject levelObj) return Int(levelObj, "level");
        }
        return null;
    }

    private static string? NormalizeRefId(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;
        var trimmed = raw.Trim();
        var colon = trimmed.LastIndexOf(':');
        if (colon >= 0 && colon + 1 < trimmed.Length)
            trimmed = trimmed[(colon + 1)..].Trim();
        return string.IsNullOrWhiteSpace(trimmed) ? null : trimmed;
    }

    private static string ResolveSkillKind(JsonObject obj)
    {
        // 実 40_filebase では passive: { bindRequired: true|false } オブジェクトでパッシブを定義する（全スキル共通で type: SKILL）。
        if (obj["passive"] is JsonObject passiveObj)
        {
            if (passiveObj["bindRequired"] is JsonValue bv && bv.TryGetValue<bool>(out var bindReq) && !bindReq)
                return "PASSIVE_NO_BIND";
            return "PASSIVE";
        }
        if (Bool(obj, "passive")) return "PASSIVE";
        if (Str(obj, "kind") is { } explicitKind) return explicitKind.ToUpperInvariant();
        return "ACTIVE";
    }

    private static HashSet<string> RefIdSet(JsonObject obj, string key)
    {
        var set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        if (obj[key] is JsonArray arr)
        {
            foreach (var item in arr)
            {
                string? raw = item switch
                {
                    JsonValue v when v.TryGetValue<string>(out var s) => s,
                    JsonObject refObj => Str(refObj, "ref") ?? Str(refObj, "id"),
                    _ => null
                };
                var norm = NormalizeRefId(raw);
                if (norm is not null) set.Add(norm);
            }
        }
        return set;
    }

    private static HashSet<string> StrSet(JsonObject obj, string key)
    {
        var set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        if (obj[key] is JsonArray arr)
        {
            foreach (var item in arr)
            {
                if (item is JsonValue v && v.TryGetValue<string>(out var s) && !string.IsNullOrWhiteSpace(s))
                    set.Add(s.Trim());
            }
        }
        return set;
    }
}
