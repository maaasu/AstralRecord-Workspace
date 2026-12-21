# dbo.equipment_loadout_slot テーブル定義

装備プリセット内の各スロットへ割り当てた装備個体を保持するテーブル。装備性能・強化状態は `dbo.equipment_instance` 系で管理する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `equipment_loadout_slot_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | 装備プリセットスロット ID |
| `equipment_loadout_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 装備プリセット ID（FK → `dbo.equipment_loadout`） |
| `slot_type` | `NVARCHAR(30)` |  | ○ |  | 部位種別（例: `WEAPON`, `HEAD`, `CHEST`, `SKILLBOOK`, `ACCESSORY`） |
| `slot_index` | `INT` |  | ○ | `0` | `SKILLBOOK` は `0`。`ACCESSORY` は 0=オフハンド、1=アミュレット、2〜3=タリスマン、4〜6=チャーム、7=コア、8〜9=レリック |
| `equipment_instance_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 装備個体 ID（FK → `dbo.equipment_instance`） |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |
| `deleted_at` | `DATETIME2(3)` |  |  |  | 論理削除確定時刻（UTC、未削除または旧データ不明時は `NULL`） |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_equipment_loadout_slot` | PK | `equipment_loadout_slot_id` |
| `FK_equipment_loadout_slot_loadout` | FK | `equipment_loadout_id -> dbo.equipment_loadout(equipment_loadout_id)`（`ON DELETE CASCADE`） |
| `FK_equipment_loadout_slot_equipment_instance` | FK | `equipment_instance_id -> dbo.equipment_instance(equipment_instance_id)`（`NO ACTION`） |
| `CK_equipment_loadout_slot_index` | CHECK | `slot_index >= 0` |
| `UX_equipment_loadout_slot_position` | UNIQUE FILTERED | `equipment_loadout_id, slot_type, slot_index`（`WHERE is_deleted = 0`） |
| `UX_equipment_loadout_slot_equipment` | UNIQUE FILTERED | `equipment_loadout_id, equipment_instance_id`（`WHERE is_deleted = 0`） |
| `IX_equipment_loadout_slot_loadout_id` / `equipment_instance_id` / `is_deleted` | INDEX | 各列 |
| `IX_equipment_loadout_slot_deleted_at` | FILTERED INDEX | `deleted_at, equipment_loadout_slot_id`（`WHERE is_deleted = 1 AND deleted_at IS NOT NULL`） |

- 同一 `equipment_instance_id` は複数プリセットへ共有登録できるが、同一プリセット内では重複登録できない。
