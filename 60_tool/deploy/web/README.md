# 06 Web ビルド・配布

`60_tool\deploy\web\deploy.bat` は、呼び出した作業ツリーの `30_web/AstralRecordWeb` を Release ビルドし、設定された Web サイトへ配置します。マスタデータエディタの「ビルド・反映」からも同じツールを実行できます。

| 操作 | コマンド |
|---|---|
| ビルド元・成果物・配置先の確認 | `60_tool\deploy\web\deploy.bat -Plan` |
| ビルドのみ | `60_tool\deploy\web\deploy.bat -BuildOnly` |
| ビルドと配布 | `60_tool\deploy\web\deploy.bat` |

設定は `-ConfigPath`、`deploy/_shared/deploy-debug.local.json`、`deploy/_shared/deploy-debug.config.json` の順で選びます。`web.projectPath` と `web.buildOutputPath` が `C:\AstralRecord-Workspace` 配下の既定パスを指す場合、呼び出した作業ツリーのパスに読み替えます。Windows の PowerShell 7 と .NET SDK 10 を使います。ビルドのみなら `web.enabled=false` でも実行できます。

配布には `web.enabled=true` と、`AstralRecordApi` を設定した配置先の `appsettings.json` が必要です。配置先は IIS のサイトルートを指定してください。認証など ManagementDB の移行や API の更新を伴う変更は、Web を切り替える前に対応する既存手順を実行します。[Web ログイン変更時の配置](../../db/migrate-management/README.md#webログイン変更時の配置)

Control 管理下では、登録済みの Web 配置先ディレクトリに対して既存の 01 配置予約を取得します。更新は対象サイトの `app_offline.htm` を使って行い、中断・障害などで既に停止しているサイトは配布前に検出します。

配置済みの `appsettings*.json`、`web.config`、設定した保持ファイルとディレクトリを保全します。既存の `web.config` には IIS の環境変数やホスティング設定が含まれることがあります。更新が必要な場合は publish 出力の `web.config` と比較し、IIS の対象サイトで必要な変更を反映してください。配置先に `web.config` がない場合は publish 出力を配置します。

`web.backup.enabled=true` の場合、直下の `web.backup.folderName` に配布前の成果物を保存し、コピー失敗時はそこから復元します。バックアップはサイトの成果物や保持ディレクトリと別の名前を指定してください。復元できない場合やバックアップを無効にしている場合は、サイトの停止状態と Control の予約記録を保持します。運用者はバックアップと実行ログを照合してサイトを復旧し、停止マーカーと予約を解除してください。

## Web 版と公開ノート

配布の排他ロック取得後、配布先の公開済みノートとビルド成果物の内容を照合します。欠落や相違があればサイト停止前に中止します。単独公開した記事を配布元の作業ツリーにも反映し、再ビルドしてください。

配布に成功するとリリース管理の Web サイトに成果物の指紋と本番配布記録が残ります。公開サイトでの動作確認を記録した版をリリースノートに紐付けます。Web 版は配布履歴用で、再配布用バイナリや環境設定は保管しません。

## ゲームの参照先の切替

単一の Web で、全利用者のゲーム進行・スキルツリーの操作・討伐モブ図鑑をまとめて切り替える。[対象範囲](../../../30_web/AstralRecordWeb/README.md#ゲームの参照先) を確認する。

1. APP-01 と操作する PC から Dev API（APP-01 の HTTPS 1444）への名前解決と TLS 信頼を確認する。両 API の配布版で本人プロフィール、モブ図鑑、スキルツリーの状態・クラス・操作・取消の各エンドポイントが使えることを確認する。ヘルス応答だけでは世代の互換性は判断できない。
2. 配置先 `\\APP-01\app-01\AstralRecordWeb` の非公開 `appsettings.json` に `AstralRecordApiDev:ApiKey` を設定する。既存の `AstralRecordApi` は Prod のまま保つ。鍵をソース・ログに残さない。Web の IIS アプリプールには設定の読取権限だけを付け、操作担当者には共有の読取・一時ファイル作成・置換権限を付ける。
3. Web とデスクトップ版を更新する。初期状態で設定ファイルがなければ Prod。初回から Dev にする場合はサイト停止中に Web 配置先直下の `appsettings.GameReference.json` に、`target` が `dev`、`revision` が新しい GUID（ハイフンなし32桁）の JSON オブジェクトを置く。両設定ファイルは wwwroot の外に置き、公開 URL から直接取得できないことを確認する。通常の Web 配布では両ファイルとも保全される。
4. デスクトップ版の「共通 → Web の参照先設定」で現在値を確認する。Dev の選択にはデスクトップ側からの認証付きヘルス確認の成功が必要。保存後に Web でマイページを開き直し、対象環境のキャラクターとツリー、図鑑が表示されることを確認する。確認用の本人アカウントで、クラス表示・習得・結果照会・保留中の取消を確認する。
5. 切り戻す際は同じ画面から Prod を選択する。Dev が停止していても Prod に戻せる。Web は再起動不要で、次のリクエストから切り替わる。開いたままの画面は再読み込みする。切替前に受理済みの処理は取り消されない。
