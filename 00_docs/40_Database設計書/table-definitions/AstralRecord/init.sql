-- ============================================================
-- AstralRecord initialization script
-- Generated from 00_docs/40_Database設計書/table-definitions
-- ============================================================

USE [master];
GO

IF DB_ID(N'AstralRecord') IS NULL
BEGIN
    CREATE DATABASE [AstralRecord];
END
GO

USE [AstralRecord];
GO

-- ============================================================
-- AstralRecord\dbo.user.md
-- ============================================================

-- STEP 1: dbo.user は account_id を NULL 許容で作成
CREATE TABLE [dbo].[user] (
    [uuid]             UNIQUEIDENTIFIER  NOT NULL,
    [mcid]             NVARCHAR(20)      NOT NULL,
    [join_date]        DATETIME2(3)      NOT NULL,
    [last_join_date]   DATETIME2(3)      NOT NULL,
    [global_ip]        NVARCHAR(45)      NOT NULL,
    [account_id]       UNIQUEIDENTIFIER      NULL,  -- 初回 INSERT 時は NULL、account 作成後に UPDATE
    [ban_indefinite]   BIT               NOT NULL  CONSTRAINT [DF_user_ban_indefinite]  DEFAULT (0),
    [ban_date]         DATETIME2(0)          NULL,
    [kick_ip]          BIT               NOT NULL  CONSTRAINT [DF_user_kick_ip]          DEFAULT (1),
    [permission]       INT               NOT NULL  CONSTRAINT [DF_user_permission]        DEFAULT (0),
    [created_at]       DATETIME2(3)      NOT NULL,
    [updated_at]       DATETIME2(3)      NOT NULL,
    [created_by]       UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]       UNIQUEIDENTIFIER  NOT NULL,
    [is_deleted]       BIT               NOT NULL  CONSTRAINT [DF_user_is_deleted]       DEFAULT (0),

    CONSTRAINT [PK_user] PRIMARY KEY CLUSTERED ([uuid]),
    CONSTRAINT [CK_user_permission] CHECK ([permission] IN (0, 99))
);
GO

CREATE NONCLUSTERED INDEX [IX_user_uuid]
    ON [dbo].[user] ([uuid]);
GO

CREATE NONCLUSTERED INDEX [IX_user_global_ip]
    ON [dbo].[user] ([global_ip]);
GO

-- STEP 3: dbo.account 作成後にインデックスを追加
CREATE NONCLUSTERED INDEX [IX_user_account_id]
    ON [dbo].[user] ([account_id]);
GO

-- ============================================================
-- AstralRecord\dbo.user_setting.md
-- ============================================================

CREATE TABLE [dbo].[user_setting] (
    [user_setting_id]    UNIQUEIDENTIFIER  NOT NULL,
    [user_id]            UNIQUEIDENTIFIER  NOT NULL,
    [setting_key]        NVARCHAR(100)     NOT NULL,
    [setting_value_json] NVARCHAR(MAX)     NOT NULL,
    [version]            INT               NOT NULL  CONSTRAINT [DF_user_setting_version]    DEFAULT (1),
    [created_at]         DATETIME2(3)      NOT NULL,
    [updated_at]         DATETIME2(3)      NOT NULL,
    [created_by]         UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]         UNIQUEIDENTIFIER  NOT NULL,
    [is_deleted]         BIT               NOT NULL  CONSTRAINT [DF_user_setting_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_user_setting] PRIMARY KEY CLUSTERED ([user_setting_id]),
    CONSTRAINT [FK_user_setting_user] FOREIGN KEY ([user_id])
        REFERENCES [dbo].[user] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_user_setting_setting_key_not_blank] CHECK (LEN(LTRIM(RTRIM([setting_key]))) > 0),
    CONSTRAINT [CK_user_setting_value_json] CHECK (ISJSON([setting_value_json]) = 1),
    CONSTRAINT [CK_user_setting_version] CHECK ([version] >= 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_user_setting_user_id]
    ON [dbo].[user_setting] ([user_id]);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_user_setting_user_key_active]
    ON [dbo].[user_setting] ([user_id], [setting_key])
    WHERE [is_deleted] = 0;
GO

CREATE NONCLUSTERED INDEX [IX_user_setting_is_deleted]
    ON [dbo].[user_setting] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.player_mail_state.md
-- ============================================================

CREATE TABLE [dbo].[player_mail_state] (
    [player_mail_state_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]           UNIQUEIDENTIFIER NOT NULL,
    [mail_id]              NVARCHAR(100)    NOT NULL,
    [is_read]              BIT              NOT NULL CONSTRAINT [DF_player_mail_state_is_read] DEFAULT (0),
    [read_at]              DATETIME2(3)         NULL,
    [version]              INT              NOT NULL CONSTRAINT [DF_player_mail_state_version] DEFAULT (1),
    [created_at]           DATETIME2(3)     NOT NULL,
    [updated_at]           DATETIME2(3)     NOT NULL,
    [created_by]           UNIQUEIDENTIFIER NOT NULL,
    [updated_by]           UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]           BIT              NOT NULL CONSTRAINT [DF_player_mail_state_is_deleted] DEFAULT (0),
    [deleted_at]           DATETIME2(3)         NULL,

    CONSTRAINT [PK_player_mail_state] PRIMARY KEY CLUSTERED ([player_mail_state_id]),
    CONSTRAINT [CK_player_mail_state_mail_id_not_blank] CHECK (LEN(LTRIM(RTRIM([mail_id]))) > 0),
    CONSTRAINT [CK_player_mail_state_version] CHECK ([version] >= 1)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_player_mail_state_account_mail]
    ON [dbo].[player_mail_state] ([account_id], [mail_id]);
GO

CREATE NONCLUSTERED INDEX [IX_player_mail_state_account_id]
    ON [dbo].[player_mail_state] ([account_id]);
GO

CREATE NONCLUSTERED INDEX [IX_player_mail_state_mail_id]
    ON [dbo].[player_mail_state] ([mail_id]);
GO

CREATE NONCLUSTERED INDEX [IX_player_mail_state_is_deleted]
    ON [dbo].[player_mail_state] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.player_mail_delivery.md
-- ============================================================

CREATE TABLE [dbo].[player_mail_delivery] (
    [player_mail_delivery_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]              UNIQUEIDENTIFIER NOT NULL,
    [mail_id]                 NVARCHAR(128)    NOT NULL,
    [payload_json]            NVARCHAR(MAX)    NOT NULL,
    [version]                 INT              NOT NULL CONSTRAINT [DF_player_mail_delivery_version] DEFAULT (1),
    [created_at]              DATETIME2(3)     NOT NULL,
    [updated_at]              DATETIME2(3)     NOT NULL,
    [created_by]              UNIQUEIDENTIFIER NOT NULL,
    [updated_by]              UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]              BIT              NOT NULL CONSTRAINT [DF_player_mail_delivery_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_player_mail_delivery] PRIMARY KEY CLUSTERED ([player_mail_delivery_id]),
    CONSTRAINT [CK_player_mail_delivery_mail_id_not_blank] CHECK (LEN(LTRIM(RTRIM([mail_id]))) > 0),
    CONSTRAINT [CK_player_mail_delivery_payload_json] CHECK (ISJSON([payload_json]) = 1),
    CONSTRAINT [CK_player_mail_delivery_version] CHECK ([version] >= 1)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_player_mail_delivery_account_mail]
    ON [dbo].[player_mail_delivery] ([account_id], [mail_id]);
GO

CREATE NONCLUSTERED INDEX [IX_player_mail_delivery_account_id]
    ON [dbo].[player_mail_delivery] ([account_id]);
GO

CREATE NONCLUSTERED INDEX [IX_player_mail_delivery_is_deleted]
    ON [dbo].[player_mail_delivery] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.account.md
-- ============================================================

CREATE TABLE [dbo].[account] (
    [uuid]           UNIQUEIDENTIFIER  NOT NULL,
    [user_id]        UNIQUEIDENTIFIER  NOT NULL,
    [account_name]   NVARCHAR(50)      NOT NULL,
    [slot_index]     INT               NOT NULL,
    [is_active]      BIT               NOT NULL  CONSTRAINT [DF_account_is_active]   DEFAULT (0),
    [mode]           TINYINT           NOT NULL  CONSTRAINT [DF_account_mode]         DEFAULT (0),
    [menu_shortcuts_json] NVARCHAR(MAX) NOT NULL  CONSTRAINT [DF_account_menu_shortcuts_json] DEFAULT (N'["STATUS","NONE","INVENTORY_CURRENCY","EQUIPMENT_GUI"]'),
    [level]          INT               NOT NULL  CONSTRAINT [DF_account_level]        DEFAULT (1),
    [total_experience] BIGINT          NOT NULL  CONSTRAINT [DF_account_total_experience] DEFAULT (0),
    [play_time_seconds] BIGINT         NOT NULL  CONSTRAINT [DF_account_play_time_seconds] DEFAULT (0),
    [selected_hotbar_slot] INT NOT NULL CONSTRAINT [DF_account_selected_hotbar_slot] DEFAULT (0),
    [view_yaw] REAL NOT NULL CONSTRAINT [DF_account_view_yaw] DEFAULT (0),
    [view_pitch] REAL NOT NULL CONSTRAINT [DF_account_view_pitch] DEFAULT (0),
    [controls_version] INT NOT NULL CONSTRAINT [DF_account_controls_version] DEFAULT (0),
    [highest_level]  INT               NOT NULL  CONSTRAINT [DF_account_highest_level] DEFAULT (1),
    [rebirth_original_level] INT       NULL,
    [rebirth_experience_remainder] SMALLINT NOT NULL CONSTRAINT [DF_account_rebirth_experience_remainder] DEFAULT (0),
    [class_id]       NVARCHAR(100)     NOT NULL  CONSTRAINT [DF_account_class_id]      DEFAULT (N'adventurer'),
    [class_level]    INT               NOT NULL  CONSTRAINT [DF_account_class_level]   DEFAULT (1),
    [class_experience] BIGINT          NOT NULL  CONSTRAINT [DF_account_class_experience] DEFAULT (0),
    [progress_version] INT             NOT NULL  CONSTRAINT [DF_account_progress_version] DEFAULT (1),
    [created_at]     DATETIME2(3)      NOT NULL,
    [updated_at]     DATETIME2(3)      NOT NULL,
    [created_by]     UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]     UNIQUEIDENTIFIER  NOT NULL,
    [is_deleted]     BIT               NOT NULL  CONSTRAINT [DF_account_is_deleted]  DEFAULT (0),

    [account_name_normalized] AS (CONVERT(NVARCHAR(50), LOWER([account_name]))) PERSISTED,

    CONSTRAINT [PK_account] PRIMARY KEY CLUSTERED ([uuid]),
    CONSTRAINT [FK_account_user] FOREIGN KEY ([user_id])
        REFERENCES [dbo].[user] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_mode] CHECK ([mode] IN (0, 2)),
    CONSTRAINT [CK_account_menu_shortcuts_json] CHECK (ISJSON([menu_shortcuts_json]) = 1),
    CONSTRAINT [CK_account_level] CHECK ([level] >= 1),
    CONSTRAINT [CK_account_total_experience] CHECK ([total_experience] >= 0),
    CONSTRAINT [CK_account_play_time_seconds] CHECK ([play_time_seconds] >= 0),
    CONSTRAINT [CK_account_controls] CHECK ([selected_hotbar_slot] BETWEEN 0 AND 8 AND [view_yaw] >= -180 AND [view_yaw] < 180 AND [view_pitch] BETWEEN -90 AND 90 AND [controls_version] >= 0),
    CONSTRAINT [CK_account_highest_level] CHECK ([highest_level] >= [level]),
    CONSTRAINT [CK_account_rebirth_original_level] CHECK ([rebirth_original_level] IS NULL OR ([rebirth_original_level] >= 2 AND [rebirth_original_level] > [level] AND [rebirth_original_level] <= [highest_level])),
    CONSTRAINT [CK_account_rebirth_experience_remainder] CHECK ([rebirth_experience_remainder] BETWEEN 0 AND 99 AND ([rebirth_original_level] IS NOT NULL OR [rebirth_experience_remainder] = 0)),
    CONSTRAINT [CK_account_class_id_not_blank] CHECK (LEN(LTRIM(RTRIM([class_id]))) > 0),
    CONSTRAINT [CK_account_class_level] CHECK ([class_level] >= 1),
    CONSTRAINT [CK_account_class_experience] CHECK ([class_experience] >= 0),
    CONSTRAINT [CK_account_progress_version] CHECK ([progress_version] >= 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_account_user_id]
    ON [dbo].[account] ([user_id]);
GO

CREATE NONCLUSTERED INDEX [IX_account_is_deleted]
    ON [dbo].[account] ([is_deleted]);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_user_slot_active]
    ON [dbo].[account] ([user_id], [slot_index])
    WHERE [is_deleted] = 0;
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_account_name_active]
    ON [dbo].[account] ([account_name_normalized])
    WHERE [is_deleted] = 0;
GO

