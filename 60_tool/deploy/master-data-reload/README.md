# マスタの Dev 反映と Prod 配布

`60_tool\deploy\master-data-reload\reload.bat` は保存済みの `40_filebase` から YAML・JSON・資料のスナップショットを作成し、Dev 専用フォルダ（`40_filebase-dev`）へ同期します。コミット外の変更と削除も対象です。環境設定・隠しファイル・`99.work` は配布に含めません。

1. 通常更新または `-ServerAlreadyRunning` で Dev に反映します。Dev API のマスタ投入が成功した版を候補として保存します。稼働中の Dev は自動再読込を待つか `/masterdata reload` を使用します。
2. Dev で動作を確認後、[確認登録](../api-resourcepack/README.md) の種類に `Filebase` を指定します。
3. [メンテナンス配布](../maintenance/README.md) のフル実行でマスタ投入を有効にし、その版 ID を指定します。本番では配布前のデータを退避し、`99.work` を保持して入れ替えます（ファイルの復元では投入済み DB は元に戻りません）。
