# メンテナンス配布 (`deploy/maintenance/`)

ネットワークプラグイン（Lobby / Proxy / Geyser 拡張）や各チャネル向けの配布・復旧・パッチ公開を担当する共通基盤および実行入口です。

## 実行方法

- **エディタから**: マスターデータエディタの「ビルド・反映」→「メンテナンス配布」
- **CLI から**: `.\60_tool\deploy\maintenance\run.bat`（`-Phase Plan` で計画確認のみ）

## 設定ファイル

- `maintenance.example.json` を同フォルダの `maintenance.local.json` へコピーして配布先・Control Gate を設定します（Git 管理外）。
- ネットワークプラグインの既定ビルド元は `60_tool/deploy/network-plugins/output/` です。
- 実行記録は `runs/` に保存され、中断時は前回の記録から再開・復旧（`-Recovery Restart` / `Restore`）できます。

## 注意事項

- プレイヤー全員分の一括移行は行いません（必要時は [`db/player-migration/`](../../db/player-migration/README.md) を明示実行）。
- 本フォルダの `Distribution.ps1`・`UpdateWorkflow.ps1` 等は `deploy/_shared/`（マスタ反映）・`deploy/astralarchitect/`・`db/player-migration/` からも共用されています。
