# SIGIL (シジル) YAML スキーマ定義

習得済みスキル個体へ消費装着し、対象スキルの計算中だけステータス補正または挙動フックを適用するシジルアイテムの固有項目を定義します。`category` は `sigil` 固定です。

共通項目は [アイテム共通スキーマ](../docs.item.YAMLスキーマ定義.md)、レベル別枠数は [Skill スキーマ](../../30.features.skill/docs.skill.YAMLスキーマ定義.md)、装着用オーブは [Orb スキーマ](../40.orb/docs.orb.YAMLスキーマ定義.md) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `maxStack` | Integer | × | `64` | 通常インベントリでの最大スタック数 |
| `sigil` | Map | ○ | - | シジル固有定義（`category: sigil` で必須） |
| `sigil.equipGroupId` | String | ○ | - | 同一スキル個体への重複装着を防ぐグループ ID（1〜128 文字、`id` とは独立） |
| `sigil.tier` | Integer | × | `1` | 1 以上の整数。シジルの希少度・難易度ティア |
| `sigil.targetScope` | String | ○ | - | 装着対象の3階層区分。`ALL`（全スキル汎用）/ `TAG`（タグ専用）/ `SKILL`（特定スキル特化） |
| `sigil.requiredTags[]` | List<String> | 条件 | `[]` | `targetScope: TAG` で必須（1件以上）。[`v1.tags.yml`](../../76.shared.tag/v1.tags.yml) の `SKILL` 対象タグ ID（すべて一致で装着可） |
| `sigil.targetSkillIds[]` | List<String> | 条件 | `[]` | `targetScope: SKILL` で必須（1件以上）。対象スキル参照（`skill:<id>` または `<id>`） |
| `sigil.modifiers[]` | List | × | `[]` | 装着中スキルの計算時のみ加算するステータス補正 |
| `sigil.modifiers[].status` | String | ○ | - | [`v1.status_types.yml`](../../75.shared.status/v1.status_types.yml) に存在する共有ステータス ID |
| `sigil.modifiers[].value` | Double | ○ | - | 対象ステータスへの加算値（有限値。同一ステータスは装着シジル間で合算） |
| `sigil.behaviors[]` | List | × | `[]` | スキル挙動を変化させるフック定義（TypeScript 実行基盤へ `sigilBehaviors` として渡す） |
| `sigil.behaviors[].id` | String | ○ | - | 挙動フック識別子（1〜128 文字、重複不可） |
| `sigil.behaviors[].params` | Map | × | `{}` | 挙動フックへ渡す任意パラメータ |

## 制約と装着規則

- シジル `id` は 100 文字以内とする。
- 装着可否は `sigil.targetScope`（`ALL`: 不問、`TAG`: `requiredTags` 全一致、`SKILL`: `targetSkillIds` 一致、省略時のみ旧 `allowedSigilIds` 互換）、スキル側の `sigilSlotsByLevel`、および同一 `equipGroupId` の非重複で判定する。
- 短縮系補正の上限は 50% を維持する。
- `sigil.modifiers[]` は補正方式 `type` を持たず、表示・計算単位は共有ステータスカタログ定義に従う。
- `sigil.behaviors[]` は対応するスキル／共通キット側で解釈する（YAML 単体で新ロジックは定義不可）。
- 装着は `SIGIL_ATTACH` オーブとシジルを各 1 個消費して行い、**装着後の取り外しは不可**とする（構成変更はスキル忘却で再習得）。`SIGIL_DETACH` は後方互換定義のみ残置し実行は無効化。
