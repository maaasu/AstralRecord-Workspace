---
name: astralrecord-prune-codex-worktrees
description: AstralRecord の Codex・Claude のローカル作業ツリーとブランチを監査し、develop 取り込み済みで整理可能な項目をドライラン既定で確認する。管理ファイルの更新、古い作業ツリー・メタデータの整理、Windows での日次実行の設定に使う。
---

# AstralRecord 作業ツリーの整理

## 対象範囲

ローカルの `codex/*` と `claude/*` が既定の対象ブランチです（`--prefix` で変更・複数指定可）。`--repo` の既定はスクリプトを置いたリポジトリで、リンクされた作業ツリーからも `git worktree list --porcelain` 先頭の `<repo-root>` を基準に走査先を決めます。

| 種類 | 既定の場所 | 引数 |
|:--|:--|:--|
| 所有ルート | `<worktrees-root>`（`<repo-root>` 隣の `AstralRecord-Worktrees`） | `--worktree-root`（複数指定可） |
| Claude アプリ | `<repo-root>\.claude\worktrees` | `--claude-root` |
| Codex アプリ | `%USERPROFILE%\.codex\worktrees` | `--codex-app-root` |

所有ルートと Claude ルートの未登録ディレクトリは監査に表示します。Codex アプリのルートでは登録済みの作業ツリーを扱います。

## 監査と削除

既定はドライラン（試行）で候補と保持理由を表示します。ユーザーが実行を指定した場合のみ `--execute` を使います。

```powershell
python "<repo-root>\.codex\skills\astralrecord-prune-codex-worktrees\scripts\prune_codex_worktrees.py"
```

状態分類（`REMOVABLE_*` / `RECENT_WORKTREE` / `LOCKED_WORKTREE` / `APP_POOL_WORKTREE` / `NON_MANAGED_WORKTREE` 等）と管理ファイル（`<management-file>`）の定義は [作業ツリー管理](../astralrecord-git-worktree-develop/references/worktree-management.md#状態分類) を正本とします。

- メインワークスペース、`--repo` 作業ツリー、カレントディレクトリや別作業ツリーを含む作業ツリーは保護します。
- 最終活動時刻は作業ツリー自身と Git 管理ディレクトリ内 `HEAD` / `index` / `logs/HEAD` / `ORIG_HEAD` / `FETCH_HEAD` の最新更新時刻で、`--min-idle-days` の既定は 7 日（小数指定可）です。
- Codex アプリの作業ツリー削除時は空になった 4 桁 16 進数名の親ディレクトリも削除します。作業ツリー削除後、取り込み済みかつ未接続・detached HEAD 未参照の対象ブランチを `git branch -d` で削除します。
- ローカル `develop` がない場合は停止します（終了コード: `0`=成功、`1`=一部削除失敗、`2`=前提条件・監査停止）。
- `--write-management` で `<management-file>`（既定 `<worktrees-root>\WORKTREE_MANAGEMENT.md`、`--management-file` で上書き可）を更新し、`## 手動メモ` を保持します。

## 日次実行

メインワークスペースの `60_tool\dev\worktree-cleanup\cleanup.bat` は `--execute --write-management` で実行し、ログを `<worktrees-root>\_logs\worktree-cleanup-latest.log` へ上書きします。タスク登録先 `\AstralRecord\WorktreeCleanup`（既定 12:30・ログオン中実行）の管理は以下を使用します。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\60_tool\dev\worktree-cleanup\Register-WorktreeCleanupTask.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\60_tool\dev\worktree-cleanup\Register-WorktreeCleanupTask.ps1 -Time '13:00'
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\60_tool\dev\worktree-cleanup\Register-WorktreeCleanupTask.ps1 -Unregister
```

## 他スキルとの関係

個別の作業ツリーの準備・完了処理は `$astralrecord-git-worktree-develop`、リモートブランチやリベース前の取り込み判定は [取り込み済み枝の安全な整理](../astralrecord-git-worktree-develop/references/integrated-branch-cleanup.md) を参照してください。報告には、試行／実行の区分、削除候補または削除・失敗結果、保持理由、管理ファイルの更新状況を含めます。
