# AstralRecordControl

Minecraft 本体・既存 AstralRecordWeb / API・SQL Server が停止していてもログイン・運転できる独立管理系です（.NET 10 / Windows x64）。
設計・実装時の制約は [作業ルール](WORKING_RULES.md)、実機への導入・更新は [Control 導入手順](../../60_tool/dev/control-deploy/README.md) と [共通 gate 手順](../../60_tool/dev/control-gate/README.md) を参照してください。

## プロジェクト構成

| 配置 | 責務 |
|---|---|
| `src/AstralRecordControl.Contracts` | protocol v1、厳密 JSON、inventory / operation / gate DTO と検証 |
| `src/AstralRecordControl.Web` | Owner 認証・CLI 資格情報、台帳、予約と操作、画面・ログ・監視・通知 |
| `src/AstralRecordControl.Cli` | 停止中 Owner 管理、初回ログイン保持、Agent 登録、gate、ローカル Runner 点検・復旧 |
| `src/AstralRecordControl.Agent` | Web への outbound 接続（HTTPS/WSS）、Inbox/Outbox、Runner IPC、設定/操作照合、監視・予約 |
| `src/AstralRecordControl.Runner` | ローカル設定・hold・実行台帳、プロセス所有、ログ、ACL 付き named pipe |
| `tests` | 一時 SQLite / HTTP / IPC を使う境界・状態・永続化検証 |
| `../../60_tool/dev/control-deploy` | Windows 向け publish・サービス登録・配布前検査・Web/Agent/Runner 更新 |

## ビルドとテスト

.NET 10 SDK を用意し、このディレクトリ（`30_web/AstralRecordControl/`）で実行します。テスト用 `Testing` 環境は自動テスト専用です。

```powershell
dotnet test AstralRecordControl.slnx -c Release
pwsh -NoProfile -File ../../60_tool/dev/control-deploy/tests/deployment-preflight.ps1
pwsh -NoProfile -File ../../60_tool/dev/control-gate/tests/gate-entry.tests.ps1
node --test tests/WebScript.Tests/*.test.cjs
```

## 主な機能（P0〜P3）

| フェーズ | 有効化フラグ（既定 `false`） | 内容 |
|---|---|---|
| **P0 基盤・台帳** | 常時有効 | 単一 Owner 認証（Cookie 365 日・利用時延長）、PC/Server/Environment 台帳、Agent 自動登録・再接続、設定 snapshot の SHA-256 検証・適用 ACK |
| **P1 プロセス運転** | Web `Control:EnableProcessControl`<br>Runner `EnableProcessControl`<br>+ `%ProgramData%\AstralRecordControl\managed-operations.enabled` | Java / Velocity の起動・正常停止・再起動・理由付き強制終了・1 行コンソール、永続ログ（100 MiB 分割・30 分ごとに保持期限整理）、中央予約と共通 gate、Dev のサインイン中操作受付・状態表示 |
| **P2 ファイル・バックアップ** | Web `Control:EnableFileControl`<br>Agent/Runner `enableFileControl` | 停止中ファイル閲覧/編集/転送（最大 20 GiB・4 MiB chunk 再開）、停止確認後の SHA-256 検証バックアップ、journal 付き復元（ServerFiles のみ） |
| **P3 予約・監視・通知** | Web `Control:EnableSchedules`<br>Agent `enableSchedules` | Once / Interval / Cron（標準 `Asia/Tokyo`）の定期再起動、Velocity + ViaVersion + GeyserMC + GeyserDisplayEntity の一括事前検証・自動更新、10 秒間隔メトリクス、HTTPS Webhook 通知 |

> P4 以降（PC 横断の依存チェーン自動起動/停止、Bedrock プロセス運転、別 PC への Server 移送）は未対応です。非対応設定や操作を開始済みとして扱いません。

### 表示と運用ルール

- 管理画面の日時はブラウザー設定によらず **日本時間（JST）** で表示し、内部保存・API・Agent 通信は UTC を使用します。
- 概要・台帳・接続 PC は 3 秒ごとに自動更新します。
- Dev のようなサインイン中操作受付（`DevInteractive`）対応サーバーは、操作受付の状態とゲーム応答を統合して `停止中` / `起動中` / `稼働中` / `要確認` を表示します。単純な状態監視のみ（`ObserveOnly`）サーバーはゲーム応答の有無を表示します。
- 運転・保守履歴は完了済み・予約解放済み・要復旧なしに限り削除できます（再送照合用 ID/hash/status と実行 PC のログ・バックアップ・復旧 journal は保持）。

## 認証・主な経路

管理者は `/Login` でログインし、`/Security` で全セッション失効、`/Logout` で現在セッションを失効します。HTTPS 必須（`Control:PublicOrigin` 固定）、Agent/Runner の待受ポートは外部公開しません。

| 経路 | 認証 / 用途 |
|---|---|
| `/`、`/Hosts`、`/Servers`、`/Workflows`、`/Transfers`、`/Notifications` | Owner Cookie。管理画面 |
| `/api/control/v1/overview`、`hosts`、`environments`、`servers` | Owner Cookie（変更は CSRF + Idempotency-Key / If-Match） |
| `/api/control/v1/servers/{id}/operations`、`operations/{id}`、`logs`、`metrics` | Owner Cookie。プロセス操作・ログ・メトリクス |
| `/api/control/v1/reservations`、`validate`、`release`、`gate/catalog` | Owner Cookie または CLI Bearer |
| `/api/control/v1/auth/cli-token`、`cli-token/revoke`、`hosts/{id}/enrollment` | CLI ログイン・Agent 自動登録 |
| `/api/control/v1/schedules`、`notification-destinations`、`notifications` | Owner Cookie。予約実行・Webhook 通知 |
| `/hubs/control-ui/v1` | Owner Cookie。UI 通知 |
| `/hubs/control-agent/v1`、`/api/agent/v1/inventory` | Agent 専用 Bearer（256 bit・LocalMachine DPAPI 保護） |
| `/health/live` | 機密を含まない生存確認 |

