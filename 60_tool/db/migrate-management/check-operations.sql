-- 旧構成専用。永続データは変更せず、差異の件数だけを返す。API・Web・配信処理の停止後にも再確認する。
SET NOCOUNT ON;
-- 復旧中の空テーブルを正本と誤認すると、統合後に退避 DB から配送履歴を戻せなくなる。
IF EXISTS (SELECT 1 FROM sys.databases
           WHERE name LIKE N'AstralRecord[_]ReleaseNotesBackup[_]%'
              OR name LIKE N'AstralRecord[_]Dev[_]ReleaseNotesBackup[_]%')
    THROW 51307, 'Release note recovery is incomplete. Restore the original backup before unifying operations.', 1;
IF OBJECT_ID(N'AstralRecord.dbo.release_note',N'U') IS NULL
    OR OBJECT_ID(N'AstralRecord.dbo.release_notification_outbox',N'U') IS NULL
    OR OBJECT_ID(N'AstralRecord_Dev.dbo.release_note',N'U') IS NULL
    OR OBJECT_ID(N'AstralRecord_Dev.dbo.release_notification_outbox',N'U') IS NULL
    OR OBJECT_ID(N'ManagementDB.dbo.defense_channel',N'U') IS NULL
    OR OBJECT_ID(N'ManagementDB_Dev.dbo.defense_channel',N'U') IS NULL
    THROW 51308, 'The legacy schema is missing or inaccessible. Check the original game and management databases.', 1;
GO
DECLARE @checks TABLE (check_name nvarchar(120), differences bigint);
DECLARE @roles TABLE (env varchar(4), role_name nvarchar(32), player_uuid uniqueidentifier);
IF NOT EXISTS (SELECT 1 FROM ManagementDB.dbo.network_settings WHERE id=1)
    OR NOT EXISTS (SELECT 1 FROM ManagementDB_Dev.dbo.network_settings WHERE id=1)
    THROW 51301, 'Both network settings must be initialized before unification.', 1;
INSERT @roles
SELECT cfg.env, r.[key], CONVERT(uniqueidentifier,m.[value])
FROM (SELECT 'Prod' env, settings_json FROM ManagementDB.dbo.network_settings WHERE id=1
      UNION ALL SELECT 'Dev', settings_json FROM ManagementDB_Dev.dbo.network_settings WHERE id=1) cfg
CROSS APPLY OPENJSON(cfg.settings_json) r
CROSS APPLY OPENJSON(CASE WHEN r.[type]=4 THEN r.[value] ELSE '[]' END) m
WHERE r.[key] IN ('authorityUsers','gameAdminUsers','builderUsers','whitelistUsers');
INSERT @roles
SELECT 'Prod',N'web_admin',player_uuid FROM ManagementDB.dbo.player WHERE web_admin=1
UNION ALL SELECT 'Dev',N'web_admin',player_uuid FROM ManagementDB_Dev.dbo.player WHERE web_admin=1;
-- AR-OPS-001: 追加 UUID への依存を残さない。統合前に既存の管理者本人が Prod へログインして確認する。
IF NOT EXISTS (SELECT 1 FROM @roles WHERE env='Prod' AND role_name=N'web_admin')
    INSERT @checks VALUES(N'AR-OPS-001: no Prod web administrator',1);
