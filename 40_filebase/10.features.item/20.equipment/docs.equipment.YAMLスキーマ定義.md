# EQUIPMENT (装備) YAML スキーマ定義

武器・防具・アクセサリ・スキルブック・ツールの固有項目を定義します。共通項目（`schemaVersion` / `id` / `category` / `name` 等）は [アイテム共通スキーマ](../docs.item.YAMLスキーマ定義.md) を参照してください。

装備設計基準・強化標準率は [Equipment 設計](../../docs/feature/16-equipment.md)、必要能力値の決め方は [必要能力値](../../../00_docs/20_ゲームデザイン設計書/03-装備ステータス基準.html#required-statuses)、釣り竿の挙動は [Fishing 設計](../../docs/feature/50-fishing.md) を参照してください。実例は [`v1.20a00001.simple_weapon.yml`](v1.20a00001.simple_weapon.yml)・[`v1.20a00002.nox_sword.yml`](v1.20a00002.nox_sword.yml) を参照してください。

> **参照カタログ**: `status` は [`v1.status_types.yml`](../../75.shared.status/v1.status_types.yml)、`equipment.tag` は [`v1.tags.yml`](../../76.shared.tag/v1.tags.yml) の `EQUIPMENT` 対象 ID を使用します。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `equipment.slot` | String | ○ | - | 装備スロット種別（後述） |
| `equipment.handType` | String | × | ONE | 手持ち装備の手数。`slot: WEAPON` / `TOOL` で使用（`ONE` / `TWO`） |
| `equipment.tag` | String | × | - | `EQUIPMENT` 対象タグ ID。`slot: ACCESSORY` ではアクセサリ種別が必須。ツールでは採集条件との照合に使用 |
| `equipment.requiredLevel` | Integer | × | 0 | 装備に必要なプレイヤーレベル（`0` で制限なし） |
| `equipment.requiredClasses[]` | List<Object> | × | - | 装備可能な現在クラスと必要クラスレベルのリスト（未指定時は全クラス可） |
| `equipment.requiredClasses[].classId` | String | ○ | - | 装備可能なクラス ID（現在選択中のクラスと一致が必要） |
| `equipment.requiredClasses[].level` | Integer | × | 1 | 対象クラスに必要なクラスレベル |
| `equipment.requiredStatuses[]` | List<Object> | × | [] | 装備に必要な基本能力値一覧（すべて満たす必要あり） |
| `equipment.requiredStatuses[].status` | String | ○ | - | 共有ステータス定義の `PRIMARY` 分類 ID（重複不可） |
| `equipment.requiredStatuses[].value` | Number | ○ | - | 装備に必要な下限値（有限の正数） |
| `equipment.usableSkills[]` | List<String> | × | [] | `slot: SKILLBOOK` 専用。装備中に使用許可する `skill:<id>` 参照（空値・重複・未定義不可） |
| `equipment.setId` | String | × | - | セット効果 ID（[セット効果スキーマ](set_effect/docs.set_effect.YAMLスキーマ定義.md) 参照） |
| `equipment.stats[]` | List | × | - | 装備中に適用される基礎ステータス補正のリスト |
| `equipment.stats[].status` | String | × | - | 対象ステータス ID（`StatusType`） |
| `equipment.stats[].type` | String | × | - | 補正方式（`FLAT`: 加算 / `SCALAR`: 同一装備内の対応 `FLAT` への最終乗数） |
| `equipment.stats[].value` | String/Object | × | - | 固定値（`12`）、固定範囲（`10~20`）、または `{ min, max }` オブジェクト。%系 `FLAT` は表示単位（`1` = `+1%`）、`SCALAR` は係数（`0.50` = `×50%`） |
| `equipment.stats[].value.min` | String | × | - | 下限値（固定値または `10~20` 形式） |
| `equipment.stats[].value.max` | String | × | - | 上限値（固定値または `21~50` 形式） |
| `equipment.stats[].random` | Object | × | - | 単一数値 `value` に対する生成時1回の離散抽選（`~` 範囲・`min/max` とは併記不可） |
| `equipment.stats[].random.offsetMin` | Number | ○ | - | 基準値へ加算する下端（小数4桁以内） |
| `equipment.stats[].random.offsetMax` | Number | ○ | - | 基準値へ加算する上端（`offsetMin <= offsetMax`、小数4桁以内） |
| `equipment.stats[].random.step` | Number | ○ | - | `offsetMin` 起点の刻み幅（正数、小数4桁以内、候補数 100 万以下） |
| `equipment.stats[].random.zeroChance` | Number | × | 0 | 通常抽選より先に結果を `0` とする確率（`0`〜`1`。正数の場合は通常区間が `0` を含まないこと） |
| `equipment.durability.max` | Integer | × | - | 最大耐久値（未指定時は耐久管理なし） |
| `equipment.durability.consume` | Integer | × | 1 | 1回の使用・攻撃で消費する耐久値 |
| `equipment.enchant` | Object | × | - | エンチャント設定（未指定時は不可。`SKILLBOOK` には指定しない） |
| `equipment.enchant.maxSlots` | Integer | × | 1 | 付与可能なエンチャント最大スロット数 |
| `equipment.enhance.maxLevel` | Integer | × | - | 強化最大レベル（未指定時は強化不可） |
| `equipment.enhance.levels[].level` | Integer | × | 0 | 強化レベル（`1` 〜 `maxLevel`） |
| `equipment.enhance.levels[].statIncrease[]` | List | × | - | 前レベルからの上昇差分リスト（Lv1〜現在レベルを累積加算） |
| `equipment.enhance.levels[].statIncrease[].status` | String | × | - | 対象ステータス ID |
| `equipment.enhance.levels[].statIncrease[].type` | String | × | - | 補正方式（`FLAT` / `SCALAR`） |
| `equipment.enhance.levels[].statIncrease[].value` | String | × | - | 上昇幅（固定値または `2~5` 範囲） |
| `equipment.enhance.levels[].durabilityBonus` | Integer | × | - | この強化レベルで加算される最大耐久値 |
| `equipment.enhance.levels[].successRate` | Float | × | 1.0 | 強化成功率（`0.0` 〜 `1.0`）。標準値は [Equipment 設計](../../docs/feature/16-equipment.md) を参照 |
| `equipment.enhance.levels[].failAction` | String | × | NONE | 失敗時挙動（`NONE`: 維持 / `SET_LEVEL`: 指定値へ変更 / `DECREASE_ONE`: 1低下・下限0） |
| `equipment.enhance.levels[].failTargetLevel` | Integer | × | - | `failAction: SET_LEVEL` 失敗時の設定値 |
| `equipment.rune` | Object | × | - | ルーンスロット設定（未指定時は装着不可） |
| `equipment.rune.maxSlots` | Integer / Object | × | 0 | 最大スロット数。固定整数、または `{ random: "0~1" }` 形式のオブジェクト（`0` で不可） |
| `equipment.rune.maxSlots.random` | String | × | - | 範囲文字列（例: `0~1`）。`min` / `max` オブジェクト形式は未対応 |
| `equipment.transcendence[]` | List | × | - | 状態変化（進化・覚醒・超越等）の定義リスト |
| `equipment.transcendence[].name` | String | × | - | 状態変化の名称（UI 表示用） |
| `equipment.transcendence[].rank` | Integer | × | - | 状態変化の段階指標（同一装備内で一意。現在値より低い `rank` への遷移不可） |
| `equipment.transcendence[].requiredEnhanceLevel` | Integer | × | 0 | 状態変化に必要な最小強化値 |
| `equipment.transcendence[].requiredMaterials[].itemId` | String | × | - | 必要素材アイテム ID |
| `equipment.transcendence[].requiredMaterials[].amount` | Integer | × | - | 必要素材個数 |
| `equipment.transcendence[].requiredCurrency` | Integer | × | 0 | 必要通貨量（ゴールド） |
| `equipment.transcendence[].overrides.name` | String | × | - | 状態変化後のアイテム名称 |
| `equipment.transcendence[].overrides.enhance.maxLevel` | Integer | × | - | 状態変化後に上書きする `enhance.maxLevel` |
| `equipment.transcendence[].overrides.enchant.maxSlots` | Integer | × | - | 状態変化後に上書きする `enchant.maxSlots` |
| `equipment.transcendence[].overrides.rune.maxSlots` | Integer / Object | × | - | 状態変化後に上書きする `rune.maxSlots` |

## 列挙値・制約

### スロット・手数・アクセサリタグ

- `equipment.slot`: `WEAPON` / `SUBWEAPON` / `HEAD` / `CHEST` / `LEGS` / `FEET` / `ACCESSORY` / `SKILLBOOK` / `TOOL`
  - `SUBWEAPON` はオフハンド専用。`SKILLBOOK` は専用枠に1個装備し、装備中のみ `usableSkills` を使用許可に加える。
- `equipment.handType`: `ONE`（片手装備）/ `TWO`（両手装備）。`slot: WEAPON` または `TOOL` で指定する。
- `equipment.tag`（`slot: ACCESSORY` 必須）: `AMULET`（1枠）/ `TALISMAN`（2枠）/ `CHARM`（3枠）/ `CORE`（1枠）/ `RELIC`（2枠）。

### 装備条件

- `requiredLevel` はプレイヤーレベル、`requiredClasses[].level` は現在選択中クラスのクラスレベルを判定する。
- `requiredStatuses[]` は装備由来を除いた基本能力値（`STRENGTH` / `DEXTERITY` / `INTELLIGENCE` / `VITALITY` / `AGILITY` / `LUCK`）で判定する。条件未達中は新規装備不可、装着中の場合は補正・セット数・使用許可が停止する。

### ステータス・抽選・強化・拡張

- `stats[].random` は新規個体生成時に1回だけ離散抽選し、確定値を個体へ保存する。有限の十進数（小数4桁以内）かつ `offsetMax - offsetMin` が `step` の整数倍であること。
- `enhance.levels[].statIncrease[]` は前レベルからの差分であり、Lv1 から現在レベルまで累積加算する。ゼロ抽選付きの基礎 `FLAT` に対応する強化 `SCALAR` はその基礎ロールのみに乗算する。
- エンチャント候補は装備側ではなく [Enchant 共通スキーマ](../../12.features.enchant/docs.enchant.YAMLスキーマ定義.md) へ定義する。ルーン適合条件は [Rune スキーマ](../60.rune/docs.rune.YAMLスキーマ定義.md) へ集約する。
- `transcendence[].overrides` は指定した項目のみ上書きし、未指定項目は維持する。

### ツール用ステータス規約

- 採集道具（`slot: TOOL`）は `stats[]` に `GATHERING_LEVEL`（未定義時は `0`）と `MINING_SPEED` を定義する。
- 釣り竿（`slot: TOOL`, `tag: FISHING_ROD`）は `FISHING_LEVEL`・`CAST_DISTANCE`・`ATTACK` を竿単体の性能として定義する。

### 参照（ref）

- Buff: `buff:`（aliases: `bf`） / Rune: `rune:`（aliases: `rn`） / Set Effect: `set:`（aliases: `st`）

## 最小記述例（抽選指定）

```yaml
equipment:
  slot: WEAPON
  handType: ONE
  tag: SWORD
  stats:
    - status: MELEE_ATTACK
      type: FLAT
      value: 100
      random: { offsetMin: -8, offsetMax: 8, step: 1 }
```
