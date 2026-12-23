# AstralRecord Monorepo Guide

まず依頼が **質問・診断** か **変更を伴う作業** かを判定し、下のルールで入口を選びます。各プロジェクトの入口資料はルート [README.md](README.md) のプロジェクト一覧から直接参照します。

- AI ツール名の記載は現在使用する Codex と Claude Code に限る。ほかの AI もこの `AGENTS.md` の共有ルールに従う。
- プロジェクト固有のルールや設計判断は各プロジェクト配下の `README.md` / `docs/` に簡潔に追記する（`AGENTS.md` / `CLAUDE.md` の新規配置はルートのみ。汎用メモ集や多段索引は作らない）。
- Minecraft ゲームサーバーは [`05_minestom/`](05_minestom/README.md) を主系統とし、新規機能・修正・テストはここで行う。`10_plugin/AstralRecord/`（旧 Paper 版）は廃止対象であり、仕様照合・移行・切り戻しのみに使う。

## 回答・説明方針

- 原因説明・修正案・完了報告では、まず「実際にゲーム（Dev / Prod）・Web・ツールを操作したときに何が起きるか、どう変わるか」を平易な日本語で伝える。
- 関数名・エンドポイント名・DB 列名・状態名などの専門用語だけで説明を済ませない。技術的な詳細やコード上の根拠が必要な場合は、体験ベースの説明のあとに補足として簡潔に添える。
- 方針や選択肢を提示するときは、内部実装の違いではなく「それぞれを選んだ場合にプレイ体験・運用・今後の作業がどう変わるか」が判断できるように書く。
- 質問・確認事項と作業依頼が同時にあるときは、作業完了まで待たせず、先に本題の回答や要点を伝えてから作業（作業ツリー作成・編集・レビュー等）を進める。

## 実行環境・リモート操作

実機の確認や配置が必要な場合だけ以下を参照し、アクセスできなければローカルで継続します。詳細は [APP-01 / MC-01 / DEV-01 導入メモ](60_tool/dev/control-deploy/APP-01-MC-01-DEV-01.md) を参照します（Dev は `AstralRecordApiDev` / `MasterDataDB_Dev` へ分離済み）。

| PC | 共有パス | 役割 | SSH エイリアス（管理者） |
|---|---|---|---|
| `APP-01` | `\\APP-01\app-01` | Web・API・Control Web・Filebase | `ssh app-01` |
| `MC-01` | `\\MC-01\mc-01` | MC サーバー（Proxy / Lobby / Channel / Build） | `ssh mc-01` |
| `DEV-01` | `\\DEV-01\AstralRecord-Dev` | 開発サーバー（Minestom Dev 等） | ローカル実行 |

- `DEV-01` から `ssh mc-01 "<command>"` / `ssh app-01 "<command>"` で管理者権限コマンドを実行できる（新規セットアップ手順は [SSH リモート実行セットアップ手順](60_tool/dev/control-deploy/SSH-SETUP.md)）。
- 実機に対する破壊的操作（ファイル削除・サービス再起動・DB 変更・設定上書き等）は、対象と影響を明示してユーザーの承認を得てから実行する。

## マスターデータエディタ「プロジェクト構成」の同期

- サーバー・API・DB の構成、配置先 PC、ポート、接続関係、データの共有範囲、管理フォルダ、配布ツールや反映手順・反映先を変更したら、**同じ作業で**「編集ナビ → 設計・分析 → プロジェクト構成」の該当箇所も更新する。追加・廃止や実機設定だけの変更も対象とする。
- 「構成図」「反映早見表」「実機確認」の表示とリンクは [ProjectTopologyData.ts](60_tool/master-data-editor/src/SkillTreeEditor.Client/src/components/ProjectTopologyData.ts) と同階層の `ProjectTopology*`、疎通先と DB 設定の参照元は [ProjectEnvironment.cs](60_tool/master-data-editor/src/SkillTreeEditor.Desktop/ProjectEnvironment.cs) を確認する。パスワード・鍵・接続文字列は転記しない。
- レビューでは変更後の実装・設定と照合し、Dev・Prod・共通の区別、接続経路、フォルダとツールのリンク先を確認する。完了時に更新箇所・検証結果・実機で未確認の点を報告する。既存の表示で変更を反映できる場合は、更新不要と判断した根拠を示す。

## 開発・Git 実行ルール

