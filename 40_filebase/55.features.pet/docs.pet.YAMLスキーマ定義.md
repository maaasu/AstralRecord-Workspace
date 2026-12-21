# Pet YAML スキーマ定義

単一ファイル [`v1.pets.yml`](v1.pets.yml) にペットのルール・経験値パラメータ・全種族を定義します。`config.yml` の database/source は `pet`、マスター ID は `pets` です。構造検証の正本は [`schemas/pet-master.v1.schema.json`](schemas/pet-master.v1.schema.json) です。

成長・遺伝・経験値の計算式、スキル挙動、初期バランス方針は [Pet 設計](../docs/feature/55-pet.md)、実際の初期数値は [`v1.pets.yml`](v1.pets.yml) を参照してください。

## 共通フィールド

| キー | 型 | 説明 |
|:---|:---|:---|
| `schemaVersion` | Integer | `1` 固定 |
| `id` | String | `pets` 固定 |
| `rules` | Object | 共通ルール |
| `experience` | Object | 必要経験値・獲得経験値・成長補正パラメータ |
| `species[]` | List | 種族定義の配列 |

## `rules`

| キー | 型 | 説明 |
|:---|:---|:---|
| `maxLevel` | Integer | 成長度上限 |
| `wildMaxTier` / `breedMaxTier` | Integer | 野生・配合のステータスティア上限 |
| `skillSlotLevels[]` | Integer[3] | 1〜3 枠目の解放成長度（昇順、先頭は `1`） |
| `breedMinLevel` | Integer | 配合に必要な双方の成長度（2 枠目解放成長度以上） |
| `breedCooldownHours` | Number | 配合後に両親へ設定する待機時間（時間） |
| `mutationChance` | Number | 変異確率（`0`〜`1`） |
| `wildPotentialChance` | Number | 野生個体の各ステータス潜在付与確率（`0`〜`1`） |
| `potentialGrowthMultiplier` | Number | 潜在能力の成長増分倍率 |
| `potentialCountWeights[]` | Number[3] | 親の潜在数からの増減（−1 / 維持 / +1）抽選重み |
| `maleChance` | Number | オスの抽選確率（残りはメス） |
| `eggDropChance` | Number | 敵討伐時の卵抽選確率（`0`〜`1`） |
| `sizeGrowth` | Object | 外見サイズ補間設定（`initialScale` / `matureScale` / `matureLevel`） |
| `autonomousAttackRange` | Number | 自律索敵半径（`1`〜`32` ブロック） |
| `threatMultiplier` | Number | ペット攻撃の脅威倍率（`0`〜`1`） |
| `reviveOrbItemId` | String | `PET_REVIVE` オーブの `item:` 参照 |
| `facilityId` | String | 孵化・配合・施設復活を提供する NPC マスタ ID |
| `breedMaterials[]` / `reviveMaterials[]` | List | 消費素材（`itemId`: `item:` 参照、`quantity`: 正整数） |

## `experience`

| キー | 型 | 説明 |
|:---|:---|:---|
| `base` / `quadratic` | Integer | 必要経験値の基本値と成長度二乗係数 |
| `tierInterval` / `tierBonus` | Integer | 節目間隔と節目加算量 |
| `wave[]` | Integer[] | 成長度 1 から繰り返す波形加算配列 |
| `milestoneInterval` / `milestoneBase` / `milestoneLinear` | Integer | 大節目の間隔・基本値・線形係数 |
| `activityRate` | Number | 獲得経験値へ掛ける活動比率（`0`〜`1`） |
| `combatGain` / `gatheringGain` | Object | 討伐・採集の獲得経験値係数（`base`, `perLevel`。非負有限値、片方以上正、整数範囲オーバーフロー不可） |
| `growthRateMin` | Number | 個体成長補正の下限（`0 < x < 1`） |

## `species[]`

| キー | 型 | 説明 |
|:---|:---|:---|
| `id` / `displayName` | String | 種族 ID と日本語表示名 |
| `entityType` | String | `WOLF` / `CAT` / `CHICKEN` |
| `eggItemId` / `petItemId` | String | 卵・孵化後個体の `item:` 参照 |
| `dropWeight` | Number | 卵当選後の種族抽選重み |
| `names[]` | String[] | 孵化時の名前候補（50 件以上、種族内で重複不可） |
| `sizeMin` / `sizeMax` | Number | 基礎個体サイズの下限・上限 |
| `hatchMaterials[]` | List | 孵化時の消費素材（`itemId`, `quantity`） |
| `stats` | Object | 遺伝項目（`VITALITY` / `POWER` / `DEFENSE` / `EVASION` / `SUPPORT`）別の設定 |
| `skills[]` | List | 種族固有スキル定義（T0〜T3 各 2 件、計 8 件） |
| `basicAttack` | Object | 全種族必須の基本攻撃（`damageRatio` / `cooldownSeconds` / `range`、いずれも正数） |

### `species[].stats.<stat>`

| キー | 型 | 説明 |
|:---|:---|:---|
| `tiers[]` | List | T0〜T10 の 11 段階（`tier`, `min`, `max`, `weight`。`min <= max`、隣接ティア重複不可） |
| `valueWeightPower` | Number | ティア内抽選重みの指数 |
| `growthPerLevel` | Number | 成長度 +1 あたりの個体能力増分 |
| `inheritanceMin` / `inheritanceMax` | Number | 主人からの継承係数の下限・上限 |
| `scale` | Number | 飽和式の調整定数（正数） |

### `species[].skills[]`

| キー | 型 | 説明 |
|:---|:---|:---|
| `id` / `name` | String | スキル ID と日本語名 |
| `tier` / `weight` | Integer / Number | ティア（`0`〜`3`）と抽選重み |
| `trigger` | String | `OWNER_HIT` / `OWNER_DODGE` / `PERIODIC` |
| `effect` | String | `FOLLOW_UP` / `ATTACK_SPEED` / `ATTACK_BUFF` / `HUNT_ORDER` / `DEFENSE_BREAK` / `EVADE_BUFF` / `MOON_DANCE` / `DEFENSE_BUFF` / `COUNTER` / `DAMAGE_REDUCTION` / `HEAL_HP` / `HEAL_MP` / `HEAL_ENERGY` / `ENERGY_SAVING` / `HEAL_ALL` |
| `cooldownSeconds` | Number | クールダウン（`PERIODIC` は発動周期） |
| `value` | Number | 倍率・割合（例: 5% = `0.05`、追撃 120% = `1.2`） |
| `chance` | Number | 発動確率（`0`〜`1`） |
| `durationSeconds` | Number | バフ・継続回復の持続時間（秒） |
| `hitCount` / `attackCount` | Integer | 連撃回数・発動に必要な主人命中回数 |
