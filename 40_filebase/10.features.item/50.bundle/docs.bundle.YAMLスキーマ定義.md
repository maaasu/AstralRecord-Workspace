# Bundle (パッケージ) YAML スキーマ定義

開封して報酬を得るパッケージアイテムの固有項目を定義します。共通項目は [アイテム共通スキーマ](../docs.item.YAMLスキーマ定義.md)、設計方針は [Bundle 設計](../../docs/feature/11-bundle.md)、実例は [`v1.50a00001.initial_login_bundle.yml`](v1.50a00001.initial_login_bundle.yml) を参照してください。

中身の指定は `bundle.lootTableId`（LootTable 参照）と `bundle.items[]`（直接定義）の 2 系統があり、併用可能です。

## スキーマ定義

| キー | 型 | 必須 | 既定値 | 説明 |
|:---|:---|:--:|:---|:---|
| `maxStack` | Integer | × | 64 | アイテムの最大スタック数 |
| `bundle.lootTableId` | String | × | Null | 参照する LootTable ID（`{ ref: loot_table:<id> }`） |
| `bundle.items[]` | List | × | Null | 報酬アイテムの直接定義 |
| `bundle.gold` | Integer | × | `0` | 開封時に加算するゴールド |
| `bundle.openTimeTicks` | Long | × | `20` | 開封完了までの静止時間（tick、20 tick = 1 秒、1 以上） |
| `bundle.onUse.sound` | Map | × | 既定値 | 開封時のサウンド定義（`sound`, `volume`, `pitch`） |
| `bundle.onUse.particle` | Map | × | 既定値 | 開封時のパーティクル定義（`particle`, `count`, `originOffsetY`, `offsetX/Y/Z`） |

- `bundle.onUse.sound` / `particle` は bundle 内に直接記述する（専用マスタは設けない）。未指定・解決不能時はゲームサーバー既定値（`block.chest.open` / `TOTEM_OF_UNDYING`）を使用する。

### `bundle.items[]`

| キー | 型 | 必須 | 既定値 | 説明 |
|:---|:---|:--:|:---|:---|
| `bundle.items[].itemId` | String | ○ | - | アイテム参照（`{ ref: item:<id> }`） |
| `bundle.items[].amount` | String | × | 1 | 個数（固定の正整数または `1~3` 形式） |
| `bundle.items[].rate` | Double | × | 100.0 | 抽選確率（将来拡張用。確率報酬は `lootTableId` を使用） |
| `bundle.items[].luckAffected` | Boolean | × | false | 幸運補正の対象とするか（将来拡張用） |
| `bundle.items[].hidden` | Boolean | × | false | 開封前表示から隠すか（将来拡張用） |

## 最小記述例（`onUse`）

```yaml
bundle:
  openTimeTicks: 20
  lootTableId: { ref: loot_table:example_table }
  onUse:
    sound: { sound: block.chest.open, volume: 0.6, pitch: 1.28 }
    particle: { particle: TOTEM_OF_UNDYING, count: 24, originOffsetY: 1.0, offsetX: 0.4, offsetY: 0.5, offsetZ: 0.4 }
```
