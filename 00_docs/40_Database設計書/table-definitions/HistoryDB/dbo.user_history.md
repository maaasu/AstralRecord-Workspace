# dbo.user_history テーブル定義

ユーザーの行動履歴を永続化する履歴テーブル。`AstralRecord` DB とは物理分離した `HistoryDB` に配置する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `history_id` | `BIGINT` | ○ | ○ | `IDENTITY(1,1)` | 履歴 ID |
| `user_uuid` | `UNIQUEIDENTIFIER` |  |  |  | 対象ユーザー UUID |
| `event_time` | `DATETIME2(3)` |  | ○ |  | イベント発生日時 |
| `event_type` | `NVARCHAR(50)` |  | ○ |  | イベント種別（例: `PLAYER_LOGIN`, `PLAYER_LOGOUT`, `PARTY_CREATED`, `PARTY_LEFT_LOGOUT`） |
| `source` | `NVARCHAR(50)` |  | ○ | `PLUGIN` | 発生元 |
| `message` | `NVARCHAR(MAX)` |  | ○ |  | 履歴メッセージ |
| `payload_json` | `NVARCHAR(MAX)` |  |  |  | 任意の詳細情報（JSON） |
| `created_at` | `DATETIME2(3)` |  | ○ | `SYSUTCDATETIME()` | レコード作成日時 |

## 制約・インデックス

| 名前 | 種別 | 定義 |
|:--|:--|:--|
| `PK_user_history` | PK | `history_id` |
| `CK_user_history_payload_json` | CHECK | `payload_json IS NULL OR ISJSON(payload_json) = 1` |
| `IX_user_history_user_time` | INDEX | `user_uuid, event_time DESC`（ユーザー別履歴取得） |
| `IX_user_history_event_time` | INDEX | `event_time DESC`（時系列検索） |

## 設計備考

- `user_uuid` は `AstralRecord.dbo.user.uuid` に対応するが、DB 横断 FK は設けない。API は履歴登録時に `AstralRecord` DB 側でユーザー存在を確認する。
