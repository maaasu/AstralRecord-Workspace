# Gathering Spawner YAML スキーマ定義

採集オブジェクトのスポナー静的マスタ定義です。スポーン座標は本定義に含めず、[ワールド配置データ](../../60_tool/db/world-placement/README.md) で管理します。

設計方針は [Gathering Spawner 設計](../docs/feature/43-gathering_spawner.md)、実例は [`v1.box_cave_mining_spawner.yml`](v1.box_cave_mining_spawner.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | - | スポナー ID |
| `type` | String | ○ | `GATHERING_SPAWNER` | スポナー種別 |
| `radiusMeters` | Double | ○ | - | スポーン候補半径（m） |
| `spawnGatherings[]` | List | ○ | - | スポーン対象採集オブジェクト候補 |
| `spawnGatherings[].gatheringId` | String | ○ | - | 採集オブジェクト参照（`gathering:` prefix） |
| `spawnGatherings[].weight` | Integer | ○ | - | 抽選重み |
| `spawnTimes[]` | List | × | 終日 | スポーン可能な Minecraft ワールド時刻帯 |
| `spawnTimes[].startTick` | Long | ○ | - | 開始 tick（`0`〜`23999`） |
| `spawnTimes[].endTick` | Long | ○ | - | 終了 tick（`0`〜`23999`） |
| `itemMaterial` | String | ○ | - | スポナーを表す Minecraft `Material` 名 |
| `spawnIntervalTicks` | Long | × | `100` | 再スポーン試行間隔（tick） |
| `spawnLimit.maxAlivePerSpawner` | Integer | × | `8` | このスポナーから同時に存在できる採集オブジェクト数 |
| `spawnLimit.maxNearbyGatherings` | Integer | × | `18` | 周辺に存在できる採集オブジェクト上限 |
| `spawnLimit.spawnPerPlayer` | Integer | × | `1` | 周辺プレイヤー 1 人あたりに追加できる数 |
| `requiredBaseBlocks[]` | List<String> | × | emptyList | 出現を許可する地面ブロックの Minecraft `Material` 名（省略・空配列で制限なし） |
