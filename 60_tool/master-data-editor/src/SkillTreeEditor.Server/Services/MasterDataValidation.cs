using System.Text.Json;
using System.Globalization;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using Json.Schema;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

public sealed class MasterDataValidation(MasterDataPaths paths, MasterDataCodec codec, MasterDataCatalog catalog,
    ValidationService skillTreeValidation)
{
    private static readonly Lazy<HashSet<string>> SpawnGroundMaterials = new(() =>
    {
        using var stream = typeof(MasterDataValidation).Assembly.GetManifestResourceStream("MinecraftSolidBlockMaterials")
            ?? throw new InvalidOperationException("Embedded Minecraft solid block material catalog is missing.");
        var materials = JsonSerializer.Deserialize<string[]>(stream)
            ?? throw new InvalidOperationException("Embedded Minecraft solid block material catalog is empty.");
        return materials.Where(material => !material.EndsWith("_LEAVES", StringComparison.Ordinal))
            .ToHashSet(StringComparer.OrdinalIgnoreCase);
    });

    public async Task<MasterDataReport> ValidateAsync(string path, string raw, CancellationToken token)
    {
        var full = paths.Resolve(path);
        var parsed = codec.Parse(path, raw);
        var issues = parsed.Issues.ToList();
        if (issues.Count > 0) return new(false, issues);
        var content = parsed.Content;
        if (path.EndsWith(".schema.json", StringComparison.OrdinalIgnoreCase))
        {
            await ValidateSchemaAsync(path, content, new("", "", "", 0, [], [], [], [], null), issues, token);
            return new(issues.All(issue => issue.Severity != "error"), issues);
        }
        if (content is not JsonObject)
            return new(false, [new("error", "ROOT_SHAPE", "", "マスタ文書のルートはオブジェクトで記載してください。")]);
        if (path.StartsWith("35.features.skilltree/nodes/", MasterDataPaths.Comparison) && content is JsonObject node)
        {
            var report = await skillTreeValidation.ValidateNodeDocumentAsync(node, Path.GetFileName(path), token);
            issues.AddRange(report.Issues.Select(issue => new MasterDataIssue(issue.Severity, issue.Code, issue.Path ?? "", issue.Message)));
        }
        else if (path.StartsWith("35.features.skilltree/structures/", MasterDataPaths.Comparison) && content is JsonObject structure)
        {
            var report = await skillTreeValidation.ValidateStructureDocumentAsync(structure, Path.GetFileName(path), token);
            issues.AddRange(report.Issues.Select(issue => new MasterDataIssue(issue.Severity, issue.Code, issue.Path ?? "", issue.Message)));
        }
        else
        {
            var category = paths.Relative(Path.GetDirectoryName(full)!);
            var metadata = await catalog.GetAsync(category, token);
            foreach (var field in metadata.Fields)
            {
                var segments = field.Path.TrimStart('/').Split('/').Select(Unescape).ToArray();
                ValidateField(content, segments, 0, "", field, issues);
            }
            if (category.Equals(MasterDataCatalog.BuffCategory, MasterDataPaths.Comparison)
                && JsonValueReader.String(content["hudIconTexture"]) is { } texture)
            {
                var registered = metadata.Fields.FirstOrDefault(field => field.Path == MasterDataCatalog.BuffHudIconFieldPath)?.Enum;
                if (!Regex.IsMatch(texture, @"\Aastralrecord:buff_hud/[a-z0-9]+(?:_[a-z0-9]+)*\.png\z"))
                    issues.Add(new("error", "BUFF_HUD_ICON_TEXTURE", MasterDataCatalog.BuffHudIconFieldPath,
                        "Java版HUDのアイコンは astralrecord:buff_hud/<id>.png 形式で指定してください。"));
                else if (registered is not null && !registered.Any(candidate => JsonValueReader.String(candidate) == texture))
                    issues.Add(new("error", "BUFF_HUD_ICON_TEXTURE", MasterDataCatalog.BuffHudIconFieldPath,
                        "Java版HUDのアイコンは登録済みのテクスチャから選んでください。"));
            }
            if (content is JsonObject document && (category is MasterDataCatalog.EquipmentCategory or MasterDataCatalog.SkillCategory))
                await ValidateStatusRequirementsAsync(document, category, issues, token);
            await ValidateSchemaAsync(path, content, metadata, issues, token);
            if (path != "config.yml" && !ProgressionPresetValidation.IsPreset(path))
                await ValidateReferencesAsync(path, content, issues, token);
        }
        if (content is JsonObject obj)
        {
            if (path.StartsWith("40.features.mob/", MasterDataPaths.Comparison))
            {
                if (obj["defenseEligible"]?.GetValueKind() == JsonValueKind.True
                    && (Text(obj["category"]) != "ENEMY" || !path.StartsWith("40.features.mob/enemy/", MasterDataPaths.Comparison)))
                    issues.Add(new("error", "MOB_DEFENSE_CATEGORY", "/defenseEligible",
                        "防衛戦に参加できるのは enemy フォルダ内の ENEMY だけです。"));
                if (path.StartsWith("40.features.mob/boss/", MasterDataPaths.Comparison)
                    && obj["challenge"] is JsonObject bossChallenge
                    && bossChallenge.TryGetPropertyValue("recommendedPlayerLevel", out var recommendation)
                    && (!int.TryParse(recommendation?.ToJsonString(), NumberStyles.None, CultureInfo.InvariantCulture, out var level)
                        || level < 1))
                    issues.Add(new("error", "BOSS_RECOMMENDED_PLAYER_LEVEL", "/challenge/recommendedPlayerLevel",
                        "推奨プレイヤーレベルは1以上の整数を指定してください。"));
                if (obj["levels"] is JsonArray mobLevels)
                    for (var levelIndex = 0; levelIndex < mobLevels.Count; levelIndex++)
                        if (mobLevels[levelIndex] is JsonObject mobLevel && mobLevel.ContainsKey("defenseEligible"))
                            issues.Add(new("error", "MOB_DEFENSE_LEVEL_OVERRIDE", $"/levels/{levelIndex}/defenseEligible",
                                "防衛戦の参加可否は Mob 単位で指定してください。"));
            }
            if (path.StartsWith("41.features.mob.spawner/", MasterDataPaths.Comparison)
                && obj["spawnGroundMaterials"] is JsonArray groundMaterials)
            {
                for (var index = 0; index < groundMaterials.Count; index++)
                    if (!IsSpawnGroundMaterial(groundMaterials[index]))
                        issues.Add(new("error", "SPAWNER_GROUND_MATERIAL", $"/spawnGroundMaterials/{index}",
                            "地面ブロックは葉を除く固体ブロック素材名で指定してください。"));
            }
            if (path.StartsWith("65.features.dungeon/", MasterDataPaths.Comparison)
                && obj["theme"] is JsonObject dungeonTheme && dungeonTheme.ContainsKey("landscape")
                && Text(dungeonTheme["landscape"]) is not ("INDOOR" or "PLAINS"))
                issues.Add(new("error", "DUNGEON_LANDSCAPE", "/theme/landscape",
                    "地形の生成方式は INDOOR または PLAINS を指定してください。"));
            if (path.StartsWith("65.features.dungeon/", MasterDataPaths.Comparison)
                && obj["encounter"] is JsonObject dungeonEncounter
                && dungeonEncounter["ensureMobVariety"] is JsonValue variety
                && variety.TryGetValue<bool>(out var ensureVariety) && ensureVariety
                && dungeonEncounter["normalMobPool"] is JsonArray normalMobPool)
            {
                var roomAmounts = dungeonEncounter["mobsPerRoom"] as JsonObject;
                var minimum = roomAmounts?["min"] is null ? 2
                    : int.TryParse(Text(roomAmounts["min"]), out var parsedMinimum)
                        ? parsedMinimum : 0;
                var varietyCount = normalMobPool.OfType<JsonObject>()
                    .Select(entry => Text(entry["mobId"]))
                    .Where(id => !string.IsNullOrWhiteSpace(id)).Distinct(StringComparer.Ordinal).Count();
                if (minimum < varietyCount)
                    issues.Add(new("error", "DUNGEON_MOB_VARIETY", "/encounter/mobsPerRoom/min",
                        "種類保証を有効にする場合、最小出現数は候補の異なるMob ID数以上にしてください。"));
            }
            if (ProgressionPresetValidation.IsPreset(path))
                await ProgressionPresetValidation.ValidateAsync(paths, codec, path, obj, issues, token);
            if (GameFlowValidation.IsFlow(path))
                await GameFlowValidation.ValidateAsync(paths, codec, path, obj, issues, token);
            await PetMasterValidation.ValidateAsync(paths, codec, path, obj, issues, token);
            await FishingMasterValidation.ValidateAsync(paths, codec, path, obj, issues, token);
            if (path.StartsWith("10.features.item/", MasterDataPaths.Comparison))
            {
                EquipmentRandomValidation.Validate(obj, issues);
                EquipmentAppearanceValidation.Validate(obj, issues);
            }
            var id = Text(obj["id"]);
            if (id is { Length: > 0 })
            {
                var family = path.Split('/')[0];
                foreach (var other in paths.Enumerate(family).Where(MasterDataPaths.IsData))
                {
                    if (other.Equals(full, MasterDataPaths.Comparison) || other.EndsWith(".schema.json", StringComparison.OrdinalIgnoreCase)) continue;
                    var otherContent = codec.Parse(other, await File.ReadAllTextAsync(other, token)).Content;
                    if (otherContent is JsonObject otherObject && Text(otherObject["id"]) == id)
                        issues.Add(new("error", "DUPLICATE_ID", "/id", $"ID '{id}' は {paths.Relative(other)} で使用されています。"));
                }
            }
            var code = MasterDataCatalog.ItemCode(paths.Relative(Path.GetDirectoryName(full)!));
            if (code is not null)
            {
                if (id is null || !Regex.IsMatch(id, "^" + code + "[a-z][0-9]{5}$") || id.EndsWith("00000", StringComparison.Ordinal))
                    issues.Add(new("error", "ITEM_ID_FORMAT", "/id", $"ID は {code} + a～z + 00001～99999 の形式です。z はデバッグ専用です。"));
                if (obj.TryGetPropertyValue("tags", out var itemTags) && itemTags is null)
                    issues.Add(new("error", "ITEM_TAGS", "/tags", "アイテムタグは ID のリストで指定してください。"));
                var logical = Path.GetFileName(Path.GetDirectoryName(full)!).Split('.', 2)[1].ToLowerInvariant();
                if (Text(obj["category"]) != logical)
                    issues.Add(new("error", "ITEM_CATEGORY", "/category", $"category はフォルダに合わせ '{logical}' を指定してください。"));
                var version = Text(obj["schemaVersion"]);
                if (id is not null && version is not null && !Regex.IsMatch(Path.GetFileName(full), "^v" + Regex.Escape(version) + "\\." + Regex.Escape(id) + "\\.[A-Za-z0-9_-]+\\.ya?ml$"))
                    issues.Add(new("error", "ITEM_FILENAME", "/id", "ファイル名は v<schemaVersion>.<id>.<管理用slug>.yml の形式です。"));
                if (logical == "orb" && obj["orb"] is JsonObject orb && orb["effect"] is JsonObject effect
                    && effect.ContainsKey("chargeSaleValue")
                    && Text(effect["type"]) is not ("ENHANCE" or "REPAIR" or "TRANSCENDENCE"))
                    issues.Add(new("error", "ORB_GOLD_EFFECT_TYPE", "/orb/effect/chargeSaleValue",
                        "chargeSaleValue は ENHANCE / REPAIR / TRANSCENDENCE のオーブにだけ指定できます。"));
                if (logical == "orb" && obj["orb"] is JsonObject rankOrb && rankOrb["effect"] is JsonObject rankEffect
                    && rankEffect.ContainsKey("rankBasis") && Text(rankEffect["rankBasis"]) is not ("CURRENT" or "TARGET"))
                    issues.Add(new("error", "ORB_RANK_BASIS", "/orb/effect/rankBasis",
                        "rankBasis は CURRENT または TARGET を指定してください。"));
                if (logical == "orb" && obj["orb"] is JsonObject enchantOrb && enchantOrb["effect"] is JsonObject enchantEffect
                    && Text(enchantEffect["type"]) == "ENCHANT")
                {
                    var operation = Text(enchantEffect["enchantOperation"]);
                    if (operation is not ("OVERWRITE_RANDOM" or "FILL_ONE_EMPTY" or "FILL_ALL_EMPTY"
                        or "REROLL_VALUE_RANDOM" or "REMOVE_RANDOM" or "LOCK_FIRST"))
                        issues.Add(new("error", "ORB_ENCHANT_OPERATION", "/orb/effect/enchantOperation",
                            "エンチャント操作は定義済みの6種類から指定してください。"));
                    if (operation is "OVERWRITE_RANDOM" or "FILL_ONE_EMPTY" or "FILL_ALL_EMPTY" or "REROLL_VALUE_RANDOM")
                    {
                        var master = Text(enchantEffect["enchantMasterId"]);
                        if (master is null || !Regex.IsMatch(master, "^enchant:[A-Za-z0-9_-]+$"))
                            issues.Add(new("error", "ORB_ENCHANT_MASTER", "/orb/effect/enchantMasterId",
                                "付与・上書き・数値再抽選には enchant:<id> 形式の候補マスタ参照が必要です。"));
                    }
                }
            }
        }
        if (path.StartsWith("30.features.skill/", MasterDataPaths.Comparison) && content is JsonObject skill && skill.ContainsKey("params"))
            issues.Add(new("warning", "IMPLEMENTATION_PARAMS_UNVERIFIED", "/params", "実装固有の params の意味・動作は Plugin の implementationId に対応する処理で確認してください。"));
        return new(issues.All(issue => issue.Severity != "error"), issues.Distinct().ToArray());
    }

    private static bool IsSpawnGroundMaterial(JsonNode? node)
    {
        if (JsonValueReader.String(node)?.Trim() is not { Length: > 0 } name) return false;
        // Keep Paper's minecraft namespace and the plugin's legacy chain alias valid.
        if (name.Equals("CHAIN", StringComparison.OrdinalIgnoreCase)) name = "IRON_CHAIN";
        if (name.StartsWith("minecraft:", StringComparison.OrdinalIgnoreCase)) name = name["minecraft:".Length..];
        return SpawnGroundMaterials.Value.Contains(name);
    }

    /// <summary>必要能力値の形状、基本能力値の種別、下限値と重複を検証します。</summary>
    private async Task ValidateStatusRequirementsAsync(JsonObject document, string category,
        List<MasterDataIssue> issues, CancellationToken token)
    {
        var equipment = category == MasterDataCatalog.EquipmentCategory;
        var owner = equipment ? document["equipment"] as JsonObject : document;
        if (owner is null || !owner.TryGetPropertyValue(MasterDataCatalog.RequiredStatusesField, out var raw)) return;
        var pointer = equipment ? "/equipment/requiredStatuses" : "/requiredStatuses";
        if (!equipment && document["passive"] is JsonObject)
            issues.Add(new("error", "STATUS_REQUIREMENT_PASSIVE", pointer,
                "パッシブスキルには必要能力値を指定できません。"));
        if (raw is not JsonArray requirements)
        {
            issues.Add(new("error", "STATUS_REQUIREMENT_LIST", pointer, "必要能力値は配列で指定してください。"));
            return;
        }

        if (requirements.Count == 0) return;
        var primary = (await catalog.ReadPrimaryStatusIdsAsync(token)).ToHashSet(StringComparer.Ordinal);
        var seen = new HashSet<string>(StringComparer.Ordinal);
        for (var index = 0; index < requirements.Count; index++)
        {
            var itemPath = $"{pointer}/{index}";
            if (requirements[index] is not JsonObject requirement)
            {
                issues.Add(new("error", "STATUS_REQUIREMENT_ENTRY", itemPath, "能力値IDと下限値を持つ項目を指定してください。"));
                continue;
            }
            var status = JsonValueReader.String(requirement["status"]);
            if (status is null || !primary.Contains(status))
                issues.Add(new("error", "STATUS_REQUIREMENT_PRIMARY", itemPath + "/status",
                    "共有ステータスの基本能力値（PRIMARY）を指定してください。"));
            else if (!seen.Add(status))
                issues.Add(new("error", "STATUS_REQUIREMENT_DUPLICATE", itemPath + "/status", "同じ基本能力値が重複しています。"));

            var value = requirement["value"];
            if (value is null || value.GetValueKind() != JsonValueKind.Number
                || !double.TryParse(value.ToJsonString(), NumberStyles.Float, CultureInfo.InvariantCulture, out var threshold)
                || !double.IsFinite(threshold) || threshold <= 0)
                issues.Add(new("error", "STATUS_REQUIREMENT_MINIMUM", itemPath + "/value", "下限値は有限の正数で指定してください。"));
        }
    }

    private async Task ValidateReferencesAsync(string path, JsonNode? content, List<MasterDataIssue> issues, CancellationToken token)
    {
        var references = ReferenceValues(content).ToArray();
        if (references.Length == 0) return;
        var isGameFlow = GameFlowValidation.IsFlow(path);
        var prefixKinds = await MasterReferencePrefixes.ReadAsync(paths, codec, token, includeGameFlowReferences: isGameFlow);
        if (prefixKinds is null) return;
        if (isGameFlow) prefixKinds.TryAdd("item", "item");
        var wantedKinds = references.Select(reference => reference.Value.Split(':', 2)[0])
            .Where(prefixKinds.ContainsKey).Select(prefix => prefixKinds[prefix]).ToHashSet(StringComparer.Ordinal);
        var identifiers = new HashSet<string>(StringComparer.Ordinal);
        if (isGameFlow) identifiers.UnionWith(PluginBuiltinReferences.All.Select(reference => reference.Ref));
        foreach (var file in paths.Enumerate().Where(MasterDataPaths.IsData))
        {
            var kind = MasterDataService.Kind(paths.Relative(file));
            if (!wantedKinds.Contains(kind) || file.EndsWith(".schema.json", StringComparison.OrdinalIgnoreCase)) continue;
            var parsed = codec.Parse(file, await File.ReadAllTextAsync(file, token));
            if (parsed.Content is JsonObject obj && Text(obj["id"]) is { } id) identifiers.Add(kind + ":" + id);
        }
        foreach (var reference in references)
        {
            var parts = reference.Value.Split(':', 2);
            if (parts.Length != 2) continue;
            if (prefixKinds.TryGetValue(parts[0], out var kind))
            {
                if (!identifiers.Contains(kind + ":" + parts[1]))
                    issues.Add(new("error", "REFERENCE_NOT_FOUND", reference.Pointer, $"参照 '{reference.Value}' に対応するマスタがありません。"));
            }
            else if (reference.IsRefKey)
                issues.Add(new("warning", "REFERENCE_PREFIX_UNVERIFIED", reference.Pointer, $"参照接頭辞 '{parts[0]}' は config.yml の referenceResolver で確認できません。"));
        }
    }

    private static IEnumerable<(string Pointer, string Value, bool IsRefKey)> ReferenceValues(JsonNode? node, string pointer = "", string key = "")
    {
        if (node is JsonObject obj)
            foreach (var pair in obj)
                foreach (var child in ReferenceValues(pair.Value, pointer + "/" + Escape(pair.Key), pair.Key)) yield return child;
        else if (node is JsonArray array)
            for (var index = 0; index < array.Count; index++)
                foreach (var child in ReferenceValues(array[index], pointer + "/" + index, key)) yield return child;
        else if (node?.GetValueKind() == JsonValueKind.String && Text(node) is { } value
                 && value.Contains(':') && (key == "ref" || key.EndsWith("Id", StringComparison.Ordinal)
                     || key.EndsWith("Ref", StringComparison.Ordinal) || key is "usableSkills" or "allowedSigilIds" or "targetSkillIds"))
            yield return (pointer, value, key == "ref");
    }

    private async Task ValidateSchemaAsync(string path, JsonNode? content, MasterDataCategory category,
        List<MasterDataIssue> issues, CancellationToken token)
    {
        try
        {
            JsonNode? schemaNode = null;
            if (path.EndsWith(".schema.json", StringComparison.OrdinalIgnoreCase)) schemaNode = content;
            else if (ProgressionPresetValidation.IsPreset(path))
            {
                schemaNode = category.JsonSchemas.SingleOrDefault(schema =>
                    schema.Path == ProgressionPresetValidation.SchemaPath)?.Schema;
                if (schemaNode is null)
                {
                    issues.Add(new("error", "SCHEMA_NOT_FOUND", "/$schema", "進行プリセットの定義スキーマがありません。"));
                    return;
                }
            }
            else if (content is JsonObject obj && obj["$schema"] is JsonValue reference && reference.GetValueKind() == JsonValueKind.String)
            {
                var value = reference.GetValue<string>();
                if (Uri.TryCreate(value, UriKind.Absolute, out _))
                    issues.Add(new("warning", "REMOTE_SCHEMA", "/$schema", "外部 JSON Schema は取得しません。ローカル定義書を確認してください。"));
                else
                {
                    var relative = paths.Relative(Path.GetFullPath(Path.Combine(Path.GetDirectoryName(paths.Resolve(path))!, value)));
                    var fullSchema = paths.Resolve(relative);
                    schemaNode = JsonNode.Parse(await File.ReadAllTextAsync(fullSchema, token));
                }
            }
            else if (category.JsonSchemas.Count == 1) schemaNode = category.JsonSchemas[0].Schema;
            if (schemaNode is null) return;
            using var schemaDocument = JsonDocument.Parse(schemaNode.ToJsonString());
            var schema = JsonSchema.Build(schemaDocument.RootElement, new BuildOptions { SchemaRegistry = new SchemaRegistry() });
            if (path.EndsWith(".schema.json", StringComparison.OrdinalIgnoreCase)) return;
            using var instance = JsonDocument.Parse(content?.ToJsonString() ?? "null");
            var evaluated = schema.Evaluate(instance.RootElement, new EvaluationOptions { OutputFormat = OutputFormat.List });
            if (!evaluated.IsValid)
                foreach (var result in evaluated.Details ?? [])
                    foreach (var error in result.Errors ?? [])
                        issues.Add(new("error", "JSON_SCHEMA", result.InstanceLocation.ToString(), error.Value));
        }
        catch (Exception exception) when (exception is JsonException or JsonSchemaException or IOException or ArgumentException or InvalidOperationException or UnauthorizedAccessException)
        {
            issues.Add(new("error", "SCHEMA_INVALID", "/$schema", exception.Message));
        }
    }

    private static void ValidateField(JsonNode? current, string[] segments, int index, string pointer,
        MasterDataField field, List<MasterDataIssue> issues)
    {
        if (index == segments.Length)
        {
            if (field.Path == "/tags/*" && field.Enum is { } tags
                && !tags.Any(tag => JsonNode.DeepEquals(tag, current)))
            {
                issues.Add(new("error", "ITEM_TAG", pointer, "アイテムに使用できる共有タグの ID を指定してください。"));
                return;
            }
            if (field.Key == MasterDataCatalog.MobSpawnTimeOfDayFieldKey && field.Enum is { } times
                && !times.Any(time => JsonNode.DeepEquals(time, current)))
            {
                issues.Add(new("error", "SPAWNER_TIME_OF_DAY", pointer, "スポーンする時間帯は DAY（昼）または NIGHT（夜）を指定してください。"));
                return;
            }
            if (current is null)
            {
                if (field.Required) issues.Add(new("error", "FIELD_REQUIRED", pointer, $"{field.Label} ({field.Key}) は null にできません。"));
                else if (field.Key == "daylightCycleEnabled")
                    issues.Add(new("error", "FIELD_TYPE", pointer, $"{field.Label} ({field.Key}) は true または false で記載してください。"));
                return;
            }
            if (!MatchesType(current, field))
                issues.Add(new("error", "FIELD_TYPE", pointer, $"{field.Label} ({field.Key}) は {field.Type} で記載してください。"));
            else if (field.Path is MasterDataCatalog.MobHeadIconFieldPath or MasterDataCatalog.MobLevelHeadIconFieldPath
                     && (JsonValueReader.String(current) is not { } model || !WorkspaceItemTextures.IsMobHeadRole(model)
                         || (field.Enum is { } roles && !roles.Any(role => JsonNode.DeepEquals(role, current)))))
                issues.Add(new("error", "MOB_HEAD_ICON_MODEL", pointer, "モブの頭アイコンは登録済みのモデルから選んでください。"));
            return;
        }
        var segment = segments[index];
        if (segment == "*")
        {
            if (current is JsonArray array)
                for (var child = 0; child < array.Count; child++) ValidateField(array[child], segments, index + 1, pointer + "/" + child, field, issues);
            else if (current is JsonObject map)
                foreach (var pair in map) ValidateField(pair.Value, segments, index + 1, pointer + "/" + Escape(pair.Key), field, issues);
            return;
        }
        if (current is not JsonObject obj) return;
        if (obj.TryGetPropertyValue(segment, out var childNode))
            ValidateField(childNode, segments, index + 1, pointer + "/" + Escape(segment), field, issues);
        else if (index == segments.Length - 1 && field.Required)
            issues.Add(new("error", "FIELD_REQUIRED", pointer + "/" + Escape(segment), $"{field.Label} ({field.Key}) は必須です。"));
    }

    private static bool MatchesType(JsonNode node, MasterDataField field)
    {
        var type = field.Type;
        var description = field.Description;
        var alternatives = type.Split('/');
        return alternatives.Any(part => part.Trim().ToLowerInvariant() switch
        {
            "string" => node.GetValueKind() == JsonValueKind.String
                || (description.Contains("固定値", StringComparison.Ordinal) || field.Key.EndsWith("amount", StringComparison.Ordinal)) && node.GetValueKind() == JsonValueKind.Number
                || node is JsonObject reference && reference.Count == 1 && reference["ref"]?.GetValueKind() == JsonValueKind.String
                    && (description.Contains("参照", StringComparison.Ordinal) || field.Key.EndsWith("Id", StringComparison.Ordinal)),
            "integer" or "int" or "long" => node.GetValueKind() == JsonValueKind.Number && decimal.TryParse(node.ToJsonString(), NumberStyles.Float, CultureInfo.InvariantCulture, out var value) && value == decimal.Truncate(value),
            "float" or "double" or "number" or "decimal" => node.GetValueKind() == JsonValueKind.Number,
            "boolean" or "bool" => node.GetValueKind() is JsonValueKind.True or JsonValueKind.False,
            "object" or "map" => node is JsonObject,
            "array" => node is JsonArray,
            "ref" => node.GetValueKind() == JsonValueKind.String || node is JsonObject obj && obj["ref"]?.GetValueKind() == JsonValueKind.String,
            var value when value.EndsWith("[]", StringComparison.Ordinal) => node is JsonArray,
            var value when value.StartsWith("list", StringComparison.Ordinal) => node is JsonArray,
            var value when value.StartsWith("map", StringComparison.Ordinal) => node is JsonObject,
            _ => true // undocumented or union/custom types stay editable
        });
    }

    public static string? Text(JsonNode? node) => node is JsonValue ? node.ToString() : null;
    public static string Escape(string key) => key.Replace("~", "~0", StringComparison.Ordinal).Replace("/", "~1", StringComparison.Ordinal);
    private static string Unescape(string key) => key.Replace("~1", "/", StringComparison.Ordinal).Replace("~0", "~", StringComparison.Ordinal);
}
