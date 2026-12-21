:on error exit
-- SQLCMD で migrate-management ディレクトリから実行。API・Web・ゲーム・配信処理の停止が前提。
-- 停止前に Prod の管理者本人でログインし、追加 UUID に頼らず管理画面を利用できることを確認する。
USE [ManagementDB];
GO
SET XACT_ABORT ON;
SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET NUMERIC_ROUNDABORT OFF;
SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;
BEGIN TRANSACTION;
-- 退避有無の照合から COMMIT まで、旧復旧と同じ master 上のロックを保持する。
DECLARE @resetLock int;
EXEC @resetLock=master.sys.sp_getapplock @Resource=N'AstralRecord:DbReset:AstralRecord',
    @LockMode=N'Exclusive', @LockOwner=N'Transaction', @LockTimeout=0, @DbPrincipal=N'public';
IF @resetLock<0 THROW 51309, 'Database recovery or reset is still running.', 1;
IF DB_NAME()<>N'ManagementDB' OR EXISTS
    (SELECT 1 FROM dbo.schema_migration WITH (UPDLOCK,HOLDLOCK) WHERE migration_id=N'20261221_unify_operations')
    THROW 51304, 'Unexpected database or operations already unified.', 1;
GO
:r .\check-operations.sql
CREATE TABLE [dbo].[web_login_challenge] (
    [challenge_id]     UNIQUEIDENTIFIER NOT NULL,
    [user_id]          UNIQUEIDENTIFIER NOT NULL,
    [issued_mcid]      NVARCHAR(64)         NULL,
    [login_code_hash]  NVARCHAR(256)    NOT NULL,
    [issued_at]        DATETIME2(3)     NOT NULL,
    [expires_at]       DATETIME2(3)     NOT NULL,
    [consumed_at]      DATETIME2(3)         NULL,
    [revoked_at]       DATETIME2(3)         NULL,
    [failed_attempts]  INT              NOT NULL CONSTRAINT [DF_web_login_challenge_failed_attempts] DEFAULT (0),
    [issued_by_server] NVARCHAR(100)    NOT NULL,
    [created_at]       DATETIME2(3)     NOT NULL,

    CONSTRAINT [PK_web_login_challenge] PRIMARY KEY CLUSTERED ([challenge_id]),
    CONSTRAINT [CK_web_login_challenge_hash_not_blank] CHECK (LEN(LTRIM(RTRIM([login_code_hash]))) > 0),
    CONSTRAINT [CK_web_login_challenge_server_not_blank] CHECK (LEN(LTRIM(RTRIM([issued_by_server]))) > 0),
    CONSTRAINT [CK_web_login_challenge_expiry] CHECK ([expires_at] > [issued_at]),
    CONSTRAINT [CK_web_login_challenge_failed_attempts] CHECK ([failed_attempts] >= 0)
);

CREATE UNIQUE NONCLUSTERED INDEX [UX_web_login_challenge_login_code_hash]
    ON [dbo].[web_login_challenge] ([login_code_hash]);

CREATE NONCLUSTERED INDEX [IX_web_login_challenge_user_expires]
    ON [dbo].[web_login_challenge] ([user_id], [expires_at]);

CREATE NONCLUSTERED INDEX [IX_web_login_challenge_expires_at]
    ON [dbo].[web_login_challenge] ([expires_at], [challenge_id]);

CREATE TABLE [dbo].[release_note] (
    [release_note_id]   UNIQUEIDENTIFIER NOT NULL,
    [slug]              NVARCHAR(80)     NOT NULL,
    [version]           NVARCHAR(64)     NOT NULL,
    [title]             NVARCHAR(200)    NOT NULL,
    [summary]           NVARCHAR(500)    NOT NULL,
    [release_url]       NVARCHAR(512)    NOT NULL,
    [source_path]       NVARCHAR(260)    NOT NULL,
    [content_sha256]    NVARCHAR(64)     NOT NULL,
    [published_at_utc]  DATETIME2(3)     NOT NULL,
    [is_published]      BIT              NOT NULL,
    [notify_discord]    BIT              NOT NULL,
    [created_at_utc]    DATETIME2(3)     NOT NULL,
    [updated_at_utc]    DATETIME2(3)     NOT NULL,

    CONSTRAINT [PK_release_note] PRIMARY KEY CLUSTERED ([release_note_id]),
    CONSTRAINT [CK_release_note_slug_not_blank] CHECK (LEN(LTRIM(RTRIM([slug]))) > 0),
    CONSTRAINT [CK_release_note_url_not_blank] CHECK (LEN(LTRIM(RTRIM([release_url]))) > 0),
    CONSTRAINT [CK_release_note_sha256] CHECK ([content_sha256] LIKE N'[0-9A-Fa-f]' + REPLICATE(N'[0-9A-Fa-f]', 63))
);

CREATE UNIQUE NONCLUSTERED INDEX [UX_release_note_slug]
    ON [dbo].[release_note] ([slug]);

CREATE NONCLUSTERED INDEX [IX_release_note_published_at]
    ON [dbo].[release_note] ([is_published], [published_at_utc]);

-- ============================================================
-- ManagementDB\dbo.release_notification_outbox.md
-- ============================================================

