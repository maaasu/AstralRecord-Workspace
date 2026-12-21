# ワールド配置の管理（WorldPlacementDB / 専用 API）

モブスポナー・NPC・テレポーター・訓練用カカシ・採集スポナー・固定テキスト・記録看板の配置を専用 SQL Server DB へ保存し、API から取得します。正本は Dev の `WorldPlacementDevDB`、チャンネル向けは `WorldPlacementDB` です。どちらもゲーム DB 初期化の対象外です。モブ・召喚ルールの定義は Filebase、テレポーターの解放履歴はプレイヤー DB に残ります。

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
- **チャンネル同期**: `60_tool/deploy/maintenance/` の確認済みワールド版を使います。API 更新前の配置候補は再作成してください。各環境の GET は `revision` と保存済み配置 JSON 原文の UTF-8 に対する `contentSha256` を返します。`POST /api/world-placements/sync` には確認時の `expectedDevRevision`、`expectedChannelRevision`、`expectedDevSha256`、`expectedChannelSha256` が必須です。API は両行をロックし、どれかが異なる場合は更新前に HTTP 409 を返します。

## 既存の配置ファイルを初回取り込みする

運転中の読み書きを止め、Dev・本番の配置 DB と各サーバーの `data` を退避します。両環境にある `gathering_spawners.yml`、`text_displays.yml`、`server_records.yml` に差があれば先に照合してください。配置用の専用 API・共有 API・編集ツールを同じ DTO の版へ更新してから取り込みます。旧 API で書き込むと新しい種類が失われるおそれがあります。

```powershell
$tool = '60_tool/db/world-placement/WorldPlacementDbTool.csproj'
$worlds = '40_filebase/60.features.world'
dotnet run --project $tool -- --settings $devSettings --import $devData --worlds $worlds
dotnet run --project $tool -- --settings $devSettings --import $devData --worlds $worlds --apply $digest
```

- `$devSettings` は配置用 API の非公開設定、`$devData` は Dev の `data`、`$digest` は1回目の結果を確認して指定するハッシュです。DB に接続せず確認する場合は `--settings $devSettings` を `--snapshot $snapshot`（配置 API の GET 応答を保存した JSON）に替えます。
- この取り込みは `WorldPlacementDevDB` への追加のみです。元ファイルは消しません。入力ファイルの欠落は種類ごとに報告し、全件空なら中止します。重複座標・表示 ID 衝突・未知のワールド・確認後の変更も中止します。同一の取り込み済み配置は追加しません。
- Dev で表示と座標を確認し、Dev 限定の配置も含めた全件の同期対象を照合してから既存の配置同期で `channels` に公開します。本番側の独自配置も同期で置換されるため、両スナップショットの差分を必ず確認してください。
- 新しい Minestom は配置 API を正本にします。初回移行が済む前に起動すると未移行の配置は表示されません。旧版へ戻す場合はサーバーの停止中に API・ゲームと DB の退避版を揃え、旧 YAML 以降の変更を照合してください。
