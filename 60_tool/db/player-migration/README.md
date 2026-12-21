# プレイヤーパッチの手動一括更新（player-migration）

大きな仕様変更や復旧時に、運用者が明示してプレイヤーのスキルツリー等を一括更新する入口です（PowerShell 7 必要）。通常の [マスタ反映](../../deploy/master-data-reload/README.md) や [メンテナンス配布](../../deploy/maintenance/README.md) は配置とパッチ公開を行い、プレイヤーはログイン時に更新されます。本ツールはファイル配置・サーバー停止起動・パッチ公開を行いません。

Control 管理を有効にした PC では、[Control gate](../../dev/control-gate/README.md) の `controlGate` を設定に追加し、事前に Control CLI へ対話ログインしてください。Preview / Commit は Environment と対象 Server を予約して Runner の Running 状態を確認し、途中失敗時は予約を保持して同一 `RunDirectory`・要求 ID で再開できます。

## 実行手順

1. `player-patch-migration.example.json` を `player-patch-migration.local.json` へコピーし、接続先・認証・対象サーバー・対象範囲を設定して `enabled=true` にする。
2. 対象環境へ同じ設定を配置し、マスタ反映またはメンテナンス配布でパッチを公開する。
3. プレイヤーをログアウトさせて保存完了を待ち、入場制限を維持する（対象サーバー自体は起動したまま）。
4. 下記の Preview で確認後、同じ設定・実行記録先の Commit で反映する。

```powershell
$run = Join-Path $PWD '60_tool/db/player-migration/runs/player-patch-20260930'
# 事前確認のみ（Phase 省略時も Preview）
.\60_tool\db\player-migration\run.bat -Phase Preview -AdmissionClosed -RunDirectory $run
# 上で確認した同じ対象へ反映
.\60_tool\db\player-migration\run.bat -Phase Commit -AdmissionClosed -RunDirectory $run
```

`-AdmissionClosed` はログアウトと入場制限を運用者が確認した宣言です（API も接続中対象を拒否します）。途中失敗時は**同じ設定ファイルと同じ `RunDirectory`** で再実行してください（作業中のサーバー再起動・再読込は避けること）。

## 対象範囲と接続設定

認証・HTTPS の制約は [メンテナンス配布 README](../../deploy/maintenance/README.md) と共通です。共通 API キーと専用 migration キーを使い、秘密情報はログや実行記録へ保存しません。

- `serverIds`: 更新先のサーバー ID 一覧（全サーバーが ready かつ同一設定世代であること）。
- `scope=AllCandidates`: DB 全体の更新候補を対象にする。
- `scope=ExplicitAccounts`: `accountIds`（キャラクター UUID）または `accountUserIds`（ユーザー UUID 配下の全キャラクター）のいずれかを指定する。
- `-ConfigPath` にはメンテナンス配布または `deploy-debug` 設定も指定可能（`migration` / `devWorkflow.migration` に `scope`・対象情報が必要）。メンテナンス配布等で開始済みの一括更新を再開する場合は、当時の設定と run パスを渡して完了後に元の配布を再実行します。

## 更新できる範囲

取得済みノードをすべて維持できる更新のみを行います（100 件単位で事前確認し、全件成功時のみ Commit）。

- 取得コスト・条件・経路が新設定に合わない場合は停止します。**ノード削除、消費ポイントの職業付替え、世代情報のない既存データの承認は自動処理しません。** これらが必要な場合は [SkillTreeEditorController](../../../20_api/AstralRecordApi/AstralRecordApi/Controllers/SkillTreeEditorController.cs) の管理移行入口を使用します。
- 成功したキャラクターの未反映 Web 編集要求は同一保存処理で取り消されます（拒否対象は取消なし）。
- 実行記録先はサーバー外の専用フォルダを指定します（同時実行は run 単位で拒否、Commit 開始後のファイル Restore は拒否）。
