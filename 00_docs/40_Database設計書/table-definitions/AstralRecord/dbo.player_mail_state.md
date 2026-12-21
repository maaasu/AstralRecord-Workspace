# dbo.player_mail_state テーブル定義

アカウント単位のメール既読・削除状態を保持するテーブル。メール本文・題名・アイコン・報酬・公開期間は `40_filebase` の `mail` マスタで管理する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `player_mail_state_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | メール状態レコード UUID |
| `account_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 対象アカウント UUID（FK → `dbo.account.uuid`） |
| `mail_id` | `NVARCHAR(100)` |  | ○ |  | `40_filebase` の `mail.id` |
| `is_read` / `read_at` | `BIT` / `DATETIME2(3)` |  | ○ / - | `0` | 既読フラグ / 既読日時 |
| `version` | `INT` |  | ○ | `1` | 楽観ロック版（`>= 1`） |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` / `deleted_at` | `BIT` / `DATETIME2(3)` |  | ○ / - | `0` | アカウント単位の一覧非表示フラグ / 削除日時 |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_player_mail_state` | PK | `player_mail_state_id` |
| `FK_player_mail_state_account` | FK | `account_id -> dbo.account(uuid)`（`NO ACTION`） |
| `CK_player_mail_state_mail_id_not_blank` / `version` | CHECK | `mail_id` 非空白、`version >= 1` |
| `UX_player_mail_state_account_mail` | UNIQUE | `account_id, mail_id` |
| `IX_player_mail_state_account_id` / `mail_id` / `is_deleted` | INDEX | 各列 |
