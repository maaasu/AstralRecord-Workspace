# 06 Web ビルド・配布

`06-deploy-web.bat` は、呼び出した作業ツリーの `30_web/AstralRecordWeb` を Release ビルドし、設定された Web サイトへ配置します。マスタデータエディタの「ビルド・反映」からも同じツールを実行できます。

| 操作 | コマンド |
|---|---|
| ビルド元・成果物・配置先の確認 | `60_tool\06-deploy-web.bat -Plan` |
| ビルドのみ | `60_tool\06-deploy-web.bat -BuildOnly` |
| ビルドと配布 | `60_tool\06-deploy-web.bat` |

設定は `-ConfigPath`、`01-deploy-debug/deploy-debug.local.json`、旧 `deploy-debug/deploy-debug.local.json`、`01-deploy-debug/deploy-debug.config.json` の順で選びます。`web.projectPath` と `web.buildOutputPath` が `C:\AstralRecord-Workspace` 配下の既定パスを指す場合、呼び出した作業ツリーのパスに読み替えます。Windows の PowerShell 7 と .NET SDK 10 を使います。ビルドのみなら `web.enabled=false` でも実行できます。

配布には `web.enabled=true` と、`AstralRecordApi` を設定した配置先の `appsettings.json` が必要です。配置先は IIS のサイトルートを指定してください。認証など ManagementDB の移行や API の更新を伴う変更は、Web を切り替える前に対応する既存手順を実行します。[API/Web の初回設定](../CONFIGURATION.md#apiwebの初回設定) · [Web ログイン変更時の配置](../14-management-db-migrate/README.md#webログイン変更時の配置)

Control 管理下では、登録済みの Web 配置先ディレクトリに対して既存の 01 配置予約を取得します。更新は対象サイトの `app_offline.htm` を使って行い、中断・障害などで既に停止しているサイトは配布前に検出します。

配置済みの `appsettings*.json`、`web.config`、設定した保持ファイルとディレクトリを保全します。既存の `web.config` には IIS の環境変数やホスティング設定が含まれることがあります。更新が必要な場合は publish 出力の `web.config` と比較し、IIS の対象サイトで必要な変更を反映してください。配置先に `web.config` がない場合は publish 出力を配置します。

`web.backup.enabled=true` の場合、直下の `web.backup.folderName` に配布前の成果物を保存し、コピー失敗時はそこから復元します。バックアップはサイトの成果物や保持ディレクトリと別の名前を指定してください。復元できない場合やバックアップを無効にしている場合は、サイトの停止状態と Control の予約記録を保持します。運用者はバックアップと実行ログを照合してサイトを復旧し、停止マーカーと予約を解除してください。
