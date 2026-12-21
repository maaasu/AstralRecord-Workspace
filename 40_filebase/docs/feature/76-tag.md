# Tag 設計

## 役割

Tag は、装備・クラス・スキル・スキルツリーノード・Mob・レシピ・採集条件を横断して使用する分類 ID と日本語表示情報を定義します。個別マスタへ保存する値はタグ ID とし、表示名や説明は共有カタログから参照します。

## 設計方針

- 既存タグは大文字・小文字を含む現在の ID を維持し、`appliesTo[]` で許可された対象マスタのみで使用します。
- 新規タグは共有カタログ（[v1.tags.yml](../../76.shared.tag/v1.tags.yml)）へ追加し、コード生成で全 `40_filebase` の参照と用途整合を検証してから使用します。
- ゲーム内の処理分岐で使うタグ ID は共有カタログに合わせ、生成定数がある場合は再利用します。
- 装備の `equipment.tag`（アクセサリ種別や採集道具種別）およびルーンの `targetTags[]` は共有カタログの ID で照合します。その他の `tags[]` は検索・分類・表示補助に使用します。

## progression

ゲーム進行に属さないシステム共通契約のため `progression: 0` とします。

## 正本参照

- タグカタログ: [v1.tags.yml](../../76.shared.tag/v1.tags.yml)
- JSON Schema: [tag-catalog.v1.schema.json](../../76.shared.tag/schemas/tag-catalog.v1.schema.json)
- YAML スキーマ: [docs.tags.YAMLスキーマ定義.md](../../76.shared.tag/docs.tags.YAMLスキーマ定義.md)
- コード生成: [codegen-tags README](../../../60_tool/dev/codegen-tags/README.md)、[generate.bat](../../../60_tool/dev/codegen-tags/generate.bat)
- Minestom 実装: [feature/inventory](../../../05_minestom/src/main/java/dev/astralrecord/server/feature/inventory)、[feature/life/gathering](../../../05_minestom/src/main/java/dev/astralrecord/server/feature/life/gathering)
