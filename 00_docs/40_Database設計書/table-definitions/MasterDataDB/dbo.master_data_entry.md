# dbo.master_data_entry テーブル定義

`40_filebase` の YAML / JSON マスタ 1 ファイルを API 配信用の 1 レコードとして保持するテーブル。DDL の正本は [init.sql](init.sql)。

## テーブル情報

| 項目 | 値 |
|:--|:--|
| データベース名 | `MasterDataDB` |
| 完全修飾名 | `dbo.master_data_entry` |
| 主キー | `entry_id` |
| 外部キー参照先 | `dbo.master_data_source.source_id` |

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `entry_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | マスタレコード ID |
| `source_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 所属 source（FK → `dbo.master_data_source.source_id`） |
| `master_type` | `NVARCHAR(80)` |  | ○ |  | API 検索用のマスタ種別（例: `item`, `loot.pool`, `recipe`） |
| `master_id` | `NVARCHAR(120)` |  | ○ |  | マスタの `id` |
| `category` | `NVARCHAR(60)` |  |  |  | item / recipe などのカテゴリ検索用 |
| `type` | `NVARCHAR(60)` |  |  |  | マスタの `type` 検索用 |
| `schema_version` | `INT` |  | ○ |  | マスタの `schemaVersion` |
| `display_name` | `NVARCHAR(200)` |  |  |  | マスタの `name`（一覧表示補助） |
| `source_file_path` | `NVARCHAR(500)` |  | ○ |  | `40_filebase` ルートからの相対ファイルパス |
| `source_file_hash` | `CHAR(64)` |  | ○ |  | 正規化前ファイル内容の SHA-256 |
| `payload_json` | `NVARCHAR(MAX)` |  | ○ |  | 正規化済み JSON ペイロード |
| `payload_version` | `BIGINT` |  | ○ | `1` | 同一 `master_type` + `master_id` の更新世代 |
| `effective_from` | `DATETIME2(3)` |  | ○ | `SYSUTCDATETIME()` | 参照可能になった日時 |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID（Seeder は system UUID） |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_master_data_entry` | PK | `entry_id` |
| `FK_master_data_entry_source` | FK | `source_id -> dbo.master_data_source(source_id)` |
| `CK_master_data_entry_schema_version` | CHECK | `schema_version >= 1` |
| `CK_master_data_entry_payload_json` | CHECK | `ISJSON(payload_json) = 1` |
| `CK_master_data_entry_payload_version` | CHECK | `payload_version >= 1` |
| `UX_master_data_entry_type_id_active` | UNIQUE FILTERED | `master_type, master_id`（`WHERE is_deleted = 0`） |
| `UX_master_data_entry_source_file_active` | UNIQUE FILTERED | `source_file_path`（`WHERE is_deleted = 0`） |
| `IX_master_data_entry_source` | INDEX | `source_id, is_deleted` |
| `IX_master_data_entry_category` | INDEX | `master_type, category, is_deleted` |
| `IX_master_data_entry_type` | INDEX | `master_type, type, is_deleted` |
| `IX_master_data_entry_hash` | INDEX | `source_file_hash` |

## 設計備考

- `rebuild` でも entry は物理削除せず論理削除（tombstone）として保持する。特に削除済みシジルは、装着済み個体の補償メール受領時に解決するため `payload_json` を維持する。
- 参照整合性は `dbo.master_data_reference` で検証し、`payload_json` 内に DB 外部キーは埋め込まない。API 側の取得・キャッシュ実装は [AstralRecord API](../../../../20_api/AstralRecordApi/README.md) を参照。
