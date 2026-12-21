using System.Globalization;
using System.Text.Json;
using System.Text.Json.Nodes;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

internal static class ProgressionPresetValidation
{
    internal const string Category = "90.shared.progression_preset";
    internal const string SchemaPath = Category + "/schemas/progression-preset.v1.schema.json";
    private const string ItemDirectory = "10.features.item";
    private sealed record HoldingItem(string Category, int MaxStack);

    internal static bool IsPreset(string path) => path.StartsWith(Category + "/", MasterDataPaths.Comparison)
        && !path.EndsWith(".schema.json", StringComparison.OrdinalIgnoreCase);

    internal static async Task ValidateAsync(MasterDataPaths paths, MasterDataCodec codec, string path,
        JsonObject preset, List<MasterDataIssue> issues, CancellationToken token)
    {
        var id = MasterDataValidation.Text(preset["id"]);
        if (path != $"{Category}/v1.{id}.yml")
            issues.Add(new("error", "PROGRESSION_PRESET_FILENAME", "/id", "保存先はカテゴリ直下の v1.<id>.yml にしてください。"));

        var classId = MasterDataValidation.Text(preset["classId"]);
        var buildId = MasterDataValidation.Text(preset["buildId"]);
        var classes = await ReadMastersAsync(paths, codec, "20.features.class", token);
        if (!string.IsNullOrWhiteSpace(classId))
        {
            if (classId == "administrator" || !classes.Any(entry => MasterDataValidation.Text(entry.Content["id"]) == classId))
                issues.Add(new("error", "REFERENCE_NOT_FOUND", "/classId", $"クラス '{classId}' はプリセットに指定できません。"));
        }
        if (!string.IsNullOrWhiteSpace(classId) && !string.IsNullOrWhiteSpace(buildId))
        {
            var presets = await ReadMastersAsync(paths, codec, Category, token);
            foreach (var other in presets)
                if (!other.Path.Equals(path, MasterDataPaths.Comparison)
                    && MasterDataValidation.Text(other.Content["classId"]) == classId
                    && MasterDataValidation.Text(other.Content["buildId"]) == buildId)
                    issues.Add(new("error", "PROGRESSION_PRESET_DUPLICATE_BUILD", "/buildId",
                        $"クラスとビルドの組み合わせは {other.Path} で使用されています。"));
        }

        if (preset["levels"] is not JsonArray levels) return;
        var nodes = await ReadMastersAsync(paths, codec, "35.features.skilltree/nodes", token);
        var nodeIds = nodes.Select(entry => MasterDataValidation.Text(entry.Content["nodeId"])).ToHashSet(StringComparer.Ordinal);
        var equipment = await ReadReferenceIndexAsync(paths, codec, "10.features.item/20.equipment", "item:", token);
        var skills = await ReadReferenceIndexAsync(paths, codec, "30.features.skill", "skill:", token);
        var sigils = await ReadReferenceIndexAsync(paths, codec, "10.features.item/70.sigil", "item:", token);
        var hasEnchants = levels.OfType<JsonObject>()
            .SelectMany(level => (level["equipment"] as JsonArray ?? []).OfType<JsonObject>())
            .Any(assignment => assignment["enchants"] is JsonArray { Count: > 0 });
        var enchantChoices = hasEnchants ? await ReadEnchantChoicesAsync(paths, codec, token) : [];
        var hasHoldings = levels.OfType<JsonObject>().Any(level =>
            level["hotbar"] is JsonArray { Count: > 0 } || level["inventory"] is JsonArray { Count: > 0 });
        var holdingItems = hasHoldings ? await ReadHoldingItemsAsync(paths, codec, token) : [];
        var hasCompletedGuides = levels.OfType<JsonObject>().Any(level => level["completedGuideIds"] is JsonArray { Count: > 0 });
        var guides = hasCompletedGuides ? await ReadReferenceIndexAsync(paths, codec, "09.features.guide", "", token) : [];
        var previous = 0;
        for (var index = 0; index < levels.Count; index++)
        {
            if (levels[index] is not JsonObject snapshot) continue;
            var pointer = $"/levels/{index}";
            var level = ReadInteger(snapshot["level"]);
            if (level > 0)
            {
                if (index == 0 && level != 1 || index > 0 && level <= previous)
                    issues.Add(new("error", "PROGRESSION_PRESET_LEVEL_ORDER", pointer + "/level",
                        "最初のレベルは1にし、以降は重複せず昇順にしてください。"));
                previous = level;
            }
            if (snapshot["nodes"] is JsonArray selectedNodes)
                for (var nodeIndex = 0; nodeIndex < selectedNodes.Count; nodeIndex++)
                {
                    var nodeId = ReadInteger(selectedNodes[nodeIndex]);
                    if (nodeId > 0 && !nodeIds.Contains(nodeId.ToString(CultureInfo.InvariantCulture)))
                        issues.Add(new("error", "REFERENCE_NOT_FOUND", $"{pointer}/nodes/{nodeIndex}", $"ノード '{nodeId}' がありません。"));
                }

            if (snapshot["hotbar"] is JsonArray hotbar)
                ValidateHoldings(hotbar, true, holdingItems, pointer + "/hotbar", issues);
            if (snapshot["inventory"] is JsonArray inventory)
                ValidateHoldings(inventory, false, holdingItems, pointer + "/inventory", issues);
            if (snapshot["completedGuideIds"] is JsonArray completedGuides)
                for (var guideIndex = 0; guideIndex < completedGuides.Count; guideIndex++)
                    if (JsonValueReader.String(completedGuides[guideIndex]) is { } guideId && !guides.ContainsKey(guideId))
                        issues.Add(new("error", "REFERENCE_NOT_FOUND", $"{pointer}/completedGuideIds/{guideIndex}",
                            $"ガイド '{guideId}' がありません。"));

            var permitted = new HashSet<string>(StringComparer.Ordinal);
            var selectedClass = classes.FirstOrDefault(entry => MasterDataValidation.Text(entry.Content["id"]) == classId).Content;
            AddSkills(permitted, selectedClass?["usableSkills"]);
            var learned = (snapshot["nodes"] as JsonArray ?? []).Select(value => ReadInteger(value)).ToHashSet();
            foreach (var node in nodes.Where(entry => learned.Contains(ParseInteger(MasterDataValidation.Text(entry.Content["nodeId"]) ?? "", -1))))
                foreach (var effect in (node.Content["effects"] as JsonArray ?? []).OfType<JsonObject>())
                    if (MasterDataValidation.Text(effect["type"]) == "skill" && SkillReference(effect["skillId"]) is { } nodeSkill)
                        permitted.Add(nodeSkill);
            foreach (var book in (snapshot["equipment"] as JsonArray ?? []).OfType<JsonObject>()
                         .Where(row => MasterDataValidation.Text(row["slot"]) == "SKILLBOOK"))
                if (MasterDataValidation.Text(book["item"]) is { } bookReference
                    && equipment.TryGetValue(bookReference, out var bookItem)
                    && bookItem["equipment"] is JsonObject bookDefinition
                    && MasterDataValidation.Text(bookDefinition["slot"]) == "SKILLBOOK")
                    AddSkills(permitted, bookDefinition["usableSkills"]);

            var explicitSkills = snapshot.ContainsKey("learnedSkills");
            var learnedReferences = new HashSet<string>(StringComparer.Ordinal);
            foreach (var key in new[] { "equipment", "learnedSkills", "skills", "passives" })
            {
                if (snapshot[key] is not JsonArray assignments) continue;
                var slots = new HashSet<string>(StringComparer.Ordinal);
                var learning = key == "learnedSkills";
                var skillIds = learning ? learnedReferences : new HashSet<string>(StringComparer.Ordinal);
                for (var slotIndex = 0; slotIndex < assignments.Count; slotIndex++)
                {
                    if (assignments[slotIndex] is not JsonObject assignment) continue;
                    var assignmentPath = $"{pointer}/{key}/{slotIndex}";
                    var slot = key == "equipment"
                        ? MasterDataValidation.Text(assignment["slot"])
                        : ReadPositiveIntegerText(assignment["slot"]);
                    if (slot is not null && !slots.Add(slot))
                        issues.Add(new("error", "PROGRESSION_PRESET_DUPLICATE_SLOT", assignmentPath + "/slot",
                            $"スロット '{slot}' が重複しています。"));
                    if (key == "equipment")
                    {
                        ValidateEquipment(assignment, equipment, enchantChoices, assignmentPath, level, classId,
                            ReadInteger(snapshot["classLevel"], 1), issues);
                        continue;
                    }
                    if (MasterDataValidation.Text(assignment["skill"]) is not { } skill) continue;
                    if (!skillIds.Add(skill))
                        issues.Add(new("error", "PROGRESSION_PRESET_DUPLICATE_SKILL", assignmentPath + "/skill",
                            $"スキル '{skill}' が重複しています。"));
                    if (!learning && !permitted.Contains(skill))
                        issues.Add(new("error", "PROGRESSION_PRESET_SKILL_PERMISSION", assignmentPath + "/skill",
                            "この段階の職業・習得ノード・スキルブックでは使用できないスキルです。"));
                    if (!learning && explicitSkills && !learnedReferences.Contains(skill))
                        issues.Add(new("error", "PROGRESSION_PRESET_SKILL_NOT_LEARNED", assignmentPath + "/skill",
                            "同じレベル段階の習得済みスキルに追加してください。"));
                    ValidateSkill(assignment, skill, skills, sigils, learning ? null : key == "passives",
                        explicitSkills && !learning, level, assignmentPath, issues);
                }
            }
        }
    }

