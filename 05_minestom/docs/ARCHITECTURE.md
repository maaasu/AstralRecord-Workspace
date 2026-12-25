# Minestom ゲームサーバー設計目次

エントリーポイントは [Main.java](../src/main/java/dev/astralrecord/server/Main.java) です。起動処理が Minestom のイベント・コマンド・共有 API 連携を組み立て、各ドメインへ接続セッションを渡します。[core](../src/main/java/dev/astralrecord/server/core/)

## パッケージ構成と責務

ルートパッケージは `dev.astralrecord.server` です。最上位を `core`（起動・配線・セッション基盤）、`infrastructure`（外部 I/O・技術基盤）、`shared`（機能横断の共通部品）、`feature`（12 のゲーム機能ドメイン）の 4 層で管理します。

### 基盤層（`core` / `infrastructure` / `shared`）

| 層・パッケージ | 実装の場所 | 管理する内容 |
| --- | --- | --- |
| 起動・配線・セッション | [core](../src/main/java/dev/astralrecord/server/core/) | サーバー組み立て、正常停止、グローバルコマンド／イベント配線、接続セッション、メニュー・ロビー転送・リソースパック配信・TAB 管理 |
| 既存 REST API 連携 | [infrastructure/api](../src/main/java/dev/astralrecord/server/infrastructure/api/) | 内部 CA と認証、所有者と選択キャラクターの照合、保存権限と確定結果の確認 |
| 配信マスター | [infrastructure/master](../src/main/java/dev/astralrecord/server/infrastructure/master/) | 世代を照合したマスター集合の読込・切り替え、`MasterData` ゼロコピー参照（`MasterData.Snapshot`） |
| スクリプト実行基盤 | [infrastructure/scripting](../src/main/java/dev/astralrecord/server/infrastructure/scripting/) | GraalJS ランタイム、バンドル／マニフェスト検証、監視と世代公開 |
| ネットワーク連携 | [infrastructure/network](../src/main/java/dev/astralrecord/server/infrastructure/network/) | Velocity / Proxy / ネットワーク系連携 |
| パフォーマンス計測 | [infrastructure/perf](../src/main/java/dev/astralrecord/server/infrastructure/perf/) | ティック・区間集計、スパイク記録、JFR プロファイル、`/perf` コマンド（[パフォーマンス計測](パフォーマンス計測.md)） |
| Java エージェント | [infrastructure/hotswap](../src/main/java/dev/astralrecord/server/infrastructure/hotswap/) | 稼働中クラスの差分判定・適用と結果記録 |
| 共通部品 | [shared/command](../src/main/java/dev/astralrecord/server/shared/command/)・[shared/entity](../src/main/java/dev/astralrecord/server/shared/entity/)・[shared/gui](../src/main/java/dev/astralrecord/server/shared/gui/)・[shared/hud](../src/main/java/dev/astralrecord/server/shared/hud/)・[shared/item](../src/main/java/dev/astralrecord/server/shared/item/)・[shared/persistence](../src/main/java/dev/astralrecord/server/shared/persistence/)・[shared/portal](../src/main/java/dev/astralrecord/server/shared/portal/)・[shared/text](../src/main/java/dev/astralrecord/server/shared/text/) | 管理者権限チェック、Display / Interaction 共通初期化（`DisplayEntities`）、GUI 共通フレーム・操作音・画面遷移時のカーソル維持規約（[GUIの演出とサウンド規約](GUIの演出とサウンド規約.md)）・統合版物理チェスト、HUD 共通部品、アイテム外観・タグ・ツールチップ、版付き保存共通、ポータル演出・判定、多言語辞書・色変換（`MessageCatalog.legacy`）・共通チャット通知（[システムチャット規約](システムチャット規約.md)） |

### ゲーム機能ドメイン（`feature/` 12 ドメイン）

| ドメイン | 実装の場所 | 含まれるサブパッケージ・責務 |
| --- | --- | --- |
| アカウント | [feature/account](../src/main/java/dev/astralrecord/server/feature/account/) | アカウント管理・進行プリセット、`user/`、`character/`、`login/`、`history/`（API 送信＋ローカル `telemetry/` 日次 JSONL/gzip 記録） |
| プレイヤー | [feature/player](../src/main/java/dev/astralrecord/server/feature/player/) | AFK・死亡復帰・ドッジ、`playerclass/`、`setting/`、`status/`、`hud/`、`menu/` |
| インベントリ | [feature/inventory](../src/main/java/dev/astralrecord/server/feature/inventory/) | バッグ・装備・ゴミ箱、`gui/`、`persistence/`、`item/`、`storage/`、`orb/` |
| 経済・取引 | [feature/economy](../src/main/java/dev/astralrecord/server/feature/economy/) | `currency/`、`shop/`、`sell/`、`market/`、`trade/`、`mail/`、`loginbonus/` |
| 戦闘 | [feature/combat](../src/main/java/dev/astralrecord/server/feature/combat/) | 攻撃・防御・ダメージ表示、`effect/`、`dummy/` |
| スキル | [feature/skill](../src/main/java/dev/astralrecord/server/feature/skill/) | 詠唱・発動、`input/`、`gui/`、`hud/`、`disk/`、`tree/`、`scripting/{pilot,program}/`、`effect/{compiled,legacy}/` |
| モブ | [feature/mob](../src/main/java/dev/astralrecord/server/feature/mob/) | 戦闘 Mob、AI、スポナー、頭上ゲージ・攻撃予告 |
| 挑戦（ダンジョン・ボス） | [feature/challenge](../src/main/java/dev/astralrecord/server/feature/challenge/) | 受付・進行・報酬・`hud/`・`panel/`、`dungeon/`、`boss/{morgras,selenea,sunbird}/` |
| クエスト・進行 | [feature/quest](../src/main/java/dev/astralrecord/server/feature/quest/) | クエスト（`gui/`・`hud/`・`service/`）、`guide/`、`record/` |
| 生活・ペット | [feature/life](../src/main/java/dev/astralrecord/server/feature/life/) | `fishing/`、`gathering/`、`pet/` |
| ソーシャル・ブースト | [feature/social](../src/main/java/dev/astralrecord/server/feature/social/) | `party/`、`channelboost/` |
| ワールド | [feature/world](../src/main/java/dev/astralrecord/server/feature/world/) | ワールド・NPC・`admin/`、`teleporter/`、`textdisplay/` |

