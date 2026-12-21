# dbo.account_mob_record テーブル定義

アカウント単位で Mob 討伐記録を保持するテーブル。冒険記録 GUI（魔物録・厄災録）や図鑑では `defeat_count` と `last_defeated_at` を使用する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `account_mob_record_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | 討伐記録 ID |
| `account_id` | `UNIQUEIDENTIFIER` |  | ○ |  | アカウント ID（FK → `dbo.account.uuid`） |
| `mob_id` | `NVARCHAR(100)` |  | ○ |  | Mob マスタ ID |
| `mob_category` | `NVARCHAR(20)` |  | ○ |  | `ENEMY` / `BOSS` |
| `defeat_count` | `BIGINT` |  | ○ | `1` | 討伐数（`>= 1`） |
| `first_defeated_at` / `last_defeated_at` | `DATETIME2(3)` |  | ○ |  | 初回・最新討伐日時 |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_account_mob_record` | PK | `account_mob_record_id` |
| `FK_account_mob_record_account` | FK | `account_id -> dbo.account(uuid)`（`ON DELETE CASCADE`） |
| `UX_account_mob_record_account_mob` | UNIQUE | `account_id, mob_id` |
| `CK_account_mob_record_category` | CHECK | `mob_category IN ('ENEMY', 'BOSS')` |
| `CK_account_mob_record_defeat_count` | CHECK | `defeat_count >= 1` |
| `IX_account_mob_record_account_category_last_defeated` | INDEX | `account_id, mob_category, last_defeated_at DESC` |
| `IX_account_mob_record_is_deleted` | INDEX | `is_deleted` |

## 運用メモ

- ゲームサーバーの討伐イベントは account・Mob 単位で集約し、player-state snapshot の `adventureRecords.mobDefeatDeltas` で冪等加算する。
- 初期読込は Adventure Record API の GET を使用する。