    private static void AddSkills(HashSet<string> permitted, JsonNode? values)
    {
        foreach (var value in values as JsonArray ?? [])
            if (SkillReference(value) is { } reference) permitted.Add(reference);
    }

    private static string? SkillReference(JsonNode? value)
        => MasterDataValidation.Text(value)?.Trim() is { Length: > 0 } id
            ? id.StartsWith("skill:", StringComparison.Ordinal) ? id : "skill:" + id
            : null;

    private static void ValidateHoldings(JsonArray rows, bool hotbar, IReadOnlyDictionary<string, HoldingItem> items,
        string pointer, List<MasterDataIssue> issues)
    {
        var slots = new HashSet<int>();
        for (var index = 0; index < rows.Count; index++)
        {
            if (rows[index] is not JsonObject row) continue;
            var rowPath = $"{pointer}/{index}";
            var hasSlot = row.TryGetPropertyValue("slot", out var slotValue);
            if (hasSlot || hotbar)
            {
                var slot = ReadInteger(slotValue);
                if (slot == 0 || (hotbar && slot is not (>= 2 and <= 9)))
                    issues.Add(new("error", "PROGRESSION_PRESET_HOLDING_SLOT", rowPath + "/slot",
                        hotbar ? "ホットバー枠は2〜9の整数で指定してください。" : "バッグ枠は1以上の整数で指定してください。"));
                else if (!slots.Add(slot))
                    issues.Add(new("error", "PROGRESSION_PRESET_HOLDING_DUPLICATE_SLOT", rowPath + "/slot",
                        $"枠番号 {slot} が重複しています。"));
            }

            var amount = row.TryGetPropertyValue("amount", out var amountValue) ? ReadInteger(amountValue) : 1;
            if (amount == 0)
                issues.Add(new("error", "PROGRESSION_PRESET_HOLDING_AMOUNT", rowPath + "/amount", "個数は1以上の整数で指定してください。"));

            if (JsonValueReader.String(row["item"]) is not { } reference) continue;
            if (!items.TryGetValue(reference, out var item))
            {
                issues.Add(new("error", "REFERENCE_NOT_FOUND", rowPath + "/item", $"アイテム '{reference}' がありません。"));
                continue;
            }
            if (item.Category is "99.currency" or "80.pet" or "81.pet_egg")
            {
                issues.Add(new("error", "PROGRESSION_PRESET_HOLDING_CATEGORY", rowPath + "/item",
                    "通貨・ペット・ペットの卵は所持品に指定できません。"));
                continue;
            }

            var maxStack = item.Category == "20.equipment" ? 1 : item.MaxStack;
            if ((hotbar || hasSlot) && maxStack > 0 && amount > maxStack)
                issues.Add(new("error", "PROGRESSION_PRESET_HOLDING_STACK_LIMIT", rowPath + "/amount",
                    $"このアイテムは1枠に {maxStack} 個まで指定できます。"));
        }
    }

