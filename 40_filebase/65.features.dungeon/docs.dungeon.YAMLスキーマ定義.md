# Dungeon YAML スキーマ定義

開始要求ごとに BSP で一時ワールドへ生成する、1階層ダンジョンの静的マスタです。一つの YAML に一つのダンジョンを定義します。生成調整値には安全な既定値があり、最小構成では受付地点と Mob 参照だけを記述します。

## 必須項目

| キー | 型 | 制約・説明 |
|:--|:--|:--|
| `schemaVersion` | Integer | 現在は `1` |
| `id` | String | ダンジョン ID。ファイル間で一意 |
| `displayName` | String | プレイヤー表示名 |
| `recommendedLevel` | Integer | 推奨プレイヤーレベル。1以上 |
| `entry.worldRef` | String | 挑戦受付地点を置く既存 `world:` 参照 |
| `entry.x/y/z` | Double | 挑戦受付地点 |
| `encounter.normalMobPool[]` | List | 一件以上の ENEMY Mob 参照 |
| `encounter.normalMobPool[].mobId` | String | `mob:` 参照 |
| `encounter.normalMobPool[].level` | Integer | 任意。使用する Mob レベル。未指定時は同一Mobマスタ内の最小レベル |
| `encounter.bossMobId` | String | BOSS category の `mob:` 参照 |
| `encounter.bossMobLevel` | Integer | 任意。ボスに使用する Mob レベル。未指定時は最小レベル |

## 省略可能な調整項目

| キー | 型 | 既定値・制約 |
|:--|:--|:--|
| `icon` | String | `MOSSY_STONE_BRICKS`。GUI 一覧で表示するアイコン素材（Minecraft `Material` 名）。指定時は `AIR` 以外の有効な素材 |
| `entry.yaw/pitch` | Double | `0.0`。門型パーティクルの向きにも使用 |
| `entry.radius` | Double | `2.0`、`0.5..16.0` |
| `party.min/max` | Integer | `1/4`、`1..6`、min <= max |
| `challenge.deathLimit` | Integer | `5`、`0` 以上。設定回数までは死亡可能で、次の死亡時にセッション終了 |
| `challenge.reviveDelaySeconds` | Integer | `5`、`1` 以上。許容回数内の死亡後に開始地点へ復帰するまでの秒数 |
| `challenge.timeLimitSeconds` | Integer / null | `600`、`30` 以上。明示した `null` は時間制限なし。開始カウントダウン完了後に計測する |
| `generation.area.width/depth` | Integer | `128/128`。各 `32..256`、積 65,536 以下 |
| `generation.baseY` | Integer | `64`。天井を含め `-60..316` 内 |
| `generation.roomCount.min/max` | Integer | `7/11`、`3..64`。seed 抽選 |
| `generation.specialRooms.treasure/rest/elite` | Integer | 各 `0`、`0` 以上。宝物・休憩・エリート部屋数。`roomCount.min` は `2 + 合計` 以上 |
| `generation.roomSize.min/max` | Integer | `11/23`、`7..64` |
| `generation.bossRoomSize.min/max` | Integer | `generation.roomSize` と同値、`7..64`。min は `roomSize.min` 以上。最初の BSP 分割で専用葉区画を予約し、この範囲で BOSS 部屋の幅・奥行きを抽選する |
| `generation.roomHeight` | Integer | `8`、`5..32` |
| `generation.corridorWidth` | Integer | `3`、`1..7` の奇数 |
| `generation.corridorHeight` | Integer | `4`、`2..roomHeight-2` |
| `generation.splitRatio.min/max` | Double | `0.35/0.50`、`0.25..0.50` |
| `generation.roomShapes[]` | List | `RECTANGLE:3`, `CYLINDER:1`。type は両列挙値、weight 省略時 `1` |
| `generation.roomTypes[]` | List | `STANDARD:1`。type は `STANDARD` / `SUPPORT_HALL` / `COLLAPSED` / `ORE_CHAMBER`、weight 省略時 `1` |
| `theme.floor/wall/ceiling[]` | List | 各 `STONE_BRICKS:1` |
| `theme.landscape` | String | `INDOOR`。`INDOOR` / `PLAINS`。`PLAINS` は空が見える草地の生成方式。床・通路素材は各リストを使い、天井は不可視BARRIERへ置き換える |
| `theme.corridor[]` | List | `COBBLESTONE:1` |
| `theme.*[].material` | String | AIR ではない solid block Material |
| `theme.*[].weight` | Integer | `1`。正の相対 weight |
| `theme.gateMaterial` | String | `IRON_BARS` |
| `theme.lightMaterial` | String | `TORCH`。床置き可能な照明block Material |
| `theme.pillar.enabled` | Boolean | `false` |
| `theme.pillar.chance` | Double | `0.35`、`0.0..1.0` |
| `theme.pillar.material` | String | `CHISELED_STONE_BRICKS` |
| `theme.pillar.stairMaterial` | String | `STONE_BRICK_STAIRS` |
| `theme.decorations.supportMaterial` | String | `OAK_LOG`。`SUPPORT_HALL` の外周支柱 |
| `theme.decorations.beamMaterial` | String | `OAK_PLANKS`。`SUPPORT_HALL` の天井梁 |
| `theme.decorations.rubble[]` | List | `COBBLESTONE:1`。`COLLAPSED` の床上瓦礫Materialと正の相対weight |
| `theme.decorations.accent[]` | List | `COAL_ORE:1`。`ORE_CHAMBER` の外周壁accent Materialと正の相対weight |
| `encounter.normalMobPool[].weight` | Integer | `1`。正の相対 weight |
| `encounter.mobsPerRoom.min/max` | Integer | `2/4`、`1..16` |
| `encounter.eliteMobPool[]` | List | 任意。エリート部屋用の `mobId` / `level` / `weight`（省略時は `normalMobPool`） |
| `encounter.elitesPerRoom.min/max` | Integer | `1/2`、`1..8` |
| `encounter.ensureMobVariety` | Boolean | `false`。`true` は通常部屋の適格候補の各Mob IDを1体ずつ先に採用し、残りをweightで抽選。`mobsPerRoom.min` はpool内の異なるMob ID数以上が必須。最初の戦闘部屋ではlevel上限を先に適用 |
| `encounter.firstCombatRoomMaxMobLevel` | Integer | `10`。START直後に攻略する最初のNORMAL部屋候補の level 上限 |
| `clearRewards.items[]` | List | プレイヤーごとにクリア時点で独立抽選する直接報酬 |
| `clearRewards.items[].itemId` | String | `item:` 参照 |
| `clearRewards.items[].rate` | Double | `100.0`、有限値の `0.0..100.0`（%） |
| `clearRewards.items[].amount` | String / Integer | `"1"`。1以上の固定整数または、1以上かつ min <= max の `"1~3"` 形式 |
| `clearRewards.lootTable` | String | 任意の `loot_table:` 参照。直接報酬と独立抽選して結合 |
| `treasureRewards` | Object | 任意の宝物部屋報酬（`clearRewards` と同形式の `items[]` と `lootTable`） |