CREATE TABLE [dbo].[release_notification_outbox] (
    [outbox_id]            UNIQUEIDENTIFIER NOT NULL,
    [release_note_id]      UNIQUEIDENTIFIER NOT NULL,
    [channel]              NVARCHAR(50)     NOT NULL,
    [status]               INT              NOT NULL CONSTRAINT [DF_release_notification_outbox_status] DEFAULT (0),
    [attempt_count]        INT              NOT NULL CONSTRAINT [DF_release_notification_outbox_attempt_count] DEFAULT (0),
    [next_attempt_at_utc]  DATETIME2(3)     NOT NULL,
    [lease_until_utc]      DATETIME2(3)         NULL,
    [lease_token]          UNIQUEIDENTIFIER     NULL,
    [sent_at_utc]          DATETIME2(3)         NULL,
    [discord_message_id]   NVARCHAR(64)         NULL,
    [last_error]           NVARCHAR(2000)        NULL,
    [created_at_utc]       DATETIME2(3)     NOT NULL,
    [updated_at_utc]       DATETIME2(3)     NOT NULL,

    CONSTRAINT [PK_release_notification_outbox] PRIMARY KEY CLUSTERED ([outbox_id]),
    CONSTRAINT [FK_release_notification_outbox_note] FOREIGN KEY ([release_note_id])
        REFERENCES [dbo].[release_note] ([release_note_id]) ON DELETE CASCADE ON UPDATE NO ACTION,
    CONSTRAINT [CK_release_notification_outbox_channel_not_blank] CHECK (LEN(LTRIM(RTRIM([channel]))) > 0),
    CONSTRAINT [CK_release_notification_outbox_status] CHECK ([status] IN (0, 1, 2, 3)),
    CONSTRAINT [CK_release_notification_outbox_attempt_count] CHECK ([attempt_count] >= 0)
);

CREATE UNIQUE NONCLUSTERED INDEX [UX_release_notification_outbox_note_channel]
    ON [dbo].[release_notification_outbox] ([release_note_id], [channel]);

CREATE NONCLUSTERED INDEX [IX_release_notification_outbox_due]
    ON [dbo].[release_notification_outbox] ([channel], [status], [next_attempt_at_utc]);
GO
INSERT dbo.[release_note] ([release_note_id], [slug], [version], [title], [summary], [release_url], [source_path], [content_sha256], [published_at_utc], [is_published], [notify_discord], [created_at_utc], [updated_at_utc])
SELECT [release_note_id], [slug], [version], [title], [summary], [release_url], [source_path], [content_sha256], [published_at_utc], [is_published], [notify_discord], [created_at_utc], [updated_at_utc] FROM [AstralRecord].dbo.[release_note];
IF (SELECT COUNT_BIG(*) FROM dbo.[release_note]) <> (SELECT COUNT_BIG(*) FROM [AstralRecord].dbo.[release_note])
    THROW 51306, '[release_note] row count mismatch.', 1;
INSERT dbo.[release_notification_outbox] ([outbox_id], [release_note_id], [channel], [status], [attempt_count], [next_attempt_at_utc], [lease_until_utc], [lease_token], [sent_at_utc], [discord_message_id], [last_error], [created_at_utc], [updated_at_utc])
SELECT [outbox_id], [release_note_id], [channel], [status], [attempt_count], [next_attempt_at_utc], [lease_until_utc], [lease_token], [sent_at_utc], [discord_message_id], [last_error], [created_at_utc], [updated_at_utc] FROM [AstralRecord].dbo.[release_notification_outbox];
IF (SELECT COUNT_BIG(*) FROM dbo.[release_notification_outbox]) <> (SELECT COUNT_BIG(*) FROM [AstralRecord].dbo.[release_notification_outbox])
    THROW 51306, '[release_notification_outbox] row count mismatch.', 1;
-- 有効なワンタイムコードだけを移す。重複 ID / ハッシュは一意制約により全体をロールバックする。
INSERT dbo.web_login_challenge
    (challenge_id,user_id,issued_mcid,login_code_hash,issued_at,expires_at,consumed_at,revoked_at,failed_attempts,issued_by_server,created_at)
SELECT c.challenge_id,c.user_id,u.mcid,c.login_code_hash,c.issued_at,c.expires_at,c.consumed_at,c.revoked_at,c.failed_attempts,c.issued_by_server,c.created_at
FROM [AstralRecord].dbo.web_login_challenge c JOIN [AstralRecord].dbo.[user] u ON u.uuid=c.user_id
WHERE u.is_deleted=0 AND c.consumed_at IS NULL AND c.revoked_at IS NULL AND c.expires_at>SYSUTCDATETIME();
INSERT dbo.web_login_challenge
    (challenge_id,user_id,issued_mcid,login_code_hash,issued_at,expires_at,consumed_at,revoked_at,failed_attempts,issued_by_server,created_at)
SELECT c.challenge_id,c.user_id,u.mcid,c.login_code_hash,c.issued_at,c.expires_at,c.consumed_at,c.revoked_at,c.failed_attempts,c.issued_by_server,c.created_at
FROM [AstralRecord_Dev].dbo.web_login_challenge c JOIN [AstralRecord_Dev].dbo.[user] u ON u.uuid=c.user_id
WHERE u.is_deleted=0 AND c.consumed_at IS NULL AND c.revoked_at IS NULL AND c.expires_at>SYSUTCDATETIME();
GO
:setvar Game "AstralRecord"
:setvar Legacy "ManagementDB"
:r ..\migrate-game\install-game-operations.sql
:setvar Game "AstralRecord_Dev"
:setvar Legacy "ManagementDB_Dev"
:r ..\migrate-game\install-game-operations.sql
USE [ManagementDB];
GO
INSERT dbo.schema_migration(migration_id) VALUES(N'20261221_unify_operations');
COMMIT;
GO
