using System.Globalization;
using System.Text.Json;
using Microsoft.Data.Sqlite;

namespace SkillTreeEditor.Server.Services;

/// <summary>
/// Minestom の <c>perf</c> ストリーム（<c>tick_minute</c> / <c>section_minute</c> / <c>tick_spike</c> / <c>profile</c>）を
/// <see cref="TelemetryIndexService"/> の SQLite キャッシュへ取り込む。未知の <c>type</c> は無視する。
/// </summary>
internal static class TelemetryPerfIngest
{
    public static bool Insert(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, string tsUtc, long tsMs, JsonElement root)
    {
        return GetString(root, "type") switch
        {
            "tick_minute" => InsertTickMinute(conn, tx, sourceId, fileKey, dateJst, tsUtc, tsMs, root),
            "section_minute" => InsertSectionMinute(conn, tx, sourceId, fileKey, dateJst, tsMs, root),
            "tick_spike" => InsertSpike(conn, tx, sourceId, fileKey, dateJst, tsUtc, tsMs, root),
            "profile" => InsertProfile(conn, tx, sourceId, fileKey, dateJst, tsUtc, tsMs, root),
            _ => false
        };
    }

    public static void DeleteFileRows(SqliteConnection conn, SqliteTransaction tx, string sourceId, string fileKey)
    {
        foreach (var table in new[] { "perf_tick_minutes", "perf_section_minutes", "perf_spikes", "perf_profiles" })
        {
            using var cmd = conn.CreateCommand();
            cmd.Transaction = tx;
            cmd.CommandText = $"DELETE FROM {table} WHERE source_id = $src AND file_key = $key";
            cmd.Parameters.AddWithValue("$src", sourceId);
            cmd.Parameters.AddWithValue("$key", fileKey);
            cmd.ExecuteNonQuery();
        }
    }

