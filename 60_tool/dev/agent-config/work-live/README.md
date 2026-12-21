# 作業ライブ

Claude と Codex のローカル会話記録を読み取り、誰が誰に何を依頼したかをブラウザーで可視化するツールです（ローカル完結・API クレジット消費なし）。

## 起動と停止

Windows PowerShell 5.1 と Node.js 24 以上を使います。リポジトリルートから実行します。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\60_tool\dev\agent-config\work-live\start.ps1
```

- 既定ではバックグラウンド起動し `http://127.0.0.1:5490` を待ち受けます（接続先は `127.0.0.1` 限定）。
- オプション: `-Open`（初回起動時のみブラウザーを開く）、`-Foreground`（フォアグラウンド実行、`Ctrl+C` で停止）、`-Stop`（起動中インスタンス停止）、`-Port <番号>`（または環境変数 `WORK_LIVE_PORT`、`-Port` 優先）。
- ログと PID は `%LOCALAPPDATA%\work-live\`（`server.log` / `server-error.log` / `server.pid`）に保存します。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\60_tool\dev\agent-config\work-live\start.ps1 -Stop
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\60_tool\dev\agent-config\work-live\start.ps1 -Port 5491
```

## 情報源と表示仕様

| 情報源 | 読み取る内容 |
|---|---|
| `~/.codex/sessions/YYYY/MM/DD/rollout-*.jsonl`、`~/.codex/session_index.jsonl` | 今日・昨日の依頼・操作、スレッド名 |
| `~/.claude/projects/<プロジェクト>/<sessionId>.jsonl`、`custom-title.json`、`subagents/agent-*.jsonl` | 入力、ツール呼び出し、サブエージェント依頼・結果、セッション名 |
| `~/.claude/sessions/<pid>.json` | ローカルセッションの起動状態・作業フォルダ・セッション ID 対応 |

- 監視間隔は Codex 2 秒・Claude 4 秒・画面更新 2 秒です。最後の動きから 3 分経過した未終了依頼は「応答なし」として扱います。
- 保持上限: 依頼 30 件・依頼文 20,000 字・実行内容 60 件（各 4,000 字）・長行 256 KiB 超省略。
- Claude の Bash / PowerShell から起動された `codex exec` / `codex review` は、依頼文・作業フォルダ・時刻から照合して 1 本の依頼フローへ統合します。クラウドセッションは対象外です。

## 開発時の確認

```powershell
npx -y -p typescript@5.8.3 tsc -p 60_tool/dev/agent-config/work-live --noEmit
node --test 60_tool/dev/agent-config/work-live/tests/
```
