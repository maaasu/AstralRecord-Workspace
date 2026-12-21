# dbo.user テーブル定義

プレイヤーごとの基本情報管理テーブル。環境ごとの参加履歴・IP 制限・選択中アカウントの紐付けを保持する（入場ロール・Web 管理権限・BAN の正本は `ManagementDB`）。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `uuid` | `UNIQUEIDENTIFIER` | ○ | ○ |  | プレイヤー固有 UUID（Minecraft UUID） |
| `mcid` | `NVARCHAR(20)` |  | ○ |  | プレイヤーの Minecraft ID |
| `join_date` / `last_join_date` | `DATETIME2(3)` |  | ○ |  | 初回・最終参加日時 |
| `global_ip` | `NVARCHAR(45)` |  | ○ |  | グローバル IP（IPv6 対応） |
| `account_id` | `UNIQUEIDENTIFIER` |  |  |  | 現在選択中アカウント UUID（`dbo.account.uuid` 相当。初回 INSERT 時は `NULL`、account 作成後に UPDATE） |
| `ban_indefinite` / `ban_date` | `BIT` / `DATETIME2(0)` |  | ○ / - | `0` | 移行照合用の旧 BAN 情報（現行正本は `ManagementDB.dbo.network_ban`） |
| `kick_ip` | `BIT` |  | ○ | `1` | 同一 IP プレイヤーの参加拒否フラグ（`1`: 有効 / `0`: 無効） |
| `permission` | `INT` |  | ○ | `0` | 移行照合用の旧権限レベル（`0` / `99`。99 でも自動昇格せず、現行正本は `ManagementDB.dbo.network_settings`） |
| `created_at` / `updated_at` | `DATETIME2(3)` |  | ○ |  | 作成・更新日時 |
| `created_by` / `updated_by` | `UNIQUEIDENTIFIER` |  | ○ |  | 作成者・更新者 UUID |
| `is_deleted` | `BIT` |  | ○ | `0` | 論理削除フラグ |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_user` | PK | `uuid` |
| `CK_user_permission` | CHECK | `permission IN (0, 99)` |
| `IX_user_uuid` | INDEX | `uuid` |
| `IX_user_global_ip` | INDEX | `global_ip`（IP 制限チェック） |
| `IX_user_account_id` | INDEX | `account_id`（アカウント紐付け検索） |

## 設計備考

- `dbo.user` と `dbo.account` は相互参照関係にあり、SQL Server は遅延 FK を持たないため `dbo.user.account_id` には FK 制約を設けず、API 層で `dbo.user` INSERT（`account_id = NULL`）→ `dbo.account` INSERT → `dbo.user.account_id` UPDATE の順で整合性を保証する。
- `account_id` が `NULL` の場合は `dbo.account.is_active = 1` の行を参照する。有償 VIP 期間はアカウント単位の `dbo.account_benefits` で独立管理する。
