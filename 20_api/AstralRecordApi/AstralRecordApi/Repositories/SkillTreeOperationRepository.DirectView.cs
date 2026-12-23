using System.Collections.Concurrent;
using System.Globalization;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using AstralRecordApi.Data.Entities;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

/// <summary>
/// DB に保存された公開定義（正本）とプレイヤー状態から、Web 表示用のスキルツリー・ポイント残高を直接組み立てます。
/// ゲームサーバーからの定期 view 送信に依存せず、オンライン／オフラインどちらでも最新保存内容を表示できます。
/// </summary>
public sealed partial class SkillTreeOperationRepository
{
    private const int DirectViewInitialPassivePoints = 5;
    private const int DirectViewInitialClassPoints = 4;
    private const int MaxCachedDirectViewGenerations = 8;
    internal const string DirectViewReadOnlyReason = "スキルツリーの変更はゲーム内で行ってください。";

    private static readonly ConcurrentDictionary<string, DirectViewDefinition> DirectViewCache = new(StringComparer.Ordinal);
    private static readonly Dictionary<string, long> GoldDenominations = new(StringComparer.OrdinalIgnoreCase)
    {
        ["99a00001"] = 1L, ["gold"] = 1L, ["ast_gold"] = 1L,
        ["99a00002"] = 10L, ["gold_coin"] = 10L,
        ["99a00003"] = 100L, ["gold_ingot"] = 100L,
        ["99a00004"] = 1_000L, ["gold_block"] = 1_000L,
        ["99a00005"] = 10_000L, ["gold_diamond"] = 10_000L,
        ["99a00006"] = 100_000L, ["gold_diamond_block"] = 100_000L,
        ["99a00007"] = 1_000_000L, ["yggdrasil_star_core"] = 1_000_000L,
    };

    private sealed record DirectViewResult(
        string GenerationId,
        string CurrentClassId,
        JsonElement Tree,
        JsonElement Points,
        decimal RelockGoldCost);

    private async Task<DirectViewResult?> TryBuildDirectViewAsync(
        AccountEntity account,
        AccountSkillTreeStateEntity? state,
        string? preferredGenerationId)
    {
        IReadOnlyList<UnlockedNodeSnapshot> unlockedRows = [];
        if (state is not null)
        {
            unlockedRows = await dbContext.AccountSkillTreeUnlockedNodes.AsNoTracking()
                .Where(x => x.AccountSkillTreeStateId == state.AccountSkillTreeStateId)
                .Select(x => new UnlockedNodeSnapshot(x.NodeId, x.ConsumedClassId, x.SelectedStatus))
                .ToListAsync();
            // 未移行レガシー状態（世代 ID なし・解放済みノードあり）は別世代へ当てはめて表示せず未確認扱いにする。
            if (string.IsNullOrWhiteSpace(state.DefinitionGenerationId) && unlockedRows.Count > 0) return null;
        }

        var generationId = preferredGenerationId;
        if (string.IsNullOrWhiteSpace(generationId))
        {
            generationId = await dbContext.SkillTreeDefinitionGenerations.AsNoTracking()
                .OrderByDescending(x => x.PatchVersion ?? -1L)
                .ThenByDescending(x => x.CreatedAtUtc)
                .Select(x => (string?)x.DefinitionGenerationId)
                .FirstOrDefaultAsync();
        }
        if (string.IsNullOrWhiteSpace(generationId)) return null;

        var definition = await LoadDirectViewDefinitionAsync(generationId);
        if (definition is null) return null;

        var currentClass = NormalizeClassId(account.ClassId);
        if (currentClass is null || !definition.Classes.ContainsKey(currentClass)) return null;

        var classRows = await dbContext.AccountClassProgresses.AsNoTracking()
            .Where(x => x.AccountId == account.Uuid)
            .Select(x => new { x.ClassId, x.Level })
            .ToListAsync();
        var classLevels = new Dictionary<string, int>(StringComparer.Ordinal);
        foreach (var row in classRows)
        {
            var id = NormalizeClassId(row.ClassId);
            if (id is null || !definition.Classes.ContainsKey(id)) continue;
            classLevels[id] = Math.Max(1, row.Level);
        }
        classLevels.TryAdd(currentClass, Math.Max(1, account.ClassLevel));

        var goldBalance = await ReadGoldBalanceAsync(account.Uuid);
        return definition.Evaluate(
            generationId,
            Math.Max(1, account.Level),
            Math.Max(1, Math.Max(account.Level, account.HighestLevel)),
            currentClass,
            classLevels,
            unlockedRows,
            goldBalance);
    }

