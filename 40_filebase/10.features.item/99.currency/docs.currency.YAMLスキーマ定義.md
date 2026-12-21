# CURRENCY (通貨・証) YAML スキーマ定義

トークン・通行証・討伐の証など通貨枠で管理するアイテムの固有項目を定義します。共通項目は [アイテム共通スキーマ](../docs.item.YAMLスキーマ定義.md)、設計方針は [Currency 設計](../../docs/feature/15-currency.md)、実例は [`v1.99a00009.storage_expansion_token.yml`](v1.99a00009.storage_expansion_token.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `maxStack` | Bigint | × | 型上限値 | 最大スタック数（指定する場合は `1` 以上） |
| `currency.type` | String | × | - | 通貨の分類キー（大文字スネークケース推奨、例: `STORAGE_EXPANSION` / `DUNGEON_TOKEN`） |
| `currency.group` | String | × | - | UI タブ分けやフィルタに使うグルーピング用キー（例: `storage_access` / `dungeon`） |
| `currency.expiresAt` | String | × | - | 失効日時（任意、ISO-8601 形式。例: `2026-02-01T00:00:00+09:00`） |

## 参照（ref）

他マスタから Currency を参照する場合はアイテム共通規約に従い `item:` prefix を使用します。
