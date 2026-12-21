# dbo.market_listing テーブル定義

マーケット出品（価格・相場スナップショット・状態・購入残数・取消および売上受取の冪等 receipt）を管理するテーブル。複数 entry にまたがる escrow 元は `dbo.market_listing_source` で管理し、`source_inventory_entry_id` は互換用の先頭 source を保持する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `listing_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | 出品 ID |
| `seller_account_id` / `buyer_account_id` | `UNIQUEIDENTIFIER` |  | ○ / - |  | 出品者 / 購入者アカウント UUID（FK → `dbo.account.uuid`） |
| `source_inventory_entry_id` | `UNIQUEIDENTIFIER` |  |  |  | 互換用の先頭 escrow 元 entry（FK → `dbo.inventory_entry`） |
| `item_category` / `item_id` | `NVARCHAR(50)` / `NVARCHAR(100)` |  | ○ |  | item カテゴリ / マスタ ID |
| `instance_type` / `instance_id` | `NVARCHAR(30)` / `UNIQUEIDENTIFIER` |  |  |  | 個体出品時の種別（現行 `EQUIPMENT`） / 個体 UUID |
| `quantity` / `remaining_quantity` | `INT` |  | ○ | - / `0` | 出品総数量 / 現在 escrow の購入可能残数（売却・取消済みは `0`） |
| `currency_id` | `NVARCHAR(50)` |  | ○ |  | 支払い通貨 ID |
| `unit_price` / `total_price` / `price_floor` | `BIGINT` |  | ○ |  | 単価 / 総額（`unit_price * quantity`） / 店売り価格下限 |
| `reference_unit_price` / `price_deviation_rate` | `BIGINT` / `DECIMAL(18,6)` |  |  |  | 相場参照単価 / `unit_price / reference_unit_price`（小数第 6 位丸め、算出不可・範囲外は `NULL`） |
| `price_confidence` | `NVARCHAR(20)` |  | ○ |  | `HIGH` / `MEDIUM` / `LOW` |
| `valuation_signature` / `valuation_snapshot_json` | `NVARCHAR(300)` / `NVARCHAR(MAX)` |  |  |  | 個体評価シグネチャ / 出品時評価 JSON |
| `status` / `status_reason` | `NVARCHAR(20)` / `NVARCHAR(200)` |  | ○ / - | `ACTIVE` | `ACTIVE` / `SOLD` / `CANCELED` / `EXPIRED` / `SUSPENDED` と理由 |
| `listed_at` / `expires_at` / `sold_at` / `canceled_at` | `DATETIME2(3)` |  | ○/○/-/- |  | 出品・期限・成立・キャンセル日時 |
| `cancel_idempotency_key` / `cancel_request_hash` / `cancel_response_json` / `cancel_completed_at` | `NVARCHAR(128)` / `CHAR(64)` / `NVARCHAR(MAX)` / `DATETIME2(3)` |  |  |  | 取消の冪等 receipt 4 列（すべて `NULL` またはすべて非 `NULL`） |
| `proceeds_claim_idempotency_key` / `proceeds_claim_amount` / `proceeds_claim_affected_entry_ids_json` / `proceeds_claimed_at` | `NVARCHAR(128)` / `BIGINT` / `NVARCHAR(MAX)` / `DATETIME2(3)` |  |  |  | 売上受取の冪等 receipt 4 列 |
| `version` | `INT` |  | ○ | `1` | 楽観ロック版（`>= 1`） |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_market_listing` | PK | `listing_id` |
| `FK_market_listing_seller_account` / `buyer_account` / `inventory_entry` | FK | `dbo.account(uuid)` / `dbo.inventory_entry(inventory_entry_id)`（いずれも `NO ACTION`） |
| `CK_market_listing_quantity` / `remaining_quantity` / `price` / `version` | CHECK | 数量・残数範囲、価格整合、`version >= 1` |
| `CK_market_listing_confidence` / `status` | CHECK | 列挙値制限 |
| `CK_market_listing_valuation_json` / `cancel_response_json` / `proceeds_claim_entries_json` | CHECK | `NULL` または `ISJSON = 1` |
| `CK_market_listing_cancel_receipt` / `proceeds_claim_amount` | CHECK | 取消 4 列の一貫性、受取額 `>= 1` |
| `IX_market_listing_status_listed_at` / `seller_status` / `item_status_price` | INDEX | 出品一覧・アカウント別集計・商品検索 |
| `IX_market_listing_instance_active_status` | INDEX | `instance_type, instance_id, is_deleted, status`（個体出品の更新ロック用） |
| `IX_market_listing_is_deleted` / `source_inventory_entry_id` | INDEX / FILTERED | 論理削除フィルタ / `WHERE source_inventory_entry_id IS NOT NULL` |
