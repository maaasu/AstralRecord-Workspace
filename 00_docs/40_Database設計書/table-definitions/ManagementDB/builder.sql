-- ManagementDB の建築チケット。既存行を消さず、テーブル未作成時のみ導入する。
-- 管理スクリプトは API 停止中に実行し、SQLite からの転送は別工程とする。
SET XACT_ABORT ON;
IF DB_NAME() <> N'ManagementDB' OR NOT EXISTS (
    SELECT 1 FROM dbo.schema_migration WHERE migration_id = N'20261221_unify_operations')
    THROW 51317, 'Use the unified ManagementDB for build tickets.', 1;
BEGIN TRANSACTION;

IF OBJECT_ID(N'dbo.build_tickets', N'U') IS NULL
BEGIN
CREATE TABLE dbo.build_tickets (
    ticket_id nvarchar(36) NOT NULL PRIMARY KEY,
    short_id nvarchar(16) NOT NULL UNIQUE,
    title nvarchar(120) NULL,
    status nvarchar(32) NOT NULL,
    world_id nvarchar(100) NOT NULL,
    min_x int NOT NULL,
    min_y int NOT NULL,
    min_z int NOT NULL,
    max_x int NOT NULL,
    max_y int NOT NULL,
    max_z int NOT NULL,
    data_version int NOT NULL,
    owner_uuid nvarchar(36) NOT NULL,
    assigned_to_uuid nvarchar(36) NULL,
    note nvarchar(500) NULL,
    source_schem varbinary(max) NOT NULL,
    source_sha256 char(64) NOT NULL,
    source_bytes int NOT NULL,
    latest_revision int NOT NULL,
    created_at_utc bigint NOT NULL,
    updated_at_utc bigint NOT NULL
);
CREATE INDEX ix_build_tickets_updated ON dbo.build_tickets (updated_at_utc);
CREATE INDEX ix_build_tickets_world ON dbo.build_tickets (world_id);
END;

IF OBJECT_ID(N'dbo.build_ticket_revisions', N'U') IS NULL
BEGIN
CREATE TABLE dbo.build_ticket_revisions (
    ticket_id nvarchar(36) NOT NULL,
    revision int NOT NULL,
    source_type nvarchar(64) NOT NULL,
    submitted_by_uuid nvarchar(36) NULL,
    note nvarchar(500) NULL,
    candidate_schem varbinary(max) NOT NULL,
    candidate_sha256 char(64) NOT NULL,
    candidate_bytes int NOT NULL,
    created_at_utc bigint NOT NULL,
    PRIMARY KEY (ticket_id, revision),
    FOREIGN KEY (ticket_id) REFERENCES dbo.build_tickets(ticket_id)
);
END;

IF OBJECT_ID(N'dbo.builder_tokens', N'U') IS NULL
BEGIN
CREATE TABLE dbo.builder_tokens (
    user_uuid nvarchar(36) NOT NULL PRIMARY KEY,
    token_hash binary(32) NOT NULL UNIQUE,
    created_at_utc bigint NOT NULL,
    last_used_at_utc bigint NULL
);
END;

IF OBJECT_ID(N'dbo.builder_online_presence', N'U') IS NULL
BEGIN
CREATE TABLE dbo.builder_online_presence (
    user_uuid nvarchar(36) NOT NULL PRIMARY KEY,
    server_id nvarchar(64) NOT NULL CHECK (server_id = 'dev'),
    updated_at_utc bigint NOT NULL
);
END;

IF OBJECT_ID(N'dbo.builder_teleport_requests', N'U') IS NULL
BEGIN
CREATE TABLE dbo.builder_teleport_requests (
    target_server_id nvarchar(64) NOT NULL DEFAULT 'dev' CHECK (target_server_id = 'dev'),
    request_id nvarchar(36) NOT NULL PRIMARY KEY,
    user_uuid nvarchar(36) NOT NULL UNIQUE,
    ticket_id nvarchar(36) NOT NULL,
    short_id nvarchar(16) NOT NULL,
    world_id nvarchar(100) NOT NULL,
    min_x int NOT NULL,
    min_y int NOT NULL,
    min_z int NOT NULL,
    max_x int NOT NULL,
    max_y int NOT NULL,
    max_z int NOT NULL,
    created_at_utc bigint NOT NULL
);
END;

