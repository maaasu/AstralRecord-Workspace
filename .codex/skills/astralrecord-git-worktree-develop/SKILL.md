---
name: astralrecord-git-worktree-develop
description: AstralRecord ワークスペースの Git 運用専用スキル。ブランチ／Git 作業ツリーの作成、作業ツリーのコミット、develop へのリベース／マージ（常にマージコミットを残す）、成功時のブランチ／作業ツリー整理、作業ツリー管理コンテンツ更新が明示された場合に使う。実装修正や Filebase 作成を含む通常依頼は統合入口 `$astralrecord-code-version-commit-develop` を優先し、このスキルはその準備／完了処理の下位手順として使う。旧 Paper 版の版番号は、その更新が明示された場合に完了処理で扱う。
---

# AstralRecord Git 作業ツリー運用

## 基本ルール

`develop` へ直接実装しない。作業ごとに `codex/<task-slug>` ブランチと専用 git 作業ツリー（`<worktrees-root>/<task-slug>`）で作業し、最新ローカル `develop` へリベースしてから **必ず `git merge --no-ff` でマージコミットを残す**。無関係な未コミット差分は内容とステージ状態を保持して続行し、[分離・競合確認](references/unrelated-changes.md) に従う（差分が残る元の作業ツリーではリベースせず統合作業ツリーを使う）。

コミット形式は `COMMIT_RULES.md`、作業ツリー管理ファイル（`<management-file>`）と状態分類は [作業ツリー管理](references/worktree-management.md)、取り込み済み枝の整理は [取り込み済み枝の安全な整理](references/integrated-branch-cleanup.md) を正本とする。蓄積した過去ブランチ／作業ツリーの一括整理は `$astralrecord-prune-codex-worktrees` へ引き継ぐ。

## 対応モード

- **準備モード**（`prepare` / `start` / `create branch` / `create worktree`）: ローカル `develop` HEAD を基点に `codex/<task-slug>` と `<worktrees-root>/<task-slug>` を作成し、`<management-file>` を更新して報告する。
- **完了処理モード**（`commit` / `merge` / `finalize` / `close task` / `cleanup`）: 既存作業ツリーで必要なら範囲限定コミット → リベース → 必要再検証 → `git merge --no-ff` → 後片付け → `<management-file>` 更新を行う。

## 手順

1. `git rev-parse --show-toplevel` で作業ルートを解決し、`AGENTS.md`・`COMMIT_RULES.md`・[作業ツリー管理](references/worktree-management.md) を確認する。
2. `git status --short --branch` と `git worktree list` で状態を確認し、小文字 ASCII・数字・ハイフンの短い `<task-slug>`（既定 `codex/<task-slug>`）を決める。
3. **準備モード**:
   - メインワークスペースが `develop` 上にあること、対象ブランチ・作業ツリーが未存在であることを確認する（再利用明示時を除く）。別ブランチの暗黙フェッチ／切替はしない。
   - ブランチと作業ツリーを作成し、`--write-management` で `<management-file>` を再生成して報告する。
