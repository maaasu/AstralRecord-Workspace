# dbo.market_transaction テーブル定義

マーケットの約定履歴を管理するテーブル。相場算出の正本データとして使用するため、成立時点の商品情報・価格・評価情報を冗長保持する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `transaction_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | 取引 ID |
| `listing_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 出品 ID（FK → `dbo.market_listing`） |
| `seller_account_id` / `buyer_account_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 出品者 / 購入者アカウント UUID（FK → `dbo.account.uuid`） |
| `item_category` / `item_id` | `NVARCHAR(50)` / `NVARCHAR(100)` |  | ○ |  | item カテゴリ / マスタ ID |
| `instance_type` / `instance_id` | `NVARCHAR(30)` / `UNIQUEIDENTIFIER` |  |  |  | 個体種別 / 個体 UUID |
| `quantity` | `INT` |  | ○ |  | 数量（`>= 1`） |
| `currency_id` | `NVARCHAR(50)` |  | ○ |  | 支払い通貨 ID |
| `unit_price` / `total_price` / `fee_amount` / `seller_proceeds` | `BIGINT` |  | ○ | `fee_amount = 0` | 単価 / 総額 / 手数料 / 売主受取額（`total_price - fee_amount`） |
| `valuation_signature` / `valuation_snapshot_json` | `NVARCHAR(300)` / `NVARCHAR(MAX)` |  |  |  | 個体評価シグネチャ / 成立時評価 JSON |
| `idempotency_key` | `NVARCHAR(100)` |  | ○ |  | 二重購入防止キー |
| `affected_inventory_entry_ids_json` | `NVARCHAR(MAX)` |  |  |  | 購入応答再生用の更新済み inventory entry ID 配列 JSON |
| `completed_at` / `created_at` | `DATETIME2(3)` |  | ○ |  | 成立日時 / 作成日時 |
| `created_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者 UUID |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_market_transaction` | PK | `transaction_id` |
| `FK_market_transaction_listing` / `seller_account` / `buyer_account` | FK | `dbo.market_listing(listing_id)` / `dbo.account(uuid)`（`NO ACTION`） |
| `UQ_market_transaction_idempotency` | UNIQUE | `buyer_account_id, idempotency_key` |
| `CK_market_transaction_quantity` / `price` | CHECK | `quantity >= 1`、`unit_price >= 1`・`total_price`・`fee_amount`・`seller_proceeds` 整合 |
| `CK_market_transaction_valuation_json` / `affected_entries_json` | CHECK | `NULL` または `ISJSON = 1` |
| `IX_market_transaction_listing` | INDEX | `listing_id`（部分購入を含む出品別約定検索） |
| `IX_market_transaction_item_completed` / `completed` / `category_completed` | INDEX | 相場算出・公開履歴ページング（`completed_at DESC, transaction_id DESC`） |
| `IX_market_transaction_signature_completed` / `seller` / `buyer` | INDEX | 個体条件別相場・出品者履歴・購入者履歴 |
