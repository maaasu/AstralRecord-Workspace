# ManagementDB Migration Tool

`management-db-migrate.config.json` に明示登録した `ManagementDB` の migration SQL だけを非破壊で適用・検証する専用ランナーです（migration 一覧とスキーマ正本は [ManagementDB 設計](../../../00_docs/40_Database設計書/ManagementDB設計.md) および `00_docs/40_Database設計書/table-definitions/ManagementDB/` を参照）。

## 実行と検証

通常は `60_tool\deploy\api-resourcepack\deploy-prod.bat` が API 配置前に自動実行します。手動復旧時はリポジトリルートから実行します。

```powershell
.\60_tool\db\migrate-management\migrate.bat
# manifest と SQL 整合性のみ検証（DB へ接続・変更しない）
.\60_tool\db\migrate-management\migrate.bat --validate-only
```

- **接続解決**: 配置先 API の `appsettings.json` から `ConnectionStrings:Management` を優先読取し、未設定時は `ConnectionStrings:SqlServer` の DB 名のみを `ManagementDB` に置換します。
- **安全検査**: 登録済み SQL の SHA-256、接続先 DB 名、`USE` 文、各バッチ実行後の DB 名を検査し、`ManagementDB` 以外への接続・移動を拒否します。20260917 以降の `YYYYMMDD_` / `YYYYMMDD-` 形式 SQL が manifest から漏れた場合、または `dbo.player` / `dbo.schema_migration` が未作成の初回環境（`ManagementDB/init.sql` の適用が必要）では変更せず停止します。
- **ゲーム DB との分離**: ゲーム用 [migrate-game](../migrate-game/README.md) の対象や保護条件には関与しません。

## ネットワーク管理の初回導入

新規環境は [ManagementDB 初期化 SQL](../../../00_docs/40_Database設計書/table-definitions/ManagementDB/init.sql) を適用します。既存環境へネットワーク管理を初回導入する場合（通常ランナー対象外）は、バックアップ後に `00_docs/40_Database設計書/table-definitions/ManagementDB/migrations/20260916_managed_network_and_bans.sql` を `sqlcmd -S <対象> -E -b -d ManagementDB -i ...` で適用し、`dbo.network_settings` / `dbo.network_ban` / `dbo.network_management_audit` および `dbo.schema_migration` 登録を確認してから API → Proxy → ゲームサーバー / Web の順に配置します。

- Proxy・Lobby の接続先や権限管理は [AstralRecordProxy README](../../../10_plugin/AstralRecordProxy/README.md) および Web の `/Admin/Network` で設定します。
- 旧構成（管理 DB・ゲーム DB の初回統合が必要な場合のみ）は、同一ディレクトリの `check-operations.sql` で差分確認後、全サービス停止・バックアップのうえ `unify-operations.sql` を適用し、Dev 実行主体へ [本番 VIP ビュー](../../../00_docs/40_Database設計書/table-definitions/AstralRecord/dbo.network_vip.md) 等の最小権限を付与します。

## Webログイン変更時の配置

- 認証・信頼済みブラウザ・寄付等のスキーマ変更を含む更新では、API / Web 切替前にバックアップと `migrate.bat` 適用を完了させます。
- `WebAuth__AdditionalAdminPlayerUuids__0` は初回未初期化時のみ有効です。`/Admin/Network` で Web 管理者を登録した後は設定から削除してください。
- 認証・セッション・Discord OAuth 設定の詳細は [AstralRecordWeb README](../../../30_web/AstralRecordWeb/README.md)、[AstralRecordApi README](../../../20_api/AstralRecordApi/README.md) および `Program.cs` / `WebSessionEvents.cs` / `WebAuthController.cs` を参照してください。
