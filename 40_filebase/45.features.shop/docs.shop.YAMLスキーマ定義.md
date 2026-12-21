# Shop YAML スキーマ定義

ショップ・交換所の商品一覧と交換条件を定義します。分類・価格・整列方針やショップ GUI の詳細は [Shop 設計](../docs/feature/45-shop.md)、実例は [`v1.alchemy_shop.yml`](v1.alchemy_shop.yml)・[`v1.armor_craftsman_shop.yml`](v1.armor_craftsman_shop.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | 説明 |
|:---|:---|:--:|:---|
| `schemaVersion` | Integer | ○ | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | ショップ ID |
| `type` | String | ○ | リソース種別（`SHOP` 固定） |
| `name` | String | ○ | GUI タイトル（`&` カラーコード可） |
| `mode` | String | × | `SHOP`（既定）または `EXCHANGE`（交換所表記） |
| `access` | String | × | `PUBLIC`（既定）または `NPC_ONLY`（コマンド一覧・タブ補完から除外） |
| `items[]` | List | ○ | 商品エントリのリスト（空ショップは `[]`） |
| `items[].id` | String | ○ | ショップ内で一意なエントリ ID |
| `items[].itemId` | String or `{ ref }` | ○ | 販売・交換先アイテム ID（`{ ref: item:<id> }` 形式可） |
| `items[].category` | String | ○ | 販売・交換先アイテムのカテゴリ |
| `items[].amount` | Integer | × | 1 単位あたりの付与個数（既定 `1`） |
| `items[].page` | Integer | × | 1 始まりのページ番号（既定 `1`） |
| `items[].slot` | Integer | × | 販売領域内の論理スロット番号（`0`〜`27`） |
| `items[].row` | Integer | × | 1 始まりの行番号（`slot` 未指定時に `column` と併用） |
| `items[].column` | Integer | × | 1 始まりの列番号（`slot` 未指定時に `row` と併用） |
| `items[].priceGold` | Integer | × | 1 単位あたりの消費ゴールド（既定 `0`） |
| `items[].requiredItems[]` | List | × | 1 単位あたりの必要アイテム・通貨コスト |
| `items[].requiredItems[].itemId` | String or `{ ref }` | ○ | 必要アイテム ID |
| `items[].requiredItems[].category` | String | × | 必要アイテムのカテゴリ（既定 `material`、`currency` / `equipment` 等も指定可） |
| `items[].requiredItems[].amount` | Integer | ○ | 1 単位あたりの必要個数 |
| `items[].recipeId` | String or `{ ref }` | × | 追加コスト源となる `category: SHOP` のレシピ参照 |

## 補足

- `mode: EXCHANGE` と `access: NPC_ONLY` を組み合わせることで、NPC 導線専用の両替所を定義できます。
- 他マスタからショップを参照する場合は `shop:` prefix を使用します。
