# AstralRecord Master Data Editor

`40_filebase/` の YAML / JSON マスター、スキルツリー、ワールド配置、装備・進行設計、プレイ統計・パフォーマンス分析、各種配布ツールの実行を統合した開発者向けローカルアプリです。

- **利用者向け操作・起動手順**: [DESKTOP.md](DESKTOP.md)
- **Android タブレット接続**: [ANDROID.md](ANDROID.md)
- **編集操作・配布ルール**: [docs/editor-rules.md](docs/editor-rules.md)
- **ワールド配置計画**: [docs/spawner-planning.md](docs/spawner-planning.md)
- **統合バランスラボ**: [docs/balance-lab.md](docs/balance-lab.md)

## ディレクトリ構成

```text
60_tool/master-data-editor/
  README.md / DESKTOP.md / ANDROID.md
  scripts/
    Publish-Desktop.ps1        # Windows デスクトップ版のビルド・ZIP生成（自動ローテーション付き）
    Invoke-EditorToolJob.ps1   # 画面から 60_tool/deploy/* を実行するランナー
    DevWorldMapRefresh.ps1     # Dev ワールド地形地図の再生成
  docs/                        # 機能別リファレンス（要点のみ）
  src/
    SkillTreeEditor.Client/    # React + Vite フロントエンド
    SkillTreeEditor.Server/    # ASP.NET Core バックエンド
    SkillTreeEditor.Desktop/   # WPF + WebView2 デスクトップホスト
  android/                     # Android ラッパーアプリ
  tests/                       # デグレ防止用の最小コアテストのみ
```

## 必要環境

- **.NET 10 SDK**（`global.json` 準拠）
- **Node.js 24**（`.nvmrc` 準拠）
- Windows デスクトップ版の利用だけなら配布 EXE のみで動作（ランタイム同梱）。

## デスクトップ版のビルドと更新

1. 起動中の `AstralRecordMasterEditor.exe` を終了する。
2. PowerShell 7（`pwsh`）でビルドを実行する（`dist/desktop/` に ZIP 出力、古い世代は最新2世代のみ残して自動整理）：

```powershell
pwsh -NoProfile -File .\60_tool\master-data-editor\scripts\Publish-Desktop.ps1
```

3. 生成された ZIP 内の `AstralRecordMasterEditor-win-x64` で `60_tool/master-data-editor/dist/desktop/AstralRecordMasterEditor-win-x64` を差し替える。  
   日常起動ショートカットはこの固定フォルダの `AstralRecordMasterEditor.exe --workspace "C:\AstralRecord-Workspace"` を指します。

## ローカル開発と検証

### 2プロセス開発（ホットリロード）

```powershell
# 端末 1: バックエンド (http://127.0.0.1:5285)
dotnet run --project .\60_tool\master-data-editor\src\SkillTreeEditor.Server

# 端末 2: フロントエンド (http://127.0.0.1:5173)
npm --prefix .\60_tool\master-data-editor\src\SkillTreeEditor.Client run dev
```

### ビルド・最小コアテスト

```powershell
# バックエンド最小コアテスト
dotnet test .\60_tool\master-data-editor\tests\SkillTreeEditor.Server.Tests

# フロントエンド型チェック・ビルド・最小スモークテスト
npm --prefix .\60_tool\master-data-editor\src\SkillTreeEditor.Client run build
npm --prefix .\60_tool\master-data-editor\src\SkillTreeEditor.Client test -- --run
```

## 設定・ローカルデータ（Git 管理外）

| 種別 | パス |
|---|---|
| ローカル接続・AI・テレメトリ設定 | `src/SkillTreeEditor.Server/appsettings.local.json` |
| 地図更新ツール設定 | `world-map-refresh.local.json`（テンプレ: `world-map-refresh.example.json`） |
| 保存前バックアップ | `.backups/` |
| キャッシュ（アイコン / 地図 / 統計SQLite / ジョブ履歴） | `.cache/` |
| デスクトップ配布物・展開先 | `dist/desktop/` |
| WebView2・アプリ設定 | `%LOCALAPPDATA%/AstralRecord/MasterEditor/` |

> **AI アシスト設定**: 画面内入力は起動中のみ保持。永続化する場合は環境変数 `OPENAI_API_KEY` または `appsettings.local.json` の `SkillTreeEditor:Ai:ApiKey` に設定してください（Git へ登録禁止）。

## 定義変更時の保守

`40_filebase/` のスキーマ・共有ステータス・共有タグ・成長式を変更した場合は、型生成（`60_tool/dev/codegen-status/generate.bat`, `codegen-tags/generate.bat`）とエディタのフォーム・検証を同時に整合させます。詳細は [.codex/skills/_shared/filebase-editor-sync.md](../../.codex/skills/_shared/filebase-editor-sync.md) を参照してください。
