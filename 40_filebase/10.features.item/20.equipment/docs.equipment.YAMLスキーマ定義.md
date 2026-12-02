# EQUIPMENT (装備) YAML スキーマ定義

武器、防具、アクセサリー、ツールなどの「装備して性能を変化させるアイテム」を表現します。
通常のアイテム共通項目（`schemaVersion` / `id` / `category` / `name` など）は `docs.item.YAMLスキーマ定義.md` を参照し、本書では Equipment 固有項目のみ定義します。

> **StatusType について**: `status`フィールドに使用できるIDは、共有カタログ`40_filebase/75.shared.status/v1.status_types.yml`を参照してください。
>
> **Equipment tag について**: `equipment[].tag`に使用できるIDと日本語定義は、共有カタログ`40_filebase/76.shared.tag/v1.tags.yml`の`EQUIPMENT`対象を参照してください。

## スキーマ定義
| キー                                                        | 型             | 必須 | デフォルト | 説明                                                                                                                                             |
|:----------------------------------------------------------|:--------------|:--:|:------|:-----------------------------------------------------------------------------------------------------------------------------------------------|
| `equipment[].slot`                                        | String        | ○  | -     | 装備スロット種別（後述）。                                                                                                                                  |
| `equipment[].handType`                                    | String        | ×  | ONE   | 手持ち装備の手数。`slot=WEAPON` または `slot=TOOL` の場合に使用（`ONE` / `TWO`）。                                                                                 |
| `equipment[].tag`                                         | String        | ×  | -     | 共有タグカタログの`EQUIPMENT`対象ID。`slot=ACCESSORY`では`AMULET` / `TALISMAN` / `CHARM` / `CORE` / `RELIC`のいずれかが必須。Toolでは採集条件との照合にも使用する |
| `equipment[].requiredLevel`                               | Integer       | ×  | 0     | 装備に必要なプレイヤーレベル。`0` で制限なし。                                                                                                                      |
| `equipment[].requiredClasses[]`                           | List<Object>  | ×  | -     | 装備可能な現在クラスと必要クラスレベルのリスト（任意）。未指定時は全クラス装備可。                                                                                                  |
| `equipment[].requiredClasses[].classId`                   | String        | ○  | -     | 装備可能なクラス ID。プレイヤーが現在選択しているクラスと一致する必要がある。                                                                                                  |
| `equipment[].requiredClasses[].level`                     | Integer       | ×  | 1     | 対象クラスに必要なクラスレベル。                                                                                                                               |
| `equipment[].requiredStatuses[]` | List<Object> | × | [] | 装備に必要な基本能力値の一覧。すべての条件を満たす必要があります。 |
| `equipment[].requiredStatuses[].status` | String | ○ | - | 共有ステータス定義の `PRIMARY` の ID。同じ ID は1回だけ指定できます。 |
| `equipment[].requiredStatuses[].value` | Number | ○ | - | 装備に必要な下限値。有限の正数を指定します。 |
| `equipment[].usableSkills[]`                              | List<String>  | ×  | []    | `slot: SKILLBOOK` 専用。装備中に使用を許可するスキルの `skill:<id>` 参照。通常のスキルブックでは1件以上必須。空値・重複・未定義参照は不可。 |
| `equipment[].setId`                                       | String        | ×  | -     | このアイテムが属するセット効果ID（架空例: `example_guardian_set`）。セット効果定義は `set_effect/docs.set_effect.YAMLスキーマ定義.md` を参照。                                                  |
| `equipment[].stats[]`                                     | List          | ×  | -     | 装備中に適用される基礎ステータス補正のリスト（後述）。                                                                                                                    |
| `equipment[].stats[].status`                              | String        | ×  | -     | 対象ステータス（`StatusType`）。例: `ATTACK` / `DEFENSE` / `MOVEMENT_SPEED`。                                                                              |
| `equipment[].stats[].type`                                | String        | ×  | -     | 補正方式（`FLAT` / `SCALAR`）。`FLAT` は加算、`SCALAR` は同一装備内の同じステータスのフラット値へ適用する最終乗数。                                                                                             |
| `equipment[].stats[].value`                               | String/Object | ×  | -     | ステータスの下限値/上限値。固定値（例: `12`）、固定範囲（例: `10~20`）、または `min/max` オブジェクト（後述）で指定。パーセンテージ系ステータスの `FLAT` は表示単位（`1` = `+1%`）で指定し、`SCALAR` は係数（`0.50` = `×50%`）で指定する。                                           |
| `equipment[].stats[].value.min`                           | String        | ×  | -     | ステータス下限値。固定値または範囲（例: `10` / `10~20`）。                                                                                                          |
| `equipment[].stats[].value.max`                           | String        | ×  | -     | ステータス上限値。固定値または範囲（例: `21` / `21~50`）。                                                                                                          |
| `equipment[].durability.max`                              | Integer       | ×  | -     | 最大耐久値（任意）。指定しない場合は耐久管理なし。                                                                                                                      |
| `equipment[].durability.consume`                          | Integer       | ×  | 1     | 1回の使用/攻撃で減る耐久値。`durability.max` を指定した場合に使用。                                                                                                    |
| `equipment[].enchant`                                     | Object        | ×  | -     | エンチャントシステム設定。指定しない場合はエンチャント不可。                                                                                                                 |
| `equipment[].enchant.maxSlots`                            | Integer       | ×  | 1     | 装備に付与できるエンチャントの最大スロット数。固定値。                                                                                                                    |
| `equipment[].enhance.maxLevel`                            | Integer       | ×  | -     | 強化の最大レベル。指定しない場合は強化不可。固定値。                                                                                                                     |
| `equipment[].enhance.levels[].level`                      | Integer       | ×  | 0     | 強化レベル（1 〜 `maxLevel`）。                                                                                                                         |
| `equipment[].enhance.levels[].statIncrease[]`             | List          | ×  | -     | この強化レベルで上昇するステータス幅のリスト（前レベルからの差分）。プラグインはこの値を累積してステータス補正を計算する。                                                                                  |
| `equipment[].enhance.levels[].statIncrease[].status`      | String        | ×  | -     | 対象ステータス（`StatusType`）。                                                                                                                         |
| `equipment[].enhance.levels[].statIncrease[].type`        | String        | ×  | -     | 補正方式（`FLAT` / `SCALAR`）。                                                                                                                       |
| `equipment[].enhance.levels[].statIncrease[].value`       | String        | ×  | -     | 上昇幅。固定値または範囲（例: `3` / `2~5`）。                                                                                                                  |
| `equipment[].enhance.levels[].durabilityBonus`            | Integer       | ×  | -     | この強化レベルで加算される最大耐久値。                                                                                                                            |
| `equipment[].enhance.levels[].successRate`                | Float         | ×  | 1.0   | 強化成功率（`0.0` 〜 `1.0`）。`1.0` で必ず成功。武器・防具の状態変化前（rank 0）の標準値は `00_docs/10_AIパーソナライズ/ファイルベース/feature/16-equipment.md` に従う。 |
| `equipment[].enhance.levels[].failAction`                 | String        | ×  | NONE  | 強化失敗時の挙動（`NONE` / `SET_LEVEL` / `DECREASE_ONE`）。                                                                                                       |
| `equipment[].enhance.levels[].failTargetLevel`            | Integer       | ×  | -     | `failAction: SET_LEVEL` の失敗時に設定する強化値。                                                                                                                |
| `equipment[].rune`                                        | Object        | ×  | -     | ルーンスロットシステム設定。指定しない場合はルーン装着不可。                                                                                                                 |
| `equipment[].rune.maxSlots`                               | Integer / Object | ×  | 0     | 装備に装着できるルーンの最大スロット数。整数の固定値、または `random` に範囲文字列を指定するオブジェクト。`0` で装着不可。                                               |
| `equipment[].rune.maxSlots.random`                      | String        | ×  | -     | `maxSlots` がオブジェクトの場合に指定する範囲文字列（例: `0~1`）。`random` の `min` / `max` オブジェクト形式は未対応。                                                     |
| `equipment[].transcendence[]`                             | List          | ×  | -     | 状態変化（進化・覚醒・超越など）の定義リスト。指定した素材を消費することでアイテムの各種パラメータを上書きする。                                                                                       |
| `equipment[].transcendence[].name`                        | String        | ×  | -     | 状態変化の名称（例: `進化` / `覚醒` / `超越`）。ゲーム内UIに表示される。                                                                                                   |
| `equipment[].transcendence[].rank`                        | Integer       | ×  | -     | 状態変化の強さ指標。数値が大きいほど上位の状態変化。同一装備内で一意である必要がある。プラグインはこの値を使い、現在の状態変化より `rank` が低い状態変化への遷移を禁止する。                                                     |
| `equipment[].transcendence[].requiredEnhanceLevel`        | Integer       | ×  | 0     | 状態変化に必要な最小強化値。オーブ対象一覧では、現在状態の有効な `enhance.maxLevel` 到達後、かつこの値以上の場合に状態変化を選択できる。                                                   |
| `equipment[].transcendence[].requiredMaterials[].itemId`  | String        | ×  | -     | 状態変化に必要な素材アイテムID。                                                                                                                                |
| `equipment[].transcendence[].requiredMaterials[].amount`  | Integer       | ×  | -     | 必要な素材の個数。                                                                                                                                       |
| `equipment[].transcendence[].requiredCurrency`            | Integer       | ×  | 0     | 状態変化に必要な通貨量（ゴールドなど）。                                                                                                                            |
| `equipment[].transcendence[].overrides.name`              | String        | ×  | -     | 状態変化後のアイテム名称。未指定時は変更なし。                                                                                                                        |
| `equipment[].transcendence[].overrides.enhance.maxLevel`  | Integer       | ×  | -     | 状態変化後に上書きする `enhance.maxLevel`。未指定時は変更なし。                                                                                                      |
| `equipment[].transcendence[].overrides.enchant.maxSlots`  | Integer       | ×  | -     | 状態変化後に上書きする `enchant.maxSlots`。未指定時は変更なし。                                                                                                      |

