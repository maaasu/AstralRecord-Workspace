# Minestom のゲームサーバー実装

ゲームサーバーの新機能・修正の実装先は `05_minestom` です。旧 Paper 版の `10_plugin/AstralRecord` は移行元として、既存挙動、保存データ・マスター・API・クライアントの契約、演出を照合するために使います。現行コードと設計目次から必要な実装と検証範囲を決めます。[Minestom README](../../../../05_minestom/README.md) · [設計目次](../../../../05_minestom/docs/ARCHITECTURE.md)

## 実装

- `05_minestom/src/main/java/dev/astralrecord/server` の 12 ドメイン構成（`feature/<ドメイン名>`）に沿って機能を置き、`core` のイベント・コマンド・接続処理から接続します。追加するタスクや Entity は、接続終了・インスタンス破棄・サーバー停止時の解除と回収も確認します。
- 新規実装では個別実装を避け、[設計目次](../../../../05_minestom/docs/ARCHITECTURE.md) の共通部品（`DisplayEntities`・`shared/portal`・`MessageCatalog.legacy`・`MasterData` 等）とビルド時規約テストを確認します。
- コマンドを追加・変更するときは、[コマンドのタブ補完](../../../../05_minestom/docs/コマンドのタブ補完.md) に従いサブコマンド・引数のタブ補完を必ず実装します。
- 各機能から `player.sendActionBar(...)` を直接呼ばず、[アクションバー直接送信の禁止と HUD 振り分け規約](../../../../05_minestom/docs/GUIの演出とサウンド規約.md#アクションバー直接送信の禁止と-hud-振り分け規約) に従って常設 HUD・BossBar・Title・チャット等へ統合します。
- GUI・宝箱などの操作は、左クリックやスニークだけで完結させます。[統合版対応の GUI・操作規約](../../../../05_minestom/docs/GUIの演出とサウンド規約.md#統合版対応右クリックなしの-gui操作規約)
- システムチャットは [システムチャット規約](../../../../05_minestom/docs/システムチャット規約.md)、例外と切断のログは [例外と切断ログ](../../../../05_minestom/docs/例外と切断ログ.md) に従います。
- スキル・モブ・ボスの TypeScript は [定義の書き方](../../../../05_minestom/scripts/README.md#定義の書き方) に従います。
- 新規の設定項目や機能フラグは、[コーディング共通](../../../../00_docs/10_開発ルール/開発共通/コーディング共通.md#設定項目と機能フラグ) の条件を満たす場合だけ追加します。
- マスターは `infrastructure/master` の読込世代、API と保存は `infrastructure/api` と対象機能の保存境界を確認します。非同期の応答時には、接続中の本人・対象キャラクター・実行時セッション・状態の版を扱う既存処理に合わせます。
- プレイヤー向け文言は `config/lang` の辞書と `shared/text/MessageCatalog` に合わせます。GUI の固定レイアウトやモデル識別子は対象機能の JAR リソースを確認します。両版表示に変更が及ぶ場合は Java 版の描画・操作と、Geyser 経由の統合版の表示・入力・代替表示を確認します。
- Filebase の既存定義や API 契約を引き継ぎます。定義の意味、読込・変換、成長式を変更するときは、Filebase 編集サイトと実際の読込側の整合も確認します。[Filebase 編集サイトの同期規則](../../_shared/filebase-editor-sync.md)

## 検証

Java 25 と Maven を使い、作業ルートから `mvn -f 05_minestom/pom.xml clean verify` を実行します。共通処理と保存・通信・セッションなどの契約は、対象の変更に応じて隔離したデータで確認します。

JAR・辞書・起動スクリプトまで含む検証には `.\60_tool\deploy\minestom-dev\deploy-dev.bat -BuildOnly` を使います。実行出力で警告と `05_minestom/target/server.jar` を確認します。依存がそろった環境では `-Offline` を併用できます。稼働中のサーバーでの配布と接続確認は、明示された環境と依頼範囲で行います。[Minestom Dev のビルド・配布手順](../../../../60_tool/deploy/minestom-dev/README.md)
