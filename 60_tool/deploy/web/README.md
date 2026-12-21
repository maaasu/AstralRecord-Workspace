# Web ビルド・配布

`60_tool\deploy\web\deploy.bat` は、呼び出した作業ツリーの `30_web/AstralRecordWeb` を Release ビルドし、設定された Web サイトへ配置します。マスターデータエディタの「ビルド・反映」からも同じツールを実行できます。

| 操作 | コマンド |
|---|---|
| ビルド元・成果物・配置先の確認 | `60_tool\deploy\web\deploy.bat -Plan` |
| ビルドのみ | `60_tool\deploy\web\deploy.bat -BuildOnly` |
| ビルドと配布 | `60_tool\deploy\web\deploy.bat` |

設定は `-ConfigPath`、`deploy/_shared/deploy-debug.local.json`、`deploy/_shared/deploy-debug.config.json` の順で選びます。`web.projectPath` と `web.buildOutputPath` が `C:\AstralRecord-Workspace` 配下の既定パスを指す場合、呼び出した作業ツリーのパスに読み替えます。Windows の PowerShell 7 と .NET SDK 10 を使います。ビルドのみなら `web.enabled=false` でも実行できます。

配布には `web.enabled=true` と、`AstralRecordApi` を設定した配置先の `appsettings.json` が必要です。配置先は IIS のサイトルートを指定してください。認証など ManagementDB の移行や API の更新を伴う変更は、Web を切り替える前に対応する既存手順を実行します。[Web ログイン変更時の配置](../../db/migrate-management/README.md#webログイン変更時の配置)

Control 管理下では、登録済みの Web 配置先ディレクトリに対して Control 配置予約を取得します。更新は対象サイトの `app_offline.htm` を使って行い、中断・障害などで既に停止しているサイトは配布前に検出します。

配置済みの `appsettings*.json`（ゲームの参照先切替用 `appsettings.GameReference.json` を含む）、`web.config`、設定した保持ファイルとディレクトリを保全します。既存の `web.config` には IIS の環境変数やホスティング設定が含まれることがあります。更新が必要な場合は publish 出力の `web.config` と比較し、IIS の対象サイトで必要な変更を反映してください。配置先に `web.config` がない場合は publish 出力を配置します。

`web.backup.enabled=true` の場合、直下の `web.backup.folderName` に配布前の成果物を保存し、コピー失敗時はそこから復元します。バックアップはサイトの成果物や保持ディレクトリと別の名前を指定してください。復元できない場合やバックアップを無効にしている場合は、サイトの停止状態と Control の予約記録を保持します。運用者はバックアップと実行ログを照合してサイトを復旧し、停止マーカーと予約を解除してください。

## Web 版と公開ノート

配布の排他ロック取得後、配布先の公開済みノートとビルド成果物の内容を照合します。欠落や相違があればサイト停止前に中止します。単独公開した記事を配布元の作業ツリーにも反映し、再ビルドしてください。

配布に成功するとリリース管理の Web サイトに成果物の指紋と本番配布記録が残ります。公開サイトでの動作確認を記録した版をリリースノートに紐付けます。Web 版は配布履歴用で、再配布用バイナリや環境設定は保管しません。

## ゲームの参照先の切替

Prod / Dev の切替対象範囲と非公開設定（`AstralRecordApiDev:ApiKey`、`appsettings.GameReference.json`）の仕様は [AstralRecordWeb README](../../../30_web/AstralRecordWeb/README.md#3-ゲームの参照先切替) を、画面からの切替操作は [デスクトップ版エディタ](../../master-data-editor/DESKTOP.md#共通-web-の参照先) を参照してください。通常の Web 配布では両設定ファイルとも保全されます。