    private static async Task<Dictionary<string, HoldingItem>> ReadHoldingItemsAsync(MasterDataPaths paths,
        MasterDataCodec codec, CancellationToken token)
    {
        var items = new Dictionary<string, HoldingItem>(StringComparer.Ordinal);
        foreach (var entry in await ReadMastersAsync(paths, codec, ItemDirectory, token))
            if (entry.Path.Split('/') is [_, var category, _] && JsonValueReader.String(entry.Content["id"]) is { } id)
                items.TryAdd("item:" + id, new HoldingItem(category, ReadInteger(entry.Content["maxStack"])));
        return items;
    }

    private static void ValidateEquipment(JsonObject assignment, IReadOnlyDictionary<string, JsonObject> equipment,
        IReadOnlyList<ProgressionEquipmentEnchants.Effect> enchantChoices,
        string pointer, int playerLevel, string? classId, int classLevel, List<MasterDataIssue> issues)
    {
        if (MasterDataValidation.Text(assignment["item"]) is not { } reference) return;
        if (!equipment.TryGetValue(reference, out var item))
        {
            issues.Add(new("error", "REFERENCE_NOT_FOUND", pointer + "/item", $"装備 '{reference}' がありません。"));
            return;
        }
        if (item["equipment"] is not JsonObject definition
            || !ProgressionEquipmentSlots.Matches(MasterDataValidation.Text(assignment["slot"]),
                MasterDataValidation.Text(definition["slot"]), MasterDataValidation.Text(definition["tag"])))
        {
            issues.Add(new("error", "PROGRESSION_PRESET_EQUIPMENT_SLOT", pointer + "/item", "指定した装備枠に対応するアイテムを選んでください。"));
            return;
        }

        var requiredLevel = ReadInteger(definition["requiredLevel"]);
        if (playerLevel < requiredLevel)
            issues.Add(new("error", "PROGRESSION_PRESET_EQUIPMENT_LEVEL", pointer + "/item",
                $"この装備にはプレイヤーLv.{requiredLevel}が必要です。"));
        if (definition["requiredClasses"] is JsonArray { Count: > 0 } requiredClasses)
        {
            var matches = requiredClasses.OfType<JsonObject>().Where(row =>
                string.Equals(MasterDataValidation.Text(row["classId"])?.Replace("class:", "", StringComparison.Ordinal),
                    classId, StringComparison.OrdinalIgnoreCase)).ToArray();
            if (matches.Length == 0)
                issues.Add(new("error", "PROGRESSION_PRESET_EQUIPMENT_CLASS", pointer + "/item", "選択中の職業ではこの装備を使用できません。"));
            else
            {
                var requiredClassLevel = matches.Min(row => Math.Max(1, ReadInteger(row["level"], 1)));
                if (Math.Max(1, classLevel) < requiredClassLevel)
                    issues.Add(new("error", "PROGRESSION_PRESET_EQUIPMENT_CLASS_LEVEL", pointer + "/item",
                        $"この装備には職業Lv.{requiredClassLevel}が必要です。"));
            }
        }

        var enhanceLevel = ReadInteger(assignment["enhanceLevel"]);
        var maxEnhanceLevel = ReachableEnhanceLevel(definition["enhance"] as JsonObject);
        if (enhanceLevel > maxEnhanceLevel)
            issues.Add(new("error", "PROGRESSION_PRESET_ENHANCE_LEVEL", pointer + "/enhanceLevel",
                $"状態変化前の装備の強化上限は +{maxEnhanceLevel} です。"));
        ValidateEnchants(assignment["enchants"] as JsonArray, definition, enchantChoices, pointer + "/enchants", issues);
    }

