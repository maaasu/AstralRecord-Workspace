# RUNE (ルーン) YAML スキーマ定義

装備スロットに装着してステータス補正を付与するルーンアイテムの固有項目を定義します（スキル付与は行いません）。共通項目は [アイテム共通スキーマ](../docs.item.YAMLスキーマ定義.md)、設計方針は [Rune 設計](../../docs/feature/18-rune.md) を参照してください。

> **参照カタログ**: `status` は [`v1.status_types.yml`](../../75.shared.status/v1.status_types.yml)、`targetTags[]` は [`v1.tags.yml`](../../76.shared.tag/v1.tags.yml) の `EQUIPMENT` 対象 ID を使用します。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `rune.targetSlots[]` | List<String> | ○ | - | 装着可能な装備スロット種別のリスト（後述）。`ANY` で全スロット対応 |
| `rune.targetTags[]` | List<String> | × | 空リスト | 装備 `equipment.tag` の追加条件（`EQUIPMENT` 対象タグ ID。未指定時は制限なし） |
| `rune.requiredEnhanceLevel` | Integer | × | 0 | 装着に必要な装備の最小強化レベル（`0` で制限なし） |
| `rune.stats[]` | List | × | - | 装着中に装備へ付与するステータス補正のリスト |
| `rune.stats[].status` | String | × | - | 対象ステータス ID（`StatusType`） |
| `rune.stats[].type` | String | × | - | 補正方式（`FLAT`: 定数加算 / `SCALAR`: 乗算係数） |
| `rune.stats[].value` | String | × | - | 固定の補正値（範囲指定不可。%系 `FLAT` は表示単位、`SCALAR` は `0.10` = `+10%`） |

## 列挙値・制約

- `rune.targetSlots[]`: `ANY` / `WEAPON` / `SUBWEAPON` / `HEAD` / `CHEST` / `LEGS` / `FEET` / `ACCESSORY` / `TOOL`（複数指定時は OR 条件）。
- `rune.targetTags[]`: 複数指定時は OR 条件。`targetSlots[]` と併用した場合はスロット条件とタグ条件の AND 条件。
- ルーンは `itemId` で管理するスタックアイテムであり、個体 ID・作成時ランダムロール・範囲値は使用しない。

## 最小 YAML 例

```yaml
schemaVersion: 1
id: 60a00001
category: rune
name: "&c攻撃のルーン【小】"
icon: BRICK
rarity: COMMON
maxStack: 64
rune:
  targetSlots: [WEAPON]
  targetTags: [SWORD]
  requiredEnhanceLevel: 3
  stats:
    - status: ATTACK
      type: FLAT
      value: 5
```
