# dbo.master_data_seed_run テーブル定義

MasterDataDB の投入実行履歴を保持する監査テーブル。DDL の正本は [init.sql](init.sql)。

## テーブル情報

| 項目 | 値 |
|:--|:--|
| データベース名 | `MasterDataDB` |
| 完全修飾名 | `dbo.master_data_seed_run` |
| 主キー | `seed_run_id` |
| 外部キー参照先 | なし |

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `seed_run_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | Seeder 実行 ID |
| `trigger_type` | `NVARCHAR(30)` |  | ○ |  | `STARTUP` / `SEEDER_API` / `MANUAL` |
| `status` | `NVARCHAR(30)` |  | ○ |  | `RUNNING` / `SUCCEEDED` / `FAILED` |
| `source_root_path` | `NVARCHAR(500)` |  | ○ |  | 投入元 `40_filebase` ルート |
| `started_at` | `DATETIME2(3)` |  | ○ |  | 開始日時 |
| `finished_at` | `DATETIME2(3)` |  |  |  | 終了日時 |
| `file_count` | `INT` |  | ○ | `0` | 走査したファイル数 |
| `upserted_count` | `INT` |  | ○ | `0` | INSERT / UPDATE 件数 |
| `deleted_count` | `INT` |  | ○ | `0` | 論理削除件数 |
| `skipped_count` | `INT` |  | ○ | `0` | ハッシュ一致などで更新不要だった件数 |
| `error_message` | `NVARCHAR(MAX)` |  |  |  | 失敗理由 |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_master_data_seed_run` | PK | `seed_run_id` |
| `CK_master_data_seed_run_trigger_type` | CHECK | `trigger_type IN ('STARTUP', 'SEEDER_API', 'MANUAL')` |
| `CK_master_data_seed_run_status` | CHECK | `status IN ('RUNNING', 'SUCCEEDED', 'FAILED')` |
| `CK_master_data_seed_run_counts` | CHECK | 各 count 系カラム `>= 0` |
| `IX_master_data_seed_run_started_at` | INDEX | `started_at DESC` |
| `IX_master_data_seed_run_status` | INDEX | `status, started_at DESC` |

## 運用方針

- 開始直後に `RUNNING` を登録し、全 source の upsert と参照検証完了で `SUCCEEDED`、構文エラー・未解決必須参照・DB 書込失敗時は `FAILED` へ更新する。
