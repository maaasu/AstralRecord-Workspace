:on error exit
-- 旧構成を残したままの初回切替専用。sqlcmd をこのディレクトリから実行する。
-- sqlcmd -S <対象> -E -b -d ManagementDB -v BackupStartLocal="yyyy-MM-ddTHH:mm:ss" -i verify-operations.sql
-- BackupStartLocal は SQL Server の現地時刻で、今回の最初の退避を開始した直前の値を指定する。
-- 1. 旧アプリ停止後、対象6DBの完全バックアップを COPY_ONLY, CHECKSUM で作成し、各バックアップの
--    RESTORE VERIFYONLY WITH CHECKSUM を別途確認する。SQLite と WAL、配置ファイル、設定と鍵も保全する。
-- 2. check-operations → unify-operations → builder.sql → SQLite取り込みの順に実施する。
--    配置は各環境に固有の旧データだけを追加する。Dev のみのカカシ9件を本番へ同期しない。
-- 3. API、Web、ゲーム、Discord 送信を停止したまま本検査を実行する。差異や例外があれば再開しない。
--    件数は今回の移行対象に限定。チケット・提出版・認証記録件数を移行元検査の結果と照合する。
--    DB 内の同一性と再送候補を検査する。配信先での受信履歴、実ファイル、アプリの権限は別途確認する。
USE [ManagementDB];
GO
SET NOCOUNT ON;
SET LOCK_TIMEOUT 10000;
IF @@TRANCOUNT <> 0 OR DB_NAME()<>N'ManagementDB'
    THROW 51400, 'Use a separate connection to ManagementDB.', 1;
IF NOT EXISTS (SELECT 1 FROM dbo.schema_migration WHERE migration_id=N'20261221_unify_operations')
    OR COL_LENGTH(N'dbo.web_login_challenge',N'issued_mcid') IS NULL
    OR OBJECT_ID(N'dbo.release_note',N'U') IS NULL OR OBJECT_ID(N'dbo.release_notification_outbox',N'U') IS NULL
    THROW 51401, 'Unified management schema is missing or inaccessible.', 1;
IF (SELECT COUNT(*) FROM sys.databases WHERE state=0 AND name IN
    (N'ManagementDB',N'ManagementDB_Dev',N'AstralRecord',N'AstralRecord_Dev',N'WorldPlacementDB',N'WorldPlacementDevDB'))<>6
    THROW 51402, 'Required migration databases are not online or not visible.', 1;
IF (SELECT COUNT(*) FROM sys.tables WHERE schema_id=SCHEMA_ID('dbo') AND name IN
    ('build_tickets','build_ticket_revisions','builder_tokens','builder_runtime_servers','builder_online_presence',
     'builder_apply_requests','builder_world_actions','builder_world_snapshots','builder_teleport_requests','builder_world_teleport_requests'))<>10
    OR NOT EXISTS (SELECT 1 FROM dbo.schema_migration WHERE migration_id=N'manual.builder-tickets.sqlite.v1')
    THROW 51403, 'Builder schema or the SQLite import record is missing.', 1;
IF OBJECT_ID(N'AstralRecord.dbo.network_vip',N'V') IS NULL
    OR OBJECT_ID(N'WorldPlacementDevDB.dbo.world_placement_snapshot',N'U') IS NULL
    OR OBJECT_ID(N'WorldPlacementDB.dbo.world_placement_snapshot',N'U') IS NULL
    THROW 51404, 'VIP view or placement schema is missing.', 1;
GO
-- 旧系統のロール、Prod Web 管理者、チャンネルの実効参加条件、BAN、寄付、Dev 限定通知、
-- 退避 DB、未処理の防衛戦報酬も事前検査と同じ基準で再照合する。
:r .\check-operations.sql

