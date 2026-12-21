# dbo.account テーブル定義

プレイヤー（`dbo.user`）が複数所持できるゲーム内アカウント（キャラクター）管理テーブル。DDL の正本は [init.sql](init.sql)。

## テーブル情報

| 項目 | 値 |
|:--|:--|
| データベース名 / 完全修飾名 | `AstralRecord` / `dbo.account` |
| 主キー / 外部キー参照先 | `uuid` / `dbo.user.uuid` |

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `uuid` | `UNIQUEIDENTIFIER` | ○ | ○ |  | アカウント固有 UUID |
| `user_id` | `UNIQUEIDENTIFIER` |  | ○ |  | 所有プレイヤー UUID（FK → `dbo.user.uuid`） |
| `account_name` | `NVARCHAR(50)` |  | ○ |  | アカウント名（キャラクター名） |
| `slot_index` | `INT` |  | ○ |  | スロット番号（0 始まり） |
| `is_active` | `BIT` |  | ○ | `0` | 現在選択中フラグ（`1`: 選択中 / `0`: 未選択） |
| `mode` | `TINYINT` |  | ○ | `0` | 権限モード（`0`: プレイヤー / `2`: 管理者） |
| `menu_shortcuts_json` | `NVARCHAR(MAX)` |  | ○ | `["STATUS","NONE","INVENTORY_CURRENCY","EQUIPMENT_GUI"]` | 2×2 クラフトショートカット設定 JSON 配列 |
| `level` | `INT` |  | ○ | `1` | プレイヤーレベル（最小 `1`） |
| `total_experience` | `BIGINT` |  | ○ | `0` | 現在レベル進行の累計経験値（転生開始・終了時は基準値へ置換、負数不可） |
| `play_time_seconds` | `BIGINT` |  | ○ | `0` | 通常プレイ（PLAYER モード）累計秒数（player-state 差分を冪等加算、複製時は `0` 開始） |
| `selected_hotbar_slot` | `INT` |  | ○ | `0` | ホットバー選択スロット（`0`〜`8`、ADMIN / PLAYER 共通） |
| `view_yaw` | `REAL` |  | ○ | `0` | 視線 yaw（`-180` 以上 `180` 未満） |
| `view_pitch` | `REAL` |  | ○ | `0` | 視線 pitch（`-90`〜`90`） |
| `controls_version` | `INT` |  | ○ | `0` | 操作状態専用の期待版（snapshot 保存ごと `+1`、clone 時 `0`） |
| `highest_level` | `INT` |  | ○ | `1` | 過去最高レベル（PP 算出元、`>= level`） |
| `rebirth_original_level` | `INT` |  |  |  | 転生前レベル（転生中のみ `level < 値 <= highest_level`） |
| `rebirth_experience_remainder` | `SMALLINT` |  | ○ | `0` | EXP ポイント未変換端数（`0`〜`99`、転生外は `0`） |
| `class_id` | `NVARCHAR(100)` |  | ○ | `adventurer` | 現在クラス ID |
| `class_level` | `INT` |  | ○ | `1` | 現在クラスレベルの互換ミラー（正本は `dbo.account_class_progress`） |
| `class_experience` | `BIGINT` |  | ○ | `0` | 現在クラス累計経験値の互換ミラー（正本は `dbo.account_class_progress`） |
| `progress_version` | `INT` |  | ○ | `1` | 進行度・mode 専用の楽観ロック版（位置・ショートカット等とは非共有） |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |
| `account_name_normalized` | `AS CONVERT(NVARCHAR(50), LOWER(account_name))` |  | ○ |  | 大文字小文字無視の重複検査用永続計算列 |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_account` | PK | `uuid` |
| `FK_account_user` | FK | `user_id -> dbo.user(uuid)`（`NO ACTION`） |
| `CK_account_mode` | CHECK | `mode IN (0, 2)` |
| `CK_account_menu_shortcuts_json` | CHECK | `ISJSON(menu_shortcuts_json) = 1` |
| `CK_account_level` / `total_experience` / `play_time_seconds` | CHECK | `level >= 1`、`total_experience >= 0`、`play_time_seconds >= 0` |
| `CK_account_controls` | CHECK | `selected_hotbar_slot` 0〜8、`view_yaw` [-180, 180)、`view_pitch` [-90, 90]、`controls_version >= 0` |
| `CK_account_highest_level` | CHECK | `highest_level >= level` |
| `CK_account_rebirth_original_level` / `remainder` | CHECK | 転生中 `2 <= level < rebirth_original_level <= highest_level`、端数 0〜99（転生外 `0`） |
| `CK_account_class_id_not_blank` / `class_level` / `class_experience` / `progress_version` | CHECK | `class_id` 非空白、`class_level >= 1`、`class_experience >= 0`、`progress_version >= 1` |
| `IX_account_user_id` / `IX_account_is_deleted` | INDEX | `user_id` / `is_deleted` |
| `UX_account_user_slot_active` | UNIQUE FILTERED | `user_id, slot_index`（`WHERE is_deleted = 0`） |
| `UX_account_account_name_active` | UNIQUE FILTERED | `account_name_normalized`（`WHERE is_deleted = 0`） |

## アカウント削除の整合性規則

- アカウント削除は API の単一トランザクションで行い、アカウント専用の進行度・所持品・装備・クエスト・スキル等を同時削除する（`is_deleted` 列を持つ行は論理削除、履歴共有でない従属行は子→親の順に物理削除）。
- マーケット取引・出品作成 receipt・取引コミット・装備操作台帳などの履歴または他アカウント共有記録は削除せず、`is_deleted = 1` の `dbo.account` を参照したまま保持する。
- 最後の未削除アカウント削除時は同一スロットへ初期アカウントを作成し、`dbo.user.account_id` を切り替える。確定応答は同一トランザクションで `dbo.account_delete_receipt` へ記録する。
- `dbo.account` を参照するテーブルやアカウント専用データを追加・変更する場合は、アカウント削除 API の削除対象・履歴保持区分・トランザクション処理を同時に見直す。
