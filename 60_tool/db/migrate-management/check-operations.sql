-- 旧構成専用。永続データは変更せず、差異の件数だけを返す。API・Web・配信処理の停止後にも再確認する。
SET NOCOUNT ON;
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
INSERT @checks
SELECT N'release: notifications in flight', COUNT_BIG(*) FROM AstralRecord.dbo.release_notification_outbox
WHERE status=1 OR (status<>2 AND (sent_at_utc IS NOT NULL OR discord_message_id IS NOT NULL));
SELECT check_name,differences FROM @checks WHERE differences>0 ORDER BY check_name;
IF EXISTS (SELECT 1 FROM @checks WHERE differences>0)
    THROW 51302, 'Unresolved operations data differences. Review the counts before changing any database.', 1;
GO
