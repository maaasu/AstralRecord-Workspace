# 旧 AstralRecord Paper プラグインの実装資料（参照専用）

`10_plugin/AstralRecord/` は廃止対象の旧 RPG サーバー実装です。本書は移行・切り戻し時に旧 Paper 版の仕様・設定・保存・表示を照合するための参照専用資料です。新規機能と通常修正は [Minestom の設計目次](../../05_minestom/docs/ARCHITECTURE.md) を対象とします。既存 Paper 環境の運転と復旧は [旧 Paper 版の参照先](README.md) を参照してください。

## 技術スタック・データ境界

| 分類 | 内容 |
|:--|:--|
| 言語 / API | Java / Kotlin、PaperAPI |
| 動的データ | AstralRecord API（`<repo-root>/20_api/AstralRecordApi`）経由の SQL Server（`<repo-root>/00_docs/40_Database設計書`） |
| 静的マスタ | YAML / JSON（`<repo-root>/40_filebase`） |

- Plugin は SQL Server に直接接続せず、動的データも静的マスタも AstralRecord API 経由で取得・更新する（[API の探し方](../../20_api/AstralRecordApi/README.md)）。
- 移行対象の SkillTree node/structure、shop、recipe、quest/quest_board、gathering/gathering spawner、mob spawner、dungeon は `GET /api/master-data/runtime-filebase` から起動時・再読込時に非同期取得し、準備済み snapshot 検証後に一括公開する（失敗時は旧 snapshot を維持）。ローカルへマスタのファイルコピーは作らない。
- `worldPlacements.mode: api` 環境ではスポナー・NPC・ウェイストーン配置の正本を配置 API（`worldPlacements.baseUrl` / `environment`）とし、起動時と `/worldplacements reload` で一括公開する（失敗時はローカル YAML へフォールバックしない）。運用は [ワールド配置の管理](../../60_tool/db/world-placement/README.md) を参照。
- 起動時は API 取得・解析・機能登録の完了まで参加と手動再読込を拒否する。基盤初期化や初期マスタ公開の失敗時はログ出力して正常終了し、配置 API 初回失敗時は参加を拒否したまま手動再読込を待つ。

## マスターデータ自動再読込

- `masterData.autoReload.enabled` が有効な場合、初期公開後に `pollIntervalSeconds`（最小 1 秒）間隔で非同期に `GET /api/master-data/health` を監視する。
- 初回応答は基準値として記録し、`lastSeedRunStatus = SUCCEEDED`・`lastSeedRunId != null`・`lastSucceededAt != null` を満たす未適用 Seeder 実行のみ `AstralRecord.reloadMasterData()` で再読込する。
- 全 snapshot 公開後の個別 activation 例外は警告ログを残して継続し、部分反映失敗は手動実行者またはオンライン管理者（実効権限 99）へ通知する。再読込中に新たな成功実行を検知した場合は完了後に再確認して追走する。
- API 障害・タイムアウト・JSON 解析失敗はログ記録のうえ次回監視を継続する。手動の `/masterdata reload` とは独立。

## パッケージ構成と実装規約

| パッケージ | 役割 |
|:--|:--|
| `core/` | コマンド・イベント登録の起点のみ（ロジックを置かない） |
| `feature/<feature>/` | 機能単位の実装（新機能はこの配下で完結） |
| `infrastructure/` | 横断的な技術要素のみ（ゲームロジックを含めない） |
| `src/main/resources/` | `plugin.yml`・`config.yml`・properties 類 |

- ビジネスロジックは Java 優先、Model / Repository / View などは Kotlin 可。Bukkit / Paper のスレッド制約を守り、プレイヤー表現は原則 `AstPlayer` を用いる。
- データアクセスは Repository 層に閉じ、生 SQL・ORM・直接 DB 接続を行わない。enum 管理値の文字列直書き、`System.out.println` の使用を禁止する。
- ログは `LogId` と `logger.properties`、プレイヤー通知は `PlayerMessageService`・`MsgId`・`player.properties` で管理する（`Player#sendMessage` / `AstPlayer#sendMessage` の直接利用は禁止）。
- ゴールド消費通知は確定消費額を `（消費ゴールド: {0}）` 形式で引数渡しする。プレースホルダーへ色付き表示名を代入するときは直後に `&r` を置いて後続本文の色を維持する。
- 通常アイテム tooltip は共通 Lore カテゴリ右に ` | <item ID>` を濃い灰色で表示し、それ以外のプレイヤー向け GUI・メッセージに内部 ID を出さない。
- GUI のホットバー閉じる・インベントリ切替は `HotbarShortcutGuiHolder` / `HotbarShortcutClickSupport` に統一し、状態による操作制限は入力仲裁と共通処理直前の双方で同じ判定を行う（[共通入力処理](src/main/java/io/github/maaasu/astralRecord/shared/interaction)）。
- 新規・変更の `public` メソッドには引数・戻り値・例外・前提・副作用を含む日本語 JavaDoc / KDoc を記載する。

