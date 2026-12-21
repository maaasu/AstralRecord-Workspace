# dbo.master_data_reference テーブル定義

マスタデータ間の `ref:` 参照を保持し、未解決参照の検出や影響調査に使うテーブル。DDL の正本は [init.sql](init.sql)。

## テーブル情報

| 項目 | 値 |
|:--|:--|
| データベース名 | `MasterDataDB` |
| 完全修飾名 | `dbo.master_data_reference` |
| 主キー | `reference_id` |
| 外部キー参照先 | `dbo.master_data_entry.entry_id`（`ON DELETE CASCADE`） |

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `reference_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | 参照レコード ID |
| `from_entry_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 参照元マスタ（FK → `dbo.master_data_entry.entry_id`） |
| `from_master_type` | `NVARCHAR(80)` |  | ○ |  | 参照元種別の冗長保持 |
| `from_master_id` | `NVARCHAR(120)` |  | ○ |  | 参照元 ID の冗長保持 |
| `reference_type` | `NVARCHAR(80)` |  | ○ |  | 参照先種別（例: `item`, `loot.table`, `buff`） |
| `reference_id_value` | `NVARCHAR(120)` |  | ○ |  | 参照先 ID |
| `reference_path` | `NVARCHAR(300)` |  |  |  | 参照が出現した JSON パス |
| `is_required` | `BIT` |  | ○ | `1` | 未解決時に Seeder を失敗させるか |
| `sort_order` | `INT` |  | ○ | `0` | 同一マスタ内の参照順 |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## インデックス定義

| インデックス名 | カラム | 種別 | 用途 |
|:--|:--|:--|:--|
| `PK_master_data_reference` | `reference_id` | CLUSTERED | 主キー検索 |
| `IX_master_data_reference_from_entry` | `from_entry_id, is_deleted` | NONCLUSTERED | 参照元からの取得 |
| `IX_master_data_reference_target` | `reference_type, reference_id_value, is_deleted` | NONCLUSTERED | 参照先の逆引き・未解決検証 |

## 検証方針

- `is_required = 1` の参照先が有効な `dbo.master_data_entry` に存在しない場合、Seeder は失敗扱いとする。
- `is_required = 0` の未解決参照は警告として扱う。参照元ファイル更新時は該当 entry の参照を入れ替える。