`slot: TOOL` の採集道具は、`stats[]` に `GATHERING_LEVEL` を明示した場合だけそのレベルを持ちます。`GATHERING_LEVEL` 未定義の道具はレベル0として扱い、採集オブジェクトの `level` を満たしません。採集速度は従来どおり `MINING_SPEED` で定義します。

`slot: TOOL` / `tag: FISHING_ROD` の釣り竿は、`FISHING_LEVEL` でワールド別出現テーブルの段階を定義します。使用する竿単体のロール・強化・エンチャント・ルーンを集計し、非負整数へ切り捨ててキャスト時に固定します。他装備・職業・Buff・セット効果は出現テーブル選択に含めません。未定義は0で、追加前のインスタンスにロールがない場合だけ現在マスタの値を補完します。キャスト距離は既存の `CAST_DISTANCE`、巻き取り性能は竿単体の `ATTACK`（正の値がない場合は10）を使用します。

### equipment[].slot
以下のいずれかの値を指定します。

- `WEAPON`
- `SUBWEAPON`
- `HEAD`
- `CHEST`
- `LEGS`
- `FEET`
- `ACCESSORY`
- `SKILLBOOK`
- `TOOL`

`SKILLBOOK` は装備 GUI の頭防具左（slot 10）に1個装備できます。`usableSkills` に複数の `skill:<id>` を指定でき、装備中だけ使用許可に加わります。スキルの習得状態とバインド条件は別に判定されます。スキルブックに `enchant` は指定しません。