## コマンド・ステータス・共有正規化

- 引数規約: [コマンドのタブ補完](../../05_minestom/docs/コマンドのタブ補完.md)に従い、列挙引数は英語 ID 優先（数値許容）、対象プレイヤー指定は末尾で省略時は実行者自身（コンソール省略は `PlayerMsgId.P_5305`）。
- 管理者（権限 99）の `/world time <時刻> [ワールド]` は `day`/`noon`/`sunset`/`night`/`midnight`/`sunrise`・24 時間表記・`0〜23999` tick を受け付ける。
- ステータス適用は [feature/status](src/main/java/io/github/maaasu/astralRecord/feature/status)、ダメージ計算は [DamageCalculator](src/main/java/io/github/maaasu/astralRecord/feature/combat/service/DamageCalculator.java) を参照。共有カタログ（`40_filebase/75.shared.status/v1.status_types.yml`・`76.shared.tag/v1.tags.yml`）からの旧 Paper コード生成は各 `generate.bat -IncludeLegacyPaper` を使う。
- Legacy `&` 色コードは `ColorCodeUtil` で `§` へ正規化する。Material 名は `MaterialNameResolver` で解決し、互換名 `CHAIN` は `IRON_CHAIN`、未知名は `null` を返して呼び出し側の fallback に委ねる。

## パーティクル・スキル魔法陣

- パーティクルは必ず `ParticleDisplayService` を経由し、`World#spawnParticle` / `Player#spawnParticle` の直接呼び出しや `Particle.valueOf` の直解決を行わない。固定定義は `SharedParticleDefinitions` に集約する。
- 発動者の身体・目元の装飾演出は本人を送信先から外し、線・円などの点群は最大密度候補を一括送信して閲覧者の [ParticleDensity](src/main/java/io/github/maaasu/astralRecord/feature/playersetting/model/ParticleDensity.java) を反映する。
- 統合版向け共有パーティクルは小型 `DUST`（サイズ最大 1）へ変換し、一括送信最大 96 地点・単発散布最大 4 粒・送信距離 64m の上限を守る。プレイヤースキルは専用パックを優先し、輪郭と非対応時の代替のみ送信する（[スキル演出の品質基準](../../.codex/skills/astralrecord-skill-author/references/skill-effect-quality.md)）。
- 持続するスキル魔法陣は `SkillMagicCircleRegistry` で発動者 UUID ごとに個体 UUID を登録し、満了・中断・消費・所有者解除・停止時に解除する。

## スキルツリー世代公開・runtime 同期

- マスタ再読込完了ごとに `publicationRevision` を進め、スキルツリー runtime 登録は master 公開完了後のみ行う（公開失敗時は旧 snapshot へ復元）。運用は [スキルツリーの初回導入と移行](../../60_tool/db/player-migration/README.md#スキルツリー安全編集の初回導入) を参照。
- オンライン account 評価は 5 秒周期を 100 tick に分散し、10 tick 窓・最大 32 件で session 更新・view ACK・pending 照会を 1 HTTP 要求にまとめる。専用 runtime キーを使用し、同一評価 JSON（UTF-8 SHA-256 等で照合）の場合は view を省略する。
- master 公開開始・停止で同期 epoch を進めて旧未送信要求や遅延 ACK を破棄する。batch/ACK が 404/405 の場合のみ旧 API へ account 別非同期 fallback し、1 分後に再確認する。秘密 lease token は診断出力へ含めない。

## テスト運用（移行・切り戻し作業時）

- 恒久テストはコンテンツ非依存かつ決定的に検証できる純粋ロジック・不変条件・権限境界に限定する。
- 本番 `<repo-root>/40_filebase` をテストから直接読まない（YAML parser 検証のみ `@TempDir` を使用）。
- MockBukkit 等の疑似サーバーテスト（`AdHoc*Test` / `*OneShotTest`）は一時診断専用とし、確認後にソース・依存ともすべて削除する。
