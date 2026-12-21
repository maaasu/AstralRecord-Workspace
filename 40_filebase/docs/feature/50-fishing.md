# 釣り設計

## 役割

釣りは、魚（`44.features.fishing.fish`）、ワールドと竿の釣りレベル別抽選（`46.features.fishing.area`）、共通挙動（`47.features.fishing.rules`）の3マスタで構成する生活コンテンツです。個別の出現率・竿性能・ルール定数は各 YAML を正本とします。

## 設計方針

- 釣り場は通常探索・拠点ワールドのみを対象とし、ボス・建築・スキルツリー専用ワールドは対象外とします。
- 釣り場の段階は `minLevel = maxLevel = 定義レベル` で定義し、使用した竿の釣りレベル以下で最も高い定義を適用します（該当定義がない場合は釣りを開始しません）。
- 魚は確定釣果として売却可能な素材アイテム1個を付与し、共通の所持容量・AFK 制約に従います。
- 最終釣果率は釣り場の出現率だけでなく、魚の食いつき確率と釣り操作にも依存する前提で調整します。

## 釣り竿と段階拡張

- 釣り竿の段階拡張は、釣りレベルを +1、キャスト距離を +1m ずつ伸ばす方針とします。
- 装備のプレイヤーレベル要求（`requiredLevel`）と釣りレベルは独立した軸として扱います。
- デバッグ用釣り竿は通常ショップの販売対象に含めません。

## progression

対象釣り場と対応する釣り竿を標準的に利用できる段階を基準とします。

## 正本参照

- 魚: [YAML スキーマ](../../44.features.fishing.fish/docs.fishing-fish.YAMLスキーマ定義.md) / [JSON Schema](../../44.features.fishing.fish/schemas/fishing-fish.v1.schema.json)
- 釣り場: [YAML スキーマ](../../46.features.fishing.area/docs.fishing-area.YAMLスキーマ定義.md) / [JSON Schema](../../46.features.fishing.area/schemas/fishing-area.v1.schema.json)
- 共通挙動: [YAML スキーマ](../../47.features.fishing.rules/docs.fishing-rules.YAMLスキーマ定義.md) / [JSON Schema](../../47.features.fishing.rules/schemas/fishing-rules.v1.schema.json)
- Minestom 実装: [feature/life/fishing](../../../05_minestom/src/main/java/dev/astralrecord/server/feature/life/fishing)
