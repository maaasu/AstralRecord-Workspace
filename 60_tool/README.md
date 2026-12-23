# 60_tool — 開発・配布・運用ツール

AstralRecord の運用・配布・開発ツール群です。番号採番は廃止し、役割別の 4 カテゴリで管理します。  
日常のマスター編集・配布操作は [`master-data-editor/`](master-data-editor/DESKTOP.md)（デスクトップアプリ）から実行します。

## ディレクトリ構成

```text
60_tool/
  master-data-editor/   # 独立 GUI アプリ（マスター編集・統計・配布実行）
  deploy/               # 現行の配布・更新ツール（エディタ / ゲーム内から呼出）
  db/                   # DB マイグレーション・再構築・配置 DB（裏方）
  dev/                  # 開発補助・型生成・AI / Control 導入（裏方）
  invoke-powershell7.ps1 / build-tools.example.json
```

## 1. マスターデータエディタ（日常の主入口）

| 用途 | 場所 | 資料 |
|---|---|---|
| マスター編集・プレイ統計・配布実行アプリ | `master-data-editor/` | [利用者ガイド](master-data-editor/DESKTOP.md) · [開発・ビルド](master-data-editor/README.md) · [Android接続](master-data-editor/ANDROID.md) |

## 2. `deploy/` — 配布・更新ツール

| ディレクトリ | 役割 | CLI 入口 |
|---|---|---|
| `deploy/minestom-dev/` | Minestom `dev` / `prod` のビルド・配布・復旧 | `deploy-dev.bat` / `deploy-prod.bat` ([手順](deploy/minestom-dev/README.md)) |
| `deploy/minestom-hotswap/` | 稼働中 Minestom `dev` のメソッド差し替え | `hotswap.bat` ([手順](deploy/minestom-hotswap/README.md)) |
| `deploy/dev-content-reload/` | TS・関連 YAML・差分 RP の高速同期（ゲーム内 `/content reload` から自動実行） | `reload.bat` ([手順](deploy/dev-content-reload/README.md)) |
| `deploy/master-data-reload/` | Dev 専用 Filebase 同期・API seed・候補保存 | `reload.bat` ([手順](deploy/master-data-reload/README.md)) |
| `deploy/api-resourcepack/` | API と Java / Bedrock パックの Dev ビルド・確認版の Prod 配布 | `deploy-prod.bat` / `deploy-dev.bat` ([手順](deploy/api-resourcepack/README.md)) |
| `deploy/web/` | AstralRecord Web のビルド・配布 | `deploy.bat` ([手順](deploy/web/README.md)) |
| `deploy/astralarchitect/` | AstralArchitect プラグインのビルド・配置 | `deploy.bat` |
| `deploy/network-plugins/` | Lobby / Proxy / Geyser 拡張の JAR ビルド・配置 | `build.bat` ([手順](deploy/network-plugins/README.md)) |
| `deploy/maintenance/` | Dev → Prod 移行のメンテナンス配布と共通処理 | `run.bat` ([手順](deploy/maintenance/README.md)) |
| `deploy/_shared/` | `master-data-reload`・`api-resourcepack`・`web` が共用する配布エンジンと `deploy-*.local.json` | 内部共有 |

## 3. `db/` — DB 管理ツール（普段触らない）

| ディレクトリ | 役割 | CLI 入口 |
|---|---|---|
| `db/migrate-game/` | ゲーム DB（AstralRecord）の非破壊 migration | `migrate.bat` ([手順](db/migrate-game/README.md)) |
| `db/migrate-management/` | ManagementDB の非破壊 migration | `migrate.bat` ([手順](db/migrate-management/README.md)) |
| `db/migrate-history/` | HistoryDB の非破壊 migration | `migrate.bat` ([手順](db/migrate-history/README.md)) |
| `db/rebuild/` | **既存データ削除あり**のゲーム用 3DB 再構築・seed | `rebuild.bat` ([手順](db/rebuild/README.md)) |
| `db/reset-keep-notes/` | リリースノートを保持してゲーム用 3DB を再作成 | `reset.bat` ([手順](db/reset-keep-notes/README.md)) |
| `db/player-migration/` | 大規模仕様変更時のプレイヤー一括移行 | `run.bat` ([手順](db/player-migration/README.md)) |
| `db/world-placement/` | `WorldPlacementDevDB` / `WorldPlacementDB` の作成・初回取り込み | [手順](db/world-placement/README.md) |

## 4. `dev/` — 開発補助・インフラ導入

| ディレクトリ | 役割 | CLI 入口 |
|---|---|---|
| `dev/codegen-status/` | 共有ステータスカタログから C# / TS 型を生成（`-Check` 対応） | `generate.bat` ([手順](dev/codegen-status/README.md)) |
| `dev/codegen-tags/` | 共有タグカタログから C# / TS 型を生成・検証（`-Check` 対応） | `generate.bat` ([手順](dev/codegen-tags/README.md)) |
| `dev/worktree-cleanup/` | マージ済み worktree / ブランチの定期整理 | `cleanup.bat` / `Register-WorktreeCleanupTask.ps1` |
| `dev/spawner-planner/` | ワールド地形解析スキャナーとスポナー配置案生成 | [手順](dev/spawner-planner/README.md) |
| `dev/agent-config/` | Codex / Claude Code スキルリンク・作業ライブ | `link-skills.ps1` / `work-live/start.ps1` |
| `dev/control-deploy/` | AstralRecordControl の導入・更新・実機設定メモ | [導入メモ](dev/control-deploy/APP-01-MC-01-DEV-01.md) · [手順](dev/control-deploy/README.md) |
| `dev/control-gate/` | 配布時の予約・資源保護共通モジュール | 内部共有 |

## 実行環境の共通設定

- **PowerShell 7**: `PATH` に `pwsh` がない場合は `60_tool/powershell7.local.json` に `{"executablePath":"C:\\path\\to\\pwsh.exe"}` を置きます。
- **JDK / Maven / .NET SDK**: `PATH` にない場合は `build-tools.example.json` を `build-tools.local.json` にコピーして絶対パスを指定します（`60_tool/invoke-powershell7.ps1` が実行時だけ一時適用します）。

## 肥大化防止ルール（ツール運用規約）

1. **配置ルール**: `60_tool/` 直下に新しいフォルダや `.bat` を追加しない。必ず `deploy/`・`db/`・`dev/` のいずれかに配置し、番号採番は行わない。
2. **使い捨て・廃止ツールの削除**: 一回限りの移行スクリプトや廃止された環境向けツールは完了後に削除する（必要時は Git 履歴から参照する）。
3. **ドキュメント上限**: 各 `README.md` / `docs/*.md` は **150行以内**を目安とし、「目的・使い方・設定/保存先・破壊的注意点」だけを書く。画面を見れば分かる細かい UI 操作や、完了済みの日付付き検証ログを追記しない。同じ内容を複数ファイルへ重複記載せずリンクで参照する。
4. **テスト最小化**: 趣味プロジェクトとして開発速度を優先する。運用スクリプト単位の過剰なテストは作らず、デグレ防止に必須の最小コアテストのみを維持する。
5. **生成物のローテーション**: `master-data-editor/dist/desktop/` などのローカル配布物は最新＋直近1世代のみ残し、古い ZIP や一時フォルダを残さない。