## 保存・障害復旧（`Unmanaged` 対応）

- **データ保存先**: 既定 `%ProgramData%\AstralRecordControl\Web|Agent|Runner`（各サービス独立 SQLite / WAL / 排他 lock）。DB・鍵・設定は配布パッケージに含めません。
- **管理外プロセス（`Unmanaged`）の自動復帰**: Runner は起動時および定期処理で `Unmanaged` セッションのプロセス終了を確認し、終了済みかつ未解決操作・hold がない場合は自動で `Stopped` に戻します。
- **Web 画面からの復旧**: 対象サーバーの「操作・ログ」画面で `Unmanaged` セッションの PID・実プロセス状態を確認し、理由入力＋確認チェック付きで **強制終了（`KillAfterInspection`）** または **終了確認済みとして停止へ戻す（`AbortAfterInspection`）** を実行できます。
- **ローカル CLI からの復旧（配置 PC の管理者 PowerShell）**:
  ```powershell
  $cli = "$env:LOCALAPPDATA\AstralRecordControl\Cli\bin\AstralRecordControl.Cli.exe"
  & $cli runner snapshot
  & $cli runner inspect --server-id <SERVER_GUID>
  # 残存プロセスを強制終了する場合
  & $cli runner recover --server-id <SERVER_GUID> --session-id <SESSION_GUID> --action KillAfterInspection --reason "残存プロセスを確認済み"
  # 終了済み（PID 再利用含む）として停止へ戻す場合
  & $cli runner recover --server-id <SERVER_GUID> --session-id <SESSION_GUID> --action AbortAfterInspection --reason "プロセス終了を確認済み"
  ```
  ローカル復旧後、Web の「履歴・復旧」に未解放の予約があればそちらも解放します。

---

## ローカル PC への管理者 SSH リモート実行セットアップ手順

DEV-01 から LAN 内の管理対象 PC（`MC-01` / `APP-01` 等）へ、パスワード入力なし・管理者権限（昇格済み）でコマンドを実行するための新規セットアップ手順です。

### 1. 接続元 PC（DEV-01）で SSH 鍵を作成

```powershell
ssh-keygen -t ed25519 -f "$env:USERPROFILE\.ssh\id_ed25519_local_admin" -N '""'
# 表示された公開鍵（1行）をコピー
Get-Content "$env:USERPROFILE\.ssh\id_ed25519_local_admin.pub"
```

### 2. 接続先 PC（MC-01 / APP-01）で OpenSSH Server を有効化

対象 PC の **管理者 PowerShell** で実行します。

```powershell
# OpenSSH Server 導入・自動起動
Add-WindowsCapability -Online -Name OpenSSH.Server~~~~0.0.1.0
Set-Service -Name sshd -StartupType Automatic
Start-Service sshd

# デフォルトシェルを PowerShell に変更
New-ItemProperty -Path "HKLM:\SOFTWARE\OpenSSH" -Name DefaultShell `
    -Value "C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe" -PropertyType String -Force

# 管理者用公開鍵ファイルへ 1. の公開鍵を登録
# ※ Windows OpenSSH では Administrators 所属ユーザーは ProgramData 側を参照します
$pubKey = '<1. でコピーした公開鍵をここに貼り付け>'
$authFile = 'C:\ProgramData\ssh\administrators_authorized_keys'
Add-Content -Path $authFile -Value $pubKey -Encoding UTF8

# ACL を SYSTEM と Administrators のみに制限（必須）
icacls.exe $authFile /inheritance:r /grant "Administrators:F" /grant "SYSTEM:F"
```

### 3. パスワード認証の無効化とファイアウォール制限（接続先 PC）

1. `C:\ProgramData\ssh\sshd_config` を開き、以下を設定して `Restart-Service sshd` を実行します：
   ```text
   PubkeyAuthentication yes
   PasswordAuthentication no
   ```
2. Windows Defender ファイアウォールの受信規則 `OpenSSH-SSH-Server-In-TCP`（TCP 22）の「スコープ」で、許可するリモート IP をローカル LAN（例: `192.168.0.0/24`）または DEV-01 の固定 IP のみに制限します。

### 4. 接続元 PC（DEV-01）の `~/.ssh/config` を作成

接続先 PC で `whoami` を実行し、`PC名\ユーザー名` の `\` より後ろのローカルユーザー名を確認して設定します。

```powershell
@"
Host mc-01
    HostName MC-01
    User <MC-01のローカル管理者ユーザー名>
    IdentityFile ~/.ssh/id_ed25519_local_admin

Host app-01
    HostName APP-01
    User <APP-01のローカル管理者ユーザー名>
    IdentityFile ~/.ssh/id_ed25519_local_admin
"@ | Set-Content -Path "$env:USERPROFILE\.ssh\config" -Encoding UTF8
```

### 5. 疎通・管理者権限の確認（DEV-01）

```powershell
ssh mc-01 "whoami /groups | findstr S-1-16-12288"
ssh app-01 "whoami /groups | findstr S-1-16-12288"
```

初回接続時のフィンガープリント確認で `yes` を入力し、`High Mandatory Level`（管理者権限）が返れば完了です。
