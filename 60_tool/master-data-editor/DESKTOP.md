# AstralRecord マスターデータエディタ（デスクトップ版）

## 起動と更新

- **起動**: `60_tool/master-data-editor/dist/desktop/AstralRecordMasterEditor-win-x64/AstralRecordMasterEditor.exe`（ショートカットから `--workspace "C:\AstralRecord-Workspace"` 付きで起動）。
- **ワークスペース変更**: 上部ヘッダの「ワークスペース」ボタン、または起動引数 `--select-workspace`。
- **更新**: エディタを閉じ、`scripts/Publish-Desktop.ps1` で生成した ZIP 内の `AstralRecordMasterEditor-win-x64` で展開フォルダごと差し替える（EXE だけ移動しないこと）。
- **クイック検索**: `Ctrl+P` で Filebase 全体を名前・ID・パス検索。
- **プレビュータブ**: ファイル一覧のシングルクリック、クイック検索、参照リンクから開いたマスターは斜体で表示され、次の選択で置き換わります。タブをダブルクリックするか編集すると、保存後もタブが残ります。

## 主な画面（編集ナビ / パネルメニュー）

| グループ | 画面 | 役割 |
|---|---|---|
| **データ・配置編集** | マスターデータ | `40_filebase/` の日本語フォーム・YAML/JSON 編集、検証、AI アシスト |
| | スキルツリー | 職業スキルノードの配置・接続編集 |
| | ワールド配置・編集 | 地形地図上でのスポナー・NPC・道標・受付地点の編集（[詳細](docs/spawner-planning.md)） |
| **設計・分析** | 装備・入手経路 | 職業ビルド装備・進行プリセット設計とドロップ/製作経路の確認 |
| | ゲーム進行フロー | ダンジョン・ショップ・アイテム等の進行フロー図設計 |
| | プロジェクト構成 | Dev・Prod の接続図、変更フォルダ別の反映早見表、デスクトップ版の実機確認。ツール名を選ぶと実行前の画面を開きます。 |
| | 比較・成長グラフ | 装備比較、クラス成長グラフ、統合バランスラボ（[詳細](docs/balance-lab.md)） |
| | プレイ統計・履歴 | `telemetry/` からの戦闘 DPS・未使用スキル・チャット検索・攻略履歴・パフォーマンス分析（MSPT / フレームグラフ / AI要約コピー） |
| **バージョン管理** | Git 管理 | 差分確認・ステージ・ローカルコミット・ブランチ履歴 |

- パネルのタブはドラッグで分割・移動・別ウィンドウ化でき、配置はワークスペースごとに保存されます。「パネル」→「レイアウトを初期化」で元に戻せます。
- 「プレイ統計・履歴」の参照フォルダは画面内の「フォルダ設定」から変更でき、`appsettings.local.json` に保存されます。

## ビルド・反映（画面内ツール実行）

| ツール | 内容 |
|---|---|
| Minestom Dev 更新 | Dev のビルド・テスト・配布・起動/再起動・復旧（DEV-01） |
| Minestom Dev ホットスワップ | 稼働中 Dev JVM のメソッド本体差し替え（DEV-01） |
| マスタ反映 | 共有 Filebase 同期・API seed・再読込確認・パッチ公開 |
| API・リソースパック配布 | DB migration・API・Java/Bedrock パック配布（成功後の Dev 自動更新オプションあり） |
| Web サイトのビルド・配布 | AstralRecord Web のビルド・配布 |
| AstralArchitect | AI 建築プラグインのビルド・JAR 配置 |
| ネットワークビルド | Lobby / Proxy / Geyser 拡張の JAR ビルド |
| メンテナンス配布 | ネットワークプラグイン・チャネル向け配布（計画確認後に実行） |

実行ログは「実行履歴」に保存され、アプリを閉じても実行中の処理は継続します。

## 設定・データ保存先

- **アプリ設定・WebView2 キャッシュ**: `%LOCALAPPDATA%/AstralRecord/MasterEditor/`
- **ローカル設定（API キー・Dev API・テレメトリ）**: ワークスペースの `60_tool/master-data-editor/src/SkillTreeEditor.Server/appsettings.local.json`
- **バックアップ・実行履歴・キャッシュ**: ワークスペースの `60_tool/master-data-editor/.backups/`・`.cache/`

## Android 端末からの接続

上部ヘッダの「Android接続」で受付を開始し、QR コードと登録コードで端末を登録します。手順は [ANDROID.md](ANDROID.md) を参照してください。
