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

## 統合前に役職を Dev に揃える場合

`align-roles-to-dev.sql` は運営が Dev のロールを正本と決定した場合だけ、旧環境で手動実行します。通常の自動移行には含めません。SQL Server への接続先は `ManagementDB` です。

- Prod の Web 管理者・ゲーム管理者・ビルダー・ホワイトリストから Dev にない所属だけを削除し、Web 管理者フラグを揃えます。Dev の設定・チャンネル参加条件・定員・BAN・寄付・アカウントは変更しません。両ゲーム DB の有効ユーザーで、Dev の Web 管理者・ゲーム管理者以外の旧権限 99 を 0 に戻します。
- 両環境に4種類の配列が揃い、Web 管理者フラグと一致することが必要です。新規付与・昇格・管理者不在・未知の利用者・不正な UUID・重複は拒否します。切替後も残る Web 管理者本人が Prod にログインし、追加 UUID に頼らず管理できることを事前に確認してください。

1. Web・ゲーム・両 API・配信を停止し、管理 DB 2つとゲーム DB 2つを同時点で退避します。新しい接続で `align-roles-to-dev.sql` を1バッチとして実行し、件数・残る管理者数・`plan_sha256` を確認します。この段階では永続テーブルに書き込みません。
2. 同じ SQL Server の `ManagementDB` に接続して呼出元で `SET XACT_ABORT ON; SET TRANSACTION ISOLATION LEVEL SERIALIZABLE; BEGIN TRANSACTION;` を実行します。承認された大文字64桁をパラメーター `@plan` に渡し、`EXEC sys.sp_set_session_context @key=N'AstralRecord.AlignRolesPlan', @value=@plan;` を実行します。
3. **同じ接続・トランザクション**で `align-roles-to-dev.sql` を再実行し、続けて `check-operations.sql` を `GO` 区切りの全バッチで実行します。途中の例外は必ず後続を中止し、`XACT_STATE()<>0` ならロールバックして接続を閉じます。エラー後に処理を続行するクライアントは使用しないでください。
4. 検証時は成功してもロールバックします。適用時も再度計画と件数を照合し、承認済みの計画と一致して統合前検査に合格した場合だけ呼出元で確定します。差分があれば Prod の設定 revision を1増やし、既存の監査を残して設定の変更前後と旧権限の降格を `ManagementDB.dbo.network_management_audit` に追記します。
5. 統合前検査を再実行し、別工程の `unify-operations.sql` へ進みます。確定後の切り戻しではサービスの停止を維持し、4 DB を退避時点に揃えて復旧します。

DB に接続しない検査はローカルの ScriptDom を使用し、`pwsh -NoProfile -File 60_tool/db/migrate-management/align-roles-to-dev.tests.ps1` で実行します。

## Webログイン変更時の配置

- 認証・信頼済みブラウザ・寄付等のスキーマ変更を含む更新では、API / Web 切替前にバックアップと `migrate.bat` 適用を完了させます。
- `WebAuth__AdditionalAdminPlayerUuids__0` は初回未初期化時のみ有効です。`/Admin/Network` で Web 管理者を登録した後は設定から削除してください。
- 認証・セッション・Discord OAuth 設定の詳細は [AstralRecordWeb README](../../../30_web/AstralRecordWeb/README.md)、[AstralRecordApi README](../../../20_api/AstralRecordApi/README.md) および `Program.cs` / `WebSessionEvents.cs` / `WebAuthController.cs` を参照してください。