    private async Task<long> ReadGoldBalanceAsync(Guid accountId)
    {
        var rows = await (
            from inventory in dbContext.Inventories.AsNoTracking()
            join entry in dbContext.InventoryEntries.AsNoTracking() on inventory.InventoryId equals entry.InventoryId
            where inventory.AccountId == accountId && !inventory.IsDeleted && inventory.IsEnabled
                && inventory.InventoryProfile == "GAME" && inventory.InventoryType == "CURRENCY"
                && !entry.IsDeleted && entry.Quantity > 0
                && entry.InstanceId == null && (entry.InstanceType == null || entry.InstanceType == "")
                && entry.ItemId != null
            select new { entry.ItemCategory, entry.ItemId, entry.Quantity }
        ).ToListAsync();

        long total = 0L;
        foreach (var row in rows)
        {
            if (!string.Equals(row.ItemCategory, "currency", StringComparison.OrdinalIgnoreCase)) continue;
            if (row.ItemId is null || !GoldDenominations.TryGetValue(row.ItemId.Trim(), out var unitValue)) continue;
            var addition = row.Quantity > long.MaxValue / unitValue ? long.MaxValue : row.Quantity * unitValue;
            total = addition > long.MaxValue - total ? long.MaxValue : total + addition;
        }
        return total;
    }

    private async Task<DirectViewDefinition?> LoadDirectViewDefinitionAsync(string generationId)
    {
        if (DirectViewCache.TryGetValue(generationId, out var cached)) return cached;
        var json = await GetDefinitionAsync(generationId);
        if (json is null) return null;
        DirectViewDefinition? parsed;
        try { parsed = DirectViewDefinition.Parse(json); }
        catch (Exception ex) when (ex is JsonException or InvalidOperationException or KeyNotFoundException or FormatException or ArgumentException or OverflowException)
        {
            parsed = null;
        }
        if (parsed is null) return null;
        if (DirectViewCache.Count >= MaxCachedDirectViewGenerations) DirectViewCache.Clear();
        DirectViewCache[generationId] = parsed;
        return parsed;
    }

    private static string? NormalizeClassId(string? value)
    {
        if (string.IsNullOrWhiteSpace(value)) return null;
        return value.Trim().ToLowerInvariant();
    }

    private sealed record UnlockedNodeSnapshot(string NodeId, string? ConsumedClassId, string? SelectedStatus);

    private enum DirectPresentation { Unlocked, Inactive, InactiveCondition, Available, Blocked, ConditionBlocked }

    private sealed record DirectClassInfo(string Id, string DisplayName, IReadOnlyList<string> Prerequisites);

    private sealed record DirectStatusOption(string Status, string Icon, string Label);

    private sealed record DirectNodeInfo(
        string NodeId,
        long SortId,
        string Name,
        string BaseIcon,
        bool IsClassPoint,
        int Cost,
        string? RequiredClassId,
        int RequiredLevel,
        double X,
        double Y,
        double Z,
        JsonElement? Tags,
        JsonElement? UnlockCondition,
        JsonElement? Effects,
        IReadOnlyList<string>? ExplicitDisplayEffects,
        IReadOnlyList<string> StatusEffectLines,
        IReadOnlyList<string> SkillEffectLines,
        JsonElement? StatusChoice,
        IReadOnlyList<DirectStatusOption> StatusOptions);

    private sealed class DirectViewDefinition
    {
        public string RootNodeId { get; }
        public long RelockGoldCost { get; }
        public IReadOnlyDictionary<string, DirectClassInfo> Classes { get; }
        private readonly Dictionary<string, DirectNodeInfo> nodes;
        private readonly List<string> nodeOrder;
        private readonly Dictionary<string, HashSet<string>> adjacent;
        private readonly List<(string Source, string Target)> rawEdges;

        private DirectViewDefinition(
            string rootNodeId,
            long relockGoldCost,
            Dictionary<string, DirectClassInfo> classes,
            Dictionary<string, DirectNodeInfo> nodes,
            List<string> nodeOrder,
            Dictionary<string, HashSet<string>> adjacent,
            List<(string Source, string Target)> rawEdges)
        {
            RootNodeId = rootNodeId;
            RelockGoldCost = relockGoldCost;
            Classes = classes;
            this.nodes = nodes;
            this.nodeOrder = nodeOrder;
            this.adjacent = adjacent;
            this.rawEdges = rawEdges;
        }

