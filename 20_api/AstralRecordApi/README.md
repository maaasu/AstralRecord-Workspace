# 内部 API の探し方

AstralRecord API は Minestom、Proxy、Lobby、Geyser 拡張、Web が共用します。既存 Paper 環境との互換性を確認するときは、旧クライアント側の入出力も照合します。

## 環境ごとのデータと権限

- [既存環境の統合](../../60_tool/db/migrate-management/README.md) 後、本番・開発の両 API は同じ ManagementDB で UUID、Web 認証、ネットワーク設定、BAN、寄付・連携、リリース通知を管理します。ゲーム・マスタ・履歴は本番と開発で分離します。DB 名と配置先が不一致なら通常 API は起動しません。
- Dev はログインコードの発行と本人のゲーム情報を扱います。認証の消費、管理・決済・外部通知は本番専用です。Dev だけに登録された利用者も本番キャラクターを新規作成せずにログインできます。
- 旧 `user.permission` と BAN 項目の更新は拒否します。入場ロールは共通設定、VIP 判定は本番選択中のアカウントの有効期限を参照します。防衛戦・報酬・ゲーム内メールは環境ごとのゲーム DB に保存します。

## 機能別の Controller 索引

Controller は [Controllers](AstralRecordApi/Controllers) に配置しています。

| 用途 | Controller の入口例 |
|:--|:--|
| プレイヤー・所持品・保存 | `UserController`、`AccountController`、`PlayerStateController`、`InventoryController`、`PetController` |
| マスターとワールド | `MasterDataController`、`ItemController`、`MobController`、`SkillController`、`WorldController`、`WorldPlacementsController` |
| スキルツリーと進行 | `AccountSkillTreeController`、`SkillTreeEditorController`、`AccountQuestController`、`AdventureRecordController`、`DefenseController` |
| 取引・メール・報酬 | `TradeController`、`MarketController`、`MailController`、`LoginBonusController`、`AccountBenefitsController` |
| Web での認証・表示・運営 | `WebAuthController`、`WebPlayerProfileController`、`WebBestiaryController`、`PlayerAdminController`、`DonationController`、`AstraldShopController` |
| サーバーの接続・素材配信 | `NetworkController`、`NetworkManagementController`、`GeyserController`、`ResourcePacksController`、`BuilderSchematicsController` |

## 調べる順番と関連資料

1. [Controllers](AstralRecordApi/Controllers) でルートと HTTP メソッドを確認する（一覧抽出: `rg -n '\[(Route|Http(Get|Post|Put|Patch|Delete|Head|Options))\b' 20_api/AstralRecordApi/AstralRecordApi/Controllers`）。
2. 入出力は [Models](AstralRecordApi/Models)、保存・整合性は [Repositories](AstralRecordApi/Repositories) / [Services](AstralRecordApi/Services) を辿る。関連テストは [AstralRecordApi.Tests](AstralRecordApi.Tests)。
3. 利用側は対象ルートや DTO 名で検索する（[Minestom の API 連携](../../05_minestom/src/main/java/dev/astralrecord/server/infrastructure/api) · [Web の API クライアント](../../30_web/AstralRecordWeb/AstralRecordWeb/Services) · [Proxy](../../10_plugin/AstralRecordProxy) · [Lobby](../../10_plugin/AstralRecordLobby) · [Geyser 拡張](../../10_plugin/AstralRecordGeyserExtension)）。
4. DI 登録・認可は [Program.cs](AstralRecordApi/Program.cs) と [Authentication](AstralRecordApi/Authentication)、設定キーは [appsettings.json](AstralRecordApi/appsettings.json) を確認する。稼働中の通常 API では `/openapi/v1.json` と `/scalar` も参照できる。
5. DB 接続とテーブル対応は [DbContext](AstralRecordApi/Data) と [DB 定義](../../00_docs/40_Database設計書/README.md)、マスター投入は [MasterDataSeeder](AstralRecordApi/Services/MasterDataSeeder.cs) と [ファイルベースの正本](../../40_filebase/docs/作業ルール.md#正本)、配置は [運用ツール](../../60_tool/README.md)、実装・テスト規約は [API の実装規約](../../.codex/skills/astralrecord-code/references/api-code.md) を参照する。
