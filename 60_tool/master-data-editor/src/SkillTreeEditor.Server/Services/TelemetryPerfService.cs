using System.Globalization;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Data.Sqlite;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

/// <summary>
/// perf ストリーム（MSPT・区間計測・スパイク・プロファイル）の集計、プロファイル要約 JSON の安全な読込、
/// AI 貼り付け用の Markdown 要約を提供する。
/// </summary>
public sealed class TelemetryPerfService(TelemetryConfigStore config, TelemetryIndexService index)
{
    private static readonly Regex ProfileIdPattern = new(@"^[a-z0-9][a-z0-9-]{0,127}$", RegexOptions.Compiled);
    private static readonly Regex ProfileDatePrefix = new(@"^(\d{4})(\d{2})\d{2}-", RegexOptions.Compiled);
    private static readonly TimeSpan ProfileReadTimeout = TimeSpan.FromSeconds(10);
    private const long MaxProfileFileBytes = 32L * 1024 * 1024;
    private const int MaxTimelinePoints = 720;
    private static readonly int[] BucketCandidatesMinutes = [1, 2, 5, 10, 15, 30, 60, 120, 240, 360, 720, 1440];
    private static readonly long NearestProfileWindowMs = (long)TimeSpan.FromMinutes(15).TotalMilliseconds;

    public enum ProfileLoadStatus { Ok, InvalidId, NotFound, Unreachable }

    public sealed record ProfileLoadResult(ProfileLoadStatus Status, string? Message, PerfProfileDetailResponse? Profile);

    // =========================================================================
    // Timeline
    // =========================================================================

