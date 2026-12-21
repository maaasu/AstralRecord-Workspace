# dbo.account_dungeon_record テーブル定義

アカウント単位でダンジョン踏破記録を保持するテーブル。カルトグラフのダンジョン外表示では本テーブルに記録のあるダンジョンのみを表示する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `account_dungeon_record_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | 踏破記録 ID |
| `account_id` | `UNIQUEIDENTIFIER` |  | ○ |  | アカウント ID（FK → `dbo.account.uuid`） |
| `dungeon_id` | `NVARCHAR(100)` |  | ○ |  | ダンジョンマスタ ID |
| `clear_count` | `BIGINT` |  | ○ | `1` | 踏破回数（`>= 1`） |
| `first_cleared_at` / `last_cleared_at` | `DATETIME2(3)` |  | ○ |  | 初回・最新踏破日時 |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_account_dungeon_record` | PK | `account_dungeon_record_id` |
| `FK_account_dungeon_record_account` | FK | `account_id -> dbo.account(uuid)`（`ON DELETE CASCADE`） |
| `UX_account_dungeon_record_account_dungeon` | UNIQUE | `account_id, dungeon_id` |
| `CK_account_dungeon_record_clear_count` | CHECK | `clear_count >= 1` |
| `IX_account_dungeon_record_account_last_cleared` | INDEX | `account_id, last_cleared_at DESC` |
| `IX_account_dungeon_record_is_deleted` | INDEX | `is_deleted` |

## 運用メモ

- ゲームサーバーの踏破イベントは account・Dungeon 単位で集約し、player-state snapshot の `adventureRecords.dungeonClearDeltas` で冪等加算する。
- 初期読込は Adventure Record API の GET を使用する。