    private static void ValidateEnchants(JsonArray? enchants, JsonObject definition,
        IReadOnlyList<ProgressionEquipmentEnchants.Effect> choices, string pointer, List<MasterDataIssue> issues)
    {
        if (enchants is not { Count: > 0 }) return;
        var max = ProgressionEquipmentEnchants.MaxSlots(definition);
        if (enchants.Count > max)
            issues.Add(new("error", "PROGRESSION_PRESET_ENCHANT_SLOTS", pointer,
                $"状態変化前の装備に付与できるエンチャントは {max} 件までです。"));

        var equipmentType = ProgressionEquipmentEnchants.EquipmentType(MasterDataValidation.Text(definition["slot"]));
        var effects = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        for (var index = 0; index < enchants.Count; index++)
        {
            if (enchants[index] is not JsonObject enchant
                || MasterDataValidation.Text(enchant["enchantMasterId"]) is not { } master
                || MasterDataValidation.Text(enchant["effectId"]) is not { } effect) continue;
            var path = $"{pointer}/{index}";
            if (!effects.Add(effect.Trim()))
                issues.Add(new("error", "PROGRESSION_PRESET_DUPLICATE_ENCHANT", path + "/effectId",
                    "同じ効果は同じ装備に重複して付与できません。"));

            var matches = choices.Where(choice => choice.EquipmentType == equipmentType
                && choice.MasterId.Equals(master, StringComparison.OrdinalIgnoreCase)
                && choice.EffectId.Equals(effect.Trim(), StringComparison.OrdinalIgnoreCase)).Take(2).ToArray();
            if (matches.Length != 1)
                issues.Add(new("error", "PROGRESSION_PRESET_ENCHANT_EFFECT", path + "/effectId",
                    "指定した候補マスターに、この装備区分へ付与できる効果がありません。"));
            else if (ProgressionEquipmentEnchants.Value(enchant["value"]) is not { } value
                || value < matches[0].Min || value > matches[0].Max)
                issues.Add(new("error", "PROGRESSION_PRESET_ENCHANT_VALUE", path + "/value",
                    FormattableString.Invariant($"付与値を {matches[0].Min}〜{matches[0].Max} の範囲で、小数4桁以内の文字列として指定してください。")));
        }
    }

