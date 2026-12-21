# Gathering 共通 YAML スキーマ定義

採集オブジェクトの共通定義です。カテゴリ別フォルダ（`mining/`・`harvesting/`）に配置します。設計方針は [Gathering 設計](../docs/feature/42-gathering.md)、実例は [`mining/v1.box_cave_copper_vein.yml`](mining/v1.box_cave_copper_vein.yml) を参照してください。

| カテゴリ | 配置ディレクトリ | 固有スキーマ |
|:---|:---|:---|
| `MINING` | `mining/` | [Mining スキーマ](mining/docs.mining.YAMLスキーマ定義.md) |
| `HARVESTING` | `harvesting/` | [Harvesting スキーマ](harvesting/docs.harvesting.YAMLスキーマ定義.md) |

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | - | 採集オブジェクト ID（例: `box_cave_copper_vein`） |
| `type` | String | ○ | - | 種別（`GATHERING` 固定） |
| `category` | String | ○ | - | カテゴリ（`MINING` / `HARVESTING`） |
| `name` | String | ○ | - | ゲーム内表示名（色コード可） |
| `level` | Integer | 任意 | `1` | 必要ギャザリングレベル（1 未満は 1 に補正） |
| `maxHealth` | Integer | ○ | - | 採集オブジェクトの HP |
| `displayBlock` | String | ○ | - | 表示ブロックの Minecraft `Material` 名 |
| `displayScale` | Map | ○ | - | 表示ブロックの拡大率 |
| `displayScale.x` | Double | ○ | - | X 軸スケール |
| `displayScale.y` | Double | ○ | - | Y 軸スケール |
| `displayScale.z` | Double | ○ | - | Z 軸スケール |
| `requiredToolTags[]` | List<String> | ○ | - | [`v1.tags.yml`](../76.shared.tag/v1.tags.yml) の `GATHERING_REQUIRED_TOOL` 対象 ID（`PICKAXE` / `HOE` / `AXE` / `SHOVEL` / `SHEARS` 等。いずれかに一致する `equipment.tag` の道具のみ有効） |
| `sounds.hit.sound` | String | 任意 | null | 採集ヒット時の Minecraft sound key |
| `sounds.hit.volume` | Double | 任意 | `1.0` | ヒット音の音量 |
| `sounds.hit.pitch` | Double | 任意 | `1.0` | ヒット音のピッチ |
| `sounds.break.sound` | String | 任意 | null | 採集完了時の Minecraft sound key |
| `sounds.break.volume` | Double | 任意 | `1.0` | 完了音の音量 |
| `sounds.break.pitch` | Double | 任意 | `1.0` | 完了音のピッチ |

### drops

採集完了時のドロップ定義です（形式は Mob の `drops` と同じ）。

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `drops.exp` | Integer | 任意 | `0` | 採集完了時の経験値 |
| `drops.items[]` | List | 任意 | empty | ドロップアイテム候補 |
| `drops.items[].itemId` | String | 任意 | - | アイテム参照（`item:` prefix 可） |
| `drops.items[].rate` | Double | 任意 | `0.0` | ドロップ率（`0.0`〜`100.0`） |
| `drops.items[].amount` | String | 任意 | `"1"` | 固定個数または `1~3` 形式 |
| `drops.items[].luckAffected` | Boolean | 任意 | `true` | 幸運補正の対象か |
| `drops.items[].hidden` | Boolean | 任意 | `false` | 表示制御用フラグ |

## 参照（ref）

他マスタから採集オブジェクトを参照する場合は `gathering:` prefix を使用します。
