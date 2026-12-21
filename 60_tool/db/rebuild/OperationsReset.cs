using Microsoft.Data.SqlClient;
using System.Text.RegularExpressions;

/// <summary>再構築の直前に移行状況を照合する。永続 DB には一切書き込まない。</summary>
internal static class OperationsReset
{
    public static string GameSchema(string sql, string? legacyTables = null)
    {
        if (!sql.Contains("CREATE DATABASE [AstralRecord];", StringComparison.Ordinal)
            || !sql.Contains("USE [AstralRecord];", StringComparison.Ordinal))
            throw new InvalidOperationException("ゲーム DB の初期化 SQL を確認してください。");
        var oldTables = sql.Contains("CREATE TABLE [dbo].[release_note]", StringComparison.OrdinalIgnoreCase);
        if (legacyTables != null && oldTables) return sql;
        var batches = Split(sql).ToArray();
        var defense = Array.FindIndex(batches, batch => batch.Contains("CREATE TABLE dbo.defense_channel (", StringComparison.Ordinal));
        var vip = Array.FindIndex(batches, batch => batch.Contains("CREATE VIEW dbo.network_vip AS", StringComparison.Ordinal));
        if (defense < 0 || vip < 0 || oldTables || !batches[defense].Contains("CREATE TABLE dbo.defense_report (", StringComparison.Ordinal)
            || sql.Contains("CREATE TABLE [dbo].[release_notification_outbox]", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("統合後の防衛戦・VIP ビューを含む最新の AstralRecord/init.sql が必要です。");
        if (legacyTables == null) return sql;

        // 復旧後に統合移行を実施できるように、防衛戦・VIP ビューの新規作成はその移行まで保留する。
        if (Regex.Matches(batches[defense], @"(?im)^\s*CREATE TABLE ").Count != 5 || vip != batches.Length - 1)
            throw new InvalidOperationException("旧版復旧に使用する SQL の境界が変わりました。退避 DB を保持して手順を確認してください。");
        if (!legacyTables.Contains("CREATE TABLE [dbo].[release_note]", StringComparison.OrdinalIgnoreCase)
            || !legacyTables.Contains("CREATE TABLE [dbo].[release_notification_outbox]", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("旧版復元用のリリース表定義が不足しています。");
        batches[defense] = legacyTables;
        return string.Join("\nGO\n", batches[..vip]);
    }

    public static IEnumerable<string> Split(string script) =>
        Regex.Split(script, @"(?im)^\s*GO\s*(?:--.*)?\s*$").Where(batch => !string.IsNullOrWhiteSpace(batch));

    public static async Task CheckAsync(string gameConnection, bool legacyRestore, bool allowBenefitReset, bool resume)
    {
        var config = new SqlConnectionStringBuilder(gameConnection);
        if (!config.InitialCatalog.Equals("AstralRecord", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("本番のゲーム DB だけを対象にしてください。");
        config.InitialCatalog = "master";
        await using var connection = new SqlConnection(config.ConnectionString);
        await connection.OpenAsync();
        await using var query = connection.CreateCommand();
        query.CommandText = """
            SELECT
                CASE WHEN EXISTS(SELECT 1 FROM ManagementDB.dbo.schema_migration
                    WHERE migration_id=N'20261221_unify_operations') THEN 1 ELSE 0 END,
                CASE WHEN OBJECT_ID(N'ManagementDB.dbo.release_note',N'U') IS NOT NULL
                          AND OBJECT_ID(N'ManagementDB.dbo.release_notification_outbox',N'U') IS NOT NULL
                          AND COL_LENGTH(N'ManagementDB.dbo.web_login_challenge', N'issued_mcid') IS NOT NULL
                     THEN 1 ELSE 0 END,
                CASE WHEN EXISTS(SELECT 1 FROM sys.databases WHERE name LIKE N'AstralRecord[_]ReleaseNotesBackup[_]%') THEN 1 ELSE 0 END,
                CASE WHEN EXISTS(SELECT 1 FROM ManagementDB.dbo.donation_ledger WHERE total_approved_amount > 0)
                          OR EXISTS(SELECT 1 FROM ManagementDB.dbo.donation_grant WHERE delivered_at_utc IS NULL)
                     THEN 1 ELSE 0 END,
                (SELECT state_desc FROM sys.databases WHERE name = N'AstralRecord');
            """;
        bool unified, verified, backup, benefits;
        string? state;
        await using (var reader = await query.ExecuteReaderAsync())
        {
            if (!await reader.ReadAsync()) throw new InvalidOperationException("運営 DB の移行状態を取得できません。");
            unified = reader.GetInt32(0) == 1;
            verified = reader.GetInt32(1) == 1;
            backup = reader.GetInt32(2) == 1;
            benefits = reader.GetInt32(3) == 1;
            state = reader.IsDBNull(4) ? null : reader.GetString(4);
        }
        ValidateMigration(unified, verified, backup, legacyRestore);
        if (state == "ONLINE" && !legacyRestore && !resume)
        {
            query.CommandText = """
                SELECT CASE WHEN EXISTS(SELECT 1 FROM AstralRecord.dbo.account_benefits
                            WHERE doner_expires_at>SYSUTCDATETIME() OR astralder_expires_at>SYSUTCDATETIME() OR instance_priority_uses>0)
                          OR EXISTS(SELECT 1 FROM AstralRecord.dbo.inventory_entry
                            WHERE item_id=N'99a00021' AND is_deleted=0 AND quantity>0)
                          OR EXISTS(SELECT 1 FROM AstralRecord.dbo.astrald_shop_purchase WHERE status=N'PENDING')
                      THEN 1 ELSE 0 END;
                """;
            benefits |= Convert.ToInt32(await query.ExecuteScalarAsync()) == 1;
        }
        else if (state is not null && !legacyRestore && !resume)
            throw new InvalidOperationException("ゲーム DB がオンラインではありません。前回の失敗記録を確認してから復旧してください。");
        CheckBenefits(benefits, allowBenefitReset);
    }

    internal static void ValidateMigration(bool unified, bool verified, bool backup, bool legacyRestore)
    {
        if (legacyRestore)
        {
            if (unified || verified || !backup)
                throw new InvalidOperationException("--restore-backup は統合前の一時退避 DB 専用です。統合済みの通知履歴は復元しません。");
            return;
        }
        if (backup)
            throw new InvalidOperationException("旧リリースノートの退避 DB があります。統合前に --restore-backup で復旧してください。");
        if (!unified || !verified)
            throw new InvalidOperationException("運営データの統合が未完了です。既存データを退避して unify-operations.sql の適用と照合を先に行ってください。");
    }

    internal static void CheckBenefits(bool present, bool accepted)
    {
        if (!present) return;
        const string warning = "寄付累計・未配信・有償残高・VIP 特典・購入保留のいずれかがあります。ゲーム初期化で残高と特典が失われ、新規アカウントには承認累計が再配布されます。";
        if (!accepted) throw new InvalidOperationException(warning +
            "初期化を中止しました。保全する場合は元のゲーム DB を復旧してください。消失と再配布を承認した場合のみ、退避後に --allow-benefit-reset を明示してください。");
        Console.WriteLine(warning + " --allow-benefit-reset による承認を確認しました。");
    }
}
