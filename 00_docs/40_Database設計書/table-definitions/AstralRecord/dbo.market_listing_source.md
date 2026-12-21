# dbo.market_listing_source テーブル定義

マーケット出品を構成する escrow 元の `dbo.inventory_entry` と確保数量の対応表。スタック品は複数 BAG / HOTBAR entry を 1 出品へまとめられ、個体品は 1 件のみ持つ。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | 説明 |
|:--|:--|:--:|:--:|:--|
| `listing_id` | `UNIQUEIDENTIFIER` | ○ | ○ | 出品 ID（FK → `dbo.market_listing`） |
| `inventory_entry_id` | `UNIQUEIDENTIFIER` | ○ | ○ | escrow 元 entry ID（FK → `dbo.inventory_entry`） |
| `quantity` | `INT` |  | ○ | 当該 entry から確保した数量（`>= 1`） |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_market_listing_source` | PK | `listing_id, inventory_entry_id` |
| `FK_market_listing_source_listing` / `inventory_entry` | FK | `dbo.market_listing(listing_id)` / `dbo.inventory_entry(inventory_entry_id)`（`NO ACTION`） |
| `CK_market_listing_source_quantity` | CHECK | `quantity >= 1` |
| `IX_market_listing_source_inventory_entry` | INDEX | `inventory_entry_id` |