ネクサスの聖典（`20a00474`）は同じ装備枠を使い、使用できるスキルは個体に登録した通常のスキルブックから取得します。マスターの `usableSkills` は省略します。

`SUBWEAPON` は表示名「補助装備」の装備種別で、オフハンドにだけ装備できます。補助装備ではない武器・道具・通常アイテムをオフハンドへ割り当てることはできません。

`slot: WEAPON` の主攻撃力は、`tag: SWORD` / `HAMMER` / `SPEAR` なら `MELEE_ATTACK`、`tag: BOW` / `SHORTBOW` / `LONGBOW` なら `RANGED_ATTACK`、`tag: WAND` / `STAFF` なら `MAGIC_ATTACK` のように、攻撃種別に対応するステータスを指定します。`ATTACK` は全攻撃種別へ影響する共通攻撃力として、追加で指定する場合に使用します。

### equipment[].handType
`slot=WEAPON` または `slot=TOOL` のときに指定します。

### CARTOGRAPH tool

共有tag `CARTOGRAPH` は、ダンジョンmap／archiveを開く再利用可能toolを表します。標準定義 `20a00042` は `slot: TOOL`、`handType: ONE`、`maxStack: 1`、最大耐久300、登録消費75です。`durability.consume` はこのtoolでは通常clickごとの消費ではなく、異なるdungeon sessionを初回登録した時だけPluginが固定消費します。同じsessionの再表示では消費しません。耐久回復は既存のgeneric repair orbを使用します。