    public Task<PerfTimelineResponse> GetTimelineAsync(TelemetryPerfFilter filter, CancellationToken token)
        => Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            var minutes = ReadTickMinutes(conn, filter);
            var summary = BuildSummary(conn, filter, minutes);
            var bucket = ChooseBucketMinutes(minutes);
            var points = Downsample(minutes, bucket);
            return new PerfTimelineResponse(filter.SourceId, bucket, summary, points);
        }, token);

    private sealed record TickMinute(
        long TsMs, string TsUtc, int Ticks, double Tps, double MsptAvg, double MsptP95, double MsptMax,
        int Over50, int Over100, int Players, int Entities, int Chunks,
        double HeapUsedMb, double HeapMaxMb, int GcCount, double GcMs, double? CpuPct);

    private static List<TickMinute> ReadTickMinutes(SqliteConnection conn, TelemetryPerfFilter filter)
    {
        using var cmd = conn.CreateCommand();
        var where = BuildWhere(cmd, filter, "t");
        cmd.CommandText = $"""
            SELECT t.ts_ms, t.ts_utc, t.ticks, t.tps, t.mspt_avg, t.mspt_p95, t.mspt_max,
                   t.ticks_over_50, t.ticks_over_100, t.players, t.entities, t.chunks,
                   t.heap_used_mb, t.heap_max_mb, t.gc_count, t.gc_ms, t.process_cpu_pct
            FROM perf_tick_minutes t
            {where}
            ORDER BY t.ts_ms
            """;
        var list = new List<TickMinute>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            list.Add(new TickMinute(
                r.GetInt64(0), r.GetString(1), r.GetInt32(2), r.GetDouble(3), r.GetDouble(4), r.GetDouble(5), r.GetDouble(6),
                r.GetInt32(7), r.GetInt32(8), r.GetInt32(9), r.GetInt32(10), r.GetInt32(11),
                r.GetDouble(12), r.GetDouble(13), r.GetInt32(14), r.GetDouble(15),
                r.IsDBNull(16) ? null : r.GetDouble(16)));
        }
        return list;
    }

    private static PerfSummaryDto BuildSummary(SqliteConnection conn, TelemetryPerfFilter filter, List<TickMinute> minutes)
    {
        var spikeCount = CountRows(conn, filter, "perf_spikes", "COUNT(*)");
        var profileCount = CountRows(conn, filter, "perf_profiles", "COUNT(DISTINCT profile_id)");
        if (minutes.Count == 0)
        {
            return new PerfSummaryDto(0, null, null, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, spikeCount, profileCount);
        }
        long ticks = minutes.Sum(m => (long)m.Ticks);
        var weightedAvg = ticks > 0
            ? minutes.Sum(m => m.MsptAvg * m.Ticks) / ticks
            : minutes.Average(m => m.MsptAvg);
        return new PerfSummaryDto(
            minutes.Count,
            minutes[0].TsUtc,
            minutes[^1].TsUtc,
            Round2(weightedAvg),
            Round2(minutes.Max(m => m.MsptP95)),
            Round2(minutes.Max(m => m.MsptMax)),
            Round2(minutes.Average(m => m.Tps)),
            Round2(minutes.Min(m => m.Tps)),
            minutes.Sum(m => (long)m.Over50),
            minutes.Sum(m => (long)m.Over100),
            minutes.Max(m => m.Players),
            minutes.Max(m => m.Entities),
            Round1(minutes.Max(m => m.HeapUsedMb)),
            Round1(minutes.Max(m => m.HeapMaxMb)),
            minutes.Sum(m => (long)m.GcCount),
            Round1(minutes.Sum(m => m.GcMs)),
            spikeCount,
            profileCount);
    }

    private static int CountRows(SqliteConnection conn, TelemetryPerfFilter filter, string table, string expr)
    {
        using var cmd = conn.CreateCommand();
        var where = BuildWhere(cmd, filter, "x");
        cmd.CommandText = $"SELECT {expr} FROM {table} x {where}";
        return Convert.ToInt32(cmd.ExecuteScalar() ?? 0, CultureInfo.InvariantCulture);
    }

    private static int ChooseBucketMinutes(List<TickMinute> minutes)
    {
        if (minutes.Count < 2) return 1;
        var spanMinutes = (minutes[^1].TsMs - minutes[0].TsMs) / 60000d + 1;
        foreach (var candidate in BucketCandidatesMinutes)
        {
            if (spanMinutes / candidate <= MaxTimelinePoints) return candidate;
        }
        return BucketCandidatesMinutes[^1];
    }

    private static IReadOnlyList<PerfTimelinePointDto> Downsample(List<TickMinute> minutes, int bucketMinutes)
    {
        if (minutes.Count == 0) return [];
        var bucketMs = bucketMinutes * 60000L;
        var result = new List<PerfTimelinePointDto>();
        foreach (var group in minutes.GroupBy(m => m.TsMs / bucketMs))
        {
            var items = group.ToList();
            long ticks = items.Sum(m => (long)m.Ticks);
            var avg = ticks > 0 ? items.Sum(m => m.MsptAvg * m.Ticks) / ticks : items.Average(m => m.MsptAvg);
            var cpu = items.Where(m => m.CpuPct.HasValue).Select(m => m.CpuPct!.Value).ToList();
            result.Add(new PerfTimelinePointDto(
                items[^1].TsUtc,
                items.Count,
                Round2(avg),
                Round2(items.Max(m => m.MsptP95)),
                Round2(items.Max(m => m.MsptMax)),
                Round2(items.Average(m => m.Tps)),
                items.Max(m => m.Players),
                items.Max(m => m.Entities),
                items.Max(m => m.Chunks),
                Round1(items.Max(m => m.HeapUsedMb)),
                Round1(items.Max(m => m.HeapMaxMb)),
                items.Sum(m => m.GcCount),
                Round1(items.Sum(m => m.GcMs)),
                cpu.Count > 0 ? Round1(cpu.Average()) : null,
                items.Sum(m => m.Over50),
                items.Sum(m => m.Over100)));
        }
        return result;
    }

    // =========================================================================
    // Section ranking
    // =========================================================================

    public Task<PerfSectionRankingResponse> GetSectionsAsync(
        TelemetryPerfFilter filter, string? kind, string? query, int limit, CancellationToken token)
        => Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            return QuerySections(conn, filter, kind, query, limit);
        }, token);

    private static PerfSectionRankingResponse QuerySections(
        SqliteConnection conn, TelemetryPerfFilter filter, string? kind, string? query, int limit)
    {
        var safeLimit = Math.Clamp(limit, 1, 1000);
        double tickTotalMs;
        using (var cmd = conn.CreateCommand())
        {
            var where = BuildWhere(cmd, filter, "s");
            cmd.CommandText = $"""
                SELECT COALESCE(SUM(w.ttm), 0) FROM (
                    SELECT MAX(s.tick_total_ms) AS ttm
                    FROM perf_section_minutes s
                    {where}
                    GROUP BY s.source_id, s.ts_ms
                ) w
                """;
            tickTotalMs = Convert.ToDouble(cmd.ExecuteScalar() ?? 0d, CultureInfo.InvariantCulture);
        }

        var rows = new List<PerfSectionRowDto>();
        using (var cmd = conn.CreateCommand())
        {
            var where = BuildWhere(cmd, filter, "s");
            var clauses = new List<string>();
            if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
            var normalizedKind = NormalizeKindFilter(kind);
            if (normalizedKind is not null)
            {
                clauses.Add("s.kind = $kind");
                cmd.Parameters.AddWithValue("$kind", normalizedKind);
            }
            if (!string.IsNullOrWhiteSpace(query))
            {
                clauses.Add("s.name LIKE $q ESCAPE '\\'");
                cmd.Parameters.AddWithValue("$q", "%" + EscapeLike(query.Trim().ToLowerInvariant()) + "%");
            }
            var whereSql = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
            cmd.CommandText = $"""
                SELECT s.name, s.kind, SUM(s.calls), SUM(s.total_ms), MAX(s.max_ms),
                       SUM(s.p95_ms * s.calls), MAX(s.total_ms), COUNT(*)
                FROM perf_section_minutes s
                {whereSql}
                GROUP BY s.name, s.kind
                ORDER BY SUM(s.total_ms) DESC
                """;
            using var r = cmd.ExecuteReader();
            while (r.Read())
            {
                var calls = r.GetInt64(2);
                var total = r.GetDouble(3);
                var rowKind = r.GetString(1);
                rows.Add(new PerfSectionRowDto(
                    r.GetString(0),
                    rowKind,
                    calls,
                    Round2(total),
                    calls > 0 ? Round3(total / calls) : 0,
                    calls > 0 ? Round3(r.GetDouble(5) / calls) : 0,
                    Round2(r.GetDouble(4)),
                    rowKind == "tick" && tickTotalMs > 0 ? Round2(total / tickTotalMs * 100d) : null,
                    Round2(r.GetDouble(6)),
                    r.GetInt32(7)));
            }
        }
        return new PerfSectionRankingResponse(filter.SourceId, Round1(tickTotalMs), rows.Count, rows.Take(safeLimit).ToArray());
    }

    private static string? NormalizeKindFilter(string? kind)
        => kind?.Trim().ToLowerInvariant() switch
        {
            "tick" => "tick",
            "async" => "async",
            _ => null
        };

    // =========================================================================
    // Spikes
    // =========================================================================

    public Task<PerfSpikeListResponse> GetSpikesAsync(TelemetryPerfFilter filter, string? sort, int limit, CancellationToken token)
        => Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            var total = CountRows(conn, filter, "perf_spikes", "COUNT(*)");
            var order = string.Equals(sort, "tick", StringComparison.OrdinalIgnoreCase) ? "p.tick_ms DESC, p.ts_ms DESC" : "p.ts_ms DESC";
            var spikes = QuerySpikes(conn, filter, order, Math.Clamp(limit, 1, 1000)).Select(s => s.Item).ToArray();
            return new PerfSpikeListResponse(filter.SourceId, total, spikes);
        }, token);

    public Task<PerfSpikeDetailResponse?> GetSpikeDetailAsync(long id, CancellationToken token)
        => Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = $"{SpikeSelectSql} WHERE p.id = $id";
            cmd.Parameters.AddWithValue("$id", id);
            var spike = ReadSpikes(cmd).FirstOrDefault();
            if (spike is null) return null;
            var (nearestId, relation) = FindNearestProfile(conn, spike.Item.SourceId, spike.TsMs, spike.Item.ProfileId);
            return (PerfSpikeDetailResponse?)new PerfSpikeDetailResponse(spike.Item, spike.Sections, nearestId, relation);
        }, token);

    private sealed record SpikeRow(PerfSpikeListItemDto Item, long TsMs, IReadOnlyList<PerfSpikeSectionDto> Sections);

    private const string SpikeSelectSql = """
        SELECT p.id, p.source_id, p.ts_utc, p.ts_ms, p.tick_ms, p.threshold_ms, p.players, p.entities,
               p.gc_ms, p.unattributed_ms, p.profile_id, p.sections_json
        FROM perf_spikes p
        """;

    private static List<SpikeRow> QuerySpikes(SqliteConnection conn, TelemetryPerfFilter filter, string order, int limit)
    {
        using var cmd = conn.CreateCommand();
        var where = BuildWhere(cmd, filter, "p");
        cmd.CommandText = $"{SpikeSelectSql} {where} ORDER BY {order} LIMIT $limit";
        cmd.Parameters.AddWithValue("$limit", limit);
        return ReadSpikes(cmd);
    }

    private static List<SpikeRow> ReadSpikes(SqliteCommand cmd)
    {
        var list = new List<SpikeRow>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            var sections = ParseSpikeSections(r.GetString(11));
            var top = sections.OrderByDescending(s => s.Ms).FirstOrDefault();
            var item = new PerfSpikeListItemDto(
                r.GetInt64(0), r.GetString(1), r.GetString(2),
                r.GetDouble(4), r.GetDouble(5), r.GetInt32(6), r.GetInt32(7),
                r.IsDBNull(8) ? null : r.GetDouble(8),
                r.GetDouble(9),
                r.IsDBNull(10) ? null : r.GetString(10),
                top?.Name,
                top?.Ms);
            list.Add(new SpikeRow(item, r.GetInt64(3), sections));
        }
        return list;
    }

    private static IReadOnlyList<PerfSpikeSectionDto> ParseSpikeSections(string json)
    {
        try
        {
            using var doc = JsonDocument.Parse(json);
            if (doc.RootElement.ValueKind != JsonValueKind.Array) return [];
            var list = new List<PerfSpikeSectionDto>();
            foreach (var s in doc.RootElement.EnumerateArray())
            {
                if (s.ValueKind != JsonValueKind.Object) continue;
                var name = GetString(s, "name");
                if (string.IsNullOrWhiteSpace(name)) continue;
                list.Add(new PerfSpikeSectionDto(
                    name,
                    string.Equals(GetString(s, "kind"), "async", StringComparison.OrdinalIgnoreCase) ? "async" : "tick",
                    GetDouble(s, "ms"),
                    GetLong(s, "calls")));
            }
            return list.OrderByDescending(s => s.Ms).ToArray();
        }
        catch (JsonException)
        {
            return [];
        }
    }

    private static (string? ProfileId, string? Relation) FindNearestProfile(
        SqliteConnection conn, string sourceId, long tsMs, string? explicitProfileId)
    {
        if (!string.IsNullOrWhiteSpace(explicitProfileId))
            return (explicitProfileId, "スパイク記録時に紐付け");

        using var cmd = conn.CreateCommand();
        cmd.CommandText = """
            SELECT profile_id, started_ms, ended_ms
            FROM perf_profiles
            WHERE source_id = $src AND started_ms <= $hi AND ended_ms >= $lo
            ORDER BY CASE WHEN started_ms <= $ts AND ended_ms >= $ts THEN 0 ELSE 1 END,
                     MIN(ABS(started_ms - $ts), ABS(ended_ms - $ts))
            LIMIT 1
            """;
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$ts", tsMs);
        cmd.Parameters.AddWithValue("$lo", tsMs - NearestProfileWindowMs);
        cmd.Parameters.AddWithValue("$hi", tsMs + NearestProfileWindowMs);
        using var r = cmd.ExecuteReader();
        if (!r.Read()) return (null, null);
        var id = r.GetString(0);
        var start = r.GetInt64(1);
        var end = r.GetInt64(2);
        if (start <= tsMs && end >= tsMs) return (id, "記録範囲内");
        var diffMin = Math.Min(Math.Abs(start - tsMs), Math.Abs(end - tsMs)) / 60000d;
        return (id, start > tsMs
            ? $"スパイクの {diffMin:0.#} 分後に記録"
            : $"スパイクの {diffMin:0.#} 分前に記録");
    }

    // =========================================================================
    // Profiles
    // =========================================================================

    public Task<PerfProfileListResponse> GetProfilesAsync(TelemetryPerfFilter filter, int limit, CancellationToken token)
        => Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            return new PerfProfileListResponse(filter.SourceId, QueryProfiles(conn, filter, Math.Clamp(limit, 1, 500)));
        }, token);

    private static IReadOnlyList<PerfProfileListItemDto> QueryProfiles(SqliteConnection conn, TelemetryPerfFilter filter, int limit)
    {
        using var cmd = conn.CreateCommand();
        var where = BuildWhere(cmd, filter, "p");
        var clauses = new List<string> { "p.id IN (SELECT MAX(id) FROM perf_profiles GROUP BY source_id, profile_id)" };
        if (!string.IsNullOrEmpty(where)) clauses.Add(where["WHERE ".Length..]);
        cmd.CommandText = $"""
            SELECT p.source_id, p.profile_id, p.server_id, p.trigger, p.reason, p.requested_by,
                   p.started_at, p.ended_at, p.duration_sec, p.samples, p.file, p.jfr_file, p.top_hotspots_json
            FROM perf_profiles p
            WHERE {string.Join(" AND ", clauses)}
            ORDER BY p.ended_ms DESC
            LIMIT $limit
            """;
        cmd.Parameters.AddWithValue("$limit", limit);
        var list = new List<PerfProfileListItemDto>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            list.Add(new PerfProfileListItemDto(
                r.GetString(0), r.GetString(1),
                r.IsDBNull(2) ? null : r.GetString(2),
                r.GetString(3),
                r.IsDBNull(4) ? null : r.GetString(4),
                r.IsDBNull(5) ? null : r.GetString(5),
                r.IsDBNull(6) ? null : r.GetString(6),
                r.GetString(7),
                r.GetDouble(8),
                r.GetInt64(9),
                r.IsDBNull(10) ? null : r.GetString(10),
                r.IsDBNull(11) ? null : r.GetString(11),
                ParseTopHotspots(r.GetString(12))));
        }
        return list;
    }

    private static IReadOnlyList<PerfTopHotspotDto> ParseTopHotspots(string json)
    {
        try
        {
            using var doc = JsonDocument.Parse(json);
            if (doc.RootElement.ValueKind != JsonValueKind.Array) return [];
            return doc.RootElement.EnumerateArray()
                .Where(e => e.ValueKind == JsonValueKind.Object && GetString(e, "frame") is not null)
                .Select(e => new PerfTopHotspotDto(GetString(e, "frame")!, GetDouble(e, "selfPct")))
                .ToArray();
        }
        catch (JsonException)
        {
            return [];
        }
    }

    public async Task<ProfileLoadResult> GetProfileDetailAsync(string? sourceId, string profileId, CancellationToken token)
    {
        if (string.IsNullOrWhiteSpace(profileId) || !ProfileIdPattern.IsMatch(profileId))
            return new ProfileLoadResult(ProfileLoadStatus.InvalidId, "プロファイル ID が不正です。", null);

        var record = await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = """
                SELECT source_id, file, jfr_file FROM perf_profiles
                WHERE profile_id = $pid AND ($src IS NULL OR source_id = $src)
                ORDER BY id DESC LIMIT 1
                """;
            cmd.Parameters.AddWithValue("$pid", profileId);
            cmd.Parameters.AddWithValue("$src", (object?)sourceId ?? DBNull.Value);
            using var r = cmd.ExecuteReader();
            return r.Read()
                ? (SourceId: r.GetString(0), File: r.IsDBNull(1) ? null : r.GetString(1), Jfr: r.IsDBNull(2) ? null : r.GetString(2))
                : ((string SourceId, string? File, string? Jfr)?)null;
        }, token);

        string resolvedSourceId;
        string? relative;
        string? jfr = null;
        if (record is { } rec)
        {
            resolvedSourceId = rec.SourceId;
            relative = rec.File ?? ConventionalProfilePath(profileId);
            jfr = rec.Jfr;
        }
        else if (!string.IsNullOrWhiteSpace(sourceId))
        {
            resolvedSourceId = sourceId;
            relative = ConventionalProfilePath(profileId);
        }
        else
        {
            return new ProfileLoadResult(ProfileLoadStatus.NotFound, "プロファイルが見つかりません。参照元を選択してください。", null);
        }

        if (relative is null)
            return new ProfileLoadResult(ProfileLoadStatus.NotFound, "プロファイル要約ファイルの場所を特定できません。", null);

        var source = config.FindSource(resolvedSourceId);
        if (source is null)
            return new ProfileLoadResult(ProfileLoadStatus.NotFound, $"参照元 '{resolvedSourceId}' が設定されていません。", null);

        try
        {
            var readTask = Task.Run(() => ReadProfileFile(source.Path, relative, resolvedSourceId, profileId, jfr), token);
            return await readTask.WaitAsync(ProfileReadTimeout, token);
        }
        catch (TimeoutException)
        {
            return new ProfileLoadResult(ProfileLoadStatus.Unreachable, "プロファイルの読込がタイムアウトしました（オフラインまたは SMB 応答遅延）。", null);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or JsonException or ArgumentException)
        {
            return new ProfileLoadResult(ProfileLoadStatus.Unreachable, $"プロファイルを読み込めませんでした: {ex.Message}", null);
        }
    }

    private ProfileLoadResult ReadProfileFile(string configuredPath, string relative, string sourceId, string profileId, string? jfrFromIndex)
    {
        var root = config.ResolveTelemetryPath(configuredPath);
        if (!TryResolveProfilePath(root, relative, out var fullPath))
            return new ProfileLoadResult(ProfileLoadStatus.InvalidId, "プロファイルのパスが不正です（profiles/ 配下の .json のみ参照できます）。", null);
        if (!File.Exists(fullPath))
            return new ProfileLoadResult(ProfileLoadStatus.NotFound, "プロファイル要約ファイルが見つかりません（保持件数超過で削除された可能性があります）。", null);
        var info = new FileInfo(fullPath);
        if (info.Length > MaxProfileFileBytes)
            return new ProfileLoadResult(ProfileLoadStatus.Unreachable, "プロファイル要約ファイルが大きすぎます。", null);

        using var fs = new FileStream(fullPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
        using var doc = JsonDocument.Parse(fs);
        var detail = ParseProfileDetail(doc.RootElement, sourceId, profileId, relative, jfrFromIndex);
        return new ProfileLoadResult(ProfileLoadStatus.Ok, null, detail);
    }

    private static string? ConventionalProfilePath(string profileId)
    {
        var m = ProfileDatePrefix.Match(profileId);
        return m.Success ? $"profiles/{m.Groups[1].Value}/{m.Groups[2].Value}/{profileId}.json" : null;
    }

    /// <summary>
    /// telemetry ルートからの相対パス（<c>/</c> 区切り）を検証し、<c>profiles/</c> 配下の <c>.json</c> のみ解決する。
    /// </summary>
    public static bool TryResolveProfilePath(string telemetryRoot, string? relative, out string fullPath)
    {
        fullPath = "";
        if (string.IsNullOrWhiteSpace(relative) || relative.Length > 260) return false;
        if (relative.Any(c => char.IsControl(c) || c is '\\' or ':' or '*' or '?' or '"' or '<' or '>' or '|')) return false;
        if (!relative.StartsWith("profiles/", StringComparison.Ordinal)) return false;
        if (!relative.EndsWith(".json", StringComparison.OrdinalIgnoreCase)) return false;
        var segments = relative.Split('/');
        if (segments.Any(s => s.Length == 0 || s == "." || s == ".." || s.EndsWith('.') || s.EndsWith(' '))) return false;

        var profilesRoot = Path.GetFullPath(Path.Combine(telemetryRoot, "profiles"));
        var candidate = Path.GetFullPath(Path.Combine(telemetryRoot, Path.Combine(segments)));
        var prefix = profilesRoot.EndsWith(Path.DirectorySeparatorChar) ? profilesRoot : profilesRoot + Path.DirectorySeparatorChar;
        if (!candidate.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)) return false;
        fullPath = candidate;
        return true;
    }

    private static PerfProfileDetailResponse ParseProfileDetail(
        JsonElement root, string sourceId, string profileId, string relative, string? jfrFromIndex)
    {
        PerfProfileMsptDto? mspt = null;
        if (root.TryGetProperty("mspt", out var m) && m.ValueKind == JsonValueKind.Object)
            mspt = new PerfProfileMsptDto(GetDouble(m, "avg"), GetDouble(m, "max"));
        PerfProfileGcDto? gc = null;
        if (root.TryGetProperty("gc", out var g) && g.ValueKind == JsonValueKind.Object)
            gc = new PerfProfileGcDto((int)GetLong(g, "count"), GetDouble(g, "totalMs"), GetDouble(g, "maxPauseMs"));

        var threads = new List<PerfProfileThreadDto>();
        if (root.TryGetProperty("threads", out var th) && th.ValueKind == JsonValueKind.Array)
        {
            foreach (var t in th.EnumerateArray())
            {
                if (t.ValueKind != JsonValueKind.Object) continue;
                threads.Add(new PerfProfileThreadDto(GetString(t, "name") ?? "", GetString(t, "group") ?? "other", GetLong(t, "samples")));
            }
        }

        var folded = new List<string>();
        if (root.TryGetProperty("folded", out var f) && f.ValueKind == JsonValueKind.Array)
        {
            foreach (var line in f.EnumerateArray())
            {
                if (line.ValueKind == JsonValueKind.String && line.GetString() is { Length: > 0 } s) folded.Add(s);
            }
        }

        return new PerfProfileDetailResponse(
            sourceId,
            GetString(root, "profileId") ?? profileId,
            GetString(root, "serverId"),
            GetString(root, "trigger") ?? "auto",
            GetString(root, "reason"),
            GetString(root, "requestedBy"),
            GetString(root, "startedAt"),
            GetString(root, "endedAt"),
            GetDouble(root, "durationSec"),
            GetDouble(root, "samplePeriodMs"),
            GetLong(root, "samples"),
            mspt,
            gc,
            threads,
            ParseHotspotSet(root, "hotspots"),
            ParseHotspotSet(root, "appHotspots"),
            folded,
            root.TryGetProperty("foldedTruncated", out var ft) && ft.ValueKind == JsonValueKind.True,
            relative,
            jfrFromIndex);
    }

    private static PerfHotspotSetDto ParseHotspotSet(JsonElement root, string prop)
    {
        if (!root.TryGetProperty(prop, out var set) || set.ValueKind != JsonValueKind.Object)
            return new PerfHotspotSetDto([], []);
        return new PerfHotspotSetDto(ParseHotspots(set, "self"), ParseHotspots(set, "total"));
    }

    private static IReadOnlyList<PerfHotspotDto> ParseHotspots(JsonElement set, string prop)
    {
        if (!set.TryGetProperty(prop, out var arr) || arr.ValueKind != JsonValueKind.Array) return [];
        return arr.EnumerateArray()
            .Where(e => e.ValueKind == JsonValueKind.Object && GetString(e, "frame") is not null)
            .Select(e => new PerfHotspotDto(GetString(e, "frame")!, GetLong(e, "samples"), GetDouble(e, "pct")))
            .ToArray();
    }

    // =========================================================================
    // AI summary (Markdown)
    // =========================================================================

    private const int AiFoldedLines = 30;
    private const int AiFoldedFramesPerLine = 12;
    private const int AiMaxBytes = 12 * 1024;

    public async Task<PerfAiSummaryResponse> GetAiSummaryAsync(TelemetryPerfFilter filter, CancellationToken token)
    {
        var data = await Task.Run(() =>
        {
            using var conn = index.OpenReadConnection();
            var minutes = ReadTickMinutes(conn, filter);
            var summary = BuildSummary(conn, filter, minutes);
            var worst = minutes.OrderByDescending(x => x.MsptP95).ThenByDescending(x => x.MsptMax).Take(5).ToArray();
            var sections = QuerySections(conn, filter, null, null, 20);
            var spikes = QuerySpikes(conn, filter, "p.tick_ms DESC, p.ts_ms DESC", 10);
            var latestProfile = QueryProfiles(conn, filter, 1).FirstOrDefault();
            return (summary, worst, sections, spikes, latestProfile);
        }, token);

        ProfileLoadResult? profileDetail = null;
        if (data.latestProfile is not null)
            profileDetail = await GetProfileDetailAsync(data.latestProfile.SourceId, data.latestProfile.ProfileId, token);

        var markdown = BuildAiMarkdown(filter, data.summary, data.worst, data.sections, data.spikes, data.latestProfile, profileDetail);
        return new PerfAiSummaryResponse(markdown, Encoding.UTF8.GetByteCount(markdown));
    }

    private static string BuildAiMarkdown(
        TelemetryPerfFilter filter,
        PerfSummaryDto s,
        TickMinute[] worst,
        PerfSectionRankingResponse sections,
        List<SpikeRow> spikes,
        PerfProfileListItemDto? latest,
        ProfileLoadResult? detail)
    {
        var ci = CultureInfo.InvariantCulture;
        var sb = new StringBuilder();
        sb.AppendLine("# AstralRecord サーバーパフォーマンス要約");
        sb.AppendLine();
        sb.AppendLine(ci, $"- 参照元: {filter.SourceId ?? "すべて"} / 期間 (JST): {filter.FromDate ?? "最初"} 〜 {filter.ToDate ?? "最新"}");
        sb.AppendLine(ci, $"- 集計: {s.Minutes} 分（{s.FirstTimestampUtc ?? "-"} 〜 {s.LastTimestampUtc ?? "-"} UTC） / 1 tick 予算 50ms（20 TPS）");
        sb.AppendLine();
        sb.AppendLine("## MSPT・負荷");
        if (s.Minutes == 0)
        {
            sb.AppendLine("- tick_minute の記録がありません。");
        }
        else
        {
            sb.AppendLine(ci, $"- MSPT 平均 {s.MsptAvg:0.##}ms / 分単位 p95 の最大 {s.MsptP95Max:0.##}ms / 最大 {s.MsptMax:0.##}ms");
            sb.AppendLine(ci, $"- TPS 平均 {s.TpsAvg:0.##} / 最小 {s.TpsMin:0.##} / 50ms 超 tick {s.TicksOver50Ms} 回 / 100ms 超 tick {s.TicksOver100Ms} 回");
            sb.AppendLine(ci, $"- ピーク: プレイヤー {s.PeakPlayers} / エンティティ {s.PeakEntities} / ヒープ {s.PeakHeapUsedMb:0}MB / {s.HeapMaxMb:0}MB");
            sb.AppendLine(ci, $"- GC {s.GcCount} 回 計 {s.GcMs:0}ms / スパイク記録 {s.SpikeCount} 件 / プロファイル {s.ProfileCount} 件");
            sb.AppendLine("- 最悪の分（p95 順）:");
            foreach (var w in worst)
            {
                sb.AppendLine(ci, $"  - {w.TsUtc}: avg {w.MsptAvg:0.#} / p95 {w.MsptP95:0.#} / max {w.MsptMax:0.#}ms, TPS {w.Tps:0.#}, players {w.Players}, entities {w.Entities}, gc {w.GcMs:0}ms");
            }
        }
        sb.AppendLine();

        sb.AppendLine(ci, $"## 区間ランキング 上位 {Math.Min(20, sections.Rows.Count)}（合計時間順、tick 合計 {sections.TickTotalMs:0}ms）");
        if (sections.Rows.Count == 0)
        {
            sb.AppendLine("- section_minute の記録がありません。");
        }
        else
        {
            sb.AppendLine("| 区間 | kind | 合計ms | 平均ms | p95ms | 最大ms | tick占有% | calls |");
            sb.AppendLine("|---|---|---:|---:|---:|---:|---:|---:|");
            foreach (var r in sections.Rows.Take(20))
            {
                sb.AppendLine(ci, $"| {r.Name} | {r.Kind} | {r.TotalMs:0.#} | {r.AvgMs:0.###} | {r.P95Ms:0.###} | {r.MaxMs:0.#} | {(r.SharePct is { } sp ? sp.ToString("0.##", ci) : "-")} | {r.Calls} |");
            }
        }
        sb.AppendLine();

        sb.AppendLine(ci, $"## スパイク 上位 {spikes.Count}（tickMs 順）");
        if (spikes.Count == 0)
        {
            sb.AppendLine("- tick_spike の記録がありません。");
        }
        foreach (var sp in spikes)
        {
            var i = sp.Item;
            var breakdown = string.Join(", ", sp.Sections.Take(5).Select(x => string.Create(ci, $"{x.Name} {x.Ms:0.#}ms({x.Calls})")));
            sb.AppendLine(ci, $"- {i.TimestampUtc} tick {i.TickMs:0.#}ms, players {i.Players}, entities {i.Entities}, gc {(i.GcMs is { } g ? g.ToString("0.#", ci) + "ms" : "-")}, 未計測 {i.UnattributedMs:0.#}ms{(i.ProfileId is null ? "" : $", profile {i.ProfileId}")}");
            if (breakdown.Length > 0) sb.AppendLine(ci, $"  - 内訳: {breakdown}");
        }
        sb.AppendLine();

        sb.AppendLine("## 最新プロファイル");
        if (latest is null)
        {
            sb.AppendLine("- 期間内のプロファイルはありません。");
        }
        else
        {
            sb.AppendLine(ci, $"- {latest.ProfileId}（{latest.Trigger}{(latest.Reason is null ? "" : $", {latest.Reason}")}{(latest.RequestedBy is null ? "" : $", by {latest.RequestedBy}")}） {latest.StartedAt ?? "-"} 〜 {latest.EndedAt} / {latest.DurationSec:0}s / samples {latest.Samples}");
            var p = detail?.Profile;
            if (p is null)
            {
                sb.AppendLine(ci, $"- 要約 JSON を読めませんでした（{detail?.Message ?? "不明"}）。topAppHotspots: {string.Join(", ", latest.TopAppHotspots.Select(h => string.Create(ci, $"{h.Frame} {h.SelfPct:0.#}%")))}");
            }
            else
            {
                if (p.Mspt is not null || p.Gc is not null)
                    sb.AppendLine(ci, $"- 記録中 MSPT avg {p.Mspt?.Avg ?? 0:0.#} / max {p.Mspt?.Max ?? 0:0.#}ms, GC {p.Gc?.Count ?? 0} 回 計 {p.Gc?.TotalMs ?? 0:0}ms 最大停止 {p.Gc?.MaxPauseMs ?? 0:0}ms");
                sb.AppendLine();
                sb.AppendLine("### appHotspots self 上位 15（dev.astralrecord.* の最深フレーム）");
                sb.AppendLine("| frame | samples | % |");
                sb.AppendLine("|---|---:|---:|");
                foreach (var h in p.AppHotspots.Self.Take(15))
                    sb.AppendLine(ci, $"| {h.Frame} | {h.Samples} | {h.Pct:0.##} |");
                sb.AppendLine();
                sb.AppendLine(ci, $"### folded 上位 {Math.Min(AiFoldedLines, p.Folded.Count)}（group;root→leaf samples、パッケージ省略・leaf 側 {AiFoldedFramesPerLine} フレームまで）");
                sb.AppendLine("```");
                var budgetStart = Encoding.UTF8.GetByteCount(sb.ToString());
                var used = 0;
                foreach (var line in p.Folded.Take(AiFoldedLines))
                {
                    var compact = CompactFoldedLine(line);
                    var bytes = Encoding.UTF8.GetByteCount(compact) + 1;
                    if (budgetStart + used + bytes > AiMaxBytes)
                    {
                        sb.AppendLine("…（サイズ上限のため以降省略）");
                        break;
                    }
                    sb.AppendLine(compact);
                    used += bytes;
                }
                sb.AppendLine("```");
            }
        }
        return sb.ToString();
    }

    public static string CompactFoldedLine(string line)
    {
        var lastSpace = line.LastIndexOf(' ');
        var stackPart = lastSpace > 0 ? line[..lastSpace] : line;
        var count = lastSpace > 0 ? line[(lastSpace + 1)..] : "";
        var frames = stackPart.Split(';');
        if (frames.Length == 0) return line;
        var group = frames[0];
        var stack = frames.Skip(1).Select(ShortenFrame).ToList();
        if (stack.Count > AiFoldedFramesPerLine)
            stack = ["…", .. stack.Skip(stack.Count - AiFoldedFramesPerLine)];
        return $"{group};{string.Join(';', stack)} {count}".TrimEnd();
    }

    private static string ShortenFrame(string frame)
    {
        var parts = frame.Split('.');
        return parts.Length <= 2 ? frame : $"{parts[^2]}.{parts[^1]}";
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static string BuildWhere(SqliteCommand cmd, TelemetryPerfFilter filter, string alias)
    {
        var clauses = new List<string>();
        if (!string.IsNullOrWhiteSpace(filter.SourceId))
        {
            clauses.Add($"{alias}.source_id = $pSrc");
            cmd.Parameters.AddWithValue("$pSrc", filter.SourceId);
        }
        if (!string.IsNullOrWhiteSpace(filter.FromDate))
        {
            clauses.Add($"{alias}.date_jst >= $pFrom");
            cmd.Parameters.AddWithValue("$pFrom", filter.FromDate);
        }
        if (!string.IsNullOrWhiteSpace(filter.ToDate))
        {
            clauses.Add($"{alias}.date_jst <= $pTo");
            cmd.Parameters.AddWithValue("$pTo", filter.ToDate);
        }
        return clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
    }

    private static string EscapeLike(string raw)
        => raw.Replace("\\", "\\\\").Replace("%", "\\%").Replace("_", "\\_");

    private static string? GetString(JsonElement obj, string prop)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.String ? el.GetString() : null;

    private static long GetLong(JsonElement obj, string prop)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.Number
            ? (el.TryGetInt64(out var n) ? n : el.TryGetDouble(out var d) && double.IsFinite(d) ? (long)d : 0L)
            : 0L;

    private static double GetDouble(JsonElement obj, string prop)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.Number && el.TryGetDouble(out var n) && double.IsFinite(n) ? n : 0d;

    private static double Round1(double v) => double.IsFinite(v) ? Math.Round(v, 1, MidpointRounding.AwayFromZero) : 0d;
    private static double Round2(double v) => double.IsFinite(v) ? Math.Round(v, 2, MidpointRounding.AwayFromZero) : 0d;
    private static double Round3(double v) => double.IsFinite(v) ? Math.Round(v, 3, MidpointRounding.AwayFromZero) : 0d;
}