        public static DirectViewDefinition? Parse(string json)
        {
            using var document = JsonDocument.Parse(json);
            var root = document.RootElement;
            if (!root.TryGetProperty("rootNodeId", out var rootProp) || rootProp.ValueKind != JsonValueKind.String) return null;
            var rootId = rootProp.GetString();
            if (string.IsNullOrWhiteSpace(rootId)) return null;

            long relockGoldCost = 0L;
            if (root.TryGetProperty("relockGoldCost", out var goldProp) && goldProp.ValueKind == JsonValueKind.Number
                && goldProp.TryGetInt64(out var parsedGold) && parsedGold >= 0)
            {
                relockGoldCost = parsedGold;
            }

            if (!root.TryGetProperty("classes", out var classesEl) || classesEl.ValueKind != JsonValueKind.Object) return null;
            var classes = new Dictionary<string, DirectClassInfo>(StringComparer.Ordinal);
            foreach (var entry in classesEl.EnumerateObject())
            {
                var id = NormalizeClassId(entry.Name);
                if (id is null || entry.Value.ValueKind != JsonValueKind.Object) continue;
                var display = ReadClassDisplayName(entry.Value, id);
                var prereqs = new List<string>();
                if (entry.Value.TryGetProperty("unlockClassLevel", out var reqs) && reqs.ValueKind == JsonValueKind.Array)
                {
                    foreach (var req in reqs.EnumerateArray())
                    {
                        if (req.ValueKind != JsonValueKind.Object
                            || !req.TryGetProperty("classId", out var cidProp) || cidProp.ValueKind != JsonValueKind.String) continue;
                        var prereq = NormalizeClassId(cidProp.GetString());
                        if (prereq is not null) prereqs.Add(prereq);
                    }
                }
                classes[id] = new DirectClassInfo(id, display, prereqs);
            }
            if (classes.Count == 0) return null;

            if (!root.TryGetProperty("positions", out var positionsEl) || positionsEl.ValueKind != JsonValueKind.Array) return null;
            var positions = new Dictionary<string, (double X, double Y, double Z)>(StringComparer.Ordinal);
            foreach (var pos in positionsEl.EnumerateArray())
            {
                if (!pos.TryGetProperty("nodeId", out var idProp) || idProp.ValueKind != JsonValueKind.String) return null;
                if (!pos.TryGetProperty("x", out var xProp) || xProp.ValueKind != JsonValueKind.Number
                    || !pos.TryGetProperty("y", out var yProp) || yProp.ValueKind != JsonValueKind.Number
                    || !pos.TryGetProperty("z", out var zProp) || zProp.ValueKind != JsonValueKind.Number) return null;
                positions[idProp.GetString()!] = (xProp.GetDouble(), yProp.GetDouble(), zProp.GetDouble());
            }

            if (!root.TryGetProperty("nodes", out var nodesEl) || nodesEl.ValueKind != JsonValueKind.Array) return null;
            var nodes = new Dictionary<string, DirectNodeInfo>(StringComparer.Ordinal);
            var nodeOrder = new List<string>();
            foreach (var nodeEl in nodesEl.EnumerateArray())
            {
                if (!nodeEl.TryGetProperty("nodeId", out var idProp) || idProp.ValueKind != JsonValueKind.String) return null;
                var nodeId = idProp.GetString()!;
                if (!positions.TryGetValue(nodeId, out var at)) continue;

                var pointType = nodeEl.TryGetProperty("pointType", out var ptProp) ? ptProp.GetString() : null;
                if (pointType is not ("PASSIVE_POINT" or "CLASS_POINT")) return null;
                var isClassPoint = pointType == "CLASS_POINT";
                if (!nodeEl.TryGetProperty("pointCost", out var costProp) || costProp.ValueKind != JsonValueKind.Number) return null;
                var cost = costProp.GetInt32();
                if (cost < 0) return null;

                string? requiredClass = null;
                int requiredLevel = 0;
                JsonElement? unlockCondition = null;
                if (nodeEl.TryGetProperty("unlockCondition", out var condEl) && condEl.ValueKind == JsonValueKind.Object)
                {
                    unlockCondition = condEl.Clone();
                    if (condEl.TryGetProperty("classId", out var rcProp) && rcProp.ValueKind == JsonValueKind.String)
                        requiredClass = NormalizeClassId(rcProp.GetString());
                    if (condEl.TryGetProperty("playerLevel", out var rlProp) && rlProp.ValueKind == JsonValueKind.Number)
                        requiredLevel = Math.Max(0, rlProp.GetInt32());
                }

                var name = nodeEl.TryGetProperty("name", out var nameProp) && nameProp.ValueKind == JsonValueKind.String
                    && !string.IsNullOrWhiteSpace(nameProp.GetString()) ? nameProp.GetString()! : "未登録のノード";
                var baseIcon = nodeEl.TryGetProperty("icon", out var iconProp) && iconProp.ValueKind == JsonValueKind.String
                    && !string.IsNullOrWhiteSpace(iconProp.GetString()) ? iconProp.GetString()! : "PAPER";

                JsonElement? tags = nodeEl.TryGetProperty("tags", out var tagsEl) && tagsEl.ValueKind == JsonValueKind.Array
                    ? tagsEl.Clone() : null;
                JsonElement? effects = nodeEl.TryGetProperty("effects", out var effEl) && effEl.ValueKind == JsonValueKind.Array
                    ? effEl.Clone() : null;

                var explicitDisplay = ReadExplicitDisplayEffects(nodeEl);
                var (statusEffectLines, skillEffectLines) = ReadComputedEffectLines(nodeEl);

                JsonElement? statusChoice = null;
                var statusOptions = new List<DirectStatusOption>();
                if (nodeEl.TryGetProperty("statusChoice", out var scEl) && scEl.ValueKind == JsonValueKind.Object)
                {
                    statusChoice = scEl.Clone();
                    if (scEl.TryGetProperty("options", out var optArr) && optArr.ValueKind == JsonValueKind.Array)
                    {
                        foreach (var opt in optArr.EnumerateArray())
                        {
                            if (opt.ValueKind != JsonValueKind.Object) continue;
                            var statusId = opt.TryGetProperty("status", out var sProp) && sProp.ValueKind == JsonValueKind.String
                                ? sProp.GetString() : null;
                            var optIcon = opt.TryGetProperty("icon", out var oiProp) && oiProp.ValueKind == JsonValueKind.String
                                && !string.IsNullOrWhiteSpace(oiProp.GetString()) ? oiProp.GetString()! : "PAPER";
                            var optLabel = opt.TryGetProperty("label", out var olProp) && olProp.ValueKind == JsonValueKind.String
                                && !string.IsNullOrWhiteSpace(olProp.GetString()) ? olProp.GetString()! : statusId ?? string.Empty;
                            if (!string.IsNullOrWhiteSpace(statusId))
                                statusOptions.Add(new DirectStatusOption(statusId, optIcon, optLabel));
                        }
                    }
                }

                _ = long.TryParse(nodeId, NumberStyles.None, CultureInfo.InvariantCulture, out var sortId);
                var info = new DirectNodeInfo(
                    nodeId, sortId, name, baseIcon, isClassPoint, cost, requiredClass, requiredLevel,
                    at.X, at.Y, at.Z, tags, unlockCondition, effects, explicitDisplay, statusEffectLines, skillEffectLines,
                    statusChoice, statusOptions);
                if (!nodes.TryAdd(nodeId, info)) return null;
                nodeOrder.Add(nodeId);
            }
            if (!nodes.ContainsKey(rootId)) return null;

            var adjacent = nodes.Keys.ToDictionary(id => id, _ => new HashSet<string>(StringComparer.Ordinal), StringComparer.Ordinal);
            var rawEdges = new List<(string Source, string Target)>();
            if (root.TryGetProperty("edges", out var edgesEl) && edgesEl.ValueKind == JsonValueKind.Array)
            {
                foreach (var edgeEl in edgesEl.EnumerateArray())
                {
                    if (edgeEl.ValueKind != JsonValueKind.String) continue;
                    var parts = (edgeEl.GetString() ?? string.Empty).Split("->", 2);
                    if (parts.Length != 2 || parts[0] == parts[1] || !nodes.ContainsKey(parts[0]) || !nodes.ContainsKey(parts[1])) continue;
                    adjacent[parts[0]].Add(parts[1]);
                    adjacent[parts[1]].Add(parts[0]);
                    rawEdges.Add((parts[0], parts[1]));
                }
            }

            return new DirectViewDefinition(rootId, relockGoldCost, classes, nodes, nodeOrder, adjacent, rawEdges);
        }

