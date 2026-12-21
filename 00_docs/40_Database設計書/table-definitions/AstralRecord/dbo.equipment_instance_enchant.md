# dbo.equipment_instance_enchant テーブル定義

装備個体に付与されたエンチャント情報（共通エンチャントマスタから抽選・確定したステータス値）を管理するテーブル。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `enchant_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | エンチャントレコード ID |
| `equipment_instance_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 対象装備個体 ID（FK → `dbo.equipment_instance`） |
| `slot_index` | `INT` |  | ○ |  | スロット番号（0 始まり、削除後も番号を詰めない） |
| `enchant_master_id` | `NVARCHAR(100)` |  | ○ |  | 付与元の共通エンチャントマスタ ID |
| `effect_id` | `NVARCHAR(100)` |  | ○ |  | 候補を一意に表す効果 ID |
| `status` | `NVARCHAR(50)` |  | ○ |  | 付与ステータス（`StatusType`） |
| `type` | `NVARCHAR(20)` |  | ○ |  | 補正方式（`FLAT` / `SCALAR`） |
| `value` | `DECIMAL(18, 4)` |  | ○ |  | 確定した付与値 |
| `is_locked` | `BIT` |  | ○ | `0` | 固定済み（再抽選・削除・上書き候補から除外、枠と `effect_id` は占有） |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_equipment_instance_enchant` | PK | `enchant_id` |
| `FK_equipment_instance_enchant_equipment_instance` | FK | `equipment_instance_id -> dbo.equipment_instance(equipment_instance_id)`（`ON DELETE CASCADE`） |
| `UQ_equipment_instance_enchant_slot_index` | UNIQUE | `equipment_instance_id, slot_index` |
| `UQ_equipment_instance_enchant_effect_id` | UNIQUE | `equipment_instance_id, effect_id` |
| `IX_equipment_instance_enchant_equipment_instance_id` | INDEX | `equipment_instance_id` |

## 互換行の扱い

- 移行済みの `enchant_master_id = 'legacy'` / `effect_id = 'legacy_{enchant_id}'` 行については、ランタイムの候補判定時に `status` / `type` 一致かつ `value` が候補定義の範囲内であれば意味的重複として除外する。新規付与分は `effect_id` で重複制御する。
