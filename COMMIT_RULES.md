# コミットルール

AstralRecord モノレポ全体のコミット運用ルールです。

## 基本方針

- 通常の作業コミット先ブランチは `develop` とする。
- コミット前に `git status --short --branch` と差分を確認し、今回の作業に関係するファイルだけを stage する。
- `git add .` や `git add -A` で無差別に stage しない。
- 既に stage 済みの変更がある場合も内容を確認する。今回の対象外の変更は内容と stage 状態を保持し、[Git スキルの分離手順](.codex/skills/astralrecord-git-worktree-develop/references/unrelated-changes.md)で今回のコミットから除外する。今回誤って stage したものだけは stage から外してよい。
- 複数の目的が混在している場合は、目的ごとにコミットを分ける。

## コミットしないもの

次のようなローカル環境依存、生成物、秘密情報を含み得るファイルは原則コミットしない。

### ビルド成果物・生成物

- `target/`
- `build/`
- `out/`
- `bin/`
- `obj/`
- `.gradle/`
- `node_modules/`

### IDE・ローカルツール設定

- `.idea/`
- `.vscode/`
- `.vs/`
- `.settings/`
- `.obsidian/`
- `.classpath`
- `.project`
- `.factorypath`
- `.claude/`

### 開発環境・秘密情報を含み得る設定

- `.env`
- `.env.*`
- `*.secret.*`
- `*secrets*.json`
- `local.settings.json`
- `appsettings.Development.json`
- `appsettings.Local.json`
- `20_api/AstralRecordApi/AstralRecordApi/appsettings.Development.json`

### 一時ファイル・ログ

- `*.log`
- `*.tmp`
- `*.bak`
- `.DS_Store`
- `Thumbs.db`

例外として、テンプレートや共有ルールとして明示的に管理するファイルはコミットしてよい。例: `.env.example`, `.gitignore`, `.gitattributes`, `.editorconfig`, `.agents/`, `.github/`, `.codex/skills/`。

`60_tool/dev/codegen-status/generate.bat` と `60_tool/dev/codegen-tags/generate.bat` が共有カタログから生成する C#/TypeScript ソースは管理対象とし、変更した YAML と同じコミットに含める。移行のために `-IncludeLegacyPaper` で生成した Kotlin/Java ソースも管理対象とする。

## コミットメッセージ

コミットメッセージの件名と本文は、差分の主目的が一目で分かる日本語を基本とする。技術用語、固有名詞、クラス名、ファイル名など、必要な英単語はそのまま使ってよい。英語だけの件名・本文にはしない。担当者から受け取ったコミットとマージコミットにも同じルールを適用する。

件名の形式:

```text
<type>: <summary>
```

`type` は次を目安に選ぶ。

- `feat`: 機能追加・仕様追加
- `fix`: 不具合修正
- `docs`: ドキュメント変更
- `refactor`: 振る舞いを変えない整理
- `test`: テスト追加・修正
- `build`: ビルド・依存関係・CI 関連
- `chore`: 開発補助・運用・メタデータ変更

例:

```text
docs: AIパーソナライズの入口を追加
chore: develop向けコミット手順を追加
fix: プレイヤー退出時のキャッシュ削除順を修正
```