### HOOKSHOT tool

共有tag `HOOKSHOT` は、crossbow iconでフックを装填し、固体blockへ射出して使用者を物理的に牽引するtoolを表します。標準定義 `20a00043` は `slot: TOOL`、`handType: ONE`、`maxStack: 1`、最大耐久200、`durability.consume: 1`です。未装填の左クリックは従来どおり30 tickの装填を開始し、未装填の右クリックも30 tickの装填だけを開始します。装填完了時だけ `10a00057` materialを1個消費して個体のinventory metadataへloaded状態を保存し、左クリック装填で現在の照準が有効な場合だけ自動発射します。右クリック装填は自動発射せずloaded状態を保持します。装填完了時または再試行の左クリックが固体blockへ有効に命中した場合だけ、この耐久値を消費して発射します。照準・耐久のいずれかが不成立ならloaded状態と耐久を保持し、装填済みフックを外す操作は提供しません。loaded状態はLoreに `フック装填済み` と表示し、クライアント向けにはバニラのチャージ済みクロスボウアイコンを表示します。

### equipment[].tag（アクセサリ）

`equipment[].slot=ACCESSORY` のときは、配置可能な種類別アクセサリ枠を次の値で指定します。同じ tag の複数枠はゲーム側が空き枠を選択します。

| 値 | 装備可能数 | GUI 空枠素材 |
|:--|--:|:--|
| `AMULET` | 1 | チェスト付きトロッコ |
| `TALISMAN` | 2 | かまど付きトロッコ |
| `CHARM` | 3 | トロッコ |
| `CORE` | 1 | ホッパー付きトロッコ |
| `RELIC` | 2 | TNT付きトロッコ |

- `ONE` : 片手装備
- `TWO` : 両手装備

### equipment[].requiredLevel / requiredClasses

- `requiredLevel` はアカウントのプレイヤーレベルに対する制限です。
- `requiredClasses` は候補のいずれかが現在選択中のクラス ID と一致し、その候補の `level` 以下ではない場合に成立します。`level` はプレイヤーレベルではなくクラスレベルです。
- 防具、補助装備、アクセサリは条件未達時に装備スロットへ移動できません。武器はメインホットバーへ割り当てられますが、条件未達中はクリック操作と装備由来ステータスが無効になります。

### equipment[].requiredStatuses

- `status` は `75.shared.status` で `PRIMARY` の `STRENGTH`・`DEXTERITY`・`INTELLIGENCE`・`VITALITY`・`AGILITY`・`LUCK` のいずれかです。重複指定は読み込みエラーになります。
- すべての装備の寄与を除いた基本能力値を使用します。基礎値、レベル、職業、スキルツリー、パッシブスキル、有効なバフの補正が入ります。
- 下限を一つでも下回ると新しく装備できません。装備中に未達になると装着状態を保持したまま、能力値補正、セット数、武器の使用、スキルブックの許可が停止します。

### equipment[].stats[].type
- `FLAT` : 定数加算
- `SCALAR`: 同一装備内の対応する `FLAT` の最終乗数。対応する `FLAT` がない場合は無効。

### equipment[].stats[].value

`value` は、プラグイン側で扱う 1 つのステータスの下限値 / 上限値を表します。API 側で範囲内の値を 1 つの固定値に解決するものではありません。

