# dbo.market_price_snapshot テーブル定義

マーケット相場見積のスナップショットを保持するテーブル。出品時・監査時の価格判定根拠を残し、Web 表示や運用調査に利用する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | 説明 |
|:--|:--|:--:|:--:|:--|
| `snapshot_id` | `UNIQUEIDENTIFIER` | ○ | ○ | スナップショット ID |
| `listing_id` / `transaction_id` | `UNIQUEIDENTIFIER` |  |  | 関連出品 ID / 関連取引 ID（FK → `market_listing` / `market_transaction`） |
| `item_category` / `item_id` | `NVARCHAR(50)` / `NVARCHAR(100)` |  | ○ | item カテゴリ / マスタ ID |
| `instance_type` / `instance_id` | `NVARCHAR(30)` / `UNIQUEIDENTIFIER` |  |  | 個体種別 / 個体 UUID |
| `valuation_signature` | `NVARCHAR(300)` |  |  | 個体評価シグネチャ |
| `reference_scope` / `sample_count` / `confidence` | `NVARCHAR(50)` / `INT` / `NVARCHAR(20)` |  | ○ | 相場参照範囲 / 参照件数（`>= 0`） / 信頼度（`HIGH` / `MEDIUM` / `LOW`） |
| `sell_price` / `suggested_unit_price` / `reference_unit_price` | `BIGINT` |  | ○/○/- | 店売り単価 / 推奨単価 / 約定履歴算出の参照単価 |
| `allowed_min_unit_price` / `allowed_max_unit_price` | `BIGINT` |  | ○ | 許容下限 / 上限単価 |
| `judgement` | `NVARCHAR(50)` |  | ○ | 判定結果 |
| `roll_quality_score` / `roll_quality_bucket` | `DECIMAL(8,4)` / `NVARCHAR(10)` |  |  | ランダムステータス品質スコア（`0〜100`） / 区分（`D`〜`S`） |
| `evaluated_at` / `created_at` | `DATETIME2(3)` |  | ○ | 評価日時 / 作成日時 |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_market_price_snapshot` | PK | `snapshot_id` |
| `FK_market_price_snapshot_listing` / `transaction` | FK | `dbo.market_listing(listing_id)` / `dbo.market_transaction(transaction_id)`（`NO ACTION`） |
| `CK_market_price_snapshot_sample_count` / `confidence` / `price` / `roll_score` | CHECK | 件数・信頼度・価格非負かつ `max >= min`・スコア `0〜100` |
| `IX_market_price_snapshot_listing` / `item_evaluated` / `signature_evaluated` | INDEX | `listing_id` / `item_category, item_id, evaluated_at` / `valuation_signature, evaluated_at` |
