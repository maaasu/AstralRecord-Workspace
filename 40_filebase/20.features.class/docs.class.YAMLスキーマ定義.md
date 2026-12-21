# Class YAML スキーマ定義

職業テンプレート（成長方針・初期ステータス・解放要件・使用可能スキル）を定義します。ファイル名は `v<schemaVersion>.<order×10>.<classId>.yml` とします（例: `order: 1.1` → `11`）。

ステータス設計・計算式・職業系統は [Class 設計](../docs/feature/20-class.md)、実例は [`v1.0.adventurer.yml`](v1.0.adventurer.yml)・[`v1.11.swordsman.yml`](v1.11.swordsman.yml) を参照してください。

> **参照カタログ**: `status` は [`v1.status_types.yml`](../75.shared.status/v1.status_types.yml)、`tags` は [`v1.tags.yml`](../76.shared.tag/v1.tags.yml) の `CLASS` 対象 ID を使用します。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | - | クラス ID（例: `swordsman`） |
| `type` | String | ○ | - | 種別（`CLASS`） |
| `name` | String | ○ | - | ゲーム内表示名（色コード可） |
| `order` | Double | ○ | - | 一覧表示順（昇順。小数第 1 位まで） |
| `shortName` | String | ○ | - | 短縮名（色コード・前後空白を除き `^[A-Z]{3}$`、全クラス間で大文字小文字無視一意） |
| `description` | String | × | Null | 職業説明文 |
| `icon` | String | × | Null | 表示アイコン（Minecraft `Material` 名） |
| `iconTexture` | String | × | Null | `icon: PLAYER_HEAD` 時のみ適用する Base64 `textures` 値（公式 texture URL 限定） |
| `role` | String | ○ | - | 職業ロール（`TANK` / `DEALER` / `HEALER` / `SUPPORT`） |
| `maxLevel` | Integer | × | `100` | クラスレベル上限（`1` 以上） |
| `commandOnly` | Boolean | × | `false` | `true` で通常転職不可・管理コマンド専用 |
| `classGui` | Object | × | Null | クラス選択 GUI の表示設定（未指定時は非表示） |
| `classGui.slot` | Integer | × | Null | クラス選択 GUI の配置スロット（`0`〜`53`、他クラスと重複不可） |
| `adminChangeOnly` | Boolean | × | `false` | `true` で一般プレイヤーの通常転職を禁止し調整中扱いとする |
| `unlockLevel` | Integer | × | 1 | 解放に必要な最低プレイヤーレベル |
| `unlockClassLevel[]` | List | × | - | 解放に必要な前提クラス条件リスト |
| `unlockClassLevel[].class` | String | × | - | 前提クラス ID |
| `unlockClassLevel[].level` | Integer | × | - | 前提クラスの必要クラスレベル |
| `baseStats[]` | List | ○ | - | クラスレベル 1 時点のステータス補正リスト（共有基礎値へ加算） |
| `baseStats[].status` | String | ○ | - | 共有ステータス ID（上限系ステータスは `baseStats` のみへ定義） |
| `baseStats[].value` | Double | ○ | - | クラスレベル 1 の補正値 |
| `growthPerLevel[]` | List | × | emptyList | クラスレベル 1 上昇あたりの成長量リスト |
| `growthPerLevel[].status` | String | ○ | - | 共有ステータス ID |
| `growthPerLevel[].value` | Double | ○ | - | 1 レベルあたりの増加量 |
| `expRate` | Integer | × | 100 | 必要クラス経験値の倍率指標（基準 `100`、大きいほど上がりにくい） |
| `usableSkills` | List<String> | × | emptyList | 現在クラスで使用許可するスキル ID（`skill:<id>`。習得・所持は変更しない） |
| `tags` | List<String> | × | emptyList | `CLASS` 対象タグ ID |

## 参照（ref）

他マスタからクラスを参照する場合は `class:` prefix（aliases: `cls`）を使用します。
