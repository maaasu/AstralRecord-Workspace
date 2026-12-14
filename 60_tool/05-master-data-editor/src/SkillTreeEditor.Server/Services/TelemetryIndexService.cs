using System.Diagnostics;
using System.Globalization;
using System.IO.Compression;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Data.Sqlite;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

/// <summary>
/// サーバー側の JSONL / JSONL.gz ファイルを差分同期し、エディタローカルの
/// 再構築可能な SQLite キャッシュ（日本語部分一致対応 FTS5 trigram 含む）を管理する。
/// </summary>
public sealed class TelemetryIndexService
{
    private static readonly Regex PartitionFilePattern = new(
        @"^(\d{4}-\d{2}-\d{2})\.(combat|chat|challenge|activity|snapshot|perf)\.jsonl(\.gz)?$",
        RegexOptions.IgnoreCase | RegexOptions.Compiled);

    private static readonly TimeSpan SourceSyncTimeout = TimeSpan.FromSeconds(30);

    private readonly TelemetryConfigStore _config;
    private readonly SemaphoreSlim _syncGate = new(1, 1);
    private readonly object _initGate = new();
    private volatile bool _initialized;
    private string? _lastSyncedAtUtc;

    public TelemetryIndexService(TelemetryConfigStore config)
    {
        _config = config;
    }

    public string? LastSyncedAtUtc => _lastSyncedAtUtc;

    public string DatabasePath => _config.CacheDatabasePath;

    public long GetDatabaseSizeBytes()
    {
        try
        {
            var path = DatabasePath;
            return File.Exists(path) ? new FileInfo(path).Length : 0L;
        }
        catch
        {
            return 0L;
        }
    }

    public SqliteConnection OpenReadConnection()
    {
        EnsureInitialized();
        var conn = new SqliteConnection(BuildReadConnectionString(DatabasePath));
        conn.Open();
        using var pragma = conn.CreateCommand();
        pragma.CommandText = "PRAGMA busy_timeout = 5000; PRAGMA query_only = ON;";
        pragma.ExecuteNonQuery();
        return conn;
    }

    public async Task<TelemetrySyncResponse> SyncAsync(bool rebuild, CancellationToken token)
    {
        await _syncGate.WaitAsync(token);
        try
        {
            EnsureInitialized();
            if (rebuild)
                ResetDatabaseTables();

            var sources = _config.GetSources().Where(s => s.Enabled).ToArray();
            var results = new List<TelemetrySourceSyncResultDto>(sources.Length);

            foreach (var source in sources)
            {
                token.ThrowIfCancellationRequested();
                var sw = Stopwatch.StartNew();

                using var sourceCts = CancellationTokenSource.CreateLinkedTokenSource(token);
                sourceCts.CancelAfter(SourceSyncTimeout);

                try
                {
                    var syncTask = Task.Run(
                        () => SyncSourceSync(source, sourceCts.Token),
                        sourceCts.Token);
                    var result = await syncTask.WaitAsync(SourceSyncTimeout, token);
                    sw.Stop();
                    results.Add(result with { ElapsedMs = sw.ElapsedMilliseconds });
                }
                catch (TimeoutException)
                {
                    sw.Stop();
                    results.Add(new TelemetrySourceSyncResultDto(
                        source.Id, source.Label, false,
                        "同期がタイムアウトしました（オフラインまたは SMB 応答遅延）。",
                        0, 0, 0, sw.ElapsedMilliseconds));
                }
                catch (OperationCanceledException) when (!token.IsCancellationRequested)
                {
                    sw.Stop();
                    results.Add(new TelemetrySourceSyncResultDto(
                        source.Id, source.Label, false,
                        "同期がタイムアウトしました（オフラインまたは SMB 応答遅延）。",
                        0, 0, 0, sw.ElapsedMilliseconds));
                }
                catch (Exception ex)
                {
                    sw.Stop();
                    results.Add(new TelemetrySourceSyncResultDto(
                        source.Id, source.Label, false, ex.Message,
                        0, 0, 0, sw.ElapsedMilliseconds));
                }
            }

            _lastSyncedAtUtc = DateTime.UtcNow.ToString("O", CultureInfo.InvariantCulture);
            return new TelemetrySyncResponse(_lastSyncedAtUtc, rebuild, results);
        }
        finally
        {
            _syncGate.Release();
        }
    }

