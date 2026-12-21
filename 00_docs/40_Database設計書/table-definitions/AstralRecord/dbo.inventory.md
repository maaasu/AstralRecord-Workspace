# dbo.inventory テーブル定義

アカウントごと・用途ごと・プロファイルごとのインベントリ本体を保持するテーブル。中身は `dbo.inventory_entry` で管理する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `inventory_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | インベントリ ID |
| `account_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 所有アカウント UUID（FK → `dbo.account.uuid`） |
| `inventory_type` | `NVARCHAR(30)` |  | ○ |  | 種別コード（`BAG`, `CURRENCY`, `STORAGE`, `EQUIP_SLOT`, `ACCESSORY_SLOT`, `HOTBAR` 等） |
| `inventory_profile` | `NVARCHAR(20)` |  | ○ | `GAME` | プロファイル（`GAME` / `ADMIN`） |
| `slot_capacity` | `INT` |  |  |  | スロット上限（未指定時は `NULL`） |
| `is_enabled` | `BIT` |  | ○ | `1` | 利用可否 |
| `metadata_json` | `NVARCHAR(MAX)` |  |  |  | 拡張メタデータ |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_inventory` | PK | `inventory_id` |
| `FK_inventory_account` | FK | `account_id -> dbo.account(uuid)`（`NO ACTION`） |
| `UQ_inventory_account_type_profile` | UNIQUE | `account_id, inventory_type, inventory_profile` |
| `CK_inventory_profile` | CHECK | `inventory_profile IN ('GAME', 'ADMIN')` |
| `CK_inventory_slot_capacity` | CHECK | `slot_capacity IS NULL OR slot_capacity >= 0` |
| `IX_inventory_account_id` / `inventory_type` / `inventory_profile` / `is_deleted` | INDEX | 各列 |