指定方法は以下の 3 通りです。

1. 固定値
`value: 12`

2. 固定範囲
`value: 10~20`

3. 下限値 / 上限値を個別に指定
`value: { min: 10~20, max: 21~50 }`

3 の形式では、装備個体ごとに `min` と `max` をそれぞれの範囲から決定できます。

### equipment[].stats[].random（生成時一回の抽選）

`random` は単一の数値 `value` に明示指定した場合だけ有効です。未指定の固定値・旧範囲指定の解釈は変えません。`value` のオブジェクト・`~` 範囲・行の `min/max` と併記できません。同値の `min/max` もマスターでは範囲形式として拒否します。

| キー | 型 | 必須 | デフォルト | 説明 |
|:--|:--|:--:|:--|:--|
| `equipment[].stats[].random` | Object | × | - | 単一基準値に対する生成時一回の離散抽選。 |
| `equipment[].stats[].random.offsetMin` | Number | ○ | - | 基準値へ加算する下端。 |
| `equipment[].stats[].random.offsetMax` | Number | ○ | - | 基準値へ加算する上端。 |
| `equipment[].stats[].random.step` | Number | ○ | - | offsetMin起点の候補の刻み。0より大きい値。 |
| `equipment[].stats[].random.zeroChance` | Number | × | 0 | 通常抽選より先に結果を0とする確率。0～1。 |

基準値・両offset・stepは有限の数値かつ小数4桁以内、offsetMin以下offsetMax、offset差はstepの整数倍、候補数 `(offsetMax-offsetMin)/step+1` は100万以下とします。基準値＋offsetの両端も有限でなければなりません。zeroChanceは有限の0～1で、0より大きい場合は通常区間が0を含む指定を拒否します。通常分岐の各候補は等確率です。

Pluginが新規個体生成時に抽選し、確定値を既存の個体ステータス `min=max` として永続化します。保存済み個体の読込、マスター再読込、表示、戦闘ではこの生成時抽選を再実行しません。マスターの表示・比較では抽選せず、範囲と0の確率を扱います。APIは基準値を従来どおり同値の `value.min/max` へ正規化し、`random` を保持します。

APIと編集サイトでは.NETのdecimal型で表せる範囲の十進数を使用します。基準値・両offset・step自体と通常区間の両端はdoubleとの十進往復で値が変わらず、複数候補のstepは両端の最大絶対値におけるdoubleの隣接間隔以上とします。巨大値で候補が同じ数値へ丸まる設定を拒否します。

```yaml
- status: MELEE_ATTACK
  type: FLAT
  value: 100
  random: {offsetMin: -8, offsetMax: 8, step: 1}
- status: FIRE_DAMAGE_INCREASE
  type: FLAT
  value: 0
  random: {offsetMin: 1, offsetMax: 10, step: 0.1, zeroChance: 0.95}
```

後者は95%で0、残る5%で1.0～10.0を0.1刻みに抽選します。火・氷・雷の `*_DAMAGE_INCREASE` は `type: FLAT` で数値10が10%増加（倍率1.1）です。`SCALAR` は従来どおり係数であり、表示単位の%とは区別します。

### equipment[].enhance.levels[].statIncrease

同じステータス・補正方式の強化値を現在の強化段階まで合計します。ゼロ抽選（random.zeroChance > 0）がある基礎FLATと同じステータスの強化SCALARは、その基礎ロールに累積倍率を掛けます。未付与の基礎値は0のままで、同じステータスの別の基礎行、エンチャント、ルーンのFLATはこの強化倍率の対象外です。

### equipment[].enhance.levels[].failAction
強化失敗時の挙動を指定します。

- `NONE` : 強化値を変更しない
- `SET_LEVEL` : `failTargetLevel` で指定した強化値へ変更する
- `DECREASE_ONE` : 現在の強化値を 1 下げる（強化値 0 未満にはならない）

強化試行は結果にかかわらず、起点となったオーブを必ず 1 個だけ消費します。装備マスタ側では追加素材・通貨を定義しません。

### statIncrease について

