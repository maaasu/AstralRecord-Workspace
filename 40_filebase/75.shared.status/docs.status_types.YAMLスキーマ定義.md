# Status Type YAML スキーマ定義

ステータス ID・日本語表示名・カテゴリ・表示書式を各コンポーネントで共有するカタログ定義です。設計方針は [Status 設計](../docs/feature/75-status.md) を参照してください。

## 正本・生成

- マスタ: [`v1.status_types.yml`](v1.status_types.yml)
- JSON Schema: [`schemas/status-types.v1.schema.json`](schemas/status-types.v1.schema.json)
- 生成物一覧・生成/検査手順: [生成・検証手順](../../60_tool/dev/codegen-status/README.md)

各プラットフォームの型定義は生成物であり直接編集しません。YAML 変更後は上記手順で再生成し、生成物も同じコミットへ含めます。

## ルート

| キー | 型 | 必須 | 説明 |
| --- | --- | --- | --- |
| `schemaVersion` | Integer | 必須 | 現在は `1` |
| `categories` | List\<Category\> | 必須 | ステータスカテゴリ一覧 |
| `statuses` | List\<Status\> | 必須 | ステータス定義一覧（記載順を列挙順に使用） |

## Status

| キー | 型 | 必須 | 既定値 | 説明 |
| --- | --- | --- | --- | --- |
| `id` | String | 必須 | - | 大文字スネークケースの不変 ID（削除済み ID を再利用しない） |
| `displayName` | String | 必須 | - | 日本語表示名 |
| `description` | String | 必須 | - | 用途・効果を説明する日本語文 |
| `category` | String | 必須 | - | `categories[].id` への参照 |
| `suffix` | String | 任意 | 空文字 | 表示単位 |
| `decimalPlaces` | Integer | 任意 | `0` | 表示時の小数桁数（`0`〜`6`） |
| `supportsRange` | Boolean | 任意 | `true` | 最小値・最大値の範囲保持を許可するか |
