# Status 設計

## 役割

Status はゲームサーバー、API、マスタデータエディタが共用するステータス ID、日本語表示名、カテゴリ、表示書式を定義します。

## 設計方針

- ステータス ID は大文字スネークケースの不変文字列とし、YAML の記載順や数値採番を ID に使用しません。削除した ID は再利用しません。
- カタログ変更後はコード生成を実行し、生成物も Git 管理します（生成対象と実行手順は [codegen-status README](../../../60_tool/dev/codegen-status/README.md) を正本とします）。
- ダメージ計算、カテゴリ色、Minecraft 表示などプラットフォーム固有の挙動は利用側コードで扱い、自動生成の対象外とします。

## progression

ゲーム進行に属さないシステム共通契約のため `progression: 0` とします。

## 正本参照

- 共有カタログ: [v1.status_types.yml](../../75.shared.status/v1.status_types.yml)
- YAML スキーマ: [docs.status_types.YAMLスキーマ定義.md](../../75.shared.status/docs.status_types.YAMLスキーマ定義.md)
- コード生成: [codegen-status README](../../../60_tool/dev/codegen-status/README.md)、[generate.bat](../../../60_tool/dev/codegen-status/generate.bat)
