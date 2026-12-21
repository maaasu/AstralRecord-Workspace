# Orb アイテム YAML スキーマ定義

装備加工・スキルシジル操作・ペット復活等に使うオーブアイテムの固有項目を定義します。`category` は `orb` 固定です。

共通項目は [アイテム共通スキーマ](../docs.item.YAMLスキーマ定義.md)、オーブ系統・業務仕様は [Orb 設計](../../docs/feature/13-orb.md)、実例は [`v1.40a00003.tyr_orb.yml`](v1.40a00003.tyr_orb.yml) を参照してください。

## `orb.effect`

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `type` | String | ○ | - | `ENHANCE` / `ENHANCE_BOOST` / `REPAIR` / `TRANSCENDENCE` / `ENCHANT` / `RUNE_ATTACH` / `RUNE_DETACH` / `SIGIL_ATTACH` / `SIGIL_DETACH` / `PET_REVIVE` / `NEXUS_FUSION` |
| `targetSlots[]` | List<String> | 条件 | emptyList | 対象装備スロットの絞り込み（`ENHANCE` で指定） |
| `rank` | Integer | 条件 | Null | 対象ランク条件（`ENHANCE` は現在ランク、`TRANSCENDENCE` は `rankBasis` 基準のランク） |
| `rankBasis` | String | × | TARGET | `TRANSCENDENCE` の比較基準（`TARGET`: 次到達ランク / `CURRENT`: 使用前ランク） |
| `rankMode` | String | × | EXACT | ランク一致方式（`EXACT`: 一致 / `AT_MOST`: `rank` 以下） |
| `chargeSaleValue` | Boolean | × | false | `true` で成立操作 1 回ごとに非負 `saleValue` 分のゴールドを追加消費（`ENHANCE` / `REPAIR` / `TRANSCENDENCE` のみ有効） |
| `repairAmount` | Integer | 条件 | Null | `REPAIR` の固定耐久回復量 |
| `repairFull` | Boolean | 条件 | false | `REPAIR` で `true` の場合は最大耐久まで全回復 |
| `enchantMasterId` | String | 条件 | Null | 候補マスタ参照（`enchant:<id>` 形式）。`OVERWRITE_RANDOM` / `FILL_ONE_EMPTY` / `FILL_ALL_EMPTY` / `REROLL_VALUE_RANDOM` で必須、`REMOVE_RANDOM` / `LOCK_FIRST` は不要 |
| `enchantOperation` | String | 条件 | Null | `ENCHANT` で必須。`OVERWRITE_RANDOM` / `FILL_ONE_EMPTY` / `FILL_ALL_EMPTY` / `REROLL_VALUE_RANDOM` / `REMOVE_RANDOM` / `LOCK_FIRST` |

## 効果種別ごとの項目制約

- `ENHANCE` / `REPAIR` / `TRANSCENDENCE`: `chargeSaleValue` を指定可能。`REPAIR` は `repairAmount` または `repairFull: true` のいずれかを指定する。
- `ENCHANT`: `enchantOperation` が必須。候補参照を伴う操作では `enchantMasterId`（[Enchant スキーマ](../../12.features.enchant/docs.enchant.YAMLスキーマ定義.md)）が必須。
- `RUNE_ATTACH` / `RUNE_DETACH`: ルーン適合条件は [Rune スキーマ](../60.rune/docs.rune.YAMLスキーマ定義.md) を参照。
- `SIGIL_ATTACH` / `SIGIL_DETACH`: シジル装着条件（`targetScope: ALL | TAG | SKILL`・枠数・`equipGroupId`）は [Sigil スキーマ](../70.sigil/docs.sigil.YAMLスキーマ定義.md) を参照。装着後の取り外しは不可とし、`SIGIL_DETACH` は後方互換定義のみ残し実行は無効化。
- `PET_REVIVE`: `rank` / `targetSlots` は指定せず、Pet マスタの `rules.reviveOrbItemId` と一致するアイテム ID を使用する。
- `ENHANCE_BOOST` / `NEXUS_FUSION`: `type` 以外の効果パラメータは不要。
