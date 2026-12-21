# 既存ツールの Control gate

更新版 CLI は、管理 PC の Windows ユーザーごとに一度 `login` すると、明示的な logout・全セッション失効・owner パスワード変更までログインを保持します。認証情報は CLI が管理し、各 gate 呼出は `--expected-server-url` で設定先 origin を確認します。

共有運用の [master-data-reload](../../deploy/master-data-reload/README.md)・[api-resourcepack](../../deploy/api-resourcepack/README.md)・[web](../../deploy/web/README.md)・[maintenance](../../deploy/maintenance/README.md)・[player-migration](../../db/player-migration/README.md) が `Control.Gate.psm1` を使います。Minestom Dev のビルド・配布・ホットスワップは [Minestom Dev の手順](../../deploy/minestom-dev/README.md) を参照してください。

## 動作モードと設定

既存設定に `controlGate` がなければ Legacy 動作です。`%ProgramData%\AstralRecordControl\managed-operations.enabled` がある PC では Legacy 入口を拒否します（このマーカーは Runner 導入時に `Enable-ManagedOperations.ps1` で一度発行し、通常のスクリプト更新ごとに再発行は不要です）。

Managed モードでは設定の `controlGate` に `mode`、Control CLI の絶対パス、固定 HTTPS origin、Environment GUID、登録済み Server と管理 root の対応を指定します。

```json
{
  "controlGate": {
    "mode": "Managed",
    "cliPath": "C:\\Program Files\\AstralRecordControl\\Cli\\AstralRecordControl.Cli.exe",
    "serverUrl": "https://control.example.test:5443",
    "environmentId": "11111111-1111-1111-1111-111111111111",
    "bindings": {
      "servers": [
        {"runtimeServerId": "dev", "serverId": "22222222-2222-2222-2222-222222222222"}
      ],
      "paths": [
        {"path": "C:\\Minecraft\\Dev\\plugins", "accessRoot": "C:\\Minecraft", "hostId": "33333333-3333-3333-3333-333333333333", "managedRootId": "44444444-4444-4444-4444-444444444444", "relativePath": "Dev/plugins"}
      ]
    }
  }
}
```

- `bindings.servers`: API の `serverIds` または `maintenance` の有効な `servers[].id` を Control 台帳の Server GUID へ 1 対 1 対応させます（Server 予約には Runner が Server root を自動包含）。
- `bindings.paths`: 配布元・配布先パスと Agent/Runner 登録済み管理 root 内相対パスを 1 対 1 対応させます（`accessRoot + relativePath == path` を検証。欠落・重複・不正は予約前に停止）。Windows ディレクトリ資源キーは区切り `/`・小文字正規化で照合します。
- `maintenance` の network 配布先 binding には `runtimeServerId` も指定し、対象 Lobby / Proxy の停止状態を確認します（network プラグイン単独配布時はチャンネル起動確認と `Publish` を省略し配布後に予約解放）。

## 予約・停止条件・Dev 自動運転

- Control CLI は事前に `login --server-url <HTTPS origin>` で対話ログインします（password / token を引数や設定ファイルへ書かない）。
- gate は全資源の中央予約と Runner hold を取得し各段階で再検証します。lease は `%LOCALAPPDATA%\AstralRecordControl\GateLeases` に保存し、失敗・状態不明時は解放せず保持します。`HTTP_409 ReservationConflict` 時は Control 画面の「履歴・復旧」で確認してください。
- Managed の停止条件は Runner snapshot で検証します（`minestom-dev` / `maintenance` / 停止モードの `master-data-reload` は `Stopped`、稼働中モードの `master-data-reload` と `player-migration` は `Running` 必須。Runner `Unmanaged`・Host オフライン・binding 未設定・状態不明時は開始しません）。
- Dev 自動運転では `devLifecycleServerId` で runtime `Dev` を 1 台指定し、`StopForDeploy` → 正常 Stop → `Deploy`/`Seed` → `WaitForStartup` → Dev Start → `Publish` の順に同一保守予約・fence を継承します。CLI の `gate dev-runtime` / `dev-operate` / `dev-operation` はすべて `--lease-file` と `--expected-server-url` が必須で、`Control.DevLifecycle.ps1` もツール更新対象に含めます。
