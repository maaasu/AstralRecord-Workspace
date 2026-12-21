# Mob 共通 YAML スキーマ定義

全カテゴリ（`ENEMY` / `BOSS` / `NPC`）共通の Mob フィールドを定義します。ステータスは共有カタログ [`v1.status_types.yml`](../75.shared.status/v1.status_types.yml) に基づき、AI は本スキーマの行動パラメータに従ってゲームサーバーが制御します。

設計方針・アイコン運用は [Mob 設計](../docs/feature/40-mob.md)、実例は [`enemy/v1.arneria_nightbone.yml`](enemy/v1.arneria_nightbone.yml)・[`boss/v1.morgras.yml`](boss/v1.morgras.yml)・[`npc/v1.alchemy_merchant.yml`](npc/v1.alchemy_merchant.yml) を参照してください。

| カテゴリ | 固有スキーマ | 用途 |
|:---|:---|:---|
| `ENEMY` | [Enemy スキーマ](enemy/docs.enemy.YAMLスキーマ定義.md) | 通常の敵 Mob |
| `BOSS` | [Boss スキーマ](boss/docs.boss.YAMLスキーマ定義.md) | ボス Mob（固有ギミックは実装側） |
| `NPC` | [NPC スキーマ](npc/docs.npc.YAMLスキーマ定義.md) | 非戦闘 Mob（会話・ショップ・施設等） |

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | - | Mob テンプレート ID（例: `arneria_nightbone`） |
| `type` | String | ○ | - | 種別（`MOB`） |
| `category` | String | ○ | - | カテゴリ（`ENEMY` / `BOSS` / `NPC`）。配置フォルダと一致させる |
| `name` | String | ○ | - | ゲーム内表示名（色コード可） |
| `title` | String | × | Null | 二つ名・称号 |
| `level` | Integer | ○ | - | 既定レベル。`levels[]` 定義時は最小レベルと一致させる |
| `levels[]` | List<Map> | × | 空 | 同一マスタ内のレベル別プロファイル（共通定義への部分上書き） |
| `entityType` | String | ○ | - | Minecraft エンティティ種別（例: `ZOMBIE`）。NPC はブロック Material 名も指定可（詳細は [NPC 設計](../docs/feature/49-npc.md)） |
| `skin` | Map | × | Null | 外見スキン設定（主に `entityType: PLAYER` で使用） |
| `variant` | Map | × | `age: ADULT` | 同一マスタから生成される個体の見た目差分を固定する設定 |
| `nameVisible` | Boolean | × | true | ネームタグ表示の有無 |
| `icon` | String | × | Null | 頭アイコンまたは代替素材（Minecraft `Material` 名） |
| `iconModel` | String | × | Null | `ENEMY` / `BOSS` 用の頭モデル役割名（[GUI 台帳](../../50_resourcepack/gui-icons.json) の `mob_head_*`） |
| `iconTexture` | String | × | Null | `icon: PLAYER_HEAD` 時のみ適用する Base64 `textures` 値（公式 texture URL 限定） |
| `lore` | List<String> | × | emptyList | 説明文（色コード可） |
| `tags` | List<String> | × | emptyList | [`v1.tags.yml`](../76.shared.tag/v1.tags.yml) の `MOB` 対象タグ ID |
| `defenseEligible` | Boolean | × | false | 防衛戦の敵候補に含めるか（`ENEMY` のみ `true` 許可、`levels[]` 上書き不可） |
| `shield` | Map | × | Null | シールド定義（未定義・`enabled: false` で無効） |

### levels（レベルプロファイル）

各要素の `level` は必須です。未指定項目は親の共通定義から継承し、`ai` の子 Map も再帰マージされます。`id` / `type` / `category` / `schemaVersion` / `entityType` / `defenseEligible` は共通定義で固定です。未指定・未一致のレベル参照時は最小レベルを採用します。

| キー | 型 | 必須 | 説明 |
|:---|:---|:--:|:---|
| `levels[].level` | Integer | ○ | プロファイルレベル（1 以上、同一 Mob 内で重複不可） |
| `levels[].name` | String | × | レベル別表示名 |
| `levels[].title` | String | × | レベル別称号 |
| `levels[].nameVisible` | Boolean | × | レベル別ネームタグ表示 |
| `levels[].icon` | String | × | レベル別アイコン素材 |
| `levels[].iconModel` | String | × | レベル別頭モデル（未指定で継承、明示 `null` で解除） |
| `levels[].iconTexture` | String | × | レベル別プレイヤーヘッドテクスチャ |
| `levels[].lore` / `tags` | List | × | レベル別説明・タグ |
| `levels[].skin` / `variant` / `equipment` | Map | × | レベル別外見・装備 |
| `levels[].baseStats` / `shield` | Map/List | × | レベル別ステータス・シールド |
| `levels[].ai` | Map | × | レベル別行動設定（子 Map 単位で継承） |
| `levels[].damageImmune` / `interactions` | Boolean/Map | × | レベル別ダメージ無効・NPC インタラクション |
| `levels[].drops` / `challenge` | Map | × | レベル別ドロップ・ボス挑戦設定 |