`statIncrease` は各強化レベルで前レベルから上昇するステータス幅（差分）を指定します。プラグインはこの値を Lv1 から対象レベルまで累積することで、そのレベルの装備が持つ最終的なステータス補正を算出します。

#### 具体例（ATTACK の場合）

|  強化Lv  | `statIncrease.value`（前Lvからの上昇幅） | 累積補正値（プラグインが計算） |
|:------:|:-------------------------------:|:---------------:|
| 0（未強化） |                —                |        0        |
|   1    |            3（0 → 3）             |        3        |
|   2    |            2（3 → 5）             |        5        |
|   3    |            3（5 → 8）             |        8        |

- プラグインは `statIncrease` を累積してステータス補正を計算するため、絶対値を別途指定する必要はありません。
- `statIncrease` を省略した場合、そのレベルでの上昇幅はゼロとして扱われます。

### equipment[].enchant について

装備マスタは `maxSlots` だけを保持します。重み付き効果候補は共通エンチャントマスタ
`40_filebase/12.features.enchant/` へ装備種別ごとに定義し、エンチャントオーブがそのマスタ ID と
空き枠・全空き枠・ランダム上書きの動作を指定します。同じ `effectId` は一つの装備へ重複付与されません。

### オーブによる強化

装備マスタには各レベルの `successRate`、`failAction`、必要に応じて `failTargetLevel` を定義します。
対象ランク・装備種別はオーブ側で定義し、強化時の消費は使用したオーブ 1 個だけです。

ノクス装備を除く武器・防具を新規追加する場合、状態変化前（rank 0）の各強化レベルには、装備設計書で定めた標準成功率（`+1: 1.0`、`+2`～`+4: 0.75`、`+5`～`+6: 0.50`、`+7`～`+8: 0.35`、`+9: 0.20`、`+10`以上: 0.05）を明記します。状態変化後に追加される強化レベルは、状態変化後の個別設計として定義します。

### equipment[].transcendence について

状態変化システムは、指定した素材・通貨を消費することでアイテムの各種パラメータを上書きする仕組みです。「進化」「覚醒」「超越」など、ゲームデザインに応じた名称を自由に設定できます。

- `name` で状態変化の名称を指定します（例: `進化` / `覚醒` / `超越`）。
- `requiredEnhanceLevel` で状態変化に必要な強化値を指定します。オーブ対象一覧は現在状態の有効な強化上限へ到達した次の rank だけを提示します。
- 必要な素材・通貨は `requiredMaterials` / `requiredCurrency` へ直接指定し、オーブとは別に確認画面で不足を表示します。
- `overrides` に上書きしたいパラメータのみ指定します。未指定のパラメータは変更されません。
- 上書き可能なパラメータ: `name`（アイテム名称）/ `enhance.maxLevel` / `enchant.maxSlots` / `rune.maxSlots`。
- 複数の状態変化を定義した場合、リストの順番に段階的に適用できます（例: 進化→覚醒→超越）。
- `rank` で各状態変化の強さ指標を指定します。プラグインは現在の `rank` より低い `rank` の状態変化への遷移を禁止し、整合性を保ちます（例: 覚醒 rank:2 → 進化 rank:1 への逆行を防止）。

### equipment[].rune について

ルーンスロットシステムは、ルーンアイテムを装備のスロットに嵌め込むことでステータス補正を付与する仕組みです。ルーンからスキルは付与しません。

- `maxSlots` には整数の固定値、または `random` に範囲文字列を持つオブジェクトを指定します。例: `maxSlots: 2` または `maxSlots: { random: "0~1" }`。後者は装備作成時にスロット数をランダムに決定します。`random` に `min` / `max` を持つオブジェクト形式は未対応です。
- ルーン側の `requiredEnhanceLevel` が装備の現在の強化レベル以下でなければ装着できません。
- ルーン側の `targetSlots` に装備の `slot` 種別（または `ANY`）が含まれている場合のみ装着可能です。
- ルーン側の `targetTags` が指定されている場合、装備の `tag` がいずれかに一致する場合のみ装着可能です。`targetSlots` と `targetTags` の両方を指定した場合は AND 条件です。
- 装備側ではルーン ID による個別許可リストを定義しません。ルーンの適合条件はルーン側へ集約します。