ALTER TABLE [dbo].[player_mail_state]
    ADD CONSTRAINT [FK_player_mail_state_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION ON UPDATE NO ACTION;
GO

ALTER TABLE [dbo].[player_mail_delivery]
    ADD CONSTRAINT [FK_player_mail_delivery_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION ON UPDATE NO ACTION;
GO

-- ============================================================
-- AstralRecord\dbo.account_delete_receipt.md
-- ============================================================

CREATE TABLE [dbo].[account_delete_receipt] (
    [deleted_account_id]  UNIQUEIDENTIFIER NOT NULL,
    [user_id]             UNIQUEIDENTIFIER NOT NULL,
    [deleted_slot_index]  INT              NOT NULL,
    [selected_account_id] UNIQUEIDENTIFIER NOT NULL,
    [created_replacement] BIT              NOT NULL,
    [deleted_by]          UNIQUEIDENTIFIER NOT NULL,
    [completed_at]        DATETIME2(3)     NOT NULL,

    CONSTRAINT [PK_account_delete_receipt] PRIMARY KEY CLUSTERED ([deleted_account_id]),
    CONSTRAINT [FK_account_delete_receipt_deleted_account] FOREIGN KEY ([deleted_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_account_delete_receipt_user] FOREIGN KEY ([user_id])
        REFERENCES [dbo].[user] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_account_delete_receipt_selected_account] FOREIGN KEY ([selected_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION
);
GO

CREATE NONCLUSTERED INDEX [IX_account_delete_receipt_user_completed]
    ON [dbo].[account_delete_receipt] ([user_id], [completed_at]);
GO

-- ============================================================
-- AstralRecord\dbo.player_state_snapshot.md
-- ============================================================

CREATE TABLE [dbo].[player_state_snapshot] (
    [snapshot_id]      UNIQUEIDENTIFIER NOT NULL,
    [account_id]       UNIQUEIDENTIFIER NOT NULL,
    [request_hash]     CHAR(64)         NOT NULL,
    [ack_payload_json] NVARCHAR(MAX)    NOT NULL,
    [created_at]       DATETIME2(3)     NOT NULL,
    [completed_at]     DATETIME2(3)     NOT NULL,
    [created_by]       UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_player_state_snapshot] PRIMARY KEY CLUSTERED ([snapshot_id]),
    CONSTRAINT [FK_player_state_snapshot_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [CK_player_state_snapshot_request_hash]
        CHECK ([request_hash] LIKE '[0-9A-Fa-f]' + REPLICATE('[0-9A-Fa-f]', 63)),
    CONSTRAINT [CK_player_state_snapshot_ack_payload_json]
        CHECK (ISJSON([ack_payload_json]) = 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_player_state_snapshot_account_completed]
    ON [dbo].[player_state_snapshot] ([account_id], [completed_at]);
GO

-- ============================================================
-- AstralRecord\dbo.account_class_progress.md
-- ============================================================

CREATE TABLE [dbo].[account_class_progress] (
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [class_id]   NVARCHAR(100)    NOT NULL,
    [level]      INT              NOT NULL CONSTRAINT [DF_account_class_progress_level] DEFAULT (1),
    [experience] BIGINT           NOT NULL CONSTRAINT [DF_account_class_progress_experience] DEFAULT (0),
    [updated_at] DATETIME2(3)     NOT NULL,
    [updated_by] UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_account_class_progress] PRIMARY KEY CLUSTERED ([account_id], [class_id]),
    CONSTRAINT [FK_account_class_progress_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_class_progress_class_id_not_blank]
        CHECK (LEN(LTRIM(RTRIM([class_id]))) > 0),
    CONSTRAINT [CK_account_class_progress_level] CHECK ([level] >= 1),
    CONSTRAINT [CK_account_class_progress_experience] CHECK ([experience] >= 0)
);
GO

CREATE NONCLUSTERED INDEX [IX_account_class_progress_class_id]
    ON [dbo].[account_class_progress] ([class_id]);
GO

-- ============================================================
-- AstralRecord\dbo.account_learned_skill.md
-- ============================================================

CREATE TABLE [dbo].[account_learned_skill] (
    [learned_skill_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]       UNIQUEIDENTIFIER NOT NULL,
    [skill_id]         NVARCHAR(128)    NOT NULL,
    [level]            INT              NOT NULL CONSTRAINT [DF_account_learned_skill_level] DEFAULT (1),
    [version]          INT              NOT NULL CONSTRAINT [DF_account_learned_skill_version] DEFAULT (1),
    [created_at]       DATETIME2(3)     NOT NULL,
    [updated_at]       DATETIME2(3)     NOT NULL,
    [created_by]       UNIQUEIDENTIFIER NOT NULL,
    [updated_by]       UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]       BIT              NOT NULL CONSTRAINT [DF_account_learned_skill_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_account_learned_skill] PRIMARY KEY CLUSTERED ([learned_skill_id]),
    CONSTRAINT [FK_account_learned_skill_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_learned_skill_skill_id_not_blank] CHECK (LEN(LTRIM(RTRIM([skill_id]))) > 0),
    CONSTRAINT [CK_account_learned_skill_level] CHECK ([level] >= 1),
    CONSTRAINT [CK_account_learned_skill_version] CHECK ([version] >= 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_account_learned_skill_account_skill]
    ON [dbo].[account_learned_skill] ([account_id], [skill_id], [is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.account_learned_skill_operation.md
-- ============================================================

CREATE TABLE [dbo].[account_learned_skill_operation] (
    [operation_id]        UNIQUEIDENTIFIER NOT NULL,
    [account_id]          UNIQUEIDENTIFIER NOT NULL,
    [operation_type]      NVARCHAR(32)     NOT NULL,
    [request_hash]        CHAR(64)         NOT NULL,
    [result_payload_json] NVARCHAR(MAX)    NOT NULL,
    [created_at]          DATETIME2(3)     NOT NULL,
    [completed_at]        DATETIME2(3)     NOT NULL,
    [created_by]          UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_account_learned_skill_operation] PRIMARY KEY CLUSTERED ([operation_id]),
    CONSTRAINT [CK_account_learned_skill_operation_result_payload_json]
        CHECK (ISJSON([result_payload_json]) = 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_account_learned_skill_operation_account_created_at]
    ON [dbo].[account_learned_skill_operation] ([account_id], [created_at]);
GO

-- ============================================================
-- AstralRecord\dbo.schema_migration.md
-- ============================================================

CREATE TABLE [dbo].[schema_migration] (
    [migration_id]  NVARCHAR(128) NOT NULL,
    [file_name]     NVARCHAR(260) NOT NULL,
    [script_sha256] CHAR(64)      NOT NULL,
    [applied_at]    DATETIME2(3)  NOT NULL CONSTRAINT [DF_schema_migration_applied_at] DEFAULT (SYSUTCDATETIME()),

    CONSTRAINT [PK_schema_migration] PRIMARY KEY CLUSTERED ([migration_id]),
    CONSTRAINT [CK_schema_migration_script_sha256]
        CHECK ([script_sha256] LIKE '[0-9A-Fa-f]' + REPLICATE('[0-9A-Fa-f]', 63))
);
GO

-- ============================================================
-- AstralRecord\dbo.account_learned_skill_sigil.md
-- ============================================================

CREATE TABLE [dbo].[account_learned_skill_sigil] (
    [learned_skill_sigil_id] UNIQUEIDENTIFIER NOT NULL,
    [learned_skill_id]       UNIQUEIDENTIFIER NOT NULL,
    [sigil_id]               NVARCHAR(128)    NOT NULL,
    [equip_group_id]         NVARCHAR(128)    NOT NULL,
    [slot_index]             INT              NOT NULL,
    [created_at]             DATETIME2(3)     NOT NULL,
    [updated_at]             DATETIME2(3)     NOT NULL,
    [created_by]             UNIQUEIDENTIFIER NOT NULL,
    [updated_by]             UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]             BIT              NOT NULL CONSTRAINT [DF_account_learned_skill_sigil_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_account_learned_skill_sigil] PRIMARY KEY CLUSTERED ([learned_skill_sigil_id]),
    CONSTRAINT [FK_account_learned_skill_sigil_skill] FOREIGN KEY ([learned_skill_id])
        REFERENCES [dbo].[account_learned_skill] ([learned_skill_id]) ON DELETE CASCADE ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_learned_skill_sigil_id_not_blank] CHECK (LEN(LTRIM(RTRIM([sigil_id]))) > 0),
    CONSTRAINT [CK_account_learned_skill_sigil_group_not_blank] CHECK (LEN(LTRIM(RTRIM([equip_group_id]))) > 0),
    CONSTRAINT [CK_account_learned_skill_sigil_slot] CHECK ([slot_index] >= 0)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_learned_skill_sigil_group]
    ON [dbo].[account_learned_skill_sigil] ([learned_skill_id], [equip_group_id])
    WHERE [is_deleted] = 0;
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_learned_skill_sigil_slot]
    ON [dbo].[account_learned_skill_sigil] ([learned_skill_id], [slot_index])
    WHERE [is_deleted] = 0;
GO

-- 既存 account の現在クラス進行度をクラス別進行度の初期値として引き継ぐ。
INSERT INTO [dbo].[account_class_progress] (
    [account_id], [class_id], [level], [experience], [updated_at], [updated_by]
)
SELECT
    [uuid], [class_id], [class_level], [class_experience], [updated_at], [updated_by]
FROM [dbo].[account];
GO

-- ============================================================
-- AstralRecord\dbo.account_guide_step_progress.md
-- ============================================================

CREATE TABLE [dbo].[account_guide_step_progress] (
    [account_guide_step_progress_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]                     UNIQUEIDENTIFIER NOT NULL,
    [guide_id]                       NVARCHAR(100)    NOT NULL,
    [step_id]                        NVARCHAR(100)    NOT NULL,
    [completed_at]                   DATETIME2(3)     NOT NULL,
    [created_at]                     DATETIME2(3)     NOT NULL,
    [created_by]                     UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_account_guide_step_progress] PRIMARY KEY CLUSTERED ([account_guide_step_progress_id]),
    CONSTRAINT [FK_account_guide_step_progress_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_guide_step_progress_guide_id_not_blank]
        CHECK (LEN(LTRIM(RTRIM([guide_id]))) > 0),
    CONSTRAINT [CK_account_guide_step_progress_step_id_not_blank]
        CHECK (LEN(LTRIM(RTRIM([step_id]))) > 0)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_guide_step_progress_account_guide_step]
    ON [dbo].[account_guide_step_progress] ([account_id], [guide_id], [step_id]);
GO

CREATE NONCLUSTERED INDEX [IX_account_guide_step_progress_account_completed]
    ON [dbo].[account_guide_step_progress] ([account_id], [completed_at]);
GO

-- ============================================================
-- AstralRecord\dbo.account_guide_completion_reward.md
-- ============================================================

CREATE TABLE [dbo].[account_guide_completion_reward] (
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [guide_id] NVARCHAR(100) NOT NULL CONSTRAINT [DF_account_guide_completion_reward_guide_id] DEFAULT (N'beginner_onboarding'),
    [mail_id] NVARCHAR(128) NULL,
    [claimed_at] DATETIME2(3) NOT NULL,
    [claimed_by] UNIQUEIDENTIFIER NOT NULL,
    [inherited_from_account_id] UNIQUEIDENTIFIER NULL,
    CONSTRAINT [PK_account_guide_completion_reward] PRIMARY KEY CLUSTERED ([account_id], [guide_id]),
    CONSTRAINT [FK_account_guide_completion_reward_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_guide_completion_reward_mail] CHECK ([mail_id] IS NULL OR LEN(LTRIM(RTRIM([mail_id]))) > 0),
    CONSTRAINT [CK_account_guide_completion_reward_origin] CHECK (([mail_id] IS NULL AND [inherited_from_account_id] IS NOT NULL) OR ([mail_id] IS NOT NULL AND [inherited_from_account_id] IS NULL))
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_guide_completion_reward_mail]
    ON [dbo].[account_guide_completion_reward] ([mail_id]) WHERE [mail_id] IS NOT NULL;
GO

-- ============================================================
-- 旧 20261202_item_data_retention 移行との互換用空表。API の発行・消費・期限切れ削除は ManagementDB のみ。
-- ============================================================

CREATE TABLE [dbo].[web_login_challenge] (
    [challenge_id]     UNIQUEIDENTIFIER NOT NULL,
    [user_id]          UNIQUEIDENTIFIER NOT NULL,
    [login_code_hash]  NVARCHAR(256)    NOT NULL,
    [issued_at]        DATETIME2(3)     NOT NULL,
    [expires_at]       DATETIME2(3)     NOT NULL,
    [consumed_at]      DATETIME2(3)         NULL,
    [revoked_at]       DATETIME2(3)         NULL,
    [failed_attempts]  INT              NOT NULL CONSTRAINT [DF_web_login_challenge_failed_attempts] DEFAULT (0),
    [issued_by_server] NVARCHAR(100)    NOT NULL,
    [created_at]       DATETIME2(3)     NOT NULL,

    CONSTRAINT [PK_web_login_challenge] PRIMARY KEY CLUSTERED ([challenge_id]),
    CONSTRAINT [FK_web_login_challenge_user] FOREIGN KEY ([user_id])
        REFERENCES [dbo].[user] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_web_login_challenge_hash_not_blank] CHECK (LEN(LTRIM(RTRIM([login_code_hash]))) > 0),
    CONSTRAINT [CK_web_login_challenge_server_not_blank] CHECK (LEN(LTRIM(RTRIM([issued_by_server]))) > 0),
    CONSTRAINT [CK_web_login_challenge_expiry] CHECK ([expires_at] > [issued_at]),
    CONSTRAINT [CK_web_login_challenge_failed_attempts] CHECK ([failed_attempts] >= 0)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_web_login_challenge_login_code_hash]
    ON [dbo].[web_login_challenge] ([login_code_hash]);
GO

CREATE NONCLUSTERED INDEX [IX_web_login_challenge_user_expires]
    ON [dbo].[web_login_challenge] ([user_id], [expires_at]);
GO

CREATE NONCLUSTERED INDEX [IX_web_login_challenge_expires_at]
    ON [dbo].[web_login_challenge] ([expires_at], [challenge_id]);
GO

-- ============================================================
-- AstralRecord\dbo.skill_bind_preset.md
-- ============================================================

CREATE TABLE [dbo].[skill_bind_preset] (
    [skill_bind_preset_id]    UNIQUEIDENTIFIER  NOT NULL,
    [account_id]              UNIQUEIDENTIFIER  NOT NULL,
    [preset_index]            INT               NOT NULL,
    [active_skill_slots_json]  NVARCHAR(MAX)     NOT NULL  CONSTRAINT [DF_skill_bind_preset_active_slots_json]  DEFAULT (N'[]'),
    [left_click_skill_id]      NVARCHAR(128)     NULL      CONSTRAINT [DF_skill_bind_preset_left_click_skill_id] DEFAULT (N'__weapon_normal_attack__'),
    [passive_skill_slots_json] NVARCHAR(MAX)     NOT NULL  CONSTRAINT [DF_skill_bind_preset_passive_slots_json] DEFAULT (N'[]'),
    [is_unlocked]             BIT               NOT NULL  CONSTRAINT [DF_skill_bind_preset_is_unlocked] DEFAULT (0),
    [is_selected]             BIT               NOT NULL  CONSTRAINT [DF_skill_bind_preset_is_selected] DEFAULT (0),
    [version]                 INT               NOT NULL  CONSTRAINT [DF_skill_bind_preset_version]     DEFAULT (1),
    [created_at]              DATETIME2(3)      NOT NULL,
    [updated_at]              DATETIME2(3)      NOT NULL,
    [created_by]              UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]              UNIQUEIDENTIFIER  NOT NULL,
    [is_deleted]              BIT               NOT NULL  CONSTRAINT [DF_skill_bind_preset_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_skill_bind_preset] PRIMARY KEY CLUSTERED ([skill_bind_preset_id]),
    CONSTRAINT [FK_skill_bind_preset_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_skill_bind_preset_index] CHECK ([preset_index] BETWEEN 1 AND 9),
    CONSTRAINT [CK_skill_bind_preset_active_slots_json] CHECK (ISJSON([active_skill_slots_json]) = 1),
    CONSTRAINT [CK_skill_bind_preset_passive_slots_json] CHECK (ISJSON([passive_skill_slots_json]) = 1),
    CONSTRAINT [CK_skill_bind_preset_version] CHECK ([version] >= 1)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_skill_bind_preset_account_preset]
    ON [dbo].[skill_bind_preset] ([account_id], [preset_index])
    WHERE [is_deleted] = 0;
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_skill_bind_preset_account_selected]
    ON [dbo].[skill_bind_preset] ([account_id])
    WHERE [is_deleted] = 0 AND [is_selected] = 1;
GO

CREATE NONCLUSTERED INDEX [IX_skill_bind_preset_account_id]
    ON [dbo].[skill_bind_preset] ([account_id]);
GO

CREATE NONCLUSTERED INDEX [IX_skill_bind_preset_is_deleted]
    ON [dbo].[skill_bind_preset] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.account_skilltree_state.md
-- ============================================================

CREATE TABLE [dbo].[account_skilltree_state] (
    [account_skilltree_state_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]                 UNIQUEIDENTIFIER NOT NULL,
    [version]                    INT              NOT NULL CONSTRAINT [DF_account_skilltree_state_version] DEFAULT (1),
    [created_at]                 DATETIME2(3)     NOT NULL,
    [updated_at]                 DATETIME2(3)     NOT NULL,
    [created_by]                 UNIQUEIDENTIFIER NOT NULL,
    [updated_by]                 UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]                 BIT              NOT NULL CONSTRAINT [DF_account_skilltree_state_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_account_skilltree_state] PRIMARY KEY CLUSTERED ([account_skilltree_state_id]),
    CONSTRAINT [FK_account_skilltree_state_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_skilltree_state_version] CHECK ([version] >= 1)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_skilltree_state_account]
    ON [dbo].[account_skilltree_state] ([account_id])
    WHERE [is_deleted] = 0;
GO

CREATE NONCLUSTERED INDEX [IX_account_skilltree_state_is_deleted]
    ON [dbo].[account_skilltree_state] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.account_skilltree_unlocked_node.md
-- ============================================================

