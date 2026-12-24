# AstralRecord Monorepo Guide

まず依頼が **質問・診断** か **変更を伴う作業** かを判定する。どちらの場合も、作業内容に合う資料とスキルを [開発ルールの案内表](00_docs/10_開発ルール/README.md) で確認してから進める（企画の案出しや名前の提案のような差分のない相談も含む）。各プロジェクトの入口はルート [README.md](README.md) のプロジェクト一覧から参照する。

- AI ツール名の記載は現在使用する Codex と Claude Code に限る。ほかの AI もこの `AGENTS.md` の共有ルールに従う。
- ルール・設計判断の置き場所は [資料の書き方](00_docs/10_開発ルール/資料/資料の書き方.md#置き場所) に従う。`AGENTS.md` にはどの作業でも常に守ることだけを書き、特定の作業でだけ必要なルールは案内表から辿れる資料へ置く。
- Minecraft ゲームサーバーは [`05_minestom/`](05_minestom/README.md) を主系統とし、新規機能・修正・テストはここで行う。`10_plugin/AstralRecord/`（旧 Paper 版）は廃止対象であり、仕様照合・移行・切り戻しのみに使う。

## 回答・説明方針

- 原因説明・修正案・完了報告では、まず「実際にゲーム（Dev / Prod）・Web・ツールを操作したときに何が起きるか、どう変わるか」を平易な日本語で伝える。
- 関数名・エンドポイント名・DB 列名・状態名などの専門用語だけで説明を済ませない。技術的な詳細やコード上の根拠が必要な場合は、体験ベースの説明のあとに補足として簡潔に添える。
- 方針や選択肢を提示するときは、内部実装の違いではなく「それぞれを選んだ場合にプレイ体験・運用・今後の作業がどう変わるか」が判断できるように書く。
- 質問・確認事項と作業依頼が同時にあるときは、作業完了まで待たせず、先に本題の回答や要点を伝えてから作業（作業ツリー作成・編集・レビュー等）を進める。

## 実機操作

実機作業のときだけ必要な内容だが、取り違えると本番に影響するため安全上の例外としてここに置く。

- 実機の確認や配置が必要な場合だけ [APP-01 / MC-01 / DEV-01 配置メモ](60_tool/dev/control-deploy/APP-01-MC-01-DEV-01.md) を参照し、アクセスできなければローカルで継続する。`DEV-01` から `ssh app-01` / `ssh mc-01` で管理者権限コマンドを実行できる（[SSH セットアップ](60_tool/dev/control-deploy/SSH-SETUP.md)）。Dev は `AstralRecordApiDev` / `MasterDataDB_Dev` へ分離済み。
- 実機に対する破壊的操作（ファイル削除・サービス再起動・DB 変更・設定上書き等）は、対象と影響を明示してユーザーの承認を得てから実行する。

## 変更と Git

- 資料・画面・コードは既存の規約と同種の例に揃える。改善案は理由と適用範囲を示してユーザーの承認を得てから反映する。
- 現行動作の根拠は、各プロジェクトのコード・テスト・設定と共有マスターから直接確認する。
- 質問・説明・診断・読み取り専用レビューは、変更・commit・build を伴わない限り worktree を作らない。
- 差分を作る作業は原則 `$astralrecord-code-version-commit-develop` を入口とし、ローカルの専用作業ツリー（branch / git worktree）で実装・検証してローカル `develop` に反映する。既存 task worktree の差分 commit のみなら `$astralrecord-commit-current-diff` を使う。
  - 例外: 指定 filebase の単一ライター直接更新は `$astralrecord-master-data-create-direct` の適用条件を確認する。
- **メイン作業ツリーを汚さない**: 差分を伴う作業は、変更着手前に必ず専用ブランチと `C:\AstralRecord-Worktrees\<task-slug>` の worktree（リポジトリ内 `.worktrees/` は使わない）を作成する。途中で失敗・中断・ツール不足が起きても、メイン作業ツリー（`develop`）へ未コミット差分を残さず、必ずその worktree 上で停止して状態を報告する。
- **マージ規則**: ブランチを `develop` に取り込むときは、最新 `develop` へリベースしてから **必ず `git merge --no-ff` でマージコミットを残す**（`--ff-only`・squash 禁止。例外はユーザー明示時のみ）。
- 並列編集では task ごとに専用 branch / git worktree を使い、作業ツリーを共有しない。
- 無関係な未コミット差分だけを理由に停止せず、内容とステージ状態を保持して [Git スキルの分離・競合確認](.codex/skills/astralrecord-git-worktree-develop/references/unrelated-changes.md) に従う。
- リポジトリ内の資料・スクリプトは `git rev-parse --show-toplevel` から解決し、既存資料の Windows 固定パスは同一リポジトリ内に限り作業ルートへ読み替える。

## Skill・サブエージェント方針

- Skill は `.codex/skills/README.md` で候補を絞り、対象 `SKILL.md` と必要な参照だけを読む（無関係な資料を先読みしない）。
- 統合入口を使う変更では分類後に対象 worker を読む（`.codex/skills` 変更は `$skill-creator`、レビュー修正は対応する fix skill）。`$astralrecord-code-version-commit-develop/references/task-routing.md` は差分あり作業でのみ読む。
- レビュー・build・test・Git・filebase 検証の詳細は各 skill を正本とし、ここへ重複記載しない。
- 独立して進められる調査・実装・レビューはサブエージェントを活用し、所有ファイルと担当範囲を明示する。前提共有や統合で品質を損なう場合は理由を示してメインエージェントが担当する。

## 文字コード

- PowerShell で UTF-8 を読むときは `Get-Content -Raw -Encoding UTF8 -LiteralPath '<absolute-path>'`、`Select-String` でも `-Encoding UTF8` を指定する。
- 既存ファイルを文字コード変換目的だけで再保存しない。
