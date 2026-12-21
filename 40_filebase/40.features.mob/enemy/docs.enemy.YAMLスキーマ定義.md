# Enemy YAML スキーマ定義

通常エネミー（`category: ENEMY`）の固有フィールド（ターゲット選択・戦闘 AI・ドロップ）を定義します。

共通フィールド（`schemaVersion`, `id`, `type`, `category`, `name`, `entityType`, `baseStats`, `equipment`, `defenseEligible`, `ai.idle` 等）は [Mob 共通スキーマ](../docs.mob.YAMLスキーマ定義.md)、設計方針は [Enemy 設計](../../docs/feature/46-enemy.md) を参照してください。実例は [`v1.arneria_nightbone.yml`](v1.arneria_nightbone.yml)・[`v1.arneria_wall_archer.yml`](v1.arneria_wall_archer.yml) を参照してください。

## スキーマ定義

### ai.targeting（ターゲット選択）

`ai.targeting` を省略すると非敵対（自動検知・反撃なし）として扱います。

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `ai.targeting.strategy` | String | ○ | - | ターゲット選択方式（`NEAREST` / `HIGHEST_THREAT` / `RANDOM` / `LOWEST_HP`） |
| `ai.targeting.aggroRange` | Double | ○ | - | 敵対検知範囲（ブロック単位） |
| `ai.targeting.deaggroRange` | Double | × | aggroRange × 2 | 敵対解除距離（ブロック単位） |
| `ai.targeting.leashRange` | Double | × | 30.0 | スポーン地点からの最大追跡距離（超過でリセット） |
| `ai.targeting.retaliateOnly` | Boolean | × | false | `true` の場合は自動検知せず、被弾後の反撃対象のみをターゲットにする |

### ai.combat（戦闘行動）

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `ai.combat.style` | String | ○ | - | 戦闘スタイル（`MELEE`: 近接 / `RANGED`: 物理遠距離 / `MAGIC`: 魔法遠距離） |
| `ai.combat.preferredRange` | Double | × | 1.0 | 戦闘時の理想距離（ブロック単位） |
| `ai.combat.normalAttack` | Map | × | - | 通常攻撃設定（省略時は通常攻撃なし） |
| `ai.combat.normalAttack.range` | Double | ○ | - | 通常攻撃が届く距離（ブロック単位） |
| `ai.combat.normalAttack.intervalTicks` | Long | ○ | - | 通常攻撃の間隔（tick、20 tick = 1 秒） |
| `ai.combat.skills[]` | List | × | empty | Mob 専用スキルの発動候補リスト |
| `ai.combat.skills[].id` | String | ○ | - | `mob_` 接頭辞の Mob 専用スキル ID（プレイヤー向けスキルマスタには登録しない） |
| `ai.combat.skills[].activationRange` | Double | × | 実装既定値 | 発動を試みる距離（ブロック単位） |
| `ai.combat.skills[].cooldownTicks` | Long | × | 実装既定値 | 再発動までのクールダウン（tick） |
| `ai.combat.skills[].castTimeTicks` | Long | × | 実装既定値 | 詠唱時間（tick。`0` で即時発動、`1` 以上で詠唱表示） |
| `ai.combat.skills[].params` | Map<String, Double> | × | empty | スキル実装固有の数値パラメータ（最大 10 個。キー・値域は Minestom スキル実装を正本とする） |

- `normalAttack` と `skills` は併用可能。旧形式の `attackIntervalTicks` や `skills` の文字列配列は互換読込のみとし、新規・更新ではオブジェクト形式を使用する。

### drops（ドロップ設定）

`drops` は任意です。省略時は経験値・通貨・アイテムを付与しません。`drops.items[]` と `drops.lootTable` は併用可能です。

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `drops.exp` | Integer | ○ | - | 撃破時の獲得経験値（`drops` 定義時は必須） |
| `drops.money` | Map | × | Null | 撃破時の獲得ゴールド範囲 |
| `drops.money.min` | Integer | ○ | - | 最小額 |
| `drops.money.max` | Integer | ○ | - | 最大額 |
| `drops.items[]` | List | × | emptyList | ドロップアイテム一覧 |
| `drops.items[].itemId` | String | ○ | - | アイテム参照（`{ ref: item:<id> }`） |
| `drops.items[].rate` | Double | ○ | - | ドロップ確率（`0.00`〜`100.00`） |
| `drops.items[].amount` | String | × | 1 | 数量（固定値または `1~3` 範囲） |
| `drops.items[].luckAffected` | Boolean | × | true | `true` で幸運・ドロップ率補正の影響を受ける |
| `drops.items[].hidden` | Boolean | × | false | `true` で図鑑表示から隠す |
| `drops.lootTable` | String | × | Null | LootTable 参照（`{ ref: loot_table:<id> }`） |