        public DirectViewResult? Evaluate(
            string generationId,
            int level,
            int highestLevel,
            string currentClass,
            IReadOnlyDictionary<string, int> classLevels,
            IReadOnlyList<UnlockedNodeSnapshot> unlockedRows,
            long goldBalance)
        {
            var classScope = CollectClassScope(currentClass);
            var unlockedById = new Dictionary<string, UnlockedNodeSnapshot>(StringComparer.Ordinal);
            var unlocked = new HashSet<string>(StringComparer.Ordinal);
            var spentPassive = new List<DirectNodeInfo>();
            var spentByClass = new Dictionary<string, List<DirectNodeInfo>>(StringComparer.Ordinal);
            var spentCpCount = new Dictionary<string, int>(StringComparer.Ordinal);
            int spentPpCount = 0;

            foreach (var row in unlockedRows)
            {
                // Minestom の SkillTreeViewEvaluation#assess と同様に、未知ノード・重複・不正な消費元は未検証扱いとする。
                if (!nodes.TryGetValue(row.NodeId, out var node) || !unlocked.Add(row.NodeId)) return null;
                unlockedById[row.NodeId] = row;
                var consumed = NormalizeClassId(row.ConsumedClassId);
                if (!node.IsClassPoint)
                {
                    if (consumed is not null) return null;
                    spentPassive.Add(node);
                    spentPpCount += node.Cost;
                }
                else if (node.Cost > 0)
                {
                    var source = consumed ?? node.RequiredClassId;
                    if (source is null || !classLevels.ContainsKey(source)
                        || (node.RequiredClassId is not null && source != node.RequiredClassId))
                        return null;
                    if (!spentByClass.TryGetValue(source, out var list)) spentByClass[source] = list = [];
                    list.Add(node);
                    spentCpCount[source] = spentCpCount.GetValueOrDefault(source) + node.Cost;
                }
            }

            if (unlocked.Count > 0 && (!unlocked.Contains(RootNodeId) || !IsConnected(RootNodeId, unlocked)))
                return null;

            var active = new HashSet<string>(unlocked, StringComparer.Ordinal);
            long earnedPp = TotalPoints(Math.Max(level, highestLevel), 1, DirectViewInitialPassivePoints);
            long availablePp = RemainingPoints(spentPassive, earnedPp, active);

            var availableCpByClass = new Dictionary<string, long>(StringComparer.Ordinal);
            foreach (var (cid, classLevel) in classLevels)
            {
                long earnedCp = TotalPoints(classLevel, cid == "adventurer" ? 2 : 1, DirectViewInitialClassPoints);
                var spent = spentByClass.TryGetValue(cid, out var list) ? list : [];
                availableCpByClass[cid] = RemainingPoints(spent, earnedCp, active);
            }

            active.RemoveWhere(id => !Meets(nodes[id], level, classScope));

            var presentations = new Dictionary<string, DirectPresentation>(StringComparer.Ordinal);
            foreach (var id in nodeOrder)
            {
                var node = nodes[id];
                var conditions = Meets(node, level, classScope);
                if (!conditions && node.IsClassPoint) continue;
                if (unlocked.Contains(id))
                {
                    presentations[id] = !conditions ? DirectPresentation.InactiveCondition
                        : active.Contains(id) ? DirectPresentation.Unlocked
                        : DirectPresentation.Inactive;
                    continue;
                }
                if (!conditions)
                {
                    presentations[id] = DirectPresentation.ConditionBlocked;
                    continue;
                }
                var connected = unlocked.Count == 0
                    ? id == RootNodeId
                    : adjacent[id].Any(active.Contains);
                bool affordable;
                if (!node.IsClassPoint) affordable = availablePp >= node.Cost;
                else if (node.RequiredClassId is not null) affordable = availableCpByClass.GetValueOrDefault(node.RequiredClassId) >= node.Cost;
                else affordable = node.Cost == 0 || availableCpByClass.Values.Any(left => left >= node.Cost);
                presentations[id] = connected && affordable ? DirectPresentation.Available : DirectPresentation.Blocked;
            }

            var sortedCp = availableCpByClass.OrderBy(x => x.Key, StringComparer.Ordinal).ToList();

            var pointsObj = new JsonObject
            {
                ["pp"] = availablePp,
                ["earnedPp"] = earnedPp,
                ["spentPp"] = spentPpCount,
                ["gold"] = goldBalance,
            };
            var cpArray = new JsonArray();
            foreach (var (cid, left) in sortedCp)
            {
                long earnedCp = TotalPoints(classLevels.GetValueOrDefault(cid, 1), cid == "adventurer" ? 2 : 1, DirectViewInitialClassPoints);
                cpArray.Add(new JsonObject
                {
                    ["classId"] = cid,
                    ["className"] = Classes.TryGetValue(cid, out var info) ? info.DisplayName : cid,
                    ["availableCp"] = left,
                    ["earnedCp"] = earnedCp,
                    ["spentCp"] = spentCpCount.GetValueOrDefault(cid),
                });
            }
            pointsObj["classes"] = cpArray;

            var visibleNodes = new HashSet<string>(StringComparer.Ordinal);
            var treeNodes = new JsonArray();
            foreach (var id in nodeOrder)
            {
                if (!presentations.TryGetValue(id, out var presentation)) continue;
                var node = nodes[id];
                visibleNodes.Add(id);

                var isUnlocked = unlocked.Contains(id);
                var conditionMet = Meets(node, level, classScope);
                var canUnlock = presentation == DirectPresentation.Available;
                var inactive = presentation is DirectPresentation.Inactive or DirectPresentation.InactiveCondition;
                var canRelock = false;
                if (isUnlocked && presentation is DirectPresentation.Unlocked or DirectPresentation.Inactive && goldBalance >= RelockGoldCost)
                {
                    var kept = new HashSet<string>(unlocked, StringComparer.Ordinal);
                    kept.Remove(id);
                    canRelock = kept.Count == 0 || (kept.Contains(RootNodeId) && IsConnected(RootNodeId, kept));
                }

                var reqLines = new List<string>();
                if (node.RequiredLevel > 0) reqLines.Add($"必要レベル: {node.RequiredLevel}");
                if (node.RequiredClassId is not null)
                {
                    var reqClassName = Classes.TryGetValue(node.RequiredClassId, out var cInfo) ? cInfo.DisplayName : node.RequiredClassId;
                    reqLines.Add($"必要クラス: {reqClassName}");
                }

                var requiresSourceSelect = node.IsClassPoint && node.Cost > 0 && node.RequiredClassId is null;
                var icon = node.BaseIcon;
                unlockedById.TryGetValue(id, out var unlockedRow);
                string? selectedStatus = null;
                if (node.StatusChoice is not null && unlockedRow is not null && !string.IsNullOrWhiteSpace(unlockedRow.SelectedStatus))
                {
                    selectedStatus = unlockedRow.SelectedStatus;
                    var matchedOption = node.StatusOptions.FirstOrDefault(o => o.Status == selectedStatus);
                    if (matchedOption is not null) icon = matchedOption.Icon;
                }

                string? actualSource = null;
                if (unlockedRow is not null && node.IsClassPoint)
                {
                    actualSource = NormalizeClassId(unlockedRow.ConsumedClassId) ?? node.RequiredClassId;
                }

                var nodeObj = new JsonObject
                {
                    ["nodeId"] = id,
                    ["name"] = node.Name,
                    ["icon"] = icon,
                    ["pointType"] = node.IsClassPoint ? "CP" : "PP",
                    ["pointCost"] = node.Cost,
                    ["x"] = node.X,
                    ["y"] = node.Y,
                    ["z"] = node.Z,
                    ["isUnlocked"] = isUnlocked,
                    ["isEffectiveUnlocked"] = presentation == DirectPresentation.Unlocked,
                    ["isConditionMet"] = conditionMet,
                    ["stateText"] = isUnlocked
                        ? !conditionMet ? "解放済み・条件未達のため無効" : inactive ? "解放済み・ポイント不足のため無効" : "解放済み"
                        : canUnlock ? "解放可能" : !conditionMet ? "未解放・必要条件未達" : "未解放",
                    ["requirementText"] = string.Join("\n", reqLines),
                    ["canUnlock"] = canUnlock,
                    ["canRelock"] = canRelock,
                    ["requiresCpSourceSelection"] = requiresSourceSelect,
                    ["cpSourceClassId"] = node.IsClassPoint && node.RequiredClassId is not null ? node.RequiredClassId : null,
                    ["cpSourceClassName"] = node.IsClassPoint && node.RequiredClassId is not null
                        ? (Classes.TryGetValue(node.RequiredClassId, out var srcInfo) ? srcInfo.DisplayName : node.RequiredClassId)
                        : null,
                    ["costText"] = $"{(node.IsClassPoint ? "CP" : "PP")} {node.Cost}",
                };

                if (node.Tags is { } tagsEl) nodeObj["tags"] = JsonNode.Parse(tagsEl.GetRawText());
                if (node.UnlockCondition is { } condEl) nodeObj["unlockCondition"] = JsonNode.Parse(condEl.GetRawText());
                if (node.Effects is { } effEl) nodeObj["effects"] = JsonNode.Parse(effEl.GetRawText());

                var displayEffectsArr = new JsonArray();
                foreach (var line in BuildDisplayEffects(node, selectedStatus)) displayEffectsArr.Add(line);
                nodeObj["displayEffects"] = displayEffectsArr;

                if (node.StatusChoice is { } scEl)
                {
                    nodeObj["statusChoice"] = JsonNode.Parse(scEl.GetRawText());
                    nodeObj["unselectedIcon"] = node.BaseIcon;
                    if (selectedStatus is not null) nodeObj["selectedStatus"] = selectedStatus;
                }

                if (actualSource is null)
                {
                    nodeObj["consumedClassName"] = null;
                }
                else
                {
                    nodeObj["consumedClassId"] = actualSource;
                    nodeObj["consumedClassName"] = Classes.TryGetValue(actualSource, out var actInfo) ? actInfo.DisplayName : actualSource;
                }

                var cpSources = new JsonArray();
                if (node.IsClassPoint)
                {
                    foreach (var (cid, left) in sortedCp)
                    {
                        cpSources.Add(new JsonObject
                        {
                            ["classId"] = cid,
                            ["className"] = Classes.TryGetValue(cid, out var cpInfo) ? cpInfo.DisplayName : cid,
                            ["availableCp"] = left,
                        });
                    }
                }
                nodeObj["cpSources"] = cpSources;

                nodeObj["blockedReason"] = canUnlock || canRelock ? null
                    : !conditionMet ? "解放条件を満たしていません。"
                    : isUnlocked && goldBalance < RelockGoldCost ? "再ロックに必要なゴールドが不足しています。"
                    : isUnlocked ? "このノードを解除すると他のノードが分断されます。"
                    : "隣接ノードが未解放、またはポイントが不足しています。";

                treeNodes.Add(nodeObj);
            }

            var visibleEdges = new JsonArray();
            foreach (var (source, target) in rawEdges)
            {
                if (!visibleNodes.Contains(source) || !visibleNodes.Contains(target)) continue;
                visibleEdges.Add(new JsonObject
                {
                    ["sourceNodeId"] = source,
                    ["targetNodeId"] = target,
                });
            }

            var treeObj = new JsonObject
            {
                ["structureId"] = "main",
                ["name"] = "スキルツリー",
                ["rootNodeId"] = RootNodeId,
                ["nodes"] = treeNodes,
                ["edges"] = visibleEdges,
            };

            using var treeDoc = JsonDocument.Parse(treeObj.ToJsonString());
            using var pointsDoc = JsonDocument.Parse(pointsObj.ToJsonString());
            return new DirectViewResult(
                generationId,
                currentClass,
                treeDoc.RootElement.Clone(),
                pointsDoc.RootElement.Clone(),
                RelockGoldCost);
        }

