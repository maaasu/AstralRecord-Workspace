# 旧 Paper 版のコード規約

`10_plugin/AstralRecord` は移行元です。この参照は、旧版の仕様・データ・互換性を調べる作業、または明示された旧版の移行対応に使います。現在のゲームサーバーの作業は [Minestom のゲームサーバー実装](minestom-code.md) を参照してください。

## 必読資料

1. 作業ルートの `AGENTS.md`。
2. 旧版資料 [10_plugin/AstralRecord/LEGACY_GUIDE.md](../../../../10_plugin/AstralRecord/LEGACY_GUIDE.md)。

## 移行済み `/code` チェックリスト

README のルールを適用した後、次を確認する。

1. README が共有/中核配置を定義していない限り、機能は `feature/<feature>/` 配下に収める。
2. ゲーム処理を `infrastructure/` に置かない。
3. `core/` にはコマンド/イベント登録入口と、README が許可する初期化だけを置く。
4. Bukkit/Paper のスレッド制約を守り、非同期作業からメインスレッド限定 API を呼ばない。
5. 適切な箇所ではプレイヤー処理に `AstPlayer` を使い、領域処理に `org.bukkit.entity.Player` を不要に渡さない。
6. DB アクセスはリポジトリレイヤーに閉じ込める。
7. 列挙型/定数ですでに表現されている値を文字列として直接記述しない。
8. ログとプレイヤーメッセージをインラインに書かない。触れる場合は下記の専門ルールを使う。
9. 公開で外部から呼ばれるメソッドには、引数、戻り値、例外、事前条件を説明する日本語 JavaDoc/KDoc を付ける。
10. 旧方式の色コードの処理にはプラグイン共通定義 `io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil` を使う。プラグインコードで `org.bukkit.ChatColor` を使わない。
11. GUI の共通挙動は各 GUI に重複実装せず共有側へ寄せる。ホットバーの閉じるアイコン / インベントリ切替を使う GUI は `io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutGuiHolder` と `HotbarShortcutClickSupport` を使い、GUI ごとの個別開く/クリック/閉じる分岐を増やさない。
12. 通常の AstralRecord アイテムツールチップでは、共通説明文のカテゴリ表示の右へ ` | <item ID>` を濃い灰色で表示する。それ以外の GUI 名・説明文・メッセージへ内部識別子を出さない。マスタの表示名を使い、解決できない場合は ID 代替ではなく「未登録の素材」等の汎用表示を使う（管理者向け画面を除く）。

## 固定プレイヤーヘッドと Geyser の同期

GUI 等の固定 `PLAYER_HEAD` スキン定数を追加・変更・削除する場合は、[固定プレイヤーヘッド同期](../../../../10_plugin/AstralRecordGeyserExtension/README.md#固定プレイヤーヘッド同期) に従い `BuiltinHeadTextures.java` を同じ作業で同期する。

## 言語の選択

- まず既存ファイルの言語に合わせる。新規ファイルは対象ディレクトリの既存様式に従う。

## ログのルール

ログメッセージ、`LogId`、`logger.properties` を追加または変更するときは次のルールを使う。

1. コードにログテキストを直接書かず、既存のロガーラッパーと `LogId` を使う。
2. `logger.properties` と対応する `LogId` は同時に追加・更新する。
3. 例外をログするときは `Throwable` を保持する。`printStackTrace()` だけや既存 ID と意味重複する新規 ID を避ける。
4. 新規 ID を選ぶ前に `LogId.java`、`logger.properties`、近隣呼び出しを検索し、再利用時も意味とプレースホルダー数が一致することを確認する。
5. プラグインソース/リソースを編集した後は、コミット前に `python .codex/skills/astralrecord-code/scripts/check_plugin_resources.py --repo-root <task-worktree>` を実行し、指摘が残る状態で完了しない。

## プレイヤーメッセージのルール

プレイヤー向けメッセージ、`MsgId`、`player.properties` を追加または変更するときは次のルールを使う。

1. コードにメッセージテキストを直接書かず、`io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService` 経由にする（`AstPlayer.sendMessage(...)` や `Player#sendMessage(...)` の直接呼出、文字列リテラル渡し禁止）。
2. `player.properties` と正本列挙型（`PlayerMsgId.java` / 機能固有 `*MsgId`）を同じパッチで更新する。
3. 色分けされたプレースホルダー直後には `&r` を置いて後続の色を再適用し、マスタ表示文字列は `PlayerMsgResource` / `PlayerMessageService` / `ColorCodeUtil` で正規化する。
4. ゴールド消費後の成功通知は `（消費ゴールド: {0}）` 形式で確定額を引数渡しする。
5. 編集後はログ節のプラグインリソース検証スクリプトを実行する。

## データベース・API・ファイルベースの取り決め

1. [API の探し方](../../../../20_api/AstralRecordApi/README.md) を入口にルート定義・入出力モデル・既存テストから API 契約を確認する。
2. `<task-root>/00_docs/40_Database設計書/` 配下の SQL Server 定義、および `<task-root>/40_filebase/` 配下の YAML とスキーマ定義を確認し、コードと一致させる。
3. テーブル/列やマスタ構造の変更時は設計書・スキーマの更新要否を確認し、API とプラグインの契約変更を片側だけで完了させない。
4. インベントリや装備耐久性などのプレイヤー実行時状態は読み込み済み状態を正本とし、頻繁なパスで API 書き込みをブロックせず保存境界で書き出す。

## プラグインテストの構成検証

`10_plugin/AstralRecord/src/test/**/*`、`10_plugin/AstralRecord/pom.xml`、またはテスト検証スクリプトを変更する場合は、[astralrecord-plugin-test](../../astralrecord-plugin-test/SKILL.md#プラグインテストの構成検証) に従い `validate_plugin_tests.py` を実行する（Shade 出力先の制約により `mvn verify` で代替しない）。

## パーティクル・プレイヤーテレポートのルール

- **パーティクル**: `io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService` と `SharedParticleDefinitions` 経由に統一し、`World#spawnParticle` / `Player#spawnParticle` / `Particle.valueOf` の直接呼出を行わない。反復効果には間隔・点数・閲覧者上限を設け、同一中心の複数点は一括送信する。
- **テレポート**: プレイヤー移動ではテレポート直前の yaw / pitch を保持するため `io.github.maaasu.astralRecord.shared.teleport.PlayerTeleportService`（または委譲先の既存サービスメソッド）を使い、`Player#teleport` / `teleportAsync` を直接呼ばない（エンティティ・表示パケット移動は対象外）。
