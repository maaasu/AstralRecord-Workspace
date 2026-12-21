# Boss YAML スキーマ定義

ボス Mob（`category: BOSS`）の固有フィールドを定義します。共通フィールドは [Mob 共通スキーマ](../docs.mob.YAMLスキーマ定義.md)、戦闘 AI・ドロップの詳細仕様は [Enemy スキーマ](../enemy/docs.enemy.YAMLスキーマ定義.md)、ボス設計・参加人数スケーリング仕様は [Boss 設計](../../docs/feature/44-boss.md) を参照してください。実例は [`v1.morgras.yml`](v1.morgras.yml) を参照してください。

フェーズ遷移・専用ギミック・特殊演出はゲームサーバー実装側で定義し、本スキーマでは宣言しません。

## スキーマ定義

### 戦闘 AI・ドロップ（Enemy 共通構造）

`ai.targeting`・`ai.combat`・`drops` の意味と制約は [Enemy スキーマ](../enemy/docs.enemy.YAMLスキーマ定義.md) と同一です。

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `ai.targeting.strategy` | String | ○ | - | `NEAREST` / `HIGHEST_THREAT` / `RANDOM` / `LOWEST_HP` |
| `ai.targeting.aggroRange` | Double | ○ | - | 敵対検知範囲（ブロック単位） |
| `ai.targeting.deaggroRange` | Double | × | aggroRange × 2 | 敵対解除距離（ブロック単位） |
| `ai.targeting.leashRange` | Double | × | 30.0 | 最大追跡距離（超過でリセット） |
| `ai.targeting.retaliateOnly` | Boolean | × | false | 被弾後のみターゲット選定するか |
| `ai.combat.style` | String | ○ | - | `MELEE` / `RANGED` / `MAGIC` |
| `ai.combat.preferredRange` | Double | × | 1.0 | 戦闘時の理想距離（ブロック単位） |
| `ai.combat.normalAttack` | Map | × | - | 通常攻撃設定（省略時は通常攻撃なし） |
| `ai.combat.normalAttack.range` | Double | ○ | - | 通常攻撃の射程（ブロック単位） |
| `ai.combat.normalAttack.intervalTicks` | Long | ○ | - | 通常攻撃の間隔（tick） |
| `ai.combat.skills[]` | List | × | empty | `mob_` ID の Mob 専用スキル候補リスト |
| `ai.combat.skills[].id` | String | ○ | - | Mob 専用スキル ID |
| `ai.combat.skills[].activationRange` | Double | × | 実装既定値 | 発動を試みる距離 |
| `ai.combat.skills[].cooldownTicks` | Long | × | 実装既定値 | クールダウン（tick） |
| `ai.combat.skills[].castTimeTicks` | Long | × | 実装既定値 | 詠唱時間（tick） |
| `ai.combat.skills[].params` | Map<String, Double> | × | empty | スキル実装固有パラメータ（最大 10 個） |
| `drops.exp` | Integer | ○ | - | 撃破時の獲得経験値（`drops` 定義時は必須） |
| `drops.money` | Map | × | Null | 撃破時の獲得ゴールド範囲 |
| `drops.money.min` | Integer | ○ | - | 最小額 |
| `drops.money.max` | Integer | ○ | - | 最大額 |
| `drops.items[]` | List | × | emptyList | ドロップアイテム一覧 |
| `drops.items[].itemId` | String | ○ | - | アイテム参照（`{ ref: item:<id> }`） |
| `drops.items[].rate` | Double | ○ | - | ドロップ確率（`0.00`〜`100.00`） |
| `drops.items[].amount` | String | × | 1 | 数量（固定値または `1~3` 範囲） |
| `drops.items[].luckAffected` | Boolean | × | true | 幸運・ドロップ率補正の対象か |
| `drops.items[].hidden` | Boolean | × | false | 図鑑表示から隠すか |
| `drops.lootTable` | String | × | Null | LootTable 参照（`{ ref: loot_table:<id> }`） |

## challenge

ボス挑戦を有効にする場合、`BOSS` マスタに `challenge` を定義します。

| キー | 型 | 必須 | 既定値 | 説明 |
|:---|:---|:--:|:---|:---|
| `challenge.recommendedPlayerLevel` | Integer | × | - | 推奨プレイヤーレベル（1 以上。参加条件とは独立） |
| `challenge.fieldWorldId` | String | ○ | - | `worldType: BOSS_FIELD` のワールドマスタ ID |
| `challenge.entryLocation.worldId` | String | ○ | - | 挑戦受付地点のワールド ID |
| `challenge.entryLocation.x/y/z` | Double | ○ | - | 挑戦受付地点の座標 |
| `challenge.entryLocation.yaw/pitch` | Double | × | - | 受付地点の向き |
| `challenge.entryRadius` | Double | × | 3.0 | スニーク受付半径 |
| `challenge.playerSpawnLocation.x/y/z` | Double | ○ | - | フィールド内の参加者転送先座標 |
| `challenge.bossSpawnLocation.x/y/z` | Double | ○ | - | フィールド内のボススポーン座標 |
| `challenge.partyMin` | Integer | × | 1 | 最小参加人数 |
| `challenge.partyMax` | Integer | × | 6 | 最大参加人数 |
| `challenge.timeLimitSeconds` | Long | × | 600 | 制限時間（秒） |
| `challenge.deathLimit` | Integer | × | 5 | パーティー共有の死亡許容回数（0 以上。次回の死亡で終了） |
| `challenge.reviveDelaySeconds` | Long | × | 5 | 許容回数内の死亡から復帰するまでの秒数 |
| `challenge.scaling.enabled` | Boolean | × | false | ボス挑戦固有の与ダメージ補正を有効化するか |
| `challenge.scaling.attackPerExtraPlayer` | Double | × | - | 2 人目以降 1 人あたりの与ダメージ増加率（%） |
