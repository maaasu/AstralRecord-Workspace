# 内部APIの探し方

## 環境ごとのデータと権限

- [既存環境の統合](../../60_tool/db/migrate-management/README.md) 後、両 API は同じ ManagementDB で UUID、Web 認証、ネットワーク設定、BAN、寄付・連携、リリース通知を管理します。ゲーム・マスタ・履歴は本番と開発で分離します。DB 名と配置先が不一致なら通常 API は起動しません。
- Dev はログインコードの発行と本人のゲーム情報を扱います。認証の消費、管理・決済・外部通知は本番専用です。Dev だけに登録された利用者も本番キャラクターを新規作成せずにログインできます。
- 旧 user.permission と BAN 項目の更新は拒否します。入場ロールは共通設定、VIP 判定は本番選択中のアカウントの有効期限を参照します。防衛戦・報酬・ゲーム内メールは環境ごとのゲーム DB に保存します。

AstralRecord API は Minestom、Proxy、Lobby、Geyser 拡張、Web が共用します。既存 Paper 環境との互換性を確認するときは、旧クライアント側の入出力も照合します。機能を手掛かりにControllerを見つけ、ルートや入出力は実装で確認します。

## 調べる順番

1. [Controllers](AstralRecordApi/Controllers)でルートとHTTPメソッドを確認します。全ルートの入口は作業ツリーのルートから一覧できます。

   ```powershell
   rg -n '\[(Route|Http(Get|Post|Put|Patch|Delete|Head|Options))\b' 20_api/AstralRecordApi/AstralRecordApi/Controllers
   ```

2. 入出力は [Models](AstralRecordApi/Models)、保存・整合性はControllerが使う [Repositories](AstralRecordApi/Repositories) や [Services](AstralRecordApi/Services) を辿ります。関連テストは [AstralRecordApi.Tests](AstralRecordApi.Tests) にあります。
3. 利用側は Minestom の HTTP クライアントや関連機能、Web の API クライアントを対象ルートや DTO 名で検索します。必要に応じてネットワーク経路と、旧 Paper 側の契約も確認します。[Minestom の API 連携](../../05_minestom/src/main/java/dev/astralrecord/server/infrastructure/api) · [Web の API クライアント](../../30_web/AstralRecordWeb/AstralRecordWeb/Services) · [Proxy](../../10_plugin/AstralRecordProxy) · [Lobby](../../10_plugin/AstralRecordLobby) · [Geyser 拡張](../../10_plugin/AstralRecordGeyserExtension)
4. 依存性の登録と認可は [Program.cs](AstralRecordApi/Program.cs) と [Authentication](AstralRecordApi/Authentication)、接続・機能の設定名は [appsettings.json](AstralRecordApi/appsettings.json) を確認します。稼働中の通常APIでは `/openapi/v1.json` と `/scalar` でも操作を探せます。

機能名からControllerを探すときは [機能索引](機能索引.md) を確認します。Controllerが分かっている場合は、対象実装からルートと入出力を確認します。
