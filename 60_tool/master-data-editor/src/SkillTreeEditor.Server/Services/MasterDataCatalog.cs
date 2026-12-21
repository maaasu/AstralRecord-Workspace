using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

public sealed partial class MasterDataCatalog(MasterDataPaths paths, WorkspaceItemTextures? textures = null)
{
    // Filebase とアイコン登録が変わらない間は、前回組み立てたカタログをそのまま返す。
    private volatile Latest? _latest;
    private readonly MasterTagCatalog _tagCatalog = new(paths.Workspace);
    private readonly WorkspaceItemTextures _textures = textures ?? new(paths);

    private sealed record Latest(MasterDataEntry[] Entries, BuffHudStamp BuffHud, IReadOnlyList<string>? MobHeadRoles,
        string Backups, MasterDataCatalogResult Result);
    private readonly record struct BuffHudStamp(bool Exists, long Length, DateTime LastWriteTimeUtc);

    internal const string BuffCategory = "70.shared.buff";
    internal const string SkillCategory = "30.features.skill";
    internal const string EquipmentCategory = "10.features.item/20.equipment";
    internal const string RequiredStatusesField = "requiredStatuses";
    internal const string BuffHudIconFieldPath = "/hudIconTexture";
    internal const string MobHeadIconFieldPath = "/iconModel";
    internal const string MobLevelHeadIconFieldPath = "/levels/*/iconModel";
    internal const string MobSpawnTimeOfDayFieldKey = "spawnMobs[].timeOfDay";

