# dbo.market_account_state テーブル定義

マーケット利用状態と出品枠 Tier をアカウント単位で保持するテーブル。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `account_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | アカウント UUID（FK → `dbo.account.uuid`） |
| `completed_trade_count` | `INT` |  | ○ | `0` | Tier 算出対象の累計成立取引数 |
| `tier` | `NVARCHAR(10)` |  | ○ | `T0` | `T0` / `T1` / `T2` / `T3` / `T4` |
| `max_active_listing_count` | `INT` |  | ○ | `3` | Tier 基本枠（API 応答 `maxListingSlotCount` はここへ拡張トークン有効枠を加算） |
| `suspended_until` | `DATETIME2(3)` |  |  |  | マーケット利用停止期限 |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_market_account_state` | PK | `account_id` |
| `FK_market_account_state_account` | FK | `account_id -> dbo.account(uuid)`（`NO ACTION`） |
| `CK_market_account_state_trade_count` / `limit` | CHECK | `completed_trade_count >= 0`、`max_active_listing_count >= 0` |
| `CK_market_account_state_tier` | CHECK | `tier IN ('T0', 'T1', 'T2', 'T3', 'T4')` |
| `IX_market_account_state_tier` / `is_deleted` | INDEX | `tier` / `is_deleted` |

## 出品枠集計

- 物理列 `max_active_listing_count` は Tier 基本枠を表し、新規出品時は `GAME` / `CURRENCY` インベントリのマーケット拡張トークン有効枠を加算した実効上限でゲームサーバー・Web 共通に判定する。
- `market_listing` の `ACTIVE` / `SUSPENDED` / 売上未受取の `SOLD` を使用済み枠として集計し、売上受取済み・取り下げ済み出品は論理削除されて枠を解放する。
