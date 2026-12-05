# 内部APIの探し方

AstralRecord API は Minestom、Proxy、Lobby、Geyser 拡張、Web が共用します。既存 Paper 環境との互換性を確認するときは、旧クライアント側の入出力も照合します。機能を手掛かりにControllerを見つけ、ルートや入出力は実装で確認します。

## 調べる順番

1. [Controllers](../../../20_api/AstralRecordApi/AstralRecordApi/Controllers)でルートとHTTPメソッドを確認します。全ルートの入口は作業ツリーのルートから一覧できます。

   ```powershell
   rg -n '\[(Route|Http(Get|Post|Put|Patch|Delete|Head|Options))\b' 20_api/AstralRecordApi/AstralRecordApi/Controllers
   ```

2. 入出力は [Models](../../../20_api/AstralRecordApi/AstralRecordApi/Models)、保存・整合性はControllerが使う [Repositories](../../../20_api/AstralRecordApi/AstralRecordApi/Repositories) や [Services](../../../20_api/AstralRecordApi/AstralRecordApi/Services) を辿ります。関連テストは [AstralRecordApi.Tests](../../../20_api/AstralRecordApi/AstralRecordApi.Tests) にあります。
3. 利用側は Minestom の HTTP クライアントや関連機能、Web の API クライアントを対象ルートや DTO 名で検索します。必要に応じてネットワーク経路と、移行元の Paper 側の契約も確認します。[Minestom の API 連携](../../../05_minestom/src/main/java/dev/astralrecord/dev2/infrastructure/api) · [Web の API クライアント](../../../30_web/AstralRecordWeb/AstralRecordWeb/Services) · [Proxy](../../../10_plugin/AstralRecordProxy) · [Lobby](../../../10_plugin/AstralRecordLobby) · [Geyser 拡張](../../../10_plugin/AstralRecordGeyserExtension) · [Paper からの移行台帳](../../../05_minestom/PAPER_MIGRATION.md)
4. 依存性の登録と認可は [Program.cs](../../../20_api/AstralRecordApi/AstralRecordApi/Program.cs) と [Authentication](../../../20_api/AstralRecordApi/AstralRecordApi/Authentication)、接続・機能の設定名は [appsettings.json](../../../20_api/AstralRecordApi/AstralRecordApi/appsettings.json) を確認します。稼働中の通常APIでは `/openapi/v1.json` と `/scalar` でも操作を探せます。

機能名からControllerを探すときは [機能索引](機能索引.md) を確認します。Controllerが分かっている場合は、対象実装からルートと入出力を確認します。
