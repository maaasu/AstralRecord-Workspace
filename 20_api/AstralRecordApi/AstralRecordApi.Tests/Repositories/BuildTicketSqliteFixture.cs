namespace AstralRecordApi.Tests.Repositories;

// 本番 API のテーブル作成は ManagementDB の builder.sql に限定する。
internal static class BuildTicketSqliteFixture
{
    internal const string Sql = """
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
            server_id TEXT NOT NULL CHECK (server_id = 'dev'),
            updated_at_utc INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS builder_teleport_requests (
            target_server_id TEXT NOT NULL DEFAULT 'dev' CHECK (target_server_id = 'dev'),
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
            server_id TEXT PRIMARY KEY CHECK (server_id = 'dev'),
            updated_at_utc INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS builder_apply_requests (
            target_server_id TEXT NOT NULL DEFAULT 'dev' CHECK (target_server_id = 'dev'),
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
            server_id TEXT NOT NULL CHECK (server_id = 'dev'),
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
            target_server_id TEXT NOT NULL DEFAULT 'dev' CHECK (target_server_id = 'dev'),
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
            target_server_id TEXT NOT NULL DEFAULT 'dev' CHECK (target_server_id = 'dev'),
            request_id TEXT PRIMARY KEY,
            user_uuid TEXT NOT NULL UNIQUE,
            world_id TEXT NOT NULL,
            created_at_utc INTEGER NOT NULL
        );
        """;
}
