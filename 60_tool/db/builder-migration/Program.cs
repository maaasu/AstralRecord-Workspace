using System.Data;
using System.Globalization;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.Data.SqlClient;
using Microsoft.Data.Sqlite;

try
{
    return Import.Run(args);
}
catch (InvalidDataException failure)
{
    Console.Error.WriteLine(failure.Message);
}
catch (Exception failure)
{
    // DB 例外には接続先、個人トークンのハッシュや本文が含まれる場合がある。
    Console.Error.WriteLine($"建築チケットの移行を中断しました。設定、スキーマ、権限と適用記録を確認してください（{failure.GetType().Name}）。");
}
return 1;

internal static class Import
{
    private const string MigrationId = "manual.builder-tickets.sqlite.v1";
    private static readonly Dictionary<string, string> Fields = new()
    {
        ["build_tickets"] = "ticket_id,short_id,title,status,world_id,min_x,min_y,min_z,max_x,max_y,max_z,data_version,owner_uuid,assigned_to_uuid,note,source_schem,source_sha256,source_bytes,latest_revision,created_at_utc,updated_at_utc",
        ["build_ticket_revisions"] = "ticket_id,revision,source_type,submitted_by_uuid,note,candidate_schem,candidate_sha256,candidate_bytes,created_at_utc",
        ["builder_tokens"] = "user_uuid,token_hash,created_at_utc,last_used_at_utc",
        ["builder_apply_requests"] = "request_id,ticket_id,short_id,revision,requested_by_uuid,source_label,status,changed_blocks,applied_block_entities,applied_entities,error_message,created_at_utc,updated_at_utc",
        ["builder_world_actions"] = "request_id,action_type,world_id,requested_by_uuid,payload_json,status,result_world_id,error_message,created_at_utc,updated_at_utc",
    };
    private static readonly string[] TransientTables =
        ["builder_teleport_requests", "builder_world_teleport_requests", "builder_runtime_servers", "builder_online_presence", "builder_world_snapshots"];

    public static int Run(string[] args)
    {
        List<string> inputs = [];
        string? settings = null, apply = null;
        for (int index = 0; index < args.Length; index += 2)
        {
            if (index + 1 >= args.Length) throw new InvalidDataException("引数の値がありません。");
            switch (args[index])
            {
                case "--source": inputs.Add(Path.GetFullPath(args[index + 1])); break;
                case "--settings" when settings is null: settings = args[index + 1]; break;
                case "--apply" when apply is null: apply = args[index + 1]; break;
                default: throw new InvalidDataException("引数または重複指定を確認してください。");
            }
        }
        if (inputs.Count == 0 || inputs.Distinct(StringComparer.OrdinalIgnoreCase).Count() != inputs.Count
            || (apply is not null && settings is null))
            throw new InvalidDataException("--source <SQLite> [--source <別のSQLite>] [--settings <API設定> [--apply <計画ID>]]");
        var sources = new List<SqliteConnection>();
        try
        {
            foreach (var file in inputs)
            {
                var db = new SqliteConnection(new SqliteConnectionStringBuilder
                    { DataSource = file, Mode = SqliteOpenMode.ReadOnly, Pooling = false }.ConnectionString);
                sources.Add(db);
                db.Open();
                using var snapshot = db.CreateCommand();
                snapshot.CommandText = "PRAGMA query_only=ON; BEGIN;";
                snapshot.ExecuteNonQuery();
                CheckSource(db);
            }
            var target = settings is null ? null : ReadTarget(settings);
            var plan = ValidateRows(sources, target?.DataSource ?? "");
            if (target is null)
            {
                Console.WriteLine("移行元のみ検証しました。SQL Server には接続していません。");
                return 0;
            }
            if (apply is not null && !string.Equals(apply, plan, StringComparison.Ordinal))
                throw new InvalidDataException("事前検査時と移行元または移行先が異なります。再確認してください。");
            using var sql = new SqlConnection(target.ConnectionString);
            sql.Open();
            using var tx = sql.BeginTransaction(IsolationLevel.Serializable);
            VerifyDestination(sql, tx);
            if (apply is null)
            {
                tx.Rollback();
                Console.WriteLine($"未適用です。両 API の停止・バックアップを確認後、同じ引数に --apply {plan} を追加してください。");
                return 0;
            }
            foreach (var table in Fields.Keys)
                CopyTable(table, sources, sql, tx);
            using var record = new SqlCommand("INSERT INTO dbo.schema_migration (migration_id) VALUES (@id)", sql, tx);
            record.Parameters.AddWithValue("@id", MigrationId);
            record.ExecuteNonQuery();
            tx.Commit();
            Console.WriteLine("建築チケットの移行が完了しました。旧ファイルは変更していません。");
            return 0;
        }
        finally { foreach (var db in sources) db.Dispose(); }
    }