    private static async Task<ProgressionEquipmentEnchants.Effect[]> ReadEnchantChoicesAsync(
        MasterDataPaths paths, MasterDataCodec codec, CancellationToken token)
    {
        var orbs = await ReadMastersAsync(paths, codec, "10.features.item/40.orb", token);
        var available = orbs.Select(orb => ProgressionEquipmentEnchants.OrbSource(orb.Content)?.MasterId)
            .OfType<string>().ToHashSet(StringComparer.OrdinalIgnoreCase);
        var masters = await ReadMastersAsync(paths, codec, "12.features.enchant", token);
        return masters.SelectMany(entry => ProgressionEquipmentEnchants.Read(entry.Content))
            .Where(effect => available.Contains(effect.MasterId)).ToArray();
    }

    internal static int ReachableEnhanceLevel(JsonObject? enhance)
    {
        var cap = ReadInteger(enhance?["maxLevel"]);
        var levels = (enhance?["levels"] as JsonArray ?? []).OfType<JsonObject>()
            .Select(row => ReadInteger(row["level"])).Where(level => level > 0).Distinct().Order();
        var reachable = 0;
        foreach (var level in levels)
        {
            if (level > cap || level - reachable != 1) break;
            reachable = level;
        }
        return reachable;
    }

    private static void ValidateSkill(JsonObject assignment, string reference, IReadOnlyDictionary<string, JsonObject> skills,
        IReadOnlyDictionary<string, JsonObject> sigils, bool? passive, bool bindingOnly, int level, string pointer, List<MasterDataIssue> issues)
    {
        if (!skills.TryGetValue(reference, out var skill))
        {
            issues.Add(new("error", "REFERENCE_NOT_FOUND", pointer + "/skill", $"スキル '{reference}' がありません。"));
            return;
        }
        if (passive is { } expectedPassive && (skill["passive"] is JsonObject) != expectedPassive)
            issues.Add(new("error", "PROGRESSION_PRESET_SKILL_KIND", pointer + "/skill",
                expectedPassive ? "パッシブスキルを指定してください。" : "アクティブスキルを指定してください。"));
        var bindFree = (skill["passive"] as JsonObject)?["bindRequired"]?.GetValueKind() == JsonValueKind.False;
        if (bindingOnly)
        {
            if (bindFree)
                issues.Add(new("error", "PROGRESSION_PRESET_BIND_FREE_PASSIVE", pointer + "/skill",
                    "バインド不要のパッシブは習得済みスキルに設定すると有効になります。パッシブ枠から外してください。"));
            if (assignment.ContainsKey("skillLevel") || assignment.ContainsKey("sigils"))
                issues.Add(new("error", "PROGRESSION_PRESET_SKILL_BINDING_CONFIGURATION", pointer,
                    "スキルレベルとシジルは習得済みスキルの項目で指定してください。"));
            return;
        }
        if (level > 0 && ReadInteger(skill["requiredLevel"]) > level)
            issues.Add(new("error", "PROGRESSION_PRESET_SKILL_LEVEL", pointer + "/skill", "このスキルの必要プレイヤーレベルが適用開始レベルを超えています。"));

        var skillLevel = ReadInteger(assignment["skillLevel"], 1);
        var maxSkillLevel = ReadInteger(skill["maxLevel"], 1);
        if (skillLevel > maxSkillLevel)
            issues.Add(new("error", "PROGRESSION_PRESET_SKILL_MAX_LEVEL", pointer + "/skillLevel",
                $"このスキルの最大レベルは {maxSkillLevel} です。"));
        var attachments = assignment["sigils"] as JsonArray;
        if (bindFree && (skillLevel > 1 || attachments?.Count > 0))
        {
            issues.Add(new("error", "PROGRESSION_PRESET_BIND_FREE_PASSIVE", pointer,
                "バインド不要のパッシブにはスキルレベルの変更やシジルの装着を指定できません。"));
        }
        if (attachments is { Count: > 0 })
            ValidateSigils(attachments, skill, skillLevel, sigils, pointer + "/sigils", issues);
    }

