# AstralRecord Master Data Editor

`40_filebase/` の YAML / JSON マスター、スキルツリー、ワールド配置、装備・進行設計、プレイ統計・パフォーマンス分析、各種配布ツールの実行を統合した開発者向けローカルアプリです。本書は開発・ビルド・ローカルデータ配置の入口です。

- **利用者向け操作・画面ガイド**: [DESKTOP.md](DESKTOP.md)
- **Android タブレット接続・操作**: [ANDROID.md](ANDROID.md)（APK 署名・ビルドは [android/README.md](android/README.md)）
- **UX・設計変更ルール**: [docs/editor-rules.md](docs/editor-rules.md)
- **ワールド配置計画**: [docs/spawner-planning.md](docs/spawner-planning.md) · **統合バランスラボ**: [docs/balance-lab.md](docs/balance-lab.md)

## ディレクトリ構成

```text
60_tool/master-data-editor/
  README.md / DESKTOP.md / ANDROID.md
  scripts/
    Publish-Desktop.ps1        # Windows デスクトップ版のビルド・ZIP 生成（最新2世代保持）
    Invoke-EditorToolJob.ps1   # 画面から 60_tool/deploy/* を実行するランナー
    DevWorldMapRefresh.ps1     # Dev ワールド地形地図の再生成
  docs/                        # 機能別リファレンス
  src/
    SkillTreeEditor.Client/    # React + Vite フロントエンド
    SkillTreeEditor.Server/    # ASP.NET Core バックエンド
    SkillTreeEditor.Desktop/   # WPF + WebView2 デスクトップホスト
  android/                     # Android ラッパーアプリ（APK ビルド）
  tests/                       # デグレ防止用の最小コアテストのみ
```

## 必要環境

- **.NET 10 SDK**（`global.json` 準拠） / **Node.js 24**（`.nvmrc` 準拠）
- Windows デスクトップ版の利用のみなら配布 EXE（ランタイム同梱）で動作します。

## デスクトップ版のビルドと更新

1. 起動中の `AstralRecordMasterEditor.exe` を終了する。
2. PowerShell 7（`pwsh`）でビルドを実行する（`dist/desktop/` へ ZIP 出力、履歴 ZIP は直近 2 世代のみ自動保持）：
   ```powershell
   pwsh -NoProfile -File .\60_tool\master-data-editor\scripts\Publish-Desktop.ps1
   ```
3. 生成された ZIP 内の `AstralRecordMasterEditor-win-x64` で `60_tool/master-data-editor/dist/desktop/AstralRecordMasterEditor-win-x64` を**フォルダごと**差し替える（EXE 単独移動は禁止。日常起動ショートカットはこの固定パスに `--workspace "C:\AstralRecord-Workspace"` を指定）。

## ローカル開発と検証

```powershell
# 2プロセス開発（ホットリロード）
dotnet run --project .\60_tool\master-data-editor\src\SkillTreeEditor.Server   # http://127.0.0.1:5285
npm --prefix .\60_tool\master-data-editor\src\SkillTreeEditor.Client run dev   # http://127.0.0.1:5173

# ビルド・最小コアテスト
dotnet test .\60_tool\master-data-editor\tests\SkillTreeEditor.Server.Tests
npm --prefix .\60_tool\master-data-editor\src\SkillTreeEditor.Client run build
npm --prefix .\60_tool\master-data-editor\src\SkillTreeEditor.Client test -- --run
```

## 設定・ローカルデータ（Git 管理外）

| 種別 | パス |
|---|---|
| ローカル接続・AI・テレメトリ設定 | `src/SkillTreeEditor.Server/appsettings.local.json` |
| 地図更新ツール設定 | `world-map-refresh.local.json`（テンプレ: `world-map-refresh.example.json`） |
| 保存前バックアップ / キャッシュ（アイコン・地図・統計・ジョブ履歴） | `.backups/` / `.cache/` |
| デスクトップ配布物・展開先 | `dist/desktop/` |
| アプリ設定・WebView2 キャッシュ | `%LOCALAPPDATA%/AstralRecord/MasterEditor/` |

> **AI アシスト設定**: 画面内入力は起動中のみ保持。永続化する場合は環境変数 `OPENAI_API_KEY` または `appsettings.local.json` の `SkillTreeEditor:Ai:ApiKey` に設定してください（Git 登録禁止）。

## 定義変更時の保守

`40_filebase/` のスキーマ・共有ステータス・共有タグ・成長式を変更した場合は、型生成（`60_tool/dev/codegen-status/generate.bat`, `codegen-tags/generate.bat`）とエディタのフォーム・検証を同時に整合させます。詳細は [.codex/skills/_shared/filebase-editor-sync.md](../../.codex/skills/_shared/filebase-editor-sync.md) を参照してください。
