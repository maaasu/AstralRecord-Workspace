# CONSUMABLE (消耗品) YAML スキーマ定義

消耗品の固有項目を定義します。共通項目は [アイテム共通スキーマ](../docs.item.YAMLスキーマ定義.md)、アカウント特典・チャンネルブースト・ショップ運用仕様は [Consumable 設計](../../docs/feature/14-consumable.md) を参照してください。

実例は [`v1.30a00001.energy_baked.yml`](v1.30a00001.energy_baked.yml)・[`v1.30a00002.healing_potion_small.yml`](v1.30a00002.healing_potion_small.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `maxStack` | Integer | × | 64 | アイテムの最大スタック数 |
| `consumable.onUse.usingSound` | String | × | Null | 使用待機時のサウンドキー（未指定時は `entity.generic.drink`、食料は `entity.generic.eat`） |
| `consumable.onUse.sound` | String | × | Null | 効果適用後のサウンドキー（例: `entity.player.levelup`） |
| `consumable.onUse.effect` | String | × | Null | 使用時のパーティクル名（例: `happy_villager`） |
| `consumable.onUse.amount` | Integer | × | 1 | 1回の使用で消費する個数 |
| `consumable.onUse.useTimeTicks` | Long | × | 40 | 使用完了までの静止時間（tick、20 tick = 1 秒） |
| `consumable.onUse.cooldownTicks` | Long | × | 40 | 使用成功後のクールダウン（tick、20 tick = 1 秒） |
| `consumable.effects[]` | List | ○ | - | 使用時に適用する効果のリスト |
| `consumable.effects[].type` | String | ○ | - | 効果種別（後述） |
| `consumable.effects[].rate` | Double | × | 100 | 発動確率（`0`〜`100`） |
| `consumable.effects[].value` | Double | × | - | 回復量・付与回数・日数・ブースト倍率（効果種別に応じて使用） |
| `consumable.effects[].status` | String | × | - | 回復対象（`type: RECOVER` / `HEAL` 時に使用: `HP` / `MP` / `ENERGY`） |
| `consumable.effects[].isPercent` | Boolean | × | false | `true` で `value` を最大値割合として扱う（例: `0.10` = 10%、回復系専用） |
| `consumable.effects[].buffId` | String | × | - | 付与する Buff 参照（`type: BUFF` 時に使用。`{ ref: buff:<id> }`） |
| `consumable.effects[].durationSeconds` | Integer | × | - | チャンネルブーストの有効秒数（ブースト効果で必須） |

## 列挙値・制約

### `consumable.effects[].type`

- 回復: `RECOVER` / `HEAL`（`RECOVER` 互換エイリアス）
- バフ付与: `BUFF`
- アカウント特典券: `INSTANCE_PRIORITY` / `VIP_DONER` / `VIP_ASTRALDER`
- チャンネルブースト券: `CHANNEL_EXP_BOOST` / `CHANNEL_DROP_BOOST` / `CHANNEL_SPECIAL_BOOST`

### 特典券・ブースト券の定義制約

- 特典券・チャンネルブースト券は、効果 1 件・`rate: 100`・`isPercent: false`・`onUse.amount: 1`・`unTradeable: true`・`unSellable: true` とする。
- チャンネルブースト券の `value` は倍率（例: `1.1`）、`durationSeconds` は有効秒数（現行受理値は `3600`）を指定する。
