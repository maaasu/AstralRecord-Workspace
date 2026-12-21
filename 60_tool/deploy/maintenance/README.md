# メンテナンス配布 (`deploy/maintenance/`)

Minestom `dev`（`10_Dev`）から `prod`（`10_Prod`）へのファイル配布・ワールド配置 DB 同期・マスタ投入・Prod 起動確認・パッチ公開を一貫実行するツールです。Lobby・Velocity Proxy・Geyser 拡張のビルドと配置は [`deploy/network-plugins/`](../network-plugins/README.md) へ分離しています。

## 実行方法

- **エディタから**: マスターデータエディタの「ビルド・反映」→「メンテナンス配布」（対象項目・マスタ投入・起動待機/パッチ公開を細かく設定してから実行）
- **CLI から**:
  ```powershell
  .\60_tool\deploy\maintenance\run.bat -Phase Plan -ListDistributionOptions
  .\60_tool\deploy\maintenance\run.bat -Phase Plan -MinestomReleaseId $game -FilebaseReleaseId $master -WorldReleaseId $world
  .\60_tool\deploy\maintenance\run.bat -MinestomReleaseId $game -FilebaseReleaseId $master -WorldReleaseId $world
  ```

`Runtime` または `Scripts` を含む場合は [確認登録](../api-resourcepack/README.md)した Minestom の版を指定します。フル実行かつマスタ投入時は [Filebase](../master-data-reload/README.md) の確認版も必要です。対象外の版 ID は省略します。
地形または配置 DB 同期には「リリース管理 → ワールド」で記録・確認した版を `-WorldReleaseId` に指定します。地形は有効なワールドの配布対象ファイル、配置は同期有効時の API 接続先と Dev・本番両方の revision および保存内容の SHA-256 を記録します。
配置 API を先に更新し、旧形式の配置候補は再作成してください。記録後にどちらかの配置が変わった場合は同期を拒否します。差分を確認して再記録してください。再開時には元の版 ID と同じ選択を指定し、同期済みなら実行記録と本番の状態を照合してください。

## 既存環境の移行

1. 既存の設定・DB を退避し、配置 API で Dev と channels の接続先を確認します。採集・記録看板・固定テキストは専用の移行手順で取り込み、worldPlacementSync を有効にします。旧 `data/text_displays.yml` は移行元として保持し、旧設定に残っていても配布候補には出ません。過去の選択は再取得します。
2. Prod 停止中に `10_Prod/config/api.json` の `server_id` を `prod`、`placement_environment` を `channels`、`placement_base` を本番 `api_base` と同じ HTTPS 444 の /api/ に設定します。これらが合わない場合は配布前に停止します。初回の同期と配置内容の確認を終えてから起動します。
3. Dev と Prod それぞれで現行定義の SHA-256 と `config/skilltree-runtime.json` の generation、公開番号、環境ごとの鍵を確認します。旧候補は再利用できません。Dev を更新して定義入りの版を作成し、動作確認します。本体・スクリプトの配布には定義も含み、世代が変わる時だけ Prod の公開番号を上げます。Prod 側の一時領域と復旧用バックアップは環境設定と同じく管理者のみに制限します。

## 設定ファイル (`schemaVersion: 2`)

- `maintenance.example.json` を同フォルダの `maintenance.local.json` へコピーし、`environments.dev` / `environments.prod`・`distributions`・`worldPlacementSync`・`migration`・`controlGate` を設定します（Git 管理外）。
- 配布対象は `Runtime`（`server.jar`, `Start-Minestom.ps1`, `config/lang`, `graal-compiler`）、`Scripts`（`scripts/dist`）、`World`（`worlds/<category>/<name>`）、および任意の `worldPlacementSync`（`WorldPlacementDevDB` → `WorldPlacementDB`）です。
- 環境固有の設定（`config/api.json`, `config/forwarding.secret`, `config/resource-pack.json` 等）やプレイヤーデータ配下は配布対象に含められません。
- 実行記録は `runs/` に保存され、中断時は `-Recovery Auto` / `Restart` / `Restore` で再開・復旧できます。

## 注意事項

- プレイヤー全員分の一括移行は行いません（必要時は [`db/player-migration/`](../../db/player-migration/README.md) を明示実行）。
- 本フォルダの `Distribution.ps1`・`UpdateWorkflow.ps1`・`SkillTreeMigration.ps1` 等は `deploy/_shared/`・`deploy/astralarchitect/`・`deploy/network-plugins/`・`db/player-migration/` からも共用されています。