DECLARE @issues TABLE (label nvarchar(100) NOT NULL, failures bigint NOT NULL);
DECLARE @startLocal datetime2(0)=TRY_CONVERT(datetime2(0),N'$(BackupStartLocal)',126);
DECLARE @migrationLocal datetime2(3)=(
    SELECT DATEADD(MINUTE,DATEPART(TZOFFSET,SYSDATETIMEOFFSET()),applied_at)
    FROM dbo.schema_migration WHERE migration_id=N'20261221_unify_operations');
IF @startLocal IS NULL OR @startLocal >= @migrationLocal
    THROW 51405, 'Specify the backup start time before the migration in local SQL Server time.', 1;
-- 退避ファイルの復元可能性そのものは msdb の履歴で保証できない。
INSERT @issues
SELECT N'今回の完全バックアップ履歴がない DB', COUNT_BIG(*)
FROM sys.databases d
LEFT JOIN sys.database_recovery_status r ON r.database_id=d.database_id
WHERE d.name IN (N'ManagementDB',N'ManagementDB_Dev',N'AstralRecord',N'AstralRecord_Dev',N'WorldPlacementDB',N'WorldPlacementDevDB')
  AND NOT EXISTS (
      SELECT 1 FROM msdb.dbo.backupset b
      WHERE b.database_guid=r.database_guid AND b.database_name=d.name
        AND b.[type]='D' AND b.is_copy_only=1 AND b.has_backup_checksums=1 AND b.is_damaged=0
        AND b.backup_start_date>=@startLocal AND b.backup_finish_date<=@migrationLocal);

-- 定義だけのビューや別環境への誤参照を避け、現在有効な本人アカウントの VIP 期限と照合する。
;WITH expected AS (
    SELECT u.uuid AS user_uuid,b.doner_expires_at,b.astralder_expires_at
    FROM AstralRecord.dbo.[user] u
    JOIN AstralRecord.dbo.account a ON a.uuid=u.account_id AND a.user_id=u.uuid AND a.is_deleted=0
    JOIN AstralRecord.dbo.account_benefits b ON b.account_id=a.uuid
    WHERE u.is_deleted=0
)
INSERT @issues
SELECT N'Prod VIP ビューの過不足', COUNT_BIG(*) FROM (
    SELECT * FROM (SELECT * FROM expected EXCEPT SELECT user_uuid,doner_expires_at,astralder_expires_at FROM AstralRecord.dbo.network_vip) a
    UNION ALL
    SELECT * FROM (SELECT user_uuid,doner_expires_at,astralder_expires_at FROM AstralRecord.dbo.network_vip EXCEPT SELECT * FROM expected) b
) diff;

-- 初回移行元の識別子・本文ハッシュ・配信履歴を全列比較する。旧日時は移行先のミリ秒精度に揃える。
INSERT @issues
SELECT N'Prod release_note',COUNT_BIG(*)
FROM AstralRecord.dbo.release_note a FULL JOIN ManagementDB.dbo.release_note b ON a.release_note_id=b.release_note_id
WHERE a.release_note_id IS NULL OR b.release_note_id IS NULL
   OR EXISTS (SELECT a.[release_note_id],a.[slug],a.[version],a.[title],a.[summary],a.[release_url],a.[source_path],a.[content_sha256],CONVERT(datetime2(3),a.[published_at_utc]),a.[is_published],a.[notify_discord],CONVERT(datetime2(3),a.[created_at_utc]),CONVERT(datetime2(3),a.[updated_at_utc])
              EXCEPT SELECT b.[release_note_id],b.[slug],b.[version],b.[title],b.[summary],b.[release_url],b.[source_path],b.[content_sha256],b.[published_at_utc],b.[is_published],b.[notify_discord],b.[created_at_utc],b.[updated_at_utc])
