# Class 設計

## 役割

Class は、プレイヤーの戦闘上の役割、成長傾向、利用できるスキルと装備傾向をまとめるテンプレートです。個別クラスの数値・初期 `usableSkills`・派生関係は各クラス YAML を正本とします。

## 設計方針

- クラスごとに主な戦闘距離、攻撃方法、生存方法、リソース運用と、伸ばす能力・弱点として残す能力を明確にします。
- クラス単体で全役割を満たさず、装備とスキルに選択余地を残します。
- 初期職は `adventurer`、一次派生職は `swordsman` / `hunter` / `mage` とします。最大レベルと標準の転職条件は次の基準に揃えます。
  - 一次職: 最大 Lv.60（`adventurer` Lv.10 以上・プレイヤー Lv.3 以上）
  - 二次職: 最大 Lv.125（元となる一次職 Lv.50 以上・プレイヤー Lv.15 以上）
  - 三次職: 最大 Lv.150（元となる二次職 Lv.80 以上）
- クラスは `usableSkills` で現在クラスにおける初期使用許可だけを定義し、習得・レベル・所持個体は変更しません。固有スキルの使用許可は原則スキルツリーで解放します。
- 一次職の系統色（ソードマン `&c`、ハンター `&a`、メイジ `&d`）など、各クラスの `name` と `shortName` の色コードを揃えます。`shortName`・`order`・ファイル名規則はスキーマ定義を正本とします。

## status の成長

`baseStats` は共有基礎値へ加算するクラス Lv.1 時点の初期補正、`growthPerLevel` はクラスレベルが1上がるごとの追加補正です。

```text
class status bonus = baseStats + growthPerLevel × (classLevel - 1)
```

- 移動速度上限は `MOVEMENT_SPEED_CAP` を `baseStats` に固定値で定義し、`growthPerLevel` には定義しません（系統基準: 冒険者・ソードマン系 `150`、メイジ系 `160`、ハンター系 `175`）。`AGILITY` 1 ポイントから移動速度への派生は `+0.1` です。
- `MOVEMENT_SPEED` の `growthPerLevel` は、装備・バフ・パッシブなしで現在クラスの最大レベルかつ配置済みの共通 PP・祖先職 CP・現職 CP ノードを全取得した理論値が上限と一致するよう次式で算出し、小数12桁で切り上げます（各職の実数値は各クラス YAML を参照）。

```text
L = maxLevel - 1
A = (5 + class base AGILITY + class growth AGILITY × L) × (1 + tree AGILITY SCALAR) + tree AGILITY FLAT
growth MOVEMENT_SPEED = (MOVEMENT_SPEED_CAP - 100 - tree MOVEMENT_SPEED FLAT - 0.1 × A) / L
```

## リソース成長

`MAX_MANA`・`MAX_ENERGY`・`MP_REGEN`・`ENERGY_REGEN` は、共有基礎値と知力派生を含む最終値（回復力は5秒単位）を目標に `growthPerLevel` を逆算します。最大レベルの主力スキル回転でも自然回復だけで全消費を賄わないようにし、装備と回復手段の価値を残します。

## progression

クラスそのものの解放段階を記載します。初期選択可能なクラスは同じ progression を基準とし、上位・派生クラスは解放条件となるクラスやコンテンツより後に置きます。

## 正本参照

- YAML スキーマ: [docs.class.YAMLスキーマ定義.md](../../20.features.class/docs.class.YAMLスキーマ定義.md)
- 個別クラス YAML: [`20.features.class/`](../../20.features.class/)
- ステータス: [v1.status_types.yml](../../75.shared.status/v1.status_types.yml)
- Minestom 実装: [feature/combat](../../../05_minestom/src/main/java/dev/astralrecord/server/feature/combat)、[feature/account](../../../05_minestom/src/main/java/dev/astralrecord/server/feature/account)
