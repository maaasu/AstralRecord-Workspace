# 共有マスターの反映

`60_tool/deploy/master-data-reload/reload.bat` は共有 Filebase を同期して seed を実行し、Minestom Dev の再読込または起動を確認してパッチを公開します。裏側では `60_tool/deploy/_shared/dev-update.ps1 -MasterDataOnly` を呼び出します。実行記録はこのディレクトリの `runs/` に保存されます。

設定は `60_tool/deploy/_shared/deploy-dev.local.json`（なければ `deploy-debug.local.json` / `deploy-debug.config.json`）を使用します。ゲームサーバー本体を更新する場合は [Minestom Dev の配布手順](../../deploy/minestom-dev/README.md) を使います。
