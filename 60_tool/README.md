# 60_tool — 開発・配布・運用ツール

目的から入口を選び、実機配置の詳細は [APP-01 / MC-01 / DEV-01 導入メモ](control-deploy/APP-01-MC-01-DEV-01.md) と各ツールの README を確認してください。BATと専用ディレクトリの対応は「実装の責務」を参照してください。BATはどのカレントディレクトリからでも実行できます。

## Minestom の開発

| 目的 | 入口 | 責務・手順 |
|---|---|---|
| Minestom `dev` を再起動して更新する | `01-deploy-debug.bat` | ビルド・テスト後、無人時に正常停止・配布・起動。`-KeepStopped` で停止中の `dev` に配置し、`-RecoverOnly` で中断した配布を復旧できます。[01番の手順](01-deploy-debug/README.md) |
| Minestom `prod` をビルド・配布する | `01-deploy-prod.bat` | ビルド・テスト後、停止中の MC-01 `10_Prod` へ配置します。 |
| 本番 API・リソースパックを配布する | `05-deploy-api-resourcepack.bat` | 本番 API と `manifest.json` 向け Java/Bedrock パックを更新。[05番の手順](05-deploy-api-resourcepack/README.md) |
| 開発 API・リソースパックを配布する | `05-deploy-dev-api-resourcepack.bat` | Dev API と `manifest-dev.json` 向けパックを更新（本番 `manifest.json` と参照中 ZIP を保護）。 |
| Minestom `dev` をホットスワップする | `02-minestom-hotswap.bat` | 起動中の JVM で互換性のあるメソッド本体を更新（互換入口: `02-minestom-dev2-hotswap.bat`）。[02番の手順](02-deploy-debug-plugin-only/README.md) |
| TS・関連 YAML・差分 RP を高速同期する | `dev-content-reload.bat` | TypeScript 増分ビルド・TS 関連 YAML 差分同期＆Dev API 高速シード・Java 差分オーバーレイパック生成を 3 並列実行（通常はゲーム内 `/content reload` から自動実行）。[高速コンテンツ同期](dev-content-reload/README.md) |

01・02 は呼び出した作業ツリーの `05_minestom` を使用します。配布は DEV-01 で行い、稼働中は Dev2 を起動した Windows セッションを使います。ビルド・テストのみを行う場合は `-BuildOnly` を指定します。API・パックと Dev2 本体を同時に更新する場合は、05 の成功後に 01 を実行します。

## マスタと周辺ツール

