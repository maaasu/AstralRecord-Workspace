# dbo.equipment_loadout テーブル定義

アカウントごとの装備プリセット本体を保持するテーブル。各スロットへの装備個体割当は `dbo.equipment_loadout_slot` で管理する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `equipment_loadout_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | 装備プリセット ID |
| `account_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 所有アカウント UUID（FK → `dbo.account.uuid`） |
| `loadout_profile` | `NVARCHAR(20)` |  | ○ | `GAME` | プロファイル（`GAME` / `ADMIN`） |
| `loadout_name` | `NVARCHAR(100)` |  | ○ |  | プリセット名 |
| `sort_order` | `INT` |  | ○ | `0` | 表示順 |
| `is_active` | `BIT` |  | ○ | `0` | 現在有効なプリセットか（プロファイルごとに 1 件） |
| `metadata_json` | `NVARCHAR(MAX)` |  |  |  | 拡張メタデータ |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_equipment_loadout` | PK | `equipment_loadout_id` |
| `FK_equipment_loadout_account` | FK | `account_id -> dbo.account(uuid)`（`NO ACTION`） |
| `CK_equipment_loadout_profile` | CHECK | `loadout_profile IN ('GAME', 'ADMIN')` |
| `IX_equipment_loadout_account_profile` / `is_deleted` | INDEX | `account_id, loadout_profile` / `is_deleted` |
| `UX_equipment_loadout_active` | UNIQUE FILTERED | `account_id, loadout_profile`（`WHERE is_active = 1 AND is_deleted = 0`） |
| `UX_equipment_loadout_name` | UNIQUE FILTERED | `account_id, loadout_profile, loadout_name`（`WHERE is_deleted = 0`） |