    private static readonly Dictionary<string, string> Labels = new(StringComparer.Ordinal)
    {
        ["schemaVersion"] = "スキーマバージョン", ["id"] = "ID", ["name"] = "表示名",
        ["displayName"] = "表示名", ["title"] = "題名",
        ["recommendedLevel"] = "推奨プレイヤーレベル", ["recommendedPlayerLevel"] = "推奨プレイヤーレベル",
        ["recommendedLevelMin"] = "推奨プレイヤーレベル下限", ["recommendedLevelMax"] = "推奨プレイヤーレベル上限",
        ["worldRef"] = "ワールド参照",
        ["deathLimit"] = "死亡回数の上限", ["reviveDelaySeconds"] = "復活までの待機時間（秒）", ["timeLimitSeconds"] = "制限時間（秒）",
        ["entry"] = "入場地点", ["party"] = "パーティー", ["challenge"] = "挑戦ルール",
        ["clearRewards"] = "クリア報酬", ["treasureRewards"] = "宝物報酬", ["generation"] = "生成設定", ["theme"] = "外観テーマ", ["encounter"] = "モブの出現設定",
        ["category"] = "カテゴリ", ["icon"] = "アイコン素材", ["iconTexture"] = "頭アイコンのテクスチャ",
        ["iconModel"] = "モブの頭アイコン",
        ["hudIconTexture"] = "Java版HUDのアイコン",
        ["customModelData"] = "カスタムモデルID",
        ["equipmentAsset"] = "着用防具の外観アセット",
        ["defenseEligible"] = "防衛戦への参加を許可",
        ["consumeRequiredItem"] = "転送時に必要アイテムを消費",
        ["spawnGroundMaterials"] = "スポーンできる地面ブロック",
        ["daylightCycleEnabled"] = "昼夜サイクルを有効にする",
        ["timeOfDay"] = "スポーンする時間帯",
        ["iconGlint"] = "アイコンのエンチャントエフェクト", ["chargeSaleValue"] = "売却額分のGoldを消費",
        ["rankBasis"] = "状態変化のランク判定基準",
        ["enchantOperation"] = "エンチャント操作", ["enchantMasterId"] = "エンチャント候補マスタ",
        ["landscape"] = "地形の生成方式", ["ensureMobVariety"] = "候補Mobの種類を保証",
        ["rarity"] = "レアリティ", ["saleValue"] = "売却額", ["lore"] = "説明文", ["maxStack"] = "最大スタック数",
        ["unTradeable"] = "取引不可", ["unSellable"] = "売却不可", ["requiredLevel"] = "必要レベル",
        ["requiredStatuses"] = "必要能力値", ["requiredClasses"] = "必要クラス", ["level"] = "レベル", ["status"] = "ステータスID",
        ["value"] = "値", ["type"] = "種別", ["tag"] = "タグID", ["tags"] = "タグ",
        ["slot"] = "装備スロット", ["handType"] = "手数", ["stats"] = "ステータス補正",
        ["durability"] = "耐久", ["max"] = "最大値", ["min"] = "最小値", ["consume"] = "消費量",
        ["order"] = "表示順", ["shortName"] = "短縮名", ["description"] = "説明",
        ["maxLevel"] = "最大レベル", ["expRate"] = "必要経験値の倍率指標", ["baseStats"] = "初期ステータス補正",
        ["growthPerLevel"] = "レベルごとの成長量", ["classId"] = "クラスID", ["itemId"] = "アイテムID",
        ["skillId"] = "スキルID", ["amount"] = "数量", ["count"] = "個数", ["chance"] = "確率",
        ["equipment"] = "装備設定", ["consumable"] = "消耗品設定", ["appearance"] = "外見設定",
        ["entityType"] = "魚のエンティティ種別", ["maxHealth"] = "最大体力", ["swimSpeed"] = "泳ぐ速度",
        ["fleeSpeed"] = "逃走速度", ["pullPerTick"] = "毎tickの引き", ["biteChancePercent"] = "食いつき確率（%）",
        ["landFleeSpeed"] = "陸上逃走速度", ["hopSpeed"] = "跳ねる速度", ["caughtItemId"] = "釣果アイテム",
        ["caughtAmount"] = "釣果数量", ["lootTableId"] = "追加報酬テーブル", ["worldId"] = "ワールド",
        ["rulesId"] = "釣りルール", ["enabled"] = "有効", ["levelRanges"] = "釣りレベル帯",
        ["minLevel"] = "最小釣りレベル", ["fish"] = "魚の候補", ["fishId"] = "魚",
        ["chancePercent"] = "出現確率（%）", ["searchRadius"] = "探索半径", ["fishCountMin"] = "魚の最小数",
        ["fishCountMax"] = "魚の最大数", ["waitingTicks"] = "待機tick", ["attackTicks"] = "攻撃tick",
        ["turnTicks"] = "方向転換tick", ["reelMultiplier"] = "巻き取り倍率", ["slackDistance"] = "糸のたるみ距離",
        ["landingTicks"] = "水揚げtick", ["hangingTicks"] = "吊り下げtick", ["escapeTicks"] = "逃走tick",
        ["nibbleTicks"] = "つつきtick", ["nibbleCycleTicks"] = "つつき周期tick", ["nibbleDistance"] = "つつき距離",
        ["reelCooldownTicks"] = "巻き取り待機tick",
        ["params"] = "固有パラメータ", ["effects"] = "効果", ["conditions"] = "条件",
        ["implementationId"] = "実装ID", ["cooldownTicks"] = "クールダウン (tick)", ["cooldownId"] = "共有クールダウンID",
        ["resourceType"] = "消費リソース種別", ["resourceCost"] = "消費量", ["manaCost"] = "副MP消費量",
        ["castTimeTicks"] = "詠唱時間 (tick)", ["conditionalLore"] = "条件付き説明文", ["requiredSkillId"] = "前提スキル",
        ["lines"] = "表示行", ["onCast"] = "発動時演出", ["sound"] = "効果音", ["passive"] = "パッシブ設定",
        ["bindRequired"] = "バインド必須", ["levels"] = "レベル成長設定", ["cooldownTicksDelta"] = "CD変化 (tick)",
        ["resourceCostDelta"] = "消費量変化", ["castTimeTicksDelta"] = "詠唱時間変化 (tick)",
        ["paramDeltas"] = "パラメータ成長差分", ["statusModifiers"] = "ステータス補正",
        ["sigilSlotsByLevel"] = "レベル別シジル枠", ["slots"] = "枠数", ["allowedSigilIds"] = "装着可能シジル（旧互換）",
        ["sigil"] = "シジル設定", ["equipGroupId"] = "装着グループID", ["tier"] = "ティア",
        ["targetScope"] = "適用範囲", ["requiredTags"] = "必要スキルタグ", ["targetSkillIds"] = "対象スキルID",
        ["modifiers"] = "ステータス補正", ["behaviors"] = "挙動フック",
        ["learnRequiredItems"] = "初回習得アイテム", ["levelUpRequiredItems"] = "レベルアップ必要アイテム",
        ["sourceSkillId"] = "参照元スキル", ["buffId"] = "バフID"
    };
    private static readonly Dictionary<string, string> CategoryLabels = new(StringComparer.Ordinal)
    {
        ["item"] = "アイテム共通", ["material"] = "素材", ["equipment"] = "装備", ["consumable"] = "消耗品",
        ["orb"] = "オーブ", ["bundle"] = "バンドル", ["rune"] = "ルーン", ["sigil"] = "シジル",
        ["currency"] = "通貨", ["set_effect"] = "セット効果", ["class"] = "クラス", ["skill"] = "スキル",
        ["pet"] = "ペット", ["pet_egg"] = "ペットの卵",
        ["skilltree"] = "スキルツリー", ["progression_preset"] = "アカウント進行プリセット", ["game_flow"] = "ゲーム進行フロー",["mail"] = "メール", ["guide"] = "ガイド", ["enchant"] = "エンチャント",
        ["mob"] = "モブ", ["enemy"] = "敵", ["boss"] = "ボス", ["npc"] = "NPC", ["spawner"] = "スポナー",
        ["gathering"] = "採集", ["shop"] = "ショップ", ["quest"] = "クエスト", ["quest_board"] = "クエスト掲示板",
        ["world"] = "ワールド", ["dungeon"] = "ダンジョン", ["buff"] = "バフ", ["status"] = "ステータス",
        ["tag"] = "タグ", ["loot"] = "ルート", ["pool"] = "ルートプール", ["table"] = "ルートテーブル", ["recipe"] = "レシピ",
        ["fish"] = "釣り魚", ["area"] = "釣りエリア", ["rules"] = "釣りルール",
        ["nodes"] = "ノード", ["structures"] = "構造", ["schemas"] = "定義スキーマ",
        ["harvesting"] = "植物採集", ["mining"] = "採掘"
    };