IF OBJECT_ID(N'dbo.builder_runtime_servers', N'U') IS NULL
BEGIN
CREATE TABLE dbo.builder_runtime_servers (
    server_id nvarchar(64) NOT NULL PRIMARY KEY CHECK (server_id = 'dev'),
    updated_at_utc bigint NOT NULL
);
END;

IF OBJECT_ID(N'dbo.builder_apply_requests', N'U') IS NULL
BEGIN
CREATE TABLE dbo.builder_apply_requests (
    target_server_id nvarchar(64) NOT NULL DEFAULT 'dev' CHECK (target_server_id = 'dev'),
    request_id nvarchar(36) NOT NULL PRIMARY KEY,
    ticket_id nvarchar(36) NOT NULL,
    short_id nvarchar(16) NOT NULL,
    revision int NOT NULL,
    requested_by_uuid nvarchar(36) NULL,
    source_label nvarchar(120) NOT NULL,
    status nvarchar(32) NOT NULL,
    changed_blocks int NULL,
    applied_block_entities int NULL,
    applied_entities int NULL,
    error_message nvarchar(500) NULL,
    created_at_utc bigint NOT NULL,
    updated_at_utc bigint NOT NULL
);
CREATE INDEX ix_builder_apply_status ON dbo.builder_apply_requests (status, created_at_utc);
END;

IF OBJECT_ID(N'dbo.builder_world_snapshots', N'U') IS NULL
BEGIN
CREATE TABLE dbo.builder_world_snapshots (
    world_id nvarchar(100) NOT NULL,
    server_id nvarchar(64) NOT NULL CHECK (server_id = 'dev'),
    display_name nvarchar(120) NOT NULL,
    category nvarchar(max) NOT NULL,
    is_temporary int NOT NULL,
    icon_material nvarchar(max) NULL,
    description nvarchar(max) NULL,
    generator_type nvarchar(max) NULL,
    dimension nvarchar(max) NULL,
    seed bigint NULL,
    flat_preset nvarchar(max) NULL,
    flat_layers nvarchar(max) NULL,
    source_world_id nvarchar(max) NULL,
    daylight_cycle int NOT NULL,
    fixed_time int NOT NULL,
    weather nvarchar(max) NOT NULL,
    spawn_x float NOT NULL,
    spawn_y float NOT NULL,
    spawn_z float NOT NULL,
    created_at_utc bigint NULL,
    updated_at_utc bigint NOT NULL,
    PRIMARY KEY (world_id, server_id)
);
END;

IF OBJECT_ID(N'dbo.builder_world_actions', N'U') IS NULL
BEGIN
CREATE TABLE dbo.builder_world_actions (
    target_server_id nvarchar(64) NOT NULL DEFAULT 'dev' CHECK (target_server_id = 'dev'),
    request_id nvarchar(36) NOT NULL PRIMARY KEY,
    action_type nvarchar(64) NOT NULL,
    world_id nvarchar(100) NOT NULL,
    requested_by_uuid nvarchar(36) NULL,
    payload_json nvarchar(max) NOT NULL,
    status nvarchar(32) NOT NULL,
    result_world_id nvarchar(max) NULL,
    error_message nvarchar(500) NULL,
    created_at_utc bigint NOT NULL,
    updated_at_utc bigint NOT NULL
);
CREATE INDEX ix_builder_world_actions_status ON dbo.builder_world_actions (status, created_at_utc);
END;

IF OBJECT_ID(N'dbo.builder_world_teleport_requests', N'U') IS NULL
BEGIN
CREATE TABLE dbo.builder_world_teleport_requests (
    target_server_id nvarchar(64) NOT NULL DEFAULT 'dev' CHECK (target_server_id = 'dev'),
    request_id nvarchar(36) NOT NULL PRIMARY KEY,
    user_uuid nvarchar(36) NOT NULL UNIQUE,
    world_id nvarchar(100) NOT NULL,
    created_at_utc bigint NOT NULL
);
END;
COMMIT;