### 参照（ref）
Equipment の追加効果で Buff を参照する場合は `buff:` prefix を使用します（aliases: `bf`）。

- 例: `ref: buff:haste_small`

ルーンを参照する場合は `rune:` prefix を使用します（aliases: `rn`）。

- 例: `ref: rune:60a00001`

セット効果を参照する場合は `set:` prefix を使用します（aliases: `st`）。セット効果スキーマの詳細は `set_effect/docs.set_effect.YAMLスキーマ定義.md` を参照。

- 架空例: `set:example_guardian_set`

## YAML 例

### 例1: 基本的な武器（tag あり）

```yaml
schemaVersion: 1
id: bronze_sword
category: EQUIPMENT
name: "&fブロンズソード"
icon: IRON_SWORD
rarity: COMMON
lore:
	- "&7初心者向けの片手剣。"

maxStack: 1
equipment:
	slot: WEAPON
	handType: ONE
	tag: SWORD
	requiredLevel: 3
	requiredClasses:
		- classId: swordsman
		  level: 5
	stats:
		- status: MELEE_ATTACK
		  type: FLAT
		  value: 12
		- status: CRITICAL_RATE
		  type: FLAT
		  value: 0.03
	durability:
		max: 120
		consume: 1
```

### 例2: ツール（tag あり）

```yaml
schemaVersion: 1
id: iron_pickaxe
category: EQUIPMENT
name: "&f鉄のツルハシ"
icon: IRON_PICKAXE
rarity: COMMON
lore:
  - "&7採掘に使う鉄製のツルハシ。"

maxStack: 1
equipment:
  slot: TOOL
  tag: PICKAXE
  stats:
    - status: MINING_SPEED
      type: FLAT
      value: 5
  durability:
    max: 200
    consume: 1
```

### 例3: アクセサリー（value の min / max を個別ランダム指定）

```yaml
schemaVersion: 1
id: silver_amulet
category: EQUIPMENT
name: "&fシルバーアミュレット"
icon: DIAMOND
rarity: UNCOMMON
lore:
  - "&7魔力を高める銀製のアミュレット。"

maxStack: 1
equipment:
  slot: ACCESSORY
  tag: AMULET
  stats:
    - status: MAGIC_ATTACK
      type: FLAT
      value:
        min: 8~10
        max: 12~16
```

### 例4: 強化対応武器

```yaml
schemaVersion: 1
id: iron_sword
category: EQUIPMENT
name: "&f鉄の剣"
icon: IRON_SWORD
rarity: UNCOMMON
lore:
  - "&7強化することでさらに力を引き出せる剣。"

maxStack: 1
equipment:
  slot: WEAPON
  handType: ONE
  tag: SWORD
  requiredLevel: 5
  stats:
    - status: MELEE_ATTACK
      type: FLAT
      value: 20
  durability:
    max: 150
    consume: 1
  enhance:
    maxLevel: 5
    levels:
      - level: 1
        statIncrease:
          - status: MELEE_ATTACK
            type: FLAT
            value: 3
        durabilityBonus: 10
        successRate: 1.0
        failAction: NONE
      - level: 2
        statIncrease:
          - status: MELEE_ATTACK
            type: FLAT
            value: 2
        durabilityBonus: 10
        successRate: 0.75
        failAction: NONE
      - level: 3
        statIncrease:
          - status: MELEE_ATTACK
            type: FLAT
            value: 3
          - status: CRITICAL_RATE
            type: FLAT
            value: 1.0
        durabilityBonus: 20
        successRate: 0.75
        failAction: SET_LEVEL
        failTargetLevel: 0
```

### 例5: エンチャント対応装備

以下は架空の装備マスタを新規作成する場合の記述例です。既存ファイルへの追記例ではありません。

