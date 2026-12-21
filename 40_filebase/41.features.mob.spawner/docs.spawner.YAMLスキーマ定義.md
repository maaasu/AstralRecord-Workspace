# Mob Spawner YAML スキーマ定義

Mob スポナーの静的マスタ定義です。スポーン座標は本定義に含めず、[ワールド配置データ](../../60_tool/db/world-placement/README.md) で管理します。

時間帯切替やスポーン制御の挙動は [Mob Spawner 設計](../docs/feature/41-mob_spawner.md)、実例は [`v1.arneria_grassland_lv2_3_center_spawner.yml`](v1.arneria_grassland_lv2_3_center_spawner.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | - | スポナー ID |
| `type` | String | × | `MOB_SPAWNER` | マスタ種別 |
| `region` | String | × | 未設定 | スポナー範囲の地域表示名 |
| `radiusMeters` | Double | ○ | - | 登録座標からの水平スポーン半径（m。上方向高さ上限にも使用） |
| `spawnGroundMaterials` | List<String> | × | 指定なし | 出現候補の真下に許可する Minecraft 固体ブロック `Material` 名（葉を除く）。省略・空リストで既定の接地判定のみ |
| `spawnMobs[]` | List | ○ | - | スポーン対象 Mob と抽選重み |
| `spawnMobs[].mobId` | String | ○ | - | スポーン対象 Mob 参照（`mob:` prefix） |
| `spawnMobs[].level` | Integer | × | Mob の最小レベル | 使用する Mob レベルプロファイル（未指定時は最小レベル） |
| `spawnMobs[].weight` | Integer | ○ | - | 条件を満たした候補間の抽選重み |
| `spawnMobs[].timeOfDay` | String | × | 終日 | オーバーワールドでのモブ別出現時間帯（`DAY`: 0〜11999 tick / `NIGHT`: 12000〜23999 tick。`spawnTimes` と AND 条件） |
| `spawnTimes[]` | List | × | 終日 | スポーン可能な Minecraft ワールド時間帯 |
| `spawnTimes[].startTick` | Long | ○ | - | 開始 tick（`0`〜`23999`） |
| `spawnTimes[].endTick` | Long | ○ | - | 終了 tick（`0`〜`23999`、開始より小さい場合は日跨ぎ） |
| `itemMaterial` | String | ○ | - | スポナーアイテムの見た目ブロック `Material` 名 |
| `spawnIntervalTicks` | Long | × | `100` | スポーン判定間隔（tick） |
| `spawnChancePercent` | Double | × | `100.0` | 判定ごとの出現確率（`0`〜`100`%。`weight` とは独立） |
| `spawnLimit.maxAlivePerSpawner` | Integer | × | `8` | このスポナー由来の同時存在上限 |
| `spawnLimit.maxAlivePerMob` | Integer | × | `0` | 選択 Mob ID のサーバー内同時存在上限（`0` は無制限） |
| `spawnLimit.maxNearbyMobs` | Integer | × | `18` | 他スポナー由来を含む周辺 Mob 上限 |
| `spawnLimit.spawnPerPlayer` | Integer | × | `1` | 範囲内プレイヤー 1 人あたりの目標スポーン数（最大 6 人分） |