INSERT @checks
SELECT N'AR-OPS-001: Prod web_admin / authorityUsers', COUNT_BIG(*) FROM (
    SELECT player_uuid FROM @roles
    WHERE env='Prod' AND role_name IN (N'web_admin',N'authorityUsers')
    GROUP BY player_uuid HAVING COUNT(DISTINCT role_name) <> 2
) mismatch;
-- AR-OPS-003: NetworkAccessPolicy.ResolveAllowedRoles と同じ優先順で有効な参加条件を比較する。
-- 明示された空配列は全員拒否。未指定または null のときだけ旧設定を適用する。
DECLARE @channels TABLE (
    env varchar(4), server_id nvarchar(64), is_game bit, allowed nvarchar(max), invalid bit
);
INSERT @channels
SELECT cfg.env, LOWER(LEFT(parsed.server_id,64)), CASE WHEN parsed.is_game=N'true' THEN 1 ELSE 0 END,
       CASE WHEN roles.[type]=4 THEN roles.[value]
            WHEN JSON_VALUE(cfg.settings_json,'$.whitelistEnabled')=N'true'
                THEN N'["web_admin","game_admin","builder","whitelist"]'
            WHEN parsed.donor_only=N'true'
                THEN N'["web_admin","game_admin","builder","whitelist","vip"]'
            ELSE N'["web_admin","game_admin","builder","whitelist","vip","player"]' END,
       CASE WHEN parsed.server_id IS NULL OR DATALENGTH(parsed.server_id) NOT BETWEEN 2 AND 128
                   OR parsed.server_id COLLATE Latin1_General_100_BIN2 LIKE N'%[^A-Za-z0-9_.-]%'
                   OR parsed.server_id COLLATE Latin1_General_100_BIN2 NOT LIKE N'[A-Za-z0-9]%'
                   OR roles.[type] NOT IN (0,4) OR parsed.is_game NOT IN (N'true',N'false')
                   OR parsed.donor_only NOT IN (N'true',N'false')
                   OR JSON_VALUE(cfg.settings_json,'$.whitelistEnabled') NOT IN (N'true',N'false')
            THEN 1 ELSE 0 END
FROM (SELECT 'Prod' env, settings_json FROM ManagementDB.dbo.network_settings WHERE id=1
      UNION ALL SELECT 'Dev', settings_json FROM ManagementDB_Dev.dbo.network_settings WHERE id=1) cfg
CROSS APPLY OPENJSON(cfg.settings_json,'$.channels') ch
CROSS APPLY OPENJSON(ch.[value]) WITH (
    server_id nvarchar(4000) '$.serverId', is_game nvarchar(16) '$.isGame', donor_only nvarchar(16) '$.donorOnly'
) parsed
OUTER APPLY (SELECT [type],[value] FROM OPENJSON(ch.[value]) WHERE [key]='allowedRoles') roles;
INSERT @checks
SELECT N'AR-OPS-003: missing dev channel', 2-COUNT(DISTINCT env)
FROM @channels WHERE server_id=N'dev' AND is_game=1;
INSERT @checks
SELECT N'AR-OPS-003: malformed, missing or duplicate channel', COUNT_BIG(*) FROM (
    SELECT server_id FROM @channels GROUP BY server_id
    HAVING COUNT(*)<>2 OR COUNT(DISTINCT env)<>2 OR COUNT(DISTINCT CONVERT(int,is_game))<>1
        OR SUM(CONVERT(int,invalid))>0
) bad_channels;
INSERT @checks
SELECT N'AR-OPS-003: allowedRoles (including legacy restrictions)', COUNT_BIG(*) FROM (
    SELECT c.server_id, normalized.role_name
    FROM @channels c
    CROSS APPLY OPENJSON(c.allowed) r
    CROSS APPLY (VALUES(LOWER(LTRIM(RTRIM(r.[value]))))) normalized(role_name)
    WHERE r.[type]<>0 AND (r.[type]<>1 OR normalized.role_name<>N'')
    GROUP BY c.server_id, normalized.role_name
    HAVING COUNT(DISTINCT c.env)<>2 OR MIN(r.[type])<>1 OR MAX(r.[type])<>1
        OR normalized.role_name NOT IN (N'web_admin',N'game_admin',N'builder',N'whitelist',N'vip',N'player')
) role_diff;
INSERT @checks
SELECT role_name, COUNT_BIG(*) FROM (
    SELECT role_name,player_uuid FROM @roles GROUP BY role_name,player_uuid HAVING COUNT(DISTINCT env) <> 2
) d GROUP BY role_name;
INSERT @checks
SELECT env + N' / legacy permission', COUNT_BIG(*) FROM (
    SELECT 'Prod' env, uuid FROM AstralRecord.dbo.[user] WHERE is_deleted=0 AND permission=99
    UNION ALL SELECT 'Dev', uuid FROM AstralRecord_Dev.dbo.[user] WHERE is_deleted=0 AND permission=99
) u
WHERE NOT EXISTS (SELECT 1 FROM @roles r WHERE r.env=u.env AND r.player_uuid=u.uuid
                  AND r.role_name IN ('authorityUsers','gameAdminUsers'))