    public async Task<Dictionary<string, (long Combat, long Chat, long Challenge, long Activity, long Snapshot)>> GetCachedCountsBySourceAsync(CancellationToken token)
    {
        return await Task.Run(() =>
        {
            var map = new Dictionary<string, (long, long, long, long, long)>(StringComparer.OrdinalIgnoreCase);
            using var conn = OpenReadConnection();
            void Merge(string sql, int slot)
            {
                using var cmd = conn.CreateCommand();
                cmd.CommandText = sql;
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var src = r.GetString(0);
                    var cnt = r.GetInt64(1);
                    map.TryGetValue(src, out var cur);
                    map[src] = slot switch
                    {
                        0 => (cnt, cur.Item2, cur.Item3, cur.Item4, cur.Item5),
                        1 => (cur.Item1, cnt, cur.Item3, cur.Item4, cur.Item5),
                        2 => (cur.Item1, cur.Item2, cnt, cur.Item4, cur.Item5),
                        3 => (cur.Item1, cur.Item2, cur.Item3, cnt, cur.Item5),
                        _ => (cur.Item1, cur.Item2, cur.Item3, cur.Item4, cnt)
                    };
                }
            }

            Merge("SELECT source_id, COUNT(*) FROM combat_encounters GROUP BY source_id", 0);
            Merge("SELECT source_id, COUNT(*) FROM chat_messages GROUP BY source_id", 1);
            Merge("SELECT source_id, COUNT(*) FROM challenge_runs GROUP BY source_id", 2);
            Merge("SELECT source_id, COUNT(*) FROM activity_events GROUP BY source_id", 3);
            Merge("SELECT source_id, COUNT(*) FROM player_snapshots GROUP BY source_id", 4);
            return map;
        }, token);
    }

    private void ResetDatabaseTables()
    {
        using var conn = new SqliteConnection(BuildWriteConnectionString(DatabasePath));
        conn.Open();
        using (var pragma = conn.CreateCommand())
        {
            pragma.CommandText = "PRAGMA query_only = OFF; PRAGMA busy_timeout = 10000; PRAGMA foreign_keys = ON;";
            pragma.ExecuteNonQuery();
        }
        using var tx = conn.BeginTransaction();
        using (var cmd = conn.CreateCommand())
        {
            cmd.Transaction = tx;
            cmd.CommandText = """
                DELETE FROM ingested_files;
                DELETE FROM combat_sources;
                DELETE FROM combat_participants;
                DELETE FROM combat_encounters;
                DELETE FROM chat_messages;
                INSERT INTO chat_messages_fts(chat_messages_fts) VALUES('rebuild');
                DELETE FROM challenge_runs;
                DELETE FROM activity_events;
                DELETE FROM player_snapshots;
                DELETE FROM perf_tick_minutes;
                DELETE FROM perf_section_minutes;
                DELETE FROM perf_spikes;
                DELETE FROM perf_profiles;
                """;
            cmd.ExecuteNonQuery();
        }
        tx.Commit();
    }

    private void EnsureInitialized()
    {
        if (_initialized && File.Exists(DatabasePath)) return;
        lock (_initGate)
        {
            if (_initialized && File.Exists(DatabasePath)) return;
            Directory.CreateDirectory(_config.CacheDirectoryPath);
            using var conn = new SqliteConnection(BuildWriteConnectionString(DatabasePath));
            conn.Open();
            using var cmd = conn.CreateCommand();
            cmd.CommandText = "PRAGMA query_only = OFF; PRAGMA busy_timeout = 5000;\n" + SchemaSql + TelemetryPerfIngest.SchemaSql;
            cmd.ExecuteNonQuery();
            _initialized = true;
        }
    }

    private TelemetrySourceSyncResultDto SyncSourceSync(TelemetrySourceConfigItem source, CancellationToken token)
    {
        string resolvedRoot;
        try
        {
            resolvedRoot = _config.ResolveTelemetryPath(source.Path);
        }
        catch (Exception ex)
        {
            return new TelemetrySourceSyncResultDto(
                source.Id, source.Label, false, $"パスが不正です: {ex.Message}", 0, 0, 0, 0);
        }

        if (!Directory.Exists(resolvedRoot))
        {
            return new TelemetrySourceSyncResultDto(
                source.Id, source.Label, false, "フォルダが見つかりません。", 0, 0, 0, 0);
        }

        // 同一日付・ストリームで .jsonl と .jsonl.gz の両方が一時的に並存する場合は .jsonl.gz を優先する。
        var discovered = new Dictionary<string, (string FullPath, string DateJst, string Stream, bool IsGzip, long Length, long LastWriteTicks)>(StringComparer.OrdinalIgnoreCase);
        var enumOptions = new EnumerationOptions
        {
            RecurseSubdirectories = true,
            MaxRecursionDepth = 3,
            IgnoreInaccessible = true
        };
        foreach (var fullPath in Directory.EnumerateFiles(resolvedRoot, "*.jsonl*", enumOptions))
        {
            token.ThrowIfCancellationRequested();
            var name = Path.GetFileName(fullPath);
            var match = PartitionFilePattern.Match(name);
            if (!match.Success) continue;
            var dateJst = match.Groups[1].Value;
            var stream = match.Groups[2].Value.ToLowerInvariant();
            var isGzip = match.Groups[3].Success;
            var fileKey = $"{dateJst}.{stream}";
            var info = new FileInfo(fullPath);
            if (discovered.TryGetValue(fileKey, out var existing) && existing.IsGzip && !isGzip)
                continue;
            discovered[fileKey] = (fullPath, dateJst, stream, isGzip, info.Length, info.LastWriteTimeUtc.Ticks);
        }

        using var conn = new SqliteConnection(BuildWriteConnectionString(DatabasePath));
        conn.Open();
        using (var pragma = conn.CreateCommand())
        {
            pragma.CommandText = "PRAGMA query_only = OFF; PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL; PRAGMA busy_timeout = 5000; PRAGMA foreign_keys = ON;";
            pragma.ExecuteNonQuery();
        }

        var existingMeta = LoadIngestedMeta(conn, source.Id);
        var filesUpdated = 0;
        long totalInserted = 0;

        foreach (var (fileKey, file) in discovered.OrderBy(kv => kv.Key, StringComparer.Ordinal))
        {
            token.ThrowIfCancellationRequested();
            existingMeta.TryGetValue(fileKey, out var prev);

            if (prev is not null
                && prev.IsGzip == file.IsGzip
                && prev.FileSize == file.Length
                && prev.LastWriteTicks == file.LastWriteTicks)
            {
                continue;
            }

            var replaceExisting = prev is not null && (
                file.IsGzip
                || prev.IsGzip != file.IsGzip
                || file.Length < prev.ByteOffset);

            var startOffset = replaceExisting ? 0L : (prev?.ByteOffset ?? 0L);

            using var tx = conn.BeginTransaction();
            if (replaceExisting)
            {
                DeleteFileRows(conn, tx, source.Id, fileKey, file.Stream);
            }

            long newOffset;
            long inserted;
            if (file.IsGzip)
            {
                inserted = IngestGzipFile(conn, tx, source.Id, fileKey, file.DateJst, file.Stream, file.FullPath, token);
                newOffset = file.Length;
            }
            else
            {
                (inserted, newOffset) = IngestJsonlTail(conn, tx, source.Id, fileKey, file.DateJst, file.Stream, file.FullPath, startOffset, token);
            }

            UpsertIngestedMeta(conn, tx, source.Id, fileKey, file.IsGzip, file.Length, file.LastWriteTicks, newOffset);
            tx.Commit();

            filesUpdated++;
            totalInserted += inserted;
        }

        return new TelemetrySourceSyncResultDto(
            source.Id, source.Label, true, null,
            discovered.Count, filesUpdated, totalInserted, 0);
    }

    private sealed record IngestedMeta(bool IsGzip, long FileSize, long LastWriteTicks, long ByteOffset);

    private static Dictionary<string, IngestedMeta> LoadIngestedMeta(SqliteConnection conn, string sourceId)
    {
        var map = new Dictionary<string, IngestedMeta>(StringComparer.OrdinalIgnoreCase);
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT file_key, is_gzip, file_size, last_write_ticks, byte_offset FROM ingested_files WHERE source_id = $src";
        cmd.Parameters.AddWithValue("$src", sourceId);
        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            map[reader.GetString(0)] = new IngestedMeta(
                reader.GetInt32(1) != 0,
                reader.GetInt64(2),
                reader.GetInt64(3),
                reader.GetInt64(4));
        }
        return map;
    }

    private static void UpsertIngestedMeta(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, bool isGzip, long fileSize, long lastWriteTicks, long byteOffset)
    {
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO ingested_files(source_id, file_key, is_gzip, file_size, last_write_ticks, byte_offset)
            VALUES ($src, $key, $gz, $size, $ticks, $off)
            ON CONFLICT(source_id, file_key) DO UPDATE SET
                is_gzip = excluded.is_gzip,
                file_size = excluded.file_size,
                last_write_ticks = excluded.last_write_ticks,
                byte_offset = excluded.byte_offset;
            """;
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$key", fileKey);
        cmd.Parameters.AddWithValue("$gz", isGzip ? 1 : 0);
        cmd.Parameters.AddWithValue("$size", fileSize);
        cmd.Parameters.AddWithValue("$ticks", lastWriteTicks);
        cmd.Parameters.AddWithValue("$off", byteOffset);
        cmd.ExecuteNonQuery();
    }

    private static void DeleteFileRows(SqliteConnection conn, SqliteTransaction tx, string sourceId, string fileKey, string stream)
    {
        if (stream == "perf")
        {
            TelemetryPerfIngest.DeleteFileRows(conn, tx, sourceId, fileKey);
            return;
        }
        var table = stream switch
        {
            "combat" => "combat_encounters",
            "chat" => "chat_messages",
            "challenge" => "challenge_runs",
            "activity" => "activity_events",
            "snapshot" => "player_snapshots",
            _ => null
        };
        if (table is null) return;
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = $"DELETE FROM {table} WHERE source_id = $src AND file_key = $key";
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$key", fileKey);
        cmd.ExecuteNonQuery();
    }

    private static long IngestGzipFile(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string defaultDateJst, string stream, string fullPath, CancellationToken token)
    {
        long inserted = 0;
        using var fs = new FileStream(fullPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete, 65536, FileOptions.SequentialScan);
        using var gz = new GZipStream(fs, CompressionMode.Decompress);
        using var reader = new StreamReader(gz, Encoding.UTF8);
        string? line;
        while ((line = reader.ReadLine()) is not null)
        {
            token.ThrowIfCancellationRequested();
            if (string.IsNullOrWhiteSpace(line)) continue;
            if (TryIngestLine(conn, tx, sourceId, fileKey, defaultDateJst, stream, line))
                inserted++;
        }
        return inserted;
    }

    private static (long Inserted, long NewOffset) IngestJsonlTail(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string defaultDateJst, string stream, string fullPath, long startOffset, CancellationToken token)
    {
        long inserted = 0;
        using var fs = new FileStream(fullPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete, 65536, FileOptions.SequentialScan);
        if (startOffset > fs.Length) startOffset = 0;
        fs.Seek(startOffset, SeekOrigin.Begin);

        var buffer = new byte[65536];
        using var lineBytes = new MemoryStream(4096);
        long committedOffset = startOffset;
        long cursor = startOffset;

        int read;
        while ((read = fs.Read(buffer, 0, buffer.Length)) > 0)
        {
            token.ThrowIfCancellationRequested();
            for (var i = 0; i < read; i++)
            {
                var b = buffer[i];
                cursor++;
                if (b == (byte)'\n')
                {
                    if (lineBytes.Length > 0)
                    {
                        var text = Encoding.UTF8.GetString(lineBytes.GetBuffer(), 0, (int)lineBytes.Length).TrimEnd('\r');
                        if (!string.IsNullOrWhiteSpace(text)
                            && TryIngestLine(conn, tx, sourceId, fileKey, defaultDateJst, stream, text))
                        {
                            inserted++;
                        }
                        lineBytes.SetLength(0);
                    }
                    committedOffset = cursor;
                }
                else
                {
                    lineBytes.WriteByte(b);
                }
            }
        }
        return (inserted, committedOffset);
    }

    private static bool TryIngestLine(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string defaultDateJst, string stream, string line)
    {
        try
        {
            using var doc = JsonDocument.Parse(line);
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object) return false;
            var tsUtc = GetString(root, "ts") ?? DateTime.UtcNow.ToString("O", CultureInfo.InvariantCulture);
            var tsMs = ParseTimestampMs(tsUtc);
            var masterRev = GetString(root, "masterRev");

            return stream switch
            {
                "combat" => InsertCombat(conn, tx, sourceId, fileKey, defaultDateJst, tsUtc, tsMs, masterRev, root),
                "chat" => InsertChat(conn, tx, sourceId, fileKey, defaultDateJst, tsUtc, tsMs, root),
                "challenge" => InsertChallenge(conn, tx, sourceId, fileKey, defaultDateJst, tsUtc, tsMs, masterRev, root),
                "activity" => InsertActivity(conn, tx, sourceId, fileKey, defaultDateJst, tsUtc, tsMs, masterRev, root),
                "snapshot" => InsertSnapshot(conn, tx, sourceId, fileKey, defaultDateJst, tsUtc, tsMs, masterRev, root),
                "perf" => TelemetryPerfIngest.Insert(conn, tx, sourceId, fileKey, defaultDateJst, tsUtc, tsMs, root),
                _ => false
            };
        }
        catch (JsonException)
        {
            return false;
        }
    }

    private static bool InsertCombat(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, string tsUtc, long tsMs, string? masterRev, JsonElement root)
    {
        if (!root.TryGetProperty("target", out var target) || target.ValueKind != JsonValueKind.Object) return false;
        if (!root.TryGetProperty("participants", out var participants) || participants.ValueKind != JsonValueKind.Array) return false;

        long encounterRowId;
        using (var cmd = conn.CreateCommand())
        {
            cmd.Transaction = tx;
            cmd.CommandText = """
                INSERT INTO combat_encounters(
                    source_id, file_key, encounter_id, ts_utc, ts_ms, date_jst, master_rev,
                    context_type, world_id, challenge_id, run_id, outcome, duration_ms, party_size,
                    mob_id, mob_name, mob_level, mob_max_hp, is_boss)
                VALUES (
                    $src, $fkey, $eid, $ts, $tsms, $date, $rev,
                    $ctx, $world, $cid, $rid, $out, $dur, $psize,
                    $mid, $mname, $mlv, $mhp, $boss);
                SELECT last_insert_rowid();
                """;
            cmd.Parameters.AddWithValue("$src", sourceId);
            cmd.Parameters.AddWithValue("$fkey", fileKey);
            cmd.Parameters.AddWithValue("$eid", GetString(root, "encounterId") ?? Guid.NewGuid().ToString());
            cmd.Parameters.AddWithValue("$ts", tsUtc);
            cmd.Parameters.AddWithValue("$tsms", tsMs);
            cmd.Parameters.AddWithValue("$date", dateJst);
            cmd.Parameters.AddWithValue("$rev", (object?)masterRev ?? DBNull.Value);
            cmd.Parameters.AddWithValue("$ctx", GetString(root, "contextType") ?? "FIELD");
            cmd.Parameters.AddWithValue("$world", (object?)GetString(root, "worldId") ?? DBNull.Value);
            cmd.Parameters.AddWithValue("$cid", (object?)GetString(root, "challengeId") ?? DBNull.Value);
            cmd.Parameters.AddWithValue("$rid", (object?)GetString(root, "runId") ?? DBNull.Value);
            cmd.Parameters.AddWithValue("$out", GetString(root, "outcome") ?? "UNKNOWN");
            cmd.Parameters.AddWithValue("$dur", GetLong(root, "durationMs", 1L));
            cmd.Parameters.AddWithValue("$psize", GetInt(root, "partySize", 1));
            cmd.Parameters.AddWithValue("$mid", GetString(target, "mobId") ?? "unknown");
            cmd.Parameters.AddWithValue("$mname", GetString(target, "mobName") ?? "");
            cmd.Parameters.AddWithValue("$mlv", GetInt(target, "mobLevel", 0));
            cmd.Parameters.AddWithValue("$mhp", GetDouble(target, "mobMaxHp", 0d));
            cmd.Parameters.AddWithValue("$boss", GetBool(target, "isBoss") ? 1 : 0);
            encounterRowId = Convert.ToInt64(cmd.ExecuteScalar(), CultureInfo.InvariantCulture);
        }

        foreach (var p in participants.EnumerateArray())
        {
            if (p.ValueKind != JsonValueKind.Object) continue;
            long participantRowId;
            using (var cmd = conn.CreateCommand())
            {
                cmd.Transaction = tx;
                cmd.CommandText = """
                    INSERT INTO combat_participants(
                        encounter_row_id, user_uuid, account_id, mcid, account_name,
                        character_mode, class_id, player_level, class_level, rebirth,
                        weapon_item_id, weapon_enhance, engaged_ms, damage_taken, healing_done,
                        deaths, dodges, evades)
                    VALUES (
                        $eid, $uuid, $acc, $mcid, $aname,
                        $mode, $cls, $plv, $clv, $reb,
                        $wpn, $wenh, $eng, $taken, $heal,
                        $deaths, $dodges, $evades);
                    SELECT last_insert_rowid();
                    """;
                cmd.Parameters.AddWithValue("$eid", encounterRowId);
                cmd.Parameters.AddWithValue("$uuid", GetString(p, "userUuid") ?? "");
                cmd.Parameters.AddWithValue("$acc", GetString(p, "accountId") ?? "");
                cmd.Parameters.AddWithValue("$mcid", GetString(p, "mcid") ?? "");
                cmd.Parameters.AddWithValue("$aname", GetString(p, "accountName") ?? "");
                cmd.Parameters.AddWithValue("$mode", GetInt(p, "characterMode", 0));
                cmd.Parameters.AddWithValue("$cls", GetString(p, "classId") ?? "unknown");
                cmd.Parameters.AddWithValue("$plv", GetInt(p, "playerLevel", 1));
                cmd.Parameters.AddWithValue("$clv", GetInt(p, "classLevel", 1));
                cmd.Parameters.AddWithValue("$reb", GetBool(p, "rebirth") ? 1 : 0);
                cmd.Parameters.AddWithValue("$wpn", (object?)GetString(p, "weaponItemId") ?? DBNull.Value);
                cmd.Parameters.AddWithValue("$wenh", GetInt(p, "weaponEnhance", 0));
                cmd.Parameters.AddWithValue("$eng", Math.Max(1L, GetLong(p, "engagedMs", 1L)));
                cmd.Parameters.AddWithValue("$taken", GetDouble(p, "damageTaken", 0d));
                cmd.Parameters.AddWithValue("$heal", GetDouble(p, "healingDone", 0d));
                cmd.Parameters.AddWithValue("$deaths", GetInt(p, "deaths", 0));
                cmd.Parameters.AddWithValue("$dodges", GetInt(p, "dodges", 0));
                cmd.Parameters.AddWithValue("$evades", GetInt(p, "evades", 0));
                participantRowId = Convert.ToInt64(cmd.ExecuteScalar(), CultureInfo.InvariantCulture);
            }

            if (p.TryGetProperty("sources", out var sources) && sources.ValueKind == JsonValueKind.Array)
            {
                foreach (var s in sources.EnumerateArray())
                {
                    if (s.ValueKind != JsonValueKind.Object) continue;
                    using var scmd = conn.CreateCommand();
                    scmd.Transaction = tx;
                    scmd.CommandText = """
                        INSERT INTO combat_sources(
                            encounter_row_id, participant_row_id, source_type, skill_id, impl_id,
                            skill_level, sigil_ids_json, attack_kind, primary_element,
                            casts, cast_denied, hits, misses, crits, super_crits,
                            total_damage, health_damage, shield_damage, overkill_damage,
                            min_hit, max_hit, cast_time_ms, resource_type, resource_spent)
                        VALUES (
                            $eid, $pid, $stype, $sid, $iid,
                            $slv, $sigils, $akind, $elem,
                            $casts, $denied, $hits, $misses, $crits, $scrits,
                            $tdmg, $hdmg, $sdmg, $odmg,
                            $minh, $maxh, $ctime, $rtype, $rspnt);
                        """;
                    var sourceType = GetString(s, "sourceType") ?? "OTHER";
                    var skillId = GetString(s, "skillId")
                        ?? (string.Equals(sourceType, "NORMAL_ATTACK", StringComparison.OrdinalIgnoreCase) ? "__weapon_normal_attack__" : sourceType.ToLowerInvariant());
                    scmd.Parameters.AddWithValue("$eid", encounterRowId);
                    scmd.Parameters.AddWithValue("$pid", participantRowId);
                    scmd.Parameters.AddWithValue("$stype", sourceType);
                    scmd.Parameters.AddWithValue("$sid", skillId);
                    scmd.Parameters.AddWithValue("$iid", (object?)GetString(s, "implId") ?? DBNull.Value);
                    scmd.Parameters.AddWithValue("$slv", GetInt(s, "skillLevel", 0));
                    scmd.Parameters.AddWithValue("$sigils", s.TryGetProperty("sigilIds", out var sig) ? sig.GetRawText() : "[]");
                    scmd.Parameters.AddWithValue("$akind", (object?)GetString(s, "attackKind") ?? DBNull.Value);
                    scmd.Parameters.AddWithValue("$elem", (object?)GetString(s, "primaryElement") ?? DBNull.Value);
                    scmd.Parameters.AddWithValue("$casts", GetInt(s, "casts", 0));
                    scmd.Parameters.AddWithValue("$denied", GetInt(s, "castDenied", 0));
                    scmd.Parameters.AddWithValue("$hits", GetInt(s, "hits", 0));
                    scmd.Parameters.AddWithValue("$misses", GetInt(s, "misses", 0));
                    scmd.Parameters.AddWithValue("$crits", GetInt(s, "crits", 0));
                    scmd.Parameters.AddWithValue("$scrits", GetInt(s, "superCrits", 0));
                    scmd.Parameters.AddWithValue("$tdmg", GetDouble(s, "totalDamage", 0d));
                    scmd.Parameters.AddWithValue("$hdmg", GetDouble(s, "healthDamage", 0d));
                    scmd.Parameters.AddWithValue("$sdmg", GetDouble(s, "shieldDamage", 0d));
                    scmd.Parameters.AddWithValue("$odmg", GetDouble(s, "overkillDamage", 0d));
                    scmd.Parameters.AddWithValue("$minh", GetDouble(s, "minHit", 0d));
                    scmd.Parameters.AddWithValue("$maxh", GetDouble(s, "maxHit", 0d));
                    scmd.Parameters.AddWithValue("$ctime", GetLong(s, "castTimeMsTotal", 0L));
                    scmd.Parameters.AddWithValue("$rtype", (object?)GetString(s, "resourceType") ?? DBNull.Value);
                    scmd.Parameters.AddWithValue("$rspnt", GetDouble(s, "resourceSpent", 0d));
                    scmd.ExecuteNonQuery();
                }
            }
        }
        return true;
    }

    private static bool InsertChat(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, string tsUtc, long tsMs, JsonElement root)
    {
        var text = GetString(root, "text");
        if (string.IsNullOrEmpty(text)) return false;

        string? senderUuid = null, senderAcc = null, senderMcid = null, senderName = null, senderClass = null;
        int? senderLevel = null;
        int senderMode = 0;
        bool senderAdmin = false;
        if (root.TryGetProperty("sender", out var sender) && sender.ValueKind == JsonValueKind.Object)
        {
            senderUuid = GetString(sender, "userUuid");
            senderAcc = GetString(sender, "accountId");
            senderMcid = GetString(sender, "mcid");
            senderName = GetString(sender, "accountName");
            senderClass = GetString(sender, "classId");
            if (sender.TryGetProperty("level", out var lvEl) && lvEl.ValueKind == JsonValueKind.Number)
                senderLevel = lvEl.GetInt32();
            senderMode = GetInt(sender, "characterMode", 0);
            senderAdmin = GetBool(sender, "isAdmin");
        }

        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO chat_messages(
                source_id, file_key, msg_id, ts_utc, ts_ms, date_jst, channel, room_id, world_id,
                sender_uuid, sender_account_id, sender_mcid, sender_account_name, sender_class_id,
                sender_level, sender_mode, sender_is_admin, recipients_json, text, meta_json)
            VALUES (
                $src, $fkey, $mid, $ts, $tsms, $date, $ch, $room, $world,
                $suuid, $sacc, $smcid, $sname, $scls,
                $slv, $smode, $sadm, $rec, $text, $meta);
            """;
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$fkey", fileKey);
        cmd.Parameters.AddWithValue("$mid", (object?)GetString(root, "msgId") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$ts", tsUtc);
        cmd.Parameters.AddWithValue("$tsms", tsMs);
        cmd.Parameters.AddWithValue("$date", dateJst);
        cmd.Parameters.AddWithValue("$ch", (GetString(root, "channel") ?? "GLOBAL").ToUpperInvariant());
        cmd.Parameters.AddWithValue("$room", GetString(root, "roomId") ?? "global");
        cmd.Parameters.AddWithValue("$world", (object?)GetString(root, "worldId") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$suuid", (object?)senderUuid ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$sacc", (object?)senderAcc ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$smcid", (object?)senderMcid ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$sname", (object?)senderName ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$scls", (object?)senderClass ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$slv", (object?)senderLevel ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$smode", senderMode);
        cmd.Parameters.AddWithValue("$sadm", senderAdmin ? 1 : 0);
        cmd.Parameters.AddWithValue("$rec", root.TryGetProperty("recipients", out var rec) ? rec.GetRawText() : "[]");
        cmd.Parameters.AddWithValue("$text", text);
        cmd.Parameters.AddWithValue("$meta", root.TryGetProperty("meta", out var meta) ? meta.GetRawText() : DBNull.Value);
        cmd.ExecuteNonQuery();
        return true;
    }

    private static bool InsertChallenge(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, string tsUtc, long tsMs, string? masterRev, JsonElement root)
    {
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO challenge_runs(
                source_id, file_key, run_id, ts_utc, ts_ms, date_jst, master_rev,
                challenge_type, challenge_id, challenge_name, outcome,
                duration_ms, reached_stage, party_size, participants_json)
            VALUES (
                $src, $fkey, $rid, $ts, $tsms, $date, $rev,
                $ctype, $cid, $cname, $out,
                $dur, $stage, $psize, $parts);
            """;
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$fkey", fileKey);
        cmd.Parameters.AddWithValue("$rid", GetString(root, "runId") ?? Guid.NewGuid().ToString());
        cmd.Parameters.AddWithValue("$ts", tsUtc);
        cmd.Parameters.AddWithValue("$tsms", tsMs);
        cmd.Parameters.AddWithValue("$date", dateJst);
        cmd.Parameters.AddWithValue("$rev", (object?)masterRev ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$ctype", (GetString(root, "challengeType") ?? "DUNGEON").ToUpperInvariant());
        cmd.Parameters.AddWithValue("$cid", GetString(root, "challengeId") ?? "unknown");
        cmd.Parameters.AddWithValue("$cname", GetString(root, "challengeName") ?? "");
        cmd.Parameters.AddWithValue("$out", (GetString(root, "outcome") ?? "UNKNOWN").ToUpperInvariant());
        cmd.Parameters.AddWithValue("$dur", GetLong(root, "durationMs", 0L));
        cmd.Parameters.AddWithValue("$stage", GetInt(root, "reachedStage", 0));
        cmd.Parameters.AddWithValue("$psize", GetInt(root, "partySize", 1));
        cmd.Parameters.AddWithValue("$parts", root.TryGetProperty("participants", out var parts) ? parts.GetRawText() : "[]");
        cmd.ExecuteNonQuery();
        return true;
    }

    private static bool InsertActivity(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, string tsUtc, long tsMs, string? masterRev, JsonElement root)
    {
        var eventType = GetString(root, "eventType");
        if (string.IsNullOrEmpty(eventType)) return false;

        string? userUuid = null, accId = null, mcid = null, accName = null, clsId = null;
        int mode = 0, plv = 0;
        if (root.TryGetProperty("actor", out var actor) && actor.ValueKind == JsonValueKind.Object)
        {
            userUuid = GetString(actor, "userUuid");
            accId = GetString(actor, "accountId");
            mcid = GetString(actor, "mcid");
            accName = GetString(actor, "accountName");
            clsId = GetString(actor, "classId");
            mode = GetInt(actor, "characterMode", 0);
            plv = GetInt(actor, "playerLevel", 0);
        }

        string? targetUuid = null, targetAcc = null, targetMcid = null, targetName = null;
        if (root.TryGetProperty("targetPlayer", out var tp) && tp.ValueKind == JsonValueKind.Object)
        {
            targetUuid = GetString(tp, "userUuid");
            targetAcc = GetString(tp, "accountId");
            targetMcid = GetString(tp, "mcid");
            targetName = GetString(tp, "accountName");
        }

        var refId = GetString(root, "skillId")
            ?? GetString(root, "causeMobId")
            ?? GetString(root, "questId")
            ?? GetString(root, "operationId")
            ?? GetString(root, "challengeId");

        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO activity_events(
                source_id, file_key, ts_utc, ts_ms, date_jst, master_rev, event_type,
                user_uuid, account_id, mcid, account_name, character_mode, class_id, player_level,
                target_user_uuid, target_account_id, target_mcid, target_account_name,
                ref_id, ip_hash, gold, payload_json)
            VALUES (
                $src, $fkey, $ts, $tsms, $date, $rev, $etype,
                $uuid, $acc, $mcid, $aname, $mode, $cls, $plv,
                $tuuid, $tacc, $tmcid, $tname,
                $ref, $ip, $gold, $payload);
            """;
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$fkey", fileKey);
        cmd.Parameters.AddWithValue("$ts", tsUtc);
        cmd.Parameters.AddWithValue("$tsms", tsMs);
        cmd.Parameters.AddWithValue("$date", dateJst);
        cmd.Parameters.AddWithValue("$rev", (object?)masterRev ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$etype", eventType.ToUpperInvariant());
        cmd.Parameters.AddWithValue("$uuid", (object?)userUuid ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$acc", (object?)accId ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$mcid", (object?)mcid ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$aname", (object?)accName ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$mode", mode);
        cmd.Parameters.AddWithValue("$cls", (object?)clsId ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$plv", plv);
        cmd.Parameters.AddWithValue("$tuuid", (object?)targetUuid ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$tacc", (object?)targetAcc ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$tmcid", (object?)targetMcid ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$tname", (object?)targetName ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$ref", (object?)refId ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$ip", (object?)GetString(root, "ipHash") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$gold", GetLong(root, "gold", 0L));
        cmd.Parameters.AddWithValue("$payload", root.GetRawText());
        cmd.ExecuteNonQuery();
        return true;
    }

    private static bool InsertSnapshot(SqliteConnection conn, SqliteTransaction tx,
        string sourceId, string fileKey, string dateJst, string tsUtc, long tsMs, string? masterRev, JsonElement root)
    {
        var accId = GetString(root, "accountId");
        if (string.IsNullOrEmpty(accId)) return false;

        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO player_snapshots(
                source_id, file_key, ts_utc, ts_ms, date_jst, master_rev,
                user_uuid, account_id, mcid, account_name, character_mode, class_id,
                player_level, class_level, learned_skills_json, active_ring_json,
                left_click_skill, passive_slots_json, unlocked_tree_json, equipment_json)
            VALUES (
                $src, $fkey, $ts, $tsms, $date, $rev,
                $uuid, $acc, $mcid, $aname, $mode, $cls,
                $plv, $clv, $learned, $ring,
                $lclick, $passive, $tree, $equip);
            """;
        cmd.Parameters.AddWithValue("$src", sourceId);
        cmd.Parameters.AddWithValue("$fkey", fileKey);
        cmd.Parameters.AddWithValue("$ts", tsUtc);
        cmd.Parameters.AddWithValue("$tsms", tsMs);
        cmd.Parameters.AddWithValue("$date", dateJst);
        cmd.Parameters.AddWithValue("$rev", (object?)masterRev ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$uuid", GetString(root, "userUuid") ?? "");
        cmd.Parameters.AddWithValue("$acc", accId);
        cmd.Parameters.AddWithValue("$mcid", GetString(root, "mcid") ?? "");
        cmd.Parameters.AddWithValue("$aname", GetString(root, "accountName") ?? "");
        cmd.Parameters.AddWithValue("$mode", GetInt(root, "characterMode", 0));
        cmd.Parameters.AddWithValue("$cls", GetString(root, "classId") ?? "unknown");
        cmd.Parameters.AddWithValue("$plv", GetInt(root, "playerLevel", 1));
        cmd.Parameters.AddWithValue("$clv", GetInt(root, "classLevel", 1));
        cmd.Parameters.AddWithValue("$learned", root.TryGetProperty("learnedSkills", out var ls) ? ls.GetRawText() : "[]");
        cmd.Parameters.AddWithValue("$ring", root.TryGetProperty("activeRingSlots", out var ar) ? ar.GetRawText() : "[]");
        cmd.Parameters.AddWithValue("$lclick", (object?)GetString(root, "leftClickSkillId") ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$passive", root.TryGetProperty("passiveSlots", out var ps) ? ps.GetRawText() : "[]");
        cmd.Parameters.AddWithValue("$tree", root.TryGetProperty("unlockedTreeSkills", out var ut) ? ut.GetRawText() : "[]");
        cmd.Parameters.AddWithValue("$equip", root.TryGetProperty("equipment", out var eq) ? eq.GetRawText() : "{}");
        cmd.ExecuteNonQuery();
        return true;
    }

    private static string BuildWriteConnectionString(string path)
        => new SqliteConnectionStringBuilder { DataSource = path, Mode = SqliteOpenMode.ReadWriteCreate }.ToString();

    private static string BuildReadConnectionString(string path)
        => new SqliteConnectionStringBuilder { DataSource = path, Mode = SqliteOpenMode.ReadOnly }.ToString();

    private static string? GetString(JsonElement obj, string prop)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.String ? el.GetString() : null;

    private static int GetInt(JsonElement obj, string prop, int fallback)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.Number && el.TryGetInt32(out var n) ? n : fallback;

    private static long GetLong(JsonElement obj, string prop, long fallback)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.Number && el.TryGetInt64(out var n) ? n : fallback;

    private static double GetDouble(JsonElement obj, string prop, double fallback)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.Number && el.TryGetDouble(out var n) && double.IsFinite(n) ? n : fallback;

    private static bool GetBool(JsonElement obj, string prop)
        => obj.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.True;

    private static long ParseTimestampMs(string iso)
        => DateTimeOffset.TryParse(iso, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal | DateTimeStyles.AdjustToUniversal, out var dto)
            ? dto.ToUnixTimeMilliseconds()
            : DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    private const string SchemaSql = """
        PRAGMA journal_mode = WAL;
        PRAGMA foreign_keys = ON;

        CREATE TABLE IF NOT EXISTS ingested_files (
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            is_gzip INTEGER NOT NULL,
            file_size INTEGER NOT NULL,
            last_write_ticks INTEGER NOT NULL,
            byte_offset INTEGER NOT NULL,
            PRIMARY KEY (source_id, file_key)
        );

        CREATE TABLE IF NOT EXISTS combat_encounters (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            encounter_id TEXT NOT NULL,
            ts_utc TEXT NOT NULL,
            ts_ms INTEGER NOT NULL,
            date_jst TEXT NOT NULL,
            master_rev TEXT,
            context_type TEXT NOT NULL,
            world_id TEXT,
            challenge_id TEXT,
            run_id TEXT,
            outcome TEXT NOT NULL,
            duration_ms INTEGER NOT NULL,
            party_size INTEGER NOT NULL,
            mob_id TEXT NOT NULL,
            mob_name TEXT NOT NULL,
            mob_level INTEGER NOT NULL,
            mob_max_hp REAL NOT NULL,
            is_boss INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS combat_participants (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            encounter_row_id INTEGER NOT NULL REFERENCES combat_encounters(id) ON DELETE CASCADE,
            user_uuid TEXT NOT NULL,
            account_id TEXT NOT NULL,
            mcid TEXT NOT NULL,
            account_name TEXT NOT NULL,
            character_mode INTEGER NOT NULL,
            class_id TEXT NOT NULL,
            player_level INTEGER NOT NULL,
            class_level INTEGER NOT NULL,
            rebirth INTEGER NOT NULL,
            weapon_item_id TEXT,
            weapon_enhance INTEGER NOT NULL,
            engaged_ms INTEGER NOT NULL,
            damage_taken REAL NOT NULL,
            healing_done REAL NOT NULL,
            deaths INTEGER NOT NULL,
            dodges INTEGER NOT NULL,
            evades INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS combat_sources (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            encounter_row_id INTEGER NOT NULL REFERENCES combat_encounters(id) ON DELETE CASCADE,
            participant_row_id INTEGER NOT NULL REFERENCES combat_participants(id) ON DELETE CASCADE,
            source_type TEXT NOT NULL,
            skill_id TEXT NOT NULL,
            impl_id TEXT,
            skill_level INTEGER NOT NULL,
            sigil_ids_json TEXT NOT NULL,
            attack_kind TEXT,
            primary_element TEXT,
            casts INTEGER NOT NULL,
            cast_denied INTEGER NOT NULL,
            hits INTEGER NOT NULL,
            misses INTEGER NOT NULL,
            crits INTEGER NOT NULL,
            super_crits INTEGER NOT NULL,
            total_damage REAL NOT NULL,
            health_damage REAL NOT NULL,
            shield_damage REAL NOT NULL,
            overkill_damage REAL NOT NULL,
            min_hit REAL NOT NULL,
            max_hit REAL NOT NULL,
            cast_time_ms INTEGER NOT NULL,
            resource_type TEXT,
            resource_spent REAL NOT NULL
        );

        CREATE TABLE IF NOT EXISTS chat_messages (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            msg_id TEXT,
            ts_utc TEXT NOT NULL,
            ts_ms INTEGER NOT NULL,
            date_jst TEXT NOT NULL,
            channel TEXT NOT NULL,
            room_id TEXT NOT NULL,
            world_id TEXT,
            sender_uuid TEXT,
            sender_account_id TEXT,
            sender_mcid TEXT,
            sender_account_name TEXT,
            sender_class_id TEXT,
            sender_level INTEGER,
            sender_mode INTEGER NOT NULL,
            sender_is_admin INTEGER NOT NULL,
            recipients_json TEXT NOT NULL,
            text TEXT NOT NULL,
            meta_json TEXT
        );

        CREATE VIRTUAL TABLE IF NOT EXISTS chat_messages_fts USING fts5(
            text,
            sender_mcid,
            sender_account_name,
            content='chat_messages',
            content_rowid='id',
            tokenize='trigram'
        );

        CREATE TRIGGER IF NOT EXISTS chat_messages_ai AFTER INSERT ON chat_messages BEGIN
            INSERT INTO chat_messages_fts(rowid, text, sender_mcid, sender_account_name)
            VALUES (new.id, new.text, coalesce(new.sender_mcid, ''), coalesce(new.sender_account_name, ''));
        END;

        CREATE TRIGGER IF NOT EXISTS chat_messages_ad AFTER DELETE ON chat_messages BEGIN
            INSERT INTO chat_messages_fts(chat_messages_fts, rowid, text, sender_mcid, sender_account_name)
            VALUES ('delete', old.id, old.text, coalesce(old.sender_mcid, ''), coalesce(old.sender_account_name, ''));
        END;

        CREATE TABLE IF NOT EXISTS challenge_runs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            run_id TEXT NOT NULL,
            ts_utc TEXT NOT NULL,
            ts_ms INTEGER NOT NULL,
            date_jst TEXT NOT NULL,
            master_rev TEXT,
            challenge_type TEXT NOT NULL,
            challenge_id TEXT NOT NULL,
            challenge_name TEXT NOT NULL,
            outcome TEXT NOT NULL,
            duration_ms INTEGER NOT NULL,
            reached_stage INTEGER NOT NULL,
            party_size INTEGER NOT NULL,
            participants_json TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS activity_events (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            ts_utc TEXT NOT NULL,
            ts_ms INTEGER NOT NULL,
            date_jst TEXT NOT NULL,
            master_rev TEXT,
            event_type TEXT NOT NULL,
            user_uuid TEXT,
            account_id TEXT,
            mcid TEXT,
            account_name TEXT,
            character_mode INTEGER NOT NULL,
            class_id TEXT,
            player_level INTEGER NOT NULL,
            target_user_uuid TEXT,
            target_account_id TEXT,
            target_mcid TEXT,
            target_account_name TEXT,
            ref_id TEXT,
            ip_hash TEXT,
            gold INTEGER NOT NULL,
            payload_json TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS player_snapshots (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id TEXT NOT NULL,
            file_key TEXT NOT NULL,
            ts_utc TEXT NOT NULL,
            ts_ms INTEGER NOT NULL,
            date_jst TEXT NOT NULL,
            master_rev TEXT,
            user_uuid TEXT NOT NULL,
            account_id TEXT NOT NULL,
            mcid TEXT NOT NULL,
            account_name TEXT NOT NULL,
            character_mode INTEGER NOT NULL,
            class_id TEXT NOT NULL,
            player_level INTEGER NOT NULL,
            class_level INTEGER NOT NULL,
            learned_skills_json TEXT NOT NULL,
            active_ring_json TEXT NOT NULL,
            left_click_skill TEXT,
            passive_slots_json TEXT NOT NULL,
            unlocked_tree_json TEXT NOT NULL,
            equipment_json TEXT NOT NULL
        );

        CREATE INDEX IF NOT EXISTS idx_ce_filter ON combat_encounters(source_id, date_jst, mob_id, context_type);
        CREATE INDEX IF NOT EXISTS idx_ce_file ON combat_encounters(source_id, file_key);
        CREATE INDEX IF NOT EXISTS idx_ce_run ON combat_encounters(run_id);
        CREATE INDEX IF NOT EXISTS idx_cp_enc ON combat_participants(encounter_row_id, class_id, account_id);
        CREATE INDEX IF NOT EXISTS idx_cp_acc ON combat_participants(account_id);
        CREATE INDEX IF NOT EXISTS idx_cs_part ON combat_sources(participant_row_id, skill_id);
        CREATE INDEX IF NOT EXISTS idx_cs_skill ON combat_sources(skill_id);
        CREATE INDEX IF NOT EXISTS idx_chat_filter ON chat_messages(source_id, date_jst, channel, ts_ms DESC);
        CREATE INDEX IF NOT EXISTS idx_chat_room ON chat_messages(room_id, ts_ms);
        CREATE INDEX IF NOT EXISTS idx_chat_file ON chat_messages(source_id, file_key);
        CREATE INDEX IF NOT EXISTS idx_chal_filter ON challenge_runs(source_id, date_jst, challenge_id);
        CREATE INDEX IF NOT EXISTS idx_chal_file ON challenge_runs(source_id, file_key);
        CREATE INDEX IF NOT EXISTS idx_act_filter ON activity_events(source_id, date_jst, event_type, ts_ms DESC);
        CREATE INDEX IF NOT EXISTS idx_act_acc ON activity_events(account_id, ts_ms DESC);
        CREATE INDEX IF NOT EXISTS idx_act_ip ON activity_events(ip_hash);
        CREATE INDEX IF NOT EXISTS idx_act_file ON activity_events(source_id, file_key);
        CREATE INDEX IF NOT EXISTS idx_snap_acc ON player_snapshots(source_id, date_jst, account_id, ts_ms DESC);
        CREATE INDEX IF NOT EXISTS idx_snap_file ON player_snapshots(source_id, file_key);
        """;
}
