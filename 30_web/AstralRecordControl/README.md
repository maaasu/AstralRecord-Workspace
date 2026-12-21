# AstralRecordControl

Minecraft 本体・既存 AstralRecordWeb / API・SQL Server が停止していてもログイン・運転できる独立管理系です（.NET 10 / Windows x64 / 専用 SQLite / Razor Pages / SignalR）。
実機への導入・更新は [Control 導入手順](../../60_tool/dev/control-deploy/README.md)、共通 gate は [共通 gate 手順](../../60_tool/dev/control-gate/README.md)、管理者 SSH の新規セットアップは [SSH リモート実行セットアップ手順](../../60_tool/dev/control-deploy/SSH-SETUP.md) を参照してください。

## プロジェクト構成と設計制約

| 配置 | 責務 |
|:--|:--|
| `src/AstralRecordControl.Contracts` | protocol v1、厳密 JSON、inventory / operation / gate DTO と検証 |
| `src/AstralRecordControl.Web` | Owner 認証・CLI 資格情報、台帳、予約と操作、画面・ログ・監視・通知 |
| `src/AstralRecordControl.Cli` | 停止中 Owner 管理、初回ログイン保持、Agent 登録、gate、ローカル Runner 点検・復旧 |
| `src/AstralRecordControl.Agent` | Web への outbound 接続（HTTPS/WSS）、Inbox/Outbox、Runner IPC、設定/操作照合、監視・予約 |
| `src/AstralRecordControl.Runner` | ローカル設定・hold・実行台帳、プロセス所有、ログ、ACL 付き named pipe |
| `tests` | 一時 SQLite / HTTP / IPC を使う境界・状態・永続化検証 |
| `../../60_tool/dev/control-deploy` | Windows 向け publish・サービス登録・配布前検査・Web/Agent/Runner 更新 |

- 既存 AstralRecordWeb / API と認証・DB・設定を共有せず、独立構成を維持する。
- `Contracts` に Web / Windows 依存を追加しない。
- 時刻は `TimeProvider` を用い、内部保存・API・Agent 通信は UTC に統一する（画面表示のみ JST）。
- 設定適用に失敗した変更を `applied` 扱いにしない。
- Agent / Runner は 1 PC につき各 1 サービスとし、Agent は Web へ outbound 接続のみ、Runner は ACL 付きローカル named pipe のみを使用する（待受ポートを外部公開しない）。
- 通信入力は `ControlJson` / `InventoryValidation` で厳密検証する。認証方式（Owner Cookie / CLI Bearer / Agent Bearer）を跨いで受け入れず、秘密情報（トークン・パスワード・Webhook URL 等）を引数・URL・通常ログに出力しない。

## ビルドとテスト

自動テストは一時データルート・fixture のみを使い、実サービス登録・既存 Minecraft の起動停止・実 NAS 変更は行いません（`Testing` 環境は自動テスト専用）。`30_web/AstralRecordControl/` で実行します。

```powershell
dotnet test AstralRecordControl.slnx -c Release
node --test tests/WebScript.Tests/*.test.cjs
```

## 主な機能（P0〜P3）と有効化ゲート

| フェーズ | 有効化フラグ（既定 `false`） | 内容 |
|:--|:--|:--|
| **P0 基盤・台帳** | 常時有効 | 単一 Owner 認証（Cookie 365 日・利用時延長）、PC/Server/Environment 台帳、Agent 自動登録・再接続、設定 snapshot の SHA-256 検証・適用 ACK |
| **P1 プロセス運転** | Web `Control:EnableProcessControl`<br>Runner `EnableProcessControl`<br>+ `%ProgramData%\AstralRecordControl\managed-operations.enabled` | Java / Velocity の起動・正常停止・再起動・理由付き強制終了・1 行コンソール（Velocity は Host の `P1.Velocity` 能力必須）、永続ログ（100 MiB 分割・30 分ごとに保持期限整理）、中央予約と共通 gate、Dev のサインイン中操作受付・状態表示 |
| **P2 ファイル・バックアップ** | Web `Control:EnableFileControl`<br>Agent/Runner `enableFileControl` | 停止中ファイル閲覧/編集/転送（最大 20 GiB・4 MiB chunk 再開）、停止確認後の SHA-256 検証バックアップ、journal 付き復元（ServerFiles のみ） |
| **P3 予約・監視・通知** | Web `Control:EnableSchedules`<br>Agent `enableSchedules` | Once / Interval / Cron（標準 `Asia/Tokyo`）の定期再起動、Velocity + ViaVersion + GeyserMC + GeyserDisplayEntity の一括事前検証・自動更新、10 秒間隔メトリクス、HTTPS Webhook 通知 |

- P4 以降（PC 横断の依存チェーン自動起動/停止、Environment Workflow、非対応 `ServerKind`、別 PC への Server 移送）は未対応として拒否し、開始済み扱いにしない。
- 概要・台帳・接続 PC は 3 秒ごとに自動更新する。`DevInteractive` は操作受付とゲーム応答を統合表示（`停止中` / `起動中` / `稼働中` / `要確認`）、`ObserveOnly` はゲーム応答の有無を表示する。
- 運転・保守履歴は完了済み・予約解放済み・要復旧なしに限り削除可能（再送照合用 ID/hash/status と実行 PC のログ・バックアップ・復旧 journal は保持）。

## 認証・主な経路

管理者は `/Login` でログインし、`/Security` で全セッション失効、`/Logout` で現在セッションを失効します（HTTPS 必須・`Control:PublicOrigin` 固定）。

| 経路 | 認証 / 用途 |
|:--|:--|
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

- **データ保存先**: 既定 `%ProgramData%\AstralRecordControl\Web|Agent|Runner`（各サービス独立 SQLite / WAL / 排他 lock）。DB・鍵・設定は配布パッケージに含めない。
- **管理外プロセス（`Unmanaged`）の復旧**: 起動時・定期確認で終了済みかつ未解決操作・hold がない場合は自動で `Stopped` へ戻る。残存時は Web「操作・ログ」画面または配置 PC の管理者 PowerShell から確認・理由付きで `KillAfterInspection` / `AbortAfterInspection` を実行し、Web「履歴・復旧」の未解放予約も解放する。
  ```powershell
  $cli = "$env:LOCALAPPDATA\AstralRecordControl\Cli\bin\AstralRecordControl.Cli.exe"
  & $cli runner snapshot
  & $cli runner inspect --server-id <SERVER_GUID>
  & $cli runner recover --server-id <SERVER_GUID> --session-id <SESSION_GUID> --action <KillAfterInspection|AbortAfterInspection> --reason "<確認済み理由>"
  ```
