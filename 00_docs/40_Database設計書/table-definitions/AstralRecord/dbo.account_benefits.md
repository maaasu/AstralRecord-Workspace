# dbo.account_benefits テーブル定義

アカウント専用の有償特典正本。VIP はユーザー権限・`account.mode` と独立し、選択中アカウントのみをネットワークアクセス判定に使用する。DDL の正本は [init.sql](init.sql)。

## カラム定義

| カラム名 | データ型 | PK | NotNull | デフォルト値 | 説明 |
|:--|:--|:--:|:--:|:--|:--|
| `account_id` | `UNIQUEIDENTIFIER` | ○ | ○ |  | `dbo.account.uuid`（FK） |
| `instance_priority_uses` | `INT` |  | ○ | `0` | インスタンス優先予約残高（`>= 0`） |
| `doner_expires_at` | `DATETIME2(3)` |  |  |  | 待機中 ASTRALDER 日数を含む DONER 終了 UTC |
| `astralder_expires_at` | `DATETIME2(3)` |  |  |  | ASTRALDER 終了 UTC |
| `astralder_daily_credits_remaining` | `INT` |  | ○ | `0` | 現在継続中 ASTRALDER の未付与日次上限（`>= 0`） |
| `last_daily_claim_date` | `DATE` |  |  |  | 最後に付与した JST 日付 |

## 制約

- `PK_account_benefits`（`account_id`）、`FK_account_benefits_account`（`account_id -> dbo.account(uuid)`）
- `CK_account_benefits_uses`（`instance_priority_uses >= 0`）、`CK_account_benefits_daily`（`astralder_daily_credits_remaining >= 0`）

## 運用規則

- ASTRALDER を先に消化する。DONER 追加時は `max(現在時刻, ASTRALDER期限, DONER期限) + 日数`、ASTRALDER 追加時は `max(現在時刻, ASTRALDER期限) + 日数` とし残る DONER 期限も同日数延長する（期限は排他的）。
- 日次付与は有効期間のログイン日に JST 1 日 1 回のみ（未ログイン日の遡及なし）。ASTRALDER 1 日追加につき付与上限も 1 増加し、失効後の再開では以前の未付与枠を破棄する。
- アカウント削除時は同一トランザクションで物理削除する。アカウント複製・最後のアカウント削除後の再作成には引き継がない。
