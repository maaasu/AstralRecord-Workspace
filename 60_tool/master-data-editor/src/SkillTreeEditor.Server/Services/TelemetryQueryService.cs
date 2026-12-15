using System.Globalization;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Data.Sqlite;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

/// <summary>
/// ローカル SQLite キャッシュと <see cref="TelemetryMasterLookupService"/> を突合し、
/// 概要・Slay the Spire 2 スタイルバランス分析・Discord 風チャット検索・攻略履歴・プレイヤー統合タイムラインを返す。
/// </summary>
public sealed class TelemetryQueryService(
    TelemetryConfigStore config,
    TelemetryIndexService index,
    TelemetryMasterLookupService masterLookup)
{
    private static readonly Regex DiscordOperatorRegex = new(
        @"(?<key>from|to|in|world|before|after):(?:""(?<qval>[^""]+)""|(?<val>\S+))|""(?<phrase>[^""]+)""|(?<word>\S+)",
        RegexOptions.IgnoreCase | RegexOptions.Compiled);

    // =========================================================================
    // 1. Config Status
    // =========================================================================

    public async Task<TelemetryConfigResponse> GetConfigAsync(CancellationToken token)
    {
        var sources = config.GetSources();
        var countsTask = index.GetCachedCountsBySourceAsync(token);
        var candidatesTask = config.DetectCandidatesAsync(token);
        var probeTasks = sources.Select(s => config.ProbeDirectoryAsync(s.Path, token)).ToArray();

        await Task.WhenAll([countsTask, candidatesTask, .. probeTasks]);

        var counts = countsTask.Result;
        var sourceDtos = new List<TelemetrySourceStatusDto>(sources.Count);
        for (var i = 0; i < sources.Count; i++)
        {
            var s = sources[i];
            var p = probeTasks[i].Result;
            counts.TryGetValue(s.Id, out var c);
            sourceDtos.Add(new TelemetrySourceStatusDto(
                s.Id, s.Label, s.Path, p.ResolvedPath, s.Enabled,
                p.Reachable, p.Error, p.ServerId, p.ChannelName,
                p.FileCount, p.EarliestDate, p.LatestDate, p.LastWriteAtUtc,
                c.Combat, c.Chat, c.Challenge, c.Activity, c.Snapshot));
        }

        return new TelemetryConfigResponse(
            config.LocalSettingsPath,
            index.DatabasePath,
            index.GetDatabaseSizeBytes(),
            index.LastSyncedAtUtc,
            sourceDtos,
            candidatesTask.Result);
    }

    // =========================================================================
    // 2. Overview Dashboard
    // =========================================================================

    public async Task<TelemetryOverviewResponse> GetOverviewAsync(TelemetryFilter filter, CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);
        var balance = await GetSkillBalanceAsync(filter, null, null, null, null, 3, null, null, null, token);

        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            var revisions = QueryRevisions(conn, filter);

            // Daily active players + encounters + TTK
            var dailyActive = new Dictionary<string, HashSet<string>>(StringComparer.Ordinal);
            var dailyEncounters = new Dictionary<string, int>(StringComparer.Ordinal);
            var dailyRev = new Dictionary<string, string>(StringComparer.Ordinal);
            var allPlayers = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            var ttks = new List<double>();
            var totalEncounters = 0;

            using (var cmd = conn.CreateCommand())
            {
                var where = BuildCombatWhere(cmd, filter, "e", "p");
                cmd.CommandText = $"""
                    SELECT e.id, e.date_jst, e.duration_ms, e.master_rev, e.outcome, p.account_id
                    FROM combat_encounters e
                    JOIN combat_participants p ON p.encounter_row_id = e.id
                    {where}
                    """;
                var seenEnc = new HashSet<long>();
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var encId = r.GetInt64(0);
                    var date = r.GetString(1);
                    var durMs = r.GetInt64(2);
                    var rev = r.IsDBNull(3) ? null : r.GetString(3);
                    var outcome = r.GetString(4);
                    var acc = r.GetString(5);

                    allPlayers.Add(acc);
                    if (!dailyActive.TryGetValue(date, out var set))
                        dailyActive[date] = set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                    set.Add(acc);

                    if (seenEnc.Add(encId))
                    {
                        totalEncounters++;
                        dailyEncounters[date] = dailyEncounters.GetValueOrDefault(date) + 1;
                        if (rev is not null) dailyRev[date] = rev;
                        if (outcome is "KILL" or "VICTORY" && durMs > 0)
                            ttks.Add(durMs / 1000d);
                    }
                }
            }

            // Challenges by day & content failure alerts
            var dailyChalTotal = new Dictionary<string, int>(StringComparer.Ordinal);
            var dailyChalWin = new Dictionary<string, int>(StringComparer.Ordinal);
            var contentStats = new Dictionary<string, (string Name, string Type, int Total, int Wins)>(StringComparer.OrdinalIgnoreCase);
            var totalChallenges = 0;
            var totalChallengeWins = 0;

            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "r", includeMasterRev: true);
                var clauses = new List<string>();
                if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
                if (filter.ExcludeAdmin)
                    clauses.Add("NOT EXISTS (SELECT 1 FROM json_each(r.participants_json) WHERE COALESCE(json_extract(value, '$.characterMode'), 0) = 2)");
                var whereSql = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
                cmd.CommandText = $"SELECT date_jst, challenge_id, challenge_name, challenge_type, outcome FROM challenge_runs r {whereSql}";
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var date = r.GetString(0);
                    var cid = r.GetString(1);
                    var cname = r.GetString(2);
                    var ctype = r.GetString(3);
                    var outcome = r.GetString(4);
                    var win = string.Equals(outcome, "VICTORY", StringComparison.OrdinalIgnoreCase);

                    totalChallenges++;
                    if (win) totalChallengeWins++;
                    dailyChalTotal[date] = dailyChalTotal.GetValueOrDefault(date) + 1;
                    if (win) dailyChalWin[date] = dailyChalWin.GetValueOrDefault(date) + 1;

                    contentStats.TryGetValue(cid, out var cur);
                    contentStats[cid] = (string.IsNullOrWhiteSpace(cur.Name) ? cname : cur.Name,
                        string.IsNullOrWhiteSpace(cur.Type) ? ctype : cur.Type,
                        cur.Total + 1, cur.Wins + (win ? 1 : 0));
                }
            }

            // Chat counts by day + also include chat senders in active players
            var dailyChats = new Dictionary<string, int>(StringComparer.Ordinal);
            var totalChats = 0;
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "c", includeMasterRev: false);
                var clauses = new List<string>();
                if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
                if (filter.ExcludeAdmin)
                    clauses.Add("(c.sender_mode != 2 AND c.sender_is_admin = 0)");
                var whereSql = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
                cmd.CommandText = $"SELECT date_jst, sender_account_id FROM chat_messages c {whereSql}";
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var date = r.GetString(0);
                    dailyChats[date] = dailyChats.GetValueOrDefault(date) + 1;
                    totalChats++;
                    if (!r.IsDBNull(1))
                    {
                        var acc = r.GetString(1);
                        if (!string.IsNullOrWhiteSpace(acc))
                        {
                            allPlayers.Add(acc);
                            if (!dailyActive.TryGetValue(date, out var set))
                                dailyActive[date] = set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                            set.Add(acc);
                        }
                    }
                }
            }

            var allDates = dailyActive.Keys
                .Union(dailyEncounters.Keys)
                .Union(dailyChalTotal.Keys)
                .Union(dailyChats.Keys)
                .OrderBy(d => d, StringComparer.Ordinal)
                .ToArray();

            var trend = allDates.Select(d =>
            {
                var cTot = dailyChalTotal.GetValueOrDefault(d);
                var cWin = dailyChalWin.GetValueOrDefault(d);
                return new TelemetryDailyTrendPoint(
                    d,
                    dailyActive.TryGetValue(d, out var aset) ? aset.Count : 0,
                    dailyEncounters.GetValueOrDefault(d),
                    cTot,
                    cTot > 0 ? Round1(100d * cWin / cTot) : 0d,
                    dailyChats.GetValueOrDefault(d),
                    dailyRev.GetValueOrDefault(d));
            }).ToArray();

            var opAlerts = balance.Rows
                .Where(row => row.StatusFlag == "OP")
                .OrderByDescending(row => row.PeerMedianRatioPct ?? row.TargetDpsRatioPct ?? 0d)
                .Take(6)
                .Select(row => new TelemetryAlertItem(
                    "OP_SKILL", "high",
                    $"{row.ClassName} / {row.SkillName}",
                    row.StatusReason,
                    $"中央値 {row.MedianDps:0.#} DPS" + (row.PeerMedianRatioPct is not null ? $" ({row.PeerMedianRatioPct:0.#}%)" : ""),
                    row.ClassId, row.SkillId, null, null, row.SkillPath))
                .ToArray();

            var unusedAlerts = balance.Funnel
                .Where(f => f.Category is "UNUSED_ZERO" or "UNLEARNED" or "EQUIPPED_NOT_USED")
                .OrderBy(f => f.TotalCasts)
                .ThenBy(f => f.LearnRatePct)
                .Take(8)
                .Select(f => new TelemetryAlertItem(
                    "UNUSED_SKILL", f.Category == "UNUSED_ZERO" ? "medium" : "info",
                    $"{f.ClassName} / {f.SkillName}",
                    f.Category switch
                    {
                        "UNUSED_ZERO" => "期間内の実戦使用 0 回",
                        "UNLEARNED" => $"習得率 {f.LearnRatePct:0.#}%（スキルツリー未選択）",
                        _ => $"装備率 {f.EquipRatePct:0.#}% だが実戦で使用されず"
                    },
                    $"習得 {f.LearnRatePct:0.#}% / 装備 {f.EquipRatePct:0.#}% / 使用 {f.TotalCasts}回",
                    f.ClassId, f.SkillId, null, null, f.SkillPath))
                .ToArray();

            var contentAlerts = contentStats
                .Where(kv => kv.Value.Total >= 3 && (100d * kv.Value.Wins / kv.Value.Total) < 55d)
                .OrderBy(kv => (double)kv.Value.Wins / kv.Value.Total)
                .Take(6)
                .Select(kv =>
                {
                    var rate = Round1(100d * kv.Value.Wins / kv.Value.Total);
                    return new TelemetryAlertItem(
                        "HIGH_FAILURE", rate < 30d ? "high" : "medium",
                        catalog.ChallengeName(kv.Key, kv.Value.Name),
                        $"{kv.Value.Type} クリア率低下（{kv.Value.Wins}/{kv.Value.Total} 回）",
                        $"クリア率 {rate:0.#}%",
                        null, null, null, kv.Key, catalog.ChallengePath(kv.Key));
                })
                .ToArray();

            var avgDau = trend.Length > 0 ? Round1(trend.Average(t => t.ActivePlayers)) : 0d;
            var kpis = new TelemetryOverviewKpis(
                allPlayers.Count,
                avgDau,
                totalEncounters,
                totalChallenges,
                totalChallenges > 0 ? Round1(100d * totalChallengeWins / totalChallenges) : 0d,
                ttks.Count > 0 ? Round1(Percentile(ttks, 0.5)) : 0d,
                totalChats,
                balance.Rows.Count(r => r.StatusFlag == "OP"),
                balance.Funnel.Count(f => f.Category == "UNUSED_ZERO"),
                contentAlerts.Length);

            return new TelemetryOverviewResponse(kpis, trend, opAlerts, unusedAlerts, contentAlerts, revisions);
        }, token);
    }

    // =========================================================================
    // 3. Slay the Spire 2 Skill Balance, Funnel, Matrix & Patch Diff
    // =========================================================================

    public async Task<TelemetrySkillBalanceResponse> GetSkillBalanceAsync(
        TelemetryFilter filter,
        string? mobId,
        string? classId,
        string? contextType,
        int? maxLevelDiff,
        int minSamples,
        string? partyBucket,
        string? baseRev,
        string? compareRev,
        CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);

        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            var revisions = QueryRevisions(conn, filter);

            // 1) Mob options & Class options across the date range
            var mobs = QueryMobOptions(conn, filter, catalog);

            // 2) Active class player counts + learned/equipped skill adoption from latest snapshots in range
            var adoption = QuerySkillAdoption(conn, filter);

            // 3) Utility / non-damage skill casts from activity_events (SKILL_CAST)
            var utilityCasts = QueryUtilitySkillCasts(conn, filter);

            // 4) Load matching combat source rows
            var effectiveFilter = !string.IsNullOrWhiteSpace(compareRev)
                ? filter with { MasterRev = compareRev }
                : filter;
            var primary = AggregateCombat(conn, effectiveFilter, mobId, classId, contextType, maxLevelDiff, partyBucket);

            Dictionary<(string ClassId, string SkillId, string SourceType), (double MedianDps, int Casts)>? baselineDiffMap = null;
            if (!string.IsNullOrWhiteSpace(baseRev))
            {
                var baseAgg = AggregateCombat(conn, filter with { MasterRev = baseRev }, mobId, classId, contextType, maxLevelDiff, partyBucket);
                baselineDiffMap = baseAgg.Skills.ToDictionary(
                    kv => (kv.Key.ClassId, kv.Key.SkillId, kv.Key.SourceType),
                    kv => (Percentile(kv.Value.DpsValues, 0.5), kv.Value.Casts));
            }

            // Compute peer median DPS across active skills (with sufficient samples) for fair relative flagging
            var activeSkillMedians = primary.Skills.Values
                .Where(v => v.DpsValues.Count >= Math.Max(1, minSamples) && v.TotalDamage > 0d)
                .Select(v => Percentile(v.DpsValues, 0.5))
                .Where(d => d > 0d)
                .ToList();
            double? peerMedian = activeSkillMedians.Count >= 2 ? Round1(Percentile(activeSkillMedians, 0.5)) : null;

            // Estimate target baseline DPS at the selected mob level or median player level
            double? targetDpsAtLevel = null;
            if (!string.IsNullOrWhiteSpace(mobId) && mobs.FirstOrDefault(m => string.Equals(m.MobId, mobId, StringComparison.OrdinalIgnoreCase)) is { MobLevel: > 0 } selMob)
                targetDpsAtLevel = Round1(TelemetryMasterLookupService.TargetStandardDps(selMob.MobLevel));
            else if (primary.PlayerLevels.Count > 0)
                targetDpsAtLevel = Round1(TelemetryMasterLookupService.TargetStandardDps((int)Math.Round(Percentile(primary.PlayerLevels, 0.5))));

            // Build Rows (observed combat skills + unused master skills for active/selected classes!)
            var rows = new List<SkillDpsRowDto>();
            var observedKeys = new HashSet<(string ClassId, string SkillId)>();

            foreach (var (key, acc) in primary.Skills)
            {
                observedKeys.Add((key.ClassId, key.SkillId));
                var classPlayers = adoption.ActivePlayersByClass.GetValueOrDefault(key.ClassId, acc.UniqueUsers.Count);
                var learned = adoption.LearnedByClassSkill.GetValueOrDefault((key.ClassId, key.SkillId));
                var equipped = adoption.EquippedByClassSkill.GetValueOrDefault((key.ClassId, key.SkillId));
                var learnPct = classPlayers > 0 ? Round1(100d * learned / classPlayers) : 0d;
                var equipPct = classPlayers > 0 ? Round1(100d * equipped / classPlayers) : 0d;

                var medianDps = acc.DpsValues.Count > 0 ? Round1(Percentile(acc.DpsValues, 0.5)) : 0d;
                var p90Dps = acc.DpsValues.Count > 0 ? Round1(Percentile(acc.DpsValues, 0.9)) : 0d;
                var meanDps = acc.DpsValues.Count > 0 ? Round1(acc.DpsValues.Average()) : 0d;

                var classTotalDmg = primary.TotalDamageByClass.GetValueOrDefault(key.ClassId, 0d);
                var sharePct = classTotalDmg > 0d ? Round1(100d * acc.TotalDamage / classTotalDmg) : 0d;
                var effCasts = acc.Casts > 0 ? acc.Casts : (acc.Hits + acc.Misses);
                var dpc = effCasts > 0 ? Round1(acc.TotalDamage / effCasts) : 0d;
                var dpct = acc.CastTimeMs > 0 ? Round1(acc.TotalDamage / (acc.CastTimeMs / 1000d)) : dpc;
                var dpr = acc.ResourceSpent > 0d ? Round1(acc.TotalDamage / acc.ResourceSpent) : 0d;
                var hitTotal = acc.Hits + acc.Misses;
                var hitRate = hitTotal > 0 ? Round1(100d * acc.Hits / hitTotal) : 100d;
                var critRate = acc.Hits > 0 ? Round1(100d * acc.Crits / acc.Hits) : 0d;
                var superCritRate = acc.Hits > 0 ? Round1(100d * acc.SuperCrits / acc.Hits) : 0d;

                double? targetBase = acc.PlayerLevels.Count > 0
                    ? Round1(TelemetryMasterLookupService.TargetStandardDps((int)Math.Round(Percentile(acc.PlayerLevels, 0.5))))
                    : targetDpsAtLevel;
                double? targetRatio = targetBase > 0d ? Round1(100d * medianDps / targetBase.Value) : null;
                double? peerRatio = peerMedian > 0d && medianDps > 0d ? Round1(100d * medianDps / peerMedian.Value) : null;

                var (flag, reason) = ClassifySkillStatus(acc.Encounters, acc.UniqueUsers.Count, acc.Casts,
                    minSamples, peerRatio, targetRatio, sharePct, learnPct, key.SourceType);

                double? diffDps = null;
                double? diffCasts = null;
                if (baselineDiffMap is not null && baselineDiffMap.TryGetValue((key.ClassId, key.SkillId, key.SourceType), out var baseVal))
                {
                    if (baseVal.MedianDps > 0d) diffDps = Round1(100d * (medianDps - baseVal.MedianDps) / baseVal.MedianDps);
                    if (baseVal.Casts > 0) diffCasts = Round1(100d * (acc.Casts - baseVal.Casts) / baseVal.Casts);
                }

                rows.Add(new SkillDpsRowDto(
                    key.ClassId,
                    catalog.ClassName(key.ClassId),
                    key.SkillId,
                    catalog.SkillName(key.SkillId, key.SourceType),
                    catalog.SkillPath(key.SkillId),
                    key.SourceType,
                    catalog.SkillKind(key.SkillId, key.SourceType),
                    flag,
                    reason,
                    classPlayers,
                    learnPct,
                    equipPct,
                    acc.Casts,
                    acc.CastDenied,
                    acc.UniqueUsers.Count,
                    acc.Encounters,
                    medianDps,
                    p90Dps,
                    meanDps,
                    targetBase,
                    targetRatio,
                    peerRatio,
                    sharePct,
                    dpc,
                    dpct,
                    dpr,
                    hitRate,
                    critRate,
                    superCritRate,
                    diffDps,
                    diffCasts));
            }

            // Inject 0-usage / utility-only skills from 40_filebase so dead skills are ALWAYS visible!
            var funnel = new List<SkillFunnelRowDto>();
            var classesToInspect = !string.IsNullOrWhiteSpace(classId)
                ? [classId]
                : catalog.ClassObtainableSkills.Keys
                    .Union(adoption.ActivePlayersByClass.Keys, StringComparer.OrdinalIgnoreCase)
                    .OrderBy(c => c, StringComparer.OrdinalIgnoreCase)
                    .ToArray();

            foreach (var cls in classesToInspect)
            {
                if (!catalog.ClassObtainableSkills.TryGetValue(cls, out var obtainable)) continue;
                var activePlayers = adoption.ActivePlayersByClass.GetValueOrDefault(cls, 0);

                foreach (var skId in obtainable.OrderBy(s => s, StringComparer.OrdinalIgnoreCase))
                {
                    var learned = adoption.LearnedByClassSkill.GetValueOrDefault((cls, skId));
                    var equipped = adoption.EquippedByClassSkill.GetValueOrDefault((cls, skId));
                    var combatEntries = primary.Skills
                        .Where(kv => string.Equals(kv.Key.ClassId, cls, StringComparison.OrdinalIgnoreCase)
                            && string.Equals(kv.Key.SkillId, skId, StringComparison.OrdinalIgnoreCase))
                        .Select(kv => kv.Value)
                        .ToArray();
                    utilityCasts.TryGetValue((cls, skId), out var utilEntry);

                    var usedUsers = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                    var combatCasts = 0;
                    var combatDenied = 0;
                    foreach (var ce in combatEntries)
                    {
                        usedUsers.UnionWith(ce.UniqueUsers);
                        combatCasts += ce.Casts;
                        combatDenied += ce.CastDenied;
                    }
                    if (utilEntry.Users is not null) usedUsers.UnionWith(utilEntry.Users);

                    var totalCasts = Math.Max(combatCasts, utilEntry.Casts);
                    var learnPct = activePlayers > 0 ? Round1(100d * learned / activePlayers) : 0d;
                    var equipPct = activePlayers > 0 ? Round1(100d * equipped / activePlayers) : 0d;
                    var usePct = activePlayers > 0 ? Round1(100d * usedUsers.Count / activePlayers) : 0d;

                    var skKind = catalog.SkillKind(skId);
                    var category = skKind switch
                    {
                        "PASSIVE_NO_BIND" => learned == 0
                            ? "UNUSED_ZERO"
                            : (activePlayers > 0 && learnPct < 5d ? "UNLEARNED" : "ACTIVE"),
                        "PASSIVE" => learned == 0
                            ? "UNUSED_ZERO"
                            : (equipped == 0 ? "LEARNED_NOT_EQUIPPED" : (activePlayers > 0 && learnPct < 5d ? "UNLEARNED" : "ACTIVE")),
                        _ => totalCasts == 0
                            ? (learned == 0 ? "UNUSED_ZERO" : (equipped == 0 ? "LEARNED_NOT_EQUIPPED" : "EQUIPPED_NOT_USED"))
                            : (activePlayers > 0 && learnPct < 5d ? "UNLEARNED" : "ACTIVE")
                    };

                    funnel.Add(new SkillFunnelRowDto(
                        cls,
                        catalog.ClassName(cls),
                        skId,
                        catalog.SkillName(skId),
                        catalog.SkillPath(skId),
                        skKind,
                        activePlayers,
                        learned,
                        learnPct,
                        equipped,
                        equipPct,
                        usedUsers.Count,
                        usePct,
                        totalCasts,
                        combatDenied,
                        category));

                    if (!observedKeys.Contains((cls, skId)) && !string.Equals(skKind, "PASSIVE", StringComparison.OrdinalIgnoreCase)
                        && !string.Equals(skKind, "PASSIVE_NO_BIND", StringComparison.OrdinalIgnoreCase))
                    {
                        var statusFlag = totalCasts == 0 ? "UNUSED" : "NORMAL";
                        var reason = totalCasts == 0
                            ? (activePlayers == 0 ? "対象職業の計測データなし" : (learned == 0 ? "誰も習得していない" : "習得済みだが戦闘未使用"))
                            : "補助・非ダメージスキルとして発動あり";
                        rows.Add(new SkillDpsRowDto(
                            cls, catalog.ClassName(cls), skId, catalog.SkillName(skId), catalog.SkillPath(skId),
                            "SKILL", skKind, statusFlag, reason,
                            activePlayers, learnPct, equipPct, totalCasts, 0, usedUsers.Count, 0,
                            0d, 0d, 0d, targetDpsAtLevel, null, null, 0d, 0d, 0d, 0d, 0d, 0d, 0d, null, null));
                    }
                }
            }

            // Build Class x Mob Matrix
            var matrix = primary.ClassMobMatrix.Values
                .OrderByDescending(c => c.Encounters)
                .Select(c =>
                {
                    var medDps = c.TotalDpsValues.Count > 0 ? Round1(Percentile(c.TotalDpsValues, 0.5)) : 0d;
                    var medTtk = c.TtkValues.Count > 0 ? Round1(Percentile(c.TtkValues, 0.5)) : 0d;
                    var target = c.MobLevel > 0 ? TelemetryMasterLookupService.TargetStandardDps(c.MobLevel) : 0d;
                    return new ClassMobMatrixCellDto(
                        c.ClassId, catalog.ClassName(c.ClassId),
                        c.MobId, catalog.MobName(c.MobId, c.MobName), catalog.MobPath(c.MobId),
                        c.MobLevel, c.IsBoss, c.Encounters, medDps, medTtk,
                        c.Encounters > 0 ? Round1(100d * c.Wins / c.Encounters) : 0d,
                        c.Encounters > 0 ? Round2((double)c.TotalDeaths / c.Encounters) : 0d,
                        target > 0d ? Round1(100d * medDps / target) : null);
                })
                .ToArray();

            var classOptions = catalog.Classes.Values
                .Select(c => new TelemetryClassOption(c.Id, c.Name, c.Path, c.Role, adoption.ActivePlayersByClass.GetValueOrDefault(c.Id, 0)))
                .OrderByDescending(c => c.ActivePlayers)
                .ThenBy(c => c.ClassName, StringComparer.Ordinal)
                .ToArray();

            var sortedRows = rows
                .OrderByDescending(r => r.StatusFlag == "OP")
                .ThenByDescending(r => r.MedianDps)
                .ThenBy(r => r.ClassName, StringComparer.Ordinal)
                .ThenBy(r => r.SkillName, StringComparer.Ordinal)
                .ToArray();

            var sortedFunnel = funnel
                .OrderBy(f => f.TotalCasts)
                .ThenBy(f => f.LearnRatePct)
                .ThenBy(f => f.ClassName, StringComparer.Ordinal)
                .ToArray();

            return new TelemetrySkillBalanceResponse(
                sortedRows, sortedFunnel, matrix, mobs, classOptions, revisions, peerMedian, targetDpsAtLevel);
        }, token);
    }

    // =========================================================================
    // 4. Skill Detail Drawer (Histogram, BySigil, ByWeapon, ByRevision, ByMob)
    // =========================================================================

    public async Task<TelemetrySkillDetailResponse> GetSkillDetailAsync(
        TelemetryFilter filter, string skillId, string? classId, string? mobId, CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);
        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            using var cmd = conn.CreateCommand();
            var where = BuildCombatWhere(cmd, filter, "e", "p");
            var clauses = new List<string>();
            if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
            clauses.Add("s.skill_id = $sid");
            cmd.Parameters.AddWithValue("$sid", skillId);
            if (!string.IsNullOrWhiteSpace(classId))
            {
                clauses.Add("p.class_id = $cls");
                cmd.Parameters.AddWithValue("$cls", classId);
            }
            if (!string.IsNullOrWhiteSpace(mobId))
            {
                clauses.Add("e.mob_id = $mid");
                cmd.Parameters.AddWithValue("$mid", mobId);
            }

            cmd.CommandText = $"""
                SELECT s.participant_row_id, s.total_damage, s.casts, s.hits, s.misses, s.sigil_ids_json,
                       p.engaged_ms, p.weapon_item_id, e.master_rev, e.mob_id, e.mob_name
                FROM combat_sources s
                JOIN combat_participants p ON p.id = s.participant_row_id
                JOIN combat_encounters e ON e.id = s.encounter_row_id
                WHERE {string.Join(" AND ", clauses)}
                """;

            var perParticipant = new Dictionary<long, (double TotalDmg, int Casts, int Hits, int Misses, double EngagedSec, string WeaponId, string Rev, string MobId, string MobName, HashSet<string> Sigils)>();
            using var r = cmd.ExecuteReader();
            while (r.Read())
            {
                var pid = r.GetInt64(0);
                var totalDmg = r.GetDouble(1);
                var casts = r.GetInt32(2);
                var hits = r.GetInt32(3);
                var misses = r.GetInt32(4);
                var sigilsJson = r.GetString(5);
                var engagedSec = Math.Max(1d, r.GetInt64(6) / 1000d);
                var weaponId = r.IsDBNull(7) ? "(素手/未取得)" : r.GetString(7);
                var rev = r.IsDBNull(8) ? "(不明)" : r.GetString(8);
                var mId = r.GetString(9);
                var mName = r.GetString(10);

                if (!perParticipant.TryGetValue(pid, out var cur))
                {
                    cur = (0d, 0, 0, 0, engagedSec, weaponId, rev, mId, mName, new HashSet<string>(StringComparer.OrdinalIgnoreCase));
                }
                cur.TotalDmg += totalDmg;
                cur.Casts += casts;
                cur.Hits += hits;
                cur.Misses += misses;
                foreach (var sg in ParseStringList(sigilsJson)) cur.Sigils.Add(sg);
                perParticipant[pid] = cur;
            }

            var allDps = new List<double>();
            var bySigil = new Dictionary<string, BreakdownAcc>(StringComparer.OrdinalIgnoreCase);
            var byWeapon = new Dictionary<string, BreakdownAcc>(StringComparer.OrdinalIgnoreCase);
            var byRev = new Dictionary<string, BreakdownAcc>(StringComparer.OrdinalIgnoreCase);
            var byMob = new Dictionary<string, BreakdownAcc>(StringComparer.OrdinalIgnoreCase);

            foreach (var cur in perParticipant.Values)
            {
                // cast_denied のみで実発動・実ダメージがない行は DPS 標本から除外する。
                if (cur.Casts == 0 && cur.Hits == 0 && cur.Misses == 0 && cur.TotalDmg <= 0d) continue;
                var dps = cur.TotalDmg / cur.EngagedSec;
                var effCasts = cur.Casts > 0 ? cur.Casts : (cur.Hits + cur.Misses);
                allDps.Add(dps);

                var sigilKey = cur.Sigils.Count == 0
                    ? "(シジルなし)"
                    : string.Join(" + ", cur.Sigils.OrderBy(id => id, StringComparer.OrdinalIgnoreCase).Select(id => catalog.ItemName(id)));
                AddBreakdown(bySigil, sigilKey, sigilKey, null, dps, cur.TotalDmg, effCasts);
                AddBreakdown(byWeapon, cur.WeaponId, catalog.ItemName(cur.WeaponId), catalog.ItemPath(cur.WeaponId), dps, cur.TotalDmg, effCasts);
                AddBreakdown(byRev, cur.Rev, cur.Rev, null, dps, cur.TotalDmg, effCasts);
                AddBreakdown(byMob, cur.MobId, catalog.MobName(cur.MobId, cur.MobName), catalog.MobPath(cur.MobId), dps, cur.TotalDmg, effCasts);
            }

            return new TelemetrySkillDetailResponse(
                skillId,
                catalog.SkillName(skillId),
                catalog.SkillPath(skillId),
                classId,
                allDps.Count,
                allDps.Count > 0 ? Round1(Percentile(allDps, 0.5)) : 0d,
                allDps.Count > 0 ? Round1(Percentile(allDps, 0.9)) : 0d,
                BuildHistogram(allDps, 12),
                ToBreakdownDtos(bySigil, 15),
                ToBreakdownDtos(byWeapon, 15),
                byRev.OrderBy(kv => kv.Key, StringComparer.Ordinal).Select(kv => ToBreakdownDto(kv.Value)).ToArray(),
                ToBreakdownDtos(byMob, 20));
        }, token);
    }

    // =========================================================================
    // 5. Slay the Spire 2 Build / Sigil / Weapon Meta Analysis
    // =========================================================================

    public async Task<TelemetryBuildMetaResponse> GetBuildMetaAsync(
        TelemetryFilter filter, string? challengeId, string? mobId, string? classId, CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);
        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            using var cmd = conn.CreateCommand();
            var where = BuildCombatWhere(cmd, filter, "e", "p");
            var clauses = new List<string>();
            if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
            if (!string.IsNullOrWhiteSpace(challengeId))
            {
                clauses.Add("e.challenge_id = $cid");
                cmd.Parameters.AddWithValue("$cid", challengeId);
            }
            if (!string.IsNullOrWhiteSpace(mobId))
            {
                clauses.Add("e.mob_id = $mid");
                cmd.Parameters.AddWithValue("$mid", mobId);
            }
            if (!string.IsNullOrWhiteSpace(classId))
            {
                clauses.Add("p.class_id = $cls");
                cmd.Parameters.AddWithValue("$cls", classId);
            }

            var whereClause = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
            cmd.CommandText = $"""
                SELECT p.id, e.outcome, p.class_id, p.weapon_item_id, p.engaged_ms,
                       s.skill_id, s.source_type, s.sigil_ids_json, s.total_damage
                FROM combat_participants p
                JOIN combat_encounters e ON e.id = p.encounter_row_id
                LEFT JOIN combat_sources s ON s.participant_row_id = p.id
                {whereClause}
                """;

            var runs = new Dictionary<long, (bool Win, string ClassId, string? Weapon, double EngagedSec, double TotalDmg, HashSet<string> Skills, HashSet<string> Sigils)>();
            using var r = cmd.ExecuteReader();
            while (r.Read())
            {
                var pid = r.GetInt64(0);
                var outcome = r.GetString(1);
                var win = outcome is "VICTORY" or "KILL";
                var cls = r.GetString(2);
                var wpn = r.IsDBNull(3) ? null : r.GetString(3);
                var engSec = Math.Max(1d, r.GetInt64(4) / 1000d);

                if (!runs.TryGetValue(pid, out var entry))
                {
                    entry = (win, cls, wpn, engSec, 0d, new HashSet<string>(StringComparer.OrdinalIgnoreCase), new HashSet<string>(StringComparer.OrdinalIgnoreCase));
                }

                if (!r.IsDBNull(5))
                {
                    var skId = r.GetString(5);
                    var stype = r.GetString(6);
                    var sigJson = r.GetString(7);
                    var dmg = r.GetDouble(8);
                    entry.TotalDmg += dmg;
                    if (string.Equals(stype, "SKILL", StringComparison.OrdinalIgnoreCase))
                        entry.Skills.Add(skId);
                    foreach (var sig in ParseStringList(sigJson)) entry.Sigils.Add(sig);
                }
                runs[pid] = entry;
            }

            var total = runs.Count;
            var wins = runs.Values.Count(v => v.Win);
            var overallWinRate = total > 0 ? 100d * wins / total : 0d;

            IReadOnlyList<BuildMetaAdoptionRowDto> Compute(
                IEnumerable<(string Key, string Label, string? Path, string? Cls, bool Win, double Dps)> pairs)
            {
                return pairs
                    .GroupBy(p => p.Key, StringComparer.OrdinalIgnoreCase)
                    .Select(g =>
                    {
                        var first = g.First();
                        var adopted = g.Count();
                        var adoptedWins = g.Count(x => x.Win);
                        var nonAdopted = total - adopted;
                        var nonAdoptedWins = wins - adoptedWins;
                        var adoptedRate = adopted > 0 ? 100d * adoptedWins / adopted : 0d;
                        var nonAdoptedRate = nonAdopted > 0 ? 100d * nonAdoptedWins / nonAdopted : overallWinRate;
                        return new BuildMetaAdoptionRowDto(
                            first.Key, first.Label, first.Path, first.Cls,
                            adopted,
                            total > 0 ? Round1(100d * adopted / total) : 0d,
                            Round1(adoptedRate),
                            Round1(adoptedRate - nonAdoptedRate),
                            Round1(Percentile(g.Select(x => x.Dps).ToList(), 0.5)));
                    })
                    .OrderByDescending(x => x.WinRateLiftPct)
                    .ThenByDescending(x => x.AdoptedRuns)
                    .Take(40)
                    .ToArray();
            }

            var skillRows = Compute(runs.Values.SelectMany(v =>
                v.Skills.Select(sk => (sk, catalog.SkillName(sk), catalog.SkillPath(sk), (string?)v.ClassId, v.Win, v.TotalDmg / v.EngagedSec))));
            var weaponRows = Compute(runs.Values.Where(v => !string.IsNullOrWhiteSpace(v.Weapon)).Select(v =>
                (v.Weapon!, catalog.ItemName(v.Weapon), catalog.ItemPath(v.Weapon), (string?)v.ClassId, v.Win, v.TotalDmg / v.EngagedSec)));
            var sigilRows = Compute(runs.Values.SelectMany(v =>
                v.Sigils.Select(sg => (sg, catalog.ItemName(sg), catalog.ItemPath(sg), (string?)v.ClassId, v.Win, v.TotalDmg / v.EngagedSec))));

            var targetLabel = !string.IsNullOrWhiteSpace(challengeId)
                ? catalog.ChallengeName(challengeId)
                : (!string.IsNullOrWhiteSpace(mobId) ? catalog.MobName(mobId) : "全戦闘");

            return new TelemetryBuildMetaResponse(
                challengeId ?? mobId,
                targetLabel,
                total,
                wins,
                Round1(overallWinRate),
                skillRows,
                weaponRows,
                sigilRows);
        }, token);
    }

    // =========================================================================
    // 6. Discord-style Chat Search & Jump-to-Context
    // =========================================================================

    public async Task<TelemetryChatSearchResponse> SearchChatAsync(
        TelemetryFilter filter,
        string? query,
        string? channel,
        string? roomId,
        int page,
        int pageSize,
        CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);
        var safePage = Math.Max(1, page);
        var safePageSize = Math.Clamp(pageSize, 10, 200);
        var parsed = ParseDiscordQuery(query);
        var effectiveChannel = !string.IsNullOrWhiteSpace(parsed.Channel) ? parsed.Channel : channel;

        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();

            // Channel counts & room shortcuts under base date/source filter
            var channelCounts = new List<ChatChannelCountDto>();
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "c", includeMasterRev: false);
                cmd.CommandText = $"SELECT channel, COUNT(*) FROM chat_messages c {where} GROUP BY channel ORDER BY COUNT(*) DESC";
                using var r = cmd.ExecuteReader();
                while (r.Read()) channelCounts.Add(new ChatChannelCountDto(r.GetString(0), r.GetInt32(1)));
            }

            var rooms = new List<ChatRoomShortcutDto>();
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "c", includeMasterRev: false);
                var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                cmd.CommandText = $"""
                    SELECT room_id, channel, COUNT(*), MAX(ts_utc),
                           GROUP_CONCAT(DISTINCT coalesce(sender_account_name, sender_mcid))
                    FROM chat_messages c
                    {extra} channel IN ('PARTY', 'WHISPER')
                    GROUP BY room_id, channel
                    ORDER BY MAX(ts_ms) DESC
                    LIMIT 25
                    """;
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var rid = r.GetString(0);
                    var ch = r.GetString(1);
                    var cnt = r.GetInt32(2);
                    var last = r.GetString(3);
                    var participants = r.IsDBNull(4) ? rid : r.GetString(4);
                    var prefix = ch == "PARTY" ? "PT" : "DM";
                    rooms.Add(new ChatRoomShortcutDto(rid, ch, $"{prefix}: {participants}", cnt, last));
                }
            }

            // Build main chat query with FTS5 trigram for >= 3-char keywords and LIKE fallback for 1-2 char keywords
            using var countCmd = conn.CreateCommand();
            using var dataCmd = conn.CreateCommand();
            var ftsJoin = "";
            var clauses = new List<string>();

            void AddParam(string name, object value)
            {
                countCmd.Parameters.AddWithValue(name, value);
                dataCmd.Parameters.AddWithValue(name, value);
            }

            if (!string.IsNullOrWhiteSpace(filter.SourceId))
            {
                clauses.Add("c.source_id = $src");
                AddParam("$src", filter.SourceId);
            }
            var fromDate = parsed.AfterDate ?? filter.FromDate;
            var toDate = parsed.BeforeDate ?? filter.ToDate;
            if (!string.IsNullOrWhiteSpace(fromDate))
            {
                clauses.Add("c.date_jst >= $from");
                AddParam("$from", fromDate);
            }
            if (!string.IsNullOrWhiteSpace(toDate))
            {
                clauses.Add("c.date_jst <= $to");
                AddParam("$to", toDate);
            }
            if (!string.IsNullOrWhiteSpace(effectiveChannel) && !string.Equals(effectiveChannel, "ALL", StringComparison.OrdinalIgnoreCase))
            {
                clauses.Add("c.channel = $ch");
                AddParam("$ch", effectiveChannel.ToUpperInvariant());
            }
            if (!string.IsNullOrWhiteSpace(roomId))
            {
                clauses.Add("c.room_id = $room");
                AddParam("$room", roomId);
            }
            if (!string.IsNullOrWhiteSpace(parsed.FromUser))
            {
                clauses.Add("(lower(coalesce(c.sender_mcid,'')) LIKE $fromUser ESCAPE '\\' OR lower(coalesce(c.sender_account_name,'')) LIKE $fromUser ESCAPE '\\')");
                AddParam("$fromUser", "%" + EscapeLikePattern(parsed.FromUser.ToLowerInvariant()) + "%");
            }
            if (!string.IsNullOrWhiteSpace(parsed.ToUser))
            {
                clauses.Add("lower(c.recipients_json) LIKE $toUser ESCAPE '\\'");
                AddParam("$toUser", "%" + EscapeLikePattern(parsed.ToUser.ToLowerInvariant()) + "%");
            }
            if (!string.IsNullOrWhiteSpace(parsed.WorldId))
            {
                clauses.Add("lower(coalesce(c.world_id,'')) LIKE $world ESCAPE '\\'");
                AddParam("$world", "%" + EscapeLikePattern(parsed.WorldId.ToLowerInvariant()) + "%");
            }

            var ftsTerms = parsed.Terms.Where(t => t.Length >= 3).ToArray();
            var shortTerms = parsed.Terms.Where(t => t.Length < 3).ToArray();
            if (ftsTerms.Length > 0)
            {
                ftsJoin = "JOIN chat_messages_fts f ON f.rowid = c.id";
                var ftsExpr = string.Join(" AND ", ftsTerms.Select(EscapeFtsLiteral));
                clauses.Add("chat_messages_fts MATCH $fts");
                AddParam("$fts", ftsExpr);
            }
            for (var i = 0; i < shortTerms.Length; i++)
            {
                var pName = $"$st{i}";
                clauses.Add($"(lower(c.text) LIKE {pName} ESCAPE '\\' OR lower(coalesce(c.sender_mcid,'')) LIKE {pName} ESCAPE '\\' OR lower(coalesce(c.sender_account_name,'')) LIKE {pName} ESCAPE '\\')");
                AddParam(pName, "%" + EscapeLikePattern(shortTerms[i].ToLowerInvariant()) + "%");
            }

            var whereSql = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
            countCmd.CommandText = $"SELECT COUNT(*) FROM chat_messages c {ftsJoin} {whereSql}";
            var totalCount = Convert.ToInt32(countCmd.ExecuteScalar(), CultureInfo.InvariantCulture);

            dataCmd.CommandText = $"""
                SELECT c.id, c.msg_id, c.source_id, c.ts_utc, c.date_jst, c.channel, c.room_id, c.world_id,
                       c.sender_uuid, c.sender_account_id, c.sender_mcid, c.sender_account_name,
                       c.sender_class_id, c.sender_level, c.sender_is_admin, c.recipients_json, c.text, c.meta_json
                FROM chat_messages c {ftsJoin}
                {whereSql}
                ORDER BY c.ts_ms DESC, c.id DESC
                LIMIT $limit OFFSET $offset
                """;
            dataCmd.Parameters.AddWithValue("$limit", safePageSize);
            dataCmd.Parameters.AddWithValue("$offset", (safePage - 1) * safePageSize);

            var messages = ReadChatMessages(dataCmd, catalog);
            return new TelemetryChatSearchResponse(totalCount, safePage, safePageSize, parsed.Terms, messages, channelCounts, rooms);
        }, token);
    }

    public async Task<TelemetryChatContextResponse?> GetChatContextAsync(long rowId, int radius, CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);
        var safeRadius = Math.Clamp(radius, 5, 100);
        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            string sourceId, channel, roomId;
            long tsMs;
            using (var anchor = conn.CreateCommand())
            {
                anchor.CommandText = "SELECT source_id, channel, room_id, ts_ms FROM chat_messages WHERE id = $id";
                anchor.Parameters.AddWithValue("$id", rowId);
                using var r = anchor.ExecuteReader();
                if (!r.Read()) return null;
                sourceId = r.GetString(0);
                channel = r.GetString(1);
                roomId = r.GetString(2);
                tsMs = r.GetInt64(3);
            }

            var scopeSql = channel is "PARTY" or "WHISPER"
                ? "source_id = $src AND room_id = $room"
                : "source_id = $src AND channel = $ch";

            var before = new List<ChatMessageDto>();
            using (var cmd = conn.CreateCommand())
            {
                cmd.CommandText = $"""
                    SELECT id, msg_id, source_id, ts_utc, date_jst, channel, room_id, world_id,
                           sender_uuid, sender_account_id, sender_mcid, sender_account_name,
                           sender_class_id, sender_level, sender_is_admin, recipients_json, text, meta_json
                    FROM chat_messages
                    WHERE {scopeSql} AND (ts_ms < $ts OR (ts_ms = $ts AND id <= $id))
                    ORDER BY ts_ms DESC, id DESC
                    LIMIT $lim
                    """;
                cmd.Parameters.AddWithValue("$src", sourceId);
                cmd.Parameters.AddWithValue("$room", roomId);
                cmd.Parameters.AddWithValue("$ch", channel);
                cmd.Parameters.AddWithValue("$ts", tsMs);
                cmd.Parameters.AddWithValue("$id", rowId);
                cmd.Parameters.AddWithValue("$lim", safeRadius + 1);
                before = ReadChatMessages(cmd, catalog).Reverse().ToList();
            }

            var after = new List<ChatMessageDto>();
            using (var cmd = conn.CreateCommand())
            {
                cmd.CommandText = $"""
                    SELECT id, msg_id, source_id, ts_utc, date_jst, channel, room_id, world_id,
                           sender_uuid, sender_account_id, sender_mcid, sender_account_name,
                           sender_class_id, sender_level, sender_is_admin, recipients_json, text, meta_json
                    FROM chat_messages
                    WHERE {scopeSql} AND (ts_ms > $ts OR (ts_ms = $ts AND id > $id))
                    ORDER BY ts_ms ASC, id ASC
                    LIMIT $lim
                    """;
                cmd.Parameters.AddWithValue("$src", sourceId);
                cmd.Parameters.AddWithValue("$room", roomId);
                cmd.Parameters.AddWithValue("$ch", channel);
                cmd.Parameters.AddWithValue("$ts", tsMs);
                cmd.Parameters.AddWithValue("$id", rowId);
                cmd.Parameters.AddWithValue("$lim", safeRadius);
                after = ReadChatMessages(cmd, catalog).ToList();
            }

            before.AddRange(after);
            return new TelemetryChatContextResponse(rowId, channel, roomId, before);
        }, token);
    }

    // =========================================================================
    // 7. Challenges & Mob Lethality
    // =========================================================================

    public async Task<TelemetryChallengesResponse> GetChallengesAsync(
        TelemetryFilter filter, string? challengeId, string? challengeType, string? outcome,
        int page, int pageSize, CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);
        var safePage = Math.Max(1, page);
        var safeSize = Math.Clamp(pageSize, 10, 100);

        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            var allRuns = new List<ChallengeRunDto>();
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "r", includeMasterRev: true);
                var clauses = new List<string>();
                if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
                if (!string.IsNullOrWhiteSpace(challengeId))
                {
                    clauses.Add("r.challenge_id = $cid");
                    cmd.Parameters.AddWithValue("$cid", challengeId);
                }
                if (!string.IsNullOrWhiteSpace(challengeType))
                {
                    clauses.Add("r.challenge_type = $ctype");
                    cmd.Parameters.AddWithValue("$ctype", challengeType.ToUpperInvariant());
                }
                if (!string.IsNullOrWhiteSpace(outcome))
                {
                    clauses.Add("r.outcome = $out");
                    cmd.Parameters.AddWithValue("$out", outcome.ToUpperInvariant());
                }
                if (filter.ExcludeAdmin)
                {
                    clauses.Add("NOT EXISTS (SELECT 1 FROM json_each(r.participants_json) WHERE COALESCE(json_extract(value, '$.characterMode'), 0) = 2)");
                }
                var whereSql = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
                cmd.CommandText = $"""
                    SELECT id, source_id, run_id, ts_utc, challenge_type, challenge_id, challenge_name,
                           outcome, duration_ms, reached_stage, party_size, master_rev, participants_json
                    FROM challenge_runs r
                    {whereSql}
                    ORDER BY ts_ms DESC
                    """;
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var durSec = Round1(r.GetInt64(8) / 1000d);
                    var cid = r.GetString(5);
                    var cname = catalog.ChallengeName(cid, r.GetString(6));
                    var parts = ParseChallengeParticipants(r.GetString(12), durSec, catalog);
                    allRuns.Add(new ChallengeRunDto(
                        r.GetInt64(0), r.GetString(1), r.GetString(2), r.GetString(3),
                        r.GetString(4), cid, cname, catalog.ChallengePath(cid),
                        r.GetString(7), durSec, r.GetInt32(9), r.GetInt32(10),
                        r.IsDBNull(11) ? null : r.GetString(11), parts));
                }
            }

            var summaries = allRuns
                .GroupBy(r => r.ChallengeId, StringComparer.OrdinalIgnoreCase)
                .Select(g =>
                {
                    var first = g.First();
                    var attempts = g.Count();
                    var victories = g.Count(x => x.Outcome == "VICTORY");
                    var defeats = g.Count(x => x.Outcome == "DEFEAT");
                    var timeouts = g.Count(x => x.Outcome == "TIMEOUT");
                    var abandons = attempts - victories - defeats - timeouts;
                    var winDurs = g.Where(x => x.Outcome == "VICTORY" && x.DurationSec > 0).Select(x => x.DurationSec).ToList();
                    var durs = winDurs.Count > 0 ? winDurs : g.Select(x => x.DurationSec).ToList();
                    var avgDeaths = g.Average(x => x.Participants.Sum(p => p.Deaths));
                    var avgDps = g.Average(x => x.Participants.Sum(p => p.Dps));
                    return new ChallengeSummaryDto(
                        first.ChallengeId, first.ChallengeName, first.ChallengeType, first.MasterPath,
                        attempts, victories, defeats, timeouts, abandons,
                        attempts > 0 ? Round1(100d * victories / attempts) : 0d,
                        durs.Count > 0 ? Round1(durs.Min()) : 0d,
                        durs.Count > 0 ? Round1(Percentile(durs, 0.5)) : 0d,
                        durs.Count > 0 ? Round1(Percentile(durs, 0.9)) : 0d,
                        Round2(avgDeaths), Round1(avgDps));
                })
                .OrderByDescending(s => s.Attempts)
                .ToArray();

            var pagedRuns = allRuns.Skip((safePage - 1) * safeSize).Take(safeSize).ToArray();

            // Mob lethality from combat_encounters + PLAYER_DEATH activity_events
            var mobLethality = QueryMobLethality(conn, filter, catalog);
            return new TelemetryChallengesResponse(summaries, allRuns.Count, safePage, safeSize, pagedRuns, mobLethality);
        }, token);
    }

    // =========================================================================
    // 8. Players, Unified Dossier, Trades & Same-IP
    // =========================================================================

    public async Task<TelemetryPlayersResponse> GetPlayersAsync(
        TelemetryFilter filter, string? query, int limit, CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);
        var safeLimit = Math.Clamp(limit, 10, 500);
        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            var map = new Dictionary<string, PlayerAcc>(StringComparer.OrdinalIgnoreCase);

            // Combat participants
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildCombatWhere(cmd, filter, "e", "p");
                cmd.CommandText = $"""
                    SELECT p.account_id, p.user_uuid, p.mcid, p.account_name, p.class_id,
                           p.player_level, p.class_level, p.character_mode, e.ts_utc, p.deaths
                    FROM combat_participants p
                    JOIN combat_encounters e ON e.id = p.encounter_row_id
                    {where}
                    """;
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var acc = TouchPlayer(map, r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3),
                        r.GetString(4), r.GetInt32(5), r.GetInt32(6), r.GetInt32(7), r.GetString(8));
                    acc.Encounters++;
                    acc.Deaths += r.GetInt32(9);
                }
            }

            // Chat counts
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "c", includeMasterRev: false);
                var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                cmd.CommandText = $"""
                    SELECT sender_account_id, sender_uuid, sender_mcid, sender_account_name, sender_class_id,
                           coalesce(sender_level, 1), sender_mode, ts_utc
                    FROM chat_messages c
                    {extra} sender_account_id IS NOT NULL AND sender_account_id != ''
                    """;
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var mode = r.GetInt32(6);
                    if (filter.ExcludeAdmin && mode == 2) continue;
                    var acc = TouchPlayer(map, r.GetString(0), r.IsDBNull(1) ? null : r.GetString(1),
                        r.IsDBNull(2) ? "" : r.GetString(2), r.IsDBNull(3) ? "" : r.GetString(3),
                        r.IsDBNull(4) ? null : r.GetString(4), r.GetInt32(5), 1, mode, r.GetString(7));
                    acc.ChatMessages++;
                }
            }

            // Activity events (trades, deaths, logins)
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "a", includeMasterRev: false);
                var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                cmd.CommandText = $"""
                    SELECT account_id, user_uuid, mcid, account_name, class_id, player_level,
                           character_mode, ts_utc, event_type
                    FROM activity_events a
                    {extra} account_id IS NOT NULL AND account_id != ''
                    """;
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var mode = r.GetInt32(6);
                    if (filter.ExcludeAdmin && mode == 2) continue;
                    var acc = TouchPlayer(map, r.GetString(0), r.IsDBNull(1) ? null : r.GetString(1),
                        r.IsDBNull(2) ? "" : r.GetString(2), r.IsDBNull(3) ? "" : r.GetString(3),
                        r.IsDBNull(4) ? null : r.GetString(4), r.GetInt32(5), 1, mode, r.GetString(7));
                    var et = r.GetString(8);
                    if (et == "TRADE") acc.Trades++;
                }
            }

            // Challenge participation counts
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "r", includeMasterRev: false);
                var clauses = new List<string>();
                if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
                if (filter.ExcludeAdmin)
                    clauses.Add("NOT EXISTS (SELECT 1 FROM json_each(r.participants_json) WHERE COALESCE(json_extract(value, '$.characterMode'), 0) = 2)");
                var whereSql = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
                cmd.CommandText = $"SELECT participants_json, ts_utc FROM challenge_runs r {whereSql}";
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var ts = r.GetString(1);
                    try
                    {
                        using var doc = JsonDocument.Parse(r.GetString(0));
                        if (doc.RootElement.ValueKind != JsonValueKind.Array) continue;
                        foreach (var el in doc.RootElement.EnumerateArray())
                        {
                            if (el.ValueKind != JsonValueKind.Object) continue;
                            if (!el.TryGetProperty("accountId", out var accEl) || accEl.ValueKind != JsonValueKind.String) continue;
                            var aid = accEl.GetString();
                            if (string.IsNullOrWhiteSpace(aid)) continue;
                            var cmode = el.TryGetProperty("characterMode", out var cm) && cm.TryGetInt32(out var cmv) ? cmv : 0;
                            if (filter.ExcludeAdmin && cmode == 2) continue;
                            var acc = TouchPlayer(map, aid,
                                el.TryGetProperty("userUuid", out var u) ? u.GetString() : null,
                                el.TryGetProperty("mcid", out var m) ? (m.GetString() ?? "") : "",
                                el.TryGetProperty("accountName", out var n) ? (n.GetString() ?? "") : "",
                                el.TryGetProperty("classId", out var c) ? c.GetString() : null,
                                el.TryGetProperty("playerLevel", out var lv) && lv.TryGetInt32(out var lvv) ? lvv : 1,
                                el.TryGetProperty("classLevel", out var cl) && cl.TryGetInt32(out var clv) ? clv : 1,
                                cmode, ts);
                            acc.Challenges++;
                        }
                    }
                    catch { }
                }
            }

            IEnumerable<PlayerAcc> filtered = map.Values;
            if (!string.IsNullOrWhiteSpace(query))
            {
                var terms = query.Split(' ', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
                filtered = filtered.Where(p => terms.All(t =>
                    p.Mcid.Contains(t, StringComparison.OrdinalIgnoreCase)
                    || p.AccountName.Contains(t, StringComparison.OrdinalIgnoreCase)
                    || p.AccountId.Contains(t, StringComparison.OrdinalIgnoreCase)
                    || catalog.ClassName(p.ClassId).Contains(t, StringComparison.OrdinalIgnoreCase)));
            }

            var list = filtered
                .OrderByDescending(p => p.LastSeenUtc, StringComparer.Ordinal)
                .ToArray();

            var items = list.Take(safeLimit).Select(p => new TelemetryPlayerListItemDto(
                p.AccountId, p.UserUuid, p.Mcid, p.AccountName, p.ClassId,
                p.ClassId is null ? null : catalog.ClassName(p.ClassId),
                p.PlayerLevel, p.ClassLevel, p.Mode, p.LastSeenUtc,
                p.Encounters, p.Challenges, p.Deaths, p.ChatMessages, p.Trades)).ToArray();

            return new TelemetryPlayersResponse(list.Length, items);
        }, token);
    }

    public async Task<TelemetryPlayerDossierResponse?> GetPlayerDossierAsync(
        TelemetryFilter filter, string accountId, CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);
        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            var timeline = new List<PlayerTimelineEntryDto>();

            // Latest snapshot
            PlayerBuildSummaryDto? latestBuild = null;
            string? userUuid = null, mcid = null, accountName = null, classId = null;
            int playerLevel = 1, classLevel = 1, mode = 0;
            string lastSeen = "";

            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "s", includeMasterRev: false);
                var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                cmd.CommandText = $"""
                    SELECT ts_utc, user_uuid, mcid, account_name, character_mode, class_id, player_level, class_level,
                           learned_skills_json, active_ring_json, left_click_skill, passive_slots_json, equipment_json
                    FROM player_snapshots s
                    {extra} account_id = $acc
                    ORDER BY ts_ms DESC
                    LIMIT 1
                    """;
                cmd.Parameters.AddWithValue("$acc", accountId);
                using var r = cmd.ExecuteReader();
                if (r.Read())
                {
                    lastSeen = r.GetString(0);
                    userUuid = r.GetString(1);
                    mcid = r.GetString(2);
                    accountName = r.GetString(3);
                    mode = r.GetInt32(4);
                    classId = r.GetString(5);
                    playerLevel = r.GetInt32(6);
                    classLevel = r.GetInt32(7);

                    var learned = ParseLearnedSkillIds(r.GetString(8)).Select(id => catalog.SkillName(id)).ToArray();
                    var ring = ParseStringList(r.GetString(9)).Select(id => catalog.SkillName(id)).ToArray();
                    var lclick = r.IsDBNull(10) ? null : catalog.SkillName(r.GetString(10));
                    var passives = ParseStringList(r.GetString(11)).Select(id => catalog.SkillName(id)).ToArray();
                    var equip = ParseEquipmentDisplay(r.GetString(12), catalog);
                    latestBuild = new PlayerBuildSummaryDto(lastSeen, classId, catalog.ClassName(classId),
                        playerLevel, classLevel, ring, lclick, passives, learned, equip);
                }
            }

            // Activity events into timeline
            var deaths = 0;
            var trades = 0;
            var ipHashes = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "a", includeMasterRev: false);
                var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                cmd.CommandText = $"""
                    SELECT ts_utc, event_type, user_uuid, mcid, account_name, class_id, player_level,
                           character_mode, target_mcid, target_account_name, ref_id, ip_hash, gold, payload_json,
                           account_id, target_user_uuid, target_account_id
                    FROM activity_events a
                    {extra} (account_id = $acc OR target_account_id = $acc) AND event_type != 'SKILL_CAST'
                    ORDER BY ts_ms DESC
                    LIMIT 250
                    """;
                cmd.Parameters.AddWithValue("$acc", accountId);
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var ts = r.GetString(0);
                    var et = r.GetString(1);
                    var rowAccId = r.IsDBNull(14) ? null : r.GetString(14);
                    var isActor = string.Equals(rowAccId, accountId, StringComparison.OrdinalIgnoreCase);
                    if (string.CompareOrdinal(ts, lastSeen) > 0) lastSeen = ts;
                    if (isActor)
                    {
                        userUuid ??= r.IsDBNull(2) ? null : r.GetString(2);
                        mcid ??= r.IsDBNull(3) ? null : r.GetString(3);
                        accountName ??= r.IsDBNull(4) ? null : r.GetString(4);
                        classId ??= r.IsDBNull(5) ? null : r.GetString(5);
                        if (playerLevel <= 1) playerLevel = Math.Max(1, r.GetInt32(6));
                        mode = r.GetInt32(7);
                        if (!r.IsDBNull(11)) ipHashes.Add(r.GetString(11));
                    }
                    else
                    {
                        userUuid ??= r.IsDBNull(15) ? null : r.GetString(15);
                        mcid ??= r.IsDBNull(8) ? null : r.GetString(8);
                        accountName ??= r.IsDBNull(9) ? null : r.GetString(9);
                    }
                    var refId = r.IsDBNull(10) ? null : r.GetString(10);

                    string TradeCounterparty()
                    {
                        var primary = isActor
                            ? (r.IsDBNull(9) ? null : r.GetString(9))
                            : (r.IsDBNull(4) ? null : r.GetString(4));
                        if (!string.IsNullOrWhiteSpace(primary)) return primary;
                        var fallback = isActor
                            ? (r.IsDBNull(8) ? null : r.GetString(8))
                            : (r.IsDBNull(3) ? null : r.GetString(3));
                        return string.IsNullOrWhiteSpace(fallback) ? "不明" : fallback;
                    }

                    var (title, detail, path) = et switch
                    {
                        "SESSION_LOGIN" => ("ログイン", "サーバーへ接続", (string?)null),
                        "SESSION_LOGOUT" => ("ログアウト", "サーバーから切断", null),
                        "PLAYER_DEATH" => ("死亡", $"原因: {catalog.MobName(refId)}", catalog.MobPath(refId)),
                        "TRADE" => ("トレード", $"{(isActor ? "送信 → " : "受信 ← ")}{TradeCounterparty()} / {r.GetInt64(12):N0} G", null),
                        "LEVEL_UP" => ("レベルアップ", $"Lv.{r.GetInt32(6)}", null),
                        "QUEST_COMPLETE" => ("クエスト完了", refId ?? "", null),
                        _ => (et, refId ?? "", null)
                    };
                    if (et == "PLAYER_DEATH" && isActor) deaths++;
                    if (et == "TRADE") trades++;
                    timeline.Add(new PlayerTimelineEntryDto(ts, "ACTIVITY", et, title, detail, refId, path));
                }
            }

            // Recent chat into timeline
            var chatCount = 0;
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "c", includeMasterRev: false);
                var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                cmd.CommandText = $"""
                    SELECT ts_utc, channel, text, sender_uuid, sender_mcid, sender_account_name, sender_class_id
                    FROM chat_messages c
                    {extra} sender_account_id = $acc
                    ORDER BY ts_ms DESC
                    LIMIT 150
                    """;
                cmd.Parameters.AddWithValue("$acc", accountId);
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    chatCount++;
                    var ts = r.GetString(0);
                    if (string.CompareOrdinal(ts, lastSeen) > 0) lastSeen = ts;
                    userUuid ??= r.IsDBNull(3) ? null : r.GetString(3);
                    mcid ??= r.IsDBNull(4) ? null : r.GetString(4);
                    accountName ??= r.IsDBNull(5) ? null : r.GetString(5);
                    classId ??= r.IsDBNull(6) ? null : r.GetString(6);
                    timeline.Add(new PlayerTimelineEntryDto(ts, "CHAT", r.GetString(1), $"[{r.GetString(1)}] 発言", r.GetString(2), null, null));
                }
            }

            // Player combat skill DPS vs global median (grouped per participant_row_id so castDenied-only rows never inject 0 DPS)
            var playerSkillDps = new Dictionary<(string SkillId, string SourceType), (List<double> Dps, int Casts)>();
            var encounters = 0;
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildCombatWhere(cmd, filter, "e", "p");
                var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                cmd.CommandText = $"""
                    SELECT e.id, e.ts_utc, e.mob_id, e.mob_name, e.outcome, e.duration_ms,
                           p.id, p.user_uuid, p.mcid, p.account_name, p.class_id, p.player_level, p.class_level,
                           p.character_mode, p.engaged_ms,
                           s.skill_id, s.source_type, s.casts, s.hits, s.misses, s.total_damage
                    FROM combat_participants p
                    JOIN combat_encounters e ON e.id = p.encounter_row_id
                    LEFT JOIN combat_sources s ON s.participant_row_id = p.id
                    {extra} p.account_id = $acc
                    ORDER BY e.ts_ms DESC
                    """;
                cmd.Parameters.AddWithValue("$acc", accountId);
                var seenEnc = new HashSet<long>();
                var perPartSkill = new Dictionary<(long Pid, string SkillId, string SourceType), (double TotalDmg, int Casts, int Hits, int Misses, double EngSec)>();
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var eid = r.GetInt64(0);
                    var ts = r.GetString(1);
                    if (string.CompareOrdinal(ts, lastSeen) > 0) lastSeen = ts;
                    var pid = r.GetInt64(6);
                    userUuid ??= r.GetString(7);
                    mcid ??= r.GetString(8);
                    accountName ??= r.GetString(9);
                    classId ??= r.GetString(10);
                    playerLevel = Math.Max(playerLevel, r.GetInt32(11));
                    classLevel = Math.Max(classLevel, r.GetInt32(12));
                    mode = r.GetInt32(13);
                    var engSec = Math.Max(1d, r.GetInt64(14) / 1000d);

                    if (seenEnc.Add(eid))
                    {
                        encounters++;
                        if (seenEnc.Count <= 100)
                        {
                            var mId = r.GetString(2);
                            var mName = catalog.MobName(mId, r.GetString(3));
                            timeline.Add(new PlayerTimelineEntryDto(
                                ts, "COMBAT", r.GetString(4),
                                $"戦闘: {mName} ({r.GetString(4)})",
                                $"時間 {r.GetInt64(5) / 1000d:0.1}秒",
                                mId, catalog.MobPath(mId)));
                        }
                    }

                    if (!r.IsDBNull(15))
                    {
                        var skId = r.GetString(15);
                        var stype = r.GetString(16);
                        var casts = r.GetInt32(17);
                        var hits = r.GetInt32(18);
                        var misses = r.GetInt32(19);
                        var dmg = r.GetDouble(20);
                        var pk = (pid, skId, stype);
                        perPartSkill.TryGetValue(pk, out var cur);
                        perPartSkill[pk] = (cur.TotalDmg + dmg, cur.Casts + casts, cur.Hits + hits, cur.Misses + misses, engSec);
                    }
                }

                foreach (var (pk, cur) in perPartSkill)
                {
                    if (cur.Casts == 0 && cur.Hits == 0 && cur.Misses == 0 && cur.TotalDmg <= 0d) continue;
                    var key = (pk.SkillId, pk.SourceType);
                    if (!playerSkillDps.TryGetValue(key, out var acc))
                        acc = (new List<double>(), 0);
                    acc.Dps.Add(cur.TotalDmg / cur.EngSec);
                    acc.Casts += cur.Casts;
                    playerSkillDps[key] = acc;
                }
            }

            // Challenge runs involving this player into timeline (exact accountId match via json_each)
            var challengeCount = 0;
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "r", includeMasterRev: false);
                var clauses = new List<string>();
                if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
                clauses.Add("EXISTS (SELECT 1 FROM json_each(r.participants_json) WHERE json_extract(value, '$.accountId') = $acc)");
                if (filter.ExcludeAdmin)
                    clauses.Add("NOT EXISTS (SELECT 1 FROM json_each(r.participants_json) WHERE COALESCE(json_extract(value, '$.characterMode'), 0) = 2)");
                cmd.CommandText = $"""
                    SELECT ts_utc, challenge_type, challenge_id, challenge_name, outcome, duration_ms, participants_json
                    FROM challenge_runs r
                    WHERE {string.Join(" AND ", clauses)}
                    ORDER BY ts_ms DESC
                    LIMIT 100
                    """;
                cmd.Parameters.AddWithValue("$acc", accountId);
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    challengeCount++;
                    var ts = r.GetString(0);
                    if (string.CompareOrdinal(ts, lastSeen) > 0) lastSeen = ts;
                    var ctype = r.GetString(1);
                    var cid = r.GetString(2);
                    var cname = catalog.ChallengeName(cid, r.GetString(3));
                    var outc = r.GetString(4);
                    var durSec = r.GetInt64(5) / 1000d;
                    if (mcid is null || accountName is null || classId is null)
                    {
                        try
                        {
                            using var pdoc = JsonDocument.Parse(r.GetString(6));
                            if (pdoc.RootElement.ValueKind == JsonValueKind.Array)
                            {
                                foreach (var el in pdoc.RootElement.EnumerateArray())
                                {
                                    if (el.ValueKind != JsonValueKind.Object) continue;
                                    if (!el.TryGetProperty("accountId", out var ae) || !string.Equals(ae.GetString(), accountId, StringComparison.OrdinalIgnoreCase))
                                        continue;
                                    userUuid ??= el.TryGetProperty("userUuid", out var u) ? u.GetString() : null;
                                    mcid ??= el.TryGetProperty("mcid", out var m) ? m.GetString() : null;
                                    accountName ??= el.TryGetProperty("accountName", out var n) ? n.GetString() : null;
                                    classId ??= el.TryGetProperty("classId", out var c) ? c.GetString() : null;
                                    if (playerLevel <= 1 && el.TryGetProperty("playerLevel", out var lv) && lv.TryGetInt32(out var lvv))
                                        playerLevel = Math.Max(1, lvv);
                                    break;
                                }
                            }
                        }
                        catch { }
                    }
                    timeline.Add(new PlayerTimelineEntryDto(
                        ts, "CHALLENGE", outc,
                        $"[{ctype}] {cname} ({outc})",
                        $"所要時間 {durSec:0.1}秒",
                        cid, catalog.ChallengePath(cid)));
                }
            }

            if (mcid is null && accountName is null && challengeCount == 0 && encounters == 0 && chatCount == 0) return null;

            // Global skill medians for comparison (grouped per participant_row_id, excluding castDenied-only rows)
            var globalMedians = new Dictionary<(string SkillId, string SourceType), double>();
            if (playerSkillDps.Count > 0)
            {
                using var cmd = conn.CreateCommand();
                var where = BuildCombatWhere(cmd, filter, "e", "p");
                cmd.CommandText = $"""
                    SELECT s.skill_id, s.source_type, SUM(s.total_damage) / max(1.0, p.engaged_ms / 1000.0)
                    FROM combat_sources s
                    JOIN combat_participants p ON p.id = s.participant_row_id
                    JOIN combat_encounters e ON e.id = s.encounter_row_id
                    {where}
                    GROUP BY s.participant_row_id, s.skill_id, s.source_type
                    HAVING SUM(s.casts) > 0 OR SUM(s.hits) > 0 OR SUM(s.misses) > 0 OR SUM(s.total_damage) > 0
                    """;
                var bucket = new Dictionary<(string, string), List<double>>();
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var key = (r.GetString(0), r.GetString(1));
                    if (!bucket.TryGetValue(key, out var list)) bucket[key] = list = [];
                    list.Add(r.GetDouble(2));
                }
                foreach (var kv in bucket) globalMedians[kv.Key] = Percentile(kv.Value, 0.5);
            }

            var skillComp = playerSkillDps
                .Select(kv =>
                {
                    var pMed = Round1(Percentile(kv.Value.Dps, 0.5));
                    var gMed = Round1(globalMedians.GetValueOrDefault((kv.Key.SkillId, kv.Key.SourceType), 0d));
                    return new PlayerSkillComparisonDto(
                        kv.Key.SkillId,
                        catalog.SkillName(kv.Key.SkillId, kv.Key.SourceType),
                        catalog.SkillPath(kv.Key.SkillId),
                        kv.Key.SourceType,
                        kv.Value.Dps.Count,
                        kv.Value.Casts,
                        pMed,
                        gMed,
                        gMed > 0d ? Round1(100d * pMed / gMed) : 100d);
                })
                .OrderByDescending(x => x.PlayerMedianDps)
                .ToArray();

            // Same-IP peer accounts (respecting current source/date filter)
            var peers = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            if (ipHashes.Count > 0)
            {
                foreach (var hash in ipHashes)
                {
                    using var cmd = conn.CreateCommand();
                    var where = BuildSimpleWhere(cmd, filter, "a", includeMasterRev: false);
                    var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                    cmd.CommandText = $"SELECT DISTINCT COALESCE(NULLIF(account_name, ''), NULLIF(mcid, '')) FROM activity_events a {extra} ip_hash = $ip AND coalesce(account_id,'') != $acc";
                    cmd.Parameters.AddWithValue("$ip", hash);
                    cmd.Parameters.AddWithValue("$acc", accountId);
                    using var r = cmd.ExecuteReader();
                    while (r.Read())
                    {
                        if (!r.IsDBNull(0))
                        {
                            var name = r.GetString(0);
                            if (!string.IsNullOrWhiteSpace(name)) peers.Add(name);
                        }
                    }
                }
            }

            var summary = new TelemetryPlayerListItemDto(
                accountId, userUuid, mcid ?? "", accountName ?? mcid ?? accountId,
                classId, classId is null ? null : catalog.ClassName(classId),
                playerLevel, classLevel, mode, lastSeen,
                encounters, challengeCount, deaths, chatCount, trades);

            var sortedTimeline = timeline.OrderByDescending(t => t.TimestampUtc, StringComparer.Ordinal).Take(300).ToArray();
            return new TelemetryPlayerDossierResponse(summary, latestBuild, sortedTimeline, skillComp, peers.ToArray());
        }, token);
    }

    public async Task<TelemetryTradesResponse> GetTradesAsync(
        TelemetryFilter filter, string? query, long? minGold, string? sort, int page, int pageSize, CancellationToken token)
    {
        var catalog = await masterLookup.GetCatalogAsync(token);
        var safePage = Math.Max(1, page);
        var safeSize = Math.Clamp(pageSize, 10, 100);

        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            using var cmd = conn.CreateCommand();
            var where = BuildSimpleWhere(cmd, filter, "a", includeMasterRev: false);
            var clauses = new List<string> { "a.event_type = 'TRADE'" };
            if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
            if (minGold is > 0)
            {
                clauses.Add("a.gold >= $minGold");
                cmd.Parameters.AddWithValue("$minGold", minGold.Value);
            }
            if (!string.IsNullOrWhiteSpace(query))
            {
                clauses.Add("(lower(coalesce(a.mcid,'')) LIKE $q ESCAPE '\\' OR lower(coalesce(a.account_name,'')) LIKE $q ESCAPE '\\' OR lower(coalesce(a.target_mcid,'')) LIKE $q ESCAPE '\\' OR lower(coalesce(a.target_account_name,'')) LIKE $q ESCAPE '\\' OR lower(a.payload_json) LIKE $q ESCAPE '\\')");
                cmd.Parameters.AddWithValue("$q", "%" + EscapeLikePattern(query.Trim().ToLowerInvariant()) + "%");
            }
            var order = string.Equals(sort, "gold", StringComparison.OrdinalIgnoreCase)
                ? "a.gold DESC, a.ts_ms DESC"
                : "a.ts_ms DESC";

            cmd.CommandText = $"""
                SELECT a.id, a.source_id, a.ts_utc, a.ref_id, a.account_id, a.mcid, a.account_name,
                       a.target_account_id, a.target_mcid, a.target_account_name, a.gold, a.payload_json
                FROM activity_events a
                WHERE {string.Join(" AND ", clauses)}
                ORDER BY {order}
                """;

            var all = new List<TelemetryTradeDto>();
            long totalGold = 0;
            using var r = cmd.ExecuteReader();
            while (r.Read())
            {
                var gold = r.GetInt64(10);
                totalGold += gold;
                var items = ParseTradeItems(r.GetString(11), catalog);
                all.Add(new TelemetryTradeDto(
                    r.GetInt64(0), r.GetString(1), r.GetString(2),
                    r.IsDBNull(3) ? null : r.GetString(3),
                    r.IsDBNull(4) ? null : r.GetString(4),
                    r.IsDBNull(5) ? "" : r.GetString(5),
                    r.IsDBNull(6) ? "" : r.GetString(6),
                    r.IsDBNull(7) ? null : r.GetString(7),
                    r.IsDBNull(8) ? "" : r.GetString(8),
                    r.IsDBNull(9) ? "" : r.GetString(9),
                    gold, items));
            }

            var paged = all.Skip((safePage - 1) * safeSize).Take(safeSize).ToArray();
            return new TelemetryTradesResponse(all.Count, safePage, safeSize, totalGold, paged);
        }, token);
    }

    public async Task<TelemetrySameIpResponse> GetSameIpClustersAsync(TelemetryFilter filter, CancellationToken token)
    {
        return await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            var byHash = new Dictionary<string, Dictionary<string, (string? AccId, string Mcid, string Name, int Logins, string First, string Last)>>(StringComparer.OrdinalIgnoreCase);

            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "a", includeMasterRev: false);
                var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                cmd.CommandText = $"""
                    SELECT ip_hash, user_uuid, account_id, mcid, account_name, ts_utc
                    FROM activity_events a
                    {extra} event_type = 'SESSION_LOGIN' AND ip_hash IS NOT NULL AND ip_hash != ''
                    """;
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var hash = r.GetString(0);
                    var uuid = r.IsDBNull(1) ? "" : r.GetString(1);
                    if (string.IsNullOrEmpty(uuid)) continue;
                    var acc = r.IsDBNull(2) ? null : r.GetString(2);
                    var mcid = r.IsDBNull(3) ? "" : r.GetString(3);
                    var name = r.IsDBNull(4) ? mcid : r.GetString(4);
                    var ts = r.GetString(5);

                    if (!byHash.TryGetValue(hash, out var users))
                        byHash[hash] = users = new Dictionary<string, (string?, string, string, int, string, string)>(StringComparer.OrdinalIgnoreCase);
                    if (!users.TryGetValue(uuid, out var cur))
                        users[uuid] = (acc, mcid, name, 1, ts, ts);
                    else
                        users[uuid] = (acc ?? cur.AccId, string.IsNullOrEmpty(mcid) ? cur.Mcid : mcid,
                            string.IsNullOrEmpty(name) ? cur.Name : name,
                            cur.Logins + 1,
                            string.CompareOrdinal(ts, cur.First) < 0 ? ts : cur.First,
                            string.CompareOrdinal(ts, cur.Last) > 0 ? ts : cur.Last);
                }
            }

            // Count internal trades between users inside multi-account clusters
            var tradePairs = new List<(string FromUuid, string ToUuid)>();
            using (var cmd = conn.CreateCommand())
            {
                var where = BuildSimpleWhere(cmd, filter, "a", includeMasterRev: false);
                var extra = string.IsNullOrEmpty(where) ? "WHERE" : where + " AND";
                cmd.CommandText = $"SELECT user_uuid, target_user_uuid FROM activity_events a {extra} event_type = 'TRADE'";
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    if (!r.IsDBNull(0) && !r.IsDBNull(1))
                        tradePairs.Add((r.GetString(0), r.GetString(1)));
                }
            }

            var clusters = byHash
                .Where(kv => kv.Value.Count >= 2)
                .Select(kv =>
                {
                    var userSet = kv.Value.Keys.ToHashSet(StringComparer.OrdinalIgnoreCase);
                    var internalTrades = tradePairs.Count(p => userSet.Contains(p.FromUuid) && userSet.Contains(p.ToUuid));
                    var first = kv.Value.Values.Min(v => v.First) ?? "";
                    var last = kv.Value.Values.Max(v => v.Last) ?? "";
                    var accounts = kv.Value.Select(u => new SameIpAccountDto(
                        u.Key, u.Value.AccId, u.Value.Mcid, u.Value.Name, u.Value.Logins, u.Value.Last))
                        .OrderByDescending(a => a.LastSeenUtc, StringComparer.Ordinal).ToArray();
                    var shortHash = kv.Key.Length > 10 ? kv.Key[..10] : kv.Key;
                    return new SameIpClusterDto(shortHash, accounts.Length, first, last, internalTrades, accounts);
                })
                .OrderByDescending(c => c.InternalTradeCount)
                .ThenByDescending(c => c.AccountCount)
                .ThenByDescending(c => c.LastSeenUtc, StringComparer.Ordinal)
                .ToArray();

            return new TelemetrySameIpResponse(clusters);
        }, token);
    }

    // =========================================================================
    // Internal Aggregation & Helper Methods
    // =========================================================================

    private sealed class SkillCombatAcc
    {
        public int Encounters;
        public int Casts;
        public int CastDenied;
        public int Hits;
        public int Misses;
        public int Crits;
        public int SuperCrits;
        public double TotalDamage;
        public long CastTimeMs;
        public double ResourceSpent;
        public HashSet<string> UniqueUsers { get; } = new(StringComparer.OrdinalIgnoreCase);
        public List<double> DpsValues { get; } = [];
        public List<double> PlayerLevels { get; } = [];
    }

    private sealed class MatrixAcc(string classId, string mobId, string mobName, int mobLevel, bool isBoss)
    {
        public string ClassId { get; } = classId;
        public string MobId { get; } = mobId;
        public string MobName { get; } = mobName;
        public int MobLevel { get; } = mobLevel;
        public bool IsBoss { get; } = isBoss;
        public int Encounters;
        public int Wins;
        public int TotalDeaths;
        public List<double> TotalDpsValues { get; } = [];
        public List<double> TtkValues { get; } = [];
    }

    private sealed class CombatAggregateResult
    {
        public Dictionary<(string ClassId, string SkillId, string SourceType), SkillCombatAcc> Skills { get; } = new();
        public Dictionary<string, double> TotalDamageByClass { get; } = new(StringComparer.OrdinalIgnoreCase);
        public Dictionary<(string ClassId, string MobId), MatrixAcc> ClassMobMatrix { get; } = new();
        public List<double> PlayerLevels { get; } = [];
    }

    private static CombatAggregateResult AggregateCombat(
        SqliteConnection conn,
        TelemetryFilter filter,
        string? mobId,
        string? classId,
        string? contextType,
        int? maxLevelDiff,
        string? partyBucket)
    {
        var result = new CombatAggregateResult();
        using var cmd = conn.CreateCommand();
        var where = BuildCombatWhere(cmd, filter, "e", "p");
        var clauses = new List<string>();
        if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
        if (!string.IsNullOrWhiteSpace(mobId))
        {
            clauses.Add("e.mob_id = $mobId");
            cmd.Parameters.AddWithValue("$mobId", mobId);
        }
        if (!string.IsNullOrWhiteSpace(classId))
        {
            clauses.Add("p.class_id = $classId");
            cmd.Parameters.AddWithValue("$classId", classId);
        }
        if (!string.IsNullOrWhiteSpace(contextType) && !string.Equals(contextType, "ALL", StringComparison.OrdinalIgnoreCase))
        {
            clauses.Add("e.context_type = $ctxType");
            cmd.Parameters.AddWithValue("$ctxType", contextType.ToUpperInvariant());
        }
        if (maxLevelDiff is >= 0)
        {
            clauses.Add("(e.mob_level <= 0 OR abs(p.player_level - e.mob_level) <= $lvDiff)");
            cmd.Parameters.AddWithValue("$lvDiff", maxLevelDiff.Value);
        }
        if (string.Equals(partyBucket, "SOLO", StringComparison.OrdinalIgnoreCase))
            clauses.Add("e.party_size <= 1");
        else if (string.Equals(partyBucket, "SMALL", StringComparison.OrdinalIgnoreCase))
            clauses.Add("e.party_size BETWEEN 2 AND 4");
        else if (string.Equals(partyBucket, "LARGE", StringComparison.OrdinalIgnoreCase))
            clauses.Add("e.party_size >= 5");

        var whereSql = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
        cmd.CommandText = $"""
            SELECT p.id, p.account_id, p.class_id, p.player_level, p.engaged_ms, p.deaths,
                   e.mob_id, e.mob_name, e.mob_level, e.is_boss, e.outcome, e.duration_ms,
                   s.source_type, s.skill_id, s.casts, s.cast_denied, s.hits, s.misses,
                   s.crits, s.super_crits, s.total_damage, s.cast_time_ms, s.resource_spent
            FROM combat_participants p
            JOIN combat_encounters e ON e.id = p.encounter_row_id
            LEFT JOIN combat_sources s ON s.participant_row_id = p.id
            {whereSql}
            """;

        var participantTotals = new Dictionary<long, (string ClassId, string MobId, string MobName, int MobLevel, bool IsBoss, bool Win, double DurationSec, double EngagedSec, int Deaths, double TotalDamage)>();
        // 同一戦闘・同一参加者の同スキル複数行（シジル切替・castDenied 分離など）を 1 標本へ合算する。
        var perParticipantSkill = new Dictionary<(long Pid, string ClassId, string SkillId, string SourceType), (string AccId, int PlayerLevel, double EngagedSec, int Casts, int Denied, int Hits, int Misses, int Crits, int SuperCrits, double TotalDmg, long CastTimeMs, double ResSpent)>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            var pid = r.GetInt64(0);
            var accId = r.GetString(1);
            var cls = r.GetString(2);
            var plv = r.GetInt32(3);
            var engSec = Math.Max(1d, r.GetInt64(4) / 1000d);
            var deaths = r.GetInt32(5);
            var mId = r.GetString(6);
            var mName = r.GetString(7);
            var mLv = r.GetInt32(8);
            var isBoss = r.GetInt32(9) != 0;
            var outcome = r.GetString(10);
            var durSec = Math.Max(0.1d, r.GetInt64(11) / 1000d);
            var win = outcome is "KILL" or "VICTORY";

            if (!participantTotals.TryGetValue(pid, out var pt))
            {
                result.PlayerLevels.Add(plv);
                pt = (cls, mId, mName, mLv, isBoss, win, durSec, engSec, deaths, 0d);
            }

            if (!r.IsDBNull(13))
            {
                var stype = r.GetString(12);
                var skId = r.GetString(13);
                var casts = r.GetInt32(14);
                var denied = r.GetInt32(15);
                var hits = r.GetInt32(16);
                var misses = r.GetInt32(17);
                var crits = r.GetInt32(18);
                var scrits = r.GetInt32(19);
                var totalDmg = r.GetDouble(20);
                var castTimeMs = r.GetInt64(21);
                var resSpent = r.GetDouble(22);

                pt.TotalDamage += totalDmg;
                result.TotalDamageByClass[cls] = result.TotalDamageByClass.GetValueOrDefault(cls) + totalDmg;

                var pKey = (pid, cls, skId, stype);
                if (!perParticipantSkill.TryGetValue(pKey, out var cur))
                    cur = (accId, plv, engSec, 0, 0, 0, 0, 0, 0, 0d, 0L, 0d);
                perParticipantSkill[pKey] = (
                    cur.AccId,
                    cur.PlayerLevel,
                    cur.EngagedSec,
                    cur.Casts + casts,
                    cur.Denied + denied,
                    cur.Hits + hits,
                    cur.Misses + misses,
                    cur.Crits + crits,
                    cur.SuperCrits + scrits,
                    cur.TotalDmg + totalDmg,
                    cur.CastTimeMs + castTimeMs,
                    cur.ResSpent + resSpent);
            }

            participantTotals[pid] = pt;
        }

        foreach (var (pKey, g) in perParticipantSkill)
        {
            var key = (pKey.ClassId, pKey.SkillId, pKey.SourceType);
            if (!result.Skills.TryGetValue(key, out var skAcc))
                result.Skills[key] = skAcc = new SkillCombatAcc();
            skAcc.CastDenied += g.Denied;
            // cast_denied のみ（実発動・命中・ミス・ダメージすべて 0）の行は DPS 標本・戦闘数へ混入させない。
            if (g.Casts == 0 && g.Hits == 0 && g.Misses == 0 && g.TotalDmg <= 0d)
                continue;
            skAcc.Encounters++;
            skAcc.Casts += g.Casts;
            skAcc.Hits += g.Hits;
            skAcc.Misses += g.Misses;
            skAcc.Crits += g.Crits;
            skAcc.SuperCrits += g.SuperCrits;
            skAcc.TotalDamage += g.TotalDmg;
            skAcc.CastTimeMs += g.CastTimeMs;
            skAcc.ResourceSpent += g.ResSpent;
            skAcc.UniqueUsers.Add(g.AccId);
            skAcc.DpsValues.Add(g.TotalDmg / g.EngagedSec);
            skAcc.PlayerLevels.Add(g.PlayerLevel);
        }

        foreach (var pt in participantTotals.Values)
        {
            var mKey = (pt.ClassId, pt.MobId);
            if (!result.ClassMobMatrix.TryGetValue(mKey, out var mAcc))
                result.ClassMobMatrix[mKey] = mAcc = new MatrixAcc(pt.ClassId, pt.MobId, pt.MobName, pt.MobLevel, pt.IsBoss);
            mAcc.Encounters++;
            if (pt.Win) mAcc.Wins++;
            mAcc.TotalDeaths += pt.Deaths;
            mAcc.TotalDpsValues.Add(pt.TotalDamage / pt.EngagedSec);
            if (pt.Win) mAcc.TtkValues.Add(pt.DurationSec);
        }

        return result;
    }

    private sealed class AdoptionData
    {
        public Dictionary<string, int> ActivePlayersByClass { get; } = new(StringComparer.OrdinalIgnoreCase);
        public Dictionary<(string ClassId, string SkillId), int> LearnedByClassSkill { get; } = new();
        public Dictionary<(string ClassId, string SkillId), int> EquippedByClassSkill { get; } = new();
    }

    private static AdoptionData QuerySkillAdoption(SqliteConnection conn, TelemetryFilter filter)
    {
        var data = new AdoptionData();
        using var cmd = conn.CreateCommand();
        var where = BuildSimpleWhere(cmd, filter, "s", includeMasterRev: true);
        var clauses = new List<string>();
        if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
        if (filter.ExcludeAdmin) clauses.Add("s.character_mode != 2");
        var whereSql = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";

        // Latest snapshot per (account_id, class_id) in range
        cmd.CommandText = $"""
            SELECT account_id, class_id, learned_skills_json, active_ring_json, left_click_skill, passive_slots_json, ts_ms
            FROM player_snapshots s
            {whereSql}
            ORDER BY ts_ms DESC
            """;

        var latestByAccClass = new HashSet<(string Acc, string Cls)>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            var acc = r.GetString(0);
            var cls = r.GetString(1);
            if (!latestByAccClass.Add((acc, cls))) continue;

            data.ActivePlayersByClass[cls] = data.ActivePlayersByClass.GetValueOrDefault(cls) + 1;
            var learned = ParseLearnedSkillIds(r.GetString(2));
            foreach (var sk in learned)
                data.LearnedByClassSkill[(cls, sk)] = data.LearnedByClassSkill.GetValueOrDefault((cls, sk)) + 1;

            var equipped = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var sk in ParseStringList(r.GetString(3))) equipped.Add(sk);
            if (!r.IsDBNull(4) && !string.IsNullOrWhiteSpace(r.GetString(4))) equipped.Add(r.GetString(4));
            foreach (var sk in ParseStringList(r.GetString(5))) equipped.Add(sk);
            foreach (var sk in equipped)
                data.EquippedByClassSkill[(cls, sk)] = data.EquippedByClassSkill.GetValueOrDefault((cls, sk)) + 1;
        }
        return data;
    }

    private static Dictionary<(string ClassId, string SkillId), (int Casts, HashSet<string> Users)> QueryUtilitySkillCasts(
        SqliteConnection conn, TelemetryFilter filter)
    {
        var map = new Dictionary<(string, string), (int, HashSet<string>)>();
        using var cmd = conn.CreateCommand();
        var where = BuildSimpleWhere(cmd, filter, "a", includeMasterRev: true);
        var clauses = new List<string> { "a.event_type = 'SKILL_CAST'", "a.ref_id IS NOT NULL", "a.class_id IS NOT NULL" };
        if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
        if (filter.ExcludeAdmin) clauses.Add("a.character_mode != 2");
        cmd.CommandText = $"""
            SELECT a.class_id, a.ref_id, a.account_id
            FROM activity_events a
            WHERE {string.Join(" AND ", clauses)}
            """;
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            var key = (r.GetString(0), r.GetString(1));
            var acc = r.IsDBNull(2) ? "" : r.GetString(2);
            if (!map.TryGetValue(key, out var cur))
                cur = (0, new HashSet<string>(StringComparer.OrdinalIgnoreCase));
            cur.Item1++;
            if (!string.IsNullOrEmpty(acc)) cur.Item2.Add(acc);
            map[key] = cur;
        }
        return map;
    }

    private static IReadOnlyList<TelemetryMobOption> QueryMobOptions(
        SqliteConnection conn, TelemetryFilter filter, TelemetryMasterLookupService.Catalog catalog)
    {
        using var cmd = conn.CreateCommand();
        var where = BuildSimpleWhere(cmd, filter, "e", includeMasterRev: false);
        var clauses = new List<string>();
        if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
        if (filter.ExcludeDummy) clauses.Add("e.context_type != 'DUMMY'");
        var whereSql = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
        cmd.CommandText = $"""
            SELECT e.mob_id, MAX(e.mob_name), MAX(e.mob_level), MAX(e.is_boss), COUNT(*)
            FROM combat_encounters e
            {whereSql}
            GROUP BY e.mob_id
            ORDER BY COUNT(*) DESC
            LIMIT 200
            """;
        var list = new List<TelemetryMobOption>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            var mId = r.GetString(0);
            list.Add(new TelemetryMobOption(
                mId,
                catalog.MobName(mId, r.IsDBNull(1) ? null : r.GetString(1)),
                catalog.MobPath(mId),
                r.GetInt32(2),
                r.GetInt32(3) != 0,
                r.GetInt32(4)));
        }
        return list;
    }

    private static IReadOnlyList<TelemetryRevisionInfo> QueryRevisions(SqliteConnection conn, TelemetryFilter filter)
    {
        using var cmd = conn.CreateCommand();
        var clauses = new List<string> { "master_rev IS NOT NULL", "master_rev != ''" };
        if (!string.IsNullOrWhiteSpace(filter.SourceId))
        {
            clauses.Add("source_id = $src");
            cmd.Parameters.AddWithValue("$src", filter.SourceId);
        }
        cmd.CommandText = $"""
            SELECT master_rev, MIN(date_jst), MAX(date_jst), COUNT(*)
            FROM combat_encounters
            WHERE {string.Join(" AND ", clauses)}
            GROUP BY master_rev
            ORDER BY MAX(date_jst) DESC
            LIMIT 30
            """;
        var list = new List<TelemetryRevisionInfo>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            list.Add(new TelemetryRevisionInfo(r.GetString(0), r.GetString(1), r.GetString(2), r.GetInt32(3)));
        }
        return list;
    }

    private static IReadOnlyList<MobLethalityDto> QueryMobLethality(
        SqliteConnection conn, TelemetryFilter filter, TelemetryMasterLookupService.Catalog catalog)
    {
        var map = new Dictionary<string, (string Name, int Level, int Deaths, double Damage, int Encs, Dictionary<string, int> VictimClasses)>(StringComparer.OrdinalIgnoreCase);

        using (var cmd = conn.CreateCommand())
        {
            var where = BuildCombatWhere(cmd, filter, "e", "p");
            cmd.CommandText = $"""
                SELECT e.mob_id, e.mob_name, e.mob_level, p.class_id, p.damage_taken, p.deaths
                FROM combat_participants p
                JOIN combat_encounters e ON e.id = p.encounter_row_id
                {where}
                """;
            using var r = cmd.ExecuteReader();
            while (r.Read())
            {
                var mId = r.GetString(0);
                var mName = r.GetString(1);
                var mLv = r.GetInt32(2);
                var cls = r.GetString(3);
                var taken = r.GetDouble(4);
                var deaths = r.GetInt32(5);
                if (!map.TryGetValue(mId, out var cur))
                    cur = (mName, mLv, 0, 0d, 0, new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase));
                cur.Deaths += deaths;
                cur.Damage += taken;
                cur.Encs++;
                if (deaths > 0) cur.VictimClasses[cls] = cur.VictimClasses.GetValueOrDefault(cls) + deaths;
                map[mId] = cur;
            }
        }

        // Also include PLAYER_DEATH activity_events (separately aggregated so deaths are neither capped at 1 nor double-counted)
        var actDeaths = new Dictionary<string, (int Deaths, Dictionary<string, int> VictimClasses)>(StringComparer.OrdinalIgnoreCase);
        using (var cmd = conn.CreateCommand())
        {
            var where = BuildSimpleWhere(cmd, filter, "a", includeMasterRev: true);
            var clauses = new List<string> { "a.event_type = 'PLAYER_DEATH'", "a.ref_id IS NOT NULL", "a.ref_id != ''" };
            if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
            if (filter.ExcludeAdmin) clauses.Add("a.character_mode != 2");
            cmd.CommandText = $"""
                SELECT ref_id, class_id
                FROM activity_events a
                WHERE {string.Join(" AND ", clauses)}
                """;
            using var r = cmd.ExecuteReader();
            while (r.Read())
            {
                var mId = r.GetString(0);
                var cls = r.IsDBNull(1) ? "unknown" : r.GetString(1);
                if (!actDeaths.TryGetValue(mId, out var aCur))
                    aCur = (0, new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase));
                aCur.Deaths++;
                aCur.VictimClasses[cls] = aCur.VictimClasses.GetValueOrDefault(cls) + 1;
                actDeaths[mId] = aCur;
            }
        }

        foreach (var (mId, aCur) in actDeaths)
        {
            if (!map.TryGetValue(mId, out var cur))
            {
                map[mId] = (mId, 0, aCur.Deaths, 0d, 0, aCur.VictimClasses);
            }
            else if (aCur.Deaths > cur.Deaths)
            {
                map[mId] = (cur.Name, cur.Level, aCur.Deaths, cur.Damage, cur.Encs, aCur.VictimClasses);
            }
        }

        return map
            .Where(kv => kv.Value.Deaths > 0 || kv.Value.Damage > 0)
            .OrderByDescending(kv => kv.Value.Deaths)
            .ThenByDescending(kv => kv.Value.Damage)
            .Take(40)
            .Select(kv =>
            {
                var topClass = kv.Value.VictimClasses.Count > 0
                    ? catalog.ClassName(kv.Value.VictimClasses.OrderByDescending(c => c.Value).First().Key)
                    : "—";
                return new MobLethalityDto(
                    kv.Key, catalog.MobName(kv.Key, kv.Value.Name), catalog.MobPath(kv.Key),
                    kv.Value.Level, kv.Value.Deaths, Round1(kv.Value.Damage), kv.Value.Encs, topClass);
            })
            .ToArray();
    }

    private static (string Flag, string Reason) ClassifySkillStatus(
        int encounters, int uniqueUsers, int casts, int minSamples,
        double? peerRatioPct, double? targetRatioPct, double sharePct, double learnPct, string sourceType)
    {
        if (casts == 0 && encounters == 0)
            return ("UNUSED", "使用回数 0");
        if (encounters < Math.Max(1, minSamples))
            return ("LOW_SAMPLE", $"標本不足（{encounters}戦 / {uniqueUsers}人）");
        if (targetRatioPct >= 130d)
            return ("OP", $"設計基準 DPS の {targetRatioPct:0.#}%（上限130%超過）");
        if (peerRatioPct >= 135d)
            return ("OP", $"同敵スキル中央値の {peerRatioPct:0.#}%（突出）");
        if (string.Equals(sourceType, "SKILL", StringComparison.OrdinalIgnoreCase) && sharePct >= 65d)
            return ("OP", $"総ダメージ寄与 {sharePct:0.#}%（単一スキル依存過多）");
        if (peerRatioPct is > 0d and <= 60d)
            return ("UNDERPERFORMING", $"同敵スキル中央値の {peerRatioPct:0.#}%（火力不足候補）");
        if (learnPct is > 0d and < 5d && uniqueUsers <= 2)
            return ("LOW_SAMPLE", $"採用率低（習得 {learnPct:0.#}%）");
        return ("NORMAL", "適正範囲");
    }

    private static string BuildCombatWhere(SqliteCommand cmd, TelemetryFilter filter, string encAlias, string partAlias)
    {
        var clauses = new List<string>();
        if (!string.IsNullOrWhiteSpace(filter.SourceId))
        {
            clauses.Add($"{encAlias}.source_id = $cSrc");
            cmd.Parameters.AddWithValue("$cSrc", filter.SourceId);
        }
        if (!string.IsNullOrWhiteSpace(filter.FromDate))
        {
            clauses.Add($"{encAlias}.date_jst >= $cFrom");
            cmd.Parameters.AddWithValue("$cFrom", filter.FromDate);
        }
        if (!string.IsNullOrWhiteSpace(filter.ToDate))
        {
            clauses.Add($"{encAlias}.date_jst <= $cTo");
            cmd.Parameters.AddWithValue("$cTo", filter.ToDate);
        }
        if (!string.IsNullOrWhiteSpace(filter.MasterRev))
        {
            clauses.Add($"{encAlias}.master_rev = $cRev");
            cmd.Parameters.AddWithValue("$cRev", filter.MasterRev);
        }
        if (filter.ExcludeDummy)
            clauses.Add($"{encAlias}.context_type != 'DUMMY'");
        if (filter.ExcludeAdmin)
            clauses.Add($"{partAlias}.character_mode != 2");
        return clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
    }

    private static string BuildSimpleWhere(SqliteCommand cmd, TelemetryFilter filter, string alias, bool includeMasterRev)
    {
        var clauses = new List<string>();
        if (!string.IsNullOrWhiteSpace(filter.SourceId))
        {
            clauses.Add($"{alias}.source_id = $sSrc");
            cmd.Parameters.AddWithValue("$sSrc", filter.SourceId);
        }
        if (!string.IsNullOrWhiteSpace(filter.FromDate))
        {
            clauses.Add($"{alias}.date_jst >= $sFrom");
            cmd.Parameters.AddWithValue("$sFrom", filter.FromDate);
        }
        if (!string.IsNullOrWhiteSpace(filter.ToDate))
        {
            clauses.Add($"{alias}.date_jst <= $sTo");
            cmd.Parameters.AddWithValue("$sTo", filter.ToDate);
        }
        if (includeMasterRev && !string.IsNullOrWhiteSpace(filter.MasterRev))
        {
            clauses.Add($"{alias}.master_rev = $sRev");
            cmd.Parameters.AddWithValue("$sRev", filter.MasterRev);
        }
        return clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
    }

    internal sealed record ParsedDiscordQuery(
        string? FromUser,
        string? ToUser,
        string? Channel,
        string? WorldId,
        string? BeforeDate,
        string? AfterDate,
        IReadOnlyList<string> Terms);

    internal static ParsedDiscordQuery ParseDiscordQuery(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw))
            return new ParsedDiscordQuery(null, null, null, null, null, null, []);

        string? from = null, to = null, channel = null, world = null, before = null, after = null;
        var terms = new List<string>();

        foreach (Match m in DiscordOperatorRegex.Matches(raw))
        {
            if (m.Groups["key"].Success)
            {
                var key = m.Groups["key"].Value.ToLowerInvariant();
                var val = m.Groups["qval"].Success ? m.Groups["qval"].Value : m.Groups["val"].Value;
                switch (key)
                {
                    case "from": from = val; break;
                    case "to": to = val; break;
                    case "world": world = val; break;
                    case "before": before = val; break;
                    case "after": after = val; break;
                    case "in":
                        channel = val.ToLowerInvariant() switch
                        {
                            "global" or "all_chat" or "server" or "全体" => "GLOBAL",
                            "party" or "pt" or "パーティ" => "PARTY",
                            "whisper" or "dm" or "msg" or "ささやき" => "WHISPER",
                            "item" or "item_share" or "アイテム" => "ITEM_SHARE",
                            "announce" or "admin" or "admin_announce" or "運営" => "ADMIN_ANNOUNCE",
                            "system" or "sys" or "システム" => "SYSTEM",
                            "command" or "cmd" or "コマンド" => "COMMAND",
                            _ => val.ToUpperInvariant()
                        };
                        break;
                }
            }
            else
            {
                var term = m.Groups["phrase"].Success ? m.Groups["phrase"].Value : m.Groups["word"].Value;
                if (!string.IsNullOrWhiteSpace(term)) terms.Add(term);
            }
        }

        return new ParsedDiscordQuery(from, to, channel, world, before, after, terms);
    }

    private static string EscapeFtsLiteral(string term)
        => "\"" + term.Replace("\"", "\"\"") + "\"";

    private static string EscapeLikePattern(string raw)
        => raw.Replace("\\", "\\\\").Replace("%", "\\%").Replace("_", "\\_");

    private static IReadOnlyList<ChatMessageDto> ReadChatMessages(SqliteCommand cmd, TelemetryMasterLookupService.Catalog catalog)
    {
        var list = new List<ChatMessageDto>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            var clsId = r.IsDBNull(12) ? null : r.GetString(12);
            list.Add(new ChatMessageDto(
                r.GetInt64(0),
                r.IsDBNull(1) ? null : r.GetString(1),
                r.GetString(2),
                r.GetString(3),
                r.GetString(4),
                r.GetString(5),
                r.GetString(6),
                r.IsDBNull(7) ? null : r.GetString(7),
                r.IsDBNull(8) ? null : r.GetString(8),
                r.IsDBNull(9) ? null : r.GetString(9),
                r.IsDBNull(10) ? null : r.GetString(10),
                r.IsDBNull(11) ? null : r.GetString(11),
                clsId,
                clsId is null ? null : catalog.ClassName(clsId),
                r.IsDBNull(13) ? null : r.GetInt32(13),
                r.GetInt32(14) != 0,
                ParseRecipients(r.GetString(15)),
                r.GetString(16),
                r.IsDBNull(17) ? null : r.GetString(17)));
        }
        return list;
    }

    private static IReadOnlyList<ChatRecipientDto> ParseRecipients(string json)
    {
        if (string.IsNullOrWhiteSpace(json) || json == "[]") return [];
        try
        {
            using var doc = JsonDocument.Parse(json);
            if (doc.RootElement.ValueKind != JsonValueKind.Array) return [];
            var list = new List<ChatRecipientDto>();
            foreach (var el in doc.RootElement.EnumerateArray())
            {
                if (el.ValueKind != JsonValueKind.Object) continue;
                list.Add(new ChatRecipientDto(
                    el.TryGetProperty("userUuid", out var u) ? u.GetString() : null,
                    el.TryGetProperty("accountId", out var a) ? a.GetString() : null,
                    el.TryGetProperty("mcid", out var m) ? (m.GetString() ?? "") : "",
                    el.TryGetProperty("accountName", out var n) ? n.GetString() : null));
            }
            return list;
        }
        catch { return []; }
    }

    private static IReadOnlyList<ChallengeParticipantDto> ParseChallengeParticipants(
        string json, double durationSec, TelemetryMasterLookupService.Catalog catalog)
    {
        if (string.IsNullOrWhiteSpace(json) || json == "[]") return [];
        try
        {
            using var doc = JsonDocument.Parse(json);
            if (doc.RootElement.ValueKind != JsonValueKind.Array) return [];
            var raw = new List<(string? Uuid, string? Acc, string? Mcid, string? Name, string? Cls, int? Lv, double Dmg, double Taken, double Heal, int Deaths, double? Dist, int? Samples, bool Left)>();
            double totalDmg = 0;
            foreach (var el in doc.RootElement.EnumerateArray())
            {
                if (el.ValueKind != JsonValueKind.Object) continue;
                var dmg = el.TryGetProperty("damageDealt", out var d) && d.TryGetDouble(out var dv) ? dv : 0d;
                totalDmg += dmg;
                raw.Add((
                    el.TryGetProperty("userUuid", out var u) ? u.GetString() : null,
                    el.TryGetProperty("accountId", out var a) ? a.GetString() : null,
                    el.TryGetProperty("mcid", out var m) ? m.GetString() : null,
                    el.TryGetProperty("accountName", out var n) ? n.GetString() : null,
                    el.TryGetProperty("classId", out var c) ? c.GetString() : null,
                    el.TryGetProperty("playerLevel", out var lv) && lv.TryGetInt32(out var lvv) ? lvv : null,
                    dmg,
                    el.TryGetProperty("damageTaken", out var tk) && tk.TryGetDouble(out var tkv) ? tkv : 0d,
                    el.TryGetProperty("healingDone", out var hl) && hl.TryGetDouble(out var hlv) ? hlv : 0d,
                    el.TryGetProperty("deaths", out var dt) && dt.TryGetInt32(out var dtv) ? dtv : 0,
                    el.TryGetProperty("distanceMeters", out var dm) && dm.TryGetDouble(out var dmv) ? Round1(dmv) : null,
                    el.TryGetProperty("movementSamples", out var ms) && ms.TryGetInt32(out var msv) ? msv : null,
                    el.TryGetProperty("leftEarly", out var le) && le.ValueKind == JsonValueKind.True));
            }
            var effSec = Math.Max(1d, durationSec);
            return raw.Select(p => new ChallengeParticipantDto(
                p.Uuid, p.Acc, p.Mcid, p.Name, p.Cls, p.Cls is null ? null : catalog.ClassName(p.Cls), p.Lv,
                Round1(p.Dmg), Round1(p.Dmg / effSec),
                totalDmg > 0d ? Round1(100d * p.Dmg / totalDmg) : 0d,
                Round1(p.Taken), Round1(p.Heal), p.Deaths, p.Dist, p.Samples, p.Left))
                .OrderByDescending(p => p.DamageDealt).ToArray();
        }
        catch { return []; }
    }

    private static IReadOnlyList<TelemetryTradeItemDto> ParseTradeItems(string payloadJson, TelemetryMasterLookupService.Catalog catalog)
    {
        try
        {
            using var doc = JsonDocument.Parse(payloadJson);
            if (!doc.RootElement.TryGetProperty("items", out var arr) || arr.ValueKind != JsonValueKind.Array)
                return [];
            var list = new List<TelemetryTradeItemDto>();
            foreach (var el in arr.EnumerateArray())
            {
                if (el.ValueKind != JsonValueKind.Object) continue;
                var id = el.TryGetProperty("itemId", out var i) ? (i.GetString() ?? "") : "";
                var fallback = el.TryGetProperty("itemName", out var n) ? n.GetString() : id;
                var qty = el.TryGetProperty("quantity", out var q) && q.TryGetInt64(out var qv) ? qv : 1L;
                list.Add(new TelemetryTradeItemDto(id, catalog.ItemName(id, fallback), catalog.ItemPath(id), qty));
            }
            return list;
        }
        catch { return []; }
    }

    private static IReadOnlyList<string> ParseStringList(string json)
    {
        if (string.IsNullOrWhiteSpace(json) || json == "[]") return [];
        try
        {
            using var doc = JsonDocument.Parse(json);
            if (doc.RootElement.ValueKind != JsonValueKind.Array) return [];
            var list = new List<string>();
            foreach (var el in doc.RootElement.EnumerateArray())
            {
                if (el.ValueKind == JsonValueKind.String)
                {
                    var s = el.GetString();
                    if (!string.IsNullOrWhiteSpace(s)) list.Add(s);
                }
            }
            return list;
        }
        catch { return []; }
    }

    private static IReadOnlyList<string> ParseLearnedSkillIds(string json)
    {
        if (string.IsNullOrWhiteSpace(json) || json == "[]") return [];
        try
        {
            using var doc = JsonDocument.Parse(json);
            if (doc.RootElement.ValueKind != JsonValueKind.Array) return [];
            var list = new List<string>();
            foreach (var el in doc.RootElement.EnumerateArray())
            {
                if (el.ValueKind == JsonValueKind.Object && el.TryGetProperty("id", out var idEl) && idEl.ValueKind == JsonValueKind.String)
                {
                    var s = idEl.GetString();
                    if (!string.IsNullOrWhiteSpace(s)) list.Add(s);
                }
                else if (el.ValueKind == JsonValueKind.String)
                {
                    var s = el.GetString();
                    if (!string.IsNullOrWhiteSpace(s)) list.Add(s);
                }
            }
            return list;
        }
        catch { return []; }
    }

    private static IReadOnlyDictionary<string, string> ParseEquipmentDisplay(string json, TelemetryMasterLookupService.Catalog catalog)
    {
        var dict = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        if (string.IsNullOrWhiteSpace(json) || json == "{}") return dict;
        try
        {
            using var doc = JsonDocument.Parse(json);
            if (doc.RootElement.ValueKind != JsonValueKind.Object) return dict;
            foreach (var prop in doc.RootElement.EnumerateObject())
            {
                if (prop.Value.ValueKind == JsonValueKind.Object && prop.Value.TryGetProperty("itemId", out var idEl))
                {
                    var id = idEl.GetString() ?? "";
                    var enh = prop.Value.TryGetProperty("enhance", out var e) && e.TryGetInt32(out var ev) ? ev : 0;
                    var name = catalog.ItemName(id);
                    dict[prop.Name] = enh > 0 ? $"{name} +{enh}" : name;
                }
            }
        }
        catch { }
        return dict;
    }

    private sealed class BreakdownAcc(string key, string label, string? path)
    {
        public string Key { get; } = key;
        public string Label { get; } = label;
        public string? Path { get; } = path;
        public List<double> DpsValues { get; } = [];
        public double TotalDamage;
        public int Casts;
    }

    private static void AddBreakdown(Dictionary<string, BreakdownAcc> map, string key, string label, string? path, double dps, double damage, int casts)
    {
        if (!map.TryGetValue(key, out var acc))
            map[key] = acc = new BreakdownAcc(key, label, path);
        acc.DpsValues.Add(dps);
        acc.TotalDamage += damage;
        acc.Casts += casts;
    }

    private static IReadOnlyList<BreakdownMetricDto> ToBreakdownDtos(Dictionary<string, BreakdownAcc> map, int limit)
        => map.Values
            .Select(ToBreakdownDto)
            .OrderByDescending(x => x.MedianDps)
            .ThenByDescending(x => x.Encounters)
            .Take(limit)
            .ToArray();

    private static BreakdownMetricDto ToBreakdownDto(BreakdownAcc acc)
        => new(acc.Key, acc.Label, acc.Path, acc.DpsValues.Count, acc.Casts,
            acc.DpsValues.Count > 0 ? Round1(Percentile(acc.DpsValues, 0.5)) : 0d,
            acc.DpsValues.Count > 0 ? Round1(Percentile(acc.DpsValues, 0.9)) : 0d,
            acc.DpsValues.Count > 0 ? Round1(acc.DpsValues.Average()) : 0d,
            acc.Casts > 0 ? Round1(acc.TotalDamage / acc.Casts) : 0d);

    private static IReadOnlyList<HistogramBucketDto> BuildHistogram(List<double> values, int bucketCount)
    {
        if (values.Count == 0) return [];
        var min = values.Min();
        var max = values.Max();
        if (max <= min) return [new HistogramBucketDto(Round1(min), Round1(max), values.Count)];
        var width = (max - min) / bucketCount;
        var counts = new int[bucketCount];
        foreach (var v in values)
        {
            var idx = (int)Math.Floor((v - min) / width);
            if (idx >= bucketCount) idx = bucketCount - 1;
            if (idx < 0) idx = 0;
            counts[idx]++;
        }
        var result = new List<HistogramBucketDto>(bucketCount);
        for (var i = 0; i < bucketCount; i++)
        {
            result.Add(new HistogramBucketDto(Round1(min + i * width), Round1(min + (i + 1) * width), counts[i]));
        }
        return result;
    }

    private sealed class PlayerAcc(string accountId)
    {
        public string AccountId { get; } = accountId;
        public string? UserUuid;
        public string Mcid = "";
        public string AccountName = "";
        public string? ClassId;
        public int PlayerLevel = 1;
        public int ClassLevel = 1;
        public int Mode;
        public string LastSeenUtc = "";
        public int Encounters;
        public int Challenges;
        public int Deaths;
        public int ChatMessages;
        public int Trades;
    }

    private static PlayerAcc TouchPlayer(Dictionary<string, PlayerAcc> map, string accId, string? userUuid,
        string mcid, string name, string? classId, int plv, int clv, int mode, string tsUtc)
    {
        if (!map.TryGetValue(accId, out var acc))
            map[accId] = acc = new PlayerAcc(accId);
        if (string.CompareOrdinal(tsUtc, acc.LastSeenUtc) >= 0)
        {
            acc.LastSeenUtc = tsUtc;
            if (!string.IsNullOrEmpty(mcid)) acc.Mcid = mcid;
            if (!string.IsNullOrEmpty(name)) acc.AccountName = name;
            if (!string.IsNullOrEmpty(classId)) acc.ClassId = classId;
            if (plv > 0) acc.PlayerLevel = plv;
            if (clv > 0) acc.ClassLevel = clv;
            acc.Mode = mode;
        }
        if (acc.UserUuid is null && !string.IsNullOrEmpty(userUuid)) acc.UserUuid = userUuid;
        if (string.IsNullOrEmpty(acc.AccountName)) acc.AccountName = acc.Mcid;
        return acc;
    }

    private static double Percentile(List<double> values, double p)
    {
        if (values.Count == 0) return 0d;
        var sorted = values.OrderBy(v => v).ToArray();
        var pos = Math.Clamp(p, 0d, 1d) * (sorted.Length - 1);
        var lo = (int)Math.Floor(pos);
        var hi = (int)Math.Ceiling(pos);
        if (lo == hi) return sorted[lo];
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo);
    }

    private static double Round1(double v) => double.IsFinite(v) ? Math.Round(v, 1, MidpointRounding.AwayFromZero) : 0d;
    private static double Round2(double v) => double.IsFinite(v) ? Math.Round(v, 2, MidpointRounding.AwayFromZero) : 0d;
}