CREATE TABLE [dbo].[account_skilltree_unlocked_node] (
    [account_skilltree_unlocked_node_id] UNIQUEIDENTIFIER NOT NULL,
    [account_skilltree_state_id]         UNIQUEIDENTIFIER NOT NULL,
    [node_id]                            NVARCHAR(100)    NOT NULL,
    [consumed_class_id]                  NVARCHAR(100)    NULL,
    [selected_status]                    NVARCHAR(64)     NULL,
    [created_at]                         DATETIME2(3)     NOT NULL,
    [updated_at]                         DATETIME2(3)     NOT NULL,
    [created_by]                         UNIQUEIDENTIFIER NOT NULL,
    [updated_by]                         UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_account_skilltree_unlocked_node] PRIMARY KEY CLUSTERED ([account_skilltree_unlocked_node_id]),
    CONSTRAINT [FK_account_skilltree_unlocked_node_state] FOREIGN KEY ([account_skilltree_state_id])
        REFERENCES [dbo].[account_skilltree_state] ([account_skilltree_state_id])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_skilltree_unlocked_node_node_id_not_blank] CHECK (LEN(LTRIM(RTRIM([node_id]))) > 0),
    CONSTRAINT [CK_account_skilltree_unlocked_node_consumed_class_id_not_blank]
        CHECK ([consumed_class_id] IS NULL OR LEN(LTRIM(RTRIM([consumed_class_id]))) > 0)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_skilltree_unlocked_node_state_node]
    ON [dbo].[account_skilltree_unlocked_node] ([account_skilltree_state_id], [node_id]);
GO

CREATE NONCLUSTERED INDEX [IX_account_skilltree_unlocked_node_node_id]
    ON [dbo].[account_skilltree_unlocked_node] ([node_id]);
GO

CREATE NONCLUSTERED INDEX [IX_account_skilltree_unlocked_node_consumed_class]
    ON [dbo].[account_skilltree_unlocked_node] ([account_skilltree_state_id], [consumed_class_id])
    WHERE [consumed_class_id] IS NOT NULL;
GO

-- skilltree_definition_generation
CREATE TABLE [dbo].[skilltree_definition_generation] (
    [definition_generation_id] NVARCHAR(64) NOT NULL,
    [canonical_snapshot_json] NVARCHAR(MAX) NOT NULL,
    [created_at_utc] DATETIME2(3) NOT NULL,
    [patch_version] BIGINT NULL,
    [introduced_after_patch_version] BIGINT NOT NULL CONSTRAINT [DF_skilltree_definition_generation_introduced] DEFAULT(0),
    CONSTRAINT [CK_skilltree_definition_generation_introduced] CHECK ([introduced_after_patch_version] >= 0),
    CONSTRAINT [CK_skilltree_definition_generation_patch] CHECK ([patch_version] >= 0),
    CONSTRAINT [PK_skilltree_definition_generation] PRIMARY KEY CLUSTERED ([definition_generation_id]),
    CONSTRAINT [CK_skilltree_definition_generation_id] CHECK (LEN([definition_generation_id]) = 64),
    CONSTRAINT [CK_skilltree_definition_generation_snapshot_json] CHECK (ISJSON([canonical_snapshot_json]) = 1)
);
GO
CREATE UNIQUE INDEX [UX_skilltree_definition_generation_patch] ON [dbo].[skilltree_definition_generation] ([patch_version]) WHERE [patch_version] > 0;
GO

-- skilltree_server_runtime
CREATE TABLE [dbo].[skilltree_server_runtime] (
    [server_id] NVARCHAR(64) NOT NULL,
    [server_session_id] UNIQUEIDENTIFIER NOT NULL,
    [server_started_at_utc] DATETIME2(3) NOT NULL,
    [publication_revision] BIGINT NOT NULL,
    [plugin_version] NVARCHAR(100) NOT NULL,
    [compatibility_version] NVARCHAR(100) NOT NULL,
    [definition_generation_id] NVARCHAR(64) NOT NULL,
    [ready] BIT NOT NULL,
    [web_server_boost_ready] BIT NOT NULL CONSTRAINT [DF_skilltree_server_runtime_web_server_boost_ready] DEFAULT (0),
    [last_seen_utc] DATETIME2(3) NOT NULL,
    CONSTRAINT [PK_skilltree_server_runtime] PRIMARY KEY CLUSTERED ([server_id]),
    CONSTRAINT [FK_skilltree_server_runtime_generation] FOREIGN KEY ([definition_generation_id]) REFERENCES [dbo].[skilltree_definition_generation] ([definition_generation_id])
);
GO

-- skilltree_account_session
CREATE TABLE [dbo].[skilltree_account_session] (
    [account_session_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [server_id] NVARCHAR(64) NOT NULL,
    [server_session_id] UNIQUEIDENTIFIER NOT NULL,
    [definition_generation_id] NVARCHAR(64) NOT NULL,
    [lease_token_hash] NVARCHAR(64) NOT NULL,
    [created_at_utc] DATETIME2(3) NOT NULL,
    [expires_at_utc] DATETIME2(3) NOT NULL,
    [closed] BIT NOT NULL,
    [view_sequence] BIGINT NOT NULL,
    CONSTRAINT [PK_skilltree_account_session] PRIMARY KEY CLUSTERED ([account_session_id]),
    CONSTRAINT [FK_skilltree_account_session_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid]) ON DELETE CASCADE,
    CONSTRAINT [FK_skilltree_account_session_generation] FOREIGN KEY ([definition_generation_id]) REFERENCES [dbo].[skilltree_definition_generation] ([definition_generation_id])
);
GO

-- skilltree_server_player_view
CREATE TABLE [dbo].[skilltree_server_player_view] (
    [server_id] NVARCHAR(64) NOT NULL,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [server_session_id] UNIQUEIDENTIFIER NOT NULL,
    [account_session_id] UNIQUEIDENTIFIER NULL,
    [definition_generation_id] NVARCHAR(64) NOT NULL,
    [player_state_version] INT NOT NULL,
    [evaluation_fingerprint] NVARCHAR(64) NOT NULL,
    [edit_eligible] BIT NOT NULL,
    [offline_confirmed] BIT NOT NULL,
    [view_json] NVARCHAR(MAX) NOT NULL,
    [last_seen_utc] DATETIME2(3) NOT NULL,
    CONSTRAINT [PK_skilltree_server_player_view] PRIMARY KEY CLUSTERED ([server_id], [account_id]),
    CONSTRAINT [FK_skilltree_server_player_view_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid]) ON DELETE CASCADE,
    CONSTRAINT [FK_skilltree_server_player_view_generation] FOREIGN KEY ([definition_generation_id]) REFERENCES [dbo].[skilltree_definition_generation] ([definition_generation_id]),
    CONSTRAINT [CK_skilltree_server_player_view_version] CHECK ([player_state_version] >= 0),
    CONSTRAINT [CK_skilltree_server_player_view_json] CHECK (ISJSON([view_json]) = 1)
);
GO

-- skilltree_operation
CREATE TABLE [dbo].[skilltree_operation] (
    [operation_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [actor_user_id] UNIQUEIDENTIFIER NOT NULL,
    [request_hash] NVARCHAR(64) NOT NULL,
    [target_server_id] NVARCHAR(64) NOT NULL,
    [expected_definition_generation_id] NVARCHAR(64) NOT NULL,
    [expected_player_state_version] INT NOT NULL,
    [expected_evaluation_fingerprint] NVARCHAR(64) NOT NULL,
    [action] NVARCHAR(16) NOT NULL,
    [node_id] NVARCHAR(200) NOT NULL,
    [source_class_id] NVARCHAR(100) NULL,
    [selected_status] NVARCHAR(64) NULL,
    [changes_json] NVARCHAR(MAX) NULL,
    [status] NVARCHAR(32) NOT NULL,
    [reason] NVARCHAR(500) NULL,
    [claimed_server_session_id] UNIQUEIDENTIFIER NULL,
    [claimed_account_session_id] UNIQUEIDENTIFIER NULL,
    [lease_token_hash] NVARCHAR(64) NULL,
    [lease_expires_at_utc] DATETIME2(3) NULL,
    [created_at_utc] DATETIME2(3) NOT NULL,
    [expires_at_utc] DATETIME2(3) NOT NULL,
    [completed_at_utc] DATETIME2(3) NULL,
    CONSTRAINT [PK_skilltree_operation] PRIMARY KEY CLUSTERED ([operation_id]),
    CONSTRAINT [FK_skilltree_operation_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid]),
    CONSTRAINT [FK_skilltree_operation_generation] FOREIGN KEY ([expected_definition_generation_id]) REFERENCES [dbo].[skilltree_definition_generation] ([definition_generation_id]),
    CONSTRAINT [CK_skilltree_operation_version] CHECK ([expected_player_state_version] >= 0),
    CONSTRAINT [CK_skilltree_operation_action] CHECK (([action] IN ('UNLOCK', 'RELOCK') AND [changes_json] IS NULL) OR ([action] = 'BATCH' AND [node_id] = 'batch' AND [changes_json] IS NOT NULL)),
    CONSTRAINT [CK_skilltree_operation_changes_json] CHECK ([changes_json] IS NULL OR ISJSON([changes_json]) = 1)
);
GO

-- skilltree_migration_operation
CREATE TABLE [dbo].[skilltree_migration_operation] (
    [operation_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [request_hash] NVARCHAR(64) NOT NULL,
    [expected_state_version] INT NOT NULL,
    [from_generation_id] NVARCHAR(64) NULL,
    [to_generation_id] NVARCHAR(64) NOT NULL,
    [baseline_node_ids_json] NVARCHAR(MAX) NOT NULL,
    [removed_node_ids_json] NVARCHAR(MAX) NOT NULL,
    [status] NVARCHAR(32) NOT NULL,
    [result_json] NVARCHAR(MAX) NOT NULL,
    [completed_at_utc] DATETIME2(3) NOT NULL,
    CONSTRAINT [PK_skilltree_migration_operation] PRIMARY KEY CLUSTERED ([operation_id]),
    CONSTRAINT [FK_skilltree_migration_operation_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid]),
    CONSTRAINT [FK_skilltree_migration_operation_generation] FOREIGN KEY ([to_generation_id]) REFERENCES [dbo].[skilltree_definition_generation] ([definition_generation_id]),
    CONSTRAINT [CK_skilltree_migration_operation_result] CHECK (ISJSON([result_json]) = 1)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_skilltree_account_session_active] ON [dbo].[skilltree_account_session] ([account_id]) WHERE [closed] = 0;
GO
CREATE NONCLUSTERED INDEX [IX_skilltree_server_player_view_seen] ON [dbo].[skilltree_server_player_view] ([last_seen_utc]);
GO
CREATE NONCLUSTERED INDEX [IX_skilltree_operation_account_status] ON [dbo].[skilltree_operation] ([account_id], [status]);
GO
CREATE NONCLUSTERED INDEX [IX_skilltree_operation_server_status] ON [dbo].[skilltree_operation] ([target_server_id], [status]);
GO


-- ============================================================
-- AstralRecord\dbo.account_waystone_unlock.md
-- ============================================================

CREATE TABLE [dbo].[account_waystone_unlock] (
    [account_waystone_unlock_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]                 UNIQUEIDENTIFIER NOT NULL,
    [waystone_id]                NVARCHAR(100)    NOT NULL,
    [unlocked_at]                DATETIME2(3)     NOT NULL,
    [created_at]                 DATETIME2(3)     NOT NULL,
    [updated_at]                 DATETIME2(3)     NOT NULL,
    [created_by]                 UNIQUEIDENTIFIER NOT NULL,
    [updated_by]                 UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]                 BIT              NOT NULL CONSTRAINT [DF_account_waystone_unlock_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_account_waystone_unlock] PRIMARY KEY CLUSTERED ([account_waystone_unlock_id]),
    CONSTRAINT [FK_account_waystone_unlock_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_waystone_unlock_waystone_id_not_blank] CHECK (LEN(LTRIM(RTRIM([waystone_id]))) > 0)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_waystone_unlock_account_waystone]
    ON [dbo].[account_waystone_unlock] ([account_id], [waystone_id])
    WHERE [is_deleted] = 0;
GO

CREATE NONCLUSTERED INDEX [IX_account_waystone_unlock_waystone_id]
    ON [dbo].[account_waystone_unlock] ([waystone_id]);
GO

CREATE NONCLUSTERED INDEX [IX_account_waystone_unlock_is_deleted]
    ON [dbo].[account_waystone_unlock] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.account_quest_state.md
-- ============================================================

CREATE TABLE [dbo].[account_quest_state] (
    [account_quest_state_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]             UNIQUEIDENTIFIER NOT NULL,
    [version]                INT              NOT NULL CONSTRAINT [DF_account_quest_state_version] DEFAULT (1),
    [created_at]             DATETIME2(3)     NOT NULL,
    [updated_at]             DATETIME2(3)     NOT NULL,
    [created_by]             UNIQUEIDENTIFIER NOT NULL,
    [updated_by]             UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]             BIT              NOT NULL CONSTRAINT [DF_account_quest_state_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_account_quest_state] PRIMARY KEY CLUSTERED ([account_quest_state_id]),
    CONSTRAINT [FK_account_quest_state_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_quest_state_version] CHECK ([version] >= 1)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_quest_state_account]
    ON [dbo].[account_quest_state] ([account_id])
    WHERE [is_deleted] = 0;
GO

CREATE TABLE [dbo].[account_quest_active] (
    [account_quest_active_id] UNIQUEIDENTIFIER NOT NULL,
    [account_quest_state_id]  UNIQUEIDENTIFIER NOT NULL,
    [quest_id]                NVARCHAR(100)    NOT NULL,
    [accepted_at]             DATETIME2(3)     NOT NULL,
    [accepted_npc_id]         NVARCHAR(100)    NULL,
    [ready_to_turn_in]        BIT              NOT NULL,
    [created_at]              DATETIME2(3)     NOT NULL,
    [updated_at]              DATETIME2(3)     NOT NULL,
    [created_by]              UNIQUEIDENTIFIER NOT NULL,
    [updated_by]              UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_account_quest_active] PRIMARY KEY CLUSTERED ([account_quest_active_id]),
    CONSTRAINT [FK_account_quest_active_state] FOREIGN KEY ([account_quest_state_id])
        REFERENCES [dbo].[account_quest_state] ([account_quest_state_id])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_quest_active_quest_id_not_blank] CHECK (LEN(LTRIM(RTRIM([quest_id]))) > 0)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_quest_active_state_quest]
    ON [dbo].[account_quest_active] ([account_quest_state_id], [quest_id]);
GO

CREATE TABLE [dbo].[account_quest_objective_progress] (
    [account_quest_objective_progress_id] UNIQUEIDENTIFIER NOT NULL,
    [account_quest_active_id]             UNIQUEIDENTIFIER NOT NULL,
    [objective_id]                        NVARCHAR(100)    NOT NULL,
    [progress]                            INT              NOT NULL CONSTRAINT [DF_account_quest_objective_progress_progress] DEFAULT (0),
    [created_at]                          DATETIME2(3)     NOT NULL,
    [updated_at]                          DATETIME2(3)     NOT NULL,
    [created_by]                          UNIQUEIDENTIFIER NOT NULL,
    [updated_by]                          UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_account_quest_objective_progress] PRIMARY KEY CLUSTERED ([account_quest_objective_progress_id]),
    CONSTRAINT [FK_account_quest_objective_progress_active] FOREIGN KEY ([account_quest_active_id])
        REFERENCES [dbo].[account_quest_active] ([account_quest_active_id])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_quest_objective_progress_objective_id_not_blank] CHECK (LEN(LTRIM(RTRIM([objective_id]))) > 0),
    CONSTRAINT [CK_account_quest_objective_progress_progress] CHECK ([progress] >= 0)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_quest_objective_progress_active_objective]
    ON [dbo].[account_quest_objective_progress] ([account_quest_active_id], [objective_id]);
GO

