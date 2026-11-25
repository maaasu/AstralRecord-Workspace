# Mob 共通 YAML スキーマ定義

MOBの基本的なスキーマ定義。全カテゴリ（ENEMY / BOSS / NPC）で共通のフィールドを定義します。

本定義は、ProtocolLib を用いて表示されるカスタムエンティティのテンプレートを管理するためのものです。
ステータスは共有カタログの独自ステータスシステムに基づき、バニラのAttributeは使用しません。
AI（行動ロジック）もプラグイン独自実装であり、本スキーマでは行動パラメータのみを宣言します。

各カテゴリ固有のフィールドは、それぞれのサブディレクトリ配下にあるスキーマ定義を参照してください。

| カテゴリ    | 固有スキーマ                      | 説明                                |
|:--------|:----------------------------|:----------------------------------|
| `ENEMY` | `enemy/docs.enemy.YAMLスキーマ定義.md` | 通常の敵Mob。フィールドやダンジョンに配置            |
| `BOSS`  | `boss/docs.boss.YAMLスキーマ定義.md`   | ボスMob。基本動作はENEMYと同様。固有ギミックはプラグイン側 |
| `NPC`   | `npc/docs.npc.YAMLスキーマ定義.md`     | 非戦闘Mob。会話・ショップなどのインタラクション用        |

---

## スキーマ定義

| キー              | 型            | 必須 | デフォルト     | 説明                                                      |
|:----------------|:-------------|:--:|:----------|:--------------------------------------------------------|
| `schemaVersion` | Integer      | ○  | -         | スキーマのバージョン（2026-00-01時点は `1`）                           |
| `id`            | String       | ○  | -         | mobのテンプレートID（例: `midgard_grassboar`）                       |
| `type`          | String       | ○  | -         | 種別（MOB(mob)）                                            |
| `category`      | String       | ○  | -         | カテゴリ（`ENEMY` / `BOSS` / `NPC`）。ファイルが適切なフォルダに配置されているかの確認 |
| `name`          | String       | ○  | -         | ゲーム内に表示される名前（色コード利用可能）                                  |
| `title`         | String       | ×  | Null      | 二つ名・称号（例: `"&0闇の支配者"`）                                  |
| `level`         | Integer      | ○  | -         | レベルプロファイル未指定時に使用する既定レベル。`levels` を定義する場合は最小レベルと一致させる |
| `levels[]`      | List<Map>    | ×  | 空         | 同一 Mob マスタ内のレベル別プロファイル。各要素は共通定義への部分上書き |
| `entityType`    | String       | ○  | -         | Bukkit EntityType（例: `ZOMBIE`）。NPC は Bukkit block Material（例: `BARREL`, `ANVIL`）も指定でき、その場合は配置座標を中心にした `Interaction + BlockDisplay` 構成で表示・クリック判定を行う。`CHEST` 系は `Interaction + ItemDisplay` 構成で、指定されたチェスト系 Material の見た目を維持する |
| `skin`          | Map          | ×  | Null      | エンティティの外見設定（後述。entityType が `PLAYER` の場合に主に使用）          |
| `variant`       | Map          | ×  | `age: ADULT` | 同一マスタから生まれる実体 Mob の見た目差分を固定する設定 |
| `nameVisible`   | Boolean      | ×  | true      | ネームタグ表示の有無                                              |
| `icon`          | String       | ×  | Null      | バニラの頭または代替素材（Bukkit Material 名） |
| `iconModel`     | String       | ×  | Null      | `ENEMY` / `BOSS` の配布パック頭モデル。GUI 台帳の `mob_head_*` 役割名 |
| `iconTexture`   | String       | ×  | Null      | `icon: PLAYER_HEAD` 時だけ適用する Base64 の `textures` 値。復号JSONの`textures.SKIN.url`は公式 texture URL に限定し、`levels[]`でも上書き可能 |
| `lore`          | List<String> | ×  | emptyList | 説明文（§ または & の色コード利用可能）                                  |
| `tags`          | List<String> | ×  | emptyList | 共有タグカタログの`MOB`対象ID（例: `undead`, `humanoid`, `fire`）  |
| `defenseEligible` | Boolean | × | false | 防衛戦の敵候補に含めるか。`ENEMY` のみ `true` を許可する。未指定は参加不可。Mob 単位の指定で、`levels[]` では上書きできない |
| `shield`        | Map          | ×  | Null      | シールド定義。未定義または `enabled: false` の場合は従来どおりシールドなし。      |