        private HashSet<string> CollectClassScope(string currentClass)
        {
            var scope = new HashSet<string>(StringComparer.Ordinal);
            var pending = new Queue<string>();
            pending.Enqueue(currentClass);
            while (pending.TryDequeue(out var id))
            {
                if (!scope.Add(id)) continue;
                if (Classes.TryGetValue(id, out var info))
                {
                    foreach (var prereq in info.Prerequisites) pending.Enqueue(prereq);
                }
            }
            return scope;
        }

        private bool IsConnected(string root, HashSet<string> permitted)
        {
            var visited = new HashSet<string>(StringComparer.Ordinal);
            var pending = new Queue<string>();
            pending.Enqueue(root);
            while (pending.TryDequeue(out var id))
            {
                if (!permitted.Contains(id) || !visited.Add(id)) continue;
                foreach (var next in adjacent[id]) pending.Enqueue(next);
            }
            return visited.Count == permitted.Count;
        }

        private static bool Meets(DirectNodeInfo node, int level, HashSet<string> classScope) =>
            level >= node.RequiredLevel && (node.RequiredClassId is null || classScope.Contains(node.RequiredClassId));

        private static long TotalPoints(int level, int pointsPerLevel, int initial) =>
            Math.Min(int.MaxValue, (long)(Math.Max(1, level) - 1) * pointsPerLevel + initial);

