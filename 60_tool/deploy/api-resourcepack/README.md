# API とリソースパックの配布

`60_tool\deploy\api-resourcepack\deploy-prod.bat`、または Master Data Editor の「ビルド・反映」から実行します。APP-01 の既存 API と Java・Bedrock のリソースパックを同じ成果物として配布します。

```powershell
.\60_tool\deploy\api-resourcepack\deploy-prod.bat -Plan
.\60_tool\deploy\api-resourcepack\deploy-prod.bat
.\60_tool\deploy\minestom-dev\deploy-dev.bat
```

`-Plan` では配布先、設定、ソースを表示します。05 の配布後に [01 番](../../deploy/minestom-dev/README.md) を実行すると、Dev のビルド・配置・再起動に進みます。共有マスターも変更した回は [03 番](../../deploy/master-data-reload/README.md) の手順で Filebase 同期と seed を行います。

設定は [旧 Paper 更新と共用](../../deploy/minestom-dev/Paper.md) です。明示の `-ConfigPath`、`01-deploy-debug/deploy-debug.local.json`、旧配置の `deploy-debug/deploy-debug.local.json`、`01-deploy-debug/deploy-debug.config.json` の順に選びます。Control 管理下では既存の API ディレクトリと Environment を予約します。API のビルド出力先と配布先には旧 Paper 更新・10 と共通のロックを取ります。

配布前に設定済みのゲーム・History・Management DB の migration と対象スキーマを検査します。各 migration 設定の `sourceApiAppsettingsPath` は、API 配布先の `appsettings.json` を指す必要があります。相対パスは各 migration 設定ファイルを基準に解決します。接続文字列は同ファイルから取得します。対象の接続文字列を migration 設定へ直接入力した場合は配布前に停止します。配置工程は `app_offline.htm` を使うため、APP-01 の API を共用する接続は短時間影響を受けます。

Java 版を [マニフェスト方式](../../../05_minestom/docs/ARCHITECTURE.md#共有リソースと辞書) で運用する Dev は、起動時に新しい SHA-1 を取得します。起動時には Dev の `action_ring_panel` と配布パックのパネル版が一致する必要があります。固定 URL と SHA-1 の構成では、パックを切り替える際に Dev 側の設定を配布版に合わせてから再起動します。既存の配布処理が保持する旧版は直前の 1 世代です。Java ZIP は既設の公開 Web の `/resource-packs/java/<sha1>.zip`、Bedrock は Geyser Extension の既存 API 経路で配布されます。

コピーに失敗した場合は、配布先のバックアップが有効ならファイルの復元を試みます。復元できなかった場合は `app_offline.htm` と Control 予約を保持します。配布先・バックアップ・ログを照合して API のファイルを復元し、停止マーカーを解除した後に API のヘルスと配布マニフェストを確認します。Control 管理下ではログに表示された予約 ID、lease ファイル、実行参照を使って同じ予約を照合し、CLI の `gate release --lease-file <lease> --outcome Failed --run-reference <実行参照> --expected-server-url <Control URL>` で解放してから再実行してください。[Control の予約と復旧](../../dev/control-gate/README.md)
