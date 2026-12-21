# dbo.equipment_instance_stat_roll テーブル定義

装備生成時に決定されたステータス下限・上限候補（`equipment.stats[].value.min / max`）を個体単位で保持するテーブル。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `stat_roll_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | ステータス乱数レコード ID |
| `equipment_instance_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 対象装備個体 ID（FK → `dbo.equipment_instance`） |
| `status` | `NVARCHAR(50)` |  | ○ |  | 対象ステータス |
| `random_min` / `random_max` | `NVARCHAR(20)` |  | ○ |  | マスタ由来の乱数最小値・最大値 |
| `sort_order` | `INT` |  | ○ | `0` | 同一装備内の順序 |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_equipment_instance_stat_roll` | PK | `stat_roll_id` |
| `FK_equipment_instance_stat_roll_equipment_instance` | FK | `equipment_instance_id -> dbo.equipment_instance(equipment_instance_id)`（`ON DELETE CASCADE`） |
| `UQ_equipment_instance_stat_roll_instance_status` | UNIQUE | `equipment_instance_id, status, sort_order` |
| `IX_equipment_instance_stat_roll_equipment_instance_id` | INDEX | `equipment_instance_id` |
