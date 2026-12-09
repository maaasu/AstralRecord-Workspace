# Minestom ゲームサーバー設計目次

エントリーポイントは [Main.java](../src/main/java/dev/astralrecord/dev2/Main.java) です。起動処理が Minestom のイベント・コマンド・共有 API 連携を組み立て、各機能へ接続セッションを渡します。[core](../src/main/java/dev/astralrecord/dev2/core/)

## パッケージ構成と責務

| 変更したい機能 | 実装の場所 | 管理する内容 |
| --- | --- | --- |
| 参加・退出、コマンド・イベント接続 | [core](../src/main/java/dev/astralrecord/dev2/core/) | 接続別の処理順序、非同期読込後の本人・セッション照合、ロビー移動前の保存 |
| キャラクター | [feature/character](../src/main/java/dev/astralrecord/dev2/feature/character/) | 選択結果、レベル・職業・経験値、スロットと装備のゲーム内反映 |
| バッグ・装備の画面 | [feature/inventory/gui](../src/main/java/dev/astralrecord/dev2/feature/inventory/gui/) | スロット配置、操作の受付、GUI 素材のモデル番号 |
| 所持品・装備の保存 | [feature/inventory/persistence](../src/main/java/dev/astralrecord/dev2/feature/inventory/persistence/) | 接続ごとの所持状態と保存済みの版、所有行・装備個体 ID、交換・着替えの保存計画 |
| 個人倉庫 | [feature/storage](../src/main/java/dev/astralrecord/dev2/feature/storage/)・[core/StorageActions](../src/main/java/dev/astralrecord/dev2/core/StorageActions.java) | 倉庫 NPC からの入出庫、表示時点の所持行の版、移動元と移動先の一括保存 |
| クエスト | [feature/quest/gui](../src/main/java/dev/astralrecord/dev2/feature/quest/gui/)・[feature/quest/service](../src/main/java/dev/astralrecord/dev2/feature/quest/service/) | 受付画面、受注条件、キャラクター別の進行と版付き保存 |
| ログイン・ユーザー設定 | [feature/login](../src/main/java/dev/astralrecord/dev2/feature/login/)・[feature/playersetting](../src/main/java/dev/astralrecord/dev2/feature/playersetting/) | 参加案内、ユーザー設定の即時反映と版付き保存、表示言語・帰還位置の共有保存 |
| ワールド・NPC・挑戦・戦闘 | [feature/world](../src/main/java/dev/astralrecord/dev2/feature/world/)・[feature/challenge](../src/main/java/dev/astralrecord/dev2/feature/challenge/)・[feature/mob](../src/main/java/dev/astralrecord/dev2/feature/mob/)・[feature/skill](../src/main/java/dev/astralrecord/dev2/feature/skill/) | ワールド・NPC 配置、ダンジョン・ボス挑戦インスタンス、戦闘 Mob、スキル詠唱・発動 |
| 既存 REST API 連携 | [infrastructure/api](../src/main/java/dev/astralrecord/dev2/infrastructure/api/) | 内部 CA と認証、所有者と選択キャラクターの照合、保存権限と確定結果の確認 |
| 配信マスター | [infrastructure/master](../src/main/java/dev/astralrecord/dev2/infrastructure/master/) | 世代を照合したマスター集合の読込と切り替え |
| Java エージェント | [infrastructure/hotswap](../src/main/java/dev/astralrecord/dev2/infrastructure/hotswap/) | 稼働中クラスの差分判定・適用と結果記録 |
| 共通表示・辞書 | [shared/gui](../src/main/java/dev/astralrecord/dev2/shared/gui/)・[shared/item](../src/main/java/dev/astralrecord/dev2/shared/item/)・[shared/text](../src/main/java/dev/astralrecord/dev2/shared/text/) | 表示専用スロット保護、統合版の物理チェスト、アイテム外観、辞書と日本語フォールバック |

新規機能は `feature/<機能名>` に配置し、イベント登録・解除や接続中プレイヤーへの反映は `core` から接続します。API 通信と保存セッションは `infrastructure/api` を経由します。

## 単一サーバー構成とインスタンス境界

環境ごとに 1 プロセスの Minestom を起動し、Velocity・既存ロビー・Geyser・Floodgate・Modern Forwarding を入口として共用します。

- **通常ワールド・拠点**: `Worlds` がマスターのワールド ID ごとに 1 つの `InstanceContainer` を管理し、`WorldTransfer` でチャンクを先読みして移動します。
- **ダンジョン・ボス挑戦**: `ChallengeRuns` が挑戦ごとに独立した `Instance` とライフサイクルを管理します（可変地形・扉・敵状態の隔離のため `SharedInstance` は使いません）。同時実行上限は環境変数 `ASTRAL_BOSS_RUN_LIMIT`・`ASTRAL_DUNGEON_RUN_LIMIT` で制御できます（未指定時は上限なし、`0` は新規受付停止）。
- **スクリプト実行境界**: TypeScript スキル定義（[scripts/](../scripts/README.md)）は開発時にビルド・検証した JS バンドルとマニフェスト（`current.json`）を GraalJS で読み込みます。権限・対象・世代・座標・スレッド安全性・保存確定は Java 側が所有し、本番ノードに Node.js は不要です。

## 所持品の操作から保存まで

1. 画面は表示時点の所持行を照合し、交換・着替え・倉庫入出庫を接続メモリへ反映します。
2. 保存は接続ごとのキューで直列化し、定期保存・倉庫クローズ・キャラ再読込・退出前に保存済みの版を基準へまとめて送信します。
3. API 連携はキャラクターと参加セッションの保存権限を確認し、応答喪失時は同一スナップショット ID で確定結果を照会します。
4. 退出時は入力を止めて下書き・所持品を回収・保存し、正常停止時も期限付きで最終保存を待ちます。

## 共有リソースと辞書

- GUI アイコン台帳（[gui-icons.json](../../50_resourcepack/gui-icons.json)）、アイテムモデル台帳（[item-models.json](../../50_resourcepack/item-models.json)）、HUD メタデータ、タグ定義は [pom.xml](../pom.xml) により配布 JAR に同梱します。
- Java 版リソースパック配信はデプロイ先の `config/resource-pack.json` で設定します（固定 URL + SHA-1、または共有 API のマニフェスト方式で `public_base` と `action_ring_panel` を指定）。
- プレイヤー向け文言は [config/lang/](../config/lang/) の辞書と [MessageCatalog.java](../src/main/java/dev/astralrecord/dev2/shared/text/MessageCatalog.java) で管理します。辞書ファイルを追加する場合は読み込み側と配布対象（[MinestomDeployment.psm1](../../60_tool/19-minestom-dev2-deploy/MinestomDeployment.psm1)）の両方に反映します。

## ビルドとテスト

- テストは `src/test/java/dev/astralrecord/dev2/` の対応パッケージに置きます。
- 配布 JAR の `Main-Class` は起動入口、`Premain-Class` は HotSwap エージェントを指定します。クラス構成やリソース変更を伴う反映は [01-deploy-debug](../../60_tool/01-deploy-debug/README.md)、稼働中メソッド本体のみの反映は [02-deploy-debug-plugin-only](../../60_tool/02-deploy-debug-plugin-only/README.md) を使用します。