| 目的 | 入口 | 責務・手順 |
|---|---|---|
| マスタ編集と更新ツールをアプリで使う | `AstralRecordMasterEditor.exe` | マスタ編集、Minestom Dev2 の更新、API・パックと Web の配布、共有マスターや周辺ツールの計画・実行。[デスクトップ版](05-master-data-editor/DESKTOP.md) |
| 共有マスターを反映する | `03-master-data-reload.bat` | 共用のマスター反映処理で Filebase 同期・seed・再読込確認・パッチ公開を行います。[マスタ反映](03-master-data-reload/README.md) |
| Claude・Codex の古い作業ツリーを整理する | `18-worktree-cleanup.bat` | 取り込み済みの作業ツリーとブランチを整理し、管理ファイルと最新ログを更新。日次実行はメインワークスペースで `18-worktree-cleanup/Register-WorktreeCleanupTask.ps1` を実行して登録する。[対象と登録手順](../.codex/skills/astralrecord-prune-codex-worktrees/SKILL.md#日次実行) |

03 の共有 API 構成では、共有 RPG の停止を確認してから反映します。Dev 専用 API と自動再読込が有効な環境では、稼働中の Dev にも反映できます。

## 旧 Paper 環境の移行・互換運用

| 目的 | 入口 | 責務・手順 |
|---|---|---|
| 旧 Paper Dev を運用・照合する | `paper-deploy-debug.bat` | API・Web・Paper プラグイン・Filebase の配布・seed・パッチ公開。Paper プラグインのみを更新する場合は `-PluginOnly` を指定します。[旧 Paper Dev の手順](01-deploy-debug/Paper.md) |
| 現行チャネルやネットワークへ配布する | `16-maintenance.bat` | 旧 RPG 環境の JAR・配置データ・ワールドと、ネットワークプラグインの配布。[メンテナンス配布](16-maintenance/README.md) |

旧 Paper Dev の更新では `devWorkflow.controlDevLifecycle.enabled=true` で Dev の正常停止・起動を Control に任せられます。16 の停止・起動と入場制限は運用者が管理し、プレイヤーデータの更新は次回ログイン時に行います。Minestom への切替・復旧手順は [単一ゲーム構成の切替・復旧手順](control-deploy/SINGLE-GAME-CUTOVER.md) を参照してください。

## 限定した配布・復旧

| 目的 | 入口 | 責務・手順 |
|---|---|---|
| Web サイトを更新する | `06-deploy-web.bat` | AstralRecord Web を Release ビルドし、設定された Web サイトへ配置します。`-BuildOnly` でビルドのみ実行します。[06番の手順](06-deploy-web/README.md) |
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

API を配置する 05、`paper-deploy-debug.bat`、10 では、配置の前にゲーム・History・Management の migration を実行し、成功後に API を配置します。06 は Web サイト単独の配置です。ManagementDB の移行を伴う場合は、Web の配置前に [管理DBの移行手順](14-management-db-migrate/README.md) を確認してください。

## 開発時だけ使う

| 目的 | 入口 | 責務・手順 |
|---|---|---|
| 共有ステータスの型を生成する | `07-generate-status-types.bat` | API とエディタ向けの C#・TypeScript を生成。[ステータス生成](07-generate-status-types/README.md) |
| 共有タグの型を生成・検査する | `08-generate-tag-types.bat` | API とエディタ向けの C#・TypeScript を生成し、Filebase 全体の参照を検査。[タグ生成](08-generate-tag-types/README.md) |
| ネットワーク用Pluginをビルドする | `12-build-network-plugins.bat` | Lobby/Proxy/Geyser ExtensionのJAR生成。[ネットワークPlugin](12-build-network-plugins/README.md) |
| Claude と Codex の作業を確認する | `agent-config/work-live/start.ps1` | ローカル記録から依頼の流れをブラウザーで表示。[作業ライブ](agent-config/work-live/README.md) |

07・08 の `-Check` は生成漏れの検査です。移行前の Paper 版出力も含めて生成・検査する場合は `-IncludeLegacyPaper` を追加します。12 はローカルに成果物を生成し、配布には 16 を使います。

## ワールドの解析と移行

- [スポナー配置プレビュー](spawner-planner/README.md): コピーしたワールドの全域解析、地域別のモブ・実レベル・再配置案と未配置理由をマスタデータエディタの地図で確認します。
- [エリヴァのワールド名移行](world-identity-migration/README.md): 停止中Devのワールド・保存済み配置・Xaero地図の識別子をバックアップ付きで移行します。共有マスタの公開は別工程です。

## Controlの導入・管理

[control-deploy](control-deploy/README.md) は独立管理Web・Agent・Runner・CLIのpublish、登録、更新、運用有効化を担当します。ゲーム内容を配布するツールとは導入手順が異なります。

[control-gate](control-gate/README.md) は従来の Paper 配布と03/16/17の実行予約と資源保護を担当する共通ライブラリです。通常は直接実行しません。Control管理markerがあるPCでは、`controlGate`未設定のLegacy実行は拒否されます。[新環境の導入メモ](control-deploy/APP-01-MC-01-DEV-01.md)を参照してください。

[world-identity-migration](world-identity-migration/README.md) はエリヴァ超大陸の旧ワールド識別子をオフラインで一度だけ移行する補助ツールです。通常の配布入口からは呼び出しません。

## 実装の責務

| ディレクトリ・ファイル | 担当すること | 呼び出し元 |
|---|---|---|
| `01-deploy-debug/Update-MinestomDev2.ps1` | Minestom Dev2 のビルド・配布・復旧の受付 | 01 |
| `02-deploy-debug-plugin-only/HotSwap-MinestomDev2.ps1` | Minestom Dev2 の稼働中のメソッド差し替え | 02 |
| `19-minestom-dev2-deploy/` | Minestom Dev2 のビルド・配布・復旧 | 01 |
| `01-deploy-debug/dev-update.ps1` | 旧 Paper Dev 更新・共有マスター反映の状態管理 | `paper-deploy-debug.bat`・03 |
| `01-deploy-debug/deploy-debug.ps1` | 共用のビルド、DB migration、ファイル配置、API/Web 配置前検査 | 旧 Paper Dev 更新・03・05・06・10 |
| `02-deploy-debug-plugin-only/runs/` / `03-master-data-reload/runs/` | 従来の Paper プラグイン更新・マスタ反映の実行記録 | Paper 配布、03 |
| `10-release-management-deploy/` | API/Web配布の手順 | 10 |
| `16-maintenance/` | ファイル配布、診断、復旧、起動確認、パッチ公開の共通処理 | 16、Dev更新、17 |
| `17-player-patch-migration/` | プレイヤー一括移行のPreview/Commit | 17 |
| `04-db-rebuild/` / `11-db-reset-except-release-notes/` | DB初期化と復旧 | 04/11 |
| `13-db-migrate/` / `14-management-db-migrate/` / `15-history-db-migrate/` | DBごとのmanifest検査・適用。15は13のrunnerを共有 | 13/14/15、API配布 |
| `09-astralarchitect-build-deploy/` | AstralArchitectだけのビルド・配布 | 09 |
| `12-build-network-plugins/` | ネットワークPluginのビルド | 12 |
| `05-deploy-api-resourcepack/` | API・Java 版・統合版パックの単独配布 | 05、エディタ |
| `05-master-data-editor/` | マスタ編集アプリ、フロントエンド、デスクトップ版の配布ビルド | `AstralRecordMasterEditor.exe`、`Publish-Desktop.ps1` |
| `06-deploy-web/` | AstralRecord Web のビルドと単独配布 | 06、エディタ |
| `07-generate-status-types/` / `08-generate-tag-types/` | 共有カタログから型生成 | 07/08 |
| `control-deploy/` / `control-gate/` | Controlの導入・共通gate | 管理者手順・保守入口 |
| `dev-content-reload/` | 開発環境向けの TS・関連 YAML・Java 差分 RP の 3 並列高速同期 | `dev-content-reload.bat`・Minestom `/content reload` |
| `03-master-data-reload/legacy/` | **旧詳細操作**のFilebase同期・API seed。03は使用しない | PS1直接実行のみ |
| `invoke-powershell7.ps1` | PowerShell 7の検出・起動とビルド環境の設定 | 01/02/03/05/06/09/10/12/16/17 |
| `tests/` | 複数のDBツールにまたがる保護・移行検証 | 開発時 |

Control・ワールド解析・環境切替などの補助ツールは、それぞれの用途名で参照できます。

## 実行環境と設定

01/02/03/05/06/09/10/12/16/17はPowerShell 7を使用します。PATHに`pwsh`がない場合は、Git管理外の`powershell7.local.json`に`{"executablePath":"C:\\path\\to\\pwsh.exe"}`を設定します。bootstrapはOSのPATH変更・インストールを行いません。

bootstrapは子PowerShellを起動する間だけコンソール出力とPowerShellの外部コマンド出力をUTF-8へ揃え、終了時に元の設定へ戻します。CP932のコンソールから実行しても、.NETの日本語パスや診断を捕捉する配布ログが文字化けしないようにします。既存ログやSQLファイルの文字コードを再変換する処理は行いません。

同じ入口のビルド用Java・Maven・.NET SDKがPATHにない場合は、`build-tools.example.json`を`build-tools.local.json`へコピーし、導入済みツールの絶対ディレクトリを指定します。`javaHome`は`bin/java.exe`と`bin/javac.exe`を持つ JDK のディレクトリです。本体の 26.3 用ビルドには JDK 25 を指定します。`mavenHome`は`bin/mvn.cmd`を持つMaven、`dotnetRoot`はSDKを導入した`dotnet.exe`のディレクトリです。必要な項目だけ指定できます。bootstrapは指定内容をすべて検査してから、そのプロセスと子プロセスだけのPATHへ追加し、JAVA_HOME/DOTNET_ROOTも合わせます。Windowsのユーザー・システム環境変数や配布設定は変更しません。runtimeだけの.NET配置ではビルドできないため、`dotnet --list-sdks`でも確認してください。

各ツールの細かい引数・テスト・復旧方法は、上表から担当ディレクトリのREADMEを参照してください。実機配置は [APP-01 / MC-01 / DEV-01 導入メモ](control-deploy/APP-01-MC-01-DEV-01.md) を参照してください。

Filebase・証明書・Controlの切替準備は [新環境への切替](environment-cutover/README.md) にまとめています。
