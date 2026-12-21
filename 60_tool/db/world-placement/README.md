# ワールド配置の管理（WorldPlacementDB / 専用 API）

スポナー・NPC・テレポーター・訓練用カカシの座標を専用 SQL Server DB へ保存し、API から取得します。正本は Dev の `WorldPlacementDevDB`、チャンネル向けは `WorldPlacementDB` です。どちらもゲーム DB 初期化の対象外です。モブ・召喚ルールの定義は Filebase、テレポーターの解放履歴はプレイヤー DB に残ります。

`revision` は競合検出用の現在値で、編集履歴・公開世代は保持しません。Dev で編集・確認した配置を、明示操作（メンテナンス配布等）でチャンネル用 DB へ同期します。

## 専用 API（Dev）

共有 API に変更を加えず Dev で検証する場合、API を `WorldPlacements:Standalone=true` で起動します。専用ディレクトリへ API を publish し、非公開 `appsettings.json` に以下を設定します（キーの実値と接続文字列は Git 登録禁止）。

- `ConnectionStrings:WorldPlacementDev`: `WorldPlacementDevDB` を指す接続文字列
- `WorldPlacements:Standalone`: `true`
- `WorldPlacements:WriteKey`: 編集専用キー（通常 API キーとは別値）
- `ApiKey:Key`: 読み取りキー
- `Kestrel:Endpoints:Http:Url`: `http://127.0.0.1:5286`

専用 API は `start-dev-api.ps1 -ApiDirectory <publish先>` で非表示起動します（Minestom Dev の起動ツール `60_tool/deploy/minestom-dev/` からも自動起動されます）。起動失敗時は publish 先の `placement-api.stdout.log` / `placement-api.stderr.log` を確認します。

## DB 初期化

`WorldPlacementDbTool` で `WorldPlacementDevDB` または `WorldPlacementDB` を作成・初期化します（既存の配置行がある場合は保持）。

```powershell
# Dev 用 DB
dotnet run --project 60_tool/db/world-placement/WorldPlacementDbTool.csproj -- --settings C:/server/AstralRecord-Dev/WorldPlacementApi/appsettings.json --environment dev --schema 00_docs/40_Database設計書/table-definitions/WorldPlacementDB/init.sql

# チャンネル用 DB
dotnet run --project 60_tool/db/world-placement/WorldPlacementDbTool.csproj -- --settings <API appsettings.json> --environment channels --schema 00_docs/40_Database設計書/table-definitions/WorldPlacementDB/init.sql
```

## 編集とチャンネル同期

- **エディタ編集**: マスターデータエディタの「ワールド配置・編集」画面で Dev の配置を編集します。エディタ側の接続先とキーは `60_tool/master-data-editor/src/SkillTreeEditor.Server/appsettings.local.json` に設定します。
- **ゲーム内編集**: Minestom Dev の管理者コマンド（`/teleporter`・`/npc` 等）からも Dev 配置を保存・再読込できます。
- **チャンネル同期**: `60_tool/deploy/maintenance/` のメンテナンス配布、または `POST /api/world-placements/sync`（`expectedDevRevision` / `expectedChannelRevision` 指定）で同期します。