### skin（外見設定）

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `skin.texture` | String | × | Null | Base64 エンコードされたスキンテクスチャ値 |
| `skin.signature` | String | × | Null | テクスチャ署名値 |

### shield（シールド設定）

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `shield.enabled` | Boolean | × | false | シールドの有効化 |
| `shield.max` | Double | × | 0 | 最大シールド値（`enabled: true` 時に使用） |
| `shield.rechargeTimeSeconds` | Double | × | Null | 破壊から一括回復までの秒数（未設定時はリチャージなし） |
| `shield.rechargeAmount` | Double | × | `shield.max` | 回復完了時のシールド値（`shield.max` 超過も許可） |

### variant（見た目差分固定設定）

未対応の `entityType` に指定したキーは無視されます。enum 名の大文字・小文字や区切り差は正規化して解釈します。

| キー | 型 | 必須 | 既定値 | 説明 |
|:---|:---|:--:|:---|:---|
| `variant.age` | String | × | `ADULT` | 年齢表現（`ADULT` / `BABY`） |
| `variant.kind` | String | × | Null | エンティティ固有種別（Cat / Rabbit / Fox / Frog / Axolotl / Parrot / Mooshroom 等） |
| `variant.color` | String | × | Null | エンティティ固有色（Sheep / Horse / Llama 等） |
| `variant.style` | String | × | Null | 模様（Horse 等） |
| `variant.profession` | String | × | Null | Villager / ZombieVillager の職業名 |
| `variant.villagerType` | String | × | Null | Villager のバイオーム種別名 |
| `variant.villagerLevel` | Integer | × | Null | Villager の取引レベル（`1`〜`5` に丸めて適用） |
| `variant.pattern` | String | × | Null | TropicalFish 等の模様名 |
| `variant.bodyColor` | String | × | Null | TropicalFish 等の体色（DyeColor 名） |
| `variant.patternColor` | String | × | Null | TropicalFish 等の模様色（DyeColor 名） |
| `variant.mainGene` | String | × | Null | Panda の主遺伝子名 |
| `variant.hiddenGene` | String | × | Null | Panda の隠し遺伝子名 |
| `variant.scale` | Double | × | `1.0` | 外見・当たり判定倍率（`0.0625`〜`16.0` に丸めて適用） |

### equipment（装備設定）

表示用の標準 Minecraft `Material` 名を指定します（`ref: item:` 参照は不可）。

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `equipment.mainHand` | String | × | Null | メインハンド |
| `equipment.offHand` | String | × | Null | オフハンド |
| `equipment.helmet` | String | × | Null | ヘルメット |
| `equipment.chestplate` | String | × | Null | チェストプレート |
| `equipment.leggings` | String | × | Null | レギンス |
| `equipment.boots` | String | × | Null | ブーツ |
| `equipment.trim.material` | String | × | Null | 防具共通の Armor Trim 素材（`pattern` と両方指定） |
| `equipment.trim.pattern` | String | × | Null | 防具共通の Armor Trim 模様（`material` と両方指定） |

### baseStats（ステータス）

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `baseStats[]` | List | ○ | - | ステータスのリスト |
| `baseStats[].status` | String | ○ | - | 共有ステータス ID（[`v1.status_types.yml`](../75.shared.status/v1.status_types.yml)） |
| `baseStats[].value` | Double | ○ | - | ステータス値 |

### ai.idle（非接敵時行動）

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `ai.idle.behavior` | String | ○ | - | `STATIONARY`（静止）/ `WANDER`（徘徊）/ `PATROL`（巡回） |
| `ai.idle.wanderRadius` | Double | × | 10.0 | `WANDER` 時の徘徊半径（ブロック単位） |
| `ai.idle.speed` | Double | × | 1.0 | 非接敵時の移動速度倍率（`1.0` = 通常） |

### 参照（ref）

他マスタから Mob を参照する場合は `mob:` prefix（aliases: `mb`）を使用します。
