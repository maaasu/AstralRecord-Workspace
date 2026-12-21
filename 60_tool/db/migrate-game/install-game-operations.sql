-- unify-operations.sql から同一トランザクションで実行。環境と移行元の対応を固定する。
USE [$(Game)];
GO
IF NOT ((DB_NAME()=N'AstralRecord' AND N'$(Legacy)'=N'ManagementDB')
     OR (DB_NAME()=N'AstralRecord_Dev' AND N'$(Legacy)'=N'ManagementDB_Dev'))
    OR @@TRANCOUNT <> 1 THROW 51305, 'Unexpected game or legacy database.', 1;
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
INSERT dbo.defense_channel (server_id, revision, daily_enabled, daily_start_time_jst, configuration_json, updated_at_utc, updated_by, last_runtime_poll_at_utc, last_runtime_instance_id, registration_status, registered_count, registration_reported_at_utc)
SELECT server_id, revision, daily_enabled, daily_start_time_jst, configuration_json, updated_at_utc, updated_by, last_runtime_poll_at_utc, last_runtime_instance_id, registration_status, registered_count, registration_reported_at_utc FROM [$(Legacy)].dbo.defense_channel;
IF (SELECT COUNT_BIG(*) FROM dbo.defense_channel) <> (SELECT COUNT_BIG(*) FROM [$(Legacy)].dbo.defense_channel)
    THROW 51306, 'defense_channel row count mismatch.', 1;
INSERT dbo.defense_run (run_id, server_id, source, status, operation_id, scheduled_at_utc, scheduled_date_jst, created_at_utc, started_at_utc, ended_at_utc, last_heartbeat_at_utc, instance_id, configuration_json, defense_level, participant_count, reason)
SELECT run_id, server_id, source, status, operation_id, scheduled_at_utc, scheduled_date_jst, created_at_utc, started_at_utc, ended_at_utc, last_heartbeat_at_utc, instance_id, configuration_json, defense_level, participant_count, reason FROM [$(Legacy)].dbo.defense_run;
IF (SELECT COUNT_BIG(*) FROM dbo.defense_run) <> (SELECT COUNT_BIG(*) FROM [$(Legacy)].dbo.defense_run)
    THROW 51306, 'defense_run row count mismatch.', 1;
INSERT dbo.defense_participant (run_id, account_id, user_uuid, active_seconds, is_afk, eliminated)
SELECT run_id, account_id, user_uuid, active_seconds, is_afk, eliminated FROM [$(Legacy)].dbo.defense_participant;
IF (SELECT COUNT_BIG(*) FROM dbo.defense_participant) <> (SELECT COUNT_BIG(*) FROM [$(Legacy)].dbo.defense_participant)
    THROW 51306, 'defense_participant row count mismatch.', 1;
INSERT dbo.defense_reward (run_id, account_id, defense_level, user_uuid, orb_item_id, orb_quantity, mail_id, created_at_utc, delivered_at_utc)
SELECT run_id, account_id, defense_level, user_uuid, orb_item_id, orb_quantity, mail_id, created_at_utc, delivered_at_utc FROM [$(Legacy)].dbo.defense_reward;
IF (SELECT COUNT_BIG(*) FROM dbo.defense_reward) <> (SELECT COUNT_BIG(*) FROM [$(Legacy)].dbo.defense_reward)
    THROW 51306, 'defense_reward row count mismatch.', 1;
INSERT dbo.defense_report (operation_id, run_id, kind, request_hash, created_at_utc)
SELECT operation_id, run_id, kind, request_hash, created_at_utc FROM [$(Legacy)].dbo.defense_report;
IF (SELECT COUNT_BIG(*) FROM dbo.defense_report) <> (SELECT COUNT_BIG(*) FROM [$(Legacy)].dbo.defense_report)
    THROW 51306, 'defense_report row count mismatch.', 1;
-- 統合した管理接続にこのビューの SELECT のみを許可する。ゲームデータ全体は公開しない。
IF DB_NAME() = N'AstralRecord'
    EXEC(N'CREATE VIEW dbo.network_vip AS
        SELECT u.uuid AS user_uuid, b.doner_expires_at, b.astralder_expires_at
        FROM dbo.[user] u
        JOIN dbo.account a ON a.uuid=u.account_id AND a.user_id=u.uuid AND a.is_deleted=0
        JOIN dbo.account_benefits b ON b.account_id=a.uuid
        WHERE u.is_deleted=0;');
GO
