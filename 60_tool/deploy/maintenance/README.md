# メンテナンス配布 (`deploy/maintenance/`)

Minestom `dev`（`10_Dev`）から `prod`（`10_Prod`）へのファイル配布・ワールド配置 DB 同期・マスタ投入・Prod 起動確認・パッチ公開を一貫実行するツールです。Lobby・Velocity Proxy・Geyser 拡張のビルドと配置は [`deploy/network-plugins/`](../network-plugins/README.md) へ分離しています。

## 実行方法

- **エディタから**: マスターデータエディタの「ビルド・反映」→「メンテナンス配布」（対象項目・マスタ投入・起動待機/パッチ公開を細かく設定してから実行）
- **CLI から**:
  ```powershell
  .\60_tool\deploy\maintenance\run.bat -Phase Plan -ListDistributionOptions
  .\60_tool\deploy\maintenance\run.bat -Phase Plan -MinestomReleaseId $game -FilebaseReleaseId $master
  .\60_tool\deploy\maintenance\run.bat -MinestomReleaseId $game -FilebaseReleaseId $master
  ```

`Runtime` または `Scripts` を含む場合は [確認登録](../api-resourcepack/README.md)した Minestom の版を指定します。フル実行かつマスタ投入時は [Filebase](../master-data-reload/README.md) の確認版も必要です。対象外の版 ID は省略します。
`Data` と `World` は従来通り停止中の Dev から選択配布します。再開は元の版 ID で行い、配布中断時は既存の復旧案内に従ってください。

## 設定ファイル (`schemaVersion: 2`)

- `maintenance.example.json` を同フォルダの `maintenance.local.json` へコピーし、`environments.dev` / `environments.prod`・`distributions`・`worldPlacementSync`・`migration`・`controlGate` を設定します（Git 管理外）。
- 配布対象は `Runtime`（`server.jar`, `Start-Minestom.ps1`, `config/lang`, `graal-compiler`）、`Scripts`（`scripts/dist`）、`Data`（`data/text_displays.yml`）、`World`（`worlds/<category>/<name>`）、および任意の `worldPlacementSync`（`WorldPlacementDevDB` → `WorldPlacementDB`）です。
- 環境固有の設定（`config/api.json`, `config/forwarding.secret`, `config/resource-pack.json` 等）やプレイヤーデータ配下は配布対象に含められません。
- 実行記録は `runs/` に保存され、中断時は `-Recovery Auto` / `Restart` / `Restore` で再開・復旧できます。

## 注意事項

- プレイヤー全員分の一括移行は行いません（必要時は [`db/player-migration/`](../../db/player-migration/README.md) を明示実行）。
- 本フォルダの `Distribution.ps1`・`UpdateWorkflow.ps1`・`SkillTreeMigration.ps1` 等は `deploy/_shared/`・`deploy/astralarchitect/`・`deploy/network-plugins/`・`db/player-migration/` からも共用されています。