4. **完了処理モード**:
   - 作業ツリーが `develop` 以外の専用作業ブランチにあることを確認し、`git status --porcelain=v1 -uall`・`git diff --stat`・対象パスの `git diff` を確認する。
   - **コミット判定**:
     - 未コミットの作業ファイルがある場合: 対象外ステージ済み変更があれば一時インデックスで分離し、`python <worktree-root>\.codex\skills\astralrecord-git-worktree-develop\scripts\commit_candidate_audit.py <worktree-root>` を実行 → 明示パスのみでステージ（`git add .` / `-A` 禁止）→ `git diff --cached --stat`・`git diff --cached --check`・`python <worktree-root>\.codex\skills\astralrecord-git-worktree-develop\scripts\staged_mojibake_check.py <worktree-root>` → `COMMIT_RULES.md` に沿ってコミットする。
     - 未コミット差分がなく、ローカル `develop` へ取り込み済みと [安全な整理](references/integrated-branch-cleanup.md#削除前の確認) で確認できる場合はコミット・リベース・マージを省略し、後片付けへ進む。
     - それ以外は `develop..HEAD` に作業コミットが 1 件以上あり、全コミットが要求範囲に属することを確認する（無関係・複数範囲の先行コミットがあれば停止）。
   - **リベースと再検証**: ローカル `develop` へリベースする。
     - 変更パスや契約・テストと交差する取り込み元変更が入った場合は、対象検証と品質ゲートを再確認する（修正が生じたら別コミットにする）。
     - `40_filebase` の YAML を変更した場合はマージ前に再検証する：変更 YAML の再解析、全 `40_filebase/**/*.yml` の ID 重複走査、変更参照の解決、[作成時チェックリスト](../../../40_filebase/docs/作成時チェックリスト.md) と対象スキーマの照合。失敗・曖昧時は保持して停止。
     - 旧 Paper 成果物の版番号更新が明示された場合は、リベース済み作業ツリーで `$astralrecord-plugin-version` により `10_plugin/AstralRecord/pom.xml` を別コミットにする。
   - **マージ**: [分離・競合確認](references/unrelated-changes.md) のマージ前チェックを通し、対象外差分を保持したまま `git merge --no-ff` でローカル `develop` へマージする（操作後も対象外差分とステージ状態を確認）。
   - **後片付けと管理更新**: [取り込み済み枝の安全な整理](references/integrated-branch-cleanup.md) に従いローカル作業ツリー・ブランチと成果枝を整理し、成功・失敗・保持のいずれの場合も `--write-management` で `<management-file>` を再生成する。
5. **競合・検証失敗・版番号更新失敗時**: 直ちに停止し、ブランチ・作業ツリーを削除せず `<management-file>` を再生成して、停止要因ファイルと状態を報告する。

## 安全確認（該当時は Git 変更前に停止）

- 準備モードでメインワークスペースが `develop` 上にない／対象ブランチ・作業ツリーが既存（再利用未明示）。
- 完了処理モードを `develop` から起動している／未コミット差分もなく `develop..HEAD` も空（未取り込み）。
- `develop` の未コミット差分がマージ対象パスと重なる、または選択ファイル内の無関係差分を安全に分離できない。
- リベース・マージ競合、Filebase 再検証の失敗・ID 重複・未解決参照、または依頼された版番号更新の未完了。

## 作業ツリーの規約と整理のルール

- パス読み替え: `<repo-root>/<relative-path>` → `<worktrees-root>/<task-slug>/<relative-path>`。
- コミット対象は依頼範囲のみ（ビルド出力・IDE/環境設定・秘密情報・ログ・無関係変更は除外）。誤ステージした対象外だけ `git restore --staged -- <path>` で外す。
- 次のすべてを満たす場合、完了報告前に作業ツリーと作業ブランチを削除する（未削除が残る間は完全完了と報告しない）：①ローカル `develop` 取り込み確認済み、②ユーザー保持指定なし、③未コミット差分なし（対象外差分を保持する元作業ツリーは分離手順に従い保持）。
- 競合・検証失敗・ユーザー保持依頼・対象外差分保持・版番号未完了時は保持し、`<management-file>` の `DIRTY_WORKTREE` / `UNMERGED_*` / `DETACHED_WORKTREE` / `UNREGISTERED_PATH` / `NON_GIT_DIRECTORY` を最終報告へ含める。

## 報告形式

結果は日本語で記載する。

```markdown
## Git結果
- <準備 / 完了処理の実施内容>

## ブランチ / 作業ツリー
- `branch`: <branch-name>
- `worktree`: <absolute-path>

## コミット結果
- `<commit-hash>`: <要点> / 未実施

## Filebase再検証結果
- 対象: なし / <変更カテゴリ・パス>（YAML・ID重複・参照: 成功 / 失敗 / 未実施）

## バージョン更新結果
- 実施: はい / いいえ（<旧版 -> 新版> / 不要 / 失敗）

## マージ結果
- `rebase`: 成功 / 失敗 / 未実施 / `develop merge`: 成功 / 失敗 / 未実施

## 後片付けの結果
- `worktree`: 削除 / 保持 / `branch`: 削除 / 保持

## 作業ツリー管理
- `management_file`: <management-file> / 更新: はい / いいえ / 残った確認項目: なし / <項目>

## 残事項
- なし / <停止理由や手動対応事項>
```