    private static bool InsertTickMinute(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, string tsUtc, long tsMs, JsonElement root)
    {
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO perf_tick_minutes(
                source_id, file_key, ts_utc, ts_ms, date_jst, server_id, window_sec, ticks, tps,
                mspt_avg, mspt_p50, mspt_p95, mspt_p99, mspt_max, ticks_over_50, ticks_over_100,
                players, instances, entities, chunks, heap_used_mb, heap_max_mb, gc_count, gc_ms,
                process_cpu_pct, threads)
            VALUES (
                $src, $fkey, $ts, $tsms, $date, $sid, $win, $ticks, $tps,
                $avg, $p50, $p95, $p99, $max, $o50, $o100,
                $players, $inst, $ent, $chunks, $heap, $heapMax, $gcc, $gcms,
                $cpu, $threads);
            """;
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$fkey", fileKey);
        cmd.Parameters.AddWithValue("$ts", tsUtc);
        cmd.Parameters.AddWithValue("$tsms", tsMs);
        cmd.Parameters.AddWithValue("$date", dateJst);
        cmd.Parameters.AddWithValue("$sid", (object?)GetString(root, "serverId") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$win", GetInt(root, "windowSec", 60));
        cmd.Parameters.AddWithValue("$ticks", GetInt(root, "ticks", 0));
        cmd.Parameters.AddWithValue("$tps", GetDouble(root, "tps", 0d));
        cmd.Parameters.AddWithValue("$avg", GetDouble(root, "msptAvg", 0d));
        cmd.Parameters.AddWithValue("$p50", GetDouble(root, "msptP50", 0d));
        cmd.Parameters.AddWithValue("$p95", GetDouble(root, "msptP95", 0d));
        cmd.Parameters.AddWithValue("$p99", GetDouble(root, "msptP99", 0d));
        cmd.Parameters.AddWithValue("$max", GetDouble(root, "msptMax", 0d));
        cmd.Parameters.AddWithValue("$o50", GetInt(root, "ticksOver50ms", 0));
        cmd.Parameters.AddWithValue("$o100", GetInt(root, "ticksOver100ms", 0));
        cmd.Parameters.AddWithValue("$players", GetInt(root, "players", 0));
        cmd.Parameters.AddWithValue("$inst", GetInt(root, "instances", 0));
        cmd.Parameters.AddWithValue("$ent", GetInt(root, "entities", 0));
        cmd.Parameters.AddWithValue("$chunks", GetInt(root, "chunks", 0));
        cmd.Parameters.AddWithValue("$heap", GetDouble(root, "heapUsedMb", 0d));
        cmd.Parameters.AddWithValue("$heapMax", GetDouble(root, "heapMaxMb", 0d));
        cmd.Parameters.AddWithValue("$gcc", GetInt(root, "gcCount", 0));
        cmd.Parameters.AddWithValue("$gcms", GetDouble(root, "gcMs", 0d));
        cmd.Parameters.AddWithValue("$cpu", (object?)GetNullableDouble(root, "processCpuPct") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$threads", GetInt(root, "threads", 0));
        cmd.ExecuteNonQuery();
        return true;
    }

    private static bool InsertSectionMinute(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, long tsMs, JsonElement root)
    {
        if (!root.TryGetProperty("sections", out var sections) || sections.ValueKind != JsonValueKind.Array) return false;
        var tickTotalMs = GetDouble(root, "tickTotalMs", 0d);
        var windowSec = GetInt(root, "windowSec", 60);

        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO perf_section_minutes(
                source_id, file_key, ts_ms, date_jst, window_sec, tick_total_ms,
                name, kind, calls, total_ms, avg_ms, p95_ms, max_ms, share_pct)
            VALUES (
                $src, $fkey, $tsms, $date, $win, $ttm,
                $name, $kind, $calls, $total, $avg, $p95, $max, $share);
            """;
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$fkey", fileKey);
        cmd.Parameters.AddWithValue("$tsms", tsMs);
        cmd.Parameters.AddWithValue("$date", dateJst);
        cmd.Parameters.AddWithValue("$win", windowSec);
        cmd.Parameters.AddWithValue("$ttm", tickTotalMs);
        var pName = cmd.Parameters.Add("$name", SqliteType.Text);
        var pKind = cmd.Parameters.Add("$kind", SqliteType.Text);
        var pCalls = cmd.Parameters.Add("$calls", SqliteType.Integer);
        var pTotal = cmd.Parameters.Add("$total", SqliteType.Real);
        var pAvg = cmd.Parameters.Add("$avg", SqliteType.Real);
        var pP95 = cmd.Parameters.Add("$p95", SqliteType.Real);
        var pMax = cmd.Parameters.Add("$max", SqliteType.Real);
        var pShare = cmd.Parameters.Add("$share", SqliteType.Real);

        var inserted = 0;
        foreach (var s in sections.EnumerateArray())
        {
            if (s.ValueKind != JsonValueKind.Object) continue;
            var name = GetString(s, "name");
            if (string.IsNullOrWhiteSpace(name)) continue;
            pName.Value = name;
            pKind.Value = NormalizeKind(GetString(s, "kind"));
            pCalls.Value = GetLong(s, "calls", 0L);
            pTotal.Value = GetDouble(s, "totalMs", 0d);
            pAvg.Value = GetDouble(s, "avgMs", 0d);
            pP95.Value = GetDouble(s, "p95Ms", 0d);
            pMax.Value = GetDouble(s, "maxMs", 0d);
            pShare.Value = (object?)GetNullableDouble(s, "sharePct") ?? DBNull.Value;
            cmd.ExecuteNonQuery();
            inserted++;
        }
        return inserted > 0;
    }

