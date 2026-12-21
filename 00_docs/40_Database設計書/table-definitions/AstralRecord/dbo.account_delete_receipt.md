# dbo.account_delete_receipt テーブル定義

アカウント削除の commit 結果不明時に、初回削除で確定した応答を再送するための冪等応答台帳。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | 説明 |
|:--|:--|:--:|:--:|:--|
| `deleted_account_id` | `UNIQUEIDENTIFIER` | ○ | ○ | 削除対象アカウント UUID |
| `user_id` | `UNIQUEIDENTIFIER` |  | ○ | アカウント所有ユーザー UUID |
| `deleted_slot_index` | `INT` |  | ○ | 削除対象のスロット番号 |
| `selected_account_id` | `UNIQUEIDENTIFIER` |  | ○ | 削除後に選択されたアカウント UUID |
| `created_replacement` | `BIT` |  | ○ | 同一スロットの代替アカウントを作成したか |
| `deleted_by` | `UNIQUEIDENTIFIER` |  | ○ | 削除実行主体 UUID |
| `completed_at` | `DATETIME2(3)` |  | ○ | 削除処理の確定日時 |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_account_delete_receipt` | PK | `deleted_account_id` |
| `FK_account_delete_receipt_deleted_account` | FK | `deleted_account_id -> dbo.account(uuid)`（`NO ACTION`） |
| `FK_account_delete_receipt_user` | FK | `user_id -> dbo.user(uuid)`（`NO ACTION`） |
| `FK_account_delete_receipt_selected_account` | FK | `selected_account_id -> dbo.account(uuid)`（`NO ACTION`） |
| `IX_account_delete_receipt_user_completed` | INDEX | `user_id, completed_at` |

## 運用規則

- `dbo.account` の削除・従属データ削除・選択先更新と同一トランザクションで 1 行を登録する。
- 同じ削除対象 UUID と `deleted_by` の再送は本台帳の値をそのまま返し、後続のアカウント切替に影響されない。台帳のない旧論理削除行は API が互換再構築へフォールバックする。