CREATE TABLE [dbo].[account_quest_completion] (
    [account_quest_completion_id] UNIQUEIDENTIFIER NOT NULL,
    [account_quest_state_id]      UNIQUEIDENTIFIER NOT NULL,
    [quest_id]                    NVARCHAR(100)    NOT NULL,
    [completed_at]                DATETIME2(3)     NOT NULL,
    [created_at]                  DATETIME2(3)     NOT NULL,
    [updated_at]                  DATETIME2(3)     NOT NULL,
    [created_by]                  UNIQUEIDENTIFIER NOT NULL,
    [updated_by]                  UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_account_quest_completion] PRIMARY KEY CLUSTERED ([account_quest_completion_id]),
    CONSTRAINT [FK_account_quest_completion_state] FOREIGN KEY ([account_quest_state_id])
        REFERENCES [dbo].[account_quest_state] ([account_quest_state_id])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_quest_completion_quest_id_not_blank] CHECK (LEN(LTRIM(RTRIM([quest_id]))) > 0)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_quest_completion_state_quest]
    ON [dbo].[account_quest_completion] ([account_quest_state_id], [quest_id]);
GO

CREATE TABLE [dbo].[account_quest_cooldown] (
    [account_quest_cooldown_id] UNIQUEIDENTIFIER NOT NULL,
    [account_quest_state_id]    UNIQUEIDENTIFIER NOT NULL,
    [quest_id]                  NVARCHAR(100)    NOT NULL,
    [cooldown_until]            DATETIME2(3)     NOT NULL,
    [created_at]                DATETIME2(3)     NOT NULL,
    [updated_at]                DATETIME2(3)     NOT NULL,
    [created_by]                UNIQUEIDENTIFIER NOT NULL,
    [updated_by]                UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_account_quest_cooldown] PRIMARY KEY CLUSTERED ([account_quest_cooldown_id]),
    CONSTRAINT [FK_account_quest_cooldown_state] FOREIGN KEY ([account_quest_state_id])
        REFERENCES [dbo].[account_quest_state] ([account_quest_state_id])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_account_quest_cooldown_quest_id_not_blank] CHECK (LEN(LTRIM(RTRIM([quest_id]))) > 0)
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_account_quest_cooldown_state_quest]
    ON [dbo].[account_quest_cooldown] ([account_quest_state_id], [quest_id]);
GO

-- ============================================================
-- AstralRecord\dbo.login_bonus_claim.md
-- ============================================================

CREATE TABLE [dbo].[login_bonus_claim] (
    [login_bonus_claim_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]           UNIQUEIDENTIFIER NOT NULL,
    [claim_date]           DATE             NOT NULL,
    [claimed_at]           DATETIME2(3)     NOT NULL,
    [created_at]           DATETIME2(3)     NOT NULL,
    [updated_at]           DATETIME2(3)     NOT NULL,
    [created_by]           UNIQUEIDENTIFIER NOT NULL,
    [updated_by]           UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]           BIT              NOT NULL CONSTRAINT [DF_login_bonus_claim_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_login_bonus_claim] PRIMARY KEY CLUSTERED ([login_bonus_claim_id]),
    CONSTRAINT [FK_login_bonus_claim_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_login_bonus_claim_date] CHECK ([claim_date] >= CONVERT(date, '2000-01-01'))
);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_login_bonus_claim_account_date]
    ON [dbo].[login_bonus_claim] ([account_id], [claim_date])
    WHERE [is_deleted] = 0;
GO

CREATE NONCLUSTERED INDEX [IX_login_bonus_claim_account_claimed_at]
    ON [dbo].[login_bonus_claim] ([account_id], [claimed_at]);
GO

CREATE NONCLUSTERED INDEX [IX_login_bonus_claim_is_deleted]
    ON [dbo].[login_bonus_claim] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.inventory.md
-- ============================================================

CREATE TABLE [dbo].[inventory] (
    [inventory_id]       UNIQUEIDENTIFIER  NOT NULL,
    [account_id]         UNIQUEIDENTIFIER  NOT NULL,
    [inventory_type]     NVARCHAR(30)      NOT NULL,
    [inventory_profile]  NVARCHAR(20)      NOT NULL  CONSTRAINT [DF_inventory_profile] DEFAULT ('GAME'),
    [slot_capacity]      INT                   NULL,
    [is_enabled]         BIT               NOT NULL  CONSTRAINT [DF_inventory_is_enabled] DEFAULT (1),
    [metadata_json]      NVARCHAR(MAX)         NULL,
    [created_at]         DATETIME2(3)      NOT NULL,
    [updated_at]         DATETIME2(3)      NOT NULL,
    [created_by]         UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]         UNIQUEIDENTIFIER  NOT NULL,
    [is_deleted]         BIT               NOT NULL  CONSTRAINT [DF_inventory_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_inventory] PRIMARY KEY CLUSTERED ([inventory_id]),
    CONSTRAINT [FK_inventory_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [UQ_inventory_account_type_profile] UNIQUE ([account_id], [inventory_type], [inventory_profile]),
    CONSTRAINT [CK_inventory_profile] CHECK ([inventory_profile] IN (N'GAME', N'ADMIN')),
    CONSTRAINT [CK_inventory_slot_capacity] CHECK ([slot_capacity] IS NULL OR [slot_capacity] >= 0)
);
GO

CREATE NONCLUSTERED INDEX [IX_inventory_account_id]
    ON [dbo].[inventory] ([account_id]);
GO

CREATE NONCLUSTERED INDEX [IX_inventory_inventory_type]
    ON [dbo].[inventory] ([inventory_type]);
GO

CREATE NONCLUSTERED INDEX [IX_inventory_inventory_profile]
    ON [dbo].[inventory] ([inventory_profile]);
GO

CREATE NONCLUSTERED INDEX [IX_inventory_is_deleted]
    ON [dbo].[inventory] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.inventory_entry.md
-- ============================================================

CREATE TABLE [dbo].[inventory_entry] (
    [inventory_entry_id]    UNIQUEIDENTIFIER  NOT NULL,
    [inventory_id]          UNIQUEIDENTIFIER  NOT NULL,
    [slot_index]            INT                   NULL,
    [item_category]         NVARCHAR(30)      NOT NULL,
    [item_id]               NVARCHAR(100)         NULL,
    [instance_type]         NVARCHAR(30)          NULL,
    [instance_id]           UNIQUEIDENTIFIER      NULL,
    [quantity]              BIGINT            NOT NULL  CONSTRAINT [DF_inventory_entry_quantity] DEFAULT (1),
    [metadata_json]         NVARCHAR(MAX)         NULL,
    [created_at]            DATETIME2(3)      NOT NULL,
    [updated_at]            DATETIME2(3)      NOT NULL,
    [created_by]            UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]            UNIQUEIDENTIFIER  NOT NULL,
    [is_deleted]            BIT               NOT NULL  CONSTRAINT [DF_inventory_entry_is_deleted] DEFAULT (0),
    [deleted_at]            DATETIME2(3)          NULL,

    CONSTRAINT [PK_inventory_entry] PRIMARY KEY CLUSTERED ([inventory_entry_id]),
    CONSTRAINT [FK_inventory_entry_inventory] FOREIGN KEY ([inventory_id])
        REFERENCES [dbo].[inventory] ([inventory_id])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_inventory_entry_slot_index] CHECK ([slot_index] IS NULL OR [slot_index] >= 0),
    CONSTRAINT [CK_inventory_entry_quantity] CHECK ([quantity] >= 1),
    CONSTRAINT [CK_inventory_entry_payload] CHECK (
        ([item_id] IS NOT NULL AND [instance_type] IS NULL AND [instance_id] IS NULL)
        OR ([instance_type] IS NOT NULL AND [instance_id] IS NOT NULL)
    )
);
GO

CREATE NONCLUSTERED INDEX [IX_inventory_entry_inventory_id]
    ON [dbo].[inventory_entry] ([inventory_id]);
GO

CREATE NONCLUSTERED INDEX [IX_inventory_entry_active_inventory]
    ON [dbo].[inventory_entry] ([inventory_id], [inventory_entry_id])
    INCLUDE ([updated_at])
    WHERE [is_deleted] = 0;
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_inventory_entry_inventory_slot]
    ON [dbo].[inventory_entry] ([inventory_id], [slot_index])
    WHERE [slot_index] IS NOT NULL
      AND [is_deleted] = 0;
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_inventory_entry_inventory_item]
    ON [dbo].[inventory_entry] ([inventory_id], [item_id])
    WHERE [slot_index] IS NULL
      AND [item_id] IS NOT NULL
      AND [instance_type] IS NULL
      AND [instance_id] IS NULL
      AND [is_deleted] = 0;
GO

CREATE NONCLUSTERED INDEX [IX_inventory_entry_instance]
    ON [dbo].[inventory_entry] ([instance_type], [instance_id]);
GO

CREATE NONCLUSTERED INDEX [IX_inventory_entry_is_deleted]
    ON [dbo].[inventory_entry] ([is_deleted]);
GO

CREATE NONCLUSTERED INDEX [IX_inventory_entry_deleted_at]
    ON [dbo].[inventory_entry] ([deleted_at], [inventory_entry_id])
    WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;
GO

-- ============================================================
-- AstralRecord\dbo.equipment_instance.md
-- ============================================================

CREATE TABLE [dbo].[equipment_instance] (
    [equipment_instance_id]  UNIQUEIDENTIFIER  NOT NULL,
    [account_id]             UNIQUEIDENTIFIER  NOT NULL,
    [item_id]                NVARCHAR(100)     NOT NULL,
    [enhance_level]          INT               NOT NULL  CONSTRAINT [DF_equipment_instance_enhance_level]      DEFAULT (0),
    [rune_max_slots]         INT               NOT NULL  CONSTRAINT [DF_equipment_instance_rune_max_slots]     DEFAULT (0),
    [transcendence_rank]     INT               NOT NULL  CONSTRAINT [DF_equipment_instance_transcendence_rank] DEFAULT (0),
    [transcendence_name]              NVARCHAR(100)        NULL,
    [transcendence_enhance_max_level] INT                  NULL,
    [transcendence_enchant_max_slots] INT                  NULL,
    [durability_max]         INT                   NULL,
    [durability_value]       INT                   NULL,
    [is_protected]           BIT               NOT NULL  CONSTRAINT [DF_equipment_instance_is_protected]     DEFAULT (0),
    [nexus_origins_json]     NVARCHAR(100)         NULL,
    [created_at]             DATETIME2(3)      NOT NULL,
    [updated_at]             DATETIME2(3)      NOT NULL,
    [created_by]             UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]             UNIQUEIDENTIFIER  NOT NULL,
    [is_deleted]             BIT               NOT NULL  CONSTRAINT [DF_equipment_instance_is_deleted]         DEFAULT (0),
    [deleted_at]             DATETIME2(3)          NULL,

    CONSTRAINT [PK_equipment_instance] PRIMARY KEY CLUSTERED ([equipment_instance_id]),
    CONSTRAINT [FK_equipment_instance_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_equipment_instance_nexus_origins] CHECK ([nexus_origins_json] IS NULL OR ISJSON([nexus_origins_json]) = 1),
    CONSTRAINT [CK_equipment_instance_enhance_level] CHECK ([enhance_level] >= 0),
    CONSTRAINT [CK_equipment_instance_rune_max_slots] CHECK ([rune_max_slots] >= 0),
    CONSTRAINT [CK_equipment_instance_transcendence_rank] CHECK ([transcendence_rank] >= 0),
    CONSTRAINT [CK_equipment_instance_transcendence_enhance_max_level] CHECK ([transcendence_enhance_max_level] IS NULL OR [transcendence_enhance_max_level] >= 0),
    CONSTRAINT [CK_equipment_instance_transcendence_enchant_max_slots] CHECK ([transcendence_enchant_max_slots] IS NULL OR [transcendence_enchant_max_slots] >= 0),
    CONSTRAINT [CK_equipment_instance_durability_pair] CHECK (
        ([durability_max] IS NULL AND [durability_value] IS NULL)
        OR ([durability_max] IS NOT NULL AND [durability_value] IS NOT NULL)
    ),
    CONSTRAINT [CK_equipment_instance_durability_range] CHECK (
        [durability_max] IS NULL
        OR ([durability_max] > 0 AND [durability_value] BETWEEN 0 AND [durability_max])
    )
);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_instance_account_id]
    ON [dbo].[equipment_instance] ([account_id]);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_instance_item_id]
    ON [dbo].[equipment_instance] ([item_id]);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_instance_is_deleted]
    ON [dbo].[equipment_instance] ([is_deleted]);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_instance_deleted_at]
    ON [dbo].[equipment_instance] ([deleted_at], [equipment_instance_id])
    WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;
GO

-- ============================================================
-- AstralRecord\dbo.equipment_loadout.md
-- ============================================================

CREATE TABLE [dbo].[equipment_loadout] (
    [equipment_loadout_id]  UNIQUEIDENTIFIER  NOT NULL,
    [account_id]            UNIQUEIDENTIFIER  NOT NULL,
    [loadout_profile]       NVARCHAR(20)      NOT NULL  CONSTRAINT [DF_equipment_loadout_profile] DEFAULT ('GAME'),
    [loadout_name]          NVARCHAR(100)     NOT NULL,
    [sort_order]            INT               NOT NULL  CONSTRAINT [DF_equipment_loadout_sort_order] DEFAULT (0),
    [is_active]             BIT               NOT NULL  CONSTRAINT [DF_equipment_loadout_is_active] DEFAULT (0),
    [metadata_json]         NVARCHAR(MAX)         NULL,
    [created_at]            DATETIME2(3)      NOT NULL,
    [updated_at]            DATETIME2(3)      NOT NULL,
    [created_by]            UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]            UNIQUEIDENTIFIER  NOT NULL,
    [is_deleted]            BIT               NOT NULL  CONSTRAINT [DF_equipment_loadout_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_equipment_loadout] PRIMARY KEY CLUSTERED ([equipment_loadout_id]),
    CONSTRAINT [FK_equipment_loadout_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_equipment_loadout_profile] CHECK ([loadout_profile] IN (N'GAME', N'ADMIN'))
);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_loadout_account_profile]
    ON [dbo].[equipment_loadout] ([account_id], [loadout_profile]);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_equipment_loadout_active]
    ON [dbo].[equipment_loadout] ([account_id], [loadout_profile])
    WHERE [is_active] = 1
      AND [is_deleted] = 0;
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_equipment_loadout_name]
    ON [dbo].[equipment_loadout] ([account_id], [loadout_profile], [loadout_name])
    WHERE [is_deleted] = 0;
GO

CREATE NONCLUSTERED INDEX [IX_equipment_loadout_is_deleted]
    ON [dbo].[equipment_loadout] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.equipment_loadout_slot.md
-- ============================================================

CREATE TABLE [dbo].[equipment_loadout_slot] (
    [equipment_loadout_slot_id]  UNIQUEIDENTIFIER  NOT NULL,
    [equipment_loadout_id]       UNIQUEIDENTIFIER  NOT NULL,
    [slot_type]                  NVARCHAR(30)      NOT NULL,
    [slot_index]                 INT               NOT NULL  CONSTRAINT [DF_equipment_loadout_slot_index] DEFAULT (0),
    [equipment_instance_id]      UNIQUEIDENTIFIER  NOT NULL,
    [created_at]                 DATETIME2(3)      NOT NULL,
    [updated_at]                 DATETIME2(3)      NOT NULL,
    [created_by]                 UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]                 UNIQUEIDENTIFIER  NOT NULL,
    [is_deleted]                 BIT               NOT NULL  CONSTRAINT [DF_equipment_loadout_slot_is_deleted] DEFAULT (0),
    [deleted_at]                 DATETIME2(3)          NULL,

    CONSTRAINT [PK_equipment_loadout_slot] PRIMARY KEY CLUSTERED ([equipment_loadout_slot_id]),
    CONSTRAINT [FK_equipment_loadout_slot_loadout] FOREIGN KEY ([equipment_loadout_id])
        REFERENCES [dbo].[equipment_loadout] ([equipment_loadout_id])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [FK_equipment_loadout_slot_equipment_instance] FOREIGN KEY ([equipment_instance_id])
        REFERENCES [dbo].[equipment_instance] ([equipment_instance_id])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_equipment_loadout_slot_index] CHECK ([slot_index] >= 0)
);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_loadout_slot_loadout_id]
    ON [dbo].[equipment_loadout_slot] ([equipment_loadout_id]);
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_equipment_loadout_slot_position]
    ON [dbo].[equipment_loadout_slot] ([equipment_loadout_id], [slot_type], [slot_index])
    WHERE [is_deleted] = 0;
