# dbo.equipment_instance テーブル定義

装備の生成済みインスタンス（個体）を管理するテーブル。マスタ定義は複製せず、`item_id` を参照キーとして個体の動的状態のみを保持する。DDL の正本は [init.sql](init.sql)。

## テーブル情報

| 項目 | 値 |
|:--|:--|
| データベース名 / 完全修飾名 | `AstralRecord` / `dbo.equipment_instance` |
| 主キー / 外部キー参照先 | `equipment_instance_id` / `dbo.account.uuid` |

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `equipment_instance_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | 装備個体 ID |
| `account_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 所有アカウント UUID（FK → `dbo.account.uuid`） |
| `item_id` | `NVARCHAR(100)` |  | ○ |  | 装備マスタ ID |
| `enhance_level` | `INT` |  | ○ | `0` | 現在の強化レベル |
| `rune_max_slots` | `INT` |  | ○ | `0` | 個体に生成されたルーン最大スロット数 |
| `transcendence_rank` | `INT` |  | ○ | `0` | 現在の状態変化ランク |
| `transcendence_name` | `NVARCHAR(100)` |  |  |  | 状態変化で上書きされた名称 |
| `transcendence_enhance_max_level` | `INT` |  |  |  | 状態変化で上書きされた強化最大レベル |
| `transcendence_enchant_max_slots` | `INT` |  |  |  | 状態変化で上書きされたエンチャント最大スロット数 |
| `durability_max` / `durability_value` | `INT` |  |  |  | 耐久上限 / 現在耐久値（ペアで保持） |
| `is_protected` | `BIT` |  | ○ | `0` | 保護状態（`1` の個体はマーケット出品・トレード拒否） |
| `nexus_origins_json` | `NVARCHAR(100)` |  |  |  | ネクサスの聖典の起源 ID 配列 JSON（通常装備は `NULL`） |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |
| `deleted_at` | `DATETIME2(3)` |  |  |  | 論理削除確定時刻（UTC、未削除または旧データ不明時は `NULL`） |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_equipment_instance` | PK | `equipment_instance_id` |
| `FK_equipment_instance_account` | FK | `account_id -> dbo.account(uuid)`（`NO ACTION`） |
| `CK_equipment_instance_nexus_origins` | CHECK | `nexus_origins_json IS NULL OR ISJSON(nexus_origins_json) = 1` |
| `CK_equipment_instance_enhance_level` / `rune_max_slots` / `transcendence_rank` | CHECK | いずれも `>= 0` |
| `CK_equipment_instance_transcendence_enhance_max_level` / `enchant_max_slots` | CHECK | `NULL` または `>= 0` |
| `CK_equipment_instance_durability_pair` / `durability_range` | CHECK | 両列とも `NULL` または両方非 `NULL`、上限 `> 0` かつ現在値 `0〜上限` |
| `IX_equipment_instance_account_id` / `item_id` / `is_deleted` | INDEX | `account_id` / `item_id` / `is_deleted` |
| `IX_equipment_instance_deleted_at` | FILTERED INDEX | `deleted_at, equipment_instance_id`（`WHERE is_deleted = 1 AND deleted_at IS NOT NULL`） |