        private static long RemainingPoints(List<DirectNodeInfo> spent, long budget, HashSet<string> active)
        {
            long sum = 0L;
            foreach (var node in spent) sum += node.Cost;
            long payable = sum;
            if (sum > budget)
            {
                var newestFirst = spent
                    .OrderByDescending(n => n.SortId)
                    .ThenByDescending(n => n.NodeId, StringComparer.Ordinal);
                foreach (var node in newestFirst)
                {
                    if (payable <= budget) break;
                    active.Remove(node.NodeId);
                    payable -= node.Cost;
                }
            }
            return Math.Max(0L, budget - sum);
        }

        private static string ReadClassDisplayName(JsonElement classObj, string fallback)
        {
            foreach (var field in new[] { "displayName", "name" })
            {
                if (classObj.TryGetProperty(field, out var prop) && prop.ValueKind == JsonValueKind.String)
                {
                    var stripped = Regex.Replace(prop.GetString()!, "[&§][0-9A-FK-ORX]", string.Empty, RegexOptions.IgnoreCase).Trim();
                    if (stripped.Length > 0) return stripped;
                }
            }
            return fallback;
        }

        private static IReadOnlyList<string>? ReadExplicitDisplayEffects(JsonElement nodeEl)
        {
            if (!nodeEl.TryGetProperty("displayEffects", out var existing) || existing.ValueKind != JsonValueKind.Array || existing.GetArrayLength() == 0)
                return null;
            var lines = new List<string>();
            foreach (var item in existing.EnumerateArray())
            {
                if (item.ValueKind == JsonValueKind.String && !string.IsNullOrWhiteSpace(item.GetString()))
                    lines.Add(item.GetString()!);
            }
            return lines.Count > 0 ? lines : null;
        }

