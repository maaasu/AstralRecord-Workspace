-- ネクサスの聖典を付与するプラグインの更新前に API と併せて適用する。
SET XACT_ABORT ON;
BEGIN TRANSACTION;

IF COL_LENGTH(N'dbo.equipment_instance', N'nexus_origins_json') IS NULL
    ALTER TABLE [dbo].[equipment_instance] ADD [nexus_origins_json] NVARCHAR(100) NULL;

IF OBJECT_ID(N'dbo.CK_equipment_instance_nexus_origins', N'C') IS NULL
    EXEC sys.sp_executesql N'ALTER TABLE [dbo].[equipment_instance]
        ADD CONSTRAINT [CK_equipment_instance_nexus_origins]
        CHECK ([nexus_origins_json] IS NULL OR ISJSON([nexus_origins_json]) = 1);';

IF OBJECT_ID(N'dbo.equipment_nexus_registration', N'U') IS NULL
BEGIN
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
END;

IF OBJECT_ID(N'dbo.equipment_nexus_operation', N'U') IS NULL
BEGIN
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
END;

IF NOT EXISTS (SELECT 1 FROM sys.indexes
    WHERE object_id = OBJECT_ID(N'dbo.equipment_nexus_operation')
        AND name = N'IX_equipment_nexus_operation_account_created_at')
    CREATE NONCLUSTERED INDEX [IX_equipment_nexus_operation_account_created_at]
        ON [dbo].[equipment_nexus_operation] ([account_id], [created_at]);

COMMIT TRANSACTION;