UNION ALL
SELECT N'Prod release_notification_outbox',COUNT_BIG(*)
FROM AstralRecord.dbo.release_notification_outbox a FULL JOIN ManagementDB.dbo.release_notification_outbox b ON a.outbox_id=b.outbox_id
WHERE a.outbox_id IS NULL OR b.outbox_id IS NULL
   OR EXISTS (SELECT a.[outbox_id],a.[release_note_id],a.[channel],a.[status],a.[attempt_count],CONVERT(datetime2(3),a.[next_attempt_at_utc]),CONVERT(datetime2(3),a.[lease_until_utc]),a.[lease_token],CONVERT(datetime2(3),a.[sent_at_utc]),a.[discord_message_id],a.[last_error],CONVERT(datetime2(3),a.[created_at_utc]),CONVERT(datetime2(3),a.[updated_at_utc])
              EXCEPT SELECT b.[outbox_id],b.[release_note_id],b.[channel],b.[status],b.[attempt_count],b.[next_attempt_at_utc],b.[lease_until_utc],b.[lease_token],b.[sent_at_utc],b.[discord_message_id],b.[last_error],b.[created_at_utc],b.[updated_at_utc])
UNION ALL
SELECT N'Prod defense_channel',COUNT_BIG(*)
FROM ManagementDB.dbo.defense_channel a FULL JOIN AstralRecord.dbo.defense_channel b ON a.server_id=b.server_id
WHERE a.server_id IS NULL OR b.server_id IS NULL
   OR EXISTS (SELECT a.[server_id],a.[revision],a.[daily_enabled],a.[daily_start_time_jst],a.[configuration_json],CONVERT(datetime2(3),a.[updated_at_utc]),a.[updated_by],a.[last_runtime_poll_at_utc],a.[last_runtime_instance_id],a.[registration_status],a.[registered_count],a.[registration_reported_at_utc]
              EXCEPT SELECT b.[server_id],b.[revision],b.[daily_enabled],b.[daily_start_time_jst],b.[configuration_json],b.[updated_at_utc],b.[updated_by],b.[last_runtime_poll_at_utc],b.[last_runtime_instance_id],b.[registration_status],b.[registered_count],b.[registration_reported_at_utc])
UNION ALL
SELECT N'Dev defense_channel',COUNT_BIG(*)
FROM ManagementDB_Dev.dbo.defense_channel a FULL JOIN AstralRecord_Dev.dbo.defense_channel b ON a.server_id=b.server_id
WHERE a.server_id IS NULL OR b.server_id IS NULL
   OR EXISTS (SELECT a.[server_id],a.[revision],a.[daily_enabled],a.[daily_start_time_jst],a.[configuration_json],CONVERT(datetime2(3),a.[updated_at_utc]),a.[updated_by],a.[last_runtime_poll_at_utc],a.[last_runtime_instance_id],a.[registration_status],a.[registered_count],a.[registration_reported_at_utc]
              EXCEPT SELECT b.[server_id],b.[revision],b.[daily_enabled],b.[daily_start_time_jst],b.[configuration_json],b.[updated_at_utc],b.[updated_by],b.[last_runtime_poll_at_utc],b.[last_runtime_instance_id],b.[registration_status],b.[registered_count],b.[registration_reported_at_utc])
UNION ALL
SELECT N'Prod defense_run',COUNT_BIG(*)
FROM ManagementDB.dbo.defense_run a FULL JOIN AstralRecord.dbo.defense_run b ON a.run_id=b.run_id
WHERE a.run_id IS NULL OR b.run_id IS NULL
   OR EXISTS (SELECT a.[run_id],a.[server_id],a.[source],a.[status],a.[operation_id],a.[scheduled_at_utc],a.[scheduled_date_jst],CONVERT(datetime2(3),a.[created_at_utc]),a.[started_at_utc],a.[ended_at_utc],a.[last_heartbeat_at_utc],a.[instance_id],a.[configuration_json],a.[defense_level],a.[participant_count],a.[reason]
              EXCEPT SELECT b.[run_id],b.[server_id],b.[source],b.[status],b.[operation_id],b.[scheduled_at_utc],b.[scheduled_date_jst],b.[created_at_utc],b.[started_at_utc],b.[ended_at_utc],b.[last_heartbeat_at_utc],b.[instance_id],b.[configuration_json],b.[defense_level],b.[participant_count],b.[reason])
