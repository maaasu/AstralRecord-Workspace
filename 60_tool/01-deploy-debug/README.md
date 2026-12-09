# Minestom Dev2 の配布・復旧

`60_tool\01-deploy-debug.bat` はゲームサーバーの通常の開発更新です。作業ツリーの `05_minestom` をビルド・テストします。配布は DEV-01 で行い、無人の Dev2 を正常停止して `99_Dev` に配置・起動します。既定では停止中の Dev2 も配布後に起動します。

エクスプローラーでバッチをダブルクリックすると、処理結果を表示してキー入力までウィンドウを開いておきます。失敗時は終了コードも表示します。

- `-KeepStopped` を指定すると、配布前から停止していた Dev2 は停止したままです。稼働中で無人の場合は正常停止・配布・再起動します。
- `-BuildOnly` はビルド・テストのみを実行します。
- `-Offline` はローカルの Maven キャッシュを使います。通常配布、`-KeepStopped`、`-BuildOnly` に指定できます。
- `-RecoverOnly` は中断した配布のファイルと稼働状態を復旧します。

稼働中にメソッド本体だけを差し替えるには [02番](../02-deploy-debug-plugin-only/README.md) を使います。配布対象、失敗時の復旧は[Dev2の配布手順](../19-minestom-dev2-deploy/README.md)に従います。

API やリソースパックも更新するときは [05 番](../05-deploy-api-resourcepack/README.md) の成功後に 01 を実行します。Dev2 がパックを固定 URL と SHA-1 で参照する環境では、[マニフェスト方式の設定](../../05_minestom/docs/ARCHITECTURE.md#共有リソースと辞書)を確認してください。

共有 Filebase は [03 番](../03-master-data-reload/README.md) で反映します。移行中の旧 Paper Dev を扱う場合は [Paper Dev の操作手順](Paper.md) を参照してください。
