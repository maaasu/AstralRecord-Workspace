# アイテム共通 YAML スキーマ定義

全アイテムカテゴリ共通の基本フィールドと採番規約を定義します。設計方針は [Item 設計](../docs/feature/10-item.md)、モデル・着用防具のパック契約は [アイテムとワールド表示仕様](../../50_resourcepack/docs/アイテムとワールド表示仕様.md)、実例は [`10.material/v1.10a00001.grassboar_meat.yml`](10.material/v1.10a00001.grassboar_meat.yml) を参照してください。

カテゴリ固有項目は各サブディレクトリのスキーマ定義（`sigil` は [Sigil スキーマ](70.sigil/docs.sigil.YAMLスキーマ定義.md)、`pet` / `pet_egg` の対応関係は [Pet スキーマ](../55.features.pet/docs.pet.YAMLスキーマ定義.md)）を参照してください。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | - | カテゴリ番号 2 桁 + 英字 1 桁 + 連番 5 桁の固定長 ID（例: `10a00001`）。全カテゴリ横断で一意 |
| `category` | String | ○ | - | 論理カテゴリ名。配置先フォルダのカテゴリ名と一致させる |
| `tags` | List<String> | × | emptyList | [`v1.tags.yml`](../76.shared.tag/v1.tags.yml) の `ITEM` 対象タグ ID（記載順に表示） |
| `name` | String | ○ | - | ゲーム内表示名（色コード可） |
| `icon` | String | ○ | - | Minecraft `Material` 名（例: `IRON_INGOT`） |
| `iconTexture` | String | × | Null | `icon: PLAYER_HEAD` 時のみ適用する Base64 `textures` 値（`textures.SKIN.url` は公式 URL のみ許可） |
| `rarity` | String | ○ | - | レアリティ（後述） |
| `iconGlint` | Boolean | × | false | アイコンの光沢表示（原則 `false`／省略。装備効果は付与しない） |
| `saleValue` | Integer | × | 0 | 売却時の獲得ゴールド |
| `customModelData` | Integer | × | Null | リソースパックのカスタムモデル ID（正の整数。省略時は通常表示） |
| `appearance` | Map | × | Null | 同一 `icon` Material 内のバニラ外見差分固定設定（後述） |
| `lore` | List<String> | × | emptyList | 説明文（色コードと `{item:<id>}` 参照が使用可） |
| `unTradeable` | Boolean | × | false | `true` でトレード不可 |
| `unSellable` | Boolean | × | false | `true` で売却不可 |

## ID・ファイル名・カテゴリフォルダ

```text
{カテゴリ番号2桁}{英字1桁}{連番5桁}
```

- 英字は `a` から開始し、連番 `00001`〜`99999` 到達後に `b`・`c` へ繰り上げる。`z` はデバッグ専用。
- カテゴリ番号: `10=material` / `20=equipment` / `30=consumable` / `40=orb` / `50=bundle` / `60=rune` / `70=sigil` / `80=pet` / `81=pet_egg` / `99=currency`。
- フォルダ名は `<番号>.<論理カテゴリ名>`（例: `20.equipment`）、ファイル名は `v<schemaVersion>.<id>.<管理用slug>.yml`（例: `v1.20a00002.nox_sword.yml`）。
- `99a00001`（ルーンの金片）は `99.currency/` でマスターデータ定義し、`99a00008`（アストラルド）は組み込み通貨として予約する。旧額面 `99a00002`〜`99a00007` は廃止済み（読込互換のみ維持）。新規 ID は同一カテゴリ内で `progression` 昇順・用途近接を基本に採番する。

## 列挙値・補足

### rarity

- `COMMON` (`0`) / `UNCOMMON` (`1`) / `RARE` (`2`) / `EPIC` (`3`) / `LEGENDARY` (`4`) / `MYTHIC` (`5`)

### appearance

未対応の `icon` Material に指定したキーは無視されます。

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `appearance.color` | String | × | Null | 色指定（`#RRGGBB` または `R,G,B`）。革装備・ポーション・矢の色に使用 |
| `appearance.potionType` | String | × | Null | Minecraft ポーション種別名（例: `HEALING`, `STRONG_HEALING`, `SWIFTNESS`） |
| `appearance.equipmentAsset` | String | × | Null | 着用防具レイヤー定義（`astralrecord:<path>`、160 文字以内、`HEAD`/`CHEST`/`LEGS`/`FEET` 標準防具のみ） |

### 参照（ref）

他マスタからアイテムを参照する場合は `item:` prefix（aliases: `im`）を使用します。
