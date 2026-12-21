# Dungeon YAML スキーマ定義

開始要求ごとに生成する 1 階層インスタンスダンジョンの静的マスタ定義です（1 ファイル 1 ダンジョン）。ダンジョンごとの `DUNGEON` ワールドマスタは不要です。

生成アルゴリズム・装飾・屋外 `PLAINS` の詳細挙動は [Dungeon 設計](../docs/feature/65-dungeon.md)、実例は [`v1.middle_earth_ruins.yml`](v1.middle_earth_ruins.yml) を参照してください。

## 必須項目

| キー | 型 | 制約・説明 |
|:---|:---|:---|
| `schemaVersion` | Integer | 現在は `1` |
| `id` | String | ダンジョン ID（ファイル間で一意） |
| `displayName` | String | プレイヤー表示名 |
| `recommendedLevel` | Integer | 推奨プレイヤーレベル（1 以上） |
| `entry.worldRef` | String | 挑戦受付地点を置く既存 `world:` 参照 |
| `entry.x/y/z` | Double | 挑戦受付地点の座標 |
| `encounter.normalMobPool[]` | List | 1 件以上の `ENEMY` Mob 参照 |
| `encounter.normalMobPool[].mobId` | String | `mob:` 参照 |
| `encounter.normalMobPool[].level` | Integer | 任意。使用する Mob レベル（未指定時は最小レベル） |
| `encounter.bossMobId` | String | `BOSS` カテゴリの `mob:` 参照 |
| `encounter.bossMobLevel` | Integer | 任意。ボスに使用する Mob レベル（未指定時は最小レベル） |

## 省略可能な調整項目

既定値はキー省略時のみ適用されます。明示した値が型不正・範囲外の場合はマスタ読み込みエラーとなります。

| キー | 型 | 既定値・制約 |
|:---|:---|:---|
| `icon` | String | `MOSSY_STONE_BRICKS`。GUI 一覧アイコン（`AIR` 以外の有効な Minecraft `Material` 名） |
| `entry.yaw/pitch` | Double | `0.0` |
| `entry.radius` | Double | `2.0`、`0.5..16.0` |
| `party.min/max` | Integer | `1/4`、`1..6`、`min <= max` |
| `challenge.deathLimit` | Integer | `5`、`0` 以上（設定回数まで死亡可、次の死亡で終了） |
| `challenge.reviveDelaySeconds` | Integer | `5`、`1` 以上（復帰待機秒数） |
| `challenge.timeLimitSeconds` | Integer / null | `600`、`30` 以上（明示 `null` で時間制限なし） |
| `generation.area.width/depth` | Integer | `128/128`、各 `32..256`、積 65,536 以下 |
| `generation.baseY` | Integer | `64`、天井を含め `-60..316` 内 |
| `generation.roomCount.min/max` | Integer | `7/11`、`3..64` |
| `generation.specialRooms.treasure/rest/elite` | Integer | 各 `0`、`0` 以上（`roomCount.min >= 2 + 合計`） |
| `generation.roomSize.min/max` | Integer | `11/23`、`7..64` |
| `generation.bossRoomSize.min/max` | Integer | `generation.roomSize` と同値、`7..64`（`min >= roomSize.min`） |
| `generation.roomHeight` | Integer | `8`、`5..32` |
| `generation.corridorWidth` | Integer | `3`、`1..7` の奇数 |
| `generation.corridorHeight` | Integer | `4`、`2..roomHeight-2` |
| `generation.splitRatio.min/max` | Double | `0.35/0.50`、`0.25..0.50` |
| `generation.roomShapes[]` | List | `RECTANGLE:3`, `CYLINDER:1`（`type` は両列挙値、`weight` 既定 `1`） |
| `generation.roomTypes[]` | List | `STANDARD:1`（`STANDARD` / `SUPPORT_HALL` / `COLLAPSED` / `ORE_CHAMBER`、`weight` 既定 `1`） |
| `theme.floor/wall/ceiling[]` | List | 各 `STONE_BRICKS:1`（`ceiling` は `PLAINS` でも Material 検証対象） |
| `theme.landscape` | String | `INDOOR`（`INDOOR` / `PLAINS`） |
| `theme.corridor[]` | List | `COBBLESTONE:1` |
| `theme.*[].material` | String | `AIR` 以外の固体ブロック `Material` 名 |
| `theme.*[].weight` | Integer | `1`（正の相対重み） |
| `theme.gateMaterial` | String | `IRON_BARS` |
| `theme.lightMaterial` | String | `TORCH`（床置き可能な照明ブロック `Material`） |
| `theme.pillar.enabled` | Boolean | `false` |
| `theme.pillar.chance` | Double | `0.35`、`0.0..1.0` |
| `theme.pillar.material` | String | `CHISELED_STONE_BRICKS` |
| `theme.pillar.stairMaterial` | String | `STONE_BRICK_STAIRS` |
| `theme.decorations.supportMaterial` | String | `OAK_LOG`（`SUPPORT_HALL` の支柱） |
| `theme.decorations.beamMaterial` | String | `OAK_PLANKS`（`SUPPORT_HALL` の天井梁） |
| `theme.decorations.rubble[]` | List | `COBBLESTONE:1`（`COLLAPSED` の瓦礫 Material と重み） |
| `theme.decorations.accent[]` | List | `COAL_ORE:1`（`ORE_CHAMBER` の壁アクセント Material と重み） |
| `encounter.normalMobPool[].weight` | Integer | `1`（正の相対重み） |
| `encounter.mobsPerRoom.min/max` | Integer | `2/4`、`1..16` |
| `encounter.eliteMobPool[]` | List | エリート部屋用の `mobId` / `level` / `weight`（省略時は `normalMobPool`） |
| `encounter.elitesPerRoom.min/max` | Integer | `1/2`、`1..8` |
| `encounter.ensureMobVariety` | Boolean | `false`（`true` 時は `mobsPerRoom.min >=` プール内ユニーク Mob 数） |
| `encounter.firstCombatRoomMaxMobLevel` | Integer | `10`（最初の戦闘部屋の Mob レベル上限） |
| `clearRewards.items[]` | List | クリア時の直接報酬（プレイヤーごとに独立抽選） |
| `clearRewards.items[].itemId` | String | `item:` 参照 |
| `clearRewards.items[].rate` | Double | `100.0`、`0.0..100.0`（%） |
| `clearRewards.items[].amount` | String / Integer | `"1"`（1 以上の整数または `"1~3"` 形式） |
| `clearRewards.lootTable` | String | 任意の `loot_table:` 参照（直接報酬と併用可） |
| `treasureRewards` | Object | 任意の宝物部屋報酬（`clearRewards` と同形式の `items[]` / `lootTable`） |
