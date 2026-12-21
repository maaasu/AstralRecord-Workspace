# 建築チケットの移行

旧 `BuilderSchematics:RootPath` 配下の `build-tickets.db` を、両 API が使用する [ManagementDB の建築テーブル](../../../00_docs/40_Database設計書/table-definitions/ManagementDB/dbo.builder.md) に一度だけ取り込む。アップロード専用保管とワールドは移行対象外。

## 実行前

1. 旧 API で待機・処理中の反映、ワールド操作、移動要求を完了する。新規受付を止め、Dev と両 API を停止し、最後の同期から15秒以上待つ。保留要求があれば旧環境に戻って確認する。
2. 旧 SQLite（WAL を含む整合したバックアップ）、共通 ManagementDB と API 設定を退避する。各 API の DB が別なら両方を指定する。同じ DB を参照している場合は1回だけ指定する。
3. 既存 DB は先に [運営 DB の統合](../migrate-management/README.md) を完了する。新規 DB に限り `ManagementDB/init.sql` を使う。いずれも共通の `ManagementDB` に接続してから [builder.sql](../../../00_docs/40_Database設計書/table-definitions/ManagementDB/builder.sql) を適用する。新旧 API を同時に稼働させない。対象の建築テーブルはすべて空であること。API の `ConnectionStrings:Management` は必ず共通 ManagementDB を指すこと。

## 事前検査と適用

PowerShell から、移行元 SQLite のパスを `$source`、移行用の非公開 API 設定ファイルのパスを `$settings` に入れて実行する。複数の移行元があるときは各回とも同じ順で `--source` を繰り返す。接続文字列や認証情報をコマンドラインに渡さない。

```powershell
$project = '60_tool/db/builder-migration/BuilderMigration.csproj'
dotnet run --project $project -- --source $source
dotnet run --project $project -- --source $source --settings $settings
dotnet run --project $project -- --source $source --settings $settings --apply $plan
```

- 1行目の実行は移行元だけを読み取る。次は移行先の確認を含む。検査だけでは書き込まない。対象テーブルの排他ロックを取得するので利用停止中に行う。
- 事前検査で示された対象件数と接続先を確認し、計画 ID を `$plan` に指定した最終行だけが適用する。ID・短縮 ID・範囲・認証記録の競合、版やバイナリの不整合、処理中の要求、移行先の既存行、計画の差異は拒否する。自動統合・上書きはしない。
- チケット・提出版・個人トークンのハッシュ・完了済みの処理記録を転送する。接続状態・オンライン情報・ワールドの一時情報は新たな Dev 同期で再構成する。実行要求の再送はしない。
- 件数検査と `dbo.schema_migration` の `manual.builder-tickets.sqlite.v1` 記録を含めて単一トランザクションで確定する。適用時にはこれらのテーブルへの書き込み権限も必要。エラー時は再実行前に適用記録と件数を確認する。

## 確認と切り戻し

両 API を更新し、最初に管理 DB 内の件数・版と図面のハッシュを照合する。既存の7日間の有効期限は保持するため、期限切れのチケットは API の利用開始後に削除され得る。次に Dev のみで同期し、Web から対象のチケットが読み取れることを確認する。問題があれば新規受付を再開せず両 API を止め、旧バイナリ・設定と退避した SQLite で復旧する。共通 ManagementDB 全体の巻き戻しは他の運用データにも影響するため自動で行わない。
