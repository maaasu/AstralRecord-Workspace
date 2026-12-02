-- 既存の論理削除行は削除日時が不明なので NULL のまま保持する。
SET XACT_ABORT ON;

BEGIN TRANSACTION;

IF COL_LENGTH(N'dbo.equipment_instance', N'deleted_at') IS NULL
    ALTER TABLE [dbo].[equipment_instance] ADD [deleted_at] DATETIME2(3) NULL;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.equipment_instance')
    AND name = N'IX_equipment_instance_deleted_at')
    EXEC sys.sp_executesql N'CREATE NONCLUSTERED INDEX [IX_equipment_instance_deleted_at]
        ON [dbo].[equipment_instance] ([deleted_at], [equipment_instance_id])
        WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;';

IF COL_LENGTH(N'dbo.inventory_entry', N'deleted_at') IS NULL
    ALTER TABLE [dbo].[inventory_entry] ADD [deleted_at] DATETIME2(3) NULL;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.inventory_entry')
    AND name = N'IX_inventory_entry_deleted_at')
    EXEC sys.sp_executesql N'CREATE NONCLUSTERED INDEX [IX_inventory_entry_deleted_at]
        ON [dbo].[inventory_entry] ([deleted_at], [inventory_entry_id])
        WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;';

IF COL_LENGTH(N'dbo.equipment_loadout_slot', N'deleted_at') IS NULL
    ALTER TABLE [dbo].[equipment_loadout_slot] ADD [deleted_at] DATETIME2(3) NULL;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.equipment_loadout_slot')
    AND name = N'IX_equipment_loadout_slot_deleted_at')
    EXEC sys.sp_executesql N'CREATE NONCLUSTERED INDEX [IX_equipment_loadout_slot_deleted_at]
        ON [dbo].[equipment_loadout_slot] ([deleted_at], [equipment_loadout_slot_id])
        WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;';

IF COL_LENGTH(N'dbo.pet_instance', N'deleted_at') IS NULL
    ALTER TABLE [dbo].[pet_instance] ADD [deleted_at] DATETIME2(3) NULL;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.pet_instance')
    AND name = N'IX_pet_instance_deleted_at')
    EXEC sys.sp_executesql N'CREATE NONCLUSTERED INDEX [IX_pet_instance_deleted_at]
        ON [dbo].[pet_instance] ([deleted_at], [instance_id])
        WHERE [is_deleted] = 1 AND [deleted_at] IS NOT NULL;';

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.web_login_challenge')
    AND name = N'IX_web_login_challenge_expires_at')
    CREATE NONCLUSTERED INDEX [IX_web_login_challenge_expires_at]
        ON [dbo].[web_login_challenge] ([expires_at], [challenge_id]);

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID(N'dbo.market_listing')
    AND name = N'IX_market_listing_source_inventory_entry_id')
    CREATE NONCLUSTERED INDEX [IX_market_listing_source_inventory_entry_id]
        ON [dbo].[market_listing] ([source_inventory_entry_id])
        WHERE [source_inventory_entry_id] IS NOT NULL;

COMMIT TRANSACTION;