```yaml
schemaVersion: 1
id: example_enchanted_chestplate
category: EQUIPMENT
name: "&f鉄の胸当て"
icon: IRON_CHESTPLATE
rarity: COMMON
lore:
  - "&7鍛冶師が作った標準的な胸当て。"

maxStack: 1
equipment:
  slot: CHEST
  requiredLevel: 5
  stats:
    - status: DEFENSE
      type: FLAT
      value: 15
  durability:
    max: 200
    consume: 1
  enchant:
    maxSlots: 2
```

### 例6: ルーンスロット対応装備

```yaml
schemaVersion: 1
id: runic_iron_sword
category: EQUIPMENT
name: "&fルーン鉄の剣"
icon: IRON_SWORD
rarity: UNCOMMON
lore:
  - "&7ルーンを嵌め込むことで力を引き出せる剣。"

maxStack: 1
equipment:
  slot: WEAPON
  handType: ONE
  tag: SWORD
  requiredLevel: 5
  stats:
    - status: MELEE_ATTACK
      type: FLAT
      value: 20
  durability:
    max: 150
    consume: 1
  enhance:
    maxLevel: 5
    levels:
      - level: 1
        statIncrease:
          - status: MELEE_ATTACK
            type: FLAT
            value: 3
        successRate: 1.0
        failAction: NONE
  rune:
    maxSlots: 2
```

### 例6-2: ルーンスロット数ランダム対応装備

```yaml
schemaVersion: 1
id: runic_iron_sword_random
category: EQUIPMENT
name: "&fルーン鉄の剣（ランダムスロット）"
icon: IRON_SWORD
rarity: UNCOMMON
lore:
  - "&7ルーンを嵌め込むことで力を引き出せる剣。"
  - "&7スロット数は作成時にランダムで決まる。"

maxStack: 1
equipment:
  slot: WEAPON
  handType: ONE
  tag: SWORD
  requiredLevel: 5
  stats:
    - status: MELEE_ATTACK
      type: FLAT
      value: 20
  durability:
    max: 150
    consume: 1
  rune:
    maxSlots:
      random: "1~3"
```

### 例7: ルーンスロット対応装備（強化対応）

```yaml
schemaVersion: 1
id: sacred_chestplate
category: EQUIPMENT
name: "&6聖なる胸当て"
icon: GOLDEN_CHESTPLATE
rarity: RARE
lore:
  - "&7ルーンを複数装着できる神聖な胸当て。"
  - "&e強化することで上位ルーンにも対応する。"

maxStack: 1
equipment:
  slot: CHEST
  requiredLevel: 10
  stats:
    - status: DEFENSE
      type: FLAT
      value: 30
  enhance:
    maxLevel: 5
    levels:
      - level: 1
        statIncrease:
          - status: DEFENSE
            type: FLAT
            value: 5
        successRate: 1.0
        failAction: NONE
  rune:
    maxSlots: 3
```

### 例8: 状態変化対応装備（進化・覚醒）

```yaml
schemaVersion: 1
id: iron_sword_evolvable
category: EQUIPMENT
name: "&f鉄の剣"
icon: IRON_SWORD
rarity: UNCOMMON
lore:
  - "&7進化・覚醒することでさらなる力を引き出せる剣。"

maxStack: 1
equipment:
  slot: WEAPON
  handType: ONE
  tag: SWORD
  requiredLevel: 5
  stats:
    - status: MELEE_ATTACK
      type: FLAT
      value: 20
  enhance:
    maxLevel: 5
  enchant:
    maxSlots: 1
  rune:
    maxSlots: 1
  transcendence:
    - name: 進化
      rank: 1
      requiredMaterials:
        - itemId: magic_crystal
          amount: 10
        - itemId: iron_ingot
          amount: 20
      requiredCurrency: 5000
      overrides:
        name: "&a進化した鉄の剣"
        enhance:
          maxLevel: 10
        enchant:
          maxSlots: 2
        rune:
          maxSlots: 2
    - name: 覚醒
      rank: 2
      requiredMaterials:
        - itemId: astral_dust
          amount: 20
      requiredCurrency: 10000
      overrides:
        name: "&b覚醒した鉄の剣"
        enhance:
          maxLevel: 15
        enchant:
          maxSlots: 3
        rune:
          maxSlots: 3
```
