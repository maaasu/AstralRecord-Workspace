# マスタの Dev 反映と Prod 配布

`master-data-reload/reload.bat` は保存済みの `40_filebase` から YAML・JSON・資料のスナップショットを作成し、Dev 専用フォルダへ同期します。コミット外の変更と削除も対象です。環境設定・隠しファイル・`99.work` は配布に含めません。

1. 通常更新または `-ServerAlreadyRunning` で Dev に反映します。Dev API のマスタ投入が成功した版を候補として保存します。稼働中の Dev は自動再読込を待つか `/masterdata reload` を使用します。
2. Dev で動作を確認後、[確認登録](../api-resourcepack/README.md)の種類に `Filebase` を指定します。
3. [メンテナンス配布](../maintenance/README.md)のフル実行でマスタ投入を有効にし、その版 ID を指定します。本番では配布前のデータを退避し、`99.work` を保持して入れ替えます。ファイルの復元では投入済み DB は元に戻りません。

## 初回切替

- APP-01 の `workspace/40_filebase` を本番に残し、同階層に `40_filebase-dev` を複製します。API 読取権限と更新権限を確認します。
- Dev のみ `AstralRecordApiDev/appsettings.json` の `FileDatabase.RootPath` と `_shared/deploy-dev.local.json` の `fileDatabase.deployPath` を新フォルダへ変更します。Control に同じパスを登録し、該当する `controlGate.bindings.paths` の `path` と `relativePath` を変更します。
- `maintenance.local.json` の `controlGate.bindings.paths` には、`_shared/deploy-debug.local.json` にある本番 Filebase の登録を追加します。
- Dev API に新しい設定を読み込ませ、Dev と本番の読取元、マスタ件数、既存データの一致を確認します。共有状態・設定不一致のときは通常更新・高速同期・本番へのマスタ配布を中止します。
- 切り戻す場合は配布を止めて退避した設定を戻します。共有状態のまま同期しないでください。