    public async Task<MasterDataCatalogResult> ReadAsync(string backups, CancellationToken token, bool reload = false)
    {
        var entries = paths.EnumerateEntries().ToArray();
        var buffHud = ReadBuffHudStamp();
        var mobHeadRoles = _textures.GetMobHeadRoles();
        var readAt = DateTime.UtcNow;
        var settled = (!buffHud.Exists || readAt - buffHud.LastWriteTimeUtc > FilebaseSnapshotCache.RecentWriteWindow)
            && entries.All(entry => readAt - entry.LastWriteTimeUtc > FilebaseSnapshotCache.RecentWriteWindow);
        if (!reload && settled && _latest is { } latest && latest.BuffHud == buffHud
            && ReferenceEquals(latest.MobHeadRoles, mobHeadRoles)
            && latest.Backups == backups && latest.Entries.AsSpan().SequenceEqual(entries))
            return latest.Result;
        var result = await BuildAsync(entries.Select(entry => entry.FullPath).ToArray(), backups, token);
        // 書き換え直後の登録ファイルは属性だけでは区別できないことがあるため、落ち着くまで再利用しない。
        if (settled) _latest = new(entries, buffHud, mobHeadRoles, backups, result);
        return result;
    }

    private BuffHudStamp ReadBuffHudStamp()
    {
        paths.RequireNoLinks(paths.BuffHudIconRegistry);
        var file = new FileInfo(paths.BuffHudIconRegistry);
        return file.Exists ? new(true, file.Length, file.LastWriteTimeUtc) : default;
    }

    private async Task<MasterDataCatalogResult> BuildAsync(string[] entries, string backups, CancellationToken token)
    {
        var directories = entries.Where(path => MasterDataPaths.IsData(path) || path.EndsWith("YAMLスキーマ定義.md", StringComparison.Ordinal))
            .Select(path => Path.GetDirectoryName(path)!).Distinct(MasterDataPaths.Comparer).Order(StringComparer.Ordinal).ToArray();
        var categories = new List<MasterDataCategory>();
        foreach (var directory in directories)
        {
            token.ThrowIfCancellationRequested();
            var category = await ReadCategoryAsync(paths.Relative(directory), entries, token);
            categories.Add(category);
        }
        var referencePrefixes = await MasterReferencePrefixes.ReadAsync(paths, new MasterDataCodec(), token, includeGameFlowReferences: true);
        return new(paths.Root, backups, categories, referencePrefixes);
    }

