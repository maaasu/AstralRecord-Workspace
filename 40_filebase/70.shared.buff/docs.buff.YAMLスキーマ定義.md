# Buff YAML スキーマ定義

Buff（一定時間付与される効果）のスキーマ定義。

本定義は、AstralRecordの独自ステータスシステム（`io.github.maaasu.astralRecord.feature.status.model`）に基づきます。
バニラのステータスシステムやポーション効果（PotionEffect等）は考慮しません。

> **StatusType について**: 使用可能なステータスIDは、共有カタログ[`v1.status_types.yml`](../75.shared.status/v1.status_types.yml)を参照してください。

## スキーマ定義

| キー                   | 型            | 必須 | デフォルト     | 説明                                                               |
|:---------------------|:-------------|:--:|:----------|:-----------------------------------------------------------------|
| `schemaVersion`      | Integer      | ○  | -         | スキーマのバージョン（2026-01-18時点は `1`）                                    |
| `id`                 | String       | ○  | -         | buffのテンプレートID。（例: `haste_small`）                                 |
| `type`               | String       | ○  | -         | 種別（BUFF(bf)）                                                     |
| `name`               | String       | ○  | -         | ゲーム内に表示される名前                                                     |
| `icon`               | String       | ×  | Null      | GUI などに使用する Minecraft のアイコン素材                                       |
| `hudIconTexture`     | String       | ×  | Null      | Java 版 HUD に表示する登録済みのアイコンテクスチャ                                   |
| `lore`               | List<String> | ×  | emptyList | 説明文（§ または & の色コード利用可能）                                           |
| `durationTicks`      | Long         | ○  | -         | 効果時間（tick）。Minecraftの慣習として 20 tick = 1 秒。`-1` の場合は無期限（tickで減らない） |
| `isDebuff`           | Boolean      | ×  | false     | trueでデバフ扱い。表示に使用し、バフ持続時間増加の対象から除外する。ステータス補正値の計算には影響しない |
| `resetOnChallenge`   | Boolean      | ×  | false     | trueの場合、ダンジョンまたはボスの挑戦開始時に効果時間を0として消滅させる。プレイヤーへは表示しない |
| `stackGroup`         | String       | ×  | Null      | 同じ値のバフは同時に保持せず、後から付与したバフを残す。未指定時は `id` 単位で重複判定する |
| `modifiers[]`        | List         | ○  | -         | 付与するステータス補正のリスト（後述）                                              |
| `modifiers[].status` | String       | ○  | -         | 対象ステータス（`StatusType`。例: `ATTACK`）                                |
| `modifiers[].type`   | String       | ○  | -         | 補正タイプ（`ModifierType`。`FLAT` / `SCALAR` / `FINAL_SCALAR`）          |
| `modifiers[].value`  | Double       | ○  | -         | 補正値（Double）。`FLAT` は加算、`SCALAR` は基準値への割合、`FINAL_SCALAR` は他のバフ補正後の倍率 |

### 参照（ref）
他DBからbuffを参照する場合は `buff:` prefix を使用します（aliases: `bf`）。

### hudIconTexture

`astralrecord:buff_hud/<id>.png` 形式で指定します。ID は英小文字と数字で構成し、語の区切りにアンダースコアを使えます。使用できる値はパックのバフ HUD 台帳に登録します。画像は Java 版リソースパックに配置します。[バフ HUD 台帳](../../50_resourcepack/hud-metadata/buff-hud-icons.json) · [アイコンの配置先](../../50_resourcepack/assets/astralrecord/textures/buff_hud/)

省略、`null`、または実行中のプラグインに登録されていない値の場合は、`isDebuff` に応じて汎用のバフまたはデバフのアイコンを表示します。

マスター編集サイトでは登録一覧から選択します。登録一覧を読み込めない環境では入力形式を検証します。

### modifiers[].status（StatusType）

共有カタログで定義される不変ステータスIDを指定します。使用可能な値は[`v1.status_types.yml`](../75.shared.status/v1.status_types.yml)を参照してください。

### modifiers[].type（ModifierType）

- `FLAT` : 定数加算
- `SCALAR`: 基準値に対する割合補正。同じステータスの `SCALAR` は加算してから適用する。
- `FINAL_SCALAR`: 他のバフ補正と基本能力からの派生値を計算した後に乗算する。`-1.0` は他の倍率バフがあっても最終値を0にする。複数ある場合は係数 `max(0, 1 + value)` をそれぞれ乗算する。

計算式: **最終値 = (base + flatTotal + base × scalarTotal + derivedBonus) × finalFactor**。ここで `base` はバフ適用前のステータス値、`derivedBonus` は基本能力からの派生値、`finalFactor` はすべての `FINAL_SCALAR` 係数の積とする。


## YAML 例

```yaml
schemaVersion: 1
id: haste_small
type: BUFF
name: "&e迅速(小)"
hudIconTexture: "astralrecord:buff_hud/movement_speed.png"
stackGroup: movement_speed
lore:
  - "&7一定時間、移動速度が上昇する。"
durationTicks: 600 # 30秒
isDebuff: false
resetOnChallenge: false
modifiers:
  - status: MOVEMENT_SPEED
    type: SCALAR
    value: 0.10 # +10%
```

```yaml
schemaVersion: 1
id: battle_focus
type: BUFF
name: "&c戦闘集中"
durationTicks: 400 # 20秒
modifiers:
  - status: ATTACK
    type: FLAT
    value: 10.0
  - status: CRITICAL_RATE
    type: FLAT
    value: 0.00
```

```yaml
schemaVersion: 1
id: armor_break
type: BUFF
name: "&9防御低下"
hudIconTexture: "astralrecord:buff_hud/general_debuff.png"
durationTicks: 200 # 10秒
isDebuff: true
modifiers:
  - status: DEFENSE
    type: FLAT
    value: -10.0
```
