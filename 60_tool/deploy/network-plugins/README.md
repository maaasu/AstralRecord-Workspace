# ネットワークPluginのビルド・配置

Lobby、Velocity Proxy、Geyser Extension の JAR をビルドし、Git 管理外の `60_tool/deploy/network-plugins/output/` へ出力します。`-Deploy` 指定時（またはマスターデータエディタの「ネットワークビルド」→「ビルドして配置」）は、ビルド成功後に設定先の `plugins/`・`extensions/` へハッシュ検証・ロールバック付きで配置します。

## 実行方法

```powershell
# ビルドのみ
.\60_tool\deploy\network-plugins\build.bat
.\60_tool\deploy\network-plugins\build.bat -Target Proxy -SkipTests

# ビルド後に配置
.\60_tool\deploy\network-plugins\build.bat -Deploy
.\60_tool\deploy\network-plugins\build.bat -Target Extension -Deploy -SkipTests
```

- `-Target`: `All` / `Lobby` / `Proxy` / `Extension`
- `-SkipTests`: テストのコンパイルと実行を省略
- `-Deploy`: ビルド後に各サーバーへ配置（サーバーの停止・再起動は運用者が手動で実施）
- `-ConfigPath`: 配置設定 JSON を明示指定（未指定時は `network-plugins.local.json` → `network-plugins.config.json` の順で参照）
- `-OutputDirectory`: 出力先ディレクトリを変更

## 成果物と既定配置先

| 対象 | 成果物 | 配置先 |
|---|---|---|
| `Lobby` | `AstralRecordLobby.jar` | Lobby の `plugins/` |
| `Proxy` | `AstralRecordProxy.jar` | Velocity の `plugins/` |
| `Extension` | `AstralRecordGeyserExtension.jar` | Velocity の `plugins/Geyser-Velocity/extensions/` |

環境別の配置先を上書きする場合は `network-plugins.config.json` を `network-plugins.local.json`（Git 管理外）へコピーして編集します。共有パスは [APP-01 / MC-01 / DEV-01 導入メモ](../../dev/control-deploy/APP-01-MC-01-DEV-01.md)、Geyser 拡張の制約は [Extension README](../../../10_plugin/AstralRecordGeyserExtension/README.md) を参照してください。
