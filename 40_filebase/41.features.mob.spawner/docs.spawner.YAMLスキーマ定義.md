# Mob Spawner YAML スキーマ定義

Mob スポナーの静的マスタ定義です。

この定義にはスポーン座標を含めません。API 管理のワールドでは、スポナー ID とブロック座標を [ワールド配置データ](../../60_tool/db/world-placement/README.md) に保存します。ローカル保存方式では、プラグインのデータフォルダにある `mob_spawners.yml` に保存します。

---

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:--|:--|:--:|:--|:--|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン |
| `id` | String | ○ | - | スポナー ID |
| `type` | String | × | `MOB_SPAWNER` | マスタ種別 |
| `region` | String | × | 未設定 | スポナー範囲の地域表示名。未設定の配置もエリアレベルの集計対象になります |
| `radiusMeters` | Double | ○ | - | 登録座標から半径何 m を水平スポーン範囲にするか。上方向の高さ上限にも使う |
| `spawnGroundMaterials` | List<String> | × | 指定なし | スポーン候補の真下に許可する Bukkit の固体ブロック名（葉を除く）。いずれかに一致する場所だけを選ぶ。省略または空リストは既定の接地判定のみ。不正な型・素材を含む定義は読み込み対象外 |
| `spawnMobs[]` | List | ○ | - | スポーン対象 Mob と抽選重み |
| `spawnMobs[].mobId` | String | ○ | - | スポーン対象 Mob ID（`mob:` 参照） |
| `spawnMobs[].level` | Integer | × | Mobの最小レベル | 使用する Mob のレベルプロファイル。未指定時は同一Mobマスタ内の最小レベル |
| `spawnMobs[].weight` | Integer | ○ | - | 抽選重み。出現条件を満たした候補の重みの比率で抽選します |
| `spawnMobs[].timeOfDay` | String | × | 終日 | オーバーワールドでのモブ別出現条件。`DAY` は 06:00〜17:59（0〜11999 tick）、`NIGHT` は 18:00〜05:59（12000〜23999 tick）。`spawnTimes` と併用する場合は両方を満たすと出現します |
| `spawnTimes[]` | List | × | 終日 | スポーン可能な Minecraft ワールド時間帯 |
| `spawnTimes[].startTick` | Long | ○ | - | 開始 tick（0-23999） |
| `spawnTimes[].endTick` | Long | ○ | - | 終了 tick（0-23999）。開始より小さい場合は日跨ぎ |
| `itemMaterial` | String | ○ | - | スポナーアイテムの見た目 Bukkit Material。ブロック Material を指定します |
| `spawnIntervalTicks` | Long | × | `100` | スポーン判定間隔 |
| `spawnChancePercent` | Double | × | `100.0` | 条件を満たした判定ごとの出現確率（0〜100%）。`spawnMobs[].weight` とは独立 |
| `spawnLimit.maxAlivePerSpawner` | Integer | × | `8` | このスポナー由来の同時存在上限 |
| `spawnLimit.maxAlivePerMob` | Integer | × | `0` | 選ばれた Mob ID のサーバー内同時存在上限。`0` は無制限。同じ Mob を複数配置した場合にも適用 |
| `spawnLimit.maxNearbyMobs` | Integer | × | `18` | 他スポナー由来を含む周辺 Mob 上限 |
| `spawnLimit.spawnPerPlayer` | Integer | × | `1` | 範囲内プレイヤー 1 人あたりの目標スポーン数。最大 6 人分まで加算 |

同じオーバーワールドのスポナーに `DAY` と `NIGHT` の候補がある場合、出現判定時にそのスポナーが生成した前の時間帯の対象個体を出現枠から除きます。ダメージを受けて交戦中の個体は戦闘が続けられるよう残します。

---

## YAML 例

```yaml
schemaVersion: 1
id: midgard_grassboar_lv1_spawner
type: MOB_SPAWNER
region: "アルネリア草原"
radiusMeters: 18
spawnGroundMaterials:
  - GRASS_BLOCK
  - MOSS_BLOCK

spawnMobs:
  - mobId: mob:midgard_grassboar
    level: 1
    weight: 50
    timeOfDay: DAY
  - mobId: mob:arneria_nightbone
    level: 1
    weight: 50
    timeOfDay: NIGHT

spawnTimes:
  - startTick: 0
    endTick: 23999

itemMaterial: SPAWNER
spawnIntervalTicks: 100

spawnLimit:
  maxAlivePerSpawner: 8
  maxNearbyMobs: 18
  spawnPerPlayer: 1
```
