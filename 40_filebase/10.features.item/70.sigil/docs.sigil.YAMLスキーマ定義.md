# SIGIL (シジル) YAML スキーマ定義

習得済みスキル個体へ装着し、対象スキルの計算中だけステータス補正または固有ロジックを適用するシジルアイテムの固有項目を定義します。`category` は `sigil` 固定です。

共通項目は [アイテム共通スキーマ](../docs.item.YAMLスキーマ定義.md)、装着許可 ID とレベル別枠数は [Skill スキーマ](../../30.features.skill/docs.skill.YAMLスキーマ定義.md)、装着・脱着オーブは [Orb スキーマ](../40.orb/docs.orb.YAMLスキーマ定義.md) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `maxStack` | Integer | × | `64` | 通常インベントリでの最大スタック数 |
| `sigil` | Map | ○ | - | シジル固有定義（`category: sigil` で必須） |
| `sigil.equipGroupId` | String | ○ | - | 同一スキル個体への重複装着を防ぐグループ ID（1〜128 文字、`id` とは独立） |
| `sigil.modifiers[]` | List | × | `[]` | 装着中スキルの計算時のみ加算するステータス補正（ロジック変更型は空リスト） |
| `sigil.modifiers[].status` | String | ○ | - | [`v1.status_types.yml`](../../75.shared.status/v1.status_types.yml) に存在する共有ステータス ID |
| `sigil.modifiers[].value` | Double | ○ | - | 対象ステータスへの加算値（有限値。同一ステータスは装着シジル間で合算） |

## 制約

- シジル `id` は 100 文字以内とする。
- 装着可否は対象スキル側の `allowedSigilIds`・`sigilSlotsByLevel` および同一 `equipGroupId` の非重複で判定する。
- `sigil.modifiers[]` は補正方式 `type` を持たず、表示・計算単位は共有ステータスカタログ定義に従う。
- ロジック変更型シジルは `sigil.modifiers: []` とし、対応するスキル実装側でシジル ID を参照する（YAML 単体で新ロジックは定義不可）。

## 最小記述例

```yaml
sigil:
  equipGroupId: cooldown_reduction
  modifiers:
    - status: COOLDOWN_REDUCTION
      value: 5
```
