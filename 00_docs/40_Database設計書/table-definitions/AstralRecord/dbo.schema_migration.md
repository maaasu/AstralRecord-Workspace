# dbo.schema_migration テーブル定義

migration runner が適用済み SQL の識別子と内容ハッシュを保持する履歴台帳。適用済み SQL の再実行を防ぎ、同一 `migration_id` の内容改変を検知した場合は配置を停止する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `migration_id` | `NVARCHAR(128)` | ○ | ○ |  | migration の不変識別子 |
| `file_name` | `NVARCHAR(260)` |  | ○ |  | 適用した SQL ファイル名 |
| `script_sha256` | `CHAR(64)` |  | ○ |  | UTF-8 SQL 本文の SHA-256（16 進 64 桁） |
| `applied_at` | `DATETIME2(3)` |  | ○ | `SYSUTCDATETIME()` | 適用確定日時（UTC） |

## 制約・運用規則

- `PK_schema_migration (migration_id)`、`CK_schema_migration_script_sha256`（64 桁 16 進文字）。
- 同一 `migration_id` の SQL 本文は変更せず、追加変更時は新しい `migration_id` を発行する。
- `60_tool/db/migrate-game/` 等の runner が初回実行時に冪等作成する（新規 DB 向けには `init.sql` にも含む）。