- 資料・画面・コードは既存の規約と同種の例に揃える。改善案は理由と適用範囲を示してユーザーの承認を得てから反映する。
- プレイヤー向けメッセージ・UI 文言に「星界」「聖海」「神域」「開拓領域」「エンジンを起動」等の大げさな造語や AI っぽい装飾表現、`✦`・`✧`・`✶` 等の飾り記号を使わず、動作がそのまま伝わる平易で自然な日本語にする（意図して設計された固有名称を除く）。
- 資料・リファレンスは利用できる仕様・項目・制約を最小限に留め、冗長なサンプルコードや長大な記述例を書かない（実例は既存の実装ファイルへの参照のみを記す）。
- TypeScript のスキル・モブ・ボス定義は `@astralrecord/kit`（`cmd` / `vfx` / `vec` / `param`）の共通関数で簡潔に保ち、TypeScript 非熟練者でも調整できるよう、各設定項目・数値・演出指定に「何の設定か・なぜこの値にしているか」の日本語コメントを残す。
- モブの TypeScript は、着地点の決定やそこへ向かう動きなど他のモブでも使える処理だけを共通化し、モブ固有の技の流れ・数値・演出は各モブ定義に残す。
- スキル・モブ・ボスの演出は 3D モデル・コアシェーダー VFX のみにせず、Java 版閲覧者にも控えめなパーティクル演出を併用して立体感と手応えを補う（`vfx` 共通ヘルパーや `particleViewers: "all"` を使用）。
- コマンドを追加・変更するときは、サブコマンドや引数のタブ補完も必ず実装する（Minestom の詳細は [`05_minestom/docs/コマンドのタブ補完.md`](05_minestom/docs/コマンドのタブ補完.md)）。
- 統合版は GUI の右クリック・Shift+クリック・ドロップ操作や一部ブロックの右クリックができない前提で設計し、すべての GUI・宝箱等の操作は左クリック（通常クリック・タップ）やスニーク等の代替導線だけで完結させる（詳細は [`05_minestom/docs/GUIの演出とサウンド規約.md`](05_minestom/docs/GUIの演出とサウンド規約.md#統合版対応右クリックなしの-gui操作規約)）。
- Java 版の常設 HUD（装備スキル・現在地・クエストガイド等）は `CombatDisplay` がアクションバーを一元描画するため、各機能から `player.sendActionBar(...)` を直接呼ばず、進行情報は `ChallengeHud.Row`（固定 HUD／サイドバー）、読込・ボス進捗は BossBar / Title、単発案内は Title またはシステムチャット、スクリプトの一時通知は `CombatDisplay.showScriptActionBar` へ出す（詳細は [`05_minestom/docs/GUIの演出とサウンド規約.md`](05_minestom/docs/GUIの演出とサウンド規約.md#アクションバー直接送信の禁止と-hud-振り分け規約)）。
- 捕捉した例外を理由なく握りつぶさない。予期しない実行時例外・I/O 失敗・非同期処理の失敗・切断要因は必ずエラーログへ出力する（Minestom の詳細は [`05_minestom/docs/例外と切断ログ.md`](05_minestom/docs/例外と切断ログ.md)）。
- 接続先・秘密情報・運用上限など明確な理由がない限り、新規の設定項目や機能フラグ（設定ファイル項目・環境変数・`-D` プロパティ）を追加しない。管理者権限など既存の仕組みで制御できる機能に個別の有効化フラグを設けない。
- 現行動作の根拠は、各プロジェクトのコード・テスト・設定と共有マスターから直接確認する。
- 質問・説明・診断・読み取り専用レビューは、変更・commit・build を伴わない限り worktree を作らない。
- 差分を作る作業は原則 `$astralrecord-code-version-commit-develop` を入口とし、ローカルの専用作業ツリー（branch / git worktree）で実装・検証してローカル `develop` に反映する。既存 task worktree の差分 commit のみなら `$astralrecord-commit-current-diff` を使う。
  - 例外: 指定 filebase の単一ライター直接更新は `$astralrecord-master-data-create-direct` の適用条件を確認する。
- **メイン作業ツリーを汚さない**: 差分を伴う作業は、変更着手前に必ず専用ブランチと `C:\AstralRecord-Worktrees\<task-slug>` の worktree（リポジトリ内 `.worktrees/` は使わない）を作成する。途中で失敗・中断・ツール不足が起きても、メイン作業ツリー（`develop`）へ未コミット差分を残さず、必ずその worktree 上で停止して状態を報告する。
- **マージ規則**: ブランチを `develop` に取り込むときは、最新 `develop` へリベースしてから **必ず `git merge --no-ff` でマージコミットを残す**（`--ff-only`・squash 禁止。例外はユーザー明示時のみ）。
- 並列編集では task ごとに専用 branch / git worktree を使い、作業ツリーを共有しない。
- 無関係な未コミット差分だけを理由に停止せず、内容とステージ状態を保持して [Git スキルの分離・競合確認](.codex/skills/astralrecord-git-worktree-develop/references/unrelated-changes.md) に従う。
- リポジトリ内の資料・スクリプトは `git rev-parse --show-toplevel` から解決し、既存資料の Windows 固定パスは同一リポジトリ内に限り作業ルートへ読み替える。
- **テスト最小化（開発速度優先）**: 本プロジェクトは趣味開発のため、機能追加ごとに網羅的なテストを増やさない。更新時のデグレ対策として毎回実行する最小限のコアテストだけを維持する。
- **ドキュメント・ツール肥大化防止**: 各 `README.md` / `docs/*.md` は 150 行以内を目安に簡潔に保ち、UI を見れば分かる細かい操作説明・完了済みの日付付き検証ログ・他資料との重複記載を行わない。`60_tool/` は番号採番を禁止し、役割別カテゴリ（`master-data-editor/`, `deploy/`, `db/`, `dev/`）へ配置する（詳細は [60_tool/README.md](60_tool/README.md)）。
- 参考・確認用プレビューに画像生成 AI を使わない（実素材・描画定義でレンダリングするか実行環境でキャプチャし、作成方法を明記する）。

## Skill・サブエージェント方針

- Skill は `.codex/skills/README.md` で候補を絞り、対象 `SKILL.md` と必要な参照だけを読む（無関係な資料を先読みしない）。
- 統合入口を使う変更では分類後に対象 worker を読む（`.codex/skills` 変更は `$skill-creator`、レビュー修正は対応する fix skill）。`$astralrecord-code-version-commit-develop/references/task-routing.md` は差分あり作業でのみ読む。
- レビュー・build・test・Git・filebase 検証の詳細は各 skill を正本とし、ここへ重複記載しない。
- 独立して進められる調査・実装・レビューはサブエージェントを活用し、所有ファイルと担当範囲を明示する。前提共有や統合で品質を損なう場合は理由を示してメインエージェントが担当する。

## 文字コード

- PowerShell で UTF-8 を読むときは `Get-Content -Raw -Encoding UTF8 -LiteralPath '<absolute-path>'`、`Select-String` でも `-Encoding UTF8` を指定する。
- 既存ファイルを文字コード変換目的だけで再保存しない。
