# AstralRecord Workspace

AstralRecord のモノレポです。ゲームサーバーの新規開発と通常の修正は `05_minestom/` で行います。作業の進め方・Skill の選択は [AGENTS.md](AGENTS.md)、作業別に読む資料は [開発ルールの案内表](00_docs/10_開発ルール/README.md) を参照し、各プロジェクトのルール・設計・運用手順は下のプロジェクト一覧から直接参照してください。

## プロジェクト一覧

| プロジェクト | 役割 | 参照先 |
|:--|:--|:--|
| `05_minestom/` | 主系統の RPG ゲームサーバー。Java 25・Minestom 26.3（`prod` / `dev`） | [Minestom の開発・運転](05_minestom/README.md) · [設計目次](05_minestom/docs/ARCHITECTURE.md) |
| `10_plugin/AstralRecord/` | 廃止対象の旧 Paper RPG プラグイン。機能・データ・設定の移行元 | [旧 Paper 版の参照先](10_plugin/AstralRecord/README.md) |
| `10_plugin/AstralRecordLobby/` | Lobby Plugin | [Proxy・Lobby の参加設定](10_plugin/AstralRecordProxy/README.md) · [ネットワークPluginのビルド](60_tool/deploy/network-plugins/README.md) |
| `10_plugin/AstralRecordProxy/` | Velocity Proxy Plugin | [Proxy・Lobby の参加設定](10_plugin/AstralRecordProxy/README.md) · [ネットワークPluginのビルド](60_tool/deploy/network-plugins/README.md) |
| `10_plugin/AstralRecordGeyserExtension/` | Bedrock 向けカスタムヘッド、パック配布、ダメージ数値・演出変換 | [Extension README](10_plugin/AstralRecordGeyserExtension/README.md) |
| `10_plugin/AstralArchitect/` | AI 建築候補の作成・適用 | [AstralArchitect README](10_plugin/AstralArchitect/README.md) |
| `15_client_mod/AstralBuilderMod/` | ビルダー向け Fabric クライアント MOD（建築チケット編集・提出） | [AstralBuilderMod README](15_client_mod/AstralBuilderMod/README.md) |
| `20_api/AstralRecordApi/` | ゲームサーバー・Web・ネットワークプラグインが共用する REST API | [API の探し方](20_api/AstralRecordApi/README.md) |
| `30_web/AstralRecordWeb/` | 管理・公開用 Web UI（ASP.NET Core Razor Pages） | [AstralRecordWeb README](30_web/AstralRecordWeb/README.md) · [Web ビルド・配布](60_tool/deploy/web/README.md) |
| `30_web/AstralRecordControl/` | サーバー運転・予約・バックアップの独立管理系 | [AstralRecordControl README](30_web/AstralRecordControl/README.md) |
| `00_docs/10_開発ルール/` | 複数プロジェクト・企画判断にまたがるルールと、作業別に読む資料の案内 | [開発ルールの案内表](00_docs/10_開発ルール/README.md) |
| `00_docs/20_ゲームデザイン設計書/` | ゲームデザイン設計書・バランス指標・HTML 資料 | [DPS 指標](00_docs/20_ゲームデザイン設計書/01-DPS指標.html) · [ステータス指標](00_docs/20_ゲームデザイン設計書/02-ステータス指標.html) · [装備ステータス基準](00_docs/20_ゲームデザイン設計書/03-装備ステータス基準.html) |
| `00_docs/40_Database設計書/` | SQL Server のスキーマ・テーブル定義 | [Database 設計書](00_docs/40_Database設計書/README.md) |
| `40_filebase/` | YAML・JSON のマスタデータ | [ファイルベースの作業ガイド](40_filebase/README.md) |
| `50_resourcepack/` | Java / Bedrock 向けリソースパック | [Resource Pack README](50_resourcepack/README.md) · [作業ルール](50_resourcepack/docs/作業ルール.md) |
| `60_tool/` | ビルド・配置・DB・開発ツール | [ツール一覧・運用手順](60_tool/README.md) |

## コミットルール

対象ファイルの選別・除外対象・メッセージ形式は [COMMIT_RULES.md](COMMIT_RULES.md) を参照してください。
