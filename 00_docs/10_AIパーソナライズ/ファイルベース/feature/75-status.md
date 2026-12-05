# Status 設計

## 役割

Status はゲームサーバー、API、マスタデータエディタが共用するステータス ID、日本語表示名、カテゴリ、表示書式を定義します。

## 正本

- 共有カタログ: [v1.status_types.yml](../../../../40_filebase/75.shared.status/v1.status_types.yml)
- スキーマ資料: [docs.status_types.YAMLスキーマ定義.md](../../../../40_filebase/75.shared.status/docs.status_types.YAMLスキーマ定義.md)
- 生成入口: [07-generate-status-types.bat](../../../../60_tool/07-generate-status-types.bat)
- BAT入口: [07-generate-status-types.bat](../../../../60_tool/07-generate-status-types.bat)

ステータスIDは大文字スネークケースの不変文字列とし、YAMLの記載順や数値採番をIDとして使用しません。削除したIDは再利用しません。

## 生成と利用

共有カタログから次を生成し、生成物もGit管理します。

- API向けC# `StatusType`と表示メタデータ
- Skill Tree Editor向けTypeScript `StatusTypeId`と表示カタログ

カタログ変更後は `.\60_tool\07-generate-status-types.bat` を実行します。生成物の確認には `-Check` を使います。移行対応で Paper 版の Kotlin `StatusType` も出力するときは `-IncludeLegacyPaper` を指定します。

ダメージ計算、カテゴリ色、Minecraft表示などプラットフォーム固有の挙動は、生成対象ごとのコードまたは利用側ロジックで扱います。新しいステータスをゲーム計算へ反映する処理は自動生成の対象外です。

## progression

ゲーム進行に属さないシステム共通契約のため`progression: 0`とします。