    private static void ValidateSigils(JsonArray attachments, JsonObject skill, int skillLevel,
        IReadOnlyDictionary<string, JsonObject> sigils, string pointer, List<MasterDataIssue> issues)
    {
        var maxSlots = (skill["sigilSlotsByLevel"] as JsonArray ?? []).OfType<JsonObject>()
            .Where(row => ReadInteger(row["level"], int.MaxValue) <= skillLevel)
            .Select(row => ReadInteger(row["slots"])).DefaultIfEmpty(0).Max();
        var allowedIds = (skill["allowedSigilIds"] as JsonArray ?? [])
            .Select(ReadRefId)
            .Where(id => !string.IsNullOrEmpty(id))
            .ToHashSet(StringComparer.OrdinalIgnoreCase);
        var slots = new HashSet<int>();
        var groups = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        for (var index = 0; index < attachments.Count; index++)
        {
            if (attachments[index] is not JsonObject attachment) continue;
            var attachmentPath = $"{pointer}/{index}";
            var slot = ReadInteger(attachment["slot"]);
            if (slot > maxSlots)
                issues.Add(new("error", "PROGRESSION_PRESET_SIGIL_SLOT", attachmentPath + "/slot",
                    $"スキルレベル {skillLevel} で使用できるシジル枠は {maxSlots} 個です。"));
            if (slot > 0 && !slots.Add(slot))
                issues.Add(new("error", "PROGRESSION_PRESET_DUPLICATE_SIGIL_SLOT", attachmentPath + "/slot", "同じシジル枠が重複しています。"));

            if (MasterDataValidation.Text(attachment["item"]) is not { } reference) continue;
            if (!sigils.TryGetValue(reference, out var item) || MasterDataValidation.Text(item["category"]) != "sigil"
                || MasterDataValidation.Text((item["sigil"] as JsonObject)?["equipGroupId"])?.Trim() is not { Length: > 0 } group)
            {
                issues.Add(new("error", "PROGRESSION_PRESET_SIGIL_ITEM", attachmentPath + "/item", $"シジル '{reference}' がありません。"));
                continue;
            }
            if (!IsSigilAllowedForSkill(skill, item, allowedIds))
                issues.Add(new("error", "PROGRESSION_PRESET_SIGIL_NOT_ALLOWED", attachmentPath + "/item", "このスキルに装着できるシジルを選んでください。"));
            if (!groups.Add(group))
                issues.Add(new("error", "PROGRESSION_PRESET_DUPLICATE_SIGIL_GROUP", attachmentPath + "/item",
                    $"同じシジルグループ '{group}' を複数装着できません。"));
        }
    }

