# Recipe YAML スキーマ定義

クラフト・調合・分解・ショップ購入条件のレシピを定義します。設計方針は [Recipe 設計](../docs/feature/85-recipe.md)、実例は [`v1.healing_potion_medium_recipe.yml`](v1.healing_potion_medium_recipe.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | - | レシピ ID（例: `healing_potion_medium_recipe`） |
| `type` | String | ○ | - | リソース種別（`RECIPE`） |
| `category` | String | ○ | - | レシピ種別（後述） |
| `name` | String | × | Null | レシピ表示名（色コード可） |
| `lore` | List<String> | × | emptyList | 説明文（色コード可） |
| `tags` | List<String> | × | emptyList | [`v1.tags.yml`](../76.shared.tag/v1.tags.yml) の `RECIPE` 対象タグ ID |
| `result.itemId` | String | △ | - | 生成アイテム参照（`{ ref: item:<id> }`。`SHOP` 以外で必須） |
| `result.amount` | Integer | × | 1 | 生成数 |
| `ingredients[]` | List | ○ | - | 素材リスト |
| `ingredients[].itemId` | String | ○ | - | 素材アイテム参照（`{ ref: item:<id> }`） |
| `ingredients[].amount` | Integer | ○ | - | 必要数 |
| `requiredLevel` | Integer | × | 0 | 必要なプレイヤーレベル（`0` で制限なし） |
| `requiredClasses[]` | List<String> | × | - | 使用可能なクラス ID リスト（未指定時は全クラス可） |
| `requiredCurrency` | Integer | × | 0 | 必要な通貨量（ゴールド） |
| `stationId` | String | × | Null | 必要な作業台・施設 ID（未指定時は場所制限なし） |
| `successRate` | Float | × | 100.0 | 成功確率（`0.00`〜`100.00`） |
| `failAction` | String | × | NONE | 失敗時挙動（`NONE`: 素材と通貨のみ消費 / `DESTROY`: 素材消滅） |
| `cooldownTicks` | Long | × | 0 | 実行後のクールダウン（tick、20 tick = 1 秒） |
| `onSuccess.sound` | String | × | Null | 成功時サウンドキー |
| `onSuccess.particle` | String | × | Null | 成功時パーティクル名 |
| `onFail.sound` | String | × | Null | 失敗時サウンドキー |
| `onFail.particle` | String | × | Null | 失敗時パーティクル名 |

## `category` 種別

| 値 | 説明 | `result` 必須 |
|:---|:---|:--:|
| `CRAFT` | 通常クラフト（素材からアイテム生成） | ○ |
| `ALCHEMY` | 調合（ポーション・消耗品等の生成） | ○ |
| `DISMANTLE` | 分解（アイテムから素材を生成） | ○ |
| `SHOP` | ショップ購入条件から参照する素材・通貨コスト | 任意 |

## 参照（ref）

他マスタからレシピを参照する場合は `recipe:` prefix（aliases: `rc`）を使用します。
