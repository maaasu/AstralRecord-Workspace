SET XACT_ABORT ON;

BEGIN TRANSACTION;

IF COL_LENGTH(N'dbo.account_skilltree_unlocked_node', N'selected_status') IS NULL
    ALTER TABLE dbo.account_skilltree_unlocked_node ADD selected_status nvarchar(64) NULL;

IF COL_LENGTH(N'dbo.skilltree_operation', N'selected_status') IS NULL
    ALTER TABLE dbo.skilltree_operation ADD selected_status nvarchar(64) NULL;

COMMIT TRANSACTION;
