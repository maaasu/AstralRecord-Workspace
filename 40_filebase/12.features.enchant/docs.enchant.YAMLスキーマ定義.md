# Enchant 共通マスタ YAML スキーマ定義

エンチャントオーブから参照する装備種別ごとの重み付き効果候補を定義します。候補段階の倍率方針は [Enchant 設計](../docs/feature/12-enchant.md)、オーブ側の操作仕様は [Orb 設計](../docs/feature/13-orb.md) および [Orb スキーマ](../10.features.item/40.orb/docs.orb.YAMLスキーマ定義.md)、実例は [`v1.enchant001.yml`](v1.enchant001.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | 説明 |
|:---|:---|:--:|:---|
| `schemaVersion` | Integer | ○ | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | 共通エンチャントマスタ ID |
| `targets[].equipmentType` | String | ○ | 対象装備区分（`WEAPON` / `ARMOR` / `ACCESSORY`） |
| `targets[].entries[].effectId` | String | ○ | 効果を一意に識別する安定 ID（同一装備へ重複付与不可） |
| `targets[].entries[].status` | String | ○ | 共有ステータス ID（[`v1.status_types.yml`](../75.shared.status/v1.status_types.yml)） |
| `targets[].entries[].type` | String | ○ | 補正方式（`FLAT` / `SCALAR`） |
| `targets[].entries[].value` | String | ○ | 固定値または `min~max` 範囲 |
| `targets[].entries[].weight` | Integer | ○ | 正の抽選重み（`1..2147483647`） |

## 参照（ref）

他マスタから参照する場合は `enchant:<id>` 形式を使用します。
