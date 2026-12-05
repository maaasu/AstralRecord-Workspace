# Minestom のゲームサーバー実装

ゲームサーバーの新機能・修正の実装先は `05_minestom` です。旧 Paper 版の `10_plugin/AstralRecord` は移行元として、既存挙動、保存データ・マスター・API・クライアントの契約、演出を照合するために使います。未移植の機能は移行表の担当・先行項目と現行コードから、必要な実装と検証範囲を決めます。[Minestom README](../../../../05_minestom/README.md) · [設計目次](../../../../05_minestom/docs/ARCHITECTURE.md) · [Paper からの移行項目](../../../../05_minestom/PAPER_MIGRATION.md)

## 実装

- `05_minestom/src/main/java/dev/astralrecord/dev2` の `feature/<機能名>` に機能を置き、`core` のイベント・コマンド・接続処理から接続します。追加するタスクや Entity は、接続終了・インスタンス破棄・サーバー停止時の解除と回収も確認します。
- マスターは `infrastructure/master` の読込世代、API と保存は `infrastructure/api` と対象機能の保存境界を確認します。非同期の応答時には、接続中の本人・対象キャラクター・実行時セッション・状態の版を扱う既存処理に合わせます。
- プレイヤー向け文言は `config/lang` の辞書と `shared/text/MessageCatalog` に合わせます。GUI の固定レイアウトやモデル識別子は対象機能の JAR リソースを確認します。両版表示に変更が及ぶ場合は Java 版の描画・操作と、Geyser 経由の統合版の表示・入力・代替表示を確認します。
- Filebase の既存定義や API 契約を引き継ぎます。定義の意味、読込・変換、成長式を変更するときは、Filebase 編集サイトと実際の読込側の整合も確認します。[Filebase 編集サイトの同期規則](../../_shared/filebase-editor-sync.md)

## 検証

Java 25 と Maven を使い、作業ルートから実行します。対象テストに絞る場合は `mvn -f 05_minestom/pom.xml "-Dtest=<TestClass>" test`、全テストは `mvn -f 05_minestom/pom.xml test` を使います。テストは `05_minestom/src/test/java` の JUnit に合わせ、共通処理と保存・通信・セッションなどの契約を既存テストや隔離したデータで確認します。

JAR・辞書・起動スクリプトまで含む検証には `.\60_tool\01-deploy-debug.bat -BuildOnly` を使います。実行出力で警告、成功テスト件数、`05_minestom/target/server.jar` を確認します。依存がそろった環境では `-Offline` を併用できます。稼働中のサーバーでの配布と接続確認は、明示された環境と依頼範囲で行います。[01番の操作手順](../../../../60_tool/01-deploy-debug/README.md) · [ツールチェーンと配布](../../../../60_tool/19-minestom-dev2-deploy/README.md)
