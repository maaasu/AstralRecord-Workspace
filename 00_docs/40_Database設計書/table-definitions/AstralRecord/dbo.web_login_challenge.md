# 旧 Web ログインチャレンジ

発行・消費・期限切れ削除は [ManagementDB](../ManagementDB/dbo.web_login_challenge.md) で行います。ゲーム DB の旧表は、既存の `20261202_item_data_retention.sql` と `db-migrate.config.json` が `IX_web_login_challenge_expires_at` を作成・検査する互換用です。新規構築時は空表で、API は使用しません。
