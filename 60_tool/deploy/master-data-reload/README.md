# 共有マスターの反映

`60_tool/deploy/master-data-reload/reload.bat` は共有 Filebase を同期して seed を実行し、Dev の再読込または起動を確認してパッチを公開します。既存環境と共用する `paper-deploy-debug.bat -MasterDataOnly` を呼び出します。実行記録はこのディレクトリの `runs/` に保存されます。[共用の設定と反映手順](../../deploy/minestom-dev/Paper.md#03で稼働中のdevを使う)

ゲームサーバー本体を更新する場合は [Minestom Dev の 01 番](../../deploy/minestom-dev/README.md) を使います。

`legacy/` には、Filebase同期とAPI seedを行う旧手動手順のスクリプトと設定を格納しています。
