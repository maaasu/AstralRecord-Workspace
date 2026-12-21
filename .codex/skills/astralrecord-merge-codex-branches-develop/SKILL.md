---
name: astralrecord-merge-codex-branches-develop
description: AstralRecord ワークスペースのローカル `codex/*` ブランチを監査し、早送り可能なブランチだけをローカル `develop` へ順次マージし、各マージでマージコミットを残す。マージの監査・実行後に作業ツリー管理コンテンツを更新し、残ったブランチ／作業ツリーがマージ済みの整理待ちか未マージの対応待ちか分かるようにする。複数の Codex 作業ブランチをまとめて確認・取り込みしたい場合、実行前にマージ可能性を確認したい場合、成功したローカルブランチだけを任意で削除したい場合に使う。フェッチ、プル、プッシュ、リモート追跡ブランチのマージは行わない。
---

# AstralRecord Codex ブランチの develop 反映

## 基本ルール

名前が `codex/` で始まるローカルブランチ（`refs/heads/codex/*`）だけをローカル `develop` にマージする。フェッチ、プル、プッシュ、手動コミット、リモート追跡ブランチのマージは行わない。

無関係な未コミット差分は内容とステージ状態を保持して続行する。[分離・競合確認](../astralrecord-git-worktree-develop/references/unrelated-changes.md) に従い、スクリプトは切り替え先・マージ先とのパス重複を変更前に検査する。

既定は試行監査とし、ユーザーが実行またはマージ適用を明示した場合だけ実際のマージを行う。`<repo-root>`・`<worktrees-root>`・`<management-file>` および状態分類は [作業ツリー管理](../astralrecord-git-worktree-develop/references/worktree-management.md) を正本とする。

## 対象範囲

- 対象リポジトリ: `<repo-root>`（`git rev-parse --show-toplevel` またはメインワークスペース）
- 候補ブランチ: `refs/heads/codex/*`
- 既定で除外: `origin/codex/*` 等のリモート追跡ブランチ、`codex/` 外のブランチ、すでに `develop` 取り込み済みのブランチ、現在の `develop` 先端へ早送りできないブランチ

## 手順

1. `<repo-root>/AGENTS.md` と [作業ツリー管理](../astralrecord-git-worktree-develop/references/worktree-management.md) を読む。
2. `git status --short --branch`、`git worktree list`、`git branch --list "codex/*"` を確認する。
3. 試行監査を実行する。

```powershell
python "<repo-root>\.codex\skills\astralrecord-merge-codex-branches-develop\scripts\merge_codex_branches.py" --repo "<repo-root>"
```

4. 監査後に [更新タイミング](../astralrecord-git-worktree-develop/references/worktree-management.md#更新タイミング) に従い `<management-file>` を更新する。
5. 出力を確認する（`MERGEABLE`: 模擬実行した `develop` 順序に早送り可、`ALREADY_MERGED`: 取り込み済み、`NON_FAST_FORWARD`: 分岐済みで既定対象外）。
6. ユーザーが実マージを要求し、受け入れられない `NON_FAST_FORWARD` 項目がない場合だけ `--execute`（不要枝の削除も明示された場合のみ `--delete-merged`）を実行する。

```powershell
python "<repo-root>\.codex\skills\astralrecord-merge-codex-branches-develop\scripts\merge_codex_branches.py" --repo "<repo-root>" --execute
python "<repo-root>\.codex\skills\astralrecord-merge-codex-branches-develop\scripts\merge_codex_branches.py" --repo "<repo-root>" --execute --delete-merged
```

7. 実行または早期停止の後に `<management-file>` を再更新する。

今回の通常作業の枝は [Git 完了処理](../astralrecord-git-worktree-develop/SKILL.md#作業ツリーの規約と整理のルール) で整理し、GitHub 枝やリベース前の旧枝は [安全な整理](../astralrecord-git-worktree-develop/references/integrated-branch-cleanup.md) で個別に検証する。一括削除前に [削除前の確認](../astralrecord-git-worktree-develop/references/integrated-branch-cleanup.md#削除前の確認) を行い、PR・依存・保持指定や未確認候補が混在する場合は一括削除を使わない。

## 安全確認

次のいずれかに該当する場合は Git 状態を変更する前に停止する。

- 未コミット差分が切り替え・マージによる変更パスと重なる、競合している、または無関係と判断できず安全に保持できない。
- ローカル `develop` が存在しない、または対象外の内容とステージ状態を保持したまま `develop` へ切り替えできない。
- `NON_FAST_FORWARD` ブランチがあり、ユーザーがスキップを明示していない。
- マージコマンドが失敗する。

## 早送りできない場合の扱い

マージコミットは必ず残す（`git merge --no-ff`）。`NON_FAST_FORWARD` ブランチはブランチ名を報告し、`$astralrecord-git-worktree-develop` での個別リベース／完了処理、または `--skip-non-ff` での部分マージを案内する（部分マージはユーザー明示時のみ）。

```powershell
python "<repo-root>\.codex\skills\astralrecord-merge-codex-branches-develop\scripts\merge_codex_branches.py" --repo "<repo-root>" --execute --skip-non-ff
```

本スキルは作業ツリーを削除しない。マージ後に残る作業ツリーの整理は `$astralrecord-prune-codex-worktrees` を案内する。

## 報告形式

結果は日本語で記載する。

```markdown
## マージ監査結果
- `repo`: <repo-root>
- `mode`: 試行 / 実行
- `develop`: <コミット>

## ブランチ結果
- `MERGEABLE`: <branches>
- `ALREADY_MERGED`: <branches>
- `NON_FAST_FORWARD`: <branches>
- `MERGED`: <branches, 実行 only>
- `DELETED`: <branches, 後片付け only>

## 作業ツリー管理
- `management_file`: <management-file>
- 更新: はい / いいえ
- 残った確認項目: なし / <カテゴリ + ブランチ/パス>

## 停止理由
- none / <理由>

## 次の対応
- なし / <リベース、個別完了処理、再実行など>
```
