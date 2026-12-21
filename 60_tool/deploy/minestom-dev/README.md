# Minestom Dev / Prod のビルド・配布・復旧

`05_minestom/` のビルド、DEV-01（`C:\server\AstralRecord-Dev\10_Dev`）および MC-01（`\\MC-01\mc-01\10_Prod`）への配布を担当します。

## 入口

| 目的 | コマンド / エディタ |
|---|---|
| Minestom `dev` 通常更新（ビルド・テスト・配布・起動/再起動） | `.\60_tool\deploy\minestom-dev\deploy-dev.bat`（またはエディタ「Minestom Dev 更新」） |
| ビルド・テストのみ（別 PC でも可） | `.\60_tool\deploy\minestom-dev\deploy-dev.bat -BuildOnly`（`-Offline` 併用可） |
| 停止中なら停止を維持して配布 | `.\60_tool\deploy\minestom-dev\deploy-dev.bat -KeepStopped` |
| 中断した配布の復旧 | `.\60_tool\deploy\minestom-dev\deploy-dev.bat -RecoverOnly` |
| 付随する Dev API・RP 同期を省略して配布 | `.\60_tool\deploy\minestom-dev\deploy-dev.bat -SkipCompanionSync` |
| Minestom `prod` へ配布（MC-01 停止中） | `.\60_tool\deploy\minestom-dev\deploy-prod.bat -MinestomReleaseId <確認済み版ID>`（メンテナンス配布の Runtime・Scripts を配布） |

Dev 配布の成功時に本体・辞書・スクリプトの版を保存します。[確認登録](../api-resourcepack/README.md)後、Prod 配布で版を指定してください。本番への再ビルド配布・停止確認の省略はできません。

## 動作の要点

- ビルドツールは `C:\server\AstralRecord-Dev\10_Dev\tools` の JDK 25 / Maven（または `60_tool/build-tools.local.json`）を使用します。
- 配布対象は `server.jar`、`Start-Minestom.ps1`、`config/lang/*.json`、`graal-compiler/*.jar` です。加えて、`40_filebase/35.features.skilltree` などに変更がある場合は `config/skilltree-definition.json`・`config/skilltree-runtime.json` を再生成して同一トランザクションで差し替え、起動確認後に Dev API へ新世代パッチを公開します。
- `dev` 配布は DEV-01 上で無人時にのみ実行されます。配布中は `Global\AstralRecord.Minestom.Dev.Deployment` ミューテックスでホットスワップや Control 操作と排他します。
- `deploy-dev.local.json` と API / リソースパックに変更がある場合は、配布前に `60_tool/deploy/api-resourcepack/Deploy-ApiResourcePack.ps1 -Environment dev` を自動同期します。