    private static bool InsertSpike(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, string tsUtc, long tsMs, JsonElement root)
    {
        var sectionsJson = root.TryGetProperty("sections", out var sections) && sections.ValueKind == JsonValueKind.Array
            ? sections.GetRawText()
            : "[]";
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO perf_spikes(
                source_id, file_key, ts_utc, ts_ms, date_jst, server_id, tick_ms, threshold_ms,
                players, entities, gc_ms, unattributed_ms, profile_id, sections_json)
            VALUES (
                $src, $fkey, $ts, $tsms, $date, $sid, $tick, $thr,
                $players, $ent, $gc, $unattr, $pid, $sections);
            """;
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$fkey", fileKey);
        cmd.Parameters.AddWithValue("$ts", tsUtc);
        cmd.Parameters.AddWithValue("$tsms", tsMs);
        cmd.Parameters.AddWithValue("$date", dateJst);
        cmd.Parameters.AddWithValue("$sid", (object?)GetString(root, "serverId") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$tick", GetDouble(root, "tickMs", 0d));
        cmd.Parameters.AddWithValue("$thr", GetDouble(root, "thresholdMs", 100d));
        cmd.Parameters.AddWithValue("$players", GetInt(root, "players", 0));
        cmd.Parameters.AddWithValue("$ent", GetInt(root, "entities", 0));
        cmd.Parameters.AddWithValue("$gc", (object?)GetNullableDouble(root, "gcMs") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$unattr", GetDouble(root, "unattributedMs", 0d));
        cmd.Parameters.AddWithValue("$pid", (object?)GetString(root, "profileId") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$sections", sectionsJson);
        cmd.ExecuteNonQuery();
        return true;
    }

    private static bool InsertProfile(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, string tsUtc, long tsMs, JsonElement root)
    {
        var profileId = GetString(root, "profileId");
        if (string.IsNullOrWhiteSpace(profileId)) return false;
        var startedAt = GetString(root, "startedAt");
        var endedAt = GetString(root, "endedAt") ?? tsUtc;

        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO perf_profiles(
                source_id, file_key, ts_utc, ts_ms, date_jst, server_id, profile_id, trigger, reason,
                requested_by, started_at, started_ms, ended_at, ended_ms, duration_sec, samples,
                file, jfr_file, top_hotspots_json)
            VALUES (
                $src, $fkey, $ts, $tsms, $date, $sid, $pid, $trigger, $reason,
                $req, $start, $startMs, $end, $endMs, $dur, $samples,
                $file, $jfr, $top);
            """;
        var endMs = ParseTimestampMs(endedAt, tsMs);
        var durationSec = GetDouble(root, "durationSec", 0d);
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$fkey", fileKey);
        cmd.Parameters.AddWithValue("$ts", tsUtc);
        cmd.Parameters.AddWithValue("$tsms", tsMs);
        cmd.Parameters.AddWithValue("$date", dateJst);
        cmd.Parameters.AddWithValue("$sid", (object?)GetString(root, "serverId") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$pid", profileId);
        cmd.Parameters.AddWithValue("$trigger", GetString(root, "trigger") ?? "auto");
        cmd.Parameters.AddWithValue("$reason", (object?)GetString(root, "reason") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$req", (object?)GetString(root, "requestedBy") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$start", (object?)startedAt ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$startMs", startedAt is null
            ? endMs - (long)(durationSec * 1000)
            : ParseTimestampMs(startedAt, endMs));
        cmd.Parameters.AddWithValue("$end", endedAt);
        cmd.Parameters.AddWithValue("$endMs", endMs);
        cmd.Parameters.AddWithValue("$dur", durationSec);
        cmd.Parameters.AddWithValue("$samples", GetLong(root, "samples", 0L));
        cmd.Parameters.AddWithValue("$file", (object?)GetString(root, "file") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$jfr", (object?)GetString(root, "jfrFile") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$top", root.TryGetProperty("topAppHotspots", out var top) && top.ValueKind == JsonValueKind.Array
            ? top.GetRawText()
            : "[]");
        cmd.ExecuteNonQuery();
        return true;
    }

    private static string NormalizeKind(string? kind)
        => string.Equals(kind, "async", StringComparison.OrdinalIgnoreCase) ? "async" : "tick";

    private static string? GetString(JsonElement obj, string prop)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.String ? el.GetString() : null;

    private static int GetInt(JsonElement obj, string prop, int fallback)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.Number && el.TryGetInt32(out var n) ? n : fallback;

    private static long GetLong(JsonElement obj, string prop, long fallback)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.Number && el.TryGetInt64(out var n) ? n : fallback;

    private static double GetDouble(JsonElement obj, string prop, double fallback)
        => GetNullableDouble(obj, prop) ?? fallback;

    private static double? GetNullableDouble(JsonElement obj, string prop)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.Number && el.TryGetDouble(out var n) && double.IsFinite(n) ? n : null;

    private static long ParseTimestampMs(string iso, long fallback)
        => DateTimeOffset.TryParse(iso, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal | DateTimeStyles.AdjustToUniversal, out var dto)
            ? dto.ToUnixTimeMilliseconds()
            : fallback;

    public const string SchemaSql = """

        CREATE TABLE IF NOT EXISTS perf_tick_minutes (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            ts_utc TEXT NOT NULL,
            ts_ms INTEGER NOT NULL,
            date_jst TEXT NOT NULL,
            server_id TEXT,
            window_sec INTEGER NOT NULL,
            ticks INTEGER NOT NULL,
            tps REAL NOT NULL,
            mspt_avg REAL NOT NULL,
            mspt_p50 REAL NOT NULL,
            mspt_p95 REAL NOT NULL,
            mspt_p99 REAL NOT NULL,
            mspt_max REAL NOT NULL,
            ticks_over_50 INTEGER NOT NULL,
            ticks_over_100 INTEGER NOT NULL,
            players INTEGER NOT NULL,
            instances INTEGER NOT NULL,
            entities INTEGER NOT NULL,
            chunks INTEGER NOT NULL,
            heap_used_mb REAL NOT NULL,
            heap_max_mb REAL NOT NULL,
            gc_count INTEGER NOT NULL,
            gc_ms REAL NOT NULL,
            process_cpu_pct REAL,
            threads INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS perf_section_minutes (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            ts_ms INTEGER NOT NULL,
            date_jst TEXT NOT NULL,
            window_sec INTEGER NOT NULL,
            tick_total_ms REAL NOT NULL,
            name TEXT NOT NULL,
            kind TEXT NOT NULL,
            calls INTEGER NOT NULL,
            total_ms REAL NOT NULL,
            avg_ms REAL NOT NULL,
            p95_ms REAL NOT NULL,
            max_ms REAL NOT NULL,
            share_pct REAL
        );

        CREATE TABLE IF NOT EXISTS perf_spikes (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            ts_utc TEXT NOT NULL,
            ts_ms INTEGER NOT NULL,
            date_jst TEXT NOT NULL,
            server_id TEXT,
            tick_ms REAL NOT NULL,
            threshold_ms REAL NOT NULL,
            players INTEGER NOT NULL,
            entities INTEGER NOT NULL,
            gc_ms REAL,
            unattributed_ms REAL NOT NULL,
            profile_id TEXT,
            sections_json TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS perf_profiles (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            ts_utc TEXT NOT NULL,
            ts_ms INTEGER NOT NULL,
            date_jst TEXT NOT NULL,
            server_id TEXT,
            profile_id TEXT NOT NULL,
            trigger TEXT NOT NULL,
            reason TEXT,
            requested_by TEXT,
            started_at TEXT,
            started_ms INTEGER NOT NULL,
            ended_at TEXT NOT NULL,
            ended_ms INTEGER NOT NULL,
            duration_sec REAL NOT NULL,
            samples INTEGER NOT NULL,
            file TEXT,
            jfr_file TEXT,
            top_hotspots_json TEXT NOT NULL
        );

        CREATE INDEX IF NOT EXISTS idx_ptm_filter ON perf_tick_minutes(source_id, date_jst, ts_ms);
        CREATE INDEX IF NOT EXISTS idx_ptm_file ON perf_tick_minutes(source_id, file_key);
        CREATE INDEX IF NOT EXISTS idx_psm_filter ON perf_section_minutes(source_id, date_jst, name, kind);
        CREATE INDEX IF NOT EXISTS idx_psm_file ON perf_section_minutes(source_id, file_key);
        CREATE INDEX IF NOT EXISTS idx_pspk_filter ON perf_spikes(source_id, date_jst, ts_ms DESC);
        CREATE INDEX IF NOT EXISTS idx_pspk_file ON perf_spikes(source_id, file_key);
        CREATE INDEX IF NOT EXISTS idx_pprof_filter ON perf_profiles(source_id, date_jst, ended_ms DESC);
        CREATE INDEX IF NOT EXISTS idx_pprof_id ON perf_profiles(source_id, profile_id);
        CREATE INDEX IF NOT EXISTS idx_pprof_file ON perf_profiles(source_id, file_key);
        """;
}
