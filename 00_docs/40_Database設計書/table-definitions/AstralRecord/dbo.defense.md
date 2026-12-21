# 防衛戦管理テーブル

正本は [ゲーム DB 初期化 SQL](init.sql)。防衛戦の設定・開催・参加・報酬はゲーム環境ごとに保存します。

| テーブル | 主キー・一意性 | 内容 |
|---|---|---|
| `defense_channel` | `server_id` | revision、JST日次設定、調整値JSON、runtime/受付の最終報告。Web更新はrevision比較 |
| `defense_run` | `run_id`、unique `operation_id`、active時の`server_id`一意、日次の`server_id,scheduled_date_jst`一意 | 手動/日次、PENDINGから終端までの状態、時刻、起動世代、開催固定設定JSON、最高報告レベル、人数、理由 |
| `defense_participant` | `run_id,account_id`、unique `run_id,user_uuid` | STARTEDで固定した本人/アカウント。進行報告による活動秒・AFK・脱落 |
| `defense_reward` | `run_id,account_id,defense_level`、unique `mail_id` | 到達段階、固定されたorb ID/数量、確定/メール配送日時 |
| `defense_report` | `operation_id` | STOP、STARTED、HEARTBEAT、ENDED、ABORTED、REWARDの冪等ハッシュ |

`defense_run.configuration_json`は作成時の設定スナップショットで、途中のWeb変更では更新しない。active runの一意なfiltered indexが重複起動を防ぎ、日次の一意なfiltered indexが時刻変更や再送でも同じJST日付を再発行しない。`defense_reward` の段階一意キーは、別チャンネルの後続runの報酬を妨げない。

報酬の確定後、同じゲーム DB で本人とアカウントを確認し、固定の `mail_id` を使ってメール登録と配達日時を 1 トランザクションで保存します。管理 DB の古い報酬表から再配達しません。
