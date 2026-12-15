# AstralRecordControl 導入・更新手順

AstralRecordControl（Web / Agent / Runner / CLI）のビルド・初回導入・更新ツールです（.NET 10 SDK / PowerShell 7 / Windows x64）。
実機 3 台のパス・ポート構成は [APP-01 / MC-01 / DEV-01 配置メモ](APP-01-MC-01-DEV-01.md) を参照してください。

## ファイル構成

| パス | 役割 |
|---|---|
| `Publish-Control.ps1` | テスト実行と配布パッケージ作成（Web / Agent / Runner / Cli） |
| `Control.Deployment.psm1` | 導入・更新スクリプトの共通モジュール |
| `update/Update-Control.bat` | PC 単位の一括更新入口（配置フォルダから管理者実行） |
| `update/Update-ControlHost.ps1` | PC 単位の更新処理（APP-01: Runner→Agent→Web、MC-01/DEV-01: Runner→Agent） |
| `update/Update-Control.ps1` | 単一コンポーネント更新（Web / Agent / Runner） |
| `install/Install-Control.ps1` | 初回 Windows サービス登録（Web / Agent / Runner） |
| `install/Install-ControlCli.ps1` | 管理 PC 向け CLI 配置・更新 |
| `install/Enable-ManagedOperations.ps1` | ツール連携用の管理運用マーカー発行・更新 |
| `dev-interactive/Install-DevInteractive.ps1` | DEV-01 サインイン中の Dev 起動・停止受付タスク登録 |
| `dev-interactive/Start-DevInteractiveBroker.ps1` | 上記タスクが起動するローカル操作受付ブローカー |

## 1. パッケージ作成

空の出力先を指定してビルド・publish します（DB・鍵・設定は含めません）。

```powershell
pwsh -NoProfile -File ./60_tool/dev/control-deploy/Publish-Control.ps1 -OutputDirectory C:\ControlPackages\release-001
```

## 2. 日常の更新

### PC 単位で一括更新する場合

配置フォルダに `Update-Control.bat`、`Runtime/PowerShell/pwsh.exe`、`Deployment/`（`Update-ControlHost.ps1`・`Update-Control.ps1`・`Control.Deployment.psm1`）、`Package/Web|Agent|Runner|Cli`、対象 PC 用の `update-host.json` を揃え、`Update-Control.bat` を右クリックして「管理者として実行」します。

### コンポーネント単位で更新する場合

対象 PC の管理者 PowerShell 7 で実行します。

```powershell
# Web / Agent
./60_tool/dev/control-deploy/update/Update-Control.ps1 -Component Web -PackageDirectory C:\ControlPackages\release-001\Web
./60_tool/dev/control-deploy/update/Update-Control.ps1 -Component Agent -PackageDirectory C:\ControlPackages\release-001\Agent

# Runner（全管理サーバー停止中かつ予約なしの状態でのみ実行可）
./60_tool/dev/control-deploy/update/Update-Control.ps1 -Component Runner `
  -PackageDirectory C:\ControlPackages\release-001\Runner `
  -CliPath "$env:LOCALAPPDATA\AstralRecordControl\Cli\bin\AstralRecordControl.Cli.exe"
```

- 更新時は対象サービスのみ停止し、SQLite ファイルを `updates/<id>` へ退避したうえでバイナリを切り替えます。設定・鍵・資格情報は上書きしません。
- Runner 更新は管理対象サーバーを自動停止しません。事前に Control 画面から全サーバーを正常停止してください。

## 3. 初回導入（新 PC 追加・再構築時のみ）

1. **サービス登録**（管理者 PowerShell 7。Agent は Runner に依存するため Runner を先に登録）
   ```powershell
   # APP-01
   ./60_tool/dev/control-deploy/install/Install-Control.ps1 -Component Web -PackageDirectory C:\ControlPackages\release-001\Web
   # 各 PC
   ./60_tool/dev/control-deploy/install/Install-Control.ps1 -Component Runner -PackageDirectory C:\ControlPackages\release-001\Runner
   ./60_tool/dev/control-deploy/install/Install-Control.ps1 -Component Agent -PackageDirectory C:\ControlPackages\release-001\Agent
   ```
2. **Web の初回準備（APP-01）**: `%ProgramData%\AstralRecordControl\Web\config.json` に `Control.PublicOrigin` と HTTPS 証明書（`LocalMachine/My`、Web サービスアカウントへ秘密鍵の読取権限を付与）を設定し、Web 停止状態で管理者アカウントを作成します。
   ```powershell
   $env:Control__DataRoot = "$env:ProgramData\AstralRecordControl\Web"
   C:\ControlPackages\release-001\Cli\AstralRecordControl.Cli.exe owner create
   Start-Service AstralRecordControl.Web
   ```
3. **各 PC の接続登録**: Web の `/Hosts` で PC を登録し、対象 PC の管理者 PowerShell で CLI ログインと Agent 資格情報の登録を実行します（CLI は手順 1 の Agent サービス登録時に自動配置されます。単独更新は `install/Install-ControlCli.ps1` を使用）。
   ```powershell
   & "$env:LOCALAPPDATA\AstralRecordControl\Cli\bin\AstralRecordControl.Cli.exe" login --server-url https://<control-origin>
   & "$env:LOCALAPPDATA\AstralRecordControl\Cli\bin\AstralRecordControl.Cli.exe" agent enroll --host-id '<Host ID>' --start-agent false
   ```
4. **ローカル資源と起動**: Agent・Runner の `config.json` に同一の `hostId` と `localResources`（管理ディレクトリ・実行ファイル）、Runner 側へ手順 1 で表示された Agent サービス SID（`agentSid`）を設定し、`-PreflightOnly` で検証後に `Runner` → `Agent` の順で起動します。
5. **配布ツール連携（必要な PC のみ）**: 共通 gate（[control-gate](../control-gate/README.md)）を使う PC では `install/Enable-ManagedOperations.ps1` で管理運用マーカーを発行します。

## 4. DEV-01 の操作受付・ログ閲覧

DEV-01 の Minestom Dev を管理画面から起動・停止・ログ閲覧する場合は、DEV-01 で以下を設定します。

1. 操作対象ユーザーの SID を確認し、管理者 PowerShell 7 でブローカータスクを登録します（更新時は旧タスクを `Disable-ScheduledTask` → `Stop-ScheduledTask` してから再登録）。
   ```powershell
   [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
   ./60_tool/dev/control-deploy/dev-interactive/Install-DevInteractive.ps1 -UserSid '<SID>'
   ```
2. Agent の `config.json` に `"externalJavaStatusPorts": [25574]`・`"dev2InteractiveUserSid": "<SID>"`・`"enableDev2Logs": true` を設定して Agent サービスを再起動します。

## 保存先と機能有効化

- **バイナリ**: `%ProgramFiles%\AstralRecordControl\<Component>\<releaseId>`（サービスアカウント `NT SERVICE\AstralRecordControl.<Component>` に読取・実行のみ付与）
- **永続データ**: `%ProgramData%\AstralRecordControl\<Component>`（SQLite・`config.json`・資格情報・更新前退避）
- **機能フラグ（既定 `false`）**: プロセス運転（Web `Control:EnableProcessControl` / Runner `enableProcessControl`）、ファイル・バックアップ（Web `Control:EnableFileControl` / Agent・Runner `enableFileControl`）、定期再起動（Web `Control:EnableSchedules` / Agent `enableSchedules`）。バックアップ先のみ UNC（`"backupOnly": true`）を許可します。
