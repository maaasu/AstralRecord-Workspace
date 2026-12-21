# dbo.master_data_source テーブル定義

`40_filebase/config.yml` に定義されたマスタデータ種別（source）を保持するテーブル。DDL の正本は [init.sql](init.sql)。

## テーブル情報

| 項目 | 値 |
|:--|:--|
| データベース名 | `MasterDataDB` |
| 完全修飾名 | `dbo.master_data_source` |
| 主キー | `source_id` |
| 外部キー参照先 | なし |

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `source_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | source レコード ID |
| `source_key` | `NVARCHAR(80)` |  | ○ |  | 論理 source 名（例: `item`, `loot.pool`, `loot.table`, `set_effect`） |
| `source_path` | `NVARCHAR(400)` |  | ○ |  | `40_filebase` ルートからの相対パス |
| `source_kind` | `NVARCHAR(30)` |  | ○ |  | `FEATURE` / `SHARED` / `META` / `SYSTEM` |
| `schema_version` | `INT` |  |  |  | source 既定のスキーマバージョン |
| `is_enabled` | `BIT` |  | ○ | `1` | Seeder / API の参照対象に含めるか |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID（Seeder は system UUID） |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_master_data_source` | PK | `source_id` |
| `UQ_master_data_source_key` | UNIQUE | `source_key` |
| `CK_master_data_source_kind` | CHECK | `source_kind IN ('FEATURE', 'SHARED', 'META', 'SYSTEM')` |
| `CK_master_data_source_schema_version` | CHECK | `schema_version IS NULL OR schema_version >= 1` |
| `IX_master_data_source_is_enabled` | INDEX | `is_enabled, is_deleted` |

## 設計備考

- `40_filebase/config.yml` の `database` 配列を SQL 上で管理し、`is_enabled = 0` で対象外制御する。実装は [MasterDataSeeder.cs](../../../../20_api/AstralRecordApi/AstralRecordApi/Services/MasterDataSeeder.cs) を参照。
