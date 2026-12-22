# アカウント進行プリセット YAML スキーマ定義

職業・ビルドごとのレベル別戦闘構成と達成済みガイドを定義します。配置先は `v1.<id>.yml`、型・必須項目の正本は [`schemas/progression-preset.v1.schema.json`](schemas/progression-preset.v1.schema.json) です。

適用コマンド・再利用/置換挙動・作成ルールは [Progression Preset 設計](../docs/feature/90-progression_preset.md) を参照してください。

## スキーマ定義

| キー | 意味 |
|:---|:---|
| `schemaVersion` | `1` 固定 |
| `type` | `PROGRESSION_PRESET` 固定 |
| `id` | ファイル名に含める一意の ID |
| `name` | プリセットの表示名 |
| `classId` | 対象職業 ID（管理者職は対象外） |
| `buildId` | 対象職業内で一意なビルド ID |
| `levels` | レベル別スナップショット配列（先頭を `level: 1` とし昇順） |
| `levels[].level` | 開始プレイヤーレベル（`1`〜`50`） |
| `levels[].classLevel` | 適用する職業レベル |
| `levels[].completedGuideIds` | 達成済みにするガイドマスタ `id` 一覧（重複不可。適用時は完全置換、省略時は空） |
| `levels[].nodes` | 習得済みスキルツリーノードの整数 ID 一覧（接続・前提条件を満たすこと） |
| `levels[].equipment` | `slot` と `item:<id>` を持つ装備一覧（`MAIN_HAND` 必須、同一枠重複不可） |
| `equipment[].enhanceLevel` | 強化値（省略時は `0`。状態変化前の装備マスタ定義段階のみ） |
| `equipment[].enchants` | 付与エンチャント一覧（記載順で枠を割り当て、`equipment.enchant.maxSlots` 以内） |
| `enchants[].enchantMasterId` | 候補マスタ参照（`enchant:<id>`） |
| `enchants[].effectId` | 装備区分（`WEAPON` / `ARMOR` / `ACCESSORY`）に対応する効果 ID（重複不可） |
| `enchants[].value` | 確定値（絶対値 `100000000000` 以下・小数 4 桁までの文字列、例: `"3.125"`） |
| `levels[].hotbar` | ホットバー配置一覧（`slot`: `2`〜`9`、`item`: `item:<id>`、`amount`: 1 以上・既定 `1`） |
| `levels[].inventory` | バッグ配置一覧（`slot`: 1 以上・任意、`item`: `item:<id>`、`amount`: 1 以上・既定 `1`） |
| `levels[].learnedSkills` | 習得済みスキル一覧（`skill`: `skill:<id>` 重複不可、`skillLevel`: 既定 `1`、`sigils`: 1 始まり `slot` + `item`） |
| `levels[].skills` | アクティブスキル枠一覧（`slot`: `1`〜`8`、`skill`: `skill:<id>`。同一チェックポイントの `learnedSkills` を参照） |
| `levels[].passives` | パッシブスキル枠一覧（`slot`: `1`〜`12`、`skill`: `skill:<id>`。設定枠不要パッシブは指定不可） |

## 列挙値・制約

- `equipment[].slot`: `MAIN_HAND` / `OFF_HAND` / `HEAD` / `CHEST` / `LEGS` / `FEET` / `SKILLBOOK` / `AMULET` / `TALISMAN_1` / `TALISMAN_2` / `CHARM_1` / `CHARM_2` / `CHARM_3` / `CORE` / `RELIC_1` / `RELIC_2`（最大 16 枠。アクセサリは装備マスタの `tag` と一致必須）。
- `hotbar` / `inventory` には通貨・ペット・ペット卵を除くアイテムを指定する（ホットバーの装備は `amount: 1`）。
- シジルは対象スキルの `allowedSigilIds`・`sigilSlotsByLevel` および `equipGroupId` 非重複の制約を満たすこと。