新規機能は該当ドメインの `feature/<ドメイン名>` 配下に配置し、コマンド・画面・業務ロジックを機能単位で完結させます。`core/` には起動配線とセッション調停のみを置き、機能固有クラスは入れません。

## 単一サーバー構成とインスタンス境界

環境ごとに 1 プロセスの Minestom を起動し、Velocity・既存ロビー・Geyser・Floodgate・Modern Forwarding を入口として共用します。

- **通常ワールド・拠点**: `Worlds` がマスターのワールド ID ごとに 1 つの `InstanceContainer` を管理し、`WorldTransfer` でチャンクを先読みして移動します。
  - `WorldChunkUnloader` は各プレイヤーの `effectiveViewDistance()` の外周まで保護します。Minestom は移動時に視野の差分だけを読み込むため、外周を解放すると近づいても再要求されないことがあります。`WorldChunkRecovery` は近くの欠落を非同期で補い、`HudPlayer` の通常配信と照合して再送します。
- **ダンジョン・ボス挑戦**: `ChallengeRuns` が挑戦ごとに独立した `Instance` とライフサイクルを管理します（可変地形・扉・敵状態の隔離のため `SharedInstance` は使いません）。同時実行上限は環境変数 `ASTRAL_BOSS_RUN_LIMIT`・`ASTRAL_DUNGEON_RUN_LIMIT` で制御できます（未指定時は上限なし、`0` は新規受付停止）。
- **スクリプト実行境界**: TypeScript スキル定義（[scripts/](../scripts/README.md)）は開発時にビルド・検証した JS バンドルとマニフェスト（`current.json`）を `infrastructure/scripting/` の GraalJS 基盤で読み込みます。権限・対象・世代・座標・スレッド安全性・保存確定は Java 側が所有し、本番ノードに Node.js は不要です。

## 所持品の操作から保存まで

1. 画面は表示時点の所持行を照合し、交換・着替え・倉庫入出庫を接続メモリへ反映します。
2. 保存は接続ごとのキューで直列化し、定期保存・倉庫クローズ・キャラ再読込・退出前に保存済みの版を基準へまとめて送信します。
3. API 連携はキャラクターと参加セッションの保存権限を確認し、応答喪失時は同一スナップショット ID で確定結果を照会します。
4. 退出時は入力を止めて下書き・所持品を回収・保存し、正常停止時も期限付きで最終保存を待ちます。

## 共有リソースと辞書

- GUI アイコン台帳（[gui-icons.json](../../50_resourcepack/gui-icons.json)）、アイテムモデル台帳（[item-models.json](../../50_resourcepack/item-models.json)）、HUD メタデータ、タグ定義、スキル演出定義（クラスパス専用 `dev/astralrecord/server/shared/effect/`）は [pom.xml](../pom.xml) により配布 JAR に同梱します。
- Java 版リソースパック配信はデプロイ先の `config/resource-pack.json` で設定します（固定 URL + SHA-1、または共有 API のマニフェスト方式で `public_base` と `action_ring_panel` を指定）。
- プレイヤー向け文言は [config/lang/](../config/lang/) の辞書と [MessageCatalog.java](../src/main/java/dev/astralrecord/server/shared/text/MessageCatalog.java) で管理します。辞書ファイルを追加する場合は読み込み側と配布対象（[MinestomDeployment.psm1](../../60_tool/deploy/minestom-dev/MinestomDeployment.psm1)）の両方に反映します。

## ビルドとテスト

- テストは `src/test/java/dev/astralrecord/server/` の対応パッケージに置きます。ビルド時には [ArchitectureConventionsTest.java](../src/test/java/dev/astralrecord/server/ArchitectureConventionsTest.java) が共通部品利用と MSPT 対策規約（色変換・Display 初期化・アクションバー送信・`relight`・スクリプト入口）を自動検査します。
- 配布 JAR の `Main-Class` は起動入口、`Premain-Class` は HotSwap エージェントを指定します。クラス構成やリソース変更を伴う反映は [minestom-dev](../../60_tool/deploy/minestom-dev/README.md)、稼働中メソッド本体のみの反映は [deploy/minestom-hotswap](../../60_tool/deploy/minestom-hotswap/README.md) を使用します。

## ワールド配置と環境の判定

- `config/api.json` に `server_id` を指定します。開発用は `Dev` と `placement_environment` の `dev`、本番用は管理設定と一致する `Prod` と `channels` を指定してください。`channel_name` も対象チャンネルに合わせます。本番側は配置更新キーを持たせません。
- 未指定 ID、Dev での channels、本番での dev または未指定の配置環境は起動時に拒否します。旧 Dev の配置環境省略時だけ dev に解決します。テンポラリワールドは Dev 専用です。Web の購入処理は本番側だけが監視します。
- モブ・採集スポナー、NPC、道標、訓練カカシ、固定テキスト、記録看板を同じ配置 API から読み、`/worldplacements reload` で再読込します。採集物・モブの定義は従来どおり Filebase、道標の解放履歴やランキングの集計値はゲームデータです。切替前に [旧ファイルの取り込み](../../60_tool/db/world-placement/README.md) を行います。
