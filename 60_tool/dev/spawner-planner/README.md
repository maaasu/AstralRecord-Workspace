# 地形解析とワールド地図更新

Minestom 26.3 のワールド保存データ（Anvil `.mca`）を直接解析し、マスターデータエディタ「ワールド配置・編集」用の地形地図とスポナー配置案を生成するツールです。

## 必要な環境

- Windows / Python 3.11 以上
- 依存パッケージ: `python -m pip install -r 60_tool/dev/spawner-planner/requirements.txt -r 60_tool/dev/spawner-planner/requirements-detail.txt`

## Dev ワールドの地図を更新する

通常はマスターデータエディタの「ワールド配置・編集」画面にある **「Dev の地図を更新」** ボタンから実行します（[詳細](../../master-data-editor/docs/spawner-planning.md)）。

CLI から手動実行する場合の例（リポジトリルートから実行）：

```powershell
# Minestom Dev を正常停止してから実行
python 60_tool/dev/spawner-planner/refresh_world_map.py capture `
  --world-id arneria_island `
  --dev-server C:/server/AstralRecord-Dev/10_Dev `
  --snapshot-root C:/server/MapSnapshots/arneria-manual

# コピー完了後は Dev を再起動できます
python 60_tool/dev/spawner-planner/refresh_world_map.py publish `
  --world-id arneria_island `
  --snapshot-root C:/server/MapSnapshots/arneria-manual `
  --cache-root 60_tool/master-data-editor/.cache/spawner-planning
```

- `--world-id`: `40_filebase/60.features.world/*.yml` の `id`。`baseWorldPath`（`plugins/AstralRecord/worlds/...`）は Minestom 仕様に合わせて `<dev-server>/worlds/...` へ自動変換して解決します。別ディレクトリを指定する場合は `--source-world` を使用します。
- リージョン配置は `dimensions/minecraft/overworld/region/`（Minecraft 26.x / Minestom 26.3）と旧 `region/` の両方に対応しています。
- `publish` は `anvil.py` で `.mca` を直接解析して `analysis/continent-terrain.json` を生成（既存があれば再利用）し、`terrain_detail.py` で 1 ブロック/px の詳細地図を描画したうえで `<cache-root>/worlds/<worldId>/` へ原子的に公開します。
- `eriva_supercontinent` は既定で `policies/eriva-westroad.json` を適用して半径 64m の配置案も出力します（地形のみ更新する場合は `--terrain-only`）。他ワールドは既定で地形のみを公開します。解析上限は一辺 8192 ブロックです。
- 0 バイトの `.mca` は未保存扱い、ヘッダーが途切れた `.mca` はファイル名を記録して終了します。中断後に `analysis/.scan.lock` が残った場合は実行中プロセスがないことを確認して削除してください。

## 構成ファイル

- `anvil.py`: Anvil `.mca` / NBT 読取と schemaVersion 2 地形スキャン（`DataVersion 5023` の `id`/`properties`/`status`/Heightmaps 省略に対応）
- `block_properties.json`: Minestom 26.3 `Block.values()` から抽出したブロック属性表
- `terrain_detail.py`: 1 ブロック/px 地表地図 PNG 生成
- `continent.py`: 全大陸 16m 区画の配置案計算（[詳細](docs/CONTINENT.md)）
- `refresh_world_map.py`: スナップショット取得 (`capture`) と解析・公開 (`publish`) の CLI 入口
- `test_minestom_map.py`: 最小コアテスト（`python -m unittest discover -s 60_tool/dev/spawner-planner -p "test_*.py"`）
