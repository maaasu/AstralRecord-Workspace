using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using AstralRecordApi.Models;
using Microsoft.AspNetCore.WebUtilities;
using Microsoft.Data.Sqlite;

namespace AstralRecordApi.Repositories;

public sealed class BuildTicketRepository(
    IConfiguration configuration, IWebHostEnvironment environment, TimeProvider timeProvider) : IBuildTicketRepository
{
    public static readonly TimeSpan RetentionPeriod = TimeSpan.FromDays(7);
    public static readonly TimeSpan PresenceTtl = TimeSpan.FromSeconds(15);
    public static readonly TimeSpan ServerOnlineTtl = TimeSpan.FromSeconds(15);
    public static readonly TimeSpan TeleportRequestTtl = TimeSpan.FromSeconds(30);
    public static readonly TimeSpan ApplyRequestRetention = TimeSpan.FromMinutes(10);
    public const int MaxSchemBytes = 16 * 1024 * 1024;
    public const long MaxSelectionVolume = 2_000_000;
    private const int MaxTitleLength = 120;
    private const int MaxNoteLength = 500;
    private const string ShortIdAlphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

    private readonly string? _databasePath = GetDatabasePath(configuration["BuilderSchematics:RootPath"], environment);
    private readonly object _initializationLock = new();
    private volatile bool _initialized;

    public bool IsEnabled => _databasePath is not null;

    public int PurgeExpired()
    {
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var deleted = PurgeExpiredInternal(connection, transaction, timeProvider.GetUtcNow());
        transaction.Commit();
        return deleted;
    }

    public IReadOnlyList<BuildTicketSummary> ListTickets(IReadOnlyDictionary<Guid, string> playerNames)
    {
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        PurgeExpiredInternal(connection, transaction, timeProvider.GetUtcNow());
        var list = new List<BuildTicketSummary>();
        using var command = Command(connection, transaction, """
            SELECT ticket_id, short_id, title, status, world_id,
                   min_x, min_y, min_z, max_x, max_y, max_z,
                   data_version, owner_uuid, assigned_to_uuid, note,
                   latest_revision, created_at_utc, updated_at_utc
            FROM build_tickets
            ORDER BY updated_at_utc DESC, created_at_utc DESC
            """);
        using var reader = command.ExecuteReader();
        while (reader.Read())
        {
            list.Add(ReadSummary(reader, playerNames));
        }
        transaction.Commit();
        return list;
    }

    public BuildTicketDetail? GetTicket(string idOrShortId, IReadOnlyDictionary<Guid, string> playerNames)
    {
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        PurgeExpiredInternal(connection, transaction, timeProvider.GetUtcNow());
        var detail = ReadDetail(connection, transaction, idOrShortId, playerNames);
        transaction.Commit();
        return detail;
    }

    public BuildTicketDetail CreateTicket(
        Guid ownerUuid,
        string? title,
        string worldId,
        BuildTicketBounds bounds,
        int dataVersion,
        byte[] sourceSchem,
        IReadOnlyDictionary<Guid, string> playerNames)
    {
        if (ownerUuid == Guid.Empty) throw new ArgumentException("作成者UUIDが不正です。");
        if (string.IsNullOrWhiteSpace(worldId) || worldId.Trim().Length > 100)
            throw new ArgumentException("ワールドIDが不正です。");
        var normalizedWorldId = worldId.Trim();
        var normalizedTitle = NormalizeOptionalText(title, MaxTitleLength, "タイトル");
        ValidateBounds(bounds);
        ValidateGzipSchem(sourceSchem);
        if (dataVersion <= 0) throw new ArgumentException("DataVersionが不正です。");

        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        PurgeExpiredInternal(connection, transaction, now);

        using (var overlapCheck = Command(connection, transaction, """
            SELECT short_id, min_x, min_y, min_z, max_x, max_y, max_z
            FROM build_tickets
            WHERE lower(world_id) = lower($world)
            """, ("$world", normalizedWorldId)))
        using (var reader = overlapCheck.ExecuteReader())
        {
            while (reader.Read())
            {
                var existing = new BuildTicketBounds(
                    reader.GetInt32(1), reader.GetInt32(2), reader.GetInt32(3),
                    reader.GetInt32(4), reader.GetInt32(5), reader.GetInt32(6));
                if (bounds.Overlaps(existing))
                {
                    var conflictId = reader.GetString(0);
                    throw new BuildTicketConflictException($"選択範囲が既存チケット（{conflictId}）と重複しています。");
                }
            }
        }

        var ticketId = Guid.NewGuid();
        var shortId = GenerateUniqueShortId(connection, transaction);
        var sha256 = ComputeSha256(sourceSchem);
        var nowMs = now.ToUnixTimeMilliseconds();

        using (var insert = Command(connection, transaction, """
            INSERT INTO build_tickets (
                ticket_id, short_id, title, status, world_id,
                min_x, min_y, min_z, max_x, max_y, max_z,
                data_version, owner_uuid, assigned_to_uuid, note,
                source_schem, source_sha256, source_bytes,
                latest_revision, created_at_utc, updated_at_utc
            ) VALUES (
                $id, $short, $title, $status, $world,
                $minX, $minY, $minZ, $maxX, $maxY, $maxZ,
                $dataVersion, $owner, NULL, NULL,
                $source, $sha, $bytes,
                0, $now, $now
            )
            """,
            ("$id", ticketId), ("$short", shortId), ("$title", (object?)normalizedTitle ?? DBNull.Value),
            ("$status", BuildTicketStatus.Open), ("$world", normalizedWorldId),
            ("$minX", bounds.MinX), ("$minY", bounds.MinY), ("$minZ", bounds.MinZ),
            ("$maxX", bounds.MaxX), ("$maxY", bounds.MaxY), ("$maxZ", bounds.MaxZ),
            ("$dataVersion", dataVersion), ("$owner", ownerUuid),
            ("$source", sourceSchem), ("$sha", sha256), ("$bytes", sourceSchem.Length),
            ("$now", nowMs)))
        {
            insert.ExecuteNonQuery();
        }

        var created = ReadDetail(connection, transaction, ticketId.ToString("D"), playerNames)!;
        transaction.Commit();
        return created;
    }

    public BuildTicketDetail? UpdateMetadata(
        string idOrShortId,
        UpdateBuildTicketMetadataRequest request,
        IReadOnlyDictionary<Guid, string> playerNames)
    {
        var normalizedTitle = request.UpdateTitle ? NormalizeOptionalText(request.Title, MaxTitleLength, "タイトル") : null;
        var normalizedNote = request.UpdateNote ? NormalizeOptionalText(request.Note, MaxNoteLength, "メモ") : null;

        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        PurgeExpiredInternal(connection, transaction, now);
        var ticketId = ResolveTicketId(connection, transaction, idOrShortId);
        if (ticketId is null)
        {
            transaction.Commit();
            return null;
        }

        var sets = new List<string> { "updated_at_utc = $now" };
        var parameters = new List<(string, object)> { ("$id", ticketId.Value), ("$now", now.ToUnixTimeMilliseconds()) };
        if (request.UpdateTitle)
        {
            sets.Add("title = $title");
            parameters.Add(("$title", (object?)normalizedTitle ?? DBNull.Value));
        }
        if (request.UpdateNote)
        {
            sets.Add("note = $note");
            parameters.Add(("$note", (object?)normalizedNote ?? DBNull.Value));
        }
        if (request.UpdateAssignee)
        {
            sets.Add("assigned_to_uuid = $assignee");
            parameters.Add(("$assignee", request.AssignedToUuid is Guid assignee && assignee != Guid.Empty
                ? assignee.ToString("D") : DBNull.Value));
        }

        using (var update = Command(connection, transaction,
            $"UPDATE build_tickets SET {string.Join(", ", sets)} WHERE ticket_id = $id", [.. parameters]))
        {
            update.ExecuteNonQuery();
        }

        var detail = ReadDetail(connection, transaction, ticketId.Value.ToString("D"), playerNames);
        transaction.Commit();
        return detail;
    }

    public BuildTicketDetail? SubmitCandidate(
        string idOrShortId,
        string sourceType,
        Guid? submittedByUuid,
        string? note,
        byte[] candidateSchem,
        IReadOnlyDictionary<Guid, string> playerNames)
    {
        if (!BuildTicketSourceType.IsValid(sourceType))
            throw new ArgumentException("提出種別が不正です。");
        var normalizedNote = NormalizeOptionalText(note, MaxNoteLength, "メモ");
        ValidateGzipSchem(candidateSchem);

        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        PurgeExpiredInternal(connection, transaction, now);
        var ticketId = ResolveTicketId(connection, transaction, idOrShortId);
        if (ticketId is null)
        {
            transaction.Commit();
            return null;
        }

        int nextRevision;
        using (var current = Command(connection, transaction,
            "SELECT latest_revision FROM build_tickets WHERE ticket_id = $id", ("$id", ticketId.Value)))
        {
            nextRevision = Convert.ToInt32(current.ExecuteScalar()!) + 1;
        }

        var sha256 = ComputeSha256(candidateSchem);
        var nowMs = now.ToUnixTimeMilliseconds();
        using (var insertRev = Command(connection, transaction, """
            INSERT INTO build_ticket_revisions (
                ticket_id, revision, source_type, submitted_by_uuid, note,
                candidate_schem, candidate_sha256, candidate_bytes, created_at_utc
            ) VALUES ($id, $rev, $type, $actor, $note, $content, $sha, $bytes, $now)
            """,
            ("$id", ticketId.Value), ("$rev", nextRevision), ("$type", sourceType),
            ("$actor", submittedByUuid is Guid actor && actor != Guid.Empty ? actor.ToString("D") : DBNull.Value),
            ("$note", (object?)normalizedNote ?? DBNull.Value),
            ("$content", candidateSchem), ("$sha", sha256), ("$bytes", candidateSchem.Length), ("$now", nowMs)))
        {
            insertRev.ExecuteNonQuery();
        }

        using (var updateTicket = Command(connection, transaction, """
            UPDATE build_tickets
            SET latest_revision = $rev, status = $status, updated_at_utc = $now
            WHERE ticket_id = $id
            """, ("$rev", nextRevision), ("$status", BuildTicketStatus.CandidateReady),
            ("$now", nowMs), ("$id", ticketId.Value)))
        {
            updateTicket.ExecuteNonQuery();
        }

        var detail = ReadDetail(connection, transaction, ticketId.Value.ToString("D"), playerNames);
        transaction.Commit();
        return detail;
    }

    public BuildTicketDetail? MarkApplied(string idOrShortId, IReadOnlyDictionary<Guid, string> playerNames)
    {
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        PurgeExpiredInternal(connection, transaction, now);
        var ticketId = ResolveTicketId(connection, transaction, idOrShortId);
        if (ticketId is null)
        {
            transaction.Commit();
            return null;
        }

        using (var update = Command(connection, transaction, """
            UPDATE build_tickets
            SET status = $status, updated_at_utc = $now
            WHERE ticket_id = $id
            """, ("$status", BuildTicketStatus.Applied), ("$now", now.ToUnixTimeMilliseconds()), ("$id", ticketId.Value)))
        {
            update.ExecuteNonQuery();
        }

        var detail = ReadDetail(connection, transaction, ticketId.Value.ToString("D"), playerNames);
        transaction.Commit();
        return detail;
    }

    public bool DeleteTicket(string idOrShortId)
    {
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        PurgeExpiredInternal(connection, transaction, timeProvider.GetUtcNow());
        var ticketId = ResolveTicketId(connection, transaction, idOrShortId);
        if (ticketId is null)
        {
            transaction.Commit();
            return false;
        }

        using (var delApply = Command(connection, transaction,
            "DELETE FROM builder_apply_requests WHERE ticket_id = $id", ("$id", ticketId.Value)))
        {
            delApply.ExecuteNonQuery();
        }
        using (var delTp = Command(connection, transaction,
            "DELETE FROM builder_teleport_requests WHERE ticket_id = $id", ("$id", ticketId.Value)))
        {
            delTp.ExecuteNonQuery();
        }
        using (var delRev = Command(connection, transaction,
            "DELETE FROM build_ticket_revisions WHERE ticket_id = $id", ("$id", ticketId.Value)))
        {
            delRev.ExecuteNonQuery();
        }
        int deleted;
        using (var delTicket = Command(connection, transaction,
            "DELETE FROM build_tickets WHERE ticket_id = $id", ("$id", ticketId.Value)))
        {
            deleted = delTicket.ExecuteNonQuery();
        }
        transaction.Commit();
        return deleted > 0;
    }

    public BuildTicketBinaryResult? GetSourceBinary(string idOrShortId)
    {
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        PurgeExpiredInternal(connection, transaction, timeProvider.GetUtcNow());
        var ticketId = ResolveTicketId(connection, transaction, idOrShortId);
        if (ticketId is null)
        {
            transaction.Commit();
            return null;
        }

        using var command = Command(connection, transaction, """
            SELECT short_id, source_sha256, source_schem
            FROM build_tickets WHERE ticket_id = $id
            """, ("$id", ticketId.Value));
        using var reader = command.ExecuteReader();
        if (!reader.Read())
        {
            transaction.Commit();
            return null;
        }
        var result = new BuildTicketBinaryResult(
            $"{reader.GetString(0)}-source.schem",
            reader.GetString(1),
            (byte[])reader[2]);
        transaction.Commit();
        return result;
    }

    public BuildTicketBinaryResult? GetCandidateBinary(string idOrShortId, int? revision = null)
    {
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        PurgeExpiredInternal(connection, transaction, timeProvider.GetUtcNow());
        var ticketId = ResolveTicketId(connection, transaction, idOrShortId);
        if (ticketId is null)
        {
            transaction.Commit();
            return null;
        }

        using var command = revision.HasValue
            ? Command(connection, transaction, """
                SELECT t.short_id, r.revision, r.candidate_sha256, r.candidate_schem
                FROM build_ticket_revisions r
                JOIN build_tickets t ON t.ticket_id = r.ticket_id
                WHERE r.ticket_id = $id AND r.revision = $rev
                """, ("$id", ticketId.Value), ("$rev", revision.Value))
            : Command(connection, transaction, """
                SELECT t.short_id, r.revision, r.candidate_sha256, r.candidate_schem
                FROM build_ticket_revisions r
                JOIN build_tickets t ON t.ticket_id = r.ticket_id
                WHERE r.ticket_id = $id
                ORDER BY r.revision DESC
                LIMIT 1
                """, ("$id", ticketId.Value));
        using var reader = command.ExecuteReader();
        if (!reader.Read())
        {
            transaction.Commit();
            return null;
        }
        var result = new BuildTicketBinaryResult(
            $"{reader.GetString(0)}-v{reader.GetInt32(1)}.schem",
            reader.GetString(2),
            (byte[])reader[3]);
        transaction.Commit();
        return result;
    }

    public BuilderTokenStatusResponse GetTokenStatus(Guid userUuid)
    {
        using var connection = OpenDatabase();
        using var command = Command(connection, null, """
            SELECT created_at_utc, last_used_at_utc
            FROM builder_tokens WHERE user_uuid = $owner
            """, ("$owner", userUuid));
        using var reader = command.ExecuteReader();
        if (!reader.Read()) return new BuilderTokenStatusResponse(false, null, null);
        var createdAt = DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(0));
        DateTimeOffset? lastUsedAt = reader.IsDBNull(1) ? null : DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(1));
        return new BuilderTokenStatusResponse(true, createdAt, lastUsedAt);
    }

    public IssueBuilderTokenResponse IssueToken(Guid userUuid)
    {
        if (userUuid == Guid.Empty) throw new ArgumentException("ユーザーUUIDが不正です。");
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        var token = "ab_" + WebEncoders.Base64UrlEncode(RandomNumberGenerator.GetBytes(32));
        using var command = Command(connection, transaction, """
            INSERT INTO builder_tokens (user_uuid, token_hash, created_at_utc, last_used_at_utc)
            VALUES ($owner, $hash, $now, NULL)
            ON CONFLICT (user_uuid) DO UPDATE SET token_hash = $hash, created_at_utc = $now, last_used_at_utc = NULL
            """, ("$owner", userUuid), ("$hash", HashToken(token)), ("$now", now.ToUnixTimeMilliseconds()));
        command.ExecuteNonQuery();
        transaction.Commit();
        return new IssueBuilderTokenResponse(token, now);
    }

    public bool RevokeToken(Guid userUuid)
    {
        using var connection = OpenDatabase();
        using var command = Command(connection, null,
            "DELETE FROM builder_tokens WHERE user_uuid = $owner", ("$owner", userUuid));
        return command.ExecuteNonQuery() > 0;
    }

    public Guid? ResolveTokenOwner(string token)
    {
        if (string.IsNullOrWhiteSpace(token) || token.Length > 128) return null;
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        Guid? owner = null;
        using (var lookup = Command(connection, transaction,
            "SELECT user_uuid FROM builder_tokens WHERE token_hash = $hash", ("$hash", HashToken(token.Trim()))))
        {
            if (lookup.ExecuteScalar() is string raw && Guid.TryParse(raw, out var parsed))
                owner = parsed;
        }
        if (owner is Guid found)
        {
            using var touch = Command(connection, transaction,
                "UPDATE builder_tokens SET last_used_at_utc = $now WHERE user_uuid = $owner",
                ("$now", timeProvider.GetUtcNow().ToUnixTimeMilliseconds()), ("$owner", found));
            touch.ExecuteNonQuery();
        }
        transaction.Commit();
        return owner;
    }

    public BuilderRuntimeSyncResponse SyncRuntime(
        string serverId,
        IReadOnlyCollection<Guid> onlineBuilderUuids,
        IReadOnlyCollection<BuilderRuntimeWorldReport>? loadedWorlds = null)
    {
        var normalizedServerId = string.IsNullOrWhiteSpace(serverId) ? "dev" : serverId.Trim();
        if (normalizedServerId.Length > 64) normalizedServerId = normalizedServerId[..64];
        var onlineList = (onlineBuilderUuids ?? Array.Empty<Guid>())
            .Where(u => u != Guid.Empty)
            .Distinct()
            .ToList();

        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        var nowMs = now.ToUnixTimeMilliseconds();
        var presenceCutoff = now.Subtract(PresenceTtl).ToUnixTimeMilliseconds();
        var serverCutoff = now.Subtract(ServerOnlineTtl).ToUnixTimeMilliseconds();
        var teleportCutoff = now.Subtract(TeleportRequestTtl).ToUnixTimeMilliseconds();
        var applyRetentionCutoff = now.Subtract(ApplyRequestRetention).ToUnixTimeMilliseconds();

        PurgeExpiredInternal(connection, transaction, now);

        using (var cleanServers = Command(connection, transaction,
            "DELETE FROM builder_runtime_servers WHERE updated_at_utc <= $cutoff", ("$cutoff", serverCutoff)))
        {
            cleanServers.ExecuteNonQuery();
        }
        using (var upsertServer = Command(connection, transaction, """
            INSERT INTO builder_runtime_servers (server_id, updated_at_utc)
            VALUES ($server, $now)
            ON CONFLICT (server_id) DO UPDATE SET updated_at_utc = $now
            """, ("$server", normalizedServerId), ("$now", nowMs)))
        {
            upsertServer.ExecuteNonQuery();
        }

        if (loadedWorlds is not null)
        {
            using (var cleanWorlds = Command(connection, transaction, """
                DELETE FROM builder_world_snapshots
                WHERE server_id = $server OR updated_at_utc <= $cutoff
                """, ("$server", normalizedServerId), ("$cutoff", serverCutoff)))
            {
                cleanWorlds.ExecuteNonQuery();
            }

            foreach (var world in loadedWorlds)
            {
                if (string.IsNullOrWhiteSpace(world.WorldId)) continue;
                var wid = world.WorldId.Trim();
                if (wid.Length > 80) wid = wid[..80];
                var dname = string.IsNullOrWhiteSpace(world.DisplayName) ? wid : world.DisplayName.Trim();
                if (dname.Length > 120) dname = dname[..120];
                using var upsertWorld = Command(connection, transaction, """
                    INSERT INTO builder_world_snapshots (
                        world_id, server_id, display_name, category, is_temporary,
                        icon_material, description, generator_type, dimension, seed,
                        flat_preset, flat_layers, source_world_id, daylight_cycle, fixed_time,
                        weather, spawn_x, spawn_y, spawn_z, created_at_utc, updated_at_utc)
                    VALUES (
                        $wid, $server, $dname, $cat, $temp,
                        $icon, $desc, $gen, $dim, $seed,
                        $fp, $fl, $src, $daylight, $ftime,
                        $weather, $sx, $sy, $sz, $created, $now)
                    ON CONFLICT (world_id, server_id) DO UPDATE SET
                        display_name = $dname, category = $cat, is_temporary = $temp,
                        icon_material = $icon, description = $desc, generator_type = $gen,
                        dimension = $dim, seed = $seed, flat_preset = $fp, flat_layers = $fl,
                        source_world_id = $src, daylight_cycle = $daylight, fixed_time = $ftime,
                        weather = $weather, spawn_x = $sx, spawn_y = $sy, spawn_z = $sz,
                        created_at_utc = $created, updated_at_utc = $now
                    """,
                    ("$wid", wid),
                    ("$server", normalizedServerId),
                    ("$dname", dname),
                    ("$cat", string.IsNullOrWhiteSpace(world.Category) ? "OVERWORLD" : world.Category.Trim()),
                    ("$temp", world.IsTemporary ? 1 : 0),
                    ("$icon", (object?)world.IconMaterial ?? DBNull.Value),
                    ("$desc", (object?)world.Description ?? DBNull.Value),
                    ("$gen", (object?)world.GeneratorType ?? DBNull.Value),
                    ("$dim", (object?)world.Dimension ?? DBNull.Value),
                    ("$seed", world.Seed.HasValue ? world.Seed.Value : DBNull.Value),
                    ("$fp", (object?)world.FlatPreset ?? DBNull.Value),
                    ("$fl", (object?)world.FlatLayers ?? DBNull.Value),
                    ("$src", (object?)world.SourceWorldId ?? DBNull.Value),
                    ("$daylight", world.DaylightCycle ? 1 : 0),
                    ("$ftime", world.FixedTime),
                    ("$weather", string.IsNullOrWhiteSpace(world.Weather) ? BuilderWorldWeather.Clear : world.Weather.Trim()),
                    ("$sx", world.SpawnX),
                    ("$sy", world.SpawnY),
                    ("$sz", world.SpawnZ),
                    ("$created", world.CreatedAtUtc.HasValue ? world.CreatedAtUtc.Value.ToUnixTimeMilliseconds() : DBNull.Value),
                    ("$now", nowMs));
                upsertWorld.ExecuteNonQuery();
            }
        }

        using (var cleanPresence = Command(connection, transaction, """
            DELETE FROM builder_online_presence
            WHERE server_id = $server OR updated_at_utc <= $cutoff
            """, ("$server", normalizedServerId), ("$cutoff", presenceCutoff)))
        {
            cleanPresence.ExecuteNonQuery();
        }

        foreach (var userUuid in onlineList)
        {
            using var upsert = Command(connection, transaction, """
                INSERT INTO builder_online_presence (user_uuid, server_id, updated_at_utc)
                VALUES ($user, $server, $now)
                ON CONFLICT (user_uuid) DO UPDATE SET server_id = $server, updated_at_utc = $now
                """, ("$user", userUuid), ("$server", normalizedServerId), ("$now", nowMs));
            upsert.ExecuteNonQuery();
        }

        using (var cleanTeleports = Command(connection, transaction,
            "DELETE FROM builder_teleport_requests WHERE created_at_utc <= $cutoff", ("$cutoff", teleportCutoff)))
        {
            cleanTeleports.ExecuteNonQuery();
        }

        var teleports = new List<BuilderTeleportCommand>();
        foreach (var userUuid in onlineList)
        {
            using var selectTp = Command(connection, transaction, """
                SELECT request_id, user_uuid, ticket_id, short_id, world_id,
                       min_x, min_y, min_z, max_x, max_y, max_z
                FROM builder_teleport_requests
                WHERE user_uuid = $user
                """, ("$user", userUuid));
            using var reader = selectTp.ExecuteReader();
            if (reader.Read())
            {
                teleports.Add(new BuilderTeleportCommand(
                    Guid.Parse(reader.GetString(0)),
                    Guid.Parse(reader.GetString(1)),
                    Guid.Parse(reader.GetString(2)),
                    reader.GetString(3),
                    reader.GetString(4),
                    new BuildTicketBounds(
                        reader.GetInt32(5), reader.GetInt32(6), reader.GetInt32(7),
                        reader.GetInt32(8), reader.GetInt32(9), reader.GetInt32(10))));
            }
        }

        foreach (var tp in teleports)
        {
            using var delTp = Command(connection, transaction,
                "DELETE FROM builder_teleport_requests WHERE request_id = $id", ("$id", tp.RequestId));
            delTp.ExecuteNonQuery();
        }

        using (var cleanWorldTeleports = Command(connection, transaction,
            "DELETE FROM builder_world_teleport_requests WHERE created_at_utc <= $cutoff", ("$cutoff", teleportCutoff)))
        {
            cleanWorldTeleports.ExecuteNonQuery();
        }

        var worldTeleports = new List<BuilderWorldTeleportCommand>();
        foreach (var userUuid in onlineList)
        {
            using var selectWtp = Command(connection, transaction, """
                SELECT request_id, user_uuid, world_id
                FROM builder_world_teleport_requests
                WHERE user_uuid = $user
                """, ("$user", userUuid));
            using var reader = selectWtp.ExecuteReader();
            if (reader.Read())
            {
                worldTeleports.Add(new BuilderWorldTeleportCommand(
                    Guid.Parse(reader.GetString(0)),
                    Guid.Parse(reader.GetString(1)),
                    reader.GetString(2)));
            }
        }

        foreach (var wtp in worldTeleports)
        {
            using var delWtp = Command(connection, transaction,
                "DELETE FROM builder_world_teleport_requests WHERE request_id = $id", ("$id", wtp.RequestId));
            delWtp.ExecuteNonQuery();
        }

        using (var cleanApply = Command(connection, transaction,
            "DELETE FROM builder_apply_requests WHERE updated_at_utc <= $cutoff", ("$cutoff", applyRetentionCutoff)))
        {
            cleanApply.ExecuteNonQuery();
        }

        var applyCommands = new List<BuilderApplyCommand>();
        using (var selectApply = Command(connection, transaction, """
            SELECT r.request_id, r.ticket_id, r.short_id, t.world_id,
                   t.min_x, t.min_y, t.min_z, t.max_x, t.max_y, t.max_z,
                   r.revision, r.source_label
            FROM builder_apply_requests r
            JOIN build_tickets t ON t.ticket_id = r.ticket_id
            WHERE r.status = 'PENDING'
            ORDER BY r.created_at_utc ASC
            LIMIT 5
            """))
        using (var reader = selectApply.ExecuteReader())
        {
            while (reader.Read())
            {
                applyCommands.Add(new BuilderApplyCommand(
                    Guid.Parse(reader.GetString(0)),
                    Guid.Parse(reader.GetString(1)),
                    reader.GetString(2),
                    reader.GetString(3),
                    new BuildTicketBounds(
                        reader.GetInt32(4), reader.GetInt32(5), reader.GetInt32(6),
                        reader.GetInt32(7), reader.GetInt32(8), reader.GetInt32(9)),
                    reader.GetInt32(10),
                    reader.GetString(11)));
            }
        }

        foreach (var cmd in applyCommands)
        {
            using var markProcessing = Command(connection, transaction, """
                UPDATE builder_apply_requests
                SET status = 'PROCESSING', updated_at_utc = $now
                WHERE request_id = $id
                """, ("$now", nowMs), ("$id", cmd.RequestId));
            markProcessing.ExecuteNonQuery();
        }

        using (var cleanWorldActions = Command(connection, transaction,
            "DELETE FROM builder_world_actions WHERE updated_at_utc <= $cutoff", ("$cutoff", applyRetentionCutoff)))
        {
            cleanWorldActions.ExecuteNonQuery();
        }

        var worldActionCommands = new List<BuilderWorldActionCommand>();
        using (var selectWorldActions = Command(connection, transaction, """
            SELECT request_id, action_type, world_id, requested_by_uuid, payload_json
            FROM builder_world_actions
            WHERE status = 'PENDING'
            ORDER BY created_at_utc ASC
            LIMIT 5
            """))
        using (var reader = selectWorldActions.ExecuteReader())
        {
            while (reader.Read())
            {
                worldActionCommands.Add(new BuilderWorldActionCommand(
                    Guid.Parse(reader.GetString(0)),
                    reader.GetString(1),
                    reader.GetString(2),
                    reader.IsDBNull(3) ? null : Guid.Parse(reader.GetString(3)),
                    reader.GetString(4)));
            }
        }

        foreach (var cmd in worldActionCommands)
        {
            using var markProcessing = Command(connection, transaction, """
                UPDATE builder_world_actions
                SET status = 'PROCESSING', updated_at_utc = $now
                WHERE request_id = $id
                """, ("$now", nowMs), ("$id", cmd.RequestId));
            markProcessing.ExecuteNonQuery();
        }

        var openIds = new List<string>();
        using (var listIds = Command(connection, transaction,
            "SELECT short_id FROM build_tickets ORDER BY updated_at_utc DESC, created_at_utc DESC"))
        using (var reader = listIds.ExecuteReader())
        {
            while (reader.Read())
            {
                openIds.Add(reader.GetString(0));
            }
        }

        transaction.Commit();
        return new BuilderRuntimeSyncResponse(teleports, openIds, applyCommands, worldActionCommands, worldTeleports);
    }

    public BuilderServerStatusResponse GetServerStatus()
    {
        using var connection = OpenDatabase();
        var cutoff = timeProvider.GetUtcNow().Subtract(ServerOnlineTtl).ToUnixTimeMilliseconds();
        using var command = Command(connection, null, """
            SELECT server_id, updated_at_utc
            FROM builder_runtime_servers
            WHERE updated_at_utc > $cutoff
            ORDER BY updated_at_utc DESC
            LIMIT 1
            """, ("$cutoff", cutoff));
        using var reader = command.ExecuteReader();
        if (!reader.Read()) return new BuilderServerStatusResponse(false, null, null);
        return new BuilderServerStatusResponse(
            true,
            reader.GetString(0),
            DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(1)));
    }

    public BuilderOnlinePresenceResponse GetOnlinePresence(Guid userUuid)
    {
        using var connection = OpenDatabase();
        var now = timeProvider.GetUtcNow();
        var serverCutoff = now.Subtract(ServerOnlineTtl).ToUnixTimeMilliseconds();
        bool devOnline = false;
        string? devServerId = null;
        using (var serverCmd = Command(connection, null, """
            SELECT server_id FROM builder_runtime_servers
            WHERE updated_at_utc > $cutoff
            ORDER BY updated_at_utc DESC
            LIMIT 1
            """, ("$cutoff", serverCutoff)))
        {
            if (serverCmd.ExecuteScalar() is string s && !string.IsNullOrWhiteSpace(s))
            {
                devOnline = true;
                devServerId = s;
            }
        }

        if (userUuid == Guid.Empty) return new BuilderOnlinePresenceResponse(false, null, null, devOnline, devServerId);
        var cutoff = now.Subtract(PresenceTtl).ToUnixTimeMilliseconds();
        using var command = Command(connection, null, """
            SELECT server_id, updated_at_utc
            FROM builder_online_presence
            WHERE user_uuid = $user AND updated_at_utc > $cutoff
            """, ("$user", userUuid), ("$cutoff", cutoff));
        using var reader = command.ExecuteReader();
        if (!reader.Read()) return new BuilderOnlinePresenceResponse(false, null, null, devOnline, devServerId);
        return new BuilderOnlinePresenceResponse(
            true,
            reader.GetString(0),
            DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(1)),
            devOnline,
            devServerId);
    }

    public RequestBuildTicketApplyResponse? RequestApply(
        string idOrShortId, int? revision, Guid? requestedByUuid, string sourceLabel)
    {
        var label = string.IsNullOrWhiteSpace(sourceLabel) ? "WEB" : sourceLabel.Trim();
        if (label.Length > 32) label = label[..32];

        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        var nowMs = now.ToUnixTimeMilliseconds();
        var serverCutoff = now.Subtract(ServerOnlineTtl).ToUnixTimeMilliseconds();
        PurgeExpiredInternal(connection, transaction, now);

        var ticketId = ResolveTicketId(connection, transaction, idOrShortId);
        if (ticketId is null)
        {
            transaction.Commit();
            return null;
        }

        string shortId;
        int latestRevision;
        using (var ticketCmd = Command(connection, transaction,
            "SELECT short_id, latest_revision FROM build_tickets WHERE ticket_id = $id", ("$id", ticketId.Value)))
        using (var reader = ticketCmd.ExecuteReader())
        {
            if (!reader.Read())
            {
                transaction.Commit();
                return null;
            }
            shortId = reader.GetString(0);
            latestRevision = reader.GetInt32(1);
        }

        var targetRevision = revision ?? latestRevision;
        if (targetRevision <= 0)
        {
            throw new ArgumentException("まだ編集候補が提出されていません。");
        }
        using (var checkRev = Command(connection, transaction,
            "SELECT 1 FROM build_ticket_revisions WHERE ticket_id = $id AND revision = $rev",
            ("$id", ticketId.Value), ("$rev", targetRevision)))
        {
            if (checkRev.ExecuteScalar() is null)
            {
                throw new ArgumentException($"指定されたリビジョン v{targetRevision} が見つかりません。");
            }
        }

        string? onlineServerId = null;
        using (var serverCmd = Command(connection, transaction, """
            SELECT server_id FROM builder_runtime_servers
            WHERE updated_at_utc > $cutoff
            ORDER BY updated_at_utc DESC
            LIMIT 1
            """, ("$cutoff", serverCutoff)))
        {
            onlineServerId = serverCmd.ExecuteScalar() as string;
        }

        if (string.IsNullOrWhiteSpace(onlineServerId))
        {
            transaction.Commit();
            return new RequestBuildTicketApplyResponse(
                null,
                Queued: false,
                ServerOnline: false,
                Status: "SERVER_OFFLINE",
                ShortId: shortId,
                Revision: targetRevision,
                ServerId: null,
                Message: $"dev サーバーが停止中のため自動反映できません。起動後にゲーム内で /build ticket apply {shortId} {targetRevision} または Web のチケット詳細から反映してください。");
        }

        var requestId = Guid.NewGuid();
        using (var insert = Command(connection, transaction, """
            INSERT INTO builder_apply_requests (
                request_id, ticket_id, short_id, revision, requested_by_uuid, source_label,
                status, changed_blocks, applied_block_entities, applied_entities, error_message,
                created_at_utc, updated_at_utc)
            VALUES (
                $req, $ticket, $short, $rev, $actor, $source,
                'PENDING', NULL, NULL, NULL, NULL,
                $now, $now)
            """,
            ("$req", requestId), ("$ticket", ticketId.Value), ("$short", shortId), ("$rev", targetRevision),
            ("$actor", requestedByUuid is Guid actor && actor != Guid.Empty ? actor.ToString("D") : DBNull.Value),
            ("$source", label), ("$now", nowMs)))
        {
            insert.ExecuteNonQuery();
        }

        transaction.Commit();
        return new RequestBuildTicketApplyResponse(
            requestId,
            Queued: true,
            ServerOnline: true,
            Status: "PENDING",
            ShortId: shortId,
            Revision: targetRevision,
            ServerId: onlineServerId,
            Message: $"チケット {shortId} (v{targetRevision}) のサーバー反映を送信しました（{onlineServerId}）。");
    }

    public BuildTicketApplyStatusResponse? GetApplyRequest(Guid requestId)
    {
        if (requestId == Guid.Empty) return null;
        using var connection = OpenDatabase();
        using var command = Command(connection, null, """
            SELECT request_id, short_id, revision, source_label, status,
                   changed_blocks, applied_block_entities, applied_entities, error_message,
                   created_at_utc, updated_at_utc
            FROM builder_apply_requests
            WHERE request_id = $id
            """, ("$id", requestId));
        using var reader = command.ExecuteReader();
        return reader.Read() ? ReadApplyStatus(reader) : null;
    }

    public BuildTicketApplyStatusResponse? CompleteApplyRequest(Guid requestId, CompleteBuildTicketApplyRequest request)
    {
        if (requestId == Guid.Empty) return null;
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var nowMs = timeProvider.GetUtcNow().ToUnixTimeMilliseconds();
        var status = request.Succeeded ? "SUCCEEDED" : "FAILED";
        var error = NormalizeOptionalText(request.ErrorMessage, 500, "エラー内容");

        using (var update = Command(connection, transaction, """
            UPDATE builder_apply_requests
            SET status = $status,
                changed_blocks = $blocks,
                applied_block_entities = $be,
                applied_entities = $entities,
                error_message = $err,
                updated_at_utc = $now
            WHERE request_id = $id
            """,
            ("$status", status),
            ("$blocks", request.ChangedBlocks),
            ("$be", request.AppliedBlockEntities),
            ("$entities", request.AppliedEntities),
            ("$err", (object?)error ?? DBNull.Value),
            ("$now", nowMs),
            ("$id", requestId)))
        {
            if (update.ExecuteNonQuery() == 0)
            {
                transaction.Commit();
                return null;
            }
        }

        BuildTicketApplyStatusResponse? result = null;
        using (var select = Command(connection, transaction, """
            SELECT request_id, short_id, revision, source_label, status,
                   changed_blocks, applied_block_entities, applied_entities, error_message,
                   created_at_utc, updated_at_utc
            FROM builder_apply_requests
            WHERE request_id = $id
            """, ("$id", requestId)))
        using (var reader = select.ExecuteReader())
        {
            if (reader.Read()) result = ReadApplyStatus(reader);
        }
        transaction.Commit();
        return result;
    }

    private static BuildTicketApplyStatusResponse ReadApplyStatus(SqliteDataReader reader) =>
        new(
            Guid.Parse(reader.GetString(0)),
            reader.GetString(1),
            reader.GetInt32(2),
            reader.GetString(3),
            reader.GetString(4),
            reader.IsDBNull(5) ? null : reader.GetInt32(5),
            reader.IsDBNull(6) ? null : reader.GetInt32(6),
            reader.IsDBNull(7) ? null : reader.GetInt32(7),
            reader.IsDBNull(8) ? null : reader.GetString(8),
            DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(9)),
            DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(10)));

    public RequestBuildTicketTeleportResponse? RequestTeleport(string idOrShortId, Guid userUuid)
    {
        if (userUuid == Guid.Empty) throw new ArgumentException("ユーザーUUIDが不正です。");
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        var nowMs = now.ToUnixTimeMilliseconds();
        var presenceCutoff = now.Subtract(PresenceTtl).ToUnixTimeMilliseconds();
        PurgeExpiredInternal(connection, transaction, now);

        var ticketId = ResolveTicketId(connection, transaction, idOrShortId);
        if (ticketId is null)
        {
            transaction.Commit();
            return null;
        }

        string? onlineServerId = null;
        using (var checkOnline = Command(connection, transaction, """
            SELECT server_id FROM builder_online_presence
            WHERE user_uuid = $user AND updated_at_utc > $cutoff
            """, ("$user", userUuid), ("$cutoff", presenceCutoff)))
        {
            onlineServerId = checkOnline.ExecuteScalar() as string;
        }
        if (string.IsNullOrWhiteSpace(onlineServerId))
        {
            throw new BuildTicketConflictException("ゲームサーバー（dev）にログイン中のみテレポートできます。");
        }

        string shortId;
        string worldId;
        BuildTicketBounds bounds;
        using (var selectTicket = Command(connection, transaction, """
            SELECT short_id, world_id, min_x, min_y, min_z, max_x, max_y, max_z
            FROM build_tickets
            WHERE ticket_id = $id
            """, ("$id", ticketId.Value)))
        using (var reader = selectTicket.ExecuteReader())
        {
            if (!reader.Read())
            {
                transaction.Commit();
                return null;
            }
            shortId = reader.GetString(0);
            worldId = reader.GetString(1);
            bounds = new BuildTicketBounds(
                reader.GetInt32(2), reader.GetInt32(3), reader.GetInt32(4),
                reader.GetInt32(5), reader.GetInt32(6), reader.GetInt32(7));
        }

        var requestId = Guid.NewGuid();
        using (var upsertTp = Command(connection, transaction, """
            INSERT INTO builder_teleport_requests (
                request_id, user_uuid, ticket_id, short_id, world_id,
                min_x, min_y, min_z, max_x, max_y, max_z, created_at_utc)
            VALUES (
                $req, $user, $ticket, $short, $world,
                $minX, $minY, $minZ, $maxX, $maxY, $maxZ, $now)
            ON CONFLICT (user_uuid) DO UPDATE SET
                request_id = $req, ticket_id = $ticket, short_id = $short, world_id = $world,
                min_x = $minX, min_y = $minY, min_z = $minZ,
                max_x = $maxX, max_y = $maxY, max_z = $maxZ,
                created_at_utc = $now
            """,
            ("$req", requestId), ("$user", userUuid), ("$ticket", ticketId.Value),
            ("$short", shortId), ("$world", worldId),
            ("$minX", bounds.MinX), ("$minY", bounds.MinY), ("$minZ", bounds.MinZ),
            ("$maxX", bounds.MaxX), ("$maxY", bounds.MaxY), ("$maxZ", bounds.MaxZ),
            ("$now", nowMs)))
        {
            upsertTp.ExecuteNonQuery();
        }

        transaction.Commit();
        var cx = (bounds.MinX + bounds.MaxX) / 2.0 + 0.5;
        var cy = (bounds.MinY + bounds.MaxY) / 2.0 + 0.5;
        var cz = (bounds.MinZ + bounds.MaxZ) / 2.0 + 0.5;
        return new RequestBuildTicketTeleportResponse(requestId, shortId, worldId, cx, cy, cz, onlineServerId);
    }

    public (BuilderServerStatusResponse Server, IReadOnlyList<BuilderRuntimeWorldReport> Worlds) GetWorldSnapshots()
    {
        using var connection = OpenDatabase();
        var now = timeProvider.GetUtcNow();
        var cutoff = now.Subtract(ServerOnlineTtl).ToUnixTimeMilliseconds();
        string? activeServerId = null;
        DateTimeOffset? lastSeen = null;
        using (var serverCmd = Command(connection, null, """
            SELECT server_id, updated_at_utc
            FROM builder_runtime_servers
            WHERE updated_at_utc > $cutoff
            ORDER BY updated_at_utc DESC
            LIMIT 1
            """, ("$cutoff", cutoff)))
        using (var reader = serverCmd.ExecuteReader())
        {
            if (reader.Read())
            {
                activeServerId = reader.GetString(0);
                lastSeen = DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(1));
            }
        }

        var status = activeServerId is null
            ? new BuilderServerStatusResponse(false, null, null)
            : new BuilderServerStatusResponse(true, activeServerId, lastSeen);

        if (activeServerId is null)
        {
            return (status, Array.Empty<BuilderRuntimeWorldReport>());
        }

        var worlds = new List<BuilderRuntimeWorldReport>();
        using (var cmd = Command(connection, null, """
            SELECT world_id, display_name, category, is_temporary,
                   icon_material, description, generator_type, dimension, seed,
                   flat_preset, flat_layers, source_world_id, daylight_cycle, fixed_time,
                   weather, spawn_x, spawn_y, spawn_z, created_at_utc
            FROM builder_world_snapshots
            WHERE server_id = $server AND updated_at_utc > $cutoff
            ORDER BY is_temporary DESC, world_id ASC
            """, ("$server", activeServerId), ("$cutoff", cutoff)))
        using (var reader = cmd.ExecuteReader())
        {
            while (reader.Read())
            {
                worlds.Add(new BuilderRuntimeWorldReport(
                    reader.GetString(0),
                    reader.GetString(1),
                    reader.GetString(2),
                    reader.GetInt32(3) != 0,
                    reader.IsDBNull(4) ? null : reader.GetString(4),
                    reader.IsDBNull(5) ? null : reader.GetString(5),
                    reader.IsDBNull(6) ? null : reader.GetString(6),
                    reader.IsDBNull(7) ? null : reader.GetString(7),
                    reader.IsDBNull(8) ? null : reader.GetInt64(8),
                    reader.IsDBNull(9) ? null : reader.GetString(9),
                    reader.IsDBNull(10) ? null : reader.GetString(10),
                    reader.IsDBNull(11) ? null : reader.GetString(11),
                    reader.GetInt32(12) != 0,
                    reader.GetInt32(13),
                    reader.GetString(14),
                    reader.GetDouble(15),
                    reader.GetDouble(16),
                    reader.GetDouble(17),
                    reader.IsDBNull(18) ? null : DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(18))));
            }
        }

        return (status, worlds);
    }

    public QueueBuilderWorldActionResponse QueueCreateTemporaryWorld(Guid? requestedByUuid, CreateTemporaryWorldRequest request)
    {
        ArgumentNullException.ThrowIfNull(request);
        var displayName = request.DisplayName?.Trim() ?? string.Empty;
        if (string.IsNullOrWhiteSpace(displayName) || displayName.Length > 64)
            throw new ArgumentException("ワールド名は 1〜64 文字で入力してください。");

        var generator = (request.GeneratorType ?? BuilderWorldGeneratorType.Superflat).Trim().ToUpperInvariant();
        if (!BuilderWorldGeneratorType.IsValid(generator))
            throw new ArgumentException("ワールド種別が不正です。");

        var dimension = string.IsNullOrWhiteSpace(request.Dimension)
            ? BuilderWorldDimension.Overworld
            : request.Dimension.Trim().ToUpperInvariant();
        if (!BuilderWorldDimension.IsValid(dimension))
            throw new ArgumentException("ディメンションが不正です。");

        var weather = string.IsNullOrWhiteSpace(request.Weather)
            ? BuilderWorldWeather.Clear
            : request.Weather.Trim().ToUpperInvariant();
        if (!BuilderWorldWeather.IsValid(weather))
            throw new ArgumentException("天候の指定が不正です。");

        var description = string.IsNullOrWhiteSpace(request.Description) ? string.Empty : request.Description.Trim();
        if (description.Length > 240) throw new ArgumentException("説明は 240 文字以内で入力してください。");

        var flatPreset = string.IsNullOrWhiteSpace(request.FlatPreset) ? "CLASSIC" : request.FlatPreset.Trim().ToUpperInvariant();
        var flatLayers = string.IsNullOrWhiteSpace(request.FlatLayers) ? null : request.FlatLayers.Trim();
        if (flatLayers is not null && flatLayers.Length > 300) throw new ArgumentException("フラット層指定は 300 文字以内で入力してください。");

        var sourceWorldId = string.IsNullOrWhiteSpace(request.SourceWorldId) ? null : request.SourceWorldId.Trim().ToLowerInvariant();
        if (generator == BuilderWorldGeneratorType.Clone && string.IsNullOrWhiteSpace(sourceWorldId))
            throw new ArgumentException("複製元ワールドを指定してください。");

        var worldId = NormalizeTemporaryWorldId(request.WorldId, displayName);
        var fixedTime = Math.Clamp(request.FixedTime ?? 6000, 0, 23999);
        if ((request.SpawnX.HasValue && (double.IsNaN(request.SpawnX.Value) || double.IsInfinity(request.SpawnX.Value)))
            || (request.SpawnY.HasValue && (double.IsNaN(request.SpawnY.Value) || double.IsInfinity(request.SpawnY.Value) || request.SpawnY.Value < -64 || request.SpawnY.Value > 320))
            || (request.SpawnZ.HasValue && (double.IsNaN(request.SpawnZ.Value) || double.IsInfinity(request.SpawnZ.Value))))
            throw new ArgumentException("スポーン座標が範囲外です。");

        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        var nowMs = now.ToUnixTimeMilliseconds();
        var serverCutoff = now.Subtract(ServerOnlineTtl).ToUnixTimeMilliseconds();
        var activeServer = FindActiveServerId(connection, transaction, serverCutoff);
        if (activeServer is null)
        {
            transaction.Commit();
            return new QueueBuilderWorldActionResponse(
                null, false, false, "SERVER_OFFLINE", BuilderWorldActionType.Create, worldId, null,
                "開発サーバー（dev）が起動していないためテンポラリワールドを作成できません。");
        }

        if (WorldExistsInSnapshots(connection, transaction, activeServer, worldId, serverCutoff))
            throw new BuildTicketConflictException($"ワールド ID '{worldId}' はすでに存在します。");

        if (generator == BuilderWorldGeneratorType.Clone
            && !WorldExistsInSnapshots(connection, transaction, activeServer, sourceWorldId!, serverCutoff))
            throw new ArgumentException($"複製元ワールド '{sourceWorldId}' は現在開発サーバーにロードされていません。");

        var payload = JsonSerializer.Serialize(new
        {
            worldId,
            displayName,
            description,
            generatorType = generator,
            dimension,
            seed = request.Seed,
            flatPreset,
            flatLayers,
            sourceWorldId,
            daylightCycle = request.DaylightCycle,
            fixedTime,
            weather,
            spawnX = request.SpawnX,
            spawnY = request.SpawnY,
            spawnZ = request.SpawnZ,
            teleportCreator = request.TeleportCreator,
        });

        var requestId = InsertWorldAction(connection, transaction, BuilderWorldActionType.Create, worldId, requestedByUuid, payload, nowMs);
        transaction.Commit();
        return new QueueBuilderWorldActionResponse(requestId, true, true, "PENDING", BuilderWorldActionType.Create, worldId, activeServer, null);
    }

    public QueueBuilderWorldActionResponse? QueueCloneTemporaryWorld(string sourceWorldId, Guid? requestedByUuid, CloneTemporaryWorldRequest request)
    {
        ArgumentNullException.ThrowIfNull(request);
        var sourceId = (sourceWorldId ?? string.Empty).Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(sourceId)) throw new ArgumentException("複製元ワールド ID が不正です。");
        var newDisplayName = request.NewDisplayName?.Trim() ?? string.Empty;
        if (string.IsNullOrWhiteSpace(newDisplayName) || newDisplayName.Length > 64)
            throw new ArgumentException("複製後のワールド名は 1〜64 文字で入力してください。");

        var newWorldId = NormalizeTemporaryWorldId(request.NewWorldId, newDisplayName);

        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        var nowMs = now.ToUnixTimeMilliseconds();
        var serverCutoff = now.Subtract(ServerOnlineTtl).ToUnixTimeMilliseconds();
        var activeServer = FindActiveServerId(connection, transaction, serverCutoff);
        if (activeServer is null)
        {
            transaction.Commit();
            return new QueueBuilderWorldActionResponse(
                null, false, false, "SERVER_OFFLINE", BuilderWorldActionType.Clone, newWorldId, null,
                "開発サーバー（dev）が起動していないため複製できません。");
        }

        var sourceIsTemp = IsTemporaryWorldInSnapshots(connection, transaction, activeServer, sourceId, serverCutoff);
        if (sourceIsTemp is null)
        {
            transaction.Commit();
            return null;
        }
        if (!sourceIsTemp.Value)
            throw new ArgumentException("複製できるのはテンポラリワールドのみです（マスターワールドからの複製は新規作成から選択してください）。");

        if (WorldExistsInSnapshots(connection, transaction, activeServer, newWorldId, serverCutoff))
            throw new BuildTicketConflictException($"ワールド ID '{newWorldId}' はすでに存在します。");

        var payload = JsonSerializer.Serialize(new
        {
            sourceWorldId = sourceId,
            newWorldId,
            newDisplayName,
            teleportCreator = request.TeleportCreator,
        });

        var requestId = InsertWorldAction(connection, transaction, BuilderWorldActionType.Clone, newWorldId, requestedByUuid, payload, nowMs);
        transaction.Commit();
        return new QueueBuilderWorldActionResponse(requestId, true, true, "PENDING", BuilderWorldActionType.Clone, newWorldId, activeServer, null);
    }

    public QueueBuilderWorldActionResponse? QueueDeleteTemporaryWorld(string worldId, Guid? requestedByUuid)
    {
        var targetId = (worldId ?? string.Empty).Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(targetId)) throw new ArgumentException("ワールド ID が不正です。");

        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        var nowMs = now.ToUnixTimeMilliseconds();
        var serverCutoff = now.Subtract(ServerOnlineTtl).ToUnixTimeMilliseconds();
        var activeServer = FindActiveServerId(connection, transaction, serverCutoff);
        if (activeServer is null)
        {
            transaction.Commit();
            return new QueueBuilderWorldActionResponse(
                null, false, false, "SERVER_OFFLINE", BuilderWorldActionType.Delete, targetId, null,
                "開発サーバー（dev）が起動していないため削除できません。");
        }

        var isTemp = IsTemporaryWorldInSnapshots(connection, transaction, activeServer, targetId, serverCutoff);
        if (isTemp is null)
        {
            transaction.Commit();
            return null;
        }
        if (!isTemp.Value)
            throw new ArgumentException("マスター管理のワールドは削除できません。");

        var payload = JsonSerializer.Serialize(new { worldId = targetId });
        var requestId = InsertWorldAction(connection, transaction, BuilderWorldActionType.Delete, targetId, requestedByUuid, payload, nowMs);
        transaction.Commit();
        return new QueueBuilderWorldActionResponse(requestId, true, true, "PENDING", BuilderWorldActionType.Delete, targetId, activeServer, null);
    }

    public BuilderWorldActionStatusResponse? GetWorldAction(Guid requestId)
    {
        using var connection = OpenDatabase();
        using var cmd = Command(connection, null, """
            SELECT request_id, action_type, world_id, status, result_world_id, error_message, created_at_utc, updated_at_utc
            FROM builder_world_actions
            WHERE request_id = $id
            """, ("$id", requestId));
        using var reader = cmd.ExecuteReader();
        return reader.Read() ? ReadWorldActionStatus(reader) : null;
    }

    public BuilderWorldActionStatusResponse? CompleteWorldAction(Guid requestId, CompleteBuilderWorldActionRequest request)
    {
        ArgumentNullException.ThrowIfNull(request);
        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var nowMs = timeProvider.GetUtcNow().ToUnixTimeMilliseconds();
        var status = request.Succeeded ? "SUCCEEDED" : "FAILED";
        var err = string.IsNullOrWhiteSpace(request.ErrorMessage) ? null : request.ErrorMessage.Trim();
        if (err is not null && err.Length > 500) err = err[..500];
        var resultWorldId = string.IsNullOrWhiteSpace(request.ResultWorldId) ? null : request.ResultWorldId.Trim();

        using (var upd = Command(connection, transaction, """
            UPDATE builder_world_actions
            SET status = $status,
                result_world_id = $resultWorldId,
                error_message = $err,
                updated_at_utc = $now
            WHERE request_id = $id
            """,
            ("$status", status),
            ("$resultWorldId", (object?)resultWorldId ?? DBNull.Value),
            ("$err", (object?)err ?? DBNull.Value),
            ("$now", nowMs),
            ("$id", requestId)))
        {
            if (upd.ExecuteNonQuery() == 0)
            {
                transaction.Commit();
                return null;
            }
        }

        BuilderWorldActionStatusResponse? result = null;
        using (var sel = Command(connection, transaction, """
            SELECT request_id, action_type, world_id, status, result_world_id, error_message, created_at_utc, updated_at_utc
            FROM builder_world_actions
            WHERE request_id = $id
            """, ("$id", requestId)))
        using (var reader = sel.ExecuteReader())
        {
            if (reader.Read()) result = ReadWorldActionStatus(reader);
        }

        transaction.Commit();
        return result;
    }

    public RequestBuilderWorldTeleportResponse? RequestWorldTeleport(string worldId, Guid userUuid)
    {
        if (userUuid == Guid.Empty) throw new ArgumentException("ユーザーUUIDが不正です。");
        var targetId = (worldId ?? string.Empty).Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(targetId)) throw new ArgumentException("ワールド ID が不正です。");

        using var connection = OpenDatabase();
        using var transaction = connection.BeginTransaction(deferred: false);
        var now = timeProvider.GetUtcNow();
        var nowMs = now.ToUnixTimeMilliseconds();
        var presenceCutoff = now.Subtract(PresenceTtl).ToUnixTimeMilliseconds();
        var serverCutoff = now.Subtract(ServerOnlineTtl).ToUnixTimeMilliseconds();

        string? onlineServerId;
        using (var checkOnline = Command(connection, transaction, """
            SELECT server_id FROM builder_online_presence
            WHERE user_uuid = $user AND updated_at_utc > $cutoff
            """, ("$user", userUuid), ("$cutoff", presenceCutoff)))
        {
            onlineServerId = checkOnline.ExecuteScalar() as string;
        }
        if (string.IsNullOrWhiteSpace(onlineServerId))
            throw new BuildTicketConflictException("ゲームサーバー（dev）にログイン中のみテレポートできます。");

        if (!WorldExistsInSnapshots(connection, transaction, onlineServerId, targetId, serverCutoff))
        {
            transaction.Commit();
            return null;
        }

        var requestId = Guid.NewGuid();
        using (var upsert = Command(connection, transaction, """
            INSERT INTO builder_world_teleport_requests (request_id, user_uuid, world_id, created_at_utc)
            VALUES ($req, $user, $world, $now)
            ON CONFLICT (user_uuid) DO UPDATE SET
                request_id = $req, world_id = $world, created_at_utc = $now
            """, ("$req", requestId), ("$user", userUuid), ("$world", targetId), ("$now", nowMs)))
        {
            upsert.ExecuteNonQuery();
        }

        transaction.Commit();
        return new RequestBuilderWorldTeleportResponse(requestId, targetId, onlineServerId);
    }

    private static string? FindActiveServerId(SqliteConnection connection, SqliteTransaction transaction, long serverCutoff)
    {
        using var cmd = Command(connection, transaction, """
            SELECT server_id FROM builder_runtime_servers
            WHERE updated_at_utc > $cutoff
            ORDER BY updated_at_utc DESC
            LIMIT 1
            """, ("$cutoff", serverCutoff));
        return cmd.ExecuteScalar() as string;
    }

    private static bool WorldExistsInSnapshots(
        SqliteConnection connection, SqliteTransaction transaction, string serverId, string worldId, long cutoff)
    {
        using var cmd = Command(connection, transaction, """
            SELECT 1 FROM builder_world_snapshots
            WHERE server_id = $server AND LOWER(world_id) = $wid AND updated_at_utc > $cutoff
            LIMIT 1
            """, ("$server", serverId), ("$wid", worldId.ToLowerInvariant()), ("$cutoff", cutoff));
        return cmd.ExecuteScalar() is not null;
    }

    private static bool? IsTemporaryWorldInSnapshots(
        SqliteConnection connection, SqliteTransaction transaction, string serverId, string worldId, long cutoff)
    {
        using var cmd = Command(connection, transaction, """
            SELECT is_temporary FROM builder_world_snapshots
            WHERE server_id = $server AND LOWER(world_id) = $wid AND updated_at_utc > $cutoff
            LIMIT 1
            """, ("$server", serverId), ("$wid", worldId.ToLowerInvariant()), ("$cutoff", cutoff));
        var scalar = cmd.ExecuteScalar();
        if (scalar is null || scalar is DBNull) return null;
        return Convert.ToInt32(scalar) != 0;
    }

    private static Guid InsertWorldAction(
        SqliteConnection connection,
        SqliteTransaction transaction,
        string actionType,
        string worldId,
        Guid? requestedByUuid,
        string payloadJson,
        long nowMs)
    {
        var requestId = Guid.NewGuid();
        using var cmd = Command(connection, transaction, """
            INSERT INTO builder_world_actions (
                request_id, action_type, world_id, requested_by_uuid, payload_json,
                status, result_world_id, error_message, created_at_utc, updated_at_utc)
            VALUES ($id, $type, $wid, $user, $payload, 'PENDING', NULL, NULL, $now, $now)
            """,
            ("$id", requestId),
            ("$type", actionType),
            ("$wid", worldId),
            ("$user", requestedByUuid.HasValue && requestedByUuid.Value != Guid.Empty ? requestedByUuid.Value : DBNull.Value),
            ("$payload", payloadJson),
            ("$now", nowMs));
        cmd.ExecuteNonQuery();
        return requestId;
    }

    private static BuilderWorldActionStatusResponse ReadWorldActionStatus(SqliteDataReader reader) =>
        new(
            Guid.Parse(reader.GetString(0)),
            reader.GetString(1),
            reader.GetString(2),
            reader.GetString(3),
            reader.IsDBNull(4) ? null : reader.GetString(4),
            reader.IsDBNull(5) ? null : reader.GetString(5),
            DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(6)),
            DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(7)));

    private static string NormalizeTemporaryWorldId(string? requestedId, string displayName)
    {
        var raw = string.IsNullOrWhiteSpace(requestedId) ? displayName : requestedId;
        var lower = raw.Trim().ToLowerInvariant();
        var slug = Regex.Replace(lower, @"[^a-z0-9_-]+", "_").Trim('_', '-');
        if (slug.StartsWith("temp_", StringComparison.Ordinal))
        {
            slug = slug["temp_".Length..].Trim('_', '-');
        }
        if (string.IsNullOrEmpty(slug))
        {
            var chars = new char[6];
            for (var i = 0; i < chars.Length; i++)
            {
                chars[i] = char.ToLowerInvariant(ShortIdAlphabet[RandomNumberGenerator.GetInt32(ShortIdAlphabet.Length)]);
            }
            slug = new string(chars);
        }
        if (slug.Length > 40) slug = slug[..40].TrimEnd('_', '-');
        var id = "temp_" + slug;
        if (!Regex.IsMatch(id, @"^temp_[a-z0-9][a-z0-9_-]{0,42}$"))
            throw new ArgumentException("ワールド ID は英小文字・数字・アンダースコア・ハイフンのみ使用できます。");
        return id;
    }

    private static int PurgeExpiredInternal(SqliteConnection connection, SqliteTransaction transaction, DateTimeOffset now)
    {
        var cutoff = now.Subtract(RetentionPeriod).ToUnixTimeMilliseconds();
        using (var delApply = Command(connection, transaction, """
            DELETE FROM builder_apply_requests
            WHERE ticket_id IN (SELECT ticket_id FROM build_tickets WHERE updated_at_utc <= $cutoff)
            """, ("$cutoff", cutoff)))
        {
            delApply.ExecuteNonQuery();
        }
        using (var delTp = Command(connection, transaction, """
            DELETE FROM builder_teleport_requests
            WHERE ticket_id IN (SELECT ticket_id FROM build_tickets WHERE updated_at_utc <= $cutoff)
            """, ("$cutoff", cutoff)))
        {
            delTp.ExecuteNonQuery();
        }
        using (var delRevs = Command(connection, transaction, """
            DELETE FROM build_ticket_revisions
            WHERE ticket_id IN (SELECT ticket_id FROM build_tickets WHERE updated_at_utc <= $cutoff)
            """, ("$cutoff", cutoff)))
        {
            delRevs.ExecuteNonQuery();
        }
        using var delTickets = Command(connection, transaction,
            "DELETE FROM build_tickets WHERE updated_at_utc <= $cutoff", ("$cutoff", cutoff));
        return delTickets.ExecuteNonQuery();
    }

    private static Guid? ResolveTicketId(SqliteConnection connection, SqliteTransaction transaction, string idOrShortId)
    {
        var key = idOrShortId?.Trim();
        if (string.IsNullOrEmpty(key) || key.Length > 64) return null;
        if (Guid.TryParse(key, out var guid))
        {
            using var byId = Command(connection, transaction,
                "SELECT ticket_id FROM build_tickets WHERE ticket_id = $id", ("$id", guid));
            return byId.ExecuteScalar() is string found && Guid.TryParse(found, out var parsed) ? parsed : null;
        }
        using var byShort = Command(connection, transaction,
            "SELECT ticket_id FROM build_tickets WHERE upper(short_id) = upper($short)", ("$short", key));
        return byShort.ExecuteScalar() is string shortFound && Guid.TryParse(shortFound, out var shortParsed) ? shortParsed : null;
    }

    private static BuildTicketSummary ReadSummary(SqliteDataReader reader, IReadOnlyDictionary<Guid, string> playerNames)
    {
        var owner = Guid.Parse(reader.GetString(12));
        Guid? assignee = reader.IsDBNull(13) ? null : Guid.Parse(reader.GetString(13));
        var created = DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(16));
        var updated = DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(17));
        return new BuildTicketSummary(
            Guid.Parse(reader.GetString(0)),
            reader.GetString(1),
            reader.IsDBNull(2) ? null : reader.GetString(2),
            reader.GetString(3),
            reader.GetString(4),
            new BuildTicketBounds(
                reader.GetInt32(5), reader.GetInt32(6), reader.GetInt32(7),
                reader.GetInt32(8), reader.GetInt32(9), reader.GetInt32(10)),
            reader.GetInt32(11),
            owner,
            playerNames.GetValueOrDefault(owner, owner.ToString("D")),
            assignee,
            assignee is Guid a ? playerNames.GetValueOrDefault(a, a.ToString("D")) : null,
            reader.IsDBNull(14) ? null : reader.GetString(14),
            reader.GetInt32(15),
            created,
            updated,
            updated.Add(RetentionPeriod));
    }

    private static BuildTicketDetail? ReadDetail(
        SqliteConnection connection,
        SqliteTransaction transaction,
        string idOrShortId,
        IReadOnlyDictionary<Guid, string> playerNames)
    {
        var ticketId = ResolveTicketId(connection, transaction, idOrShortId);
        if (ticketId is null) return null;

        BuildTicketDetail? detail = null;
        using (var cmd = Command(connection, transaction, """
            SELECT ticket_id, short_id, title, status, world_id,
                   min_x, min_y, min_z, max_x, max_y, max_z,
                   data_version, owner_uuid, assigned_to_uuid, note,
                   source_sha256, source_bytes, latest_revision, created_at_utc, updated_at_utc
            FROM build_tickets WHERE ticket_id = $id
            """, ("$id", ticketId.Value)))
        using (var reader = cmd.ExecuteReader())
        {
            if (!reader.Read()) return null;
            var owner = Guid.Parse(reader.GetString(12));
            Guid? assignee = reader.IsDBNull(13) ? null : Guid.Parse(reader.GetString(13));
            var created = DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(18));
            var updated = DateTimeOffset.FromUnixTimeMilliseconds(reader.GetInt64(19));
            detail = new BuildTicketDetail(
                Guid.Parse(reader.GetString(0)),
                reader.GetString(1),
                reader.IsDBNull(2) ? null : reader.GetString(2),
                reader.GetString(3),
                reader.GetString(4),
                new BuildTicketBounds(
                    reader.GetInt32(5), reader.GetInt32(6), reader.GetInt32(7),
                    reader.GetInt32(8), reader.GetInt32(9), reader.GetInt32(10)),
                reader.GetInt32(11),
                owner,
                playerNames.GetValueOrDefault(owner, owner.ToString("D")),
                assignee,
                assignee is Guid a ? playerNames.GetValueOrDefault(a, a.ToString("D")) : null,
                reader.IsDBNull(14) ? null : reader.GetString(14),
                reader.GetString(15),
                reader.GetInt32(16),
                reader.GetInt32(17),
                created,
                updated,
                updated.Add(RetentionPeriod),
                []);
        }

        var revisions = new List<BuildTicketRevisionSummary>();
        using (var revCmd = Command(connection, transaction, """
            SELECT revision, source_type, submitted_by_uuid, note, candidate_sha256, candidate_bytes, created_at_utc
            FROM build_ticket_revisions
            WHERE ticket_id = $id
            ORDER BY revision DESC
            """, ("$id", ticketId.Value)))
        using (var revReader = revCmd.ExecuteReader())
        {
            while (revReader.Read())
            {
                Guid? actor = revReader.IsDBNull(2) ? null : Guid.Parse(revReader.GetString(2));
                revisions.Add(new BuildTicketRevisionSummary(
                    revReader.GetInt32(0),
                    revReader.GetString(1),
                    actor,
                    actor is Guid u ? playerNames.GetValueOrDefault(u, u.ToString("D")) : null,
                    revReader.IsDBNull(3) ? null : revReader.GetString(3),
                    revReader.GetString(4),
                    revReader.GetInt32(5),
                    DateTimeOffset.FromUnixTimeMilliseconds(revReader.GetInt64(6))));
            }
        }

        return detail with { Revisions = revisions };
    }

    private static string GenerateUniqueShortId(SqliteConnection connection, SqliteTransaction transaction)
    {
        for (var attempt = 0; attempt < 32; attempt++)
        {
            var bytes = RandomNumberGenerator.GetBytes(6);
            var chars = new char[6];
            for (var i = 0; i < chars.Length; i++)
                chars[i] = ShortIdAlphabet[bytes[i] % ShortIdAlphabet.Length];
            var candidate = "B-" + new string(chars);
            using var check = Command(connection, transaction,
                "SELECT 1 FROM build_tickets WHERE short_id = $short", ("$short", candidate));
            if (check.ExecuteScalar() is null) return candidate;
        }
        throw new InvalidOperationException("一意なチケットIDの生成に失敗しました。");
    }

    private static void ValidateBounds(BuildTicketBounds bounds)
    {
        if (bounds.MinX > bounds.MaxX || bounds.MinY > bounds.MaxY || bounds.MinZ > bounds.MaxZ)
            throw new ArgumentException("選択範囲の最小・最大座標が不正です。");
        if (bounds.SizeX > 65535 || bounds.SizeY > 65535 || bounds.SizeZ > 65535)
            throw new ArgumentException("選択範囲の各辺は 65,535 ブロック以内にしてください。");
        if (bounds.Volume <= 0 || bounds.Volume > MaxSelectionVolume)
            throw new ArgumentException($"選択範囲が大きすぎます（上限: {MaxSelectionVolume:N0} ブロック）。");
    }

    private static void ValidateGzipSchem(byte[] content)
    {
        if (content is null || content.Length < 3 || content.Length > MaxSchemBytes)
            throw new ArgumentException($"Schematicファイルサイズが不正です（上限: {MaxSchemBytes / (1024 * 1024)} MB）。");
        if (content[0] != 0x1f || content[1] != 0x8b || content[2] != 8)
            throw new ArgumentException("GZIP圧縮されたSponge Schematic (.schem) ではありません。");
    }

    private static string? NormalizeOptionalText(string? value, int maxLength, string fieldName)
    {
        if (string.IsNullOrWhiteSpace(value)) return null;
        var trimmed = value.Trim();
        if (trimmed.Length > maxLength)
            throw new ArgumentException($"{fieldName}は{maxLength}文字以内で入力してください。");
        return trimmed;
    }

    private static string ComputeSha256(byte[] content) => Convert.ToHexStringLower(SHA256.HashData(content));
    private static byte[] HashToken(string token) => SHA256.HashData(Encoding.UTF8.GetBytes(token));

    private SqliteConnection OpenDatabase()
    {
        var path = _databasePath ?? throw new InvalidOperationException("Build ticket storage is disabled.");
        if (!_initialized)
        {
            lock (_initializationLock)
            {
                if (!_initialized)
                {
                    Directory.CreateDirectory(Path.GetDirectoryName(path)!);
                    using var connection = OpenConnection(path, SqliteOpenMode.ReadWriteCreate);
                    using var pragma = connection.CreateCommand();
                    pragma.CommandText = "PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL; PRAGMA busy_timeout = 5000;";
                    pragma.ExecuteNonQuery();
                    using var schema = connection.CreateCommand();
                    schema.CommandText = """
                        CREATE TABLE IF NOT EXISTS build_tickets (
                            ticket_id TEXT PRIMARY KEY,
                            short_id TEXT NOT NULL UNIQUE,
                            title TEXT NULL,
                            status TEXT NOT NULL,
                            world_id TEXT NOT NULL,
                            min_x INTEGER NOT NULL,
                            min_y INTEGER NOT NULL,
                            min_z INTEGER NOT NULL,
                            max_x INTEGER NOT NULL,
                            max_y INTEGER NOT NULL,
                            max_z INTEGER NOT NULL,
                            data_version INTEGER NOT NULL,
                            owner_uuid TEXT NOT NULL,
                            assigned_to_uuid TEXT NULL,
                            note TEXT NULL,
                            source_schem BLOB NOT NULL,
                            source_sha256 TEXT NOT NULL,
                            source_bytes INTEGER NOT NULL,
                            latest_revision INTEGER NOT NULL,
                            created_at_utc INTEGER NOT NULL,
                            updated_at_utc INTEGER NOT NULL
                        );
                        CREATE INDEX IF NOT EXISTS ix_build_tickets_updated ON build_tickets (updated_at_utc);
                        CREATE INDEX IF NOT EXISTS ix_build_tickets_world ON build_tickets (world_id);
                        CREATE TABLE IF NOT EXISTS build_ticket_revisions (
                            ticket_id TEXT NOT NULL,
                            revision INTEGER NOT NULL,
                            source_type TEXT NOT NULL,
                            submitted_by_uuid TEXT NULL,
                            note TEXT NULL,
                            candidate_schem BLOB NOT NULL,
                            candidate_sha256 TEXT NOT NULL,
                            candidate_bytes INTEGER NOT NULL,
                            created_at_utc INTEGER NOT NULL,
                            PRIMARY KEY (ticket_id, revision)
                        );
                        CREATE TABLE IF NOT EXISTS builder_tokens (
                            user_uuid TEXT PRIMARY KEY,
                            token_hash BLOB NOT NULL UNIQUE,
                            created_at_utc INTEGER NOT NULL,
                            last_used_at_utc INTEGER NULL
                        );
                        CREATE TABLE IF NOT EXISTS builder_online_presence (
                            user_uuid TEXT PRIMARY KEY,
                            server_id TEXT NOT NULL,
                            updated_at_utc INTEGER NOT NULL
                        );
                        CREATE TABLE IF NOT EXISTS builder_teleport_requests (
                            request_id TEXT PRIMARY KEY,
                            user_uuid TEXT NOT NULL UNIQUE,
                            ticket_id TEXT NOT NULL,
                            short_id TEXT NOT NULL,
                            world_id TEXT NOT NULL,
                            min_x INTEGER NOT NULL,
                            min_y INTEGER NOT NULL,
                            min_z INTEGER NOT NULL,
                            max_x INTEGER NOT NULL,
                            max_y INTEGER NOT NULL,
                            max_z INTEGER NOT NULL,
                            created_at_utc INTEGER NOT NULL
                        );
                        CREATE TABLE IF NOT EXISTS builder_runtime_servers (
                            server_id TEXT PRIMARY KEY,
                            updated_at_utc INTEGER NOT NULL
                        );
                        CREATE TABLE IF NOT EXISTS builder_apply_requests (
                            request_id TEXT PRIMARY KEY,
                            ticket_id TEXT NOT NULL,
                            short_id TEXT NOT NULL,
                            revision INTEGER NOT NULL,
                            requested_by_uuid TEXT NULL,
                            source_label TEXT NOT NULL,
                            status TEXT NOT NULL,
                            changed_blocks INTEGER NULL,
                            applied_block_entities INTEGER NULL,
                            applied_entities INTEGER NULL,
                            error_message TEXT NULL,
                            created_at_utc INTEGER NOT NULL,
                            updated_at_utc INTEGER NOT NULL
                        );
                        CREATE INDEX IF NOT EXISTS ix_builder_apply_status ON builder_apply_requests (status, created_at_utc);
                        CREATE TABLE IF NOT EXISTS builder_world_snapshots (
                            world_id TEXT NOT NULL,
                            server_id TEXT NOT NULL,
                            display_name TEXT NOT NULL,
                            category TEXT NOT NULL,
                            is_temporary INTEGER NOT NULL,
                            icon_material TEXT NULL,
                            description TEXT NULL,
                            generator_type TEXT NULL,
                            dimension TEXT NULL,
                            seed INTEGER NULL,
                            flat_preset TEXT NULL,
                            flat_layers TEXT NULL,
                            source_world_id TEXT NULL,
                            daylight_cycle INTEGER NOT NULL,
                            fixed_time INTEGER NOT NULL,
                            weather TEXT NOT NULL,
                            spawn_x REAL NOT NULL,
                            spawn_y REAL NOT NULL,
                            spawn_z REAL NOT NULL,
                            created_at_utc INTEGER NULL,
                            updated_at_utc INTEGER NOT NULL,
                            PRIMARY KEY (world_id, server_id)
                        );
                        CREATE TABLE IF NOT EXISTS builder_world_actions (
                            request_id TEXT PRIMARY KEY,
                            action_type TEXT NOT NULL,
                            world_id TEXT NOT NULL,
                            requested_by_uuid TEXT NULL,
                            payload_json TEXT NOT NULL,
                            status TEXT NOT NULL,
                            result_world_id TEXT NULL,
                            error_message TEXT NULL,
                            created_at_utc INTEGER NOT NULL,
                            updated_at_utc INTEGER NOT NULL
                        );
                        CREATE INDEX IF NOT EXISTS ix_builder_world_actions_status ON builder_world_actions (status, created_at_utc);
                        CREATE TABLE IF NOT EXISTS builder_world_teleport_requests (
                            request_id TEXT PRIMARY KEY,
                            user_uuid TEXT NOT NULL UNIQUE,
                            world_id TEXT NOT NULL,
                            created_at_utc INTEGER NOT NULL
                        );
                        """;
                    schema.ExecuteNonQuery();
                    _initialized = true;
                }
            }
        }
        return OpenConnection(path, SqliteOpenMode.ReadWrite);
    }

    private static SqliteConnection OpenConnection(string path, SqliteOpenMode mode)
    {
        var builder = new SqliteConnectionStringBuilder
        {
            DataSource = path,
            Mode = mode,
            Pooling = false,
        };
        var connection = new SqliteConnection(builder.ConnectionString);
        connection.Open();
        using var timeout = connection.CreateCommand();
        timeout.CommandText = "PRAGMA synchronous = NORMAL; PRAGMA busy_timeout = 5000;";
        timeout.ExecuteNonQuery();
        return connection;
    }

    private static SqliteCommand Command(
        SqliteConnection connection, SqliteTransaction? transaction, string sql, params (string Name, object Value)[] parameters)
    {
        var command = connection.CreateCommand();
        command.Transaction = transaction;
        command.CommandText = sql;
        foreach (var (name, value) in parameters)
        {
            command.Parameters.AddWithValue(name, value is Guid guid ? guid.ToString("D") : value);
        }
        return command;
    }

    private static string? GetDatabasePath(string? rootPath, IWebHostEnvironment environment)
    {
        if (string.IsNullOrWhiteSpace(rootPath)) return null;
        var resolved = Path.IsPathRooted(rootPath)
            ? Path.GetFullPath(rootPath)
            : Path.GetFullPath(Path.Combine(environment.ContentRootPath, rootPath));
        return Path.Combine(resolved, "build-tickets.db");
    }
}