### icon（作成時の指定方針）

`ENEMY` / `BOSS` は討伐記録で使う頭を指定します。バニラの頭は `icon: SKELETON_SKULL` のように指定します。
配布パックの頭は [GUI 台帳](../../50_resourcepack/gui-icons.json) に `minecraft:paper` で登録された役割名を `iconModel` に指定します。
例えばブタの頭は `iconModel: mob_head_pig` を使用し、`icon: PIG_SPAWN_EGG` はエディターで PNG を取得できない場合の代替素材になります。
`NPC` のアイコンは機能・用途に合った素材を指定します。詳細は [Mob 設計のアイコン方針](../../00_docs/10_AIパーソナライズ/ファイルベース/feature/40-mob.md#アイコンの指定) を参照してください。

### levels（レベルプロファイル）

`levels` を使うと、Mob IDを増やさずに同一Mobのレベル別能力を定義できます。各要素の `level` は必須です。
`name`、`baseStats`、`ai`、`drops` などの共通フィールドを必要な分だけ指定し、未指定項目は親の共通定義から継承します。
`ai` の子Mapも再帰的にマージされます。`id`、`type`、`category`、`schemaVersion`、`entityType` は共通定義で固定です。

スポナー・クエスト・ガイド・ダンジョンなどでレベルを指定した場合は一致するプロファイルを使用し、未指定または存在しないレベルの場合は `levels` の最小レベルを使用します。
`levels` がない従来形式は、従来どおりトップレベルの `level` と各フィールドを使用します。
防衛戦で使うレベルは `levels[]` に定義された実在レベル、または `levels[]` がない場合のトップレベル `level` に限ります。`defenseEligible` は共通定義から全レベルへ引き継がれます。

| キー | 型 | 必須 | 説明 |
|:--|:--|:--:|:--|
| `levels[].level` | Integer | ○ | プロファイルのレベル（1以上）。同一Mob内で重複不可 |
| `levels[].name` | String | × | レベル別表示名。未指定時は親の `name` |
| `levels[].title` | String | × | レベル別称号 |
| `levels[].nameVisible` | Boolean | × | レベル別ネームタグ表示 |
| `levels[].icon` | String | × | レベル別の頭素材または代替素材 |
| `levels[].iconModel` | String | × | レベル別の頭モデル。未指定なら共通定義から継承し、明示的な `null` で解除 |
| `levels[].iconTexture` | String | × | レベル別のプレイヤーヘッドテクスチャ |
| `levels[].lore` / `tags` | List | × | レベル別説明・タグ |
| `levels[].skin` / `variant` / `equipment` | Map | × | レベル別外見・装備 |
| `levels[].baseStats` / `shield` | Map/List | × | レベル別ステータス・シールド |
| `levels[].ai` | Map | × | レベル別行動設定。子Map単位で親から継承 |
| `levels[].damageImmune` / `interactions` | Boolean/Map | × | レベル別ダメージ無効・NPCインタラクション |
| `levels[].drops` / `challenge` | Map | × | レベル別ドロップ・ボス挑戦設定 |

### skin（外見設定）

`entityType` が `PLAYER` の場合など、スキンテクスチャを指定する際に使用します。

| キー               | 型      | 必須 | デフォルト | 説明                      |
|:-----------------|:-------|:--:|:------|:------------------------|
| `skin.texture`   | String | ×  | Null  | Base60エンコードされたスキンテクスチャ値 |
| `skin.signature` | String | ×  | Null  | テクスチャの署名値               |

### shield（シールド設定）

Mob に HP より先に消費されるシールドを持たせる場合だけ定義します。シールドダメージは、Mob の最大 HP の 10% を 1 として換算します。

| キー               | 型      | 必須 | デフォルト | 説明                       |
|:-----------------|:-------|:--:|:------|:-------------------------|
| `shield.enabled` | Boolean | ×  | false | シールドを有効化するか。           |
| `shield.max`     | Double  | ×  | 0     | 最大シールド値。`enabled: true` の場合に使用。 |
| `shield.rechargeTimeSeconds` | Double | × | Null | シールド破壊から一括回復までの基礎秒数。未設定時はリチャージしない。 |
| `shield.rechargeAmount` | Double | × | `shield.max` | リチャージ完了時のシールド値。`shield.max` を超える値も許可し、次周期の表示上限にも使用する。 |

### variant（見た目差分固定設定）

同一マスタの Mob がランダムな見た目差分を持たないようにするための設定です。未指定時は `age: ADULT` として扱います。

| キー | 型 | 必須 | 既定値 | 説明 |
|:--|:--|:--:|:--|:--|
| `variant.age` | String | × | `ADULT` | 年齢表現。`ADULT` / `BABY` |
| `variant.kind` | String | × | Null | エンティティ固有の種類。Cat/Rabbit/Fox/Frog/Axolotl/Parrot/Mooshroom など、Bukkit 側の variant/type setter に渡す enum 名 |
| `variant.color` | String | × | Null | エンティティ固有の色。Sheep/Horse/Llama など、Bukkit 側の color setter に渡す enum 名 |
| `variant.style` | String | × | Null | Horse などの模様。Bukkit 側の style setter に渡す enum 名 |
| `variant.profession` | String | × | Null | Villager / ZombieVillager の職業。Bukkit `Villager.Profession` 名 |
| `variant.villagerType` | String | × | Null | Villager のバイオーム種別。Bukkit `Villager.Type` 名 |
| `variant.villagerLevel` | Integer | × | Null | Villager の取引レベル。`1` - `5` に丸めて適用する |
| `variant.pattern` | String | × | Null | TropicalFish などの模様。Bukkit 側の pattern setter に渡す enum 名 |
| `variant.bodyColor` | String | × | Null | TropicalFish などの体色。Bukkit `DyeColor` 名 |
| `variant.patternColor` | String | × | Null | TropicalFish などの模様色。Bukkit `DyeColor` 名 |
| `variant.mainGene` | String | × | Null | Panda の主遺伝子。Bukkit `Panda.Gene` 名 |
| `variant.hiddenGene` | String | × | Null | Panda の隠し遺伝子。Bukkit `Panda.Gene` 名 |
| `variant.scale` | Double | × | `1.0` | Paper の scale 属性へ適用する外見・当たり判定倍率。`0.0625` - `16.0` |

未対応の `entityType` に指定された名前付き variant キーは無視されます。enum 名は大文字・小文字、ハイフン、空白の揺れを吸収して扱います。`scale` は対応する実体 Mob の Paper scale 属性へ適用し、範囲外は上下限へ補正します。

### equipment（装備設定）

Mobが表示上装備するアイテムを指定します。すべて任意項目です。

| キー                     | 型      | 必須 | デフォルト | 説明             |
|:-----------------------|:-------|:--:|:------|:---------------|
| `equipment.mainHand`   | String | ×  | Null  | メインハンド（Bukkit/Paper の標準 Material 名）   |
| `equipment.offHand`    | String | ×  | Null  | オフハンド（Bukkit/Paper の標準 Material 名）    |
| `equipment.helmet`     | String | ×  | Null  | ヘルメット（Bukkit/Paper の標準 Material 名）    |
| `equipment.chestplate` | String | ×  | Null  | チェストプレート（Bukkit/Paper の標準 Material 名） |
| `equipment.leggings`   | String | ×  | Null  | レギンス（Bukkit/Paper の標準 Material 名）     |
| `equipment.boots`      | String | ×  | Null  | ブーツ（Bukkit/Paper の標準 Material 名）      |
| `equipment.trim.material` | String | × | Null | 装備した防具に共通で付ける Armor Trim 素材。模様と両方指定する（例: `AMETHYST`） |
| `equipment.trim.pattern` | String | × | Null | 装備した防具に共通で付ける Armor Trim 模様。素材と両方指定する（例: `SILENCE`） |

※ アイテムマスタの `ref: item:` 参照は使用しません。例: `mainHand: IRON_SWORD`

### baseStats（ステータス）

プラグイン独自の `StatusType` を使用したステータス定義。class と同様の形式です。

| キー                   | 型      | 必須 | デフォルト | 説明                                   |
|:---------------------|:-------|:--:|:------|:-------------------------------------|
| `baseStats[]`        | List   | ○  | -     | ステータスのリスト                            |
| `baseStats[].status` | String | ○  | -     | ステータス名（`StatusType`。例: `MAX_HEALTH`） |
| `baseStats[].value`  | Double | ○  | -     | ステータス値                               |

#### baseStats[].status（StatusType）

共有カタログで定義されるステータスIDを指定します。（class / buff / equipment と同一の体系）

StatusTypeの定義は共有カタログ[`v1.status_types.yml`](../75.shared.status/v1.status_types.yml)を参照してください。

### ai.idle（非接敵時行動）— 全カテゴリ共通

| キー                     | 型      | 必須 | デフォルト | 説明                             |
|:-----------------------|:-------|:--:|:------|:-------------------------------|
| `ai.idle.behavior`     | String | ○  | -     | 非接敵時の行動パターン（後述 `IdleBehavior`） |
| `ai.idle.wanderRadius` | Double | ×  | 10.0  | `WANDER` 時の徘徊半径（ブロック単位）        |
| `ai.idle.speed`        | Double | ×  | 1.0   | 非接敵時の移動速度倍率（1.0 = 通常速度）        |

#### IdleBehavior
- `STATIONARY` : その場から動かない
- `WANDER` : スポーン地点を中心にランダムに徘徊
- `PATROL` : プラグイン側で定義された経路を巡回

### 参照（ref）
他DBからmobを参照する場合は `mob:` prefix を使用します（aliases: `mb`）。

---

## YAML 例

共通フィールドのみの最小構成例です。カテゴリ固有フィールドを含む完全な例は各サブディレクトリのスキーマ定義を参照してください。

```yaml
schemaVersion: 1
id: midgard_grassboar
type: MOB
category: ENEMY
name: "&aアルネリア・グラスボア"
level: 2
entityType: PIG
icon: PIG_SPAWN_EGG
iconModel: mob_head_pig
lore:
  - "&7風待ち草原の外れをうろつく流れ者。"
tags:
  - humanoid
  - windwait

shield:
  enabled: true
  max: 3
  rechargeTimeSeconds: 15
  rechargeAmount: 5

equipment:
  mainHand: IRON_SWORD

baseStats:
  - status: MAX_HEALTH
    value: 100
  - status: ATTACK
    value: 18
  - status: DEFENSE
    value: 0
  - status: MOVEMENT_SPEED
    value: 0.12

ai:
  idle:
    behavior: WANDER
    wanderRadius: 8
    speed: 0.8
  # ... カテゴリ固有のAI設定が続く（各スキーマ定義を参照）
```

### variant の補足例

```yaml
entityType: VILLAGER
variant:
  age: ADULT
  villagerType: PLAINS
  profession: LIBRARIAN
  villagerLevel: 3
```

```yaml
entityType: TROPICAL_FISH
variant:
  pattern: KOB
  bodyColor: BLUE
  patternColor: YELLOW
```
