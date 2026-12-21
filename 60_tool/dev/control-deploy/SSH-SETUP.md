# ローカル PC への管理者 SSH リモート実行セットアップ手順

DEV-01 から LAN 内の管理対象 PC（`MC-01` / `APP-01` 等）へ、パスワード入力なし・管理者権限（昇格済み）でコマンドを実行するための新規セットアップ手順です。

## 1. 接続元 PC（DEV-01）で SSH 鍵を作成

```powershell
ssh-keygen -t ed25519 -f "$env:USERPROFILE\.ssh\id_ed25519_local_admin" -N '""'
# 表示された公開鍵（1行）をコピー
Get-Content "$env:USERPROFILE\.ssh\id_ed25519_local_admin.pub"
```

## 2. 接続先 PC（MC-01 / APP-01）で OpenSSH Server を有効化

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

## 3. パスワード認証の無効化とファイアウォール制限（接続先 PC）

1. `C:\ProgramData\ssh\sshd_config` を開き、以下を設定して `Restart-Service sshd` を実行します：
   ```text
   PubkeyAuthentication yes
   PasswordAuthentication no
   ```
2. Windows Defender ファイアウォールの受信規則 `OpenSSH-SSH-Server-In-TCP`（TCP 22）の「スコープ」で、許可するリモート IP をローカル LAN（例: `192.168.0.0/24`）または DEV-01 の固定 IP のみに制限します。

## 4. 接続元 PC（DEV-01）の `~/.ssh/config` を作成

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

## 5. 疎通・管理者権限の確認（DEV-01）

```powershell
ssh mc-01 "whoami /groups | findstr S-1-16-12288"
ssh app-01 "whoami /groups | findstr S-1-16-12288"
```

初回接続時のフィンガープリント確認で `yes` を入力し、`High Mandatory Level`（管理者権限）が返れば完了です。
