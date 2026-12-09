# dbo.user_setting テーブル定義

ユーザー単位の設定値を JSON と版番号で保持します。アカウント単位ではなく `dbo.user.uuid` へ直接紐づきます。

## カラム

| カラム | 型 | NULL | 既定値 | 内容 |
|---|---|---|---|---|
| `user_setting_id` | `UNIQUEIDENTIFIER` | NO |  | 主キー |
| `user_id` | `UNIQUEIDENTIFIER` | NO |  | `dbo.user(uuid)` |
| `setting_key` | `NVARCHAR(100)` | NO |  | 設定キー（例: `ui.locale`） |
| `setting_value_json` | `NVARCHAR(MAX)` | NO |  | JSON 設定値 |
| `version` | `INT` | NO | `1` | 楽観ロック用版番号 |
| `created_at` | `DATETIME2(3)` | NO |  | 作成日時 |
| `updated_at` | `DATETIME2(3)` | NO |  | 更新日時 |
| `created_by` | `UNIQUEIDENTIFIER` | NO |  | 作成者 user UUID |
| `updated_by` | `UNIQUEIDENTIFIER` | NO |  | 更新者 user UUID |
| `is_deleted` | `BIT` | NO | `0` | 論理削除 |

## 制約

- `PK_user_setting`: `user_setting_id`
- `FK_user_setting_user`: `user_id` → `dbo.user(uuid)`
- `CK_user_setting_setting_key_not_blank`: `LEN(LTRIM(RTRIM([setting_key]))) > 0`
- `CK_user_setting_value_json`: `ISJSON([setting_value_json]) = 1`
- `CK_user_setting_version`: `[version] >= 1`

## インデックス

- `IX_user_setting_user_id`
- `UX_user_setting_user_key_active`: 未削除行のユーザー・設定キーを一意にする。
- `IX_user_setting_is_deleted`

## 運用メモ

- `SPAWNER_VISUAL_MODE` は Mob・採集スポナー共通の管理表示設定。値は `{"value":"NORMAL"}` / `{"value":"LIGHT"}` / `{"value":"OFF"}` とし、user UUID 単位で全チャンネル・全アカウントから共有します。専用列や Player PDC からの移行は追加しません。
- `LANGUAGE` は Dev2 の表示言語設定。値は `{"value":"ja"}` / `{"value":"en"}` とし、Paper 版は未知キーとして読み飛ばします。
- `MENU_STYLE` は Dev2 の Java 版メインメニューの形式。値は `{"value":"PANEL"}`（キー操作メニュー）/ `{"value":"CHEST"}`（チェスト画面）とし、Paper 版は未知キーとして読み飛ばします（`W_5311` を記録）。

- Plugin は設定変更をローカル cache へ即時反映し、user の設定を player-state snapshot の `playerSettings` section で保存します。
- 要求に含まれる既存行は `version` を楽観ロックとして検証し、新規行は Plugin が採番した `user_setting_id` を同じ transaction で作成します。要求に含まれない有効行はそのまま残し、応答には要求に含まれた行を返します。新規行のキーが既存の有効行と一致する場合は、前後の空白と大文字・小文字の違いを無視して競合にします。
- 初期読込は Player Setting API の GET を使用し、Plugin は個別 POST／PUT を使用しません。
