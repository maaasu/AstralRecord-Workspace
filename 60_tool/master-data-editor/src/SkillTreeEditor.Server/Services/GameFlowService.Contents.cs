using System.Globalization;
using System.Text.Json.Nodes;
using SkillTreeEditor.Server.Models;
using static SkillTreeEditor.Server.Services.MasterDataValidation;

namespace SkillTreeEditor.Server.Services;

public sealed partial class GameFlowService
{
    private static IReadOnlyDictionary<string, IReadOnlyList<GameFlowContentGroup>> BuildContents(
        Dictionary<string, JsonObject> masters, Dictionary<string, string> lootNames,
        ProgressionDesignCatalog? catalog, CancellationToken token)
    {
        var contents = new Dictionary<string, IReadOnlyList<GameFlowContentGroup>>(StringComparer.Ordinal)
        {
            [PluginBuiltinReferences.LoginBonus] = PluginBuiltinReferences.LoginBonusContents,
        };
        var builtinNames = PluginBuiltinReferences.All.ToDictionary(entry => entry.Ref, entry => entry.Name, StringComparer.Ordinal);
        var shopSources = catalog?.Sources.Where(source => source.Kind == "shop").ToLookup(source => (source.Id, source.Pointer));
        string Name(string reference) => lootNames.GetValueOrDefault(reference) ?? MasterDataService.DisplayName(masters.GetValueOrDefault(reference))
            ?? builtinNames.GetValueOrDefault(reference) ?? reference[(reference.IndexOf(':') + 1)..];

        IEnumerable<GameFlowContentGroup> Table(string? reference, string title)
        {
            if (reference is null || !masters.TryGetValue(reference, out var table)) yield break;
            var rolls = Text(table["rolls"]) ?? "1";
            foreach (var row in table["pools"] as JsonArray ?? [])
                if (Reference("loot_pool", row) is { } poolRef && masters.TryGetValue(poolRef, out var pool))
                {
                    var note = $"{Name(reference)}（抽選 {rolls} 回）。各品を個別に判定し、採用上限を超えた場合は無作為に絞ります。";
                    yield return new($"{title}: {Name(poolRef)}（最大{Pick(pool)}件採用）",
                        RewardEntries(pool["contents"], includeRates: true), poolRef, note);
                }
        }

        foreach (var (reference, master) in masters)
        {
            token.ThrowIfCancellationRequested();
            switch (reference.Split(':', 2)[0])
            {
                case "mob":
                    var drops = master["drops"] as JsonObject;
                    var experience = MobDropNote(master, drops);
                    var direct = WithGold(drops, includeRates: true);
                    var mobGroups = Table(Reference("loot_table", drops?["lootTable"]), "共通ドロップ").ToList();
                    if (direct.Count > 0 || (experience is not null && mobGroups.Count == 0))
                        mobGroups.Insert(0, new("素材ドロップ（個別に抽選）", direct, Note: experience));
                    else if (experience is not null)
                        mobGroups[0] = mobGroups[0] with { Note = $"{experience}。{mobGroups[0].Note}" };
                    if (mobGroups.Count > 0) contents[reference] = mobGroups;
                    break;
                case "loot_table":
                    var tableGroups = Table(reference, "共通ドロップ").ToArray();
                    if (tableGroups.Length > 0) contents[reference] = tableGroups;
                    break;
                case "loot_pool":
                    SetGroup($"抽選（最大{Pick(master)}件採用）", RewardEntries(master["contents"], includeRates: true),
                        "各品を個別に判定し、採用上限を超えた場合は無作為に絞ります。");
                    break;
                case "item" when master["bundle"] is JsonObject bundle:
                    var groups = Table(Reference("loot_table", bundle["lootTableId"]), "開封（抽選）").ToList();
                    var guaranteed = WithGold(bundle);
                    if (guaranteed.Count > 0) groups.Insert(0, new("開封で獲得（確定）", guaranteed));
                    if (groups.Count > 0) contents[reference] = groups;
                    break;
                case "guide" when master["rewards"] is JsonObject rewards:
                    SetGroup("達成報酬", WithGold(rewards));
                    break;
                case "mail":
                    SetGroup("添付", RewardEntries(master["rewards"]));
                    break;
                case "shop":
                    var shopId = reference["shop:".Length..];
                    var entries = new List<GameFlowContentEntry>();
                    if (master["items"] is JsonArray items)
                        for (var index = 0; index < items.Count; index++)
                        {
                            if (items[index] is not JsonObject row || Reference("item", row["itemId"]) is not { } item) continue;
                            var source = shopSources?[(shopId, $"/items/{index}")].FirstOrDefault();
                            var notes = new List<string>();
                            var gold = PositiveLong(row["priceGold"]) ?? 0;
                            var recipeGold = source?.Costs.FirstOrDefault(cost => cost.Pointer == "/requiredCurrency");
                            var additionalGold = PositiveLong(recipeGold?.Value) ?? 0;
                            if (gold > 0) notes.Add($"{PluginBuiltinReferences.FormatAmount(gold)}ゴールド");
                            if (additionalGold > 0) notes.Add($"レシピ {PluginBuiltinReferences.FormatAmount(additionalGold)}ゴールド");
                            IReadOnlyList<GameFlowContentEntry> costs = source is null ? RewardEntries(row["requiredItems"])
                                : source.Ingredients.Select(cost => new GameFlowContentEntry("item:" + cost.ItemId,
                                    Amount(cost.Quantity.FirstOrDefault()?.Value))).ToArray();
                            notes.AddRange(costs.Select(cost => $"{Name(cost.Ref)} ×{cost.Amount}"));
                            entries.Add(new(item, Amount(row["amount"]), Notes: notes.Count > 0 ? notes : null));
                        }
                    SetGroup("商品", entries);
                    break;
            }

            void SetGroup(string title, IReadOnlyList<GameFlowContentEntry> entries, string? note = null)
            {
                if (entries.Count > 0) contents[reference] = [new(title, entries, Note: note)];
            }
        }
        return contents;
    }