ダンジョンごとの DUNGEON World マスタは不要です。Plugin が共通インスタンスルートと保護設定から実行時 World 定義を生成します。

room typeは部屋のSTART／NORMAL／BOSS役割とは独立してseedから決定されます。同じ定義とseedは同じtypeを返します。`SUPPORT_HALL`は外周支柱と天井梁、`COLLAPSED`は中央縦横導線外の瓦礫、`ORE_CHAMBER`は外周壁accentを生成し、gate・spawn・通路を塞ぎません。

`theme.landscape: PLAINS` はBSPと攻略順を維持した屋外区画です。外周は `theme.wall` の1〜2段の低い崖と、従来の天井高さまで連続する不可視BARRIERで閉じ、部屋・通路の天井もBARRIERにします。低い崖を越えたゲート迂回やvoidへの落下は許可しません。部屋には中央縦横導線を避けて小花・草・低い立石を生成し、BOSS広場には立石を置きません。植生は草・土系の対応床だけに配置します。屋外では `SUPPORT_HALL` の支柱・梁と `ORE_CHAMBER` の壁accentを省略し、`COLLAPSED` の瓦礫は維持します。出現候補は3×3の足場と高さ3blockの空間を確保します。`ceiling` は屋外でも通常のMaterial検証対象ですが、生成には使用しません。

既定値はキーを省略した場合だけ適用します。キーを明示した場合、非数値、境界外、負数、不正な数量範囲を既定値へ補正せず、マスタの load／公開を失敗させます。

`PLAINS` は生成領域全体へ `theme.floor` の支持層と床を先に敷き、部屋・通路の床を上書きします。区画外にも地面が連続します。領域充填も既存の毎tickブロック配置上限へ含まれます。
生成ワールドのバイオームもPLAINSへ固定し、草色・空色・降水方式を平原に揃えます。`INDOOR` は従来のバイオーム生成を維持します。

## 最小 YAML 例

```yaml
schemaVersion: 1
id: example_ruins
displayName: "石造遺跡（例）"
recommendedLevel: 1
entry:
  worldRef: world:example_overworld
  x: 10.5
  y: 64.0
  z: -20.5
encounter:
  normalMobPool:
    - mobId: mob:example_skeleton
    - mobId: mob:example_guard
  bossMobId: mob:example_ruins_boss
challenge:
  deathLimit: 5
  reviveDelaySeconds: 5
  timeLimitSeconds: 600
clearRewards:
  items:
    - itemId: item:example_ruins_fragment
      rate: 100.0
      amount: "1~2"
```

生成範囲、部屋数、Material、柱、Mob 数を個別調整したいダンジョンだけ、省略可能項目を追加します。

## 視覚テーマ YAML 例

```yaml
generation:
  roomTypes:
    - type: STANDARD
      weight: 4
    - type: SUPPORT_HALL
      weight: 3
    - type: COLLAPSED
      weight: 2
    - type: ORE_CHAMBER
      weight: 2
theme:
  lightMaterial: SOUL_TORCH
  decorations:
    supportMaterial: SPRUCE_LOG
    beamMaterial: STRIPPED_SPRUCE_LOG
    rubble:
      - material: COBBLED_DEEPSLATE
        weight: 3
      - material: TUFF
        weight: 2
    accent:
      - material: DEEPSLATE_IRON_ORE
        weight: 3
      - material: DEEPSLATE_GOLD_ORE
        weight: 1
```