UNION ALL
SELECT N'Dev defense_run',COUNT_BIG(*)
FROM ManagementDB_Dev.dbo.defense_run a FULL JOIN AstralRecord_Dev.dbo.defense_run b ON a.run_id=b.run_id
WHERE a.run_id IS NULL OR b.run_id IS NULL
   OR EXISTS (SELECT a.[run_id],a.[server_id],a.[source],a.[status],a.[operation_id],a.[scheduled_at_utc],a.[scheduled_date_jst],CONVERT(datetime2(3),a.[created_at_utc]),a.[started_at_utc],a.[ended_at_utc],a.[last_heartbeat_at_utc],a.[instance_id],a.[configuration_json],a.[defense_level],a.[participant_count],a.[reason]
              EXCEPT SELECT b.[run_id],b.[server_id],b.[source],b.[status],b.[operation_id],b.[scheduled_at_utc],b.[scheduled_date_jst],b.[created_at_utc],b.[started_at_utc],b.[ended_at_utc],b.[last_heartbeat_at_utc],b.[instance_id],b.[configuration_json],b.[defense_level],b.[participant_count],b.[reason])
UNION ALL
SELECT N'Prod defense_participant',COUNT_BIG(*)
FROM ManagementDB.dbo.defense_participant a FULL JOIN AstralRecord.dbo.defense_participant b ON a.run_id=b.run_id AND a.account_id=b.account_id
WHERE a.run_id IS NULL OR b.run_id IS NULL
   OR EXISTS (SELECT a.[run_id],a.[account_id],a.[user_uuid],a.[active_seconds],a.[is_afk],a.[eliminated]
              EXCEPT SELECT b.[run_id],b.[account_id],b.[user_uuid],b.[active_seconds],b.[is_afk],b.[eliminated])
UNION ALL
SELECT N'Dev defense_participant',COUNT_BIG(*)
FROM ManagementDB_Dev.dbo.defense_participant a FULL JOIN AstralRecord_Dev.dbo.defense_participant b ON a.run_id=b.run_id AND a.account_id=b.account_id
WHERE a.run_id IS NULL OR b.run_id IS NULL
   OR EXISTS (SELECT a.[run_id],a.[account_id],a.[user_uuid],a.[active_seconds],a.[is_afk],a.[eliminated]
              EXCEPT SELECT b.[run_id],b.[account_id],b.[user_uuid],b.[active_seconds],b.[is_afk],b.[eliminated])
UNION ALL
SELECT N'Prod defense_reward',COUNT_BIG(*)
FROM ManagementDB.dbo.defense_reward a FULL JOIN AstralRecord.dbo.defense_reward b ON a.run_id=b.run_id AND a.account_id=b.account_id AND a.defense_level=b.defense_level
WHERE a.run_id IS NULL OR b.run_id IS NULL
   OR EXISTS (SELECT a.[run_id],a.[account_id],a.[defense_level],a.[user_uuid],a.[orb_item_id],a.[orb_quantity],a.[mail_id],CONVERT(datetime2(3),a.[created_at_utc]),a.[delivered_at_utc]
              EXCEPT SELECT b.[run_id],b.[account_id],b.[defense_level],b.[user_uuid],b.[orb_item_id],b.[orb_quantity],b.[mail_id],b.[created_at_utc],b.[delivered_at_utc])
