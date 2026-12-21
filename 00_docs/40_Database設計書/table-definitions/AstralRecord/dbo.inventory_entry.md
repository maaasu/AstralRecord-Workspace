# dbo.inventory_entry テーブル定義

各インベントリ（`dbo.inventory`）の中身を保持するテーブル。スタック型アイテムと個体生成型アイテム（装備・ペット等）を 1 テーブルで扱う。プロファイル分離（`GAME` / `ADMIN`）およびインベントリ種別は親 `dbo.inventory` で管理する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `inventory_entry_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | インベントリエントリ ID |
| `inventory_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 所属インベントリ ID（FK → `dbo.inventory`） |
| `slot_index` | `INT` |  |  |  | スロット番号（スロットレスは `NULL`） |
| `item_category` | `NVARCHAR(30)` |  | ○ |  | カテゴリ（`CONSUMABLE`, `MATERIAL`, `CURRENCY`, `EQUIPMENT`, `RUNE`, `PET`, `pet_egg` 等） |
| `item_id` | `NVARCHAR(100)` |  |  |  | アイテム ID（個体型にも API が正本 item ID を補完、既存個体行の `NULL` 許容） |
| `instance_type` | `NVARCHAR(30)` |  |  |  | 個体種別（`EQUIPMENT`, `PET`, `PET_EGG` 等） |
| `instance_id` | `UNIQUEIDENTIFIER` |  |  |  | 個体テーブル側の ID |
| `quantity` | `BIGINT` |  | ○ | `1` | 所持数（スタック型は `>= 1`、個体型は常に `1`） |
| `metadata_json` | `NVARCHAR(MAX)` |  |  |  | 拡張メタデータ（`STORAGE` の `acquiredAt` 等。卵の遺伝情報は格納しない） |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |
| `deleted_at` | `DATETIME2(3)` |  |  |  | 論理削除確定時刻（UTC、未削除または旧データ不明時は `NULL`） |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_inventory_entry` | PK | `inventory_entry_id` |
| `FK_inventory_entry_inventory` | FK | `inventory_id -> dbo.inventory(inventory_id)`（`NO ACTION`） |
| `CK_inventory_entry_slot_index` / `quantity` | CHECK | `slot_index IS NULL OR slot_index >= 0`、`quantity >= 1` |
| `CK_inventory_entry_payload` | CHECK | スタック型（`item_id` 非 NULL・`instance_*` NULL）または個体型（`instance_type`・`instance_id` とも非 NULL） |
| `CK_inventory_entry_pet_quantity` | CHECK | `instance_type NOT IN ('PET', 'PET_EGG') OR quantity = 1` |
| `UX_inventory_entry_inventory_slot` | UNIQUE FILTERED | `inventory_id, slot_index`（`WHERE slot_index IS NOT NULL AND is_deleted = 0`） |
| `UX_inventory_entry_inventory_item` | UNIQUE FILTERED | `inventory_id, item_id`（`WHERE slot_index IS NULL AND item_id IS NOT NULL AND instance_type IS NULL AND instance_id IS NULL AND is_deleted = 0`） |
| `UX_inventory_entry_pet_instance` | UNIQUE FILTERED | `instance_id`（`WHERE is_deleted = 0 AND instance_type IN ('PET', 'PET_EGG')`） |
| `IX_inventory_entry_active_inventory` | FILTERED INDEX | `inventory_id, inventory_entry_id INCLUDE (updated_at)`（`WHERE is_deleted = 0`） |
| `IX_inventory_entry_inventory_id` / `instance` / `is_deleted` | INDEX | `inventory_id` / `instance_type, instance_id` / `is_deleted` |
| `IX_inventory_entry_deleted_at` | FILTERED INDEX | `deleted_at, inventory_entry_id`（`WHERE is_deleted = 1 AND deleted_at IS NOT NULL`） |

## 用途とスロット規則

- **`BAG`**: 通常アイテム・未装着装備を格納。ルーンは通常アイテム（`item_id` + `quantity`）、装備は `EQUIPMENT` 個体、ペット／卵は `PET` / `PET_EGG`（`pet_instance.instance_id` を API で照合、詳細は [PetController.cs](../../../../20_api/AstralRecordApi/AstralRecordApi/Controllers/PetController.cs)）。
- **`STORAGE`**: `slot_index` は収納順連番、`metadata_json.acquiredAt` を獲得順ソートに使用。
- **`EQUIP_SLOT`**: `slot_index` 1=メインハンド、2=頭、3=胴、4=脚、5=足、6=スキルブック、7=ペット（`instance_type = 'PET'`）。
- **`ACCESSORY_SLOT`**: `slot_index` 1=オフハンド、2=アミュレット、3〜4=タリスマン、5〜7=チャーム、8=コア、9〜10=レリック。
- **`HOTBAR`**: `slot_index` 1〜9 をホットバー 0〜8 に対応させて保存。
