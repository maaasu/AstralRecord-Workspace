# Buff YAML スキーマ定義

一定時間または無期限で付与される独自ステータス補正（Buff / Debuff）を定義します。バニラのポーション効果は対象外です。

バフ設計方針・最終ステータス合算式は [Buff 設計](../docs/feature/70-buff.md) および [Status 設計](../docs/feature/75-status.md)、実例は [`v1.adventurer_meditation.yml`](v1.adventurer_meditation.yml) を参照してください。

> **参照カタログ**: `modifiers[].status` は共有カタログ [`v1.status_types.yml`](../75.shared.status/v1.status_types.yml) のステータス ID を使用します。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | - | Buff テンプレート ID（例: `haste_small`） |
| `type` | String | ○ | - | 種別（`BUFF`） |
| `name` | String | ○ | - | ゲーム内表示名（色コード可） |
| `icon` | String | × | Null | GUI 等で使用する Minecraft `Material` 名 |
| `hudIconTexture` | String | × | Null | Java 版 HUD 用アイコンテクスチャ（`astralrecord:buff_hud/<id>.png` 形式） |
| `lore` | List<String> | × | emptyList | 説明文（色コード可） |
| `durationTicks` | Long | ○ | - | 効果時間（tick、20 tick = 1 秒。`-1` は無期限） |
| `isDebuff` | Boolean | × | false | `true` でデバフ扱い（表示区分およびバフ持続時間延長の対象外） |
| `resetOnChallenge` | Boolean | × | false | `true` でダンジョン・ボス挑戦開始時に消滅させる |
| `stackGroup` | String | × | Null | 重複制御グループ ID（同一グループは後付与を残す。未指定時は `id` 単位） |
| `modifiers[]` | List | ○ | - | 付与するステータス補正のリスト |
| `modifiers[].status` | String | ○ | - | 共有ステータス ID（`StatusType`） |
| `modifiers[].type` | String | ○ | - | 補正方式（`FLAT` / `SCALAR` / `FINAL_SCALAR`） |
| `modifiers[].value` | Double | ○ | - | 補正値（`FLAT`: 定数加算 / `SCALAR`: 基準値への割合 / `FINAL_SCALAR`: 他補正後の乗算係数 `max(0, 1 + value)`） |

## 補足

- `hudIconTexture` に指定する ID は英小文字・数字・`_` で構成し、[バフ HUD 台帳](../../50_resourcepack/hud-metadata/buff-hud-icons.json) へ登録します。省略・未登録時は `isDebuff` に応じた汎用アイコンを表示します。
- 他マスタから Buff を参照する場合は `buff:` prefix（aliases: `bf`）を使用します。