GO

CREATE UNIQUE NONCLUSTERED INDEX [UX_equipment_loadout_slot_equipment]
    ON [dbo].[equipment_loadout_slot] ([equipment_loadout_id], [equipment_instance_id])
    WHERE [is_deleted] = 0;
GO

CREATE NONCLUSTERED INDEX [IX_equipment_loadout_slot_equipment_instance_id]
    ON [dbo].[equipment_loadout_slot] ([equipment_instance_id]);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_loadout_slot_is_deleted]
    ON [dbo].[equipment_loadout_slot] ([is_deleted]);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_loadout_slot_deleted_at]
    ON [dbo].[equipment_loadout_slot] ([deleted_at], [equipment_loadout_slot_id])
    WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;
GO

-- ============================================================
-- AstralRecord\dbo.equipment_instance_stat_roll.md
-- ============================================================

CREATE TABLE [dbo].[equipment_instance_stat_roll] (
    [stat_roll_id]            UNIQUEIDENTIFIER  NOT NULL,
    [equipment_instance_id]   UNIQUEIDENTIFIER  NOT NULL,
    [status]                  NVARCHAR(50)      NOT NULL,
    [random_min]              NVARCHAR(20)      NOT NULL,
    [random_max]              NVARCHAR(20)      NOT NULL,
    [sort_order]              INT               NOT NULL  CONSTRAINT [DF_equipment_instance_stat_roll_sort_order]  DEFAULT (0),
    [created_at]              DATETIME2(3)      NOT NULL,
    [updated_at]              DATETIME2(3)      NOT NULL,
    [created_by]              UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]              UNIQUEIDENTIFIER  NOT NULL,

    CONSTRAINT [PK_equipment_instance_stat_roll] PRIMARY KEY CLUSTERED ([stat_roll_id]),
    CONSTRAINT [FK_equipment_instance_stat_roll_equipment_instance] FOREIGN KEY ([equipment_instance_id])
        REFERENCES [dbo].[equipment_instance] ([equipment_instance_id])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [UQ_equipment_instance_stat_roll_instance_status] UNIQUE ([equipment_instance_id], [status], [sort_order])
);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_instance_stat_roll_equipment_instance_id]
    ON [dbo].[equipment_instance_stat_roll] ([equipment_instance_id]);
GO

-- ============================================================
-- AstralRecord\dbo.equipment_instance_enchant.md
-- ============================================================

CREATE TABLE [dbo].[equipment_instance_enchant] (
    [enchant_id]                  UNIQUEIDENTIFIER  NOT NULL,
    [equipment_instance_id]       UNIQUEIDENTIFIER  NOT NULL,
    [slot_index]                  INT               NOT NULL,
    [enchant_master_id]           NVARCHAR(100)     NOT NULL,
    [effect_id]                   NVARCHAR(100)     NOT NULL,
    [status]                      NVARCHAR(50)      NOT NULL,
    [type]                        NVARCHAR(20)      NOT NULL,
    [value]                       DECIMAL(18, 4)    NOT NULL,
    [is_locked]                   BIT               NOT NULL CONSTRAINT [DF_equipment_instance_enchant_is_locked] DEFAULT (0),
    [created_at]                  DATETIME2(3)      NOT NULL,
    [updated_at]                  DATETIME2(3)      NOT NULL,
    [created_by]                  UNIQUEIDENTIFIER  NOT NULL,
    [updated_by]                  UNIQUEIDENTIFIER  NOT NULL,

    CONSTRAINT [PK_equipment_instance_enchant] PRIMARY KEY CLUSTERED ([enchant_id]),
    CONSTRAINT [FK_equipment_instance_enchant_equipment_instance] FOREIGN KEY ([equipment_instance_id])
        REFERENCES [dbo].[equipment_instance] ([equipment_instance_id])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [UQ_equipment_instance_enchant_slot_index] UNIQUE ([equipment_instance_id], [slot_index]),
    CONSTRAINT [UQ_equipment_instance_enchant_effect_id] UNIQUE ([equipment_instance_id], [effect_id])
);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_instance_enchant_equipment_instance_id]
    ON [dbo].[equipment_instance_enchant] ([equipment_instance_id]);
GO

-- ============================================================
-- AstralRecord\dbo.equipment_nexus_registration.md
-- ============================================================

CREATE TABLE [dbo].[equipment_nexus_registration] (
    [book_instance_id] UNIQUEIDENTIFIER NOT NULL,
    [nexus_instance_id] UNIQUEIDENTIFIER NOT NULL,
    [position] INT NOT NULL,
    CONSTRAINT [PK_equipment_nexus_registration] PRIMARY KEY CLUSTERED ([book_instance_id]),
    CONSTRAINT [UQ_equipment_nexus_registration_position] UNIQUE ([nexus_instance_id], [position]),
    CONSTRAINT [FK_equipment_nexus_registration_book] FOREIGN KEY ([book_instance_id])
        REFERENCES [dbo].[equipment_instance] ([equipment_instance_id]),
    CONSTRAINT [FK_equipment_nexus_registration_nexus] FOREIGN KEY ([nexus_instance_id])
        REFERENCES [dbo].[equipment_instance] ([equipment_instance_id]),
    CONSTRAINT [CK_equipment_nexus_registration_position] CHECK ([position] BETWEEN 0 AND 2),
    CONSTRAINT [CK_equipment_nexus_registration_distinct] CHECK ([book_instance_id] <> [nexus_instance_id])
);
GO

-- ============================================================
-- AstralRecord\dbo.equipment_nexus_operation.md
-- ============================================================