        private static (IReadOnlyList<string> Statuses, IReadOnlyList<string> Skills) ReadComputedEffectLines(JsonElement nodeEl)
        {
            var statuses = new List<string>();
            var skills = new List<string>();
            if (!nodeEl.TryGetProperty("effects", out var effects) || effects.ValueKind != JsonValueKind.Array)
                return (statuses, skills);
            foreach (var effect in effects.EnumerateArray())
            {
                var type = effect.TryGetProperty("type", out var typeValue) ? typeValue.GetString() : null;
                var name = effect.TryGetProperty("displayName", out var nameValue) ? nameValue.GetString() ?? string.Empty : string.Empty;
                if (type == "skill") { skills.Add($"- {name}"); continue; }
                if (type != "status") continue;
                var value = effect.GetProperty("value").GetDouble();
                if (effect.TryGetProperty("modifierType", out var modifier) && modifier.GetString() == "SCALAR")
                {
                    var percent = value * 100d;
                    var text = percent == Math.Round(percent)
                        ? percent.ToString("0", CultureInfo.InvariantCulture)
                        : Math.Round((decimal)percent, 2, MidpointRounding.AwayFromZero).ToString("0.00", CultureInfo.InvariantCulture);
                    statuses.Add($"{name} {(percent > 0 ? "+" : string.Empty)}{text}%");
                    continue;
                }
                var decimals = effect.TryGetProperty("decimalPlaces", out var places) && places.ValueKind == JsonValueKind.Number
                    ? Math.Clamp(places.GetInt32(), 0, 10) : 0;
                var suffix = effect.TryGetProperty("suffix", out var suffixValue) ? suffixValue.GetString() ?? string.Empty : string.Empty;
                var rounded = Math.Round((decimal)value, decimals, MidpointRounding.AwayFromZero);
                statuses.Add($"{name} {(value > 0 ? "+" : string.Empty)}{rounded.ToString("N" + decimals, CultureInfo.InvariantCulture)}{suffix}");
            }
            return (statuses, skills);
        }

        private static IReadOnlyList<string> BuildDisplayEffects(DirectNodeInfo node, string? selectedStatus)
        {
            if (node.ExplicitDisplayEffects is not null) return node.ExplicitDisplayEffects;
            var lines = new List<string>(node.StatusEffectLines.Count + node.SkillEffectLines.Count + 1);
            lines.AddRange(node.StatusEffectLines);
            if (node.StatusOptions.Count > 0)
            {
                var selected = selectedStatus is null ? null : node.StatusOptions.FirstOrDefault(o => o.Status == selectedStatus);
                lines.Add(selected is not null
                    ? $"選択: {selected.Label}"
                    : $"解放時に1つ選ぶ: {string.Join(" / ", node.StatusOptions.Select(o => o.Label))}");
            }
            lines.AddRange(node.SkillEffectLines);
            return lines;
        }
    }
}
