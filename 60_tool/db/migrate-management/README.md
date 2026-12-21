# ManagementDB Migration Tool

`20260917_web_credentials.sql`、`20260920_trusted_admin_browser.sql`、`20260926_donations.sql`、`20261002_player_admin_edit.sql`、`20261019_defense.sql` の明示登録済み migration だけを非破壊で適用・検査する専用runnerです。防衛戦の旧移行は未統合環境だけを対象とし、統合済みなら管理 DB に再作成しません。20260917以降の `YYYYMMDD_` / `YYYYMMDD-` 形式のSQLファイルがmanifestから漏れた場合は停止します。ゲーム用 `db-migrate` の対象や保護条件は変更しません。

`ConnectionStrings:Management` を配置先APIの `appsettings.json` から優先して読み、未設定時は同じ `ConnectionStrings:SqlServer` のDB名だけを `ManagementDB` に置換します。レビュー済みSQL本文のSHA-256、接続先、SQLの `USE`、各バッチ後のDB名を検査し、ManagementDB以外へ接続・移動しません。`dbo.player` と `dbo.schema_migration` がない初回環境では変更せず、`ManagementDB/init.sql` の適用を案内して停止します。

通常は `60_tool\deploy\api-resourcepack\deploy-prod.bat` が API 配置前に自動実行します。単独の手動復旧時だけ、次を実行します。

```powershell
.\60_tool\db\migrate-management\migrate.bat
```

`--validate-only` はmanifestとSQLだけを検査し、DBへ接続・変更しません。`tests/management-db-migrate.manifest.ps1` はDBなしで登録漏れとSQL改変の拒否を検証します。統合テストは `ASTRALRECORD_SQLSERVER_TEST_CONNECTION` を設定したローカルSQL Server上のランダム名DBだけを作成・削除します。

## ネットワーク管理の初回導入

ManagementDBを準備し、スキーマを確認してからAPI、Proxy、RPG/Webの順に配置します。新しいManagementDBには [初期化SQL](../../../00_docs/40_Database設計書/table-definitions/ManagementDB/init.sql) を適用します。既存環境の初回導入ではDBをバックアップし、接続先のサーバー名をAPIの配置先設定と照合して、下記のSQLを適用・確認します。この初回導入SQLは通常のmigrationランナーの登録対象外です。

作業ツリーのルートから実行します。Windows統合認証の例です。 `$networkSqlServer` には照合済みの接続先を指定します。

```powershell
$networkMigration = '00_docs/40_Database設計書/table-definitions/ManagementDB/migrations/20260916_managed_network_and_bans.sql'
sqlcmd -S $networkSqlServer -E -b -d ManagementDB -i $networkMigration
if ($LASTEXITCODE -ne 0) { throw 'ManagementDB network migration failed.' }

sqlcmd -S $networkSqlServer -E -b -d ManagementDB -Q "IF OBJECT_ID(N'dbo.network_settings', N'U') IS NULL OR OBJECT_ID(N'dbo.network_ban', N'U') IS NULL OR OBJECT_ID(N'dbo.network_management_audit', N'U') IS NULL OR NOT EXISTS (SELECT 1 FROM dbo.schema_migration WHERE migration_id = N'20260916_managed_network_and_bans') THROW 51020, 'Network migration verification failed.', 1;"
if ($LASTEXITCODE -ne 0) { throw 'ManagementDB network migration verification failed.' }
```

既存プレイヤーの件数、UUID、Web管理権限、公開状態が保持されていることを確かめてからAPIを配置します。

1. ProxyとLobbyの共通APIキーをAPIの設定に合わせます。RPGとAPIには共通APIキーと異なる専用の `api.networkModerationKey` / `Network:ModerationKey` を設定します。
2. 既存の管理者で Web の「ネットワーク設定」を保存し、管理者と各参加先を登録してから Proxy・Lobby を起動します。未初期化時は入場できません。[旧権限設定の廃止](../../../10_plugin/AstralRecordProxy/README.md)を参照してください。
3. Web管理画面のネットワーク設定で、チャンネル、定員、権限、ホワイトリスト、Discord通知を確認します。RPGの `network.channelName`、Lobbyの接続先、VelocityのサーバーIDを揃えます。
4. Velocityを公開入口にしてオンライン認証とmodern forwardingを構成します。バックエンド側（Minestom / Lobby）のポートはループバックまたはfirewallで直接接続を制限し、forwardingの共通secretを揃えます。ProxyとLobbyのAPI接続先は実際の配置に合わせ、本番のHTTPSでは証明書検証を使います。
5. Proxyの設定取得、入場、Webからの設定反映を確認します。BANを確認する場合は専用の検証ユーザーを使います。

## 既存の両環境を一度だけ統合する