CREATE TABLE [dbo].[equipment_nexus_operation] (
    [operation_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [equipment_instance_id] UNIQUEIDENTIFIER NOT NULL,
    [request_hash] NVARCHAR(64) NOT NULL,
    [result_payload_json] NVARCHAR(MAX) NOT NULL,
    [created_at] DATETIME2(3) NOT NULL,
    CONSTRAINT [PK_equipment_nexus_operation] PRIMARY KEY CLUSTERED ([operation_id]),
    CONSTRAINT [CK_equipment_nexus_operation_json] CHECK (ISJSON([result_payload_json]) = 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_nexus_operation_account_created_at]
    ON [dbo].[equipment_nexus_operation] ([account_id], [created_at]);
GO

-- ============================================================
-- AstralRecord\dbo.equipment_orb_operation.md
-- ============================================================

CREATE TABLE [dbo].[equipment_orb_operation] (
    [operation_id]                       UNIQUEIDENTIFIER  NOT NULL,
    [account_id]                         UNIQUEIDENTIFIER  NOT NULL,
    [equipment_instance_id]              UNIQUEIDENTIFIER  NOT NULL,
    [orb_inventory_entry_id]             UNIQUEIDENTIFIER  NOT NULL,
    [orb_item_id]                        NVARCHAR(128)     NOT NULL,
    [operation_type]                     NVARCHAR(32)      NOT NULL,
    [request_hash]                       CHAR(64)          NOT NULL,
    [result_code]                        NVARCHAR(32)      NOT NULL,
    [result_payload_json]                NVARCHAR(MAX)     NOT NULL,
    [payment_consumed]                   BIT               NOT NULL,
    [affected_inventory_entry_ids_json]  NVARCHAR(MAX)     NOT NULL,
    [created_at]                         DATETIME2(3)       NOT NULL,
    [completed_at]                       DATETIME2(3)       NOT NULL,
    [created_by]                         UNIQUEIDENTIFIER   NOT NULL,

    CONSTRAINT [PK_equipment_orb_operation] PRIMARY KEY CLUSTERED ([operation_id]),
    CONSTRAINT [CK_equipment_orb_operation_result_payload_json]
        CHECK (ISJSON([result_payload_json]) = 1),
    CONSTRAINT [CK_equipment_orb_operation_affected_entries_json]
        CHECK (ISJSON([affected_inventory_entry_ids_json]) = 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_equipment_orb_operation_account_created_at]
    ON [dbo].[equipment_orb_operation] ([account_id], [created_at]);
GO

-- ============================================================
-- AstralRecord\dbo.account_mob_record.md
-- ============================================================

CREATE TABLE [dbo].[account_mob_record] (
    [account_mob_record_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]            UNIQUEIDENTIFIER NOT NULL,
    [mob_id]                NVARCHAR(100)    NOT NULL,
    [mob_category]          NVARCHAR(20)     NOT NULL,
    [defeat_count]          BIGINT           NOT NULL CONSTRAINT [DF_account_mob_record_defeat_count] DEFAULT (1),
    [first_defeated_at]     DATETIME2(3)     NOT NULL,
    [last_defeated_at]      DATETIME2(3)     NOT NULL,
    [created_at]            DATETIME2(3)     NOT NULL,
    [updated_at]            DATETIME2(3)     NOT NULL,
    [created_by]            UNIQUEIDENTIFIER NOT NULL,
    [updated_by]            UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]            BIT              NOT NULL CONSTRAINT [DF_account_mob_record_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_account_mob_record] PRIMARY KEY CLUSTERED ([account_mob_record_id]),
    CONSTRAINT [FK_account_mob_record_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [UX_account_mob_record_account_mob] UNIQUE ([account_id], [mob_id]),
    CONSTRAINT [CK_account_mob_record_category] CHECK ([mob_category] IN (N'ENEMY', N'BOSS')),
    CONSTRAINT [CK_account_mob_record_defeat_count] CHECK ([defeat_count] >= 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_account_mob_record_account_category_last_defeated]
    ON [dbo].[account_mob_record] ([account_id], [mob_category], [last_defeated_at] DESC);
GO

CREATE NONCLUSTERED INDEX [IX_account_mob_record_is_deleted]
    ON [dbo].[account_mob_record] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.account_dungeon_record.md
-- ============================================================

CREATE TABLE [dbo].[account_dungeon_record] (
    [account_dungeon_record_id] UNIQUEIDENTIFIER NOT NULL,
    [account_id]                 UNIQUEIDENTIFIER NOT NULL,
    [dungeon_id]                 NVARCHAR(100)    NOT NULL,
    [clear_count]                BIGINT           NOT NULL CONSTRAINT [DF_account_dungeon_record_clear_count] DEFAULT (1),
    [first_cleared_at]           DATETIME2(3)     NOT NULL,
    [last_cleared_at]            DATETIME2(3)     NOT NULL,
    [created_at]                 DATETIME2(3)     NOT NULL,
    [updated_at]                 DATETIME2(3)     NOT NULL,
    [created_by]                 UNIQUEIDENTIFIER NOT NULL,
    [updated_by]                 UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]                 BIT              NOT NULL CONSTRAINT [DF_account_dungeon_record_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_account_dungeon_record] PRIMARY KEY CLUSTERED ([account_dungeon_record_id]),
    CONSTRAINT [FK_account_dungeon_record_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [UX_account_dungeon_record_account_dungeon] UNIQUE ([account_id], [dungeon_id]),
    CONSTRAINT [CK_account_dungeon_record_clear_count] CHECK ([clear_count] >= 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_account_dungeon_record_account_last_cleared]
    ON [dbo].[account_dungeon_record] ([account_id], [last_cleared_at] DESC);
GO

CREATE NONCLUSTERED INDEX [IX_account_dungeon_record_is_deleted]
    ON [dbo].[account_dungeon_record] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.equipment_instance_rune.md
-- ============================================================

CREATE TABLE [dbo].[equipment_instance_rune] (
    [rune_id]                UNIQUEIDENTIFIER NOT NULL,
    [equipment_instance_id]  UNIQUEIDENTIFIER NOT NULL,
    [slot_index]             INT              NOT NULL,
    [item_id]                NVARCHAR(100)    NOT NULL,
    [created_at]             DATETIME2(3)     NOT NULL,
    [updated_at]             DATETIME2(3)     NOT NULL,
    [created_by]             UNIQUEIDENTIFIER NOT NULL,
    [updated_by]             UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_equipment_instance_rune] PRIMARY KEY CLUSTERED ([rune_id]),
    CONSTRAINT [FK_equipment_instance_rune_equipment_instance] FOREIGN KEY ([equipment_instance_id])
        REFERENCES [dbo].[equipment_instance] ([equipment_instance_id])
        ON DELETE CASCADE
        ON UPDATE NO ACTION,
    CONSTRAINT [UQ_equipment_instance_rune_slot_index] UNIQUE ([equipment_instance_id], [slot_index])
);
GO

-- ============================================================
-- AstralRecord\dbo.market_account_state.md
-- ============================================================

CREATE TABLE [dbo].[market_account_state] (
    [account_id]                 UNIQUEIDENTIFIER NOT NULL,
    [completed_trade_count]      INT              NOT NULL CONSTRAINT [DF_market_account_state_completed_trade_count] DEFAULT (0),
    [tier]                       NVARCHAR(10)     NOT NULL CONSTRAINT [DF_market_account_state_tier] DEFAULT (N'T0'),
    [max_active_listing_count]   INT              NOT NULL CONSTRAINT [DF_market_account_state_max_active_listing_count] DEFAULT (3),
    [suspended_until]            DATETIME2(3)         NULL,
    [created_at]                 DATETIME2(3)     NOT NULL,
    [updated_at]                 DATETIME2(3)     NOT NULL,
    [created_by]                 UNIQUEIDENTIFIER NOT NULL,
    [updated_by]                 UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]                 BIT              NOT NULL CONSTRAINT [DF_market_account_state_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_market_account_state] PRIMARY KEY CLUSTERED ([account_id]),
    CONSTRAINT [FK_market_account_state_account] FOREIGN KEY ([account_id])
        REFERENCES [dbo].[account] ([uuid])
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,
    CONSTRAINT [CK_market_account_state_trade_count] CHECK ([completed_trade_count] >= 0),
    CONSTRAINT [CK_market_account_state_tier] CHECK ([tier] IN (N'T0', N'T1', N'T2', N'T3', N'T4')),
    CONSTRAINT [CK_market_account_state_limit] CHECK ([max_active_listing_count] >= 0)
);
GO

CREATE NONCLUSTERED INDEX [IX_market_account_state_tier]
    ON [dbo].[market_account_state] ([tier]);
GO

CREATE NONCLUSTERED INDEX [IX_market_account_state_is_deleted]
    ON [dbo].[market_account_state] ([is_deleted]);
GO

-- ============================================================
-- AstralRecord\dbo.market_listing.md
-- ============================================================

CREATE TABLE [dbo].[market_listing] (
    [listing_id]               UNIQUEIDENTIFIER NOT NULL,
    [seller_account_id]        UNIQUEIDENTIFIER NOT NULL,
    [buyer_account_id]         UNIQUEIDENTIFIER     NULL,
    [source_inventory_entry_id] UNIQUEIDENTIFIER     NULL,
    [item_category]            NVARCHAR(50)     NOT NULL,
    [item_id]                  NVARCHAR(100)    NOT NULL,
    [instance_type]            NVARCHAR(30)         NULL,
    [instance_id]              UNIQUEIDENTIFIER     NULL,
    [quantity]                 INT              NOT NULL,
    [remaining_quantity]       INT              NOT NULL CONSTRAINT [DF_market_listing_remaining_quantity] DEFAULT (0),
    [currency_id]              NVARCHAR(50)     NOT NULL,
    [unit_price]               BIGINT           NOT NULL,
    [total_price]              BIGINT           NOT NULL,
    [price_floor]              BIGINT           NOT NULL,
    [reference_unit_price]     BIGINT               NULL,
    [price_deviation_rate]     DECIMAL(18,6)        NULL,
    [price_confidence]         NVARCHAR(20)     NOT NULL,
    [valuation_signature]      NVARCHAR(300)        NULL,
    [valuation_snapshot_json]  NVARCHAR(MAX)        NULL,
    [status]                   NVARCHAR(20)     NOT NULL CONSTRAINT [DF_market_listing_status] DEFAULT (N'ACTIVE'),
    [status_reason]            NVARCHAR(200)        NULL,
    [listed_at]                DATETIME2(3)     NOT NULL,
    [expires_at]               DATETIME2(3)     NOT NULL,
    [sold_at]                  DATETIME2(3)         NULL,
    [canceled_at]              DATETIME2(3)         NULL,
    [cancel_idempotency_key]   NVARCHAR(128)        NULL,
    [cancel_request_hash]      CHAR(64)             NULL,
    [cancel_response_json]     NVARCHAR(MAX)        NULL,
    [cancel_completed_at]      DATETIME2(3)         NULL,
    [proceeds_claim_idempotency_key] NVARCHAR(128)       NULL,
    [proceeds_claim_amount]    BIGINT               NULL,
    [proceeds_claim_affected_entry_ids_json] NVARCHAR(MAX) NULL,
    [proceeds_claimed_at]      DATETIME2(3)         NULL,
    [version]                  INT              NOT NULL CONSTRAINT [DF_market_listing_version] DEFAULT (1),
    [created_at]               DATETIME2(3)     NOT NULL,
    [updated_at]               DATETIME2(3)     NOT NULL,
    [created_by]               UNIQUEIDENTIFIER NOT NULL,
    [updated_by]               UNIQUEIDENTIFIER NOT NULL,
    [is_deleted]               BIT              NOT NULL CONSTRAINT [DF_market_listing_is_deleted] DEFAULT (0),

    CONSTRAINT [PK_market_listing] PRIMARY KEY CLUSTERED ([listing_id]),
    CONSTRAINT [FK_market_listing_seller_account] FOREIGN KEY ([seller_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_market_listing_buyer_account] FOREIGN KEY ([buyer_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_market_listing_inventory_entry] FOREIGN KEY ([source_inventory_entry_id])
        REFERENCES [dbo].[inventory_entry] ([inventory_entry_id]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [CK_market_listing_quantity] CHECK ([quantity] >= 1),
    CONSTRAINT [CK_market_listing_remaining_quantity] CHECK ([remaining_quantity] >= 0 AND [remaining_quantity] <= [quantity]),
    CONSTRAINT [CK_market_listing_price] CHECK ([unit_price] >= 1 AND [total_price] = [unit_price] * [quantity] AND [price_floor] >= 0),
    CONSTRAINT [CK_market_listing_confidence] CHECK ([price_confidence] IN (N'HIGH', N'MEDIUM', N'LOW')),
    CONSTRAINT [CK_market_listing_status] CHECK ([status] IN (N'ACTIVE', N'SOLD', N'CANCELED', N'EXPIRED', N'SUSPENDED')),
    CONSTRAINT [CK_market_listing_version] CHECK ([version] >= 1),
    CONSTRAINT [CK_market_listing_valuation_json] CHECK ([valuation_snapshot_json] IS NULL OR ISJSON([valuation_snapshot_json]) = 1),
    CONSTRAINT [CK_market_listing_cancel_response_json] CHECK ([cancel_response_json] IS NULL OR ISJSON([cancel_response_json]) = 1),
    CONSTRAINT [CK_market_listing_cancel_receipt] CHECK (
        ([cancel_idempotency_key] IS NULL AND [cancel_request_hash] IS NULL AND [cancel_response_json] IS NULL AND [cancel_completed_at] IS NULL)
        OR
        ([cancel_idempotency_key] IS NOT NULL AND [cancel_request_hash] IS NOT NULL AND [cancel_response_json] IS NOT NULL AND [cancel_completed_at] IS NOT NULL)
    ),
    CONSTRAINT [CK_market_listing_proceeds_claim_amount] CHECK ([proceeds_claim_amount] IS NULL OR [proceeds_claim_amount] >= 1),
    CONSTRAINT [CK_market_listing_proceeds_claim_entries_json] CHECK ([proceeds_claim_affected_entry_ids_json] IS NULL OR ISJSON([proceeds_claim_affected_entry_ids_json]) = 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_market_listing_status_listed_at]
    ON [dbo].[market_listing] ([status], [listed_at]);
GO

CREATE NONCLUSTERED INDEX [IX_market_listing_seller_status]
    ON [dbo].[market_listing] ([seller_account_id], [status]);
GO

CREATE NONCLUSTERED INDEX [IX_market_listing_item_status_price]
    ON [dbo].[market_listing] ([item_category], [item_id], [status], [unit_price]);
GO

CREATE NONCLUSTERED INDEX [IX_market_listing_instance_active_status]
    ON [dbo].[market_listing] ([instance_type], [instance_id], [is_deleted], [status]);
GO

CREATE NONCLUSTERED INDEX [IX_market_listing_is_deleted]
    ON [dbo].[market_listing] ([is_deleted]);
GO

CREATE NONCLUSTERED INDEX [IX_market_listing_source_inventory_entry_id]
    ON [dbo].[market_listing] ([source_inventory_entry_id])
    WHERE [source_inventory_entry_id] IS NOT NULL;
GO

-- ============================================================
-- AstralRecord\dbo.market_listing_create_receipt.md
-- ============================================================

CREATE TABLE [dbo].[market_listing_create_receipt] (
    [operation_id]      UNIQUEIDENTIFIER NOT NULL,
    [seller_account_id] UNIQUEIDENTIFIER NOT NULL,
    [request_hash]      CHAR(64)         NOT NULL,
    [listing_id]        UNIQUEIDENTIFIER NOT NULL,
    [response_json]     NVARCHAR(MAX)    NOT NULL,
    [completed_at]      DATETIME2(3)     NOT NULL,
    [created_at]        DATETIME2(3)     NOT NULL,

    CONSTRAINT [PK_market_listing_create_receipt] PRIMARY KEY CLUSTERED ([operation_id]),
    CONSTRAINT [FK_market_listing_create_receipt_seller_account] FOREIGN KEY ([seller_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_market_listing_create_receipt_listing] FOREIGN KEY ([listing_id])
        REFERENCES [dbo].[market_listing] ([listing_id]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [CK_market_listing_create_receipt_hash] CHECK (LEN([request_hash]) = 64),
    CONSTRAINT [CK_market_listing_create_receipt_response_json] CHECK (ISJSON([response_json]) = 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_market_listing_create_receipt_seller_operation]
    ON [dbo].[market_listing_create_receipt] ([seller_account_id], [operation_id]);
GO

-- ============================================================
-- AstralRecord\dbo.market_listing_source.md
-- ============================================================

CREATE TABLE [dbo].[market_listing_source] (
    [listing_id]         UNIQUEIDENTIFIER NOT NULL,
    [inventory_entry_id] UNIQUEIDENTIFIER NOT NULL,
    [quantity]           INT              NOT NULL,

    CONSTRAINT [PK_market_listing_source] PRIMARY KEY CLUSTERED ([listing_id], [inventory_entry_id]),
    CONSTRAINT [FK_market_listing_source_listing] FOREIGN KEY ([listing_id])
        REFERENCES [dbo].[market_listing] ([listing_id]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_market_listing_source_inventory_entry] FOREIGN KEY ([inventory_entry_id])
        REFERENCES [dbo].[inventory_entry] ([inventory_entry_id]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [CK_market_listing_source_quantity] CHECK ([quantity] >= 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_market_listing_source_inventory_entry]
    ON [dbo].[market_listing_source] ([inventory_entry_id]);
GO

-- ============================================================
-- AstralRecord\dbo.market_transaction.md
-- ============================================================

CREATE TABLE [dbo].[market_transaction] (
    [transaction_id]          UNIQUEIDENTIFIER NOT NULL,
    [listing_id]              UNIQUEIDENTIFIER NOT NULL,
    [seller_account_id]       UNIQUEIDENTIFIER NOT NULL,
    [buyer_account_id]        UNIQUEIDENTIFIER NOT NULL,
    [item_category]           NVARCHAR(50)     NOT NULL,
    [item_id]                 NVARCHAR(100)    NOT NULL,
    [instance_type]           NVARCHAR(30)         NULL,
    [instance_id]             UNIQUEIDENTIFIER     NULL,
    [quantity]                INT              NOT NULL,
    [currency_id]             NVARCHAR(50)     NOT NULL,
    [unit_price]              BIGINT           NOT NULL,
    [total_price]             BIGINT           NOT NULL,
    [fee_amount]              BIGINT           NOT NULL CONSTRAINT [DF_market_transaction_fee_amount] DEFAULT (0),
    [seller_proceeds]         BIGINT           NOT NULL,
    [valuation_signature]     NVARCHAR(300)        NULL,
    [valuation_snapshot_json] NVARCHAR(MAX)        NULL,
    [idempotency_key]         NVARCHAR(100)    NOT NULL,
    [affected_inventory_entry_ids_json] NVARCHAR(MAX) NULL,
    [completed_at]            DATETIME2(3)     NOT NULL,
    [created_at]              DATETIME2(3)     NOT NULL,
    [created_by]              UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_market_transaction] PRIMARY KEY CLUSTERED ([transaction_id]),
    CONSTRAINT [FK_market_transaction_listing] FOREIGN KEY ([listing_id])
        REFERENCES [dbo].[market_listing] ([listing_id]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_market_transaction_seller_account] FOREIGN KEY ([seller_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_market_transaction_buyer_account] FOREIGN KEY ([buyer_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [UQ_market_transaction_idempotency] UNIQUE ([buyer_account_id], [idempotency_key]),
    CONSTRAINT [CK_market_transaction_quantity] CHECK ([quantity] >= 1),
    CONSTRAINT [CK_market_transaction_price] CHECK ([unit_price] >= 1 AND [total_price] = [unit_price] * [quantity] AND [fee_amount] >= 0 AND [seller_proceeds] = [total_price] - [fee_amount]),
    CONSTRAINT [CK_market_transaction_valuation_json] CHECK ([valuation_snapshot_json] IS NULL OR ISJSON([valuation_snapshot_json]) = 1),
    CONSTRAINT [CK_market_transaction_affected_entries_json] CHECK ([affected_inventory_entry_ids_json] IS NULL OR ISJSON([affected_inventory_entry_ids_json]) = 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_market_transaction_listing]
    ON [dbo].[market_transaction] ([listing_id]);
GO

CREATE NONCLUSTERED INDEX [IX_market_transaction_item_completed]
    ON [dbo].[market_transaction] ([item_category], [item_id], [completed_at] DESC, [transaction_id] DESC);
GO

CREATE NONCLUSTERED INDEX [IX_market_transaction_completed]
    ON [dbo].[market_transaction] ([completed_at] DESC, [transaction_id] DESC);
GO

CREATE NONCLUSTERED INDEX [IX_market_transaction_category_completed]
    ON [dbo].[market_transaction] ([item_category], [completed_at] DESC, [transaction_id] DESC);
GO

CREATE NONCLUSTERED INDEX [IX_market_transaction_signature_completed]
    ON [dbo].[market_transaction] ([valuation_signature], [completed_at]);
GO

CREATE NONCLUSTERED INDEX [IX_market_transaction_seller]
    ON [dbo].[market_transaction] ([seller_account_id], [completed_at]);
GO

CREATE NONCLUSTERED INDEX [IX_market_transaction_buyer]
    ON [dbo].[market_transaction] ([buyer_account_id], [completed_at]);
GO

-- ============================================================
-- AstralRecord\dbo.market_price_snapshot.md
-- ============================================================

CREATE TABLE [dbo].[market_price_snapshot] (
    [snapshot_id]            UNIQUEIDENTIFIER NOT NULL,
    [listing_id]             UNIQUEIDENTIFIER     NULL,
    [transaction_id]         UNIQUEIDENTIFIER     NULL,
    [item_category]          NVARCHAR(50)     NOT NULL,
    [item_id]                NVARCHAR(100)    NOT NULL,
    [instance_type]          NVARCHAR(30)         NULL,
    [instance_id]            UNIQUEIDENTIFIER     NULL,
    [valuation_signature]    NVARCHAR(300)        NULL,
    [reference_scope]        NVARCHAR(50)     NOT NULL,
    [sample_count]           INT              NOT NULL,
    [confidence]             NVARCHAR(20)     NOT NULL,
    [sell_price]             BIGINT           NOT NULL,
    [suggested_unit_price]   BIGINT           NOT NULL,
    [reference_unit_price]   BIGINT               NULL,
    [allowed_min_unit_price] BIGINT           NOT NULL,
    [allowed_max_unit_price] BIGINT           NOT NULL,
    [judgement]              NVARCHAR(50)     NOT NULL,
    [roll_quality_score]     DECIMAL(8,4)         NULL,
    [roll_quality_bucket]    NVARCHAR(10)         NULL,
    [evaluated_at]           DATETIME2(3)     NOT NULL,
    [created_at]             DATETIME2(3)     NOT NULL,

    CONSTRAINT [PK_market_price_snapshot] PRIMARY KEY CLUSTERED ([snapshot_id]),
    CONSTRAINT [FK_market_price_snapshot_listing] FOREIGN KEY ([listing_id])
        REFERENCES [dbo].[market_listing] ([listing_id]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_market_price_snapshot_transaction] FOREIGN KEY ([transaction_id])
        REFERENCES [dbo].[market_transaction] ([transaction_id]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [CK_market_price_snapshot_sample_count] CHECK ([sample_count] >= 0),
    CONSTRAINT [CK_market_price_snapshot_confidence] CHECK ([confidence] IN (N'HIGH', N'MEDIUM', N'LOW')),
    CONSTRAINT [CK_market_price_snapshot_price] CHECK (
        [sell_price] >= 0
        AND [suggested_unit_price] >= 0
        AND ([reference_unit_price] IS NULL OR [reference_unit_price] >= 0)
        AND [allowed_min_unit_price] >= 0
        AND [allowed_max_unit_price] >= [allowed_min_unit_price]
    ),
    CONSTRAINT [CK_market_price_snapshot_roll_score] CHECK ([roll_quality_score] IS NULL OR [roll_quality_score] BETWEEN 0 AND 100)
);
GO

CREATE NONCLUSTERED INDEX [IX_market_price_snapshot_listing]
    ON [dbo].[market_price_snapshot] ([listing_id]);
GO

CREATE NONCLUSTERED INDEX [IX_market_price_snapshot_item_evaluated]
    ON [dbo].[market_price_snapshot] ([item_category], [item_id], [evaluated_at]);
GO

CREATE NONCLUSTERED INDEX [IX_market_price_snapshot_signature_evaluated]
    ON [dbo].[market_price_snapshot] ([valuation_signature], [evaluated_at]);
GO

-- ============================================================
-- AstralRecord\dbo.trade_commit.md
-- ============================================================

CREATE TABLE [dbo].[trade_commit] (
    [operation_id]          UNIQUEIDENTIFIER NOT NULL,
    [player_a_account_id]   UNIQUEIDENTIFIER NOT NULL,
    [player_b_account_id]   UNIQUEIDENTIFIER NOT NULL,
    [request_hash]          CHAR(64)         NOT NULL,
    [result_payload_json]   NVARCHAR(MAX)    NOT NULL,
    [completed_at]          DATETIME2(3)     NOT NULL,
    [created_at]            DATETIME2(3)     NOT NULL,
    [created_by]            UNIQUEIDENTIFIER NOT NULL,

    CONSTRAINT [PK_trade_commit] PRIMARY KEY CLUSTERED ([operation_id]),
    CONSTRAINT [FK_trade_commit_player_a_account] FOREIGN KEY ([player_a_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [FK_trade_commit_player_b_account] FOREIGN KEY ([player_b_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT [CK_trade_commit_different_accounts]
        CHECK ([player_a_account_id] <> [player_b_account_id]),
    CONSTRAINT [CK_trade_commit_result_payload_json]
        CHECK (ISJSON([result_payload_json]) = 1)
);
GO

CREATE NONCLUSTERED INDEX [IX_trade_commit_accounts_completed]
    ON [dbo].[trade_commit] ([player_a_account_id], [player_b_account_id], [completed_at]);
GO

-- ============================================================
-- Web の公開記録と通知状態は ManagementDB に保存する。
CREATE TABLE dbo.defense_channel (
    server_id NVARCHAR(64) NOT NULL CONSTRAINT PK_defense_channel PRIMARY KEY,
    revision INT NOT NULL,
    daily_enabled BIT NOT NULL,
    daily_start_time_jst NVARCHAR(5) NULL,
    configuration_json NVARCHAR(MAX) NOT NULL,
    updated_at_utc DATETIME2(3) NOT NULL,
    updated_by UNIQUEIDENTIFIER NOT NULL,
    last_runtime_poll_at_utc DATETIME2(3) NULL,
    last_runtime_instance_id UNIQUEIDENTIFIER NULL,
    registration_status VARCHAR(16) NULL,
    registered_count INT NULL,
    registration_reported_at_utc DATETIME2(3) NULL,
    CONSTRAINT CK_defense_channel_revision CHECK (revision > 0),
    CONSTRAINT CK_defense_channel_json CHECK (ISJSON(configuration_json) = 1),
    CONSTRAINT CK_defense_channel_daily CHECK (daily_enabled = 0 OR daily_start_time_jst IS NOT NULL),
    CONSTRAINT CK_defense_channel_registration CHECK (registration_status IS NULL OR registration_status IN ('CLOSED','OPEN','PREPARING')),
    CONSTRAINT CK_defense_channel_registered_count CHECK (registered_count IS NULL OR registered_count BETWEEN 0 AND 30)
);
CREATE TABLE dbo.defense_run (
    run_id UNIQUEIDENTIFIER NOT NULL CONSTRAINT PK_defense_run PRIMARY KEY,
    server_id NVARCHAR(64) NOT NULL,
    source VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL,
    operation_id UNIQUEIDENTIFIER NOT NULL,
    scheduled_at_utc DATETIME2(3) NULL,
    scheduled_date_jst DATE NULL,
    created_at_utc DATETIME2(3) NOT NULL,
    started_at_utc DATETIME2(3) NULL,
    ended_at_utc DATETIME2(3) NULL,
    last_heartbeat_at_utc DATETIME2(3) NULL,
    instance_id UNIQUEIDENTIFIER NULL,
    configuration_json NVARCHAR(MAX) NOT NULL,
    defense_level INT NULL,
    participant_count INT NULL,
    reason NVARCHAR(500) NULL,
    CONSTRAINT FK_defense_run_channel FOREIGN KEY (server_id) REFERENCES dbo.defense_channel(server_id),
    CONSTRAINT CK_defense_run_source CHECK (source IN ('MANUAL','DAILY')),
    CONSTRAINT CK_defense_run_status CHECK (status IN ('PENDING','RUNNING','STOP_REQUESTED','ENDED','ABORTED','SKIPPED')),
    CONSTRAINT CK_defense_run_json CHECK (ISJSON(configuration_json) = 1),
    CONSTRAINT CK_defense_run_participants CHECK (participant_count IS NULL OR participant_count BETWEEN 1 AND 30)
);
CREATE UNIQUE INDEX UX_defense_run_operation ON dbo.defense_run(operation_id);
CREATE UNIQUE INDEX UX_defense_run_daily ON dbo.defense_run(server_id,scheduled_date_jst) WHERE source='DAILY';
CREATE UNIQUE INDEX UX_defense_run_active ON dbo.defense_run(server_id)
    WHERE status IN ('PENDING','RUNNING','STOP_REQUESTED');
CREATE INDEX IX_defense_run_history ON dbo.defense_run(server_id,created_at_utc DESC);

CREATE TABLE dbo.defense_participant (
    run_id UNIQUEIDENTIFIER NOT NULL,
    account_id UNIQUEIDENTIFIER NOT NULL,
    user_uuid UNIQUEIDENTIFIER NOT NULL,
    active_seconds INT NOT NULL CONSTRAINT DF_defense_participant_active DEFAULT (0),
    is_afk BIT NOT NULL CONSTRAINT DF_defense_participant_afk DEFAULT (0),
    eliminated BIT NOT NULL CONSTRAINT DF_defense_participant_eliminated DEFAULT (0),
    CONSTRAINT PK_defense_participant PRIMARY KEY (run_id,account_id),
    CONSTRAINT FK_defense_participant_run FOREIGN KEY (run_id) REFERENCES dbo.defense_run(run_id),
    CONSTRAINT CK_defense_participant_active CHECK (active_seconds >= 0)
);
CREATE UNIQUE INDEX UX_defense_participant_user ON dbo.defense_participant(run_id,user_uuid);

CREATE TABLE dbo.defense_reward (
    run_id UNIQUEIDENTIFIER NOT NULL,
    account_id UNIQUEIDENTIFIER NOT NULL,
    defense_level INT NOT NULL,
    user_uuid UNIQUEIDENTIFIER NOT NULL,
    orb_item_id NVARCHAR(150) NOT NULL,
    orb_quantity INT NOT NULL,
    mail_id NVARCHAR(200) NOT NULL,
    created_at_utc DATETIME2(3) NOT NULL,
    delivered_at_utc DATETIME2(3) NULL,
    CONSTRAINT PK_defense_reward PRIMARY KEY (run_id,account_id,defense_level),
    CONSTRAINT FK_defense_reward_participant FOREIGN KEY (run_id,account_id)
        REFERENCES dbo.defense_participant(run_id,account_id),
    CONSTRAINT CK_defense_reward_level CHECK (defense_level >= 1),
    CONSTRAINT CK_defense_reward_quantity CHECK (orb_quantity >= 1)
);
CREATE UNIQUE INDEX UX_defense_reward_mail ON dbo.defense_reward(mail_id);
CREATE INDEX IX_defense_reward_pending ON dbo.defense_reward(created_at_utc) WHERE delivered_at_utc IS NULL;

CREATE TABLE dbo.defense_report (
    operation_id UNIQUEIDENTIFIER NOT NULL CONSTRAINT PK_defense_report PRIMARY KEY,
    run_id UNIQUEIDENTIFIER NOT NULL,
    kind VARCHAR(16) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    created_at_utc DATETIME2(3) NOT NULL,
    CONSTRAINT FK_defense_report_run FOREIGN KEY (run_id) REFERENCES dbo.defense_run(run_id),
    CONSTRAINT CK_defense_report_kind CHECK (kind IN ('STOP','STARTED','HEARTBEAT','ENDED','ABORTED','REWARD')),
    CONSTRAINT CK_defense_report_hash CHECK (LEN(request_hash) = 64)
);
GO

-- AstralRecord\dbo.market_web_purchase.md
CREATE TABLE [dbo].[market_web_purchase] (
    [operation_id] UNIQUEIDENTIFIER NOT NULL,
    [actor_user_uuid] UNIQUEIDENTIFIER NOT NULL,
    [buyer_account_id] UNIQUEIDENTIFIER NOT NULL,
    [listing_id] UNIQUEIDENTIFIER NOT NULL,
    [quantity] BIGINT NOT NULL,
    [status] NVARCHAR(16) NOT NULL,
    [transaction_id] UNIQUEIDENTIFIER NULL,
    [error_code] NVARCHAR(100) NULL,
    [created_at] DATETIME2(3) NOT NULL,
    [updated_at] DATETIME2(3) NOT NULL,
    CONSTRAINT [PK_market_web_purchase] PRIMARY KEY CLUSTERED ([operation_id]),
    CONSTRAINT [FK_market_web_purchase_buyer] FOREIGN KEY ([buyer_account_id])
        REFERENCES [dbo].[account] ([uuid]) ON DELETE NO ACTION,
    CONSTRAINT [FK_market_web_purchase_listing] FOREIGN KEY ([listing_id])
        REFERENCES [dbo].[market_listing] ([listing_id]) ON DELETE NO ACTION,
    CONSTRAINT [CK_market_web_purchase_quantity] CHECK ([quantity] > 0),
    CONSTRAINT [CK_market_web_purchase_status] CHECK ([status] IN (N'PENDING', N'COMPLETED', N'FAILED'))
);
GO

CREATE NONCLUSTERED INDEX [IX_market_web_purchase_account_status]
    ON [dbo].[market_web_purchase] ([buyer_account_id], [status], [created_at]);
GO

CREATE TABLE [dbo].[account_benefits] (
    [account_id] UNIQUEIDENTIFIER NOT NULL CONSTRAINT [PK_account_benefits] PRIMARY KEY,
    [instance_priority_uses] INT NOT NULL CONSTRAINT [DF_account_benefits_uses] DEFAULT (0),
    [doner_expires_at] DATETIME2(3) NULL,
    [astralder_expires_at] DATETIME2(3) NULL,
    [astralder_daily_credits_remaining] INT NOT NULL CONSTRAINT [DF_account_benefits_daily] DEFAULT (0),
    [last_daily_claim_date] DATE NULL,
    CONSTRAINT [FK_account_benefits_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid]),
    CONSTRAINT [CK_account_benefits_uses] CHECK ([instance_priority_uses] >= 0),
    CONSTRAINT [CK_account_benefits_daily] CHECK ([astralder_daily_credits_remaining] >= 0)
);
GO
CREATE TABLE [dbo].[account_benefit_operation] (
    [operation_id] UNIQUEIDENTIFIER NOT NULL CONSTRAINT [PK_account_benefit_operation] PRIMARY KEY,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [kind] NVARCHAR(16) NOT NULL,
    [request_hash] NVARCHAR(64) NOT NULL,
    [status] NVARCHAR(16) NOT NULL,
    [reason] NVARCHAR(100) NULL,
    [inventory_entry_id] UNIQUEIDENTIFIER NULL,
    [awarded_priority_uses] INT NOT NULL,
    [refunded] BIT NOT NULL,
    [created_at_utc] DATETIME2(3) NOT NULL,
    CONSTRAINT [FK_account_benefit_operation_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid])
);
GO
CREATE TABLE [dbo].[channel_boost] (
    [channel_id] NVARCHAR(64) NOT NULL CONSTRAINT [PK_channel_boost] PRIMARY KEY,
    [exp_multiplier] FLOAT NULL,
    [exp_expires_at] DATETIME2(3) NULL,
    [exp_operation_id] UNIQUEIDENTIFIER NULL,
    [exp_activator_name] NVARCHAR(100) NULL,
    [drop_multiplier] FLOAT NULL,
    [drop_expires_at] DATETIME2(3) NULL,
    [drop_operation_id] UNIQUEIDENTIFIER NULL,
    [drop_activator_name] NVARCHAR(100) NULL
);
GO
CREATE TABLE [dbo].[channel_boost_operation] (
    [operation_id] UNIQUEIDENTIFIER NOT NULL CONSTRAINT [PK_channel_boost_operation] PRIMARY KEY,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [channel_id] NVARCHAR(64) NOT NULL,
    [inventory_entry_id] UNIQUEIDENTIFIER NULL,
    [request_hash] NVARCHAR(64) NOT NULL,
    [status] NVARCHAR(16) NOT NULL,
    [reason] NVARCHAR(100) NULL,
    [boost_kind] NVARCHAR(16) NULL,
    [multiplier] FLOAT NULL,
    [expires_at] DATETIME2(3) NULL,
    [event_cursor] BIGINT NULL,
    [created_at] DATETIME2(3) NOT NULL
);
GO
CREATE TABLE [dbo].[channel_boost_event] (
    [event_cursor] BIGINT NOT NULL CONSTRAINT [PK_channel_boost_event] PRIMARY KEY,
    [operation_id] UNIQUEIDENTIFIER NOT NULL CONSTRAINT [UQ_channel_boost_event_operation] UNIQUE,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [channel_id] NVARCHAR(64) NOT NULL,
    [account_name] NVARCHAR(100) NOT NULL,
    [vip_tier] NVARCHAR(16) NOT NULL,
    [boost_kind] NVARCHAR(16) NOT NULL,
    [multiplier] FLOAT NOT NULL,
    [expires_at] DATETIME2(3) NOT NULL,
    [created_at] DATETIME2(3) NOT NULL
);
GO
CREATE TABLE [dbo].[channel_boost_cursor] (
    [id] INT NOT NULL CONSTRAINT [PK_channel_boost_cursor] PRIMARY KEY,
    [last_event_cursor] BIGINT NOT NULL
);
GO
INSERT INTO [dbo].[channel_boost_cursor] ([id], [last_event_cursor]) VALUES (1, 0);
GO
CREATE TABLE [dbo].[astrald_shop_purchase] (
    [operation_id] UNIQUEIDENTIFIER NOT NULL CONSTRAINT [PK_astrald_shop_purchase] PRIMARY KEY,
    [actor_user_uuid] UNIQUEIDENTIFIER NOT NULL,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [item_id] NVARCHAR(64) NOT NULL,
    [channel_id] NVARCHAR(64) NULL,
    [request_hash] NVARCHAR(64) NOT NULL,
    [price_paid_astrald] INT NOT NULL,
    [effect_type] NVARCHAR(64) NOT NULL,
    [effect_value] FLOAT NOT NULL,
    [duration_seconds] INT NULL,
    [status] NVARCHAR(16) NOT NULL,
    [reason] NVARCHAR(100) NULL,
    [response_json] NVARCHAR(MAX) NULL,
    [created_at] DATETIME2(3) NOT NULL,
    [updated_at] DATETIME2(3) NOT NULL,
    CONSTRAINT [CK_astrald_shop_purchase_status] CHECK ([status] IN (N'PENDING', N'COMPLETED', N'REJECTED'))
);
GO
CREATE INDEX [IX_astrald_shop_purchase_account_status] ON [dbo].[astrald_shop_purchase] ([account_id], [status], [created_at]);
GO
CREATE TABLE [dbo].[web_mail_currency_claim] (
    [operation_id] UNIQUEIDENTIFIER NOT NULL CONSTRAINT [PK_web_mail_currency_claim] PRIMARY KEY,
    [actor_user_uuid] UNIQUEIDENTIFIER NOT NULL,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [mail_id] NVARCHAR(200) NOT NULL,
    [request_hash] NVARCHAR(64) NOT NULL,
    [currency_rewards_json] NVARCHAR(MAX) NOT NULL,
    [has_non_currency_rewards] BIT NOT NULL,
    [status] NVARCHAR(16) NOT NULL,
    [reason] NVARCHAR(100) NULL,
    [response_json] NVARCHAR(MAX) NULL,
    [created_at] DATETIME2(3) NOT NULL,
    [updated_at] DATETIME2(3) NOT NULL,
    CONSTRAINT [CK_web_mail_currency_claim_status] CHECK ([status] IN (N'PENDING', N'COMPLETED', N'REJECTED'))
);
GO
CREATE UNIQUE INDEX [UX_web_mail_currency_claim_account_mail] ON [dbo].[web_mail_currency_claim] ([account_id], [mail_id]) WHERE [status] <> N'REJECTED';
GO
CREATE INDEX [IX_web_mail_currency_claim_account_status] ON [dbo].[web_mail_currency_claim] ([account_id], [status], [created_at]);
GO
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF OBJECT_ID(N'dbo.pet_instance', N'U') IS NULL
CREATE TABLE [dbo].[pet_instance] (
    [instance_id] UNIQUEIDENTIFIER NOT NULL CONSTRAINT [PK_pet_instance] PRIMARY KEY,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [species_id] NVARCHAR(64) NOT NULL,
    [item_id] NVARCHAR(100) NOT NULL,
    [is_egg] BIT NOT NULL,
    [origin] NVARCHAR(8) NOT NULL,
    [details_json] NVARCHAR(MAX) NOT NULL,
    [male_parent_id] UNIQUEIDENTIFIER NULL,
    [female_parent_id] UNIQUEIDENTIFIER NULL,
    [version] BIGINT NOT NULL CONSTRAINT [DF_pet_instance_version] DEFAULT (1),
    [created_at] DATETIME2(3) NOT NULL,
    [updated_at] DATETIME2(3) NOT NULL,
    [created_by] UNIQUEIDENTIFIER NOT NULL,
    [updated_by] UNIQUEIDENTIFIER NOT NULL,
    [is_deleted] BIT NOT NULL CONSTRAINT [DF_pet_instance_is_deleted] DEFAULT (0),
    [deleted_at] DATETIME2(3) NULL,
    CONSTRAINT [FK_pet_instance_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid]),
    CONSTRAINT [CK_pet_instance_origin] CHECK ([origin] IN (N'WILD',N'BRED')),
    CONSTRAINT [CK_pet_instance_details_json] CHECK (ISJSON([details_json]) = 1),
    CONSTRAINT [CK_pet_instance_version] CHECK ([version] >= 1),
    CONSTRAINT [CK_pet_instance_parent_pair] CHECK (([origin]=N'WILD' AND [male_parent_id] IS NULL AND [female_parent_id] IS NULL)
        OR ([origin]=N'BRED' AND [male_parent_id] IS NOT NULL AND [female_parent_id] IS NOT NULL AND [male_parent_id]<>[female_parent_id]))
);
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID(N'dbo.pet_instance') AND name=N'IX_pet_instance_owner')
CREATE INDEX [IX_pet_instance_owner] ON [dbo].[pet_instance] ([account_id],[is_deleted]);

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID(N'dbo.pet_instance') AND name=N'IX_pet_instance_deleted_at')
CREATE NONCLUSTERED INDEX [IX_pet_instance_deleted_at]
    ON [dbo].[pet_instance] ([deleted_at], [instance_id])
    WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;

IF OBJECT_ID(N'dbo.account_pet_state', N'U') IS NULL
CREATE TABLE [dbo].[account_pet_state] (
    [account_id] UNIQUEIDENTIFIER NOT NULL CONSTRAINT [PK_account_pet_state] PRIMARY KEY,
    [equipped_pet_id] UNIQUEIDENTIFIER NULL,
    [updated_at] DATETIME2(3) NOT NULL,
    [updated_by] UNIQUEIDENTIFIER NOT NULL,
    CONSTRAINT [FK_account_pet_state_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid]),
    CONSTRAINT [FK_account_pet_state_instance] FOREIGN KEY ([equipped_pet_id]) REFERENCES [dbo].[pet_instance] ([instance_id])
);

IF OBJECT_ID(N'dbo.pet_operation', N'U') IS NULL
CREATE TABLE [dbo].[pet_operation] (
    [operation_id] UNIQUEIDENTIFIER NOT NULL CONSTRAINT [PK_pet_operation] PRIMARY KEY,
    [account_id] UNIQUEIDENTIFIER NOT NULL,
    [request_hash] CHAR(64) NOT NULL,
    [response_json] NVARCHAR(MAX) NOT NULL,
    [affected_entry_ids_json] NVARCHAR(MAX) NOT NULL,
    [completed_at] DATETIME2(3) NOT NULL,
    CONSTRAINT [FK_pet_operation_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid]),
    CONSTRAINT [CK_pet_operation_json] CHECK (ISJSON([response_json])=1 AND ISJSON([affected_entry_ids_json])=1)
);
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID(N'dbo.pet_operation') AND name=N'IX_pet_operation_owner_completed')
CREATE INDEX [IX_pet_operation_owner_completed] ON [dbo].[pet_operation] ([account_id],[completed_at]);
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id=OBJECT_ID(N'dbo.inventory_entry') AND name=N'UX_inventory_entry_pet_instance')
CREATE UNIQUE INDEX [UX_inventory_entry_pet_instance] ON [dbo].[inventory_entry] ([instance_id])
    WHERE [is_deleted]=0 AND [instance_type] IN (N'PET',N'PET_EGG');
IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE parent_object_id=OBJECT_ID(N'dbo.inventory_entry') AND name=N'CK_inventory_entry_pet_quantity')
ALTER TABLE [dbo].[inventory_entry] ADD CONSTRAINT [CK_inventory_entry_pet_quantity]
    CHECK ([instance_type] NOT IN (N'PET',N'PET_EGG') OR [quantity]=1);
COMMIT;
GO

-- 管理者によるプレイヤー編集の排他セッション、サーバー退避確認、冪等操作台帳。
SET XACT_ABORT ON;
BEGIN TRANSACTION;

IF OBJECT_ID(N'dbo.player_admin_server_runtime', N'U') IS NULL
BEGIN
    CREATE TABLE [dbo].[player_admin_server_runtime] (
        [server_id] NVARCHAR(64) NOT NULL,
        [server_session_id] UNIQUEIDENTIFIER NOT NULL,
        [role] VARCHAR(16) NOT NULL,
        [enabled] BIT NOT NULL,
        [item_catalog_hash] CHAR(64) NULL,
        [class_catalog_hash] CHAR(64) NULL,
        [registered_at_utc] DATETIME2(3) NOT NULL,
        [last_seen_utc] DATETIME2(3) NOT NULL,
        CONSTRAINT [PK_player_admin_server_runtime] PRIMARY KEY CLUSTERED ([server_id]),
        CONSTRAINT [CK_player_admin_server_runtime_role] CHECK ([role] IN ('PROXY', 'LOBBY', 'RPG')),
        CONSTRAINT [CK_player_admin_server_runtime_seen] CHECK ([last_seen_utc] >= [registered_at_utc]),
        CONSTRAINT [CK_player_admin_server_runtime_catalog_hash] CHECK ([item_catalog_hash] IS NULL OR LEN([item_catalog_hash]) = 64),
        CONSTRAINT [CK_player_admin_server_runtime_class_catalog_hash] CHECK ([class_catalog_hash] IS NULL OR LEN([class_catalog_hash]) = 64)
    );
END;

IF OBJECT_ID(N'dbo.player_admin_edit_session', N'U') IS NULL
BEGIN
    CREATE TABLE [dbo].[player_admin_edit_session] (
        [edit_session_id] UNIQUEIDENTIFIER NOT NULL,
        [user_uuid] UNIQUEIDENTIFIER NOT NULL,
        [account_id] UNIQUEIDENTIFIER NOT NULL,
        [actor_user_uuid] UNIQUEIDENTIFIER NOT NULL,
        [reason] NVARCHAR(500) NOT NULL,
        [status] VARCHAR(32) NOT NULL,
        [revision] BIGINT NOT NULL,
        [expected_server_count] INT NOT NULL,
        [item_catalog_hash] CHAR(64) NULL,
        [class_catalog_hash] CHAR(64) NULL,
        [created_at_utc] DATETIME2(3) NOT NULL,
        [updated_at_utc] DATETIME2(3) NOT NULL,
        [expires_at_utc] DATETIME2(3) NOT NULL,
        [completed_at_utc] DATETIME2(3) NULL,
        CONSTRAINT [PK_player_admin_edit_session] PRIMARY KEY CLUSTERED ([edit_session_id]),
        CONSTRAINT [FK_player_admin_edit_session_user] FOREIGN KEY ([user_uuid]) REFERENCES [dbo].[user] ([uuid]),
        CONSTRAINT [FK_player_admin_edit_session_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account] ([uuid]),
        CONSTRAINT [CK_player_admin_edit_session_status] CHECK ([status] IN ('DRAINING', 'READY', 'APPLYING', 'COMPLETED', 'CANCELED', 'RECOVERY_REQUIRED')),
        CONSTRAINT [CK_player_admin_edit_session_revision] CHECK ([revision] >= 1),
        CONSTRAINT [CK_player_admin_edit_session_expected_servers] CHECK ([expected_server_count] >= 0),
        CONSTRAINT [CK_player_admin_edit_session_catalog_hash] CHECK ([item_catalog_hash] IS NULL OR LEN([item_catalog_hash]) = 64),
        CONSTRAINT [CK_player_admin_edit_session_class_catalog_hash] CHECK ([class_catalog_hash] IS NULL OR LEN([class_catalog_hash]) = 64),
        CONSTRAINT [CK_player_admin_edit_session_times] CHECK ([updated_at_utc] >= [created_at_utc] AND [expires_at_utc] > [created_at_utc] AND ([completed_at_utc] IS NULL OR [completed_at_utc] >= [created_at_utc]))
    );
END;

IF OBJECT_ID(N'dbo.player_admin_edit_drain', N'U') IS NULL
BEGIN
    CREATE TABLE [dbo].[player_admin_edit_drain] (
        [edit_session_id] UNIQUEIDENTIFIER NOT NULL,
        [server_id] NVARCHAR(64) NOT NULL,
        [server_session_id] UNIQUEIDENTIFIER NOT NULL,
        [saved] BIT NOT NULL,
        [offline] BIT NOT NULL,
        [ack_id] UNIQUEIDENTIFIER NULL,
        [acknowledged_at_utc] DATETIME2(3) NULL,
        CONSTRAINT [PK_player_admin_edit_drain] PRIMARY KEY CLUSTERED ([edit_session_id], [server_id]),
        CONSTRAINT [FK_player_admin_edit_drain_session] FOREIGN KEY ([edit_session_id]) REFERENCES [dbo].[player_admin_edit_session] ([edit_session_id]),
        CONSTRAINT [CK_player_admin_edit_drain_ack] CHECK (([ack_id] IS NULL AND [acknowledged_at_utc] IS NULL) OR ([ack_id] IS NOT NULL AND [acknowledged_at_utc] IS NOT NULL))
    );
END;

IF OBJECT_ID(N'dbo.player_admin_edit_operation', N'U') IS NULL
BEGIN
    CREATE TABLE [dbo].[player_admin_edit_operation] (
        [operation_id] UNIQUEIDENTIFIER NOT NULL,
        [edit_session_id] UNIQUEIDENTIFIER NOT NULL,
        [request_hash] CHAR(64) NOT NULL,
        [action] VARCHAR(16) NOT NULL,
        [response_json] NVARCHAR(MAX) NOT NULL,
        [before_json] NVARCHAR(MAX) NOT NULL,
        [after_json] NVARCHAR(MAX) NOT NULL,
        [created_at_utc] DATETIME2(3) NOT NULL,
        [audit_projected_at_utc] DATETIME2(3) NULL,
        CONSTRAINT [PK_player_admin_edit_operation] PRIMARY KEY CLUSTERED ([operation_id]),
        CONSTRAINT [FK_player_admin_edit_operation_session] FOREIGN KEY ([edit_session_id]) REFERENCES [dbo].[player_admin_edit_session] ([edit_session_id]),
        CONSTRAINT [CK_player_admin_edit_operation_hash] CHECK (LEN([request_hash]) = 64),
        CONSTRAINT [CK_player_admin_edit_operation_action] CHECK ([action] IN ('APPLY', 'CANCEL')),
        CONSTRAINT [CK_player_admin_edit_operation_json] CHECK (ISJSON([response_json]) = 1 AND ISJSON([before_json]) = 1 AND ISJSON([after_json]) = 1),
        CONSTRAINT [CK_player_admin_edit_operation_projection_time] CHECK ([audit_projected_at_utc] IS NULL OR [audit_projected_at_utc] >= [created_at_utc])
    );
END;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE [object_id] = OBJECT_ID(N'dbo.player_admin_edit_session') AND [name] = N'UX_player_admin_edit_session_active_user')
    CREATE UNIQUE INDEX [UX_player_admin_edit_session_active_user] ON [dbo].[player_admin_edit_session] ([user_uuid]) WHERE [status] IN ('DRAINING', 'READY', 'APPLYING', 'RECOVERY_REQUIRED');
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE [object_id] = OBJECT_ID(N'dbo.player_admin_edit_session') AND [name] = N'IX_player_admin_edit_session_account_status')
    CREATE INDEX [IX_player_admin_edit_session_account_status] ON [dbo].[player_admin_edit_session] ([account_id], [status]);
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE [object_id] = OBJECT_ID(N'dbo.player_admin_edit_drain') AND [name] = N'IX_player_admin_edit_drain_server_ack')
    CREATE INDEX [IX_player_admin_edit_drain_server_ack] ON [dbo].[player_admin_edit_drain] ([server_id], [server_session_id], [acknowledged_at_utc]);
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE [object_id] = OBJECT_ID(N'dbo.player_admin_edit_operation') AND [name] = N'IX_player_admin_edit_operation_projection')
    CREATE INDEX [IX_player_admin_edit_operation_projection] ON [dbo].[player_admin_edit_operation] ([created_at_utc]) WHERE [audit_projected_at_utc] IS NULL;

IF OBJECT_ID(N'dbo.stella_item_instance', N'U') IS NULL
BEGIN
    CREATE TABLE [dbo].[stella_item_instance] (
        [instance_id] UNIQUEIDENTIFIER NOT NULL,
        [account_id] UNIQUEIDENTIFIER NOT NULL,
        [item_id] NVARCHAR(100) NOT NULL,
        [item_kind] NVARCHAR(32) NOT NULL,
        [growth_level] INT NOT NULL CONSTRAINT [DF_stella_item_instance_growth_level] DEFAULT (0),
        [source_type] NVARCHAR(32) NOT NULL CONSTRAINT [DF_stella_item_instance_source_type] DEFAULT (N'DROP'),
        [details_json] NVARCHAR(MAX) NOT NULL CONSTRAINT [DF_stella_item_instance_details_json] DEFAULT (N'{}'),
        [version] BIGINT NOT NULL CONSTRAINT [DF_stella_item_instance_version] DEFAULT (1),
        [created_at] DATETIME2(3) NOT NULL CONSTRAINT [DF_stella_item_instance_created_at] DEFAULT (SYSUTCDATETIME()),
        [updated_at] DATETIME2(3) NOT NULL CONSTRAINT [DF_stella_item_instance_updated_at] DEFAULT (SYSUTCDATETIME()),
        [created_by] UNIQUEIDENTIFIER NOT NULL,
        [updated_by] UNIQUEIDENTIFIER NOT NULL,
        [is_deleted] BIT NOT NULL CONSTRAINT [DF_stella_item_instance_is_deleted] DEFAULT (0),
        [deleted_at] DATETIME2(3) NULL,
        CONSTRAINT [PK_stella_item_instance] PRIMARY KEY CLUSTERED ([instance_id]),
        CONSTRAINT [FK_stella_item_instance_account] FOREIGN KEY ([account_id]) REFERENCES [dbo].[account]([uuid]),
        CONSTRAINT [CK_stella_item_instance_growth_level] CHECK ([growth_level] BETWEEN 0 AND 10),
        CONSTRAINT [CK_stella_item_instance_details_json] CHECK (ISJSON([details_json]) = 1)
    );
END;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.stella_item_instance') AND name = N'IX_stella_item_instance_owner')
    CREATE NONCLUSTERED INDEX [IX_stella_item_instance_owner] ON [dbo].[stella_item_instance] ([account_id], [is_deleted]);
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.stella_item_instance') AND name = N'IX_stella_item_instance_deleted_at')
    CREATE NONCLUSTERED INDEX [IX_stella_item_instance_deleted_at] ON [dbo].[stella_item_instance] ([deleted_at], [instance_id]) WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.inventory_entry') AND name = N'UX_inventory_entry_stella_item_instance')
    CREATE UNIQUE NONCLUSTERED INDEX [UX_inventory_entry_stella_item_instance] ON [dbo].[inventory_entry] ([instance_id]) WHERE [is_deleted] = 0 AND [instance_type] = N'STELLA_ITEM';

COMMIT TRANSACTION;
GO
-- 統合した管理接続にこのビューの SELECT のみを許可する。ゲームデータ全体は公開しない。
IF DB_NAME() = N'AstralRecord'
    EXEC(N'CREATE VIEW dbo.network_vip AS
        SELECT u.uuid AS user_uuid, b.doner_expires_at, b.astralder_expires_at
        FROM dbo.[user] u
        JOIN dbo.account a ON a.uuid=u.account_id AND a.user_id=u.uuid AND a.is_deleted=0
        JOIN dbo.account_benefits b ON b.account_id=a.uuid
        WHERE u.is_deleted=0;');
GO