GROUP BY env;
INSERT @checks
SELECT N'legacy ban', COUNT_BIG(*) FROM (
    SELECT uuid FROM AstralRecord.dbo.[user] WHERE is_deleted=0 AND (ban_indefinite=1 OR ban_date>SYSDATETIME())
    UNION ALL SELECT uuid FROM AstralRecord_Dev.dbo.[user] WHERE is_deleted=0 AND (ban_indefinite=1 OR ban_date>SYSDATETIME())
) u WHERE NOT EXISTS (SELECT 1 FROM ManagementDB.dbo.network_ban b WHERE b.user_uuid=u.uuid
    AND b.is_banned=1 AND (b.expires_at_utc IS NULL OR b.expires_at_utc>SYSUTCDATETIME()));
INSERT @checks
SELECT N'network_ban', COUNT_BIG(*) FROM (
    SELECT * FROM (SELECT user_uuid, is_banned, expires_at_utc FROM ManagementDB.dbo.network_ban
                   EXCEPT SELECT user_uuid, is_banned, expires_at_utc FROM ManagementDB_Dev.dbo.network_ban) p
    UNION ALL
    SELECT * FROM (SELECT user_uuid, is_banned, expires_at_utc FROM ManagementDB_Dev.dbo.network_ban
                   EXCEPT SELECT user_uuid, is_banned, expires_at_utc FROM ManagementDB.dbo.network_ban) d
) diff;
INSERT @checks
SELECT N'donation_ledger', COUNT_BIG(*) FROM (
    SELECT * FROM (SELECT user_uuid, total_approved_amount FROM ManagementDB.dbo.donation_ledger
                   EXCEPT SELECT user_uuid, total_approved_amount FROM ManagementDB_Dev.dbo.donation_ledger) p
    UNION ALL
    SELECT * FROM (SELECT user_uuid, total_approved_amount FROM ManagementDB_Dev.dbo.donation_ledger
                   EXCEPT SELECT user_uuid, total_approved_amount FROM ManagementDB.dbo.donation_ledger) d
) diff;
INSERT @checks
SELECT N'donation_grant', COUNT_BIG(*) FROM (
    SELECT * FROM (SELECT id, user_uuid, account_uuid, through_amount, amount, delivered_at_utc FROM ManagementDB.dbo.donation_grant
                   EXCEPT SELECT id, user_uuid, account_uuid, through_amount, amount, delivered_at_utc FROM ManagementDB_Dev.dbo.donation_grant) p
    UNION ALL
    SELECT * FROM (SELECT id, user_uuid, account_uuid, through_amount, amount, delivered_at_utc FROM ManagementDB_Dev.dbo.donation_grant
                   EXCEPT SELECT id, user_uuid, account_uuid, through_amount, amount, delivered_at_utc FROM ManagementDB.dbo.donation_grant) d
) diff;
INSERT @checks
SELECT N'donation_request', COUNT_BIG(*) FROM (
    SELECT * FROM (SELECT id, user_uuid, status, approved_amount, approved_through_amount FROM ManagementDB.dbo.donation_request
                   EXCEPT SELECT id, user_uuid, status, approved_amount, approved_through_amount FROM ManagementDB_Dev.dbo.donation_request) p
    UNION ALL
    SELECT * FROM (SELECT id, user_uuid, status, approved_amount, approved_through_amount FROM ManagementDB_Dev.dbo.donation_request
                   EXCEPT SELECT id, user_uuid, status, approved_amount, approved_through_amount FROM ManagementDB.dbo.donation_request) d
) diff;
INSERT @checks
SELECT N'donation_notification', COUNT_BIG(*) FROM (
    SELECT * FROM (SELECT id, user_uuid, kind, amount, acknowledged_at_utc FROM ManagementDB.dbo.donation_notification
                   EXCEPT SELECT id, user_uuid, kind, amount, acknowledged_at_utc FROM ManagementDB_Dev.dbo.donation_notification) p
    UNION ALL
    SELECT * FROM (SELECT id, user_uuid, kind, amount, acknowledged_at_utc FROM ManagementDB_Dev.dbo.donation_notification
                   EXCEPT SELECT id, user_uuid, kind, amount, acknowledged_at_utc FROM ManagementDB.dbo.donation_notification) d
) diff;
INSERT @checks
SELECT N'defense: active runs', COUNT_BIG(*) FROM (
    SELECT run_id FROM ManagementDB.dbo.defense_run WHERE status IN ('PENDING','RUNNING','STOP_REQUESTED')
    UNION ALL SELECT run_id FROM ManagementDB_Dev.dbo.defense_run WHERE status IN ('PENDING','RUNNING','STOP_REQUESTED')
) d;
INSERT @checks
SELECT N'defense: undelivered rewards', COUNT_BIG(*) FROM (
    SELECT run_id FROM ManagementDB.dbo.defense_reward WHERE delivered_at_utc IS NULL
    UNION ALL SELECT run_id FROM ManagementDB_Dev.dbo.defense_reward WHERE delivered_at_utc IS NULL
) d;
-- 統合元は Prod のみ。独立採番の ID ではなく slug と配信先で同じ公開・配信記録を照合する。
INSERT @checks
SELECT N'release: Dev-only or different publication', COUNT_BIG(*) FROM (
    SELECT slug, version, content_sha256, published_at_utc, is_published, notify_discord
    FROM AstralRecord_Dev.dbo.release_note
    EXCEPT
    SELECT slug, version, content_sha256, published_at_utc, is_published, notify_discord
    FROM AstralRecord.dbo.release_note
) publication;
INSERT @checks
SELECT N'release: Dev-only or different delivery', COUNT_BIG(*) FROM (
    SELECT n.slug, o.channel, o.status, o.attempt_count, o.sent_at_utc, o.discord_message_id
    FROM AstralRecord_Dev.dbo.release_notification_outbox o
    LEFT JOIN AstralRecord_Dev.dbo.release_note n ON n.release_note_id=o.release_note_id
    EXCEPT
    SELECT n.slug, o.channel, o.status, o.attempt_count, o.sent_at_utc, o.discord_message_id
    FROM AstralRecord.dbo.release_notification_outbox o
    JOIN AstralRecord.dbo.release_note n ON n.release_note_id=o.release_note_id
) delivery;
INSERT @checks
SELECT N'release: notifications in flight', COUNT_BIG(*) FROM (
    SELECT status, sent_at_utc, discord_message_id FROM AstralRecord.dbo.release_notification_outbox
    UNION ALL
    SELECT status, sent_at_utc, discord_message_id FROM AstralRecord_Dev.dbo.release_notification_outbox
) outboxes WHERE status=1 OR (status<>2 AND (sent_at_utc IS NOT NULL OR discord_message_id IS NOT NULL));
SELECT check_name,differences FROM @checks WHERE differences>0 ORDER BY check_name;
IF EXISTS (SELECT 1 FROM @checks WHERE differences>0)
    THROW 51302, 'Unresolved operations data differences. Review the counts before changing any database.', 1;
GO
