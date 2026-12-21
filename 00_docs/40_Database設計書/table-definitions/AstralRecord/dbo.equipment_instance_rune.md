# dbo.equipment_instance_rune テーブル定義

装備個体に装着されたルーン（`item_id` と装着スロット番号）を管理するテーブル。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | 説明 |
|:--|:--|:--:|:--:|:--|
| `rune_id` | `UNIQUEIDENTIFIER` | ○ | ○ | ルーン装着レコード ID（ルーン itemId・個体 ID ではない） |
| `equipment_instance_id` | `UNIQUEIDENTIFIER` |  | ○ | 対象装備個体 ID（FK → `dbo.equipment_instance`） |
| `slot_index` | `INT` |  | ○ | ルーンスロット番号 |
| `item_id` | `NVARCHAR(100)` |  | ○ | 装着したルーン itemId |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ | 作成者・更新者 UUID |

## 制約

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_equipment_instance_rune` | PK | `rune_id` |
| `FK_equipment_instance_rune_equipment_instance` | FK | `equipment_instance_id -> dbo.equipment_instance(equipment_instance_id)`（`ON DELETE CASCADE`） |
| `UQ_equipment_instance_rune_slot_index` | UNIQUE | `equipment_instance_id, slot_index` |