UNION ALL
SELECT N'Dev defense_reward',COUNT_BIG(*)
FROM ManagementDB_Dev.dbo.defense_reward a FULL JOIN AstralRecord_Dev.dbo.defense_reward b ON a.run_id=b.run_id AND a.account_id=b.account_id AND a.defense_level=b.defense_level
WHERE a.run_id IS NULL OR b.run_id IS NULL
   OR EXISTS (SELECT a.[run_id],a.[account_id],a.[defense_level],a.[user_uuid],a.[orb_item_id],a.[orb_quantity],a.[mail_id],CONVERT(datetime2(3),a.[created_at_utc]),a.[delivered_at_utc]
              EXCEPT SELECT b.[run_id],b.[account_id],b.[defense_level],b.[user_uuid],b.[orb_item_id],b.[orb_quantity],b.[mail_id],b.[created_at_utc],b.[delivered_at_utc])
UNION ALL
SELECT N'Prod defense_report',COUNT_BIG(*)
FROM ManagementDB.dbo.defense_report a FULL JOIN AstralRecord.dbo.defense_report b ON a.operation_id=b.operation_id
WHERE a.operation_id IS NULL OR b.operation_id IS NULL
   OR EXISTS (SELECT a.[operation_id],a.[run_id],a.[kind],a.[request_hash],CONVERT(datetime2(3),a.[created_at_utc])
              EXCEPT SELECT b.[operation_id],b.[run_id],b.[kind],b.[request_hash],b.[created_at_utc])
UNION ALL
SELECT N'Dev defense_report',COUNT_BIG(*)
FROM ManagementDB_Dev.dbo.defense_report a FULL JOIN AstralRecord_Dev.dbo.defense_report b ON a.operation_id=b.operation_id
WHERE a.operation_id IS NULL OR b.operation_id IS NULL
   OR EXISTS (SELECT a.[operation_id],a.[run_id],a.[kind],a.[request_hash],CONVERT(datetime2(3),a.[created_at_utc])
              EXCEPT SELECT b.[operation_id],b.[run_id],b.[kind],b.[request_hash],b.[created_at_utc]);

INSERT @issues
SELECT N'重複した記事・通知先',COUNT_BIG(*) FROM (
    SELECT release_note_id,channel FROM dbo.release_notification_outbox
    GROUP BY release_note_id,channel HAVING COUNT_BIG(*)>1
) duplicate
UNION ALL
SELECT N'同一 Discord 配信記録の重複',COUNT_BIG(*) FROM (
    SELECT discord_message_id FROM dbo.release_notification_outbox
    WHERE discord_message_id IS NOT NULL GROUP BY discord_message_id HAVING COUNT_BIG(*)>1
) duplicate
UNION ALL
SELECT N'通知対象の記事に送信済み記録がない',COUNT_BIG(*) FROM dbo.release_note n
WHERE n.notify_discord=1 AND n.is_published=1 AND NOT EXISTS (
    SELECT 1 FROM dbo.release_notification_outbox o
    WHERE o.release_note_id=n.release_note_id AND o.channel=N'discord-release' AND o.status=2 AND o.sent_at_utc IS NOT NULL)
UNION ALL
SELECT N'未完了・再送候補・親記事のない通知',COUNT_BIG(*) FROM dbo.release_notification_outbox o
LEFT JOIN dbo.release_note n ON n.release_note_id=o.release_note_id
WHERE n.release_note_id IS NULL OR o.status<>2 OR o.sent_at_utc IS NULL
   OR o.lease_token IS NOT NULL OR o.lease_until_utc IS NOT NULL;

-- SQLite 取り込み件数は保存済みの事前検査結果とも照合する。実行要求の移し替えは許可しない。
INSERT @issues
SELECT N'建築チケットの版数または原本バイナリの差異', COUNT_BIG(*) FROM dbo.build_tickets t
WHERE t.latest_revision<>(SELECT COUNT_BIG(*) FROM dbo.build_ticket_revisions r WHERE r.ticket_id=t.ticket_id)
   OR t.latest_revision<>ISNULL((SELECT MAX(revision) FROM dbo.build_ticket_revisions r WHERE r.ticket_id=t.ticket_id),0)
   OR t.source_bytes<>DATALENGTH(t.source_schem)
   OR CONVERT(varchar(64),HASHBYTES('SHA2_256',t.source_schem),2)<>UPPER(t.source_sha256)
