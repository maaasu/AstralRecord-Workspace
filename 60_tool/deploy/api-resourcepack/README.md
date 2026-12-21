# API とリソースパックの配布

Dev で一度ビルドし、動作を確認した版を Prod へ配布します。本番では API・両版パックを再生成しません。DB 移行は本番の設定と移行ツールで実行するため、版との互換性を確認してください。

配布計画時と停止直前に、配置先 appsettings.json の ConnectionStrings を確認します。Dev は AstralRecord_Dev / MasterDataDB_Dev / HistoryDB_Dev、Prod は各 DB の接尾辞なし、Management は両環境とも同じ SQL インスタンスの ManagementDB を明示します。旧 ManagementDB_Dev を指定したままでは配布できません。

エディタの計画で「Management」が共通 ManagementDB を指していないと表示された場合は、接続先だけを変更せず、[運営 DB の事前照合と統合](../../db/migrate-management/README.md)に従います。旧 API と新 API の混在を避け、運営データの移行と必要な権限を確認後に両環境を切り替え、計画を再取得します。

「形式不正」なら該当項目の SQL Server と DB 名の指定漏れ・重複を、「SQL Server が異なります」なら 4 項目のインスタンス名を照合してください。診断には期待する DB 名を表示します。実際の設定値・接続文字列・解析例外は出力しません。計画の成功だけでは実際の DB 権限や移行完了は保証されません。

```powershell
.\60_tool\deploy\api-resourcepack\deploy-dev.bat
. .\60_tool\deploy\_shared\ReleaseArtifacts.ps1
Get-ReleaseCandidates -Kind Api
Confirm-ReleaseCandidate -Kind Api -ReleaseId $id
.\60_tool\deploy\api-resourcepack\deploy-prod.bat -ReleaseId $id -Plan
.\60_tool\deploy\api-resourcepack\deploy-prod.bat -ReleaseId $id
```

- `$id` は Dev 配布完了時に表示された 64 桁の版 ID です。該当版を Dev でテストした後のみ確認を登録します。候補の種類は `Api`、`Filebase`、`Minestom` です。パックだけの高速更新では API 候補を作りません。
- `_shared/runs/releases/<種類>/<版ID>` は Git 管理外のローカル保存先です。コミットは参考情報です。版 ID は作成日時・ファイル一覧・内容ハッシュを含む台帳から算出し、確認・配布時に突き合わせます。確認記録はローカルの運用記録です。書き込み権限は配布担当者だけに限定してください。
- Dev 設定は `_shared/deploy-dev.local.json`、Prod 設定は `_shared/deploy-debug.local.json` です。Dev のパックは共通の配信先にも掲載されます。Prod 配布時は選択版を `manifest.json` として公開し、現行 `manifest-dev.json` と参照中のアーカイブを保持します。
- Dev の全体配布に続けて Minestom Dev を更新する場合、`deploy-dev.bat -SkipCompanionSync` で同じ API とパックの二重ビルドを防ぎます。
- 本番の DB 移行は、候補作成時に記録した移行プロジェクト・C# ソース・設定・SQL と照合した上で、配布時の作業ツリーから `dotnet run` で実行します。ハッシュのない旧候補や差分のある候補は配布できません。移行入力を元の版に戻すか、変更を含む Dev 版を再作成して動作を確認してください。DB の変更は API ファイルの復旧対象外です。

配布前に設定済みのゲーム・History・Management DB の migration と対象スキーマを検査します。各 migration 設定の `sourceApiAppsettingsPath` は、API 配布先の `appsettings.json` を指す必要があります。相対パスは各 migration 設定ファイルを基準に解決します。接続文字列は同ファイルから取得します。対象の接続文字列を migration 設定へ直接入力した場合は配布前に停止します。配置工程は `app_offline.htm` を使うため、APP-01 の API を共用する接続は短時間影響を受けます。

Java 版を [マニフェスト方式](../../../05_minestom/docs/ARCHITECTURE.md#共有リソースと辞書) で運用する Dev は、起動時に新しい SHA-1 を取得します。起動時には Dev の `action_ring_panel` と配布パックのパネル版が一致する必要があります。固定 URL と SHA-1 の構成では、パックを切り替える際に Dev 側の設定を配布版に合わせてから再起動します。既存の配布処理が保持する旧版は直前の 1 世代です。Java ZIP は既設の公開 Web の `/resource-packs/java/<sha1>.zip`、Bedrock は Geyser Extension の既存 API 経路で配布されます。

コピーに失敗した場合は、配布先のバックアップが有効ならファイルの復元を試みます。復元できなかった場合は `app_offline.htm` と Control 予約を保持します。配布先・バックアップ・ログを照合して API のファイルを復元し、停止マーカーを解除した後に API のヘルスと配布マニフェストを確認します。Control 管理下ではログに表示された予約 ID、lease ファイル、実行参照を使って同じ予約を照合し、CLI の `gate release --lease-file <lease> --outcome Failed --run-reference <実行参照> --expected-server-url <Control URL>` で解放してから再実行してください。[Control の予約と復旧](../../dev/control-gate/README.md)