    public async Task<MasterDataCategory> GetAsync(string category, CancellationToken token)
        => await ReadCategoryAsync(category, paths.Enumerate().ToArray(), token);

    private async Task<MasterDataCategory> ReadCategoryAsync(string category, string[] entries, CancellationToken token)
    {
        var directory = category == "." ? paths.Root : paths.Resolve(category, true);
        var ownFiles = entries.Where(path => string.Equals(Path.GetDirectoryName(path), directory, MasterDataPaths.Comparison) && MasterDataPaths.IsData(path)).ToArray();
        var documentPaths = new List<string>();
        var ancestor = directory;
        while (ancestor.StartsWith(paths.Root, MasterDataPaths.Comparison))
        {
            var localDocuments = entries.Where(path => string.Equals(Path.GetDirectoryName(path), ancestor, MasterDataPaths.Comparison)
                && path.EndsWith("YAMLスキーマ定義.md", StringComparison.Ordinal)).ToArray();
            documentPaths.InsertRange(0, localDocuments);
            // A separately defined resource (e.g. set_effect) is not an item subtype.
            if (ancestor == directory && localDocuments.Any(DefinesOwnVersion)) break;
            if (ancestor == paths.Root) break;
            ancestor = Path.GetDirectoryName(ancestor)!;
        }
        var documents = new List<MasterDataSource>();
        var fields = new Dictionary<string, MasterDataField>(StringComparer.Ordinal);
        foreach (var document in documentPaths)
        {
            paths.RequireNoLinks(document);
            var raw = await File.ReadAllTextAsync(document, Encoding.UTF8, token);
            documents.Add(new(paths.Relative(document), raw.Split('\n').FirstOrDefault(line => line.StartsWith("# ", StringComparison.Ordinal))?.TrimStart('#', ' ', '\r') ?? Path.GetFileName(document)));
            if (category is not ("55.features.pet" or ProgressionPresetValidation.Category or GameFlowValidation.Category))
                foreach (var field in ParseFields(raw, paths.Relative(document), category)) fields[field.Path] = field;
        }
        if (ItemCode(category) is not null && fields.TryGetValue("/tags", out var tagsField))
        {
            var itemTags = (await _tagCatalog.ReadAllAsync(token)).Where(tag => tag.AppliesTo.Contains("ITEM"));
            fields["/tags/*"] = tagsField with
            {
                Path = "/tags/*", Key = "tags[]", Type = "String", Required = true, Default = null,
                Enum = new JsonArray(itemTags.Select(tag => (JsonNode?)JsonValue.Create(tag.Id)).ToArray())
            };
        }
        if (category.Equals(BuffCategory, MasterDataPaths.Comparison)
            && fields.TryGetValue(BuffHudIconFieldPath, out var buffHudIcon))
            fields[BuffHudIconFieldPath] = buffHudIcon with { Enum = await ReadBuffHudIconsAsync(token) };
        if (category is "40.features.mob/enemy" or "40.features.mob/boss")
        {
            if (_textures.GetMobHeadRoles() is { } roles)
                foreach (var fieldPath in new[] { MobHeadIconFieldPath, MobLevelHeadIconFieldPath })
                    if (fields.TryGetValue(fieldPath, out var mobHead))
                        fields[fieldPath] = mobHead with { Enum = new JsonArray(roles.Select(role => (JsonNode?)JsonValue.Create(role)).ToArray()) };
        }
        else
        {
            fields.Remove(MobHeadIconFieldPath);
            fields.Remove(MobLevelHeadIconFieldPath);
        }
        if (category is EquipmentCategory or SkillCategory)
        {
            var prefix = category == EquipmentCategory ? "/equipment" : "";
            var statusField = $"{prefix}/{RequiredStatusesField}/*/status";
            var valueField = $"{prefix}/{RequiredStatusesField}/*/value";
            if (fields.TryGetValue(statusField, out var status))
            {
                var primary = await ReadPrimaryStatusIdsAsync(token);
                fields[statusField] = status with
                {
                    Label = "基本能力値",
                    Enum = new JsonArray(primary.Select(id => (JsonNode?)JsonValue.Create(id)).ToArray())
                };
            }
            if (fields.TryGetValue(valueField, out var threshold))
                fields[valueField] = threshold with { Label = "必要な下限値" };
        }
        var schemas = new List<MasterDataSchema>();
        var schemaDirectories = new HashSet<string>(MasterDataPaths.Comparer) { directory, Path.Combine(directory, "schemas") };
        if (category.StartsWith("35.features.skilltree/", MasterDataPaths.Comparison))
            schemaDirectories.Add(Path.Combine(paths.Root, "35.features.skilltree", "schemas"));
        var schemaFiles = entries.Where(path => path.EndsWith(".schema.json", StringComparison.OrdinalIgnoreCase)
            && schemaDirectories.Contains(Path.GetDirectoryName(path)!));
        foreach (var path in schemaFiles)
        {
            try
            {
                paths.RequireNoLinks(path);
                var schema = JsonNode.Parse(await File.ReadAllTextAsync(path, Encoding.UTF8, token));
                if (schema is not null) schemas.Add(new(paths.Relative(path), schema["title"]?.ToString() ?? Path.GetFileName(path), schema));
            }
            catch (System.Text.Json.JsonException) { /* malformed schema remains available in the file list */ }
        }
        if (category is "09.features.guide" or "55.features.pet" or "44.features.fishing.fish" or "46.features.fishing.area" or "47.features.fishing.rules" or ProgressionPresetValidation.Category or GameFlowValidation.Category)
            foreach (var schema in schemas)
                foreach (var field in SchemaFields(schema.Schema, schema.Path)) fields[field.Path] = field;
        var templates = new List<MasterDataTemplate>();
        foreach (var path in ownFiles.Where(path => !path.EndsWith(".schema.json", StringComparison.OrdinalIgnoreCase)).Take(3))
        {
            paths.RequireNoLinks(path);
            templates.Add(new(paths.Relative(path), await File.ReadAllTextAsync(path, Encoding.UTF8, token)));
        }
        var parts = category.Split('/');
        var label = string.Join(" / ", parts.Select(part => part switch
        {
            "41.features.mob.spawner" => "モブスポナー",
            "43.features.gathering.spawner" => "ギャザリング用スポナー",
            _ => CategoryLabels.GetValueOrDefault(part.Split('.').Last()) ?? part
        }));
        return new(category, category == "." ? "Filebase 設定" : label, category, ownFiles.Length,
            documents, fields.Values.ToArray(), schemas, templates, ItemCode(category));
    }

