# 60_tool — 開発・配布・運用ツール

目的から入口を選び、環境を変更したときは [設定一覧と新環境の確認事項](CONFIGURATION.md) を確認してください。BATと専用ディレクトリは同じ番号と名前で対応します。BATはどのカレントディレクトリからでも実行できます。

## 普段使う入口

| 目的 | 入口 | 責務・手順 |
|---|---|---|
| マスタ編集と更新ツールをアプリで使う | `AstralRecordMasterEditor.exe` | ZIP 展開型の Windows アプリ。マスタ編集、03・01・09・12・16 の計画・実行・結果。[デスクトップ版](05-master-data-editor/DESKTOP.md) |
| Minestom Dev2 を再起動して更新する | `01-deploy-debug.bat` | ビルド・テスト後、無人時に正常停止・配布・起動。[01番の手順](01-deploy-debug/README.md) |
| Minestom Dev2 をホットスワップする | `02-deploy-debug-plugin-only.bat` | 起動中の JVM で互換性のあるメソッド本体を更新。[02番の手順](02-deploy-debug-plugin-only/README.md) |
| 従来の Paper Dev を更新する | `paper-deploy-debug.bat` | API・Web・Plugin・Filebase の既存配布・seed・パッチ公開。`-PluginOnly` で Paper プラグインのみ。[Paper Dev の手順](01-deploy-debug/Paper.md) |
| マスタだけ更新する | `03-master-data-reload.bat` | 01の`-MasterDataOnly`。Filebase同期・seed・再読込または起動待ち・パッチ公開。[マスタ反映](03-master-data-reload/README.md) |
| マスタを編集する | `05-master-data-editor.bat` | 独立したローカルアプリをビルド・起動。[エディタ](05-master-data-editor/README.md) |
| Dev/Buildから各サーバーへ配布する | `16-maintenance.bat` | JAR・配置データ・World等の配布、起動待ち、パッチ公開。[メンテナンス配布](16-maintenance/README.md) |
| Minestom Dev2 をビルド・テスト・配布する | `19-minestom-dev2-deploy.bat` | `05_minestom` の正本を DEV-01 の `99_Dev` に反映する。[手順と復旧](19-minestom-dev2-deploy/README.md) |
| Claude・Codex の古い作業ツリーを整理する | `18-worktree-cleanup.bat` | 取り込み済みの作業ツリーとブランチを整理し、管理ファイルと最新ログを更新。日次実行はメインワークスペースで `18-worktree-cleanup/Register-WorktreeCleanupTask.ps1` を実行して登録する。[対象と登録手順](../.codex/skills/astralrecord-prune-codex-worktrees/SKILL.md#日次実行) |

01/02のプロセス対象はDevだけです。01はBuild・Channelが稼働中でも実行でき、`devWorkflow.controlDevLifecycle.enabled=true`ならDevの正常停止・起動をControlで自動実行します。共有API・DB・Filebaseを更新する範囲は従来と同じです。入場制限は運用者が維持します。03の共有API構成は共有RPGの停止確認を維持し、Dev専用APIと自動再読込が有効なら稼働中Devも使用できます。16の停止・起動は運用者が行います。プレイヤーの更新は次回ログイン時です。

## 限定した配布・復旧

| 目的 | 入口 | 責務・手順 |
|---|---|---|
| AstralArchitectを更新する | `09-astralarchitect-build-deploy.bat` | Mavenテスト・ビルド後、`AstralArchitect.jar`だけ配置。`-BuildOnly`で配置省略 |
| API/Webだけ更新する | `10-release-management-deploy.bat` | Legacy運用のAPI/Web配布。`-PreflightOnly`で検査。[API/Web配布](10-release-management-deploy/README.md) |
| プレイヤーを一括更新する | `17-player-patch-migration.bat` | 大きな仕様変更・復旧時のPreview/Commit。[一括更新](17-player-patch-migration/README.md) |

17は日常更新とは独立した明示操作です。01/02/03/16から全員分の一括更新は行いません。

## DBを管理する

| 目的 | 入口 | 対象・手順 |
|---|---|---|
| ゲームDBへmigrationを適用する | `13-db-migrate.bat` | AstralRecord。[migration](13-db-migrate/README.md) |
| 管理DBへmigrationを適用する | `14-management-db-migrate.bat` | ManagementDB。[管理DB migration](14-management-db-migrate/README.md) |
| 履歴DBへmigrationを適用する | `15-history-db-migrate.bat` | HistoryDB。[履歴DB migration](15-history-db-migrate/README.md) |
| ゲーム用3DBを再構築する | `04-db-rebuild.bat` | **既存データを削除**して再構築・seed。[DB再構築](04-db-rebuild/README.md) |
| リリースノートを保持して3DBを再作成する | `11-db-reset-except-release-notes.bat` | リリースノート送信情報を退避・復元し、他のゲームデータを初期化。[DBリセットと復旧](11-db-reset-except-release-notes/README.md) |

13/14/15は登録済みの非破壊migrationの適用・スキーマ検査です。04/11は初期化操作なので日常更新の代わりには使いません。ManagementDBは長期保持対象で、ゲームDB再構築・リセットの対象外です。

`WorldPlacementDevDB` / `WorldPlacementDB` も長期保持対象です。スポナー・NPC・テレポーターの専用DB作成、Devの既存配置移行、API起動は [ワールド配置管理](world-placement/README.md) を使用します。04/11はこの2DBを含む既定3DB以外への接続設定を拒否します。

APIを含む01/10では、配置前にゲーム・History・Managementのmigrationを実行します。いずれかの失敗時はAPI/Webを配置しません。

## 開発時だけ使う

| 目的 | 入口 | 責務・手順 |
|---|---|---|
| エディタのフロントだけビルドする | `06-master-data-editor-build.bat` | [エディタ](05-master-data-editor/README.md)の起動・配置前準備 |
| 共有ステータスの型を生成する | `07-generate-status-types.bat` | Kotlin/C#/TypeScript生成。[ステータス生成](07-generate-status-types/README.md) |
| 共有タグの型を生成・検査する | `08-generate-tag-types.bat` | Java/C#/TypeScript生成とfilebaseの参照検査。[タグ生成](08-generate-tag-types/README.md) |
| ネットワーク用Pluginをビルドする | `12-build-network-plugins.bat` | Lobby/Proxy/Geyser ExtensionのJAR生成。[ネットワークPlugin](12-build-network-plugins/README.md) |
| Claude と Codex の作業を確認する | `agent-config/work-live/start.ps1` | ローカル記録から依頼の流れをブラウザーで表示。[作業ライブ](agent-config/work-live/README.md) |

07/08の`-Check`は生成漏れの検査です。12はローカルに成果物を生成し、配布は16の責務です。

## ワールドの解析と移行

- [スポナー配置プレビュー](spawner-planner/README.md): コピーしたワールドの全域解析、地域別のモブ・実レベル・再配置案と未配置理由をマスタデータエディタの地図で確認します。
- [エリヴァのワールド名移行](world-identity-migration/README.md): 停止中Devのワールド・保存済み配置・Xaero地図の識別子をバックアップ付きで移行します。共有マスタの公開は別工程です。

## Controlの導入・管理

[control-deploy](control-deploy/README.md) は独立管理Web・Agent・Runner・CLIのpublish、登録、更新、運用有効化を担当します。ゲーム内容を配布するツールとは導入手順が異なります。

[control-gate](control-gate/README.md) は従来の Paper 配布と03/16/17の実行予約と資源保護を担当する共通ライブラリです。通常は直接実行しません。Control管理markerがあるPCでは、`controlGate`未設定のLegacy実行は拒否されます。[新環境の導入メモ](control-deploy/APP-01-MC-01-DEV-01.md)と[現在の接続状況](CONFIGURATION.md#2026-10-20の実環境確認)を参照してください。

[world-identity-migration](world-identity-migration/README.md) はエリヴァ超大陸の旧ワールド識別子をオフラインで一度だけ移行する補助ツールです。通常の配布入口からは呼び出しません。

## 実装の責務

| ディレクトリ・ファイル | 担当すること | 呼び出し元 |
|---|---|---|
| `01-deploy-debug/dev-update.ps1` | Paper Dev 更新の案内・状態管理 | `paper-deploy-debug.bat`、03 |
| `01-deploy-debug/deploy-debug.ps1` | ビルド、DB migration、ファイル配置、API/Web配置前検査 | Dev更新・10 |
| `02-deploy-debug-plugin-only/runs/` / `03-master-data-reload/runs/` | 従来の Paper プラグイン更新・マスタ反映の実行記録 | Paper 配布、03 |
| `10-release-management-deploy/` | API/Web配布の手順 | 10 |
| `16-maintenance/` | ファイル配布、診断、復旧、起動確認、パッチ公開の共通処理 | 16、Dev更新、17 |
| `17-player-patch-migration/` | プレイヤー一括移行のPreview/Commit | 17 |
| `04-db-rebuild/` / `11-db-reset-except-release-notes/` | DB初期化と復旧 | 04/11 |
| `13-db-migrate/` / `14-management-db-migrate/` / `15-history-db-migrate/` | DBごとのmanifest検査・適用。15は13のrunnerを共有 | 13/14/15、API配布 |
| `09-astralarchitect-build-deploy/` | AstralArchitectだけのビルド・配布 | 09 |
| `12-build-network-plugins/` | ネットワークPluginのビルド | 12 |
| `05-master-data-editor/` | マスタ編集アプリ。06でビルドするフロントエンドと出力も格納 | 05/06 |
| `07-generate-status-types/` / `08-generate-tag-types/` | 共有カタログから型生成 | 07/08 |
| `control-deploy/` / `control-gate/` | Controlの導入・共通gate | 管理者手順・保守入口 |
| `03-master-data-reload/legacy/` | **旧詳細操作**のFilebase同期・API seed。03は使用しない | PS1直接実行のみ |
| `invoke-powershell7.ps1` | PowerShell 7の検出・起動とビルド環境の設定 | 01/02/03/09/10/12/16/17 |
| `tests/` | 複数のDBツールにまたがる保護・移行検証 | 開発時 |

Control・ワールド解析・環境切替などの補助ツールは、それぞれの用途名で参照できます。番号付け前のローカル設定や履歴を移す手順は [設定ガイド](CONFIGURATION.md#番号付きディレクトリへの移行) を参照してください。

## 実行環境と設定

01/02/03/09/10/12/16/17はPowerShell 7を使用します。PATHに`pwsh`がない場合は、Git管理外の`powershell7.local.json`に`{"executablePath":"C:\\path\\to\\pwsh.exe"}`を設定します。bootstrapはOSのPATH変更・インストールを行いません。

bootstrapは子PowerShellを起動する間だけコンソール出力とPowerShellの外部コマンド出力をUTF-8へ揃え、終了時に元の設定へ戻します。CP932のコンソールから実行しても、.NETの日本語パスや診断を捕捉する配布ログが文字化けしないようにします。既存ログやSQLファイルの文字コードを再変換する処理は行いません。

同じ入口のビルド用Java・Maven・.NET SDKがPATHにない場合は、`build-tools.example.json`を`build-tools.local.json`へコピーし、導入済みツールの絶対ディレクトリを指定します。`javaHome`は`bin/java.exe`と`bin/javac.exe`を持つ JDK のディレクトリです。本体の 26.3 用ビルドには JDK 25 を指定します。`mavenHome`は`bin/mvn.cmd`を持つMaven、`dotnetRoot`はSDKを導入した`dotnet.exe`のディレクトリです。必要な項目だけ指定できます。bootstrapは指定内容をすべて検査してから、そのプロセスと子プロセスだけのPATHへ追加し、JAVA_HOME/DOTNET_ROOTも合わせます。Windowsのユーザー・システム環境変数や配布設定は変更しません。runtimeだけの.NET配置ではビルドできないため、`dotnet --list-sdks`でも確認してください。

設定の優先順位、APP-01/MC-01/DEV-01の配置、秘密値の参照先、移行未完了事項は [CONFIGURATION.md](CONFIGURATION.md) にまとめています。各ツールの細かい引数・テスト・復旧方法は、上表から担当ディレクトリのREADMEを参照してください。

Filebase・証明書・Controlの切替準備は [新環境への切替](environment-cutover/README.md) にまとめています。
