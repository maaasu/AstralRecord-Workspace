-- ステラシード固有アイテム（観測盤・ステラの種・結実の観測盤）の個体テーブルと保持削除インデックスを追加する。
SET XACT_ABORT ON;

BEGIN TRANSACTION;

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

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.stella_item_instance')
    AND name = N'IX_stella_item_instance_owner')
    CREATE NONCLUSTERED INDEX [IX_stella_item_instance_owner]
        ON [dbo].[stella_item_instance] ([account_id], [is_deleted]);

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.stella_item_instance')
    AND name = N'IX_stella_item_instance_deleted_at')
    EXEC sys.sp_executesql N'CREATE NONCLUSTERED INDEX [IX_stella_item_instance_deleted_at]
        ON [dbo].[stella_item_instance] ([deleted_at], [instance_id])
        WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;';

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.inventory_entry')
    AND name = N'UX_inventory_entry_stella_item_instance')
    EXEC sys.sp_executesql N'CREATE UNIQUE NONCLUSTERED INDEX [UX_inventory_entry_stella_item_instance]
        ON [dbo].[inventory_entry] ([instance_id])
        WHERE [is_deleted] = 0 AND [instance_type] = N''STELLA_ITEM'';';

COMMIT TRANSACTION;