    /// <summary>共有ステータス原稿から基本能力値の候補を取得します。</summary>
    internal async Task<string[]> ReadPrimaryStatusIdsAsync(CancellationToken token)
    {
        const string path = "75.shared.status/v1.status_types.yml";
        var full = paths.Resolve(path);
        if (!File.Exists(full)) return [];
        paths.RequireNoLinks(full);
        var parsed = new MasterDataCodec().Parse(path, await File.ReadAllTextAsync(full, token));
        if (parsed.Content is not JsonObject root || root["statuses"] is not JsonArray statuses) return [];
        return statuses.OfType<JsonObject>()
            .Where(row => JsonValueReader.String(row["category"]) == "PRIMARY")
            .Select(row => JsonValueReader.String(row["id"])).OfType<string>()
            .Distinct(StringComparer.Ordinal).ToArray();
    }

    private bool DefinesOwnVersion(string document)
    {
        paths.RequireNoLinks(document);
        return Regex.IsMatch(File.ReadAllText(document), @"(?m)^\|\s*`schemaVersion`\s*\|");
    }

    private async Task<JsonArray?> ReadBuffHudIconsAsync(CancellationToken token)
    {
        paths.RequireNoLinks(paths.BuffHudIconRegistry);
        if (!File.Exists(paths.BuffHudIconRegistry)) return null;
        try
        {
            await using var stream = File.OpenRead(paths.BuffHudIconRegistry);
            return await JsonNode.ParseAsync(stream, cancellationToken: token) as JsonArray;
        }
        catch (JsonException)
        {
            return null;
        }
    }

    public static string? ItemCode(string category)
    {
        var parts = (OperatingSystem.IsWindows() ? category.ToLowerInvariant() : category).Split('/');
        return parts.Length == 2 && parts[0] == "10.features.item" && Regex.IsMatch(parts[1], "^(10|20|30|40|50|60|70|80|81|99)\\.[a-z_]+$")
            ? parts[1][..2] : null;
    }

