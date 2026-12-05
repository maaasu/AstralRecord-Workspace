# AstralRecord Dev2

次の担当者は[引き継ぎとチャット別プロンプト](handoff/README.md)から開始してください。

Dev2 は Java 25 と Minestom の Minecraft 26.3 開発版（`26_3-20261204.014159-14`、プロトコル 777）で動作します。ゲームサーバー、既存 REST API の参照、言語設定はすべて Java で実装しています。

Java の正本は `05_minestom/src/main/java/dev/astralrecord/dev2`、テストは `src/test/java`、日本語辞書は `config/lang` に置きます。起動、各ゲーム機能、既存API連携の配置と依存関係は[設計目次](docs/ARCHITECTURE.md)を参照してください。通常の再起動付き配布は[01番](../60_tool/01-deploy-debug/README.md)、稼働中のメソッド本体のホットスワップは[02番](../60_tool/02-deploy-debug-plugin-only/README.md)を使います。どちらも `-BuildOnly` でビルド・テストのみを実行できます。

運転先の `99_Dev/config` には API 接続設定、内部 CA、Velocity 転送鍵、パック配信設定を置きます。共有 DB にクエストを保存するには `skilltree-definition.json` に既存 API が配布する定義原文を、`skilltree-runtime.json` にその SHA-256（`generation`）、公開版番号（`publication_revision`）、ゲームサーバー用ランタイムキー（`runtime_key`）を設定します。Dev2 は自身のサーバー ID と起動ごとのセッションを使います。これらの環境固有ファイルとプレイヤーデータはデプロイ先で管理します。

## 参加と確認

Java 版 26.3 でロビーのサーバー選択を開き、カボチャの「Dev2 に接続」を選びます。ロビーと Dev2 の間では Velocity modern forwarding を使用します。統合版の入口は既存の Geyser と Floodgate です。

| 操作 | 内容 |
| --- | --- |
| 参加 | データロードの開始を表示し、既存キャラクターの装備・バッグ・ホットバー反映後に参加通知、ロード完了と規約を表示 |
| `/inventory`、`/equipment` | バッグ・装備の管理画面。所持品・ホットバー・装備の変更は保存成功後に画面へ反映 |
| 倉庫NPCを右クリック、または統合版の「使う」 | 下段のバッグ・ホットバーから預け、上段の倉庫から取り出す。選択中のキャラクターの倉庫へ保存 |
| `/lobby` | 確定待ちの変更と選択スロット・視線を保存し、ロビーへ戻る |
| `/astral` | 登録情報を表示し、現在選択しているキャラクターを再読み込み |
| `/astral character` | 選択キャラクターのレベル、職業、経験値、所持品・装備・習得スキルの件数を確認 |
| `/setting` | 表示言語を本のアイコンから選択 |
| 村長を右クリック、または統合版の「使う」 | 「村長の依頼」を開き、条件・報酬を確認して受注 |
| `/quest` | 選択キャラクターの受注一覧・進捗・破棄の確認 |
| `/astral language ja`、`/astral language en` | 表示言語を選択。訳文がない項目は日本語にフォールバック |
| `/astral npcs` | 通常 NPC の定義数・配置数を表示 |
| `/astral world starlit_nox`、`skill_tree`、`skyhaven_isle` | 指定したワールドの開始地点に移動 |

Java 版リソースパックの配信元は `config/resource-pack.json` で選びます。従来の固定配信は `url`（HTTPS）・`sha1`（40桁）・`force`（必須適用なら `true`）のまま使えます。この場合はパック更新時にURLとSHA-1を一緒に更新してください。

固定配信の代わりに `public_base`（プレイヤーからアクセス可能なHTTPSの公開基点、パスなし）と `action_ring_panel`（期待する小文字64桁のパネル版）を指定すると、起動時に既存APIのマニフェストを取得します。配信URLは公開基点の `/resource-packs/java/<sha1>.zip` です。マニフェストがない、SHA-1が不正、パネル版が異なる場合は固定配信に戻さず起動を中止します。この方式の `force` は既定で `true`。マニフェストの更新反映には再起動が必要です。必須のJavaパックは入場前に要求し、適用完了を最大60秒待ちます。辞退・失敗・時間切れは再参加の案内を表示します。任意パックは従来どおり初回スポーン後に要求します。マニフェスト方式のカスタムGUIは適用完了と `guiTheme: "1"` の両方が揃ってから有効になります。専用音はこの変更の対象外です。統合版の配信は既存のGeyser側が担当します。

日本語の文面は `config/lang/ja.json`、個人の選択は `data/player-settings/<UUID>.json` にあります。

## 運転

`C:\server\AstralRecord-Dev\99_Dev` で PowerShell 7 を使用します。起動中は別の PowerShell から同じ Windows ログオンセッション内で停止または NPC 状態照会ができます。

```powershell
pwsh -File .\Start-Minestom.ps1
pwsh -File .\Start-Minestom.ps1 -Action NpcStatus
pwsh -File .\Start-Minestom.ps1 -Action Stop
```

通常の待受は DEV-01 の TCP 25574 です。コンソールの `masters` で読み込み済みのマスター版と件数を確認できます。更新の確認間隔は30秒で、読み込み途中に失敗した場合は直前の版を使い続けます。

選択キャラクターの装備とホットバーは共有 API の版付きスナップショットで保存します。既存 Dev へはロビーのサーバー選択から移動できます。最大HPには基礎値、職業補正、装備プリセットの有効な個体と選択中の主手の補正を反映します。着脱の保存確定後、持ち替え後、再参加時に反映します。討伐依頼は Mob・戦闘・報酬付与の実装まで進行を保持します。

切り替え直前の PumpkinMC 一式は同階層の `PumpkinMC_Dev` に保存しています。こちらにも同じポートの設定があります。旧版に戻すときは、先に Minestom を正常停止してポートの解放を確認してください。
