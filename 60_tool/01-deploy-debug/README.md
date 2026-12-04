# Dev2 の再起動付き更新

`60_tool\01-deploy-debug.bat` は `05_minestom` をビルド・テストし、無人の Dev2 を正常停止して配布・起動します。停止中の Dev2 も配布後に起動します。`-Offline` でローカルの Maven キャッシュを使い、`-BuildOnly` でビルド検証のみを実行できます。

稼働中にメソッド本体だけを差し替えるには [02番](../02-deploy-debug-plugin-only/README.md) を使います。配布対象、失敗時の復旧は[Dev2の配布手順](../19-minestom-dev2-deploy/README.md)に従います。

従来の Paper・API・Web・Filebase の更新入口は `60_tool\paper-deploy-debug.bat` です。[Paper Dev の操作手順](Paper.md)