    private static IEnumerable<MasterDataField> SchemaFields(JsonNode schema, string source, string pointer = "", JsonNode? root = null)
    {
        if (schema is not JsonObject definition) yield break;
        root ??= schema;
        var resolved = ResolveLocalSchema(definition, root);
        var required = (resolved["required"] as JsonArray)?.Select(JsonValueReader.String).ToHashSet(StringComparer.Ordinal) ?? [];
        if (resolved["properties"] is JsonObject properties)
            foreach (var (key, value) in properties)
            {
                if (value is not JsonObject child) continue;
                var path = pointer + "/" + MasterDataValidation.Escape(key);
                var target = ResolveLocalSchema(child, root);
                var type = JsonValueReader.String(target["type"]) ?? (target["enum"] is JsonArray ? "string"
                    : target["const"]?.GetValueKind() == System.Text.Json.JsonValueKind.Number ? "integer" : "string");
                yield return new(path, path, JsonValueReader.String(child["title"]) ?? Labels.GetValueOrDefault(key) ?? key,
                    type, required.Contains(key), JsonValueReader.String(child["description"]) ?? "", null, source,
                    target["enum"]?.DeepClone() as JsonArray,
                    FishingReferenceKind(path) ?? (JsonValueReader.String(target["pattern"]) switch
                    {
                        var pattern when pattern?.StartsWith("^item:", StringComparison.Ordinal) == true => "item",
                        var pattern when pattern?.StartsWith("^skill:", StringComparison.Ordinal) == true => "skill",
                        _ => key switch { "facilityId" => "mob", "classId" => "class", "completedGuideIds" => "guide", _ => null }
                    }));
                foreach (var nested in SchemaFields(target, source, path, root)) yield return nested;
            }
        if (resolved["items"] is JsonObject item)
            foreach (var field in SchemaFields(item, source, pointer + "/*", root)) yield return field;
        if (resolved["additionalProperties"] is JsonObject dictionary)
            foreach (var field in SchemaFields(dictionary, source, pointer + "/*", root)) yield return field;
    }

    private static JsonObject ResolveLocalSchema(JsonObject definition, JsonNode root)
    {
        if (JsonValueReader.String(definition["$ref"]) is not { } reference || !reference.StartsWith("#/$defs/", StringComparison.Ordinal)) return definition;
        var key = reference[8..].Replace("~1", "/", StringComparison.Ordinal).Replace("~0", "~", StringComparison.Ordinal);
        return root["$defs"]?[key] as JsonObject ?? definition;
    }