UNION ALL
SELECT N'建築の提出版の不整合', COUNT_BIG(*) FROM dbo.build_ticket_revisions r
LEFT JOIN dbo.build_tickets t ON t.ticket_id=r.ticket_id
WHERE t.ticket_id IS NULL OR r.revision<1 OR DATALENGTH(r.candidate_schem)<>r.candidate_bytes
   OR CONVERT(varchar(64),HASHBYTES('SHA2_256',r.candidate_schem),2)<>UPPER(r.candidate_sha256)
UNION ALL
SELECT N'移行前の建築要求・実行情報の残留',
    (SELECT COUNT_BIG(*) FROM dbo.builder_apply_requests WHERE status NOT IN ('FAILED','SUCCEEDED') OR target_server_id<>'dev')
  + (SELECT COUNT_BIG(*) FROM dbo.builder_world_actions WHERE status NOT IN ('FAILED','SUCCEEDED') OR target_server_id<>'dev')
  + (SELECT COUNT_BIG(*) FROM dbo.builder_online_presence)
  + (SELECT COUNT_BIG(*) FROM dbo.builder_runtime_servers)
  + (SELECT COUNT_BIG(*) FROM dbo.builder_world_snapshots)
  + (SELECT COUNT_BIG(*) FROM dbo.builder_teleport_requests)
  + (SELECT COUNT_BIG(*) FROM dbo.builder_world_teleport_requests);

-- 今回の切替では旧データに各環境で25件を追加。Dev 固有の訓練用カカシ9件は本番に送らない。
DECLARE @snapshots TABLE (env varchar(4), revision bigint, payload nvarchar(max));
INSERT @snapshots
SELECT 'Dev',revision,placements_json FROM WorldPlacementDevDB.dbo.world_placement_snapshot WHERE id=1
UNION ALL SELECT 'Prod',revision,placements_json FROM WorldPlacementDB.dbo.world_placement_snapshot WHERE id=1;
IF (SELECT COUNT(*) FROM @snapshots)<>2 OR EXISTS (
    SELECT 1 FROM @snapshots WHERE revision IS NULL OR revision<1 OR payload IS NULL
        OR ISJSON(payload)<>1 OR LEFT(LTRIM(payload),1)<>'[')
    THROW 51406, 'Invalid placement snapshot.', 1;
DECLARE @placements TABLE (
    env varchar(4) NOT NULL, placement_id nvarchar(200) COLLATE Latin1_General_100_BIN2,
    kind nvarchar(40) COLLATE Latin1_General_100_BIN2, display_id nvarchar(200) COLLATE Latin1_General_100_BIN2,
    content_hash varbinary(32) NOT NULL
);
INSERT @placements
SELECT s.env,JSON_VALUE(CASE WHEN p.[type]=5 THEN p.[value] END,'$.placementId'),JSON_VALUE(CASE WHEN p.[type]=5 THEN p.[value] END,'$.kind'),
       JSON_VALUE(CASE WHEN p.[type]=5 THEN p.[value] END,'$.display.id'),
       -- 旧保存形式で省略される直下の dummy だけを比較用に除く。文字列 "null"、値あり、重複キー、
       -- 入れ子、未知のプロパティは削らず、保存済みの配置 JSON 自体にも書き戻さない。
       HASHBYTES('SHA2_256', CASE WHEN d.key_count=1 AND d.json_type=0
           THEN JSON_MODIFY(p.[value],'lax $.dummy',NULL) ELSE p.[value] END)
FROM @snapshots s CROSS APPLY OPENJSON(s.payload) p
CROSS APPLY (
    SELECT COUNT(*) AS key_count, MIN(f.[type]) AS json_type
    FROM OPENJSON(CASE WHEN p.[type]=5 THEN p.[value] ELSE N'{}' END) f
    WHERE f.[key] COLLATE Latin1_General_100_BIN2=N'dummy' AND DATALENGTH(f.[key])=DATALENGTH(N'dummy')
) d
WHERE p.[type]=5;

