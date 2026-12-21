# ワールド配置計画（ワールド配置・編集）

「ワールド配置・編集」では、取り込み済みの地形地図上で Dev の保存済み配置（スポナー・NPC・道標・ボス/ダンジョン受付）の編集と、AI スポナー配置案の比較を行います。

## 主な機能

- **配置編集**: Dev API の保存済みスポナー・NPC・道標を地図または一覧から選択・編集・一括操作し、差分確認のうえ保存。
- **ボス・ダンジョン受付**: 地図未取り込みでも座標・高さを直接編集可能（保存先はダンジョン `entry` / ボス `challenge.entryLocation`）。
- **採集スポナー重ね表示**: `appsettings.local.json` の `GatheringSpawnerLocationsPath`（Minestom Dev は `C:/server/AstralRecord-Dev/10_Dev/data/gathering_spawners.yml`）から読み取って表示。
- **重複・未カバー表示 / 出現範囲**: 16m 区画ベースで水平円のカバー状況（橙: 0件 / 緑: 1件 / 紫: 2件以上）を確認可能。
- **テレポーター一覧**: 地図の取り込み状況にかかわらず、保存済み道標を一覧検索・編集。
- **AI 配置案**: `60_tool/dev/spawner-planner/` で生成した提案を比較し、JSON 書き出し可能（自動適用はしない）。

## 地図データの追加・更新（Dev の地図を更新）

1. `60_tool/master-data-editor/world-map-refresh.example.json` を `world-map-refresh.local.json` にコピーし、Python 3.11+（PyYAML・Pillow・NumPy 導入済み）・スナップショット先・Minestom Dev ルート（既定 `C:/server/AstralRecord-Dev/10_Dev`）を設定する。
2. デスクトップ版の「Dev の地図を更新」から対象ワールドを実行する（`40_filebase/60.features.world/*.yml` の全ワールドが選択可能。Minestom Dev を安全停止→`.mca` コピー→Dev 再起動→隔離コピーを直接解析して `.cache/spawner-planning/worlds/<worldId>/` へ反映）。
3. 手動で解析結果を配置した場合は「既存の地図を再読込」で反映する。詳細手順は [spawner-planner README](../../dev/spawner-planner/README.md) を参照。