    private static SqlConnectionStringBuilder ReadTarget(string path)
    {
        using var settings = JsonDocument.Parse(File.ReadAllText(path),
            new JsonDocumentOptions { AllowTrailingCommas = true, CommentHandling = JsonCommentHandling.Skip });
        var target = new SqlConnectionStringBuilder(settings.RootElement.GetProperty("ConnectionStrings")
            .GetProperty("Management").GetString());
        if (!target.InitialCatalog.Equals("ManagementDB", StringComparison.OrdinalIgnoreCase)
            || string.IsNullOrWhiteSpace(target.DataSource) || !string.IsNullOrEmpty(target.AttachDBFilename))
            throw new InvalidDataException("移行先には共通 ManagementDB を明示してください。");
        return target;
    }

    private static void CheckSource(SqliteConnection db)
    {
        using var command = db.CreateCommand();
        command.CommandText = "PRAGMA quick_check";
        if (command.ExecuteScalar() as string != "ok") throw new InvalidDataException("SQLite の整合性を確認できません。");
        command.CommandText = """
            SELECT 1 WHERE
              EXISTS (SELECT 1 FROM builder_runtime_servers WHERE updated_at_utc > @cutoff)
              OR EXISTS (SELECT 1 FROM builder_online_presence WHERE updated_at_utc > @cutoff)
              OR EXISTS (SELECT 1 FROM builder_apply_requests WHERE status NOT IN ('SUCCEEDED', 'FAILED'))
              OR EXISTS (SELECT 1 FROM builder_world_actions WHERE status NOT IN ('SUCCEEDED', 'FAILED'))
              OR EXISTS (SELECT 1 FROM builder_teleport_requests)
              OR EXISTS (SELECT 1 FROM builder_world_teleport_requests)
            """;
        command.Parameters.AddWithValue("@cutoff", DateTimeOffset.UtcNow.AddSeconds(-15).ToUnixTimeMilliseconds());
        if (command.ExecuteScalar() != null)
            throw new InvalidDataException("稼働中のサーバーまたは処理の残る要求があります。旧環境で完了・停止してから再確認してください。");
        command.CommandText = """
            SELECT 1 WHERE
              EXISTS (SELECT 1 FROM build_ticket_revisions r LEFT JOIN build_tickets t ON t.ticket_id=r.ticket_id WHERE t.ticket_id IS NULL)
              OR EXISTS (SELECT 1 FROM build_tickets t WHERE t.latest_revision < 0
                OR t.latest_revision <> (SELECT COUNT(*) FROM build_ticket_revisions r WHERE r.ticket_id=t.ticket_id)
                OR t.latest_revision <> COALESCE((SELECT MAX(revision) FROM build_ticket_revisions r WHERE r.ticket_id=t.ticket_id),0))
              OR EXISTS (SELECT 1 FROM build_ticket_revisions WHERE revision < 1)
            """;
        if (command.ExecuteScalar() != null) throw new InvalidDataException("元チケットと提出版の対応が不正です。");
    }

    private static SqliteCommand SelectRows(string table, SqliteConnection db)
    {
        var command = db.CreateCommand();
        command.CommandText = $"SELECT {Fields[table]} FROM {table} ORDER BY 1,2";
        return command;
    }

