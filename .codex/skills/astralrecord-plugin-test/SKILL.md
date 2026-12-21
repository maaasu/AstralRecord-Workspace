---
name: astralrecord-plugin-test
description: 移行元の旧 Paper 版 `10_plugin/AstralRecord` について、旧版の挙動照合や再現を目的に明示された作業で使う。既存の JUnit、使い捨て診断、隔離した Purpur/Paper サーバーを扱う。
---

# AstralRecord 旧 Paper 版のテスト

## 基本ルール

移行で旧版のテストや再現が明示された場合に `10_plugin/AstralRecord` のテストと検証基盤を扱う。Minestom のテストは [Minestom の検証手順](../astralrecord-code/references/minestom-code.md#検証) を使う。作業開始時に `git rev-parse --show-toplevel` で `<task-root>` を解決し、以降の参照・スクリプトは同じ `<task-root>` から読む（実サーバーの外部配置先のみ `scripts/dev-server.config.json` を正本とする）。

## 必須コンテキスト

1. `<task-root>\AGENTS.md`
2. `<task-root>\10_plugin\AstralRecord\LEGACY_GUIDE.md`
3. `<task-root>\.codex\skills\astralrecord-code\references\plugin-code.md`
4. `<task-root>\10_plugin\AstralRecord\scripts\dev-server.config.json`

## 恒久テストの範囲と本番マスタの扱い

- **恒久テスト対象**: コンテンツ非依存で複数機能から再利用される共通ロジック（純粋計算・正規化・状態遷移・不変条件・冪等性・補償・データ保全・権限境界）で、疑似サーバーなしに決定的に検証できるもののみ。
- **恒久テスト禁止**: 個別スキル・モブ・ボス・アイテム・クエストの固有ロジック・倍率・数値・ID 一覧、表示文言・GUI 配置・アイコン・演出・視認性。新規コンテンツ変更の恒久テスト追加は原則 0 件とする。
- **本番 Filebase 非参照**: JUnit・一時疑似サーバーテストから本番 `<task-root>\40_filebase` を読み込まない（最小固定データ・`@TempDir`・テストダブルを使用）。
- **MockBukkit 等の疑似サーバー**: 後述の一時テスト（`AdHoc<目的>Test` / `<目的>OneShotTest`）のみに限定し、確認後に source・support・POM 依存をすべて削除する。

## 検証層の選定と手順

1. **検証目的と層を決める**:
   - 純ロジックの不変条件 → `JUnit`（`src/test/java/...` に本体と同パッケージ、1 メソッド 1 挙動、定型 Javadoc 不要）
   - Bukkit 境界の一度限りの再現 → 一時テスト（`MockBukkit`）
   - Purpur / Paper 固有 API・Pathfinder → 一時サーバースクリプト（`10_plugin/AstralRecord/scripts/`、`-NoStart` で準備確認）
   - ProtocolLib・実構成・プロキシ含む統合 → 動作サーバー複製（`-UseLiveServerClone` / `-RefreshLiveServerClone`、`velocityEnabled: true` 時は `paper-global.yml` 等を再生成しない）
   - 見た目・操作感 → 実クライアント確認を残す
2. **実行と清掃**: 対象テスト → 下記の構成検証 → `mvn -q test` の順で実行する。

## プラグインテストの構成検証

`10_plugin/AstralRecord/src/test/**/*`、`10_plugin/AstralRecord/pom.xml`、または検証スクリプトを変更した場合は、最終の Maven テスト前とレビュー引き渡し前にリポジトリルートから実行する（Shade 出力先制約のため `mvn verify` で代替しない）。

```text
python .codex/skills/astralrecord-plugin-test/scripts/validate_plugin_tests.py
```

- Maven Surefire 既定命名（`Test*` / `*Test` / `*Tests` / `*TestCase`）を守り、`@Disabled` / `@Ignore` / 条件付きスキップアノテーション / Kotlin 別名 / `pom.xml` の独自除外・スキップ設定でテストを回避しない。
- 一時テスト・MockBukkit の source・support・POM 依存を最終差分から完全に除去する。

## 一時テストのライフサイクル

一度限りの診断は `AdHoc<目的>Test` または `<目的>OneShotTest` として追加し、次の順序で完了する（`@Disabled` や改名による温存は禁止）：

1. 一時テスト（必要なら疑似サーバーの support と POM 依存も）を追加する。
2. `mvn -q -Dtest=<一時テストClass名> test` で対象クラスが検出・実行されたことを確認し、結果を取り込む（恒久適格なら通常名へ書き直す）。
3. 追加した一時テストおよび疑似サーバーの support・POM 依存をすべて削除し、`git status --short` で残留なしを確認する。
4. `python .codex/skills/astralrecord-plugin-test/scripts/validate_plugin_tests.py` と `mvn -q test` を実行する。

## パケット統合自動テスト

ProtocolLib やパケット表示の実動作を調べる場合は、一時検証用プラグインまたは明示コマンド（例: `/featureprobe <player>`）で `PacketAdapter`（`ListenerPriority.MONITOR`）を登録し、機能名付きログ接頭辞（例: `SKILLTREE_PACKET`）で `logs/latest.log` へ記録する。

オフライン認証の接続代替としてパケットテストボットを利用できる（クライアント目視確認の代替ではない）。

```text
powershell -NoProfile -ExecutionPolicy Bypass -File <task-root>\10_plugin\AstralRecord\scripts\run-packet-test-bot.ps1 -HostName localhost -Port 25578 -Username CodexPacketBot -StaySeconds 20 -ExpectLogPattern "SKILLTREE_PACKET"
```

## 報告形式

結果は日本語で記載する。

```markdown
## 実施結果
- <追加したテストやスクリプト>

## 実装ファイル
- `<path>`: <役割>

## 実行コマンド
- `<command>`: 成功 / 失敗 / 未実行

## 残課題
- なし / <恒久JUnitでは扱えず、一時診断または実サーバ確認が必要な点>
```