    public static IEnumerable<MasterDataField> ParseFields(string raw, string source, string category)
    {
        string[]? header = null;
        string scope = "";
        var arrayPaths = new HashSet<string>(StringComparer.Ordinal);
        var recordTypes = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        var snippetTypes = ReadSnippetTypes(raw);
        foreach (var line in raw.Split('\n'))
        {
            if (line.StartsWith('#'))
            {
                var heading = line.TrimStart('#', ' ').Trim();
                var quoted = Regex.Match(heading, @"`([a-zA-Z][a-zA-Z0-9_.\[\]]*)`");
                var first = Regex.Match(heading, @"^([a-zA-Z][a-zA-Z0-9_.\[\]]*)").Value;
                scope = quoted.Success ? quoted.Groups[1].Value : first;
                if (recordTypes.TryGetValue(scope, out var recordPath)) scope = recordPath;
                if (arrayPaths.Contains(scope) && !scope.EndsWith("[]", StringComparison.Ordinal)) scope += "[]";
                if (heading.Contains("params", StringComparison.Ordinal) && !scope.StartsWith("params", StringComparison.Ordinal)) scope = "params";
                if (scope.Length > 0 && !quoted.Success && !arrayPaths.Contains(scope.Replace("[]", "", StringComparison.Ordinal))
                    && !recordTypes.ContainsKey(first) && !scope.Contains('.') && !scope.EndsWith("[]", StringComparison.Ordinal)
                    && scope is not "params" and not "rewards" and not "challenge") scope = "";
                if (category.Equals("51.features.quest", MasterDataPaths.Comparison) && heading == "item") scope = "@quest-items";
                if (category.StartsWith("40.features.mob/npc", MasterDataPaths.Comparison) && heading == "Action") scope = "npc.interaction.actions[]";
                header = null;
                continue;
            }
            if (!line.TrimStart().StartsWith('|')) { header = null; continue; }
            var cells = Regex.Split(line.Trim().Trim('|'), @"(?<!\\)\|").Select(cell => cell.Trim()).ToArray();
            if (cells.Any(cell => cell is "キー" or "項目" or "Key" or "Field"))
            {
                header = cells.Select(cell => cell switch
                {
                    "項目" or "Key" or "Field" => "キー", "Type" => "型", "Required" => "必須",
                    "Description" or "制約・説明" or "既定値・制約" => "説明", "既定値" or "Default" => "デフォルト", _ => cell
                }).ToArray();
                continue;
            }
            if (header is null || cells.Length != header.Length || cells.All(cell => Regex.IsMatch(cell, "^[: -]+$"))) continue;
            string Cell(string title) { var index = Array.IndexOf(header, title); return index < 0 ? "" : cells[index]; }
            var documentedKey = Cell("キー").Replace("`", "", StringComparison.Ordinal).Trim();
            if (documentedKey.Length == 0 || documentedKey.Contains(' ')) continue;
            foreach (var key in ExpandGroupedKeys(documentedKey))
            {
                var type = Cell("型").Replace("\\", "", StringComparison.Ordinal);
                var isArray = key.EndsWith("[]", StringComparison.Ordinal) || type.EndsWith("[]", StringComparison.Ordinal)
                    || type.StartsWith("List", StringComparison.OrdinalIgnoreCase) || type == "array";
                if (isArray) arrayPaths.Add(key.Replace("[]", "", StringComparison.Ordinal));
                var recordType = Regex.Match(type, @"^List<([A-Z][A-Za-z]+)>$");
                if (recordType.Success) recordTypes[recordType.Groups[1].Value] = key.TrimEnd('[', ']') + "[]";
                var scopes = scope == "@quest-items" ? new[] { "acceptRequirements.items[]", "rewards.items[]" } : new[] { scope };
                foreach (var prefix in scopes)
                {
                    var scopedKey = prefix.Length > 0 && !key.StartsWith(prefix, StringComparison.Ordinal) ? prefix + "." + key : key;
                    if (type.Length == 0) type = snippetTypes.GetValueOrDefault(scopedKey.TrimEnd('[', ']')) ?? snippetTypes.GetValueOrDefault(scopedKey) ?? "Any";
                    var segments = scopedKey.Replace("[]", ".*", StringComparison.Ordinal).Split('.', StringSplitOptions.RemoveEmptyEntries).ToList();
                    // Item subtype sections are maps in actual YAML; historical tables use equipment[].
                    if (category.StartsWith("10.features.item/", MasterDataPaths.Comparison) && segments.Count > 1
                        && segments[1] == "*" && segments[0] is "equipment" or "consumable" or "bundle" or "rune" or "orb" or "sigil" or "currency")
                        segments.RemoveAt(1);
                    segments = segments.Select(segment => segment.StartsWith('<') || segment.StartsWith('{') ? "*" : segment).ToList();
                    if (segments.Count > 1 && segments[^1] == "*" && (isArray || type == "Any"))
                        segments.RemoveAt(segments.Count - 1);
                    var pointer = "/" + string.Join('/', segments.Select(segment => segment.Replace("~", "~0", StringComparison.Ordinal).Replace("/", "~1", StringComparison.Ordinal)));
                    var leaf = segments.LastOrDefault(segment => segment != "*") ?? key;
                    var description = Cell("説明").Replace("\\|", "|", StringComparison.Ordinal);
                    var label = Labels.GetValueOrDefault(leaf) ?? leaf;
                    var reference = FishingReferenceKind(pointer) ?? DungeonReferenceKind(category, pointer) ?? leaf switch { "itemId" or "allowedSigilIds" => "item", "classId" or "class" => "class", "skillId" or "requiredSkillId" or "sourceSkillId" or "targetSkillIds" => "skill", "buffId" => "buff", "enchantMasterId" => "enchant", "status" => "status", "tag" or "tags" or "requiredTags" => "tag", _ => null };
                    var enumValues = scopedKey switch
                    {
                        "resourceType" when category.Equals(SkillCategory, MasterDataPaths.Comparison)
                            => new JsonArray(JsonValue.Create("MANA"), JsonValue.Create("ENERGY"), JsonValue.Create("GUARD")),
                        "sigil.targetScope"
                            => new JsonArray(JsonValue.Create("ALL"), JsonValue.Create("TAG"), JsonValue.Create("SKILL")),
                        "orb.effect.rankBasis" => new JsonArray(JsonValue.Create("CURRENT"), JsonValue.Create("TARGET")),
                        "orb.effect.enchantOperation" => new JsonArray(JsonValue.Create("OVERWRITE_RANDOM"),
                            JsonValue.Create("FILL_ONE_EMPTY"), JsonValue.Create("FILL_ALL_EMPTY"),
                            JsonValue.Create("REROLL_VALUE_RANDOM"), JsonValue.Create("REMOVE_RANDOM"), JsonValue.Create("LOCK_FIRST")),
                        "theme.landscape" when category.Equals("65.features.dungeon", MasterDataPaths.Comparison)
                            => new JsonArray(JsonValue.Create("INDOOR"), JsonValue.Create("PLAINS")),
                        MobSpawnTimeOfDayFieldKey when category.Equals("41.features.mob.spawner", MasterDataPaths.Comparison)
                            => new JsonArray(JsonValue.Create("DAY"), JsonValue.Create("NIGHT")),
                        _ => null
                    };
                    yield return new(pointer, scopedKey, label, type, Cell("必須") is "○" or "〇" or "必須" or "yes" or "true", description,
                        Cell("デフォルト"), source, enumValues, reference);
                }
            }
        }
    }

