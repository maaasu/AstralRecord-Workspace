# AstralRecord Monorepo Guide

まず依頼が質問・診断か、変更を伴う作業かを判定し、下の実行ルールで入口を選んでください。対象プロジェクトと読む資料は [AIパーソナライズの索引](00_docs/10_AIパーソナライズ/README.md) の「プロジェクト別の作業ルール」から選びます。

AI ツール名の記載は現在使用する Codex と Claude Code に限ります。ほかの AI を使う場合も、この `AGENTS.md` から同じ共有ルールを参照します。機能別の作業指示と継続する判断は AIパーソナライズの対象領域に集約し、`AGENTS.md` と `CLAUDE.md` の新規配置はルートに限ります。

Minecraft ゲームサーバーは [`05_minestom/`](05_minestom/README.md) を主系統とし、新規機能・修正・テストはここで行います。`10_plugin/AstralRecord/` の Paper 版は廃止対象です。既存機能・保存契約の照合、データ移行、切り戻しに使います。未移植の機能と本番切替の条件は [Paper 移行台帳](05_minestom/PAPER_MIGRATION.md) で確認します。

## 実行ルール

- 資料・画面・コードは既存の規約と同種の例に揃える。改善案は理由と適用範囲を示してユーザーの承認を得てから、対象の新規・既存箇所と規約・見本に反映する。
- 質問、説明、診断、読み取り専用レビューは、変更・commit・buildを伴わない限り worktree を作らない。
- 差分を作る実装・設計書・filebase・skill変更は、原則 `$astralrecord-code-version-commit-develop` を入口にする。既存 task worktree の差分commitだけなら `$astralrecord-commit-current-diff` を使う。
- 通常の変更はローカルの専用作業ツリーで実装・検証し、統合入口に従ってローカル `develop` に反映する。
- リポジトリ内の資料・スクリプトは、各工程で `git rev-parse --show-toplevel` が返す作業ルートから解決する。既存資料の Windows 固定パスは、そのリポジトリ内を指す場合に限り作業ルートに読み替える。外部配置先は実行環境の設定を使う。
- 例外として、指定filebaseを明示的な単一ライター作業で直接更新する場合は `$astralrecord-master-data-create-direct` の適用条件を確認する。コード変更・複数project変更・並列編集や、branch/worktree/merge方式の指定がある場合は統合入口を使う。
- **ブランチを `develop` にマージするときは、必ず `git merge --no-ff` でマージコミットを残す。** 早送り（`--ff-only`）マージ、squash、ブランチの履歴を消す取り込みは使わない。リベースでブランチを最新の `develop` に揃えてからマージコミットを作る。この規則は全ブランチ・全スキルに共通で、例外はユーザーが明示した場合だけ。
- 並列編集では task ごとに専用 branch / git worktree を使う。worktreeを省略するために同じ作業ツリーを共有してはいけない。
- 無関係な未コミット差分だけを理由にコミット・マージを停止しない。対象外の内容とステージ状態を保持し、[Git スキルの分離・競合確認](.codex/skills/astralrecord-git-worktree-develop/references/unrelated-changes.md)に従う。
- skillを使うときは `.codex/skills/README.md` のカタログで候補を絞り、対象 `SKILL.md` と必要な参照だけを読む。無関係なskill、プロジェクトガイド、参照資料を先読みしない。
- 詳細なレビュー、build、test、Git、filebase検証の規則は各skillを正本とする。ここに重複して書かない。
- 参考用・確認用のプレビューには、背景や合成素材を含め、画像生成AIを使わない。対象の実素材や描画定義を使ってレンダリングするか、再現した実行環境でキャプチャを取得し、どちらで作成したかを明記する。
- 実行環境や配置先が必要な場合だけ `\\DEVICE_SERVER\server` を確認し、アクセスできなければローカルで継続する。

## AIが引き継ぐ方針と判断

実装・レビュー・修正では、[AIパーソナライズの索引](00_docs/10_AIパーソナライズ/README.md) の読む場面から、今回の対象・操作に関係するメモだけを選んで読む。継続する要望や判断理由を記録・整理するときは [記録と整理](00_docs/10_AIパーソナライズ/記録と整理.md) を確認し、対象領域のメモと索引を関連する変更と一緒に整える。

## サブエージェント利用方針

- ルートの `AGENTS.md`、対象プロジェクトの `Read Next`、担当スキルを確認したら、独立して進められる作業を判断し、必要なサブエージェントを起動する。前提の共有や成果物の統合が難しく品質を損なう場合は、理由を進捗報告に示してメインエージェントが担当する。
- 独立した担当は [サブエージェントの選び方](00_docs/10_AIパーソナライズ/共通/サブエージェントの選び方.md) に従って選ぶ。
- 委譲時は担当範囲と所有ファイルを明示する。編集担当はファイル単位で分け、メインエージェントは結果の統合と最終確認を行う。レビューなど、差分ができてから着手できる担当はその時点で起動する。
- Skill にサブエージェントの起動条件や分担がある場合は、その規則を優先する。

## 文字コード

- PowerShellでUTF-8を読むときは `Get-Content -Raw -Encoding UTF8 -LiteralPath '<absolute-path>'` を使う。
- `Select-String` でも `-Encoding UTF8` を指定する。
- 既存ファイルを文字コード変換目的で再保存しない。

## Skillの選択

- 統合入口を使う変更では、そこで分類した後に対象workerを読む。`.codex/skills` の変更は `$skill-creator`、レビュー指摘の修正は対応するfix skillを使う。
- `$astralrecord-code-version-commit-develop/references/task-routing.md` は統合入口を使う変更でだけ読む。差分のない質問・説明・診断・読み取り専用レビューでは読まない。
