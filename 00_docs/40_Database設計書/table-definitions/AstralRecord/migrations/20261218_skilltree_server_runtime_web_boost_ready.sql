-- Web購入のサーバーブースト受付準備状態を skilltree_server_runtime に保持する。API 更新前に適用する。
SET XACT_ABORT ON;
BEGIN TRANSACTION;

IF COL_LENGTH(N'dbo.skilltree_server_runtime', N'web_server_boost_ready') IS NULL
    ALTER TABLE [dbo].[skilltree_server_runtime]
        ADD [web_server_boost_ready] BIT NOT NULL
            CONSTRAINT [DF_skilltree_server_runtime_web_server_boost_ready] DEFAULT (0);

COMMIT TRANSACTION;