    private static IEnumerable<string> ExpandGroupedKeys(string key)
    {
        // Schema tables abbreviate sibling fields as entryLocation.x/y/z or entryLocation.yaw/pitch.
        var separator = key.LastIndexOf('.');
        var prefix = key[..(separator + 1)];
        var siblings = key[(separator + 1)..].Split('/');
        if (siblings.Length < 2 || siblings.Any(sibling => !Regex.IsMatch(sibling, @"^[A-Za-z_][A-Za-z0-9_]*(?:\[\])?$")))
            return [key];
        return siblings.Select(sibling => prefix + sibling);
    }

    private static string? FishingReferenceKind(string path) => path.Split('/').Last() switch
    {
        "caughtItemId" => "item", "lootTableId" => "loot_table", "worldId" => "world",
        "rulesId" => "fishing_rules", "fishId" => "fishing_fish", _ => null
    };

    private static string? DungeonReferenceKind(string category, string path) =>
        category.Equals("65.features.dungeon", MasterDataPaths.Comparison) ? path switch
        {
            "/entry/worldRef" => "world",
            "/encounter/bossMobId" or "/encounter/normalMobPool/*/mobId" or "/encounter/eliteMobPool/*/mobId" => "mob",
            "/clearRewards/lootTable" or "/treasureRewards/lootTable" => "loot_table",
            _ => null,
        } : null;

    private static Dictionary<string, string> ReadSnippetTypes(string raw)
    {
        var result = new Dictionary<string, string>(StringComparer.Ordinal);
        var fence = Regex.Match(raw, @"(?s)```yaml\s*\r?\n(.*?)```");
        if (!fence.Success) return result;
        var parsed = new MasterDataCodec().Parse("snippet.yml", fence.Groups[1].Value);
        void Walk(JsonNode? node, string path)
        {
            if (path.Length > 0)
                result[path] = node switch
                {
                    JsonObject => "Object", JsonArray => "List", null => "Any",
                    _ => node.GetValueKind() switch
                    {
                        System.Text.Json.JsonValueKind.True or System.Text.Json.JsonValueKind.False => "Boolean",
                        System.Text.Json.JsonValueKind.Number => node.ToJsonString().Contains('.') ? "Double" : "Integer",
                        _ => node.ToString().TrimEnd('?').ToLowerInvariant() switch
                        { "boolean" => "Boolean", "integer" => "Integer", "number" => "Double", _ => "String" }
                    }
                };
            if (node is JsonObject obj)
                foreach (var pair in obj) Walk(pair.Value, path.Length == 0 ? pair.Key : path + "." + pair.Key);
            else if (node is JsonArray array && array.Count > 0)
                Walk(array[0], path + "[]");
        }
        if (parsed.Content is not null) Walk(parsed.Content, "");
        return result;
    }
}