INSERT @issues
SELECT N'配置の総数と種類別件数', COUNT_BIG(*) FROM (
    SELECT env FROM @placements GROUP BY env
    HAVING COUNT_BIG(*)<>(CASE WHEN env='Prod' THEN 661 ELSE 670 END)
       OR SUM(CASE WHEN kind='text_display' THEN 1 ELSE 0 END)<>17
       OR SUM(CASE WHEN kind='server_record' THEN 1 ELSE 0 END)<>8
       OR SUM(CASE WHEN kind='gathering_spawner' THEN 1 ELSE 0 END)<>0
       OR SUM(CASE WHEN kind='dummy' THEN 1 ELSE 0 END)<>(CASE WHEN env='Dev' THEN 9 ELSE 0 END)
) counts
UNION ALL
SELECT N'空の配置または配列要素の異常',COUNT_BIG(*) FROM @snapshots s
WHERE NOT EXISTS (SELECT 1 FROM @placements p WHERE p.env=s.env)
   OR EXISTS (SELECT 1 FROM OPENJSON(s.payload) p WHERE p.[type]<>5)
UNION ALL
SELECT N'配置の種類・IDの不正',COUNT_BIG(*) FROM @placements
WHERE NULLIF(placement_id,N'') IS NULL OR kind IS NULL
    OR kind NOT IN ('spawner','npc','waystone','dummy','text_display','server_record','gathering_spawner')
    OR (kind IN ('text_display','server_record') AND NULLIF(display_id,N'') IS NULL)
UNION ALL
SELECT N'配置IDの重複',COUNT_BIG(*) FROM (
    SELECT env,placement_id FROM @placements GROUP BY env,placement_id HAVING COUNT(*)>1
) duplicate
UNION ALL
SELECT N'表示IDの重複',COUNT_BIG(*) FROM (
    SELECT env,kind,display_id FROM @placements WHERE kind IN ('text_display','server_record')
    GROUP BY env,kind,display_id HAVING COUNT(*)>1
) duplicate
UNION ALL
SELECT N'共通の配置内容が一致しない', COUNT_BIG(*) FROM (
    SELECT placement_id,content_hash FROM @placements WHERE kind<>'dummy'
    GROUP BY placement_id,content_hash HAVING COUNT(DISTINCT env)<>2
) diff;

SELECT (SELECT COUNT_BIG(*) FROM dbo.release_note) AS published_rows,
    (SELECT COUNT_BIG(*) FROM dbo.release_notification_outbox WHERE status=2) AS sent_rows,
    (SELECT COUNT_BIG(*) FROM dbo.build_tickets) AS tickets,
    (SELECT COUNT_BIG(*) FROM dbo.build_ticket_revisions) AS revisions,
    (SELECT COUNT_BIG(*) FROM dbo.builder_tokens) AS builder_auth_rows;
SELECT s.env, s.revision, COUNT_BIG(*) AS placements,
    SUM(CASE WHEN p.kind='text_display' THEN 1 ELSE 0 END) AS text_displays,
    SUM(CASE WHEN p.kind='server_record' THEN 1 ELSE 0 END) AS server_records,
    SUM(CASE WHEN p.kind='gathering_spawner' THEN 1 ELSE 0 END) AS gathering_spawners,
    SUM(CASE WHEN p.kind='dummy' THEN 1 ELSE 0 END) AS training_dummies
FROM @snapshots s JOIN @placements p ON s.env=p.env GROUP BY s.env,s.revision;
SELECT label,failures FROM @issues WHERE failures>0 ORDER BY label;
IF EXISTS (SELECT 1 FROM @issues WHERE failures>0)
    THROW 51407, 'Post-migration data checks failed. Keep services offline.', 1;
SELECT N'PASS' AS initial_database_checks;
GO
