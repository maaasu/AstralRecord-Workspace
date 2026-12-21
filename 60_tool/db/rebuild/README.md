# ゲーム DB の再構築

`rebuild.bat` は `AstralRecord`、`MasterDataDB`、`HistoryDB` の本番3 DB を削除して作り直します。元のゲームデータは復元しません。運営 DB と配置 DB は対象外です。

## 実行前に確認すること

1. すべてのゲームサーバー、API、Web、関連する配信・書き込み処理を停止し、復元可能なバックアップを確保してください。このツールはアプリを自動停止しません。
2. ゲーム DB と同じ SQL Server 上の `ManagementDB` に `20261221_unify_operations` の移行記録とリリースノート・通知・Web ログインコードの3表が必要です。旧退避 DB がある場合は、統合前に [旧復旧手順](../reset-keep-notes/README.md) を完了してください。
3. 寄付履歴、未配送、有償通貨、VIP、優先回数、保留中の購入のいずれかが検出された場合は初期化を止めます。残高・期限・購入状態を保全する場合はリセットせず元のゲーム DB を復元してください。
4. 初期化により残高・特典が消え、新規アカウントには寄付承認累計が再配布される仕様です。未確定の購入や配送を照合し、対象と影響について運用責任者が承認した場合に限り `--allow-benefit-reset` を追加します。`--yes` だけではこの確認を省略できません。

## 設定と実行

既定は `db-rebuild.config.json`、同じディレクトリに `db-rebuild.local.json` があればそちらを使います。`--config <パス>` で指定できます。各 DB の接続、ファイル配置先、システム UUID は明示設定を優先し、不足分を対象 API の設定から取得します。

`seedMasterData=true` の場合、`config.yml` を含む本番の Filebase を参照できることが必要です。API サーバーのローカルパスが使えない場合は `fileDatabase.rootPath` に対応する本番の共有パスを指定します。作業ツリーは自動探索しません。

リポジトリ直下から `60_tool\db\rebuild\rebuild.bat` を実行し、接続先を確認して `REBUILD` と入力します。ゲーム DB は `AstralRecord/init.sql` で防衛戦テーブルと `dbo.network_vip` を作成し、マスタと履歴は EF で初期化します。公開履歴・通知や過去の防衛戦報酬を再投入しません。

再開前に DB ユーザーと権限、共通管理接続からの `dbo.network_vip` の SELECT、マスタ投入結果を確認してください。途中失敗時は各アプリの停止を維持し、操作ログとバックアップを確認してください。

## DB に接続しない検証

`dotnet build 60_tool/db/reset-keep-notes` の後、PowerShell 7.2 以降で `60_tool/db/rebuild/operations-reset.tests.ps1` を実行します。初期化 SQL の分岐と拒否条件だけを検証します。
