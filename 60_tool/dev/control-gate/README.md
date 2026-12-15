# 既存ツールのControl gate

更新版CLIは、管理PCのWindowsユーザーごとに一度`login`すると、明示的なlogout・全セッション失効・ownerパスワード変更までログインを保持します。認証情報はCLIが管理し、運用者がトークンをコピーする必要はありません。各gate呼出は`--expected-server-url`で設定先originを確認します。旧CLIの15分資格情報が残っている場合は、更新後に一度ログインし直してください。同じrunの予約やworkflowIdは維持します。

この資料の 01 と 02 は旧 Paper の `paper-deploy-debug.bat` と、その `-PluginOnly` モードを指します。旧 01・02 と共有運用の 03・16・17 は `Control.Gate.psm1` を使います。現行の Minestom Dev の配布・ホットスワップは専用手順を参照します。[旧 Paper の手順](../../deploy/minestom-dev/Paper.md) · [Minestom Dev の開発ツール](../../README.md#minestom-の開発)

既存設定に`controlGate`がなければ、Control管理を有効化する前のLegacy動作です。`%ProgramData%\AstralRecordControl\managed-operations.enabled`があるPCではLegacy入口を拒否します。このmarkerはP1のRunner導入時に`-EnableManagedOperations`で一度作成し、Tool rootを記録します。通常のスクリプト更新ごとに管理者の再承認やmarkerの再発行は不要です。既存schema 1のhashesは互換性のため保持しますが、ログインや更新後の実行条件には使いません。

Managedでは設定の`controlGate`に`mode`、Control CLIの絶対パス、固定HTTPS origin、Environment GUID、登録済みServerと管理rootの対応を指定します。例:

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

`bindings.servers`は既存APIの`serverIds`または16の有効な`servers[].id`をControl台帳のServer GUIDへ1対1対応させます。Server資源の予約にはRunnerが対応するServer rootを自動で含めます。`bindings.paths`はそれ以外の実際の配布元・配布先と、Agent/Runnerに登録した管理root内の相対パスを1対1対応させます。`accessRoot`と`relativePath`を結合した結果が`path`と一致しなければ拒否します。01/02/03は今回有効なPlugin/API/Web/Filebaseのpath、16は選択した配布対象（通常配布を含む場合は関与するサーバーと有効な`migration.serverIds`および選択したnetwork配布先、ネットワークプラグインのみの場合は選択したnetwork配布先に対応するLobby/Proxyとその配布元/先pathだけ）を予約します。bindingが欠落・重複・不正なら予約前に停止します。管理rootとの物理対応は導入時に確認してください。

16のnetwork配布先bindingには`runtimeServerId`も指定し、選択したLobby/Proxyの停止状態を確認します。network配布元はディレクトリ資源として予約します。ネットワークプラグインのみを配布する16実行ではチャンネルの起動確認と`Publish`ステップを行わず、配布後に予約を解放して完了します。

Control CLIは先に`login --server-url <HTTPS origin>`で対話ログインします。password/tokenをBAT引数や設定ファイルへ入れません。gateは全資源の中央予約とRunner holdを取得し、各段階で再検証します。子プロセスは同じleaseを継承します。leaseはユーザー専用の`%LOCALAPPDATA%\AstralRecordControl\GateLeases`に保存し、失敗や状態不明では解放しません。01/16は開始前にrun pathを決めて予約へ渡し、再開時は同じworkflowId/予約と既存run記録を照合します。17のPreview/Commitは同じRunDirectoryとAPI要求IDを使い、各段階で別のControl予約を取得します。

CLIが `HTTP_409 ReservationConflict` を表示した場合は、Controlの「履歴・復旧」で対象を予約している操作や保守を確認してください。既知の拒否理由はHTTP状態とコードを表示します。

`Enter-ControlGate`の戻り値は単一のcontextです。CLIの取得結果や検証・解放の確認文は戻り値へ流さず、inspectだけJSONを取得します。予約取得後に呼出し側が失敗した場合も、再取得を繰り返さず、保護leaseと実予約を照合してから復旧します。

Windowsディレクトリの資源キーは、Control側と同じく区切りを`/`、文字をinvariant小文字へ正規化します。実パスの設定は元の表記を保持し、資源キーだけを照合に使用します。

Managedの停止条件はRunnerのsnapshotで確認します。01/02/16と03停止モードはStopped、03稼働中モードと17はRunningが必要です。`-ServersStopped`等は従来の運用者宣言として残し、gateの停止証明には使用しません。RunnerがUnmanaged、Hostがオフライン、Control CLIやbindingが未設定、予約状態が不明なら配布やAPI変更を開始しません。

01/02/03のDev自動運転では、取得要求の任意項目`devLifecycleServerId`で登録済みruntime `Dev`を一台だけ指定します。01/02のserver資源・状態条件はDevだけです。01は共有API/Filebaseを更新する場合も他サーバーの起動状態を条件にせず、Environmentと変更対象の全ディレクトリを予約します。手動運転の01も同じ対象範囲です。03では共有構成の他serverも予約しStoppedを維持します。`StopForDeploy`→正常Stop→`Deploy`/`Seed`（予約対象serverはStopped）→`WaitForStartup`→Dev Start→`Publish`（Dev Running、03の他予約serverはStopped）の順に同じ保守予約とfenceを継承します。

CLIの`gate dev-runtime`、`gate dev-operate --request-file <ServerOperationRequest JSON> --idempotency-key <GUID>`、`gate dev-operation --operation-id <GUID>`はすべて`--lease-file`と`--expected-server-url`が必須です。対象を任意入力せず、保守予約に保存したDevから導出します。汎用owner操作APIのCLI公開やConsole/Kill権限の追加はありません。ツールは要求全体とkeyをrunへ保存してから送信し、応答喪失時は同じ要求、操作ID取得後は同じ操作IDを追跡します。`Control.DevLifecycle.ps1`もTool packageへ含めて更新してください。
