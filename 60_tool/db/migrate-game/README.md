# Database Migration Tool

エンチャント固定化は `20261013_equipment_enchant_lock.sql` をゲームDBへ適用し、既存行を未固定（`is_locked=0`）で維持する。API更新前に適用し、全RPG Plugin更新完了後に固定を開始する。固定開始後は `isLocked` を送らない旧Pluginを混在させない。

`tests/enchant-lock-schema.integration.ps1` はローカルSQL Serverの一時DBで、固定化migrationの登録・スキーマ検査・既存行と新規行のfalse既定値・再実行時の固定状態保持を確認する。

既存のゲームDBまたはHistoryDBへ、対応する manifest に明示された本番 migration だけを順番に適用し、適用後のテーブル・列・型・NULL性・主キー・check制約・索引キー順を検査する。

装備個体の保護は `20261110_equipment_protection.sql` をAPI更新前にゲームDBへ適用する。既存行の `is_protected` は `0` で初期化する。APIと全RPG Pluginを対応版へ更新してからプレイヤーに保護機能を提供する。

## 実行

モルグラスのID変更は `20261115_rename_morgras_mob_id.sql` で討伐記録の `all_things_el` を `morgras` へ移行する。記録UUID・討伐数・初回/最新討伐日時・論理削除状態を保持する。同一アカウントに両IDが存在する場合は、合算方針を推測せず全変更前に停止する。RPGサーバーの保存を完了して停止し、migration、API更新、旧Mob YAMLを除いたFilebase配置・seed、新Pluginの配置を終えてから再開する。既存のダンジョン個体は持ち越さず、新規入場で確認する。HistoryDBの攻略履歴はイベント発生時のID・名称として保持する。

このデータ移行の検査は、DDLから作成した `mob_id = nvarchar(100)` と、既存のEFモデルから作成した `nvarchar(450)` の両方を受け入れる。列型・NOT NULL・主キー・アカウント/Mob索引の列順を検査し、移行で変更しない列幅やEF側にないCHECK制約は要求しない。SQL実行後のスキーマ検査で失敗した場合、データ更新が済んでいても移行履歴は未登録になり得る。SQL本文を変更せず、修正済みmanifestで同じバッチを再実行する。旧IDが残っていなければUPDATEは0件となり、検査通過後に履歴が登録される。

```powershell
C:\AstralRecord-Workspace\60_tool\db\migrate-game\migrate.bat
C:\AstralRecord-Workspace\60_tool\db\migrate-history\migrate.bat
```

ゲームDB用manifestは、設定の `connectionStrings.sqlServer` が空の場合、`sourceApiAppsettingsPath` の `ConnectionStrings:SqlServer` から解決する。HistoryDB用manifestは `connectionStringName: History` と `expectedDatabase: HistoryDB` を明示し、`connectionStrings.history` または `ConnectionStrings:History` から解決する。接続文字列や秘密情報は画面へ表示しない。

同じDBに対する並行実行は `sp_getapplock` で直列化し、最大120秒待機する。`dbo.schema_migration` にmigration IDとSQL本文のSHA-256を記録するため、適用済みSQLは再実行せず、適用済みIDの内容変更は失敗させる。migration SQL は `GO` バッチに分割して実行するが、各SQLのトランザクション境界はmigration自身の定義に従う。

SQL本文のハッシュには改行も含むため、各DBの`migrations/*.sql`はルートの`.gitattributes`でLF checkoutに固定する。2026-10-23のDEV-01では`core.autocrlf=true`によるCRLF checkoutが既存履歴との不一致を起こしていた。ゲームDBの適用済み20件はGit原本のLF本文と全件一致し、DB履歴やSQL本文を変更せずcheckoutを原本へ揃えて解消する。別環境で不一致が出た場合も、履歴のハッシュを書き換えたり内容確認なしに照合を省略したりしない。

属性を追加しただけでは既存checkoutのCRLFが残る場合がある。今回のDEV-01では、既存ファイルとGit原本の差がCRLFだけで、ステージ済みのSQL変更もないことを全件確認してから、SQL31件をGit原本のバイト列へ揃える。内容変更があるファイルは上書きせず調査する。`tests/migration-text-io.tests.ps1 -DotNetPath <SDKのdotnet.exe>`は一時Gitリポジトリの`core.autocrlf=true`で新しいcheckoutがLFになることと、CP932から起動した配布チェーンの日本語ログ・終了コード・元コードページの復元を検査する。本番DBへは接続しない。

manifestの `preExistingMigrationFileNames` には、過去に適用済みでこのrunnerから再実行しないSQLを明示する。migrationディレクトリに未登録のSQLがあれば終了コード1で停止するため、新規SQLのmanifest登録漏れを検出できる。このツールはDBを削除せず、適用またはスキーマ検査が失敗した場合は終了コード1を返す。`--validate-only` はDBへ接続せず、manifestとSQLファイルだけを検査する。

`20260923_rename_archer_shared_skill_ids.sql` はプレイヤーの習得スキルIDと旧形式バインド参照を移行する。ゲームサーバーを停止して入場を閉じた状態でDB migrationを適用し、Filebaseの配置とMasterDataDBのseedが完了するまでサーバーを再開しない。途中で習得スキルのAPI整合処理が走らないようにする。

新しい本番SQLを追加するときは、同じ変更で対象DBのmanifestに実行順と `expectation` を登録する。未適用のSQLを `preExistingMigrationFileNames` に入れて検査だけを通してはいけない。HistoryDBの `20260921_player_activity.sql` は、プレイヤー行動履歴8表を適用し、`dbo.schema_migration` へSQL hash付きで記録する。後続の `20260924_boss_activity_duration.sql` はボス攻略・参加者の2表とダンジョン攻略時間を、`20260925_player_activity_user_observation_index.sql` はイベント履歴の代表アカウント名検索用索引を追加する。攻略時間は開始・終了時刻から求める永続化計算列で、過去のダンジョン記録と旧APIの書き込みにも対応する。HistoryDB migration → API → Web → Plugin の順で適用する。

チャンネルブースト・Web有償ショップ・Webメール通貨受取は、ゲームDBの `20260926_channel_boost.sql`、`20260927_astrald_shop_purchase.sql`、`20260927_web_mail_currency_claim.sql` を使用する。API更新前に3つを適用し、Filebaseを配置・seedした後、RPG各チャンネルのPlugin、Proxy、Webを対応版へ更新する。オンライン購入・Webメール受取の確定にはRPG Pluginの保存処理が必要なため、旧JARのチャンネルを残さない。

登録漏れ・実行対象の取り違えは `tests/db-migrate.static.ps1`、ゲームDBの初回適用・履歴付き再実行・スキーマ不一致の拒否は `tests/db-migrate.integration.ps1`、HistoryDBの初回適用・履歴付き再実行・接続先DBの拒否は `tests/history-db-migrate.integration.ps1` で確認する。統合テストはローカルSQL Serverに一意名の使い捨てDBを作り、本番DBには接続しない。