    private static string Pick(JsonObject pool) => Text(pool["pick"]) ?? ((pool["contents"] as JsonArray)?.Count ?? 0).ToString(CultureInfo.InvariantCulture);

    private static long? PositiveLong(JsonNode? value) =>
        long.TryParse(Text(value), NumberStyles.Integer, CultureInfo.InvariantCulture, out var number) && number > 0 ? number : null;

    private static string Amount(JsonNode? value) => Text(value) is { Length: > 0 } scalar
        ? PositiveLong(value) is { } number ? PluginBuiltinReferences.FormatAmount(number) : scalar
        : "1";

    private static List<GameFlowContentEntry> WithGold(JsonObject? rewards, bool includeRates = false)
    {
        var rows = RewardEntries(rewards?["items"], includeRates);
        if (PositiveLong(rewards?["gold"]) is { } gold)
            rows.Insert(0, new(PluginBuiltinReferences.Gold, PluginBuiltinReferences.FormatAmount(gold)));
        return rows;
    }

    private static List<GameFlowContentEntry> RewardEntries(JsonNode? items, bool includeRates = false)
    {
        var entries = new List<GameFlowContentEntry>();
        foreach (var row in (items as JsonArray ?? []).OfType<JsonObject>())
        {
            if (Reference("item", row["itemId"]) is not { } item) continue;
            var notes = new List<string>();
            double? rate = null;
            if (includeRates)
            {
                if (!double.TryParse(Text(row["rate"]), NumberStyles.Float, CultureInfo.InvariantCulture, out var parsed) || !double.IsFinite(parsed))
                    continue;
                rate = parsed;
                if (row["luckAffected"] is JsonValue luck && luck.TryGetValue<bool>(out var affected) && affected)
                    notes.Add("幸運補正");
                if (row["hidden"] is JsonValue hidden && hidden.TryGetValue<bool>(out var concealed) && concealed)
                    notes.Add("図鑑に表示されない");
            }
            entries.Add(new(item, Amount(row["amount"]), rate, notes.Count > 0 ? notes : null));
        }
        return entries;
    }

    private static string? MobDropNote(JsonObject mob, JsonObject? drops)
    {
        var baseExp = Text(drops?["exp"]);
        var levels = (mob["levels"] as JsonArray ?? []).OfType<JsonObject>().ToArray();
        var experience = levels.Length == 0 ? baseExp : string.Join(" / ", levels
            .Where(profile => Text(profile["level"]) is not null)
            .Select(profile => (Level: Text(profile["level"]), Exp: profile.ContainsKey("drops")
                ? profile["drops"] is JsonObject overrides ? Text(overrides["exp"]) ?? baseExp : null
                : baseExp))
            .Where(profile => profile.Exp is not null)
            .Select(profile => $"Lv.{profile.Level} {profile.Exp}"));
        var note = string.IsNullOrEmpty(experience) ? null : "討伐経験値（基礎値）: " + experience;
        var overridesItems = levels.Any(profile => profile["drops"] is JsonObject changes
            ? changes.ContainsKey("items") || changes.ContainsKey("lootTable")
            : profile.ContainsKey("drops") && (drops?.ContainsKey("items") == true || drops?.ContainsKey("lootTable") == true));
        if (!overridesItems) return note;
        return note is null ? "レベル別のドロップ設定あり" : note + "。レベル別のドロップ設定あり";
    }
}
