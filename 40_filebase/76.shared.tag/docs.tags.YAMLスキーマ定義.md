# タグ共有カタログ YAML スキーマ定義

マスターデータで使用できるタグ ID・日本語表示名・意味・設定対象を一元管理します。運用方針・各カテゴリとの照合ルールは [Tag 設計](../docs/feature/76-tag.md) を参照してください。

## 正本・生成

- カタログ: [`v1.tags.yml`](v1.tags.yml)
- JSON Schema: [`schemas/tag-catalog.v1.schema.json`](schemas/tag-catalog.v1.schema.json)
- 生成定数の更新・検証: [タグ生成・検証手順](../../60_tool/dev/codegen-tags/README.md)

## ルート

| 項目 | 型 | 必須 | 説明 |
|:---|:---|:--:|:---|
| `schemaVersion` | Integer | ○ | 現在は `1` |
| `categories[]` | List | ○ | タグの意味分類 |
| `targets[]` | List | ○ | タグを設定できるマスター上の対象 |
| `tags[]` | List | ○ | タグ定義 |

## tags[]

| 項目 | 型 | 必須 | 説明 |
|:---|:---|:--:|:---|
| `id` | String | ○ | マスターへ保存する不変 ID（大文字・小文字を区別。削除済み ID 再利用・改名禁止） |
| `displayName` | String | ○ | エディタ等で表示する日本語名 |
| `description` | String | ○ | タグの用途・意味 |
| `category` | String | ○ | `categories[].id` の参照 |
| `appliesTo[]` | List\<String\> | ○ | `targets[].id` の参照（対象外マスターには設定不可） |