通常配布の自動移行はこの操作を含みません。管理 DB とゲーム DB が同じ SQL Server にある旧構成を対象に、`60_tool/db/migrate-management` から SQLCMD で実施します。新規構築は統合後の各 `init.sql` を使用してください。

1. 読取専用の `sqlcmd -S <対象> -E -b -f 65001 -d ManagementDB -i check-operations.sql` で不一致の件数を確認します。ロール、旧権限・BAN、寄付・通知、未配達報酬などに差異があれば停止します。自動で権限を付与したり、台帳を統合したりしません。運営が正本を決定し、認証・連携先やプレイヤーの差分も点検してください。
2. Web、各 API、ゲーム、Proxy、配信処理を停止し、両環境のゲーム DB・管理 DB と認証鍵を同一時点で保全します。旧環境で処理中の配信や決済を解消し、同じ確認を再実施します。
3. `sqlcmd -S <対象> -E -b -f 65001 -d ManagementDB -i unify-operations.sql` は照合を再実行し、単一トランザクションで新しい表と本番 VIP ビューを作成します。本番のノート・通知状態、各環境の未使用コードと防衛戦をコピーし、ゲームと管理の旧表は残します。既存の共通認証・BAN・寄付・Discord は本番側を保持します。既存の配布済み・配達済み履歴は再発行しません。
4. 両 API の `ConnectionStrings:Management` を ManagementDB に設定します。Dev の実行主体には [本番 VIP ビュー](../../../00_docs/40_Database設計書/table-definitions/AstralRecord/dbo.network_vip.md) の SELECT と共通ログインコードの読取・発行・失効に必要な権限だけを追加し、管理情報への包括的な書込権限を与えません。関連テーブルの読取権限も確認します。
5. 両 API を更新してからアプリを再開し、Dev のコードで本人としてログインできること、Dev で管理変更・課金・実通知ができないこと、件数と配達履歴の一致を確認します。失敗時は停止を維持し、移行記録を照合して同一時点の DB・設定・バイナリに戻します。旧表だけで再稼働しないでください。

## Webログイン変更時の配置

- `WebAuth__AdditionalAdminPlayerUuids__0` は初回のみ使用できます。管理 DB にネットワーク設定が一件もなく Web 管理者もいない場合に限り、本人の初回ログイン後、設定した UUID に Web 管理を許可します。
- 最初の設定保存で必ず Web 管理者を登録してください。以後は `/Admin/Network` で管理し、追加 UUID 設定は取り除きます。ゲームの旧 permission による自動昇格はありません。
- 自分のキャラクターを編集中は、参加停止により自分のログインコードを発行できません。削除に再認証が必要になった場合は編集を取り消し、Web管理を許可済みの別アカウントで操作してください。

- APIとWebを更新する前にManagementDBをバックアップし、認証情報と信頼済みブラウザのmigrationを適用します。Web切替では旧インスタンスを停止し、既存ブラウザの再ログインと管理画面へのアクセスを確認します。
- リバースプロキシ配下では接続元IPの扱いを確認し、複数Webインスタンスを運用する場合は境界側でも試行回数を制限します。
- パスワード変更の確定が分からない場合は、再ログインして設定を確認します。ゲーム内コードでの復旧はMinecraftサーバーが利用できる環境で行います。
- Cookie・認証世代の実装は [Webの起動設定](../../../30_web/AstralRecordWeb/AstralRecordWeb/Program.cs) と [Webのセッション検証](../../../30_web/AstralRecordWeb/AstralRecordWeb/Authorization/WebSessionEvents.cs)、API側は [WebAuthController](../../../20_api/AstralRecordApi/AstralRecordApi/Controllers/WebAuthController.cs) を参照します。

## 寄付とDiscord連携の配置

1. ManagementDBの `20260926_donations.sql` を適用し、有償通貨のFilebaseをMasterDataDBへseedしてから、API・Web・ゲームサーバーを配置します。新規DBは初期化SQLを使います。
2. APIとWebの `Donations__WebKey` に共通APIキーと異なる同じ値を設定し、`Donations__DiscordClientId` と `Donations__DiscordClientSecret` を揃えます。APIには `Donations__DiscordGuildId`、Webには `Donations__DiscordRedirectUri` を設定します。Discord側の登録と、WebのHTTPSコールバック `/Donations/Discord` のURLを一致させます。
3. APIの `DataProtection__KeyPath` をデプロイ先と分離した永続ディレクトリに設定し、API実行アカウントだけに読み書きを許可します。複数インスタンスでは同じアプリ名と鍵を使用します。暗号化済みのDiscord OAuth情報と旧申請の明細を復元できるよう、ManagementDBと鍵を整合したバックアップとして保管します。
