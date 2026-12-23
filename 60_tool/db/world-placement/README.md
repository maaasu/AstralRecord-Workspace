# ワールド配置の管理（WorldPlacementDB / API）

モブスポナー・NPC・テレポーター・訓練用カカシ・採集スポナー・固定テキスト・記録看板の配置を専用 SQL Server DB へ保存し、Dev API / 本番 API から取得します。正本は Dev の `WorldPlacementDevDB`、チャンネル向けは `WorldPlacementDB` です。どちらもゲーム DB 初期化の対象外です。モブ・召喚ルールの定義は Filebase、テレポーターの解放履歴はプレイヤー DB に残ります。

`revision` は競合検出用の現在値で、編集履歴・公開世代は保持しません。Dev で編集・確認した配置を、明示操作（メンテナンス配布等）でチャンネル用 DB へ同期します。

## API 設定（Dev / Prod 共通）

配置エンドポイント（`/api/world-placements/*`）は、`AstralRecordApiDev`（APP-01:1444）および `AstralRecordApi`（APP-01:444）に統合しています。各 API の非公開 `appsettings.json` に以下を設定します（キーの実値と接続文字列は Git 登録禁止）。

- `ConnectionStrings:WorldPlacementDev`: `WorldPlacementDevDB` を指す接続文字列（Dev API・Prod API）
- `ConnectionStrings:WorldPlacement`: `WorldPlacementDB` を指す接続文字列（Prod API）
- `WorldPlacements:WriteKey`: Dev 配置の編集専用キー（通常 API キーとは別値。Dev API に設定）
- `WorldPlacements:SyncKey`: チャンネル同期専用キー（Prod API に設定）
- Minestom Dev（`10_Dev/config/api.json`）は `placement_environment: "dev"`、`placement_base` を Dev API と同じ HTTPS 1444 の `/api` に設定します。

## DB 初期化

`WorldPlacementDbTool` で `WorldPlacementDevDB` または `WorldPlacementDB` を作成・初期化します（既存の配置行がある場合は保持）。

```powershell
# Dev 用 DB
dotnet run --project 60_tool/db/world-placement/WorldPlacementDbTool.csproj -- --settings \\APP-01\app-01\AstralRecordApiDev\appsettings.json --environment dev --schema 00_docs/40_Database設計書/table-definitions/WorldPlacementDB/init.sql

# チャンネル用 DB
dotnet run --project 60_tool/db/world-placement/WorldPlacementDbTool.csproj -- --settings \\APP-01\app-01\AstralRecordApi\appsettings.json --environment channels --schema 00_docs/40_Database設計書/table-definitions/WorldPlacementDB/init.sql
```

## 編集とチャンネル同期

- **エディタ編集**: マスターデータエディタの「ワールド配置・編集」画面で Dev の配置を編集します。エディタ側の接続先とキーは `60_tool/master-data-editor/src/SkillTreeEditor.Server/appsettings.local.json` に設定します。
- **ゲーム内編集**: Minestom Dev の管理者コマンド（`/teleporter`・`/npc` 等）からも Dev 配置を保存・再読込できます。
- **チャンネル同期**: `60_tool/deploy/maintenance/` の確認済みワールド版を使います。API 更新前の配置候補は再作成してください。各環境の GET は `revision` と保存済み配置 JSON 原文の UTF-8 に対する `contentSha256` を返します。`POST /api/world-placements/sync` には確認時の `expectedDevRevision`、`expectedChannelRevision`、`expectedDevSha256`、`expectedChannelSha256` が必須です。API は両行をロックし、どれかが異なる場合は更新前に HTTP 409 を返します。

## 既存の配置ファイルを初回取り込みする

運転中の読み書きを止め、Dev・本番の配置 DB と各サーバーの `data` を退避します。両環境にある `gathering_spawners.yml`、`text_displays.yml`、`server_records.yml` に差があれば先に照合してください。Dev API・本番 API・編集ツールを同じ DTO の版へ更新してから取り込みます。旧 API で書き込むと新しい種類が失われるおそれがあります。

```powershell
$tool = '60_tool/db/world-placement/WorldPlacementDbTool.csproj'
$worlds = '40_filebase/60.features.world'
dotnet run --project $tool -- --settings $devSettings --import $devData --worlds $worlds
dotnet run --project $tool -- --settings $devSettings --import $devData --worlds $worlds --apply $digest
```

- 環境を省略すると Dev です。`$devSettings` は Dev API の設定（`\\APP-01\app-01\AstralRecordApiDev\appsettings.json`）、`$devData` は Dev の `data`、`$digest` は計画を確認して指定するハッシュです。Dev は `WorldPlacementDev` 接続の `WorldPlacementDevDB` だけに追加します。

### 本番の旧配置を直接追加する初回移行

Dev 固有のカカシなどを本番へ持ち込まない場合は、全件同期せず本番の旧 YAML だけを取り込みます。`$prodData` は本番の `10_Prod/data`、`$prodSettings` は本番 API の `AstralRecordApi/appsettings.json`、`$snapshot` は本番 `channels` の配置 API から退避した GET 応答です。

```powershell
dotnet run --project $tool -- --snapshot $snapshot --import $prodData --worlds $worlds --environment channels --output $newJson
dotnet run --project $tool -- --settings $prodSettings --import $prodData --worlds $worlds --environment channels
dotnet run --project $tool -- --settings $prodSettings --import $prodData --worlds $worlds --environment channels --apply $prodDigest
```

- 1 行目は DB に接続せず、追加後を想定した API 形式の JSON を新規ファイルに出力します。`--output` は省略でき、Dev の `--snapshot` にも使えます。件数・種類・座標・表示 ID と、元の配置が保持されることを確認します。
- 2 行目で本番 `WorldPlacement` 接続の `WorldPlacementDB` を読み、確認後に 3 行目を実行します。環境・現行 revision・既存内容・追加後の内容を照合するので `$prodDigest` は 2 行目から取得します。旧ツールや Dev のハッシュは使えません。
- 両環境とも旧 YAML を保持します。未作成ファイルは未配置（0 件）と報告します。退避漏れがないか確認してください。全件空・リンク・重複座標・表示 ID 衝突・未知のワールド・確認後の変更は拒否します。同一配置を再追加しません。適用後は同じ環境の GET と追加予定を比較し、再計画で追加 0 件を確認します。
- 以後の Dev からの全件同期では本番独自の配置も置換されます。両スナップショットの差分を先に確認します。
- 新しい Minestom は配置 API を正本にします。初回移行が済む前に起動すると未移行の配置は表示されません。旧版へ戻す場合はサーバーの停止中に API・ゲームと DB の退避版を揃え、旧 YAML 以降の変更を照合してください。
