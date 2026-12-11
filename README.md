# AstralRecord Workspace

AstralRecord のモノレポです。ゲームサーバーの新規開発と通常の修正は `05_minestom/` で行います。作業の進め方・Skillの選択は [AGENTS.md](AGENTS.md) を参照し、各プロジェクトのルール・設計は下のプロジェクト一覧から対象プロジェクトの資料を直接参照してください。

## プロジェクト一覧

| プロジェクト | 役割 | 参照先 |
|:--|:--|:--|
| `05_minestom/` | 主系統の RPG ゲームサーバー。Java 25・Minestom 26.3（`prod` / `dev`） | [Minestom の開発・運転](05_minestom/README.md) |
| `10_plugin/AstralRecord/` | 廃止対象の旧 Paper RPG プラグイン。機能・データ・設定の移行元 | [旧 Paper 版の参照先](10_plugin/AstralRecord/README.md) |
| `10_plugin/AstralRecordLobby/` | Lobby Plugin | [ネットワークPluginのビルド](60_tool/12-build-network-plugins/README.md) |
| `10_plugin/AstralRecordProxy/` | Velocity Proxy Plugin | [ネットワークPluginのビルド](60_tool/12-build-network-plugins/README.md) |
| `10_plugin/AstralRecordGeyserExtension/` | Bedrock向けカスタムヘッド、パック配布、ダメージ数値変換 | [Extension README](10_plugin/AstralRecordGeyserExtension/README.md) |
| `10_plugin/AstralArchitect/` | AI建築候補の作成・適用 | [AstralArchitect README](10_plugin/AstralArchitect/README.md) |
| `20_api/AstralRecordApi/` | ゲームサーバーと Web、ネットワーク用プラグインが共用する REST API | [APIの探し方](20_api/AstralRecordApi/README.md) |
| `30_web/AstralRecordWeb/` | 管理・公開用Web UI | [Webの資料](#astralrecord-web) |
| `30_web/AstralRecordControl/` | サーバー運転・予約・バックアップの独立管理系 | [AstralRecordControl README](30_web/AstralRecordControl/README.md) · [作業ルール](30_web/AstralRecordControl/WORKING_RULES.md) |
| `00_docs/20_ゲームデザイン設計書/` | ゲームデザイン設計書・バランス指標・HTML資料 | [DPS指標](00_docs/20_ゲームデザイン設計書/DPS指標.md) · [HTML資料の作成ルール](00_docs/20_ゲームデザイン設計書/HTML資料の作成ルール.md) · [HTML資料のデザイン](00_docs/20_ゲームデザイン設計書/HTML資料のデザイン.md) |
| `00_docs/40_Database設計書/` | SQL Serverのスキーマ・テーブル定義 | [Database設計書](00_docs/40_Database設計書/README.md) |
| `40_filebase/` | YAML・JSONのマスタデータ | [Filebaseの資料](#astralrecord-filebase) |
| `50_resourcepack/` | Java / Bedrock 向けリソースパック | [Resource Packの資料](#astralrecord-resource-pack) |
| `60_tool/` | ビルド・配置・開発ツール | [ツール一覧・運用手順](60_tool/README.md) |

## コミットルール

対象ファイルの選別・除外対象・メッセージ形式は [COMMIT_RULES.md](COMMIT_RULES.md) を参照してください。

## AstralRecord API

- [APIの探し方](20_api/AstralRecordApi/README.md)から、Controller、利用側のコード、APIの実装・テスト規約を確認できます。
- [ネットワーク運用手順](60_tool/14-management-db-migrate/README.md#ネットワーク管理の初回導入): ManagementDBを含む初回配置。

## AstralRecord ゲームサーバー

- `dev` / `prod` への参加、ローカルでの起動、ビルドとテストの手順を確認します。[Minestom の開発・運転](05_minestom/README.md)
- 起動入口、各ゲーム機能、API 連携、辞書の実装場所を確認します。[Minestom の設計目次](05_minestom/docs/ARCHITECTURE.md)
- コマンドの補完、プレイヤー状態の保存、GUI の設計判断を確認します。[コマンドのタブ補完](05_minestom/docs/コマンドのタブ補完.md) · [プレイヤー状態の保存](05_minestom/docs/プレイヤー状態の保存.md) · [GUIの可否表示](05_minestom/docs/GUIの可否表示.md)

Lobby、Proxy、Geyser 拡張、AstralArchitect はそれぞれのプロジェクトで開発・運用します。REST API、Filebase、Java／統合版のリソースパックは共用です。

## AstralRecord Web

`30_web/AstralRecordWeb/AstralRecordWeb/` は ASP.NET Core Razor Pages によるWeb UIです。ページは `Pages/` に配置し、Page Modelパターンを使用します。

- [ページ作成・変更手順](30_web/AstralRecordWeb/README.md): ファイル構成、責務分割、UI・API契約・導線の確認。
- [Razor Pages](30_web/AstralRecordWeb/AstralRecordWeb/Pages) と [Webの設定・認証](30_web/AstralRecordWeb/AstralRecordWeb/Program.cs)。
- [Webログイン変更時の配置](60_tool/14-management-db-migrate/README.md#webログイン変更時の配置)。
- [06 Web ビルド・配布](60_tool/06-deploy-web/README.md) から Web サイトを単独で更新できます。
- [配置・DB更新手順](60_tool/README.md) に API/Web 配置前の migration と単独復旧の手順をまとめています。

## AstralRecord Filebase

- [ファイルベースの作業ガイド](40_filebase/README.md)から、作業に合うカテゴリ別設計、スキーマ、作成・確認手順を参照できます。
- [型・定数の生成手順](60_tool/README.md): 共有ステータス・タグカタログ変更後の再生成と検証。

フォルダ直下のスキーマMarkdownは `docs.<name>.YAMLスキーマ定義.md` とします。Obsidianで非表示になる `.` 始まりの名前は使いません。SQL Serverの定義は [Database設計書](00_docs/40_Database設計書/README.md) で管理します。

## AstralRecord Resource Pack

Java 版と統合版にダメージ数値、アクションリング、アイテムモデルのリソースパックを配布します。対象バージョン、ビルド、配布方法は [Resource Pack README](50_resourcepack/README.md) と [作業ルール](50_resourcepack/docs/作業ルール.md) を参照してください。
