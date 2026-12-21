# dbo.account_benefit_operation テーブル定義

VIP / 優先券アイテム消費（`ITEM`）、予約消費（`PRIORITY`）、ログイン付与（`LOGIN`）の冪等台帳。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | 説明 |
|:--|:--|:--:|:--:|:--|
| `operation_id` | `UNIQUEIDENTIFIER` | ○ | ○ | 操作 ID |
| `account_id` | `UNIQUEIDENTIFIER` |  | ○ | `dbo.account.uuid`（FK、アカウント削除後も保持） |
| `kind` | `NVARCHAR(16)` |  | ○ | 操作種別（`ITEM` / `PRIORITY` / `LOGIN`） |
| `request_hash` | `NVARCHAR(64)` |  | ○ | アカウント・操作種別・アイテム entry・読込時 timestamp の SHA-256（同一 ID 別要求は HTTP 409） |
| `status` | `NVARCHAR(16)` |  | ○ | 処理結果ステータス |
| `reason` | `NVARCHAR(100)` |  |  | 拒否理由等 |
| `inventory_entry_id` | `UNIQUEIDENTIFIER` |  |  | 対象アイテム entry ID |
| `awarded_priority_uses` | `INT` |  | ○ | 付与した優先予約回数 |
| `refunded` | `BIT` |  | ○ | 予約取消による返還済みフラグ |
| `created_at_utc` | `DATETIME2(3)` |  | ○ | 作成日時（UTC） |

## 運用規則

- アカウント更新ロック → 台帳 → 親 inventory → entry の順でロックし、残高/期間・アイテム減算・台帳を同一 `SERIALIZABLE` トランザクションで保存する。拒否結果も記録し、再送で残高を二重消費しない（再送応答の benefits / inventorySnapshot は現在の正本を返す）。
- 予約取消は元の `operation_id` の `refunded` を一度だけ立てて 1 回戻す。消費より先に取消が到着した場合は `REJECTED` の取消記録を作成して後着消費を抑止する（他種別操作の取消不可）。
- アカウント削除・複製時に台帳を削除・コピーしない。