    private static string ValidateRows(List<SqliteConnection> sources, string destination)
    {
        using var digest = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        void Add(byte[] value)
        {
            digest.AppendData(BitConverter.GetBytes(value.Length));
            digest.AppendData(value);
        }
        Add(Encoding.UTF8.GetBytes(destination));
        var identities = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var bounds = new List<(string World, long[] Box)>();
        foreach (var table in Fields.Keys)
        {
            Add(Encoding.UTF8.GetBytes(table));
            int count = 0;
            foreach (var db in sources)
            {
                using var cmd = SelectRows(table, db);
                using var row = cmd.ExecuteReader();
                while (row.Read())
                {
                    var key = row.GetString(0);
                    if (!Guid.TryParseExact(key, "D", out _) || !identities.Add(table + "/" + key +
                            (table == "build_ticket_revisions" ? "/" + row.GetInt64(1) : "")))
                        throw new InvalidDataException("移行元の識別子が不正または重複しています。");
                    if (table == "build_tickets")
                    {
                        if (!identities.Add("short/" + row.GetString(1))) throw new InvalidDataException("短縮 ID が重複しています。");
                        var world = row.GetString(4);
                        var box = Enumerable.Range(5, 6).Select(row.GetInt64).ToArray();
                        if (bounds.Any(previous => previous.World.Equals(world, StringComparison.OrdinalIgnoreCase)
                            && Enumerable.Range(0, 3).All(i => previous.Box[i] <= box[i+3] && box[i] <= previous.Box[i+3])))
                            throw new InvalidDataException("同じワールドの建築範囲が競合しています。");
                        bounds.Add((world, box));
                    }
                    if (table is "build_tickets" or "build_ticket_revisions")
                    {
                        var prefix = table == "build_tickets" ? "source" : "candidate";
                        var data = (byte[])row[prefix + "_schem"];
                        if (data.Length != Convert.ToInt64(row[prefix + "_bytes"]) || data.Length is < 3 or > 16777216
                            || !Convert.ToHexString(SHA256.HashData(data)).Equals(row[prefix + "_sha256"] as string, StringComparison.OrdinalIgnoreCase))
                            throw new InvalidDataException("図面のサイズまたはチェックサムが一致しません。");
                    }
                    if (table == "builder_tokens" && (row[1] is not byte[] { Length: 32 } hash ||
                            !identities.Add("hash/" + Convert.ToHexString(hash))))
                        throw new InvalidDataException("認証記録に不整合があります。");
                    for (var i = 0; i < row.FieldCount; i++)
                    {
                        var field = row.GetValue(i);
                        if (field is DBNull) digest.AppendData(BitConverter.GetBytes(-1));
                        else Add(field as byte[] ?? Encoding.UTF8.GetBytes(Convert.ToString(field, CultureInfo.InvariantCulture)!));
                    }
                    count++;
                }
            }
            Console.WriteLine($"{table}　{count} 件");
        }
        return Convert.ToHexStringLower(digest.GetHashAndReset());
    }

    private static void VerifyDestination(SqlConnection sql, SqlTransaction tx)
    {
        using var check = new SqlCommand("""
            DECLARE @result int;
            EXEC @result = sys.sp_getapplock @Resource=N'AstralRecord.BuildTickets',
                @LockMode='Exclusive', @LockOwner='Transaction', @LockTimeout=5000;
            SELECT CASE WHEN @result < 0 OR DB_NAME() <> N'ManagementDB'
              OR EXISTS (SELECT 1 FROM dbo.schema_migration WHERE migration_id=@id) THEN 1 ELSE 0 END
            """, sql, tx);
        check.Parameters.AddWithValue("@id", MigrationId);
        if (Convert.ToInt32(check.ExecuteScalar()) != 0) throw new InvalidDataException("対象は適用済み、使用中、または不正です。");
        foreach (var table in Fields.Keys.Concat(TransientTables))
        {
            check.CommandText = $"SELECT TOP 1 1 FROM dbo.{table} WITH (TABLOCKX, HOLDLOCK)";
            if (check.ExecuteScalar() is not null) throw new InvalidDataException("移行先の建築テーブルに既存データがあります。");
        }
    }

    private static void CopyTable(string table, List<SqliteConnection> sources, SqlConnection sql, SqlTransaction tx)
    {
        var columns = Fields[table].Split(',');
        var names = columns.Select(column => "@" + column).ToArray();
        int count = 0;
        foreach (var db in sources)
        {
            using var select = SelectRows(table, db);
            using var row = select.ExecuteReader();
            while (row.Read())
            {
                using var insert = new SqlCommand($"INSERT INTO dbo.{table} ({Fields[table]}) VALUES ({string.Join(',', names)})", sql, tx);
                for (int i = 0; i < names.Length; i++)
                {
                    var parameter = insert.Parameters.AddWithValue(names[i], row.GetValue(i));
                    if (parameter.Value is byte[]) { parameter.SqlDbType = SqlDbType.VarBinary; parameter.Size = -1; }
                }
                if (insert.ExecuteNonQuery() != 1) throw new InvalidDataException("転送件数が一致しません。");
                count++;
            }
        }
        using var verify = new SqlCommand($"SELECT COUNT_BIG(*) FROM dbo.{table}", sql, tx);
        if (Convert.ToInt64(verify.ExecuteScalar()) != count) throw new InvalidDataException("保存後の件数が一致しません。");
    }
}
