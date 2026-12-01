# dbo.account_skilltree_state

アカウント単位のスキルツリー進行状態を保持するテーブル。
解放済みノード集合の親レコードを 1 アカウント 1 行で管理する。

## カラム

| カラム | 型 | NULL | 既定値 | 説明 |
|:--|:--|:--|:--|:--|
| `account_skilltree_state_id` | UNIQUEIDENTIFIER | 不可 | - | スキルツリー進行状態 ID |
| `account_id` | UNIQUEIDENTIFIER | 不可 | - | `dbo.account.uuid` |
| `version` | INT | 不可 | `1` | 更新バージョン |
| `definition_generation_id` | NVARCHAR(64) | 可 | - | Pluginが検証して確定した定義世代。`NULL` は導入前legacy状態 |
| `created_at` | DATETIME2(3) | 不可 | - | 作成日時 |
| `updated_at` | DATETIME2(3) | 不可 | - | 更新日時 |
| `created_by` | UNIQUEIDENTIFIER | 不可 | - | 作成者 |
| `updated_by` | UNIQUEIDENTIFIER | 不可 | - | 更新者 |
| `is_deleted` | BIT | 不可 | `0` | 論理削除 |

## 制約

- 主キー: `PK_account_skilltree_state (account_skilltree_state_id)`
- 外部キー: `FK_account_skilltree_state_account (account_id)` -> `dbo.account(uuid)`
- 一意制約: `UX_account_skilltree_state_account (account_id)` で 1 アカウント 1 レコード
- `version` は `1` 以上

## 運用メモ

- 解放済みノード一覧は子テーブル `dbo.account_skilltree_unlocked_node` に保持する。
- CP / PP の残高は保存しない。Plugin がレベルと `config.yml` の初期ポイント設定から獲得量を導出し、CP の消費先だけを子テーブルに保持する。PP は `max(0, max(現在のプレイヤーLv, 最高到達Lv) − 1) + initialPassivePoints`（既定値 5）。CP は進行データがあるクラスごとに `max(0, クラスLv − 1) × レベルごとの CP + initialClassPoints`（既定値 4）とし、未開放のクラスは 0 とする。レベルごとの CP は冒険者が 2、その他のクラスが 1。冒険者の既定の獲得量は Lv.1 で 4、Lv.10 で 22、Lv.30 で 62。
- filebase JSON や plugin ローカルファイルにプレイヤー進行は保持しない。正本は API / DB 側。
- legacy状態はPluginが同一世代で構造を再検証した明示移行時だけ世代を設定する。世代不一致だけで全解除してはならない。