    private static bool IsSigilAllowedForSkill(JsonObject skill, JsonObject item, HashSet<string> legacyAllowedIds)
    {
        if (item["sigil"] is not JsonObject sigil) return false;
        var scope = MasterDataValidation.Text(sigil["targetScope"])?.Trim().ToUpperInvariant();
        if (string.IsNullOrEmpty(scope))
        {
            var itemId = ReadRefId(item["id"]);
            return !string.IsNullOrEmpty(itemId) && legacyAllowedIds.Contains(itemId);
        }
        if (scope == "ALL") return true;
        if (scope == "TAG")
        {
            if (sigil["requiredTags"] is not JsonArray { Count: > 0 } requiredNodes) return false;
            var skillTags = (skill["tags"] as JsonArray ?? [])
                .Select(ReadRefId)
                .Where(tag => !string.IsNullOrEmpty(tag))
                .ToHashSet(StringComparer.OrdinalIgnoreCase);
            foreach (var node in requiredNodes)
            {
                var tag = ReadRefId(node);
                if (string.IsNullOrEmpty(tag) || !skillTags.Contains(tag)) return false;
            }
            return true;
        }
        if (scope == "SKILL")
        {
            var skillId = ReadRefId(skill["id"]);
            if (string.IsNullOrEmpty(skillId)) return false;
            return (sigil["targetSkillIds"] as JsonArray ?? [])
                .Select(ReadRefId)
                .Any(target => !string.IsNullOrEmpty(target) && string.Equals(target, skillId, StringComparison.OrdinalIgnoreCase));
        }
        return false;
    }

    private static string ReadRefId(JsonNode? node)
    {
        var raw = MasterDataValidation.Text(node is JsonObject obj ? obj["ref"] : node);
        var trimmed = raw?.Trim() ?? string.Empty;
        var colon = trimmed.IndexOf(':');
        return colon >= 0 ? trimmed[(colon + 1)..].Trim() : trimmed;
    }

    private static int ReadInteger(JsonNode? node, int fallback = 0)
        => node?.GetValueKind() == JsonValueKind.Number ? ParseInteger(node.ToJsonString(), fallback) : fallback;

    private static string? ReadPositiveIntegerText(JsonNode? node)
        => ReadInteger(node) is var value && value > 0 ? value.ToString(CultureInfo.InvariantCulture) : null;

    internal static bool MatchesNodeId(string text, string nodeId)
        => ParseInteger(text, -1).ToString(CultureInfo.InvariantCulture) == nodeId;

    private static int ParseInteger(string text, int fallback)
        => decimal.TryParse(text, NumberStyles.Float, CultureInfo.InvariantCulture, out var value)
            && value is >= 0 and <= int.MaxValue && value == decimal.Truncate(value)
                ? (int)value : fallback;

    private static async Task<Dictionary<string, JsonObject>> ReadReferenceIndexAsync(MasterDataPaths paths,
        MasterDataCodec codec, string category, string prefix, CancellationToken token)
    {
        var index = new Dictionary<string, JsonObject>(StringComparer.Ordinal);
        foreach (var entry in await ReadMastersAsync(paths, codec, category, token))
            if (MasterDataValidation.Text(entry.Content["id"]) is { } id)
                index.TryAdd(prefix + id, entry.Content);
        return index;
    }

    internal static async Task<IReadOnlyList<string>> FindNodeReferencesAsync(
        MasterDataPaths paths, MasterDataCodec codec, string nodeId, CancellationToken token)
    {
        var presets = await ReadMastersAsync(paths, codec, Category, token);
        return presets.Where(preset => preset.Content["levels"] is JsonArray levels
                && levels.OfType<JsonObject>().Any(snapshot => snapshot["nodes"] is JsonArray nodes
                    && nodes.Any(node => ReadPositiveIntegerText(node) == nodeId)))
            .Select(preset => preset.Path).ToArray();
    }

    private static async Task<List<(string Path, JsonObject Content)>> ReadMastersAsync(
        MasterDataPaths paths, MasterDataCodec codec, string category, CancellationToken token)
    {
        var masters = new List<(string, JsonObject)>();
        foreach (var file in paths.Enumerate(category).Where(MasterDataPaths.IsData))
        {
            if (file.EndsWith(".schema.json", StringComparison.OrdinalIgnoreCase)) continue;
            var relative = paths.Relative(file);
            if (codec.Parse(relative, await File.ReadAllTextAsync(file, token)).Content is JsonObject master)
                masters.Add((relative, master));
        }
        return masters;
    }
}
