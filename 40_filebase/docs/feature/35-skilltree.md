# Skilltree 設計

## 役割

Skilltree は、skill や能力解放の順序、前提関係、選択分岐を定義します。ノード定義と配置・接続構造は filebase JSON を正本とし、プレイヤー別の解放状態は `account-skilltree` API / DB を正本とします。表示・習得・保存の挙動は Minestom の現行実装を確認します。

## 設計方針

- 開始ノード、前提ノード、排他または分岐の意味を明確にします。
- 一本道だけでなく、同程度の進行度に役割の異なる選択肢を用意します。
- 後続ノードが前提ノードの役割を単純に無効化しないようにします。
- 存在しない skill や未実装の解放条件を参照しません。
- ノード効果は `effects[]` に統合し、`skill` と `status` を `type` で識別します。
- ノードには任意の `unlockCondition.classId` と `unlockCondition.playerLevel` を設定できます。職業レベル条件は持ちません。
- クラス条件は現在職そのもの、または `unlockClassLevel[].class` を再帰的に辿った祖先職なら成立します。複数経路のいずれかで祖先に到達できれば成立します。
- 条件不成立ノードは通常プレイヤーから非表示とし、解放済みでも効果を停止します。
- `skill` 効果はスキルの所有権ではなく使用許可を付与します。同じクラス条件では、同じスキルの使用許可を複数ノードへ重複定義しません。`unlockCondition.classId` が異なる場合に限り、同じスキルを別ノードへ定義できます。
- `nodeId` は Git 管理の `node-id-sequence.json` を高水位としてエディターが自動採番し、欠番を許容して削除済み ID を再利用しません。Plugin は採番状態を読み込みません。
- 配置は構造 JSON で `nodeId` と相対座標を直接対応させ、`positionId` は使用しません。
- edge は無向接続として端点だけを保持し、edge ID は持ちません。
- 自動配置は編集補助に限定し、採用した最終座標を必ず構造 JSON へ明示保存します。
- Plugin は JSON を読み取り専用で使用し、ゲーム内からノード定義や構造を書き換えません。

## コンテンツ設計

### PPノードの役割

プレイヤーレベルの上昇で得る PP を消費するノードを、スキルツリー進行の基礎とします。ユーザーの指示（2026-11-26）で、Path of Exile 2 の能力値ノードを参考に次の方針で設計します。

- 小ノードの基本は、解放時に基本能力値を1つ選んで +1 を得る選択ノード（`statusChoice`）とします。1ノードの補正は CP の小ノードと同程度に抑え、複数のステータスをまとめて大きく上げるパッケージは作りません。
- 選択の候補は方向ごとに2種類に絞り、どのノードでも全能力値を選べる形にはしません。1つの能力値へ振り切ったときに PP から得られる上限を決め（現在は筋力・器用さ・知力・体力が +25、敏捷性・幸運が +17）、`validate_astral.py` で照合します。
- 選択ノードの間に、攻撃力・最大HP などの固定ノードと、基本能力値を固定で上げるノードを混ぜます。固定ノードはカタログにある同じ効果の表現を再利用します。
- ときどき強ノード（主要・出口）を置きます。強ノードには、その方向を主に伸ばすビルドではなく、別の方向を主に伸ばすビルドが必須級として取りに来る効果を置き、一方向だけを伸ばし続けない構成にします。
- `skill` 効果とノード固有の説明は PP ノードに追加しません。

PP の獲得量と残高計算は現行 API の契約と整合させます。Minestom への移植時は Paper の既存計算と照合します。

#### PPとCPの配分

配分一覧の「スキルツリー」欄は PP と CP を合わせた標準とします。PP は全プレイヤーに初期5（プレイヤーLv − 1 + 5）です。CP は開放したクラスごとに初期4を持ち、職業レベルが1上がるたびに冒険者は2CP、ほかの職は1CPを得ます。未開放クラスの獲得量は0です。

- 基本能力値6種は PP と CP で半分ずつ担います。PP の選択は1ノードにつき +1、CP の配分係数 f は0.50です。
- PP の固定・強ノードが与えるその他の能力では、Lv50の PP 標準を「全PPノードの当該効果合計 × 54 / 132」とします。系統ごとの PP 比率 r は「PP標準 /（PP標準 + CP系統合計）」です。CP系統合計には、冒険者・親の一次職・二次職それぞれの調整前の正の象限合計を4象限で平均して足します。一次職では子の二次職、冒険者では全二次職の r を平均してから、f = max(0.50, 1 − r) を小数第2位に四捨五入します。PP が与えない能力の f は1です。
- CPの獲得量に合わせ、全能力に k =（最大クラスLv − 1）/（最大クラスLvで得るCP）を掛けます。冒険者は29/62、一次職は59/63、二次職は124/128です。調整前の職業・象限ごとの正の合計と負の合計を別々に f × k 倍し、ステータスの表示精度で四捨五入します。[調整前の基準値](../../../99_work/skilltree-astral/rebalance_baseline.json)

CP小ノードは単一効果を基本とします。各効果の下限は、調整前の単一効果の小ノードでの最小値です。単一効果の実例がない能力はCP全体の正の最小値を使います。主要・キーストーン・道標には、同じ象限の小ノードを上回る数または値の正の効果を置きます。

冒険者領域に限り、通常攻撃ダメージ増加・命中率・会心率・スキルダメージ増加の下限を各0.2ポイントにします。最大HP・最大MPは3、最大ENGは2を下限とします。攻撃力・防御力・基本能力値は整数で1以上とし、シールドブレイクは0.25以上を維持します。効果の表示精度と標準ステータス曲線は既存の値を使います。

### 中央聖域・開始リングと非対称クラスター円盤

- 中央の `r < 14.5` はノード・接続線を一切置かない中央聖域として空洞化します（将来の全職共通・新ポイント孤立強ノードと円状拡張リング用の余白）。
- 全職共通の 0PP 7ノード（メディテーション `1047` と基本能力値6種）で半径 `r ≈ 16.5` の開始リングを組み、そこからうねる4本の非対称 PP 幹線と四象限の冒険者領域へ伸ばします。
- 全体を引いて見た輪郭は半径 `r ≈ 77.0` の円盤形とし、下位職ほど中央寄り、上位職ほど外周寄り（冒険者 `r ≈ 19..35` → 一次職 `r ≈ 37..55` → 二次職 `r ≈ 57..77`）に配置します。
- 各象限の内部は同心円の二重リングや鏡像対称を避け、うねる主街道・多彩なクラスター塊（二重三日月・密集大輪・滴・三叉扇）・部分連絡路・大胆な星間余白を象限ごとに異なる構成で組みます。

### 職業地域と配置構造

職業別ノードは、職業ごとに地図上の別地域を作りません。同じ方角、中心からの距離帯、外周の輪郭を共有する「職業地域」に配置します。表示条件で他職業のノードが隠れたときにも、プレイヤーから見て不自然に欠けた地図や孤立した島に見えないようにするためです。

同時に表示されない兄弟職とその子孫は座標を共有できます。同じ段の職業は同じ配置ひな形を使い、同じ象限・同じスロットを完全に同じ座標に置きます。ノードID、能力、表示とスキル枠の使用有無は職業ごとに定めます。

- 同時に表示されるノード同士は、共通・祖先職を含めて1.7ブロック以上離します。
- 両端が同時に表示される接続同士は、端点を共有する組を除き、交差・重複させません。

### ノード能力・表示の再利用

同じ能力を表す既存ノードがある場合は、原則として新規の名称やアイコンを作らずに流用します。たとえば `MAX_HEALTH` を `FLAT` で `10` 増やすノードは、スキルツリー内のどの地域・職業条件で使う場合も、原則として同じ表示名、アイコン、タグを使用します。

- 再利用の正本は [35-skilltree-node-catalog.md](35-skilltree-node-catalog.md) とします。ノードを追加・変更する前に必ず参照します。
- 効果種別、対象ステータスまたは skill ID、補正種別、数値、効果の組合せが同じなら、カタログの表示定義を流用します。プレイヤーへ提示する役割、職業条件、配置位置の違いだけで別名・別アイコン・別タグにはしません。
- 数値、対象、補正種別、スキル ID、または効果の組合せが明確に異なる場合は、新しいカタログ項目を作れます。新規項目には既存項目と混同しない名前・アイコン・タグを定めます。
- バランス上 `pointCost` を変える必要がある場合でも、同じ能力であることを保つため、表示定義はカタログを流用し、変更理由をノード作成時に確認します。
- カタログは表示と能力の一貫性を管理する設計資料です。`nodeId`、職業条件、配置、edge を代替せず、実際のノード定義と構造は filebase JSON を正本とします。
- 正負ともに値は `75.shared.status` の `decimalPlaces` に合わせます。HP・MP自然回復は0.1刻み、整数表示の能力は1刻みです。

### AI を含む作成時の手順

1. 職業マスターで祖先を確認し、象限のテーマと技能の前提を決めます。効果の全組合せをノードカタログで照合し、一致する表示を流用します。
2. 一次職はソードマンと同じスロット・座標・内部接続、二次職は `tier2_template.json` を使います。各職の設計JSONに表示・能力・技能の配置と親スロットを記録します。
3. [領域別の生成手順](../../../99_work/skilltree-astral/README.md)に従い、対象領域の生成スクリプトを実行します。外側の職が親の道標から入口への接続を管理します。
4. `validate_astral.py` で、職業と祖先を合わせた可視系統ごとの間隔・交差・root到達性、共有座標、主要ノードと技能の到達コストを照合します。プリセットに影響する変更では、各レベルの予算とスキル使用許可も照合します。

## スキルツリー（astral）

| 領域 | 配置と役割 |
|---|---|
| 開始リング・PP | 中央聖域（`r < 14.5`）を囲む 0PP 7ノード開始リングと、うねる東西南北のPP幹線（計135個）。全職共通の攻撃・機動・耐久・資源を選ぶ。 |
| 冒険者 | 四象限各30個（`r ≈ 19..35`）とジャスト回避。各象限の2つの道標が一次職の入口。 |
| 一次職ひな形 | ソードマン・ハンター・メイジが四象限別（非対称）各60スロットの座標と接続を共有（`r ≈ 37..55`）。各職の技能5個を追加する。 |
| 二次職ひな形 | 四象限別（非対称）各125スロットを共有（`r ≈ 57..77`）。ソードマンからパラディン・ソードマスター、ハンターからシャープシューター・ファントムアーチャー、メイジからウィザード・アークメイジへ進む。 |

API と旧 Paper 版の既定構造は `astral` です。

### 共通方針

- 職業領域の新規ノード数は、その職業の最大レベルの約4倍を目安とします。
- Path of Exile 2 のパッシブツリーを参考に、小ノード、ビルドの方向を決める主要ノード（`notable`）、長所と短所を併せ持つキーストーン（`keystone`）、次の職業領域への出口となる道標（`gateway`）を置きます。
- 輪やループで経路に選択肢を作ります。職業ノードはすべて1CPとし、主要ノードとキーストーンの価値は到達経路の長さで調整します。

### 中央聖域と開始リング・PP幹線

- 中央の `r < 14.5` にはノード・接続を一切配置しません。
- root のメディテーション（`1047`、0PP）と基本能力値6種（`1048, 1049, 1050, 1052, 1054, 1055`、各0PP）を半径 `r ≈ 16.5` の7角リングに配置し、そこから北（`1049`）・東（`1052`）・南（`1055`）・西（`1048`）へうねる4本の PP 幹線を伸ばします。
- 冒険者の4象限入口 `E` は、開始リング上の対応アンカー（NW=`1054`、NE=`1050`、SE=`1055`、SW=`1047`）へ接続します。PP と職業領域の接続はこの4本に限定します。

### 冒険者領域

`unlockCondition.classId: adventurer` の新規ステータスノードを1象限に30個、計120個配置します。各象限には主要ノード3個、キーストーン1個、道標2個を置きます。

| 方角 | 道 | テーマ | 新規 nodeId | 主要ノード（N1 / W2L / W2H） | キーストーン | 道標（各2個） |
|:--|:--|:--|:--|:--|:--|:--|
| 北西（NW） | 剛剣の道 | 筋力・近接 | `2541`〜`2570` | 剛腕 / 不動の構え / 重撃 | 渾身 | 剛剣の道標 |
| 北東（NE） | 疾風の道 | 器用さ・敏捷性・命中 | `2571`〜`2600` | 鷹の目 / 軽業 / 速射 | 一点集中 | 疾風の道標 |
| 南西（SW） | 星詠みの道 | 知力・魔法 | `2601`〜`2630` | 叡智 / 魔力循環 / 術式強化 | 星詠みの代償 | 星詠みの道標 |
| 南東（SE） | 大樹の道 | 体力・防御・混成 | `2631`〜`2660` | 頑健 / 鉄壁 / 星の加護 | 不屈 | 大樹の道標 |

- 入口 `E` から `A1–B1` と `A2–B2` に分かれ、内周の主要ノード `N1` で合流してループを作ります。
- 背骨は `N1–D1–D2–D3–K` とし、終点 `K` にキーストーンを置きます。
- `B1–C1L` と `B2–C1H` から輪L・Hを伸ばし、`W2L`/`W2H` に主要ノードを置きます（NW・NE・SW は `W0–W1–W2–W3–W4–W0` と `W4–ML/MH–D2`、SE の L 輪は `C1L–W0L–W1L–W2L–W3L–W4L–C1L` と `W3L–ML–D2` で象限ごとに非対称化）。
- 各輪の `W1` から `G1–G2–G3` の小道を伸ばします。`G3L` と `G3H` は道標で、同じ象限の各初級職の入口につながります。

実座標と象限別の非対称トポロジーは [asymmetric_layout.py](../../../99_work/skilltree-astral/asymmetric_layout.py) と [generate_adventurer.py](../../../99_work/skilltree-astral/generate_adventurer.py) で定義し、最終座標を `structures/astral.json` へ保存します。既存のジャスト回避（`1350`）は北東の軽業（`W2L`、`2584`）につなぎます。開始リングからの4入口とジャスト回避を含め、冒険者領域は121ノード・141接続です。

### 数値の基準と到達コスト

冒険者は初期4CP、一次職の開放条件となるクラスLv10で22CP、最大クラスLv30で62CPを獲得します。最大クラスLv30はプレイヤーLv10のステータス標準に対応します。筋力・器用さ・知力は、Lv10標準 +4.69 のCP分に特化倍率を適用します。丸め前は (4.69 × 0.5 × 29/62) に対して (6 × 0.5 × 29/62) で約1.28倍です。象限別の丸め目標は各 +1、実配分は入口と最初の主要ノードに +1 ずつ置き、許容幅の範囲内で各 +2 です。[PPとCPの配分](#ppとcpの配分)・[ステータス指標の配分一覧](../../../00_docs/20_ゲームデザイン設計書/02-ステータス指標.html#player-allocation)

南東は体力 +2 に最大HP・防御と属性耐性を組み合わせる耐久の道です。体力は頑健と道標手前の小ノードに +1 ずつ置きます。共通防御と魔法防御は、外周の主要ノードまたは道標手前へ配分します。四象限の全取得時は、攻撃力・共通防御・魔法防御が各 +5、体力が +4、敏捷性が +5 です。表は小・主要・道標の29個とキーストーン単体の内訳です。各象限のステータス30個には30CPを使います。

| 象限 | 小ノード・主要ノード・道標の合計 | キーストーン単体 |
|:--|:--|:--|
| NW | AGILITY +1、ATTACK +2、DEFENSE +2、ENERGY_REGEN +1、KNOCKBACK_RESISTANCE +1.1、MAGIC_DEFENSE +1、MAX_ENERGY +8、MAX_HEALTH +12、MAX_MANA +9、MELEE_ATTACK +1、MELEE_DEFENSE +1、NORMAL_ATTACK_DAMAGE_INCREASE +1.5、SHIELD_BREAK +0.75、STRENGTH +2、VITALITY +1 | ATTACK_SPEED -2、NORMAL_ATTACK_DAMAGE_INCREASE +0.6、SHIELD_BREAK +0.35 |
| NE | ACCURACY +1.5、AGILITY +2、ATTACK +1、CRITICAL_RATE +0.4、DEFENSE +1、DEXTERITY +2、ENERGY_COST_REDUCTION +0.4、ENERGY_REGEN +1、LUCK +1、MAGIC_DEFENSE +2、MAX_ENERGY +8、MAX_HEALTH +6、MAX_MANA +12、NORMAL_ATTACK_DAMAGE_INCREASE +0.3、RANGED_ATTACK +1、RANGED_DEFENSE +1、RANGED_DEFENSE_PENETRATION_RATE +0.1 | ACCURACY +0.5、CRITICAL_RATE +0.5、MAX_HEALTH -5 |
| SW | AGILITY +1、ATTACK +1、CAST_TIME_REDUCTION +0.3、DEFENSE +1、INTELLIGENCE +2、MAGIC_ATTACK +1、MAGIC_DEFENSE +1、MANA_COST_REDUCTION +0.2、MAX_ENERGY +4、MAX_HEALTH +6、MAX_MANA +31、MP_REGEN +1、SKILL_DAMAGE_INCREASE +1.6、SUPPORT_POWER +1、VITALITY +1 | MAGIC_DEFENSE_PENETRATION_RATE +0.1、MAX_HEALTH -7、SKILL_DAMAGE_INCREASE +0.7 |
| SE | AGILITY +1、ATTACK +1、DAMAGE_REDUCTION_RATE +1、DEFENSE +1、DEXTERITY +2、FIRE_RESISTANCE +1.5、HP_REGEN +0.5、ICE_RESISTANCE +1.5、INTELLIGENCE +2、LIGHTNING_RESISTANCE +1.5、MAGIC_DEFENSE +1、MAX_ENERGY +4、MAX_HEALTH +14、MAX_MANA +9、NONE_RESISTANCE +1、STRENGTH +2、VITALITY +2 | DAMAGE_REDUCTION_RATE +0.5、FINAL_DAMAGE_MULTIPLIER -1.4、MAX_HEALTH +5 |

root からの最短到達コストは、どの象限でも最初の主要ノード（`N1`）が4CP、キーストーンが8CP、各道標が9CPです。Lv10の22CPで異なる2方向の道標を確保し、残り4CPで別方向の最初の主要ノードに届きます。最大の62CPで任意の2方向を全取得できます。

### 受け入れ条件

root と冒険者領域について次を確認します。[全体検証](../../../99_work/skilltree-astral/validate_astral.py)

- 新規120ノードとジャスト回避（計121ノード・141接続）があり、自己接続・重複接続・座標重複がなく、root から0PP開始リング経由で全ノードへ到達できる。
- 可視ノード間の距離が1.7ブロック以上（現行2.0ブロック以上）で、接続同士が交差・重複しない。
- 全ノードおよび全接続が中央聖域（`r < 14.5`）へ侵入せず、PP と職業領域の接続は開始リング4アンカーのみである。
- 各象限で主要ノード（4CP）・キーストーン（8CP）・道標（9CP）への最短到達コストが設計値に一致し、象限ごとの効果合計が出力される。

### ソードマン領域

最大Lv60のソードマン向けに、`unlockCondition.classId: swordsman` のステータスノードを1象限に60個、計240個配置します。各象限の内訳は小ノード51個、主要ノード6個、キーストーン1個、道標2個です。新規ノードの解放には各1CPを使います。

| 方角 | 道 | テーマ | 新規 nodeId | 主要ノード（N1〜N6） | キーストーン | 道標（各2個） | スキル |
|:--|:--|:--|:--|:--|:--|:--|:--|
| 北西（NW） | 烈刃の道 | 会心・筋力 | `2661`〜`2720` | 研ぎ澄ます刃 / 会心の構え / 斬鉄 / 見切り / 必殺の一閃 / 剣士の矜持 | 捨て身の剣 | 烈刃の道標 | エクゼプトスタンプ（`1361`） |
| 北東（NE） | 破盾の道 | シールドブレイク・超星会心・敏捷性 | `2721`〜`2780` | 踏み込み / 盾砕き / 超星の閃き / 疾駆 / 連撃の心得 / 闘気 | 破城の一撃 | 破盾の道標 | フレイムラッシュ（`1204`） |
| 南西（SW） | 守護の道 | シールド・再充填・魔法防御 | `2781`〜`2840` | 盾の心得 / 堅牢の盾 / 再起の盾 / 魔を弾く盾 / 守護者の誓い / 鉄の意志 | 不落の盾 | 守護の道標 | シールドリチャージ（`1202`）、シールドドレイン（`1352`） |
| 南東（SE） | 城壁の道 | 防御・ノックバック耐性・近接防御力・属性耐性 | `2841`〜`2900` | 頑強な体 / 鉄甲 / 仁王立ち / 三界の守り / 前線の盾 / 鋼の肉体 | 城塞化 | 城壁の道標 | バスティオンストライク（`1203`） |

#### 配置と接続

- 各象限で冒険者の `G3L`・`G3H` を一次職の入口 `EL`・`EH` に接続し、うねる主街道（`EL–IL1..IL5–NI–IH5..IH1–EH`）の周囲に5つの非対称クラスター（二重弧・輪・三日月・三叉扇）とキーストーン枝（`KS1–KS2–KY`）、二次職への道標（`GL1–GL2`・`GH1–GH2`）、および象限別の連絡橋を配置します。
- 既存のスキルノードは主要ノード `O4`（`SK1`）・`O10`（`SK2`）からの枝に配置します。チャレンジングロアとタンクシールドアクティベートは、引き続きソードマンの職業定義の `usableSkills` から付与します。
- 一次職3職（ソードマン・ハンター・メイジ）は `slotOrder`・`quadrantCoords`・`quadrantEdges` を完全に共有します。実座標と象限別接続の正本は [swordsman_design.json](../../../99_work/skilltree-astral/swordsman_design.json)（各職共通）です。

#### 数値の基準と到達コスト

[class_stat_remake.yml](../../../00_docs/20_ゲームデザイン設計書/data/class_stat_remake.yml) の初級職の `fitPoints` はクラスLv1がプレイヤーLv3、クラスLv50がプレイヤーLv15です。この対応を延長すると、ソードマンのクラスLv60はプレイヤーLv17前後に相当します。

プレイヤーLv10→17の増分を基に、北西は会心と筋力、北東は破盾、南西はシールド、南東は防御を伸ばします。最大クラスLv60の予算は63CPです。[PPとCPの配分](#ppとcpの配分)

下表に小ノード・主要ノード・道標の59個分と、キーストーン単体の効果を示します。各象限の新規60ノードの全取得には60CPが必要です。枝のスキルノードはそれぞれ1CPで解放します。

| 象限 | 小ノード・主要ノード・道標の合計 | キーストーン単体 |
|:--|:--|:--|
| NW | ACCURACY +2、AGILITY +2、ATTACK +2、CRITICAL_DAMAGE +11、CRITICAL_RATE +7、DEFENSE +1、FIRE_RESISTANCE +1、ICE_RESISTANCE +1、KNOCKBACK_RESISTANCE +2.6、LIGHTNING_RESISTANCE +1、MAGIC_DEFENSE +1、MAX_ENERGY +9、MAX_HEALTH +14、MAX_MANA +25、NORMAL_ATTACK_DAMAGE_INCREASE +1.6、SHIELD_BREAK +1.08、STRENGTH +2、SUPER_CRITICAL_RATE +0.4、VITALITY +1 | CRITICAL_DAMAGE +2.1、CRITICAL_RATE +0.5、DEFENSE -3 |
| NE | ACCURACY +1.3、AGILITY +2、ATTACK +2、DEFENSE +1、ENERGY_REGEN +1、FIRE_RESISTANCE +1、ICE_RESISTANCE +1、KNOCKBACK_RESISTANCE +2.6、LIGHTNING_RESISTANCE +1、MAGIC_DEFENSE +1、MAX_ENERGY +11、MAX_HEALTH +7、MAX_MANA +22、NORMAL_ATTACK_DAMAGE_INCREASE +1、NORMAL_ATTACK_DEGRADATION_DELAY +1、SHIELD_BREAK +6.25、STRENGTH +1、SUPER_CRITICAL_DAMAGE +7.2、SUPER_CRITICAL_RATE +0.8、VITALITY +1 | CRITICAL_RATE -1.9、SHIELD_BREAK +0.25、SUPER_CRITICAL_DAMAGE +3.1 |
| SW | ACCURACY +0.7、ATTACK +2、DEFENSE +1、FIRE_RESISTANCE +2、ICE_RESISTANCE +2、KNOCKBACK_RESISTANCE +4、LIGHTNING_RESISTANCE +2、MAGIC_DEFENSE +2、MAX_ENERGY +13、MAX_HEALTH +14、MAX_MANA +26、MAX_SHIELD +48、MELEE_DEFENSE +2、SHIELD_BREAK +0.86、SHIELD_RECHARGE_REDUCTION +1.5、STRENGTH +1、SUPPORT_POWER +1、VITALITY +1 | MAX_HEALTH -14、MAX_SHIELD +4、SHIELD_RECHARGE_REDUCTION +1.3 |
| SE | ACCURACY +1.3、AGILITY +1、ATTACK +2、CRITICAL_RATE +1.5、DAMAGE_REDUCTION_RATE +2.2、DEFENSE +2、FIRE_RESISTANCE +2.8、HP_REGEN +0.8、ICE_RESISTANCE +2.8、KNOCKBACK_RESISTANCE +5.2、LIGHTNING_RESISTANCE +2.8、MAGIC_DEFENSE +1、MAX_ENERGY +10、MAX_HEALTH +22、MAX_MANA +22、MAX_SHIELD +6、MELEE_DEFENSE +6、NONE_RESISTANCE +2.8、NORMAL_ATTACK_DAMAGE_INCREASE +0.5、SHIELD_BREAK +1.25、STRENGTH +1、VITALITY +2 | AGILITY -1、DAMAGE_REDUCTION_RATE +1.5、MELEE_DEFENSE +1 |

冒険者の各道標を取得済みとし、同じ象限のソードマン領域内で各目標までに追加で消費する最短コストを示します。`NI` は最初の主要ノード、`KY` はキーストーン、`GL2` と `GH2` は次の職業への道標です。単位はCPです。

| 象限 | 起点 | NI | KY | GL2 | GH2 | SK1 | SK2 |
|:--|:--|--:|--:|--:|--:|--:|--:|
| NW | G3L | 7 | 12 | 7 | 19 | 8 | — |
| NW | G3H | 7 | 8 | 17 | 9 | 18 | — |
| NE | G3L | 7 | 9 | 9 | 19 | 8 | — |
| NE | G3H | 7 | 11 | 19 | 9 | 18 | — |
| SW | G3L | 7 | 9 | 8 | 19 | 7 | 18 |
| SW | G3H | 7 | 11 | 18 | 9 | 17 | 8 |
| SE | G3L | 7 | 11 | 8 | 18 | 7 | — |
| SE | G3H | 7 | 9 | 17 | 8 | 16 | — |

#### 受け入れ条件

- ステータスノード240個と既存スキル5個を配置し、冒険者道標からの入口を含む273接続を持つ。
- 各系統の可視ノード間隔は1.7ブロック以上。可視接続の交差・重複、自己接続、到達不能ノードがなく、中央聖域（`r < 14.5`）へ侵入しない。
- 象限別の効果合計と冒険者道標から全主要・キーストーン・道標・技能への到達コストを照合する。[全体検証](../../../99_work/skilltree-astral/validate_astral.py)

### PP領域

全職共通の135個を、中央聖域（`r < 14.5`）を囲む 0PP 7ノード開始リングと、そこから伸びるうねる4本の非対称 PP 幹線に配置します。各方向に選択16個・固定14個・強2個を置き、強ノードにはほかの方向を主に伸ばすビルドが取りに来る効果を配置します。開始リング上の無料ノード6個は `1049 パワー`（北幹線起点）・`1050 テクニック`（冒険者NE起点）・`1052 アジリティ`（東幹線起点）・`1055 タフネス`（南幹線・冒険者SE起点）・`1048 マインド`（西幹線起点）・`1054 ラック`（冒険者NW起点）で、基本能力値を1ずつ上げます。

| 方向 | 幹線起点（開始リング0PP） | 小円の経路A / 経路B | 主要 | 外周の導入 / 菱形（分岐・左右・合流） / 出口 | 尾部18個（滴ループ＋小枝） |
|---|---|---|---|---|---|
| 北 | 1049 パワー | 1056→1057→1058 / 1059→1074→1075 | 1084 | 1495→1496 / 1497→（1498・1500）→1499 / 1501 | 2468〜2485 |
| 東 | 1052 アジリティ | 1060→1061→1062 / 1063→1072→1073 | 1081 | 1502→1503 / 1504→（1511・1513）→1512 / 1514 | 2486〜2503 |
| 南 | 1055 タフネス | 1064→1065→1066 / 1067→1076→1077 | 1082 | 1515→1516 / 1517→（1518・1520）→1519 / 1521 | 2504〜2521 |
| 西 | 1048 マインド | 1068→1069→1070 / 1071→1078→1079 | 1083 | 1488→1489 / 1490→（1491・1493）→1492 / 1494 | 2522〜2539 |

| 方向 | 選択X（先頭 / 第2候補） | 選択Y（先頭 / 第2候補） | 固定効果の循環順 |
|---|---|---|---|
| 北 | 筋力 / 体力 | 筋力 / 敏捷性 | アタック → ノーマルダメージ → スキルダメージ → エイム |
| 東 | 器用さ / 敏捷性 | 器用さ / 筋力 | エナジーII → エナジーリジェネ → エナジーセーブ → クールダウン |
| 南 | 体力 / 知力 | 体力 / 幸運 | ライフII → ガード → 魔法ガード → ノックバックガード |
| 西 | 知力 / 器用さ | 知力 / 幸運 | マナII → マナリジェネ → マナセーブ → クイックキャスト |

| 方向 | 主要（2PP、rootから5PP） | 出口（1PP、rootから11PP） |
|---|---|---|
| 北 | 狙撃の心得（射撃） | 頑丈の心得（耐久） |
| 東 | 詠唱の心得（魔法） | 闘志の心得（近接） |
| 南 | 前衛の心得（近接） | 魔力の心得（魔法） |
| 西 | 守護の心得（耐久） | 集中の心得（射撃） |

#### 配置と接続

小円の経路Aは選択X・固定・選択Y、経路Bは選択Y・固定・選択Xの順に置き、主要ノードで合流します。外周の導入は選択X・固定、既存の菱形は分岐点・合流点を選択Yとし左右に同じ固定効果を置きます。出口の先18ノードはうねるPP幹線上に非対称の滴ループ（6ノード）と外周小枝分岐（北・東・西で2ノード）を組み、末端は半径約 `76.8` ブロックの円盤外縁内に収まります。

#### 数値の基準と到達コスト

選択64個、固定56個、出口4個は各1PPです。主要4個は各2PP、開始リングの無料ノード6個とrootは0PPです。各方向の全取得は33PP、全体は132PPです。各方向の主要・出口までの最短は5PP・11PP、末端までの最短は北・東・西が25PP、南が27PPです。

解放時に選んだ基本能力値にだけ `FLAT +1` を適用します。選択値は解放行に保存し、未保存の既存行と進行プリセットには先頭候補を適用します。能力値を選び直す場合は、そのノードを解除してから再解放します。

| PPから得られる加算の上限 | 筋力 | 器用さ | 知力 | 体力 | 敏捷性 | 幸運 |
|---|---|---|---|---|---|---|
| その能力値を優先して選択 | +25 | +25 | +25 | +25 | +17 | +17 |

各列は対象の能力値を選べる全ノードで選んだ場合の個別上限です。

#### 受け入れ条件

- rootを含む135個のID・座標・接続を維持し、開始リング（0PP 7ノード）と中央聖域（`r < 14.5` 空洞）を保つ。職業・プレイヤーレベル条件は付与しない。
- 各方向の選択16・固定14・強2と無料列、132PPの総額、主要（5PP）・出口（11PP）・末端（25〜27PP）への最短コスト、基本能力値の個別上限を照合する。
- すべての可視系統で間隔・交差の検査を通る。[全体検証](../../../99_work/skilltree-astral/validate_astral.py)

### ハンター領域

各象限に小ノード51個・主要6個・キーストーン1個・道標2個を配置し、既存技能5個を外周に接続します。解放条件は `classId: hunter`、各ノードは1CPです。

| 象限 | 道 | テーマ | 新規ID | 主要ノード N1〜N6 | キーストーン | 道標（2個） | SK1 / SK2 |
|---|---|---|---|---|---|---|---|
| NW | 穿甲の道 | シールド破壊 | 2901〜2960 | 盾縫い / 継ぎ目狙い / 返しの矢尻 / 弦の張力 / 甲割りの矢 / 残心の構え | 重鏃の代償 | 穿甲の道標 | クラッシュアロー（1282） |
| NE | 鷹羽の道 | 間接攻撃・器用さ・命中・会心 | 2961〜3020 | 鷹羽の照準 / 弦音の呼吸 / 矢羽研ぎ / 静止射撃 / 急所射ち / 追い矢 | 狙い澄ます静寂 | 鷹羽の道標 | ビルドアップ（1353） |
| SW | 深息の道 | ENG効率・支援射撃 | 3021〜3080 | 息を整える / 矢筒の備え / 余息の手当 / 静かな脈動 / 長弓の呼吸 / 旅人の水筒 | 深呼の誓い | 深息の道標 | ヒールアロー（1284） |
| SE | 風避の道 | 機動・敏捷性・回避 | 3081〜3140 | 軽足の構え / 踵返し / 横風の歩法 / 伏せ身 / 跳び退き / 着地の呼吸 | 身軽な狩装 | 風避の道標 | スペルステップ（1283） / ジャスト回避（1355） |

#### 配置と接続

ソードマン領域の象限別座標・接続ひな形を共用します。冒険者道標 G3L・G3H から EL・EH に入り、うねる主街道と非対称クラスター群を通ります。SK1 は O4、SK2 は O10 からの枝です。冒険者の北東の器用さから鷹羽へ進み、北西は衝撃を盾に集中する穿甲へ分岐します。南西の深息は支援射撃の継戦、南東の風避は回避による防御を担います。スペルステップとジャスト回避はともに被弾を避ける技能なので、南東の別々の枝に置きます。 [設計データ](../../../99_work/skilltree-astral/hunter_design.json)

#### 数値の基準と到達コスト

プレイヤーLv10→17の増分に基づくCP配分です。北東の器用さは +3 です。南東のノックバック耐性は目標 +0.5 に対し、最小値の +1 を「着地の呼吸」に配分しています（最小値より細かい目標は最小値の半分まで許容）。シールド破壊は北西の合計 +1.80 で、ソードマン全体 +9.69 の18.6%です。表は各象限のステータス60個を取得した場合です。[PPとCPの配分](#ppとcpの配分)

| 象限 | 小ノード・主要ノード・道標の合計 | キーストーン単体 |
|---|---|---|
| NW | ACCURACY +1.7、AGILITY +1、DEFENSE +1、DEXTERITY +1、KNOCKBACK_RESISTANCE +2.3、MAGIC_DEFENSE +1、MAX_ENERGY +16、MAX_HEALTH +15、MAX_MANA +22、NORMAL_ATTACK_DAMAGE_INCREASE +2.1、RANGED_ATTACK +7、RANGED_DEFENSE_PENETRATION_RATE +3.2、SHIELD_BREAK +1.5、VITALITY +1 | MOVEMENT_SPEED -2、RANGED_DEFENSE_PENETRATION_RATE +0.4、SHIELD_BREAK +0.3 |
| NE | ACCURACY +5.1、AGILITY +1、CRITICAL_DAMAGE +11、CRITICAL_RATE +5.5、DEFENSE +2、DEXTERITY +3、MAGIC_DEFENSE +2、MAX_ENERGY +13、MAX_HEALTH +15、MAX_MANA +27、NORMAL_ATTACK_DAMAGE_INCREASE +1.8、RANGED_ATTACK +8、VITALITY +2 | CRITICAL_DAMAGE +2、CRITICAL_RATE +0.5、MOVEMENT_SPEED -3 |
| SW | ACCURACY +2.3、AGILITY +2、ATTACK +2、DEFENSE +3、DEXTERITY +2、ENERGY_COST_REDUCTION +3.7、ENERGY_REGEN +1、MAGIC_DEFENSE +3、MANA_COST_REDUCTION +0.8、MAX_ENERGY +17、MAX_HEALTH +22、MAX_MANA +25、NORMAL_ATTACK_DAMAGE_INCREASE +0.5、RANGED_ATTACK +2、SKILL_DAMAGE_INCREASE +1.8、SUPPORT_POWER +1、VITALITY +2 | CRITICAL_RATE -0.9、ENERGY_COST_REDUCTION +0.2、ENERGY_REGEN +1 |
| SE | ACCURACY +3.5、AGILITY +3、DEFENSE +2、ENERGY_COST_REDUCTION +1.2、EVASION +3.5、KNOCKBACK_RESISTANCE +1、MAGIC_DEFENSE +3、MAX_ENERGY +14、MAX_HEALTH +15、MAX_MANA +27、MOVEMENT_SPEED +10、NORMAL_ATTACK_DAMAGE_INCREASE +1.5、VITALITY +1 | EVASION +0.2、MAX_HEALTH -7、MOVEMENT_SPEED +1 |

同じ象限の冒険者道標を取得済みとした追加CPはソードマン領域と同一のひな形のため、[ソードマン領域の到達コスト表](#数値の基準と到達コスト-1) を共用します（`SK2` はハンターでは南東に適用）。

#### 受け入れ条件

- 専用ステータス240個・既存技能5個を配置し、兄弟職と同じスロットの座標が完全に一致する。
- 親道標からの入口を含む273接続がひな形と一致する。
- 可視ノード間の距離が1.7ブロック以上で、可視接続の交差・重複がない。効果合計、スキーマ・タグ・ステータスの整合を全体検証で確認する。

### メイジ領域

各象限に小ノード51個・主要6個・キーストーン1個・道標2個を配置し、既存技能5個を外周に接続します。解放条件は `classId: mage`、各ノードは1CPです。

| 象限 | 道 | テーマ | 新規ID | 主要ノード N1〜N6 | キーストーン | 道標（2個） | SK1 / SK2 |
|---|---|---|---|---|---|---|---|
| NW | 残火の道 | 炎・攻撃 | 3141〜3200 | 火種拾い / 赤熱の文様 / 燃えさしの杖 / 焔の綴り / 余燼の輪 / 炭火の瞑想 | 焼命の炉 | 残火の道標 | ファイアーボール（1354） |
| NE | 走雷の道 | 雷・速詠 | 3201〜3260 | 導雷の印 / 銅線の術式 / 閃光の杖 / 瞬刻の詠唱 / 雷光の輪 / 帯電の瞑想 | 奔雷の契り | 走雷の道標 | スパーキング（1348） |
| SW | 星筆の道 | 魔導・知力・詠唱 | 3261〜3320 | 星図の読解 / 余白の術式 / 二重筆記 / 流れる魔墨 / 術式の推敲 / 静夜の書見 | 身を削る魔筆 | 星筆の道標 | アーケインフロー（1347） |
| SE | 霜壁の道 | 氷・防御 | 3321〜3380 | 霜花の印 / 氷晶の文様 / 薄明の氷杖 / 氷衣の詠唱 / 凍土の輪 / 雪間の瞑想 | 銀氷の繭 | 霜壁の道標 | フロストボール（1351） / フロストブリザード（1349） |

#### 配置と接続

ソードマン領域の象限別座標・接続ひな形を共用します。冒険者道標 G3L・G3H から EL・EH に入り、うねる主街道と非対称クラスター群を通ります。SK1 は O4、SK2 は O10 からの枝です。北西に攻撃寄りの炎、北東に速詠の雷、南西に知力を使う魔導、南東に身を守る氷を置きます。フロストボールとフロストブリザードはどちらも氷属性なので、南東で着弾地点を砕く氷球と前進する氷の竜巻を独立して選べます。 [設計データ](../../../99_work/skilltree-astral/mage_design.json)

#### 数値の基準と到達コスト

プレイヤーLv10→17の増分に基づくCP配分です。南西の知力は +3、最大MPは +28 です。MP再生は目標 +0.8 に対し、最小値の +1 を「身を削る魔筆」に配分しています（最小値より細かい目標は最小値の半分まで許容）。北西は炎、北東は雷、南東は氷のダメージ・貫通を担当します。表は各象限のステータス60個を取得した場合です。[PPとCPの配分](#ppとcpの配分)

| 象限 | 小ノード・主要ノード・道標の合計 | キーストーン単体 |
|---|---|---|
| NW | ACCURACY +0.8、AGILITY +2、ATTACK +1、CAST_TIME_REDUCTION +1.2、DEFENSE +1、FIRE_DAMAGE_INCREASE +2.6、FIRE_PENETRATION +1.3、FIRE_RESISTANCE +1.9、INTELLIGENCE +2、MAGIC_ATTACK +6、MAGIC_DEFENSE +2、MANA_COST_REDUCTION +0.8、MAX_ENERGY +9、MAX_HEALTH +15、MAX_MANA +25、VITALITY +2 | FIRE_DAMAGE_INCREASE +0.2、FIRE_PENETRATION +0.1、MAX_HEALTH -7 |
| NE | ACCURACY +0.8、AGILITY +1、ATTACK +1、CAST_TIME_REDUCTION +1.3、DEFENSE +2、INTELLIGENCE +2、LIGHTNING_DAMAGE_INCREASE +2.6、LIGHTNING_PENETRATION +1.3、LIGHTNING_RESISTANCE +1.9、MAGIC_ATTACK +6、MAGIC_DEFENSE +2、MANA_COST_REDUCTION +0.8、MAX_ENERGY +9、MAX_HEALTH +15、MAX_MANA +25、VITALITY +2 | LIGHTNING_DAMAGE_INCREASE +0.2、LIGHTNING_PENETRATION +0.1、MAX_HEALTH -7 |
| SW | ACCURACY +1.1、AGILITY +2、ATTACK +2、CAST_TIME_REDUCTION +2.7、CRITICAL_RATE +0.5、DEFENSE +2、INTELLIGENCE +3、MAGIC_ATTACK +8、MAGIC_DEFENSE +4、MANA_COST_REDUCTION +1.1、MAX_ENERGY +10、MAX_HEALTH +15、MAX_MANA +28、SKILL_DAMAGE_INCREASE +2.1、VITALITY +2 | MAGIC_ATTACK +1、MAX_HEALTH -7、MP_REGEN +1 |
| SE | ACCURACY +0.8、AGILITY +2、ATTACK +1、CAST_TIME_REDUCTION +1、DEFENSE +1、ICE_DAMAGE_INCREASE +2.6、ICE_PENETRATION +1.3、ICE_RESISTANCE +1.9、INTELLIGENCE +2、MAGIC_ATTACK +6、MAGIC_DEFENSE +3、MANA_COST_REDUCTION +0.8、MAX_ENERGY +9、MAX_HEALTH +15、MAX_MANA +25、VITALITY +2 | ICE_DAMAGE_INCREASE +0.2、ICE_PENETRATION +0.1、MOVEMENT_SPEED -2 |

同じ象限の冒険者道標を取得済みとした追加CPはソードマン領域と同一のひな形のため、[ソードマン領域の到達コスト表](#数値の基準と到達コスト-1) を共用します（`SK2` はメイジでは南東に適用）。

#### 受け入れ条件

- 専用ステータス240個・既存技能5個を配置し、兄弟職と同じスロットの座標が完全に一致する。
- 親道標からの入口を含む273接続がひな形と一致する。
- 可視ノード間の距離が1.7ブロック以上で、可視接続の交差・重複がない。効果合計、スキーマ・タグ・ステータスの整合を全体検証で確認する。

### 二次職の配置ひな形

最大職業Lv125の約4倍にあたる500ステータスノードを、4象限に125個ずつ配置します。1象限は小111、主要10、キーストーン2、三次職への道標2です。全6職が同じスロット順と象限別の実座標・接続を共有します。既存技能の枝は各職の設計で指定します。[採番順・座標・接続の正本](../../../99_work/skilltree-astral/tier2_template.json)

#### 配置と接続

| 部分 | スロットと役割 |
|---|---|
| 入口・主街道 | 一次職の GL2 → EL、GH2 → EH。うねる主街道 `I0〜I24` を両側からたどる。`I5`・`I19` が入口側の主要ノード。 |
| 非対称クラスター群 | 外縁側（`W1〜W4`・`O_M`・独立角塊 `O_L` / `O_R`）と主街道の内側ポケット（`V1`・`V2`・`W5`）に、二重三日月・密集大輪・滴・三叉扇を象限ごとに異なる構成で配置し、部分連絡路でつなぐ。 |
| キーストーン | `K1`・`K2` は中深部クラスターから2辺で伸びる終端（到達18〜23CP）。 |
| 三次職への出口 | 独立角塊の先端（`O5` → `GL1` → `GL`、`O28` → `GH1` → `GH`）から円盤外縁（半径約 `76.7`）へ伸びる終端。 |

各象限の座標は `tier2_template.json` の `quadrants.<NW|NE|SW|SE>` に実座標（Y=0）で保存します。全領域の外周は半径 `77.0` 以内の円盤形に収まり、全系統で最小距離 `2.0` ブロック・交差 `0` です。

#### 親道標からの追加CP

一次職の道標をひとつ取得した状態で、二次職の同じ象限だけを通る最短コストです。象限ごとに非対称な連絡路を持つため、下表に全4象限の最短CP範囲を示します（詳細は `validate_astral.py` 出力を参照）。

| 起点 | I5 / I19 | 主要ノード最短 | K1 / K2 | GL / GH |
|---|---|---|---|---|
| GL2 | 7 / 21 | 7 | 18〜19 / 18〜22 | 17〜19 / 30〜33 |
| GH2 | 21 / 7 | 7 | 21〜23 / 18〜22 | 29〜31 / 16〜20 |

#### 配分の共通基準

二次職の `fitPoints.second` は職業Lv1がプレイヤーLv15、職業Lv80がプレイヤーLv40です。下表は配分一覧のLv17→50の区間増分です。主能力は剣士系が筋力、弓系が器用さ、魔法系が知力で、他の2能力は0です。選んだ1能力の区間標準 +16.67 に対応するCP分は約 +8.07、特化上限は 21.67 × 0.5 × 124/128 ≒ 10.50（整数で +10 まで）です。[PPとCPの配分](#ppとcpの配分)・[職業レベル対応](../../../00_docs/20_ゲームデザイン設計書/data/class_stat_remake.yml)・[ステータス指標の配分一覧](../../../00_docs/20_ゲームデザイン設計書/02-ステータス指標.html#player-allocation)

| 能力 | Lv17 | Lv50 | 区間増分 |
|---|---:|---:|---:|
| 筋力・器用さ・知力のうち選んだ1能力 | 8.33 | 25.00 | 16.67 |
| 体力 / 敏捷性 | 3.33 / 7.06 | 11.00 / 21.18 | 7.67 / 14.12 |
| 最大HP / MP / ENG | 38.89 / 57.14 / 25.00 | 98.33 / 235.72 / 87.50 | 59.44 / 178.58 / 62.50 |
| 共通攻撃 / 共通防御 / 魔法防御 | 4.88 / 3.33 / 3.00 | 7.46 / 7.35 / 9.00 | 2.58 / 4.02 / 6.00 |

種別攻撃力は剣士系が近接、弓系が間接、魔法系が魔法を使います。短縮は技能が使うクールダウン・詠唱、消費軽減は技能が実際に消費するMP・ENGから選びます。複合消費の幻影射撃には両資源、属性矢にはMP、速射にはENGの効率を配分します。

攻撃速度・移動速度の指標には敏捷性からの派生が含まれます。各象限125個の直接加算上限は攻撃速度 20 × 124/128 = 19.375、移動速度 15 × 124/128 = 14.53125 で、整数の実配分ではそれぞれ +19、+14 までです。

特化分は該当する指標の特化曲線の差を使います。以下の職別集計では小・主要・道標123個の和と、任意取得のキーストーン2個を個別に示します。象限の全取得はステータス125CPに、選んだ技能の各1CPを加えます。

### パラディン領域

専用ステータス500個と既存技能17個を配置します。解放条件は `classId: paladin`、すべて1CPです。入口はソードマンの同じ象限の道標です。[職業設計](../../../99_work/skilltree-astral/paladin_design.json)

| 象限 | 道 | テーマ | 新規ID | 主要（内周2・輪5・外周3の順） | K1 / K2 | GL / GH |
|---|---|---|---|---|---|---|
| NW | 聖撃の道 | 聖柱・剣撃・近接貫通 | 3381〜3505 | 白刃の聖印 / 光槍の穂先 / 鐘楼の剣士 / 暁を告げる刃 / 審理の眼 / 白炎の刀身 / 断罪の切先 / 掲げた銀剣 / 光冠の騎手 / 最後の聖詠 | 殉光の宣誓 / 血墨の判決 | 暁鐘の門 / 銀剣の門 |
| NE | 盾撃の道 | 盾攻撃・破盾・踏み込み | 3506〜3630 | 打盾の踏切 / 楔打ちの盾 / 盾縁の鋲 / 崩陣の肩当て / 突貫の足鎧 / 鐘打ちの手甲 / 踏破の拍子 / 密列の盾面 / 割石の構え / 押し返す腕力 | 破門槌の誓い / 盾騎の猛進 | 盾鋲の門 / 先鋒の門 |
| SW | 聖護の道 | 聖盾・支援・回復 | 3631〜3755 | 加護の詠句 / 聖堂の結界 / 泉守の燭台 / 光盾の継ぎ目 / 聖歌の息継ぎ / 祈りの掌 / 祭壇の水脈 / 祝詞の余韻 / 薄明の聖障 / 施療の銀杯 | 誓願の大祭壇 / 命を編む結界 | 白鐘の門 / 聖盾の門 |
| SE | 守護の道 | 防御・身代わり・立て直し | 3756〜3880 | 前衛の庇護 / 鎖帷子の支柱 / 見張り塔の灯 / 戦列の礎 / 身代わりの腕章 / 返り血の手当 / 救援の合図 / 壁際の歩哨 / 城門のかんぬき / 守将の肩甲 | 身を挺す誓約 / 不動の救護陣 | 番兵の門 / 守将の門 |

#### 配置と接続

Holyの攻撃を北西、盾・支援・回復を南西に分けます。Guardianの盾攻撃・敵の位置制御は北東、身代わり・防御・回復は南東へ進みます。17技能はすべて独立した枝です。

| 象限 | 技能（既存ID） | 種別 | 親 | GL2から | GH2から | 配置理由 |
|---|---|---|---|---:|---:|---|
| NW | ホーリースマイト（1523） | 能動 | `I1` | 4CP | 26CP | 入口で聖柱の斬撃を覚え、スキル威力を生かす。 |
| NW | ホーリースマッシュ（1525） | 能動 | `I5` | 8CP | 22CP | 斬撃の威力を伸ばす白刃の聖印から取る。 |
| NW | ディバインチェイサー（1526） | 受動 | `W3_3` | 21CP | 19CP | 会心を磨く審理の眼から聖技に反応する追撃へ進む。 |
| NW | ブレストランス（2433） | 能動 | `I19` | 22CP | 8CP | 槍をモチーフにした光槍の穂先から聖域で使う攻撃へ進む。 |
| NE | シールドバッシュ（1530） | 能動 | `I1` | 4CP | 26CP | 入口で盾面を使う能動攻撃を得る。 |
| NE | シールドインパクト（1531） | 能動 | `I19` | 22CP | 8CP | 敵の守りを崩す盾撃を、破盾を伸ばす楔打ちの盾から取る。 |
| NE | ガードコンバート（1529） | 受動 | `I9` | 12CP | 18CP | 近接攻撃を受け止めてガードへ変換する。 |
| NE | ガーディアンチェイン（1534） | 能動 | `I23` | 26CP | 4CP | 敵を引き寄せ、盾を当てる位置を保つ。 |
| SW | ホーリーフィールド（1524） | 能動 | `I1` | 4CP | 26CP | 支援力の枝から味方の破盾力を支える陣を取る。 |
| SW | パラディンシールド（1527） | 能動 | `I19` | 22CP | 8CP | 聖堂の結界で強めた盾を仲間と共有する。 |
| SW | ホーリーコントロール（1528） | 能動 | `W3_3` | 21CP | 19CP | 支援力を伸ばして聖柱で味方を支援する。 |
| SW | ホーリーリプリーヴ（2434） | 能動 | `I23` | 26CP | 4CP | 盾の加護を回復へ変える。 |
| SE | ディフェンスコンバージョン（1522） | 受動 | `I9` | 12CP | 18CP | 防御の枝から攻撃力を防御へ転換する。 |
| SE | フォートレス（1532） | 能動 | `I1` | 4CP | 26CP | 入口で敵を引き付け、押し込まれずに踏み留まる。 |
| SE | ガーディアンプロテクト（1533） | 能動 | `I5` | 8CP | 22CP | 前衛の庇護から仲間の被害を肩代わりする。 |
| SE | ガーディアンブルワーク（2435） | 能動 | `I23` | 26CP | 4CP | 被害軽減の枝で強打を受け止める。 |
| SE | ガーディアンリニューアル（2436） | 能動 | `I19` | 22CP | 8CP | 守りを固めた後、受け止めた力を回復へ変える。 |

#### 数値の基準と到達コスト

北西は技能威力 +7.6、北東は破盾 +14.73、南西は支援力 +22、南東は被ダメージ軽減 +3.9 です。いずれもキーストーン2個を含む象限合計です。[PPとCPの配分](#ppとcpの配分)

| 象限 | 小・主要・道標123個の合計 | K1単体 | K2単体 |
|---|---|---|---|
| NW | ACCURACY +2.7、AGILITY +7、ATTACK +3、CRITICAL_DAMAGE +7.8、CRITICAL_RATE +5.9、DEFENSE +3、ENERGY_REGEN +2、HP_REGEN +1.7、MAGIC_DEFENSE +5、MAX_ENERGY +52、MAX_HEALTH +42、MAX_MANA +160、MELEE_ATTACK +2、MELEE_DEFENSE_PENETRATION_RATE +2.3、MP_REGEN +5.3、SKILL_DAMAGE_INCREASE +6.3、STRENGTH +10、VITALITY +4 | DEFENSE -2、MELEE_DEFENSE_PENETRATION_RATE +0.2、SKILL_DAMAGE_INCREASE +1.3 | CRITICAL_DAMAGE +2.9、CRITICAL_RATE +2.8、MAX_HEALTH -8 |
| NE | ACCURACY +2、AGILITY +7、ATTACK +3、DEFENSE +3、ENERGY_REGEN +3、HP_REGEN +1.7、KNOCKBACK_RESISTANCE +6.6、MAGIC_DEFENSE +5、MAX_ENERGY +55、MAX_HEALTH +42、MAX_MANA +154、MELEE_ATTACK +2、MELEE_DEFENSE +4、MP_REGEN +4.5、NORMAL_ATTACK_DAMAGE_INCREASE +2.5、SHIELD_BREAK +12.32、STRENGTH +9、VITALITY +4 | KNOCKBACK_RESISTANCE +1.6、MAX_SHIELD -8、SHIELD_BREAK +1.67 | DEFENSE -2、NORMAL_ATTACK_DAMAGE_INCREASE +1.3、SHIELD_BREAK +0.74 |
| SW | ACCURACY +1.3、AGILITY +7、ATTACK +3、BUFF_DURATION_INCREASE +0.4、DEFENSE +3、ENERGY_REGEN +3、HEALING_INCREASE +6、HP_REGEN +1.7、MAGIC_DEFENSE +5、MAX_ENERGY +49、MAX_HEALTH +42、MAX_MANA +160、MAX_SHIELD +50、MP_REGEN +5.3、SHIELD_RECHARGE_REDUCTION +1.9、STRENGTH +8、SUPPORT_POWER +19、VITALITY +4 | ATTACK -2、MAX_SHIELD +5、SUPPORT_POWER +3 | HEALING_INCREASE +1.8、MAX_HEALTH -9、MAX_SHIELD +3 |
| SE | ACCURACY +2、AGILITY +7、ATTACK +3、BUFF_DURATION_INCREASE +0.4、DAMAGE_REDUCTION_RATE +2.9、DEFENSE +4、ENERGY_REGEN +2、HEALING_INCREASE +5.5、HP_REGEN +2.1、KNOCKBACK_RESISTANCE +8.9、MAGIC_DEFENSE +5、MAX_ENERGY +55、MAX_HEALTH +60、MAX_MANA +153、MELEE_DEFENSE +4、MP_REGEN +5.3、STRENGTH +8、SUPPORT_POWER +3、VITALITY +4 | DAMAGE_REDUCTION_RATE +1、KNOCKBACK_RESISTANCE +1、SKILL_DAMAGE_INCREASE -1.4 | AGILITY -1、HEALING_INCREASE +1.8、MAX_HEALTH +6 |

両入口から最初の主要まで7CP。K1・K2 および GL・GH の象限別最短コストは共通ひな形（[親道標からの追加CP](#親道標からの追加cp)）に従い、各技能は上の配置表に示します。

#### 受け入れ条件

- 500ステータス・17技能・親道標からの8接続を含む578接続が一致し、共通スロットの座標が全二次職で一致する。
- 各象限で親道標から能動技能の少なくとも1つが4CP以内、全技能がどちらの道標からも30CP以内で、職業設計の技能間前提を満たす。
- 可視系統の全ノードがrootから到達可能で、最小間隔1.7以上、接続交差・通路横断がない。効果合計、表示精度、タグ・ステータス参照を照合する。[全体検証](../../../99_work/skilltree-astral/validate_astral.py)

### ソードマスター領域

専用ステータス500個と既存技能17個を配置します。解放条件は `classId: swordmaster`、すべて1CPです。入口はソードマンの同じ象限の道標です。[職業設計](../../../99_work/skilltree-astral/swordmaster_design.json)

| 象限 | 道 | テーマ | 新規ID | 主要（内周2・輪5・外周3の順） | K1 / K2 | GL / GH |
|---|---|---|---|---|---|---|
| NW | 剣聖の道 | 単発威力・会心・近接貫通 | 3881〜4005 | 急所を読む目 / 鎧通しの切先 / 霞を断つ刃 / 抜刀の間合い / 峰返しの極意 / 半身の狙い / 澄んだ剣気 / 砥石の教え / 白鞘の残心 / 一打の重心 | 鎧裂きの一刀 / 薄刃の境地 | 白鞘の門 / 剣匠の門 |
| NE | 剣舞の道 | 攻撃速度・ENG効率・連撃 | 4006〜4130 | 抜き足の拍子 / 流転の足取り / 連刃の呼吸 / 回旋の軸 / 追撃の刻み / 飛燕の踵 / 双刃の節回し / 息合わせの型 / 燕返しの歩幅 / 舞納めの余力 | 刃踊りの熱狂 / 絶えぬ太刀風 | 旋刃の門 / 風切の門 |
| SW | 属性剣の道 | 雷・氷・炎の剣技 | 4131〜4255 | 雷紋の鍔 / 氷輪の鍔 / 火打ちの鍔 / 霜晶の刃文 / 稲妻の刃文 / 焔の刃文 / 帯電の白鞘 / 凍てつく柄巻 / 紅玉の目釘 / 三彩の研磨台 | 焼き入れの代償 / 砕氷の焼き戻し | 雷華の門 / 霜焔の門 |
| SE | 見切りの道 | 受け流し・回避・回復 | 4256〜4380 | 反撃の読み / 鏡面の構え / 息を潜める身法 / 水面の間合い / 逸らしの小手 / 止水の呼吸 / 剣先の予兆 / 受け太刀の肘 / 継ぎ足の間 / 傷を閉じる息 | 空蝉の受け流し / 鞘中の静心 | 鏡湖の門 / 燕影の門 |

#### 配置と接続

剣聖の一撃は北西、剣舞の継戦は北東へ進みます。属性剣は一次職の魔法系統と同じ南西、見切り・受け流しは防御を引き継ぐ南東です。疾風抜刀からヴォルテックスエッジへの直接接続を維持し、ほかの技能は各ステータスから枝分かれします。

| 象限 | 技能（既存ID） | 種別 | 親 | GL2から | GH2から | 配置理由 |
|---|---|---|---|---:|---:|---|
| NW | 星砕き（2406） | 能動 | `I1` | 4CP | 26CP | 入口の会心から星の追撃につなぐ。 |
| NW | 月影双斬（2407） | 能動 | `I5` | 8CP | 22CP | 急所を読む目から会心をつなぐ二連斬りへ進む。 |
| NW | 断命剣（2408） | 能動 | `I19` | 22CP | 8CP | 防御を貫く切先から弱った相手へのとどめを覚える。 |
| NW | オーバードライブ（2417） | 能動 | `I23` | 26CP | 4CP | 会心の一撃を強めるため短時間の攻勢に賭ける。 |
| NE | 疾風抜刀（2403） | 能動 | `I1` | 4CP | 26CP | 入口で素早く斬り抜ける抜刀術を覚える。 |
| NE | ヴォルテックスエッジ（2415） | 能動 | `2403` | 5CP | 27CP | 疾風抜刀を取得してから、同じ剣閃で敵を引き寄せる。 |
| NE | 旋風剣舞（2405） | 能動 | `I19` | 22CP | 8CP | 流転の足取りから回転斬りへ進む。 |
| NE | リヴェンジアクセル（2418） | 能動 | `I23` | 26CP | 4CP | 反撃の勢いを次の踏み込みへつなぐ。 |
| SW | 雷鳴一文字（2411） | 能動 | `I1` | 4CP | 26CP | 雷の枝で一直線に走る雷刃を取る。 |
| SW | 氷華円舞（2412） | 能動 | `I19` | 22CP | 8CP | 氷輪の鍔から敵を遅らせる氷の剣技へ進む。 |
| SW | 焔花咲き（2413） | 能動 | `I9` | 12CP | 18CP | 炎の枝で焔を残す継続攻撃を取る。 |
| SW | 三煌終刃（2414） | 能動 | `O21` | 28CP | 14CP | 三色の剣技を三彩の研磨台の先でまとめる。 |
| SW | 紅蓮疾駆（2404） | 能動 | `I23` | 26CP | 4CP | 炎をまとう突進を、入口に近い火の枝へ置く。 |
| SE | 静寂一閃（2402） | 受動 | `I9` | 12CP | 18CP | 攻撃を見切って受け流す構えを育てる。 |
| SE | 返し刃（2409） | 能動 | `I1` | 4CP | 26CP | 近接攻撃を受けて返す反撃を入口に置く。 |
| SE | 明鏡止水（2410） | 能動 | `I23` | 26CP | 4CP | 回復量を伸ばした先で剣気と活力を整える。 |
| SE | ミラージュリトリート（2416） | 能動 | `I5` | 8CP | 22CP | 相手の動きを読んで残像に攻撃を任せ、間合いを外す。 |

#### 数値の基準と到達コスト

北西は会心率 +12.6、北東は攻撃速度 +19、南西は炎ダメージ +6.4、南東は回避 +5.2 です。いずれもキーストーン2個を含む象限合計です。[PPとCPの配分](#ppとcpの配分)

| 象限 | 小・主要・道標123個の合計 | K1単体 | K2単体 |
|---|---|---|---|
| NW | ACCURACY +3、AGILITY +7、ATTACK +3、COOLDOWN_REDUCTION +0.3、CRITICAL_DAMAGE +11.6、CRITICAL_RATE +10、DEFENSE +3、ENERGY_REGEN +2、HP_REGEN +1.7、MAGIC_DEFENSE +5、MAX_ENERGY +53、MAX_HEALTH +43、MAX_MANA +154、MELEE_ATTACK +2、MELEE_DEFENSE_PENETRATION_RATE +2.2、MP_REGEN +5.3、SKILL_DAMAGE_INCREASE +2.7、STRENGTH +10、VITALITY +4 | DEFENSE -2、MELEE_DEFENSE_PENETRATION_RATE +0.3、SKILL_DAMAGE_INCREASE +2.1 | CRITICAL_DAMAGE +1.3、CRITICAL_RATE +2.6、MAX_HEALTH -9 |
| NE | ACCURACY +2.5、AGILITY +7、ATTACK +3、ATTACK_SPEED +16、COOLDOWN_REDUCTION +0.4、DEFENSE +3、ENERGY_COST_REDUCTION +6.9、ENERGY_REGEN +3、HP_REGEN +1.7、MAGIC_DEFENSE +5、MAX_ENERGY +57、MAX_HEALTH +41、MAX_MANA +154、MELEE_ATTACK +2、MP_REGEN +4.5、NORMAL_ATTACK_DAMAGE_INCREASE +5.1、SKILL_DAMAGE_INCREASE +0.5、STRENGTH +8、VITALITY +4 | ATTACK_SPEED +3、DEFENSE -2、SKILL_DAMAGE_INCREASE +1.4 | ENERGY_COST_REDUCTION +1.7、MAX_HEALTH -11、NORMAL_ATTACK_DAMAGE_INCREASE +1.1 |
| SW | ACCURACY +2.3、AGILITY +7、ATTACK +3、DEFENSE +3、ENERGY_REGEN +2、FIRE_DAMAGE_INCREASE +5、HP_REGEN +1.7、ICE_DAMAGE_INCREASE +4.9、LIGHTNING_DAMAGE_INCREASE +5.1、MAGIC_DEFENSE +5、MAX_ENERGY +52、MAX_HEALTH +41、MAX_MANA +160、MELEE_ATTACK +2、MP_REGEN +5.3、SKILL_DAMAGE_INCREASE +1.5、STRENGTH +8、VITALITY +4 | FIRE_DAMAGE_INCREASE +1.4、LIGHTNING_DAMAGE_INCREASE +1.2、MAX_ENERGY -7 | DEFENSE -2、ICE_DAMAGE_INCREASE +1.5、SKILL_DAMAGE_INCREASE +1.2 |
| SE | ACCURACY +2.9、AGILITY +7、ATTACK +3、COOLDOWN_REDUCTION +1.1、DEFENSE +4、ENERGY_REGEN +3、EVASION +4.1、HEALING_INCREASE +6.5、HP_REGEN +2、MAGIC_DEFENSE +5、MAX_ENERGY +54、MAX_HEALTH +46、MAX_MANA +154、MELEE_DEFENSE +4、MP_REGEN +5.3、STRENGTH +10、VITALITY +4 | COOLDOWN_REDUCTION +0.6、EVASION +1.1、STRENGTH -1 | ATTACK_SPEED -3、HEALING_INCREASE +1.3、HP_REGEN +0.9 |

両入口から最初の主要まで7CP。K1・K2 および GL・GH の象限別最短コストは共通ひな形（[親道標からの追加CP](#親道標からの追加cp)）に従い、各技能は上の配置表に示します。

#### 受け入れ条件

- 500ステータス・17技能・親道標からの8接続を含む578接続が一致し、共通スロットの座標が全二次職で一致する。
- 各象限で親道標から能動技能の少なくとも1つが4CP以内、全技能がどちらの道標からも30CP以内で、職業設計の技能間前提を満たす。
- 可視系統の全ノードがrootから到達可能で、最小間隔1.7以上、接続交差・通路横断がない。効果合計、表示精度、タグ・ステータス参照を照合する。[全体検証](../../../99_work/skilltree-astral/validate_astral.py)

### シャープシューター領域

専用ステータス500個と既存技能10個を配置します。解放条件は `classId: sharpshooter`、すべて1CPです。入口はハンターの同じ象限の道標です。[職業設計](../../../99_work/skilltree-astral/sharpshooter_design.json)

| 象限 | 道 | テーマ | 新規ID | 主要（内周2・輪5・外周3の順） | K1 / K2 | GL / GH |
|---|---|---|---|---|---|---|
| NW | 遠雷の道 | Sniper・命中・会心・間接貫通・雷 | 4381〜4505 | 遠眼の照星 / 風読みの矢羽 / 雷管の鏃 / 鷹目の照尺 / 遠鳴りの弦 / 鉄環の的 / 星見の照門 / 静射の支点 / 雲間の雷光 / 地平の照準 | 天頂を射る誓い / 遠矢の賭け | 鷹眼の門 / 遠雷の門 |
| NE | 速射の道 | Rapid・通常攻撃・攻撃速度・ENG循環・感電 | 4506〜4630 | 早番えの指 / 静電の弦 / 二の矢の筈 / 渦巻く矢束 / 踏み継ぐ拍子 / 電弧の矢羽 / 息継ぎの矢筒 / 刻み引きの輪 / 銅線の弓身 / 返し矢の調子 | 百射の代価 / 雷走の鼓動 | 速弦の門 / 疾箭の門 |
| SW | 双彩の道 | 属性矢・火と氷の威力・属性貫通 | 4631〜4755 | 赤熱の矢筈 / 霜紋の矢筈 / 炭火の矢尻 / 氷柱の研石 / 燐光の矢羽 / 霜露の弓弦 / 二色の矢立 / 焼成の刻印 / 雪華の刻印 / 相克の弓床 | 陽炎の弦契 / 氷鏡の弦契 | 緋箭の門 / 氷箭の門 |
| SE | 猟弓の道 | 共通射撃・間接攻撃・回避・回復射撃 | 4756〜4880 | 狩場の歩測 / 救いの矢筒 / 獣道の足運び / 弓手の革手袋 / 追い矢の姿勢 / 木陰の手当 / 羽根の踏み台 / 的場の心得 / 野営の包帯 / 藪越しの射線 | 狩人の一張り / 救命の矢文 | 狩庭の門 / 野営の門 |

#### 配置と接続

北西は照準と貫通を生かす狙撃、北東は敏捷と手数を生かす速射です。南西は火・氷の属性矢、南東は回避や回復射撃を備えた共通射撃を選べます。

| 象限 | 技能（既存ID） | 種別 | 親 | GL2から | GH2から | 配置理由 |
|---|---|---|---|---:|---:|---|
| NW | 継承の心得（2240） | 受動 | `I0` | 3CP | 27CP | 通常矢への継承を入口で覚え、長射程の貫通射撃へ進む。 |
| NW | ホライゾンブレイカー（2438） | 能動 | `2240` | 4CP | 28CP | 継承の心得から地平を貫く直線射撃へつなぐ。 |
| NE | ファントムショット（2258） | 能動 | `I1` | 4CP | 26CP | 三連射の再命中によるMP・ENG回収を速射の入口に置く。 |
| NE | 拡散する野望（2257） | 能動 | `I19` | 22CP | 8CP | 散開する矢を複数の標的に当て、手数を生かす。 |
| NE | リフレインアロー（2446） | 能動 | `2257` | 23CP | 9CP | 拡散射撃から敵を渡る跳弾へ発展させる。 |
| SW | ファイアアロー（2241） | 能動 | `I1` | 4CP | 26CP | 火属性の枝で炎上を付与する最初の矢を得る。 |
| SW | パラドックスボルト（2443） | 能動 | `2241` | 5CP | 27CP | 火矢の後で炎上・凍結を利用する混成矢を取る。 |
| SW | アイスアロー（2242） | 能動 | `I23` | 26CP | 4CP | 氷属性の枝を反対側の入口からも始められる。 |
| SW | フロストガーデン（2444） | 能動 | `2242` | 27CP | 5CP | 氷矢から範囲を凍らせる氷晶の庭へ進む。 |
| SE | ヒールアローα（2255） | 能動 | `I1` | 4CP | 26CP | 着弾地点で仲間を癒す矢を、野外救護の入口に置く。 |

#### 数値の基準と到達コスト

北西は命中 +9.7、北東は攻撃速度 +17、南西は炎ダメージ +3.9、南東は間接攻撃 +10 です。いずれもキーストーン2個を含む象限合計です。[PPとCPの配分](#ppとcpの配分)

| 象限 | 小・主要・道標123個の合計 | K1単体 | K2単体 |
|---|---|---|---|
| NW | ACCURACY +9.7、AGILITY +7、ATTACK +2、CRITICAL_DAMAGE +5.5、CRITICAL_RATE +6.9、DEFENSE +3、DEXTERITY +9、ENERGY_REGEN +2、HP_REGEN +1.7、LIGHTNING_DAMAGE_INCREASE +3.8、LIGHTNING_PENETRATION +1.5、MAGIC_DEFENSE +5、MAX_ENERGY +52、MAX_HEALTH +45、MAX_MANA +152、MP_REGEN +3.5、RANGED_ATTACK +4、RANGED_DEFENSE_PENETRATION_RATE +1.3、SUPER_CRITICAL_RATE +0.9、VITALITY +4 | CRITICAL_DAMAGE +1.8、MAX_HEALTH -8、SUPER_CRITICAL_RATE +0.6 | CRITICAL_RATE +1.8、DEFENSE -2、RANGED_DEFENSE_PENETRATION_RATE +0.5 |
| NE | ACCURACY +4.7、AGILITY +7、ATTACK +2、ATTACK_SPEED +14、DEFENSE +3、DEXTERITY +8、ENERGY_COST_REDUCTION +5.7、ENERGY_REGEN +4、HP_REGEN +1.7、LIGHTNING_DAMAGE_INCREASE +1.8、MAGIC_DEFENSE +5、MAX_ENERGY +59、MAX_HEALTH +45、MAX_MANA +145、MP_REGEN +3.5、NORMAL_ATTACK_DAMAGE_INCREASE +6.1、RANGED_ATTACK +4、SHOCKED_APPLY_CHANCE +0.9、VITALITY +4 | ATTACK_SPEED +3、DEFENSE -2、NORMAL_ATTACK_DAMAGE_INCREASE +1 | ENERGY_COST_REDUCTION +1.7、MAX_HEALTH -6、SHOCKED_APPLY_CHANCE +0.3 |
| SW | ACCURACY +3.8、AGILITY +7、ATTACK +2、DEFENSE +3、DEXTERITY +8、ENERGY_REGEN +2、FIRE_DAMAGE_INCREASE +3.1、FIRE_PENETRATION +0.7、HP_REGEN +1.7、ICE_DAMAGE_INCREASE +3.1、ICE_PENETRATION +0.7、MAGIC_DEFENSE +5、MANA_COST_REDUCTION +1.2、MAX_ENERGY +53、MAX_HEALTH +45、MAX_MANA +160、MP_REGEN +3.5、RANGED_ATTACK +3、SKILL_DAMAGE_INCREASE +2.9、VITALITY +4 | DEFENSE -2、FIRE_DAMAGE_INCREASE +0.8、FIRE_PENETRATION +0.3 | ICE_DAMAGE_INCREASE +0.8、ICE_PENETRATION +0.3、MAX_HEALTH -7 |
| SE | ACCURACY +8.3、AGILITY +7、ATTACK +2、DEFENSE +3、DEXTERITY +9、ENERGY_REGEN +3、EVASION +2.5、HEALING_INCREASE +5.1、HP_REGEN +2.7、MAGIC_DEFENSE +5、MAX_ENERGY +55、MAX_HEALTH +54、MAX_MANA +145、MOVEMENT_SPEED +6、MP_REGEN +3.5、NORMAL_ATTACK_DAMAGE_INCREASE +3、RANGED_ATTACK +8、VITALITY +4 | DEFENSE -2、NORMAL_ATTACK_DAMAGE_INCREASE +1.6、RANGED_ATTACK +2 | CRITICAL_RATE -1、HEALING_INCREASE +1.6、MOVEMENT_SPEED +2 |

両入口から最初の主要まで7CP。K1・K2 および GL・GH の象限別最短コストは共通ひな形に従い、各技能は上の配置表に示します。技能への最長は両入口を通じて28CPです。

#### 受け入れ条件

- ステータス500個、技能10個、親道標からの8接続を含む571接続が一致する。
- 各象限に親道標から4CP以内の能動技能があり、すべての技能が両道標から30CP以内。設計JSONで親技能を指定した技能は、その親だけを接続先とする。
- 共通スロット、可視系統の幾何・通路・到達性、配分上限、スキーマ・表示精度・参照を照合する。[全体検証](../../../99_work/skilltree-astral/validate_astral.py)

### ファントムアーチャー領域

専用ステータス500個と既存技能17個を配置します。解放条件は `classId: phantom_archer`、すべて1CPです。入口はハンターの同じ象限の道標です。[職業設計](../../../99_work/skilltree-astral/phantom_archer_design.json)

| 象限 | 道 | テーマ | 新規ID | 主要（内周2・輪5・外周3の順） | K1 / K2 | GL / GH |
|---|---|---|---|---|---|---|
| NW | 影縫の道 | Shadow・衰弱・盲目・状態持続・間接貫通・会心 | 4881〜5005 | 影糸の初針 / 闇花の萼 / 縫い留める影 / 墨染の矢先 / 霊脈の継ぎ目 / 影抜きの鏃 / 黒絹の眼帯 / 魂追いの緒 / 暗幕の縫目 / 日蝕の照星 | 黒糸の契り / 欠月の射法 | 影針の門 / 幽弦の門 |
| NE | 霧渡りの道 | 機動・後退射撃・移動・回避 | 5006〜5130 | 霧際の一歩 / 空蹴りの踵 / 霞む足跡 / 滑空の矢羽 / 風抜けの襟 / 後ろ弓の構え / 置き影の鈴 / 風向きの読み / 沈み込む膝 / 返し足の間 | 雲渡りの誓い / 無影の跳躍 | 薄霧の門 / 空路の門 |
| SW | 幻弦の道 | Specter・再使用・技能威力・MPとENGの効率 | 5131〜5255 | 残響の番え / 幻弓の弦座 / 写し身の手甲 / 迷音の調律 / 霊射の間奏 / 二重の弓影 / 絶えぬ残響 / 反響の矢筒 / 重なる弦音 / 幻奏の終止 | 無窮の輪唱 / 幻身の弦契 | 反響の門 / 幻奏の門 |
| SE | 宵猟の道 | 共通射撃・範囲射撃・命中・野外救護 | 5256〜5380 | 宵待ちの弓 / 夜営の薬筒 / 無音の矢羽 / 宵空の矢雨 / 伏射の腕当 / 星影の待伏せ / 遊撃の矢籠 / 夜番の焚火 / 見張りの合図 / 静夜の射場 | 群影の狩猟 / 宵守の備え | 宵弓の門 / 夜警の門 |

#### 配置と接続

北西は霊印・弱体からの貫通攻撃、北東は後退・空中回避、南西は幻弓を維持する再使用・消費軽減、南東は共通射撃と回復です。職業の `usableSkills` は空で、共用技能を含む17個の使用許可をすべてツリーから得ます。

| 象限 | 技能（既存ID） | 種別 | 親 | GL2から | GH2から | 配置理由 |
|---|---|---|---|---:|---:|---|
| NW | シャドウステッチ（2424） | 能動 | `I1` | 4CP | 26CP | 衰弱と霊印を与える初手を影縫の入口で得る。 |
| NW | ソウルピアース（2425） | 能動 | `I5` | 8CP | 22CP | 霊印を重ねた標的を貫く追撃を選ぶ。 |
| NW | ドレッドブルーム（2426） | 能動 | `I19` | 22CP | 8CP | 盲目を付与する範囲射撃を闇花の枝に置く。 |
| NW | カースウィービング（2430） | 受動 | `W3_3` | 21CP | 19CP | 衰弱・盲目の付与と持続を強める受動技能を取る。 |
| NW | エクリプスショット（2540） | 能動 | `O21` | 30CP | 14CP | 蓄えた霊印を消費する一矢で影縫の攻勢を締める。 |
| NE | ミストリトリート（2429） | 能動 | `I1` | 4CP | 26CP | 後退と回避を同時に得る機動の起点にする。 |
| NE | エアーシフト（2423） | 受動 | `I19` | 22CP | 8CP | 地上での後退に空中での方向転換を加える。 |
| NE | フェイドショット（2421） | 能動 | `I23` | 26CP | 4CP | 散弾を放って間合いを切る動作を反対側から選べる。 |
| NE | レイスステップ（2432） | 受動 | `W3_3` | 21CP | 19CP | 回避とENG効率を伸ばし、後退成功を次の矢へつなぐ。 |
| SW | スペクトラルセントリー（2427） | 能動 | `I1` | 4CP | 26CP | 設置した幻影弓を起点に、反復射撃の準備をする。 |
| SW | エコーボレー（2428） | 能動 | `I19` | 22CP | 8CP | 幻影の連射を再使用短縮と消費軽減で支える。 |
| SW | スペクトラルアチューンメント（2431） | 受動 | `W3_3` | 21CP | 19CP | 通常射撃への霊印とMP効率を幻弓運用に加える。 |
| SW | ファントムショット（2259） | 能動 | `I23` | 26CP | 4CP | 再命中で資源を回収する三連射を、反対側の入口に置く。 |
| SE | クイックショット（2420） | 能動 | `I1` | 4CP | 26CP | 低消費の速射を共通射撃の初手にする。 |
| SE | ブラストアロー（2419） | 能動 | `I5` | 8CP | 22CP | 単発の射撃から着弾点を巻き込む範囲射撃へ進む。 |
| SE | アローレイン（2422） | 能動 | `I19` | 22CP | 8CP | 遠方の敵集団に、狙った地点へ矢を降らせる。 |
| SE | ヒールアローα（2256） | 能動 | `I23` | 26CP | 4CP | 味方を癒す射撃を野外救護の入口から取る。 |

#### 数値の基準と到達コスト

北西は衰弱付与 +1.3、北東は移動速度 +13、南西は再使用短縮 +4.6、南東は通常攻撃威力 +6.1 です。いずれもキーストーン2個を含む象限合計です。[PPとCPの配分](#ppとcpの配分)

| 象限 | 小・主要・道標123個の合計 | K1単体 | K2単体 |
|---|---|---|---|
| NW | ACCURACY +2.2、AGILITY +7、ATTACK +2、BLINDNESS_APPLY_CHANCE +1.1、CONDITION_DURATION_INCREASE +1.2、CRITICAL_RATE +6.1、DEFENSE +3、DEXTERITY +9、ENERGY_REGEN +2、HP_REGEN +1.7、MAGIC_DEFENSE +5、MAX_ENERGY +49、MAX_HEALTH +45、MAX_MANA +156、MP_REGEN +3.6、RANGED_ATTACK +4、RANGED_DEFENSE_PENETRATION_RATE +1.6、SKILL_DAMAGE_INCREASE +4.7、VITALITY +4、WEAKNESS_APPLY_CHANCE +0.9 | MAX_HEALTH -7、SKILL_DAMAGE_INCREASE +1.1、WEAKNESS_APPLY_CHANCE +0.4 | CRITICAL_RATE +1.8、DEFENSE -2、RANGED_DEFENSE_PENETRATION_RATE +0.4 |
| NE | ACCURACY +5.3、AGILITY +7、ATTACK +2、COOLDOWN_REDUCTION +1.6、DEFENSE +3、DEXTERITY +8、ENERGY_COST_REDUCTION +5.6、ENERGY_REGEN +2、EVASION +3.9、HP_REGEN +1.7、MAGIC_DEFENSE +5、MAX_ENERGY +62、MAX_HEALTH +45、MAX_MANA +153、MOVEMENT_SPEED +10、MP_REGEN +3.6、NORMAL_ATTACK_DAMAGE_INCREASE +2.5、RANGED_ATTACK +3、VITALITY +4 | DEFENSE -2、EVASION +0.8、MOVEMENT_SPEED +3 | ENERGY_COST_REDUCTION +1.4、MAX_HEALTH -7、NORMAL_ATTACK_DAMAGE_INCREASE +0.8 |
| SW | ACCURACY +3.8、AGILITY +7、ATTACK +2、COOLDOWN_REDUCTION +3.5、DEFENSE +3、DEXTERITY +9、ENERGY_COST_REDUCTION +4.7、ENERGY_REGEN +3、HP_REGEN +1.7、MAGIC_DEFENSE +5、MANA_COST_REDUCTION +3.1、MAX_ENERGY +56、MAX_HEALTH +45、MAX_MANA +157、MP_REGEN +5.8、RANGED_ATTACK +2、SKILL_DAMAGE_INCREASE +5.6、VITALITY +4 | COOLDOWN_REDUCTION +1.1、DEFENSE -2、SKILL_DAMAGE_INCREASE +1 | ENERGY_COST_REDUCTION +1.5、MANA_COST_REDUCTION +0.9、MAX_HEALTH -8 |
| SE | ACCURACY +8.5、AGILITY +7、ATTACK +2、DEFENSE +3、DEXTERITY +8、ENERGY_REGEN +4、EVASION +1.8、HEALING_INCREASE +4.5、HP_REGEN +3.4、MAGIC_DEFENSE +5、MAX_ENERGY +65、MAX_HEALTH +48、MAX_MANA +152、MP_REGEN +3.6、NORMAL_ATTACK_DAMAGE_INCREASE +4.7、RANGED_ATTACK +8、VITALITY +4 | EVASION -0.8、NORMAL_ATTACK_DAMAGE_INCREASE +1.4、RANGED_ATTACK +2 | EVASION +0.6、HEALING_INCREASE +1.4、SKILL_DAMAGE_INCREASE -0.8 |

両入口から最初の主要まで7CP。K1・K2 および GL・GH の象限別最短コストは共通ひな形に従い、各技能は上の配置表に示します。技能への最長は両入口を通じて30CPです。

#### 受け入れ条件

- ステータス500個、技能17個、親道標からの8接続を含む578接続が一致する。
- 各象限に親道標から4CP以内の能動技能があり、すべての技能が両道標から30CP以内。設計JSONで親技能を指定した技能は、その親だけを接続先とする。
- 共通スロット、可視系統の幾何・通路・到達性、配分上限、スキーマ・表示精度・参照を照合する。[全体検証](../../../99_work/skilltree-astral/validate_astral.py)

### ウィザード領域

専用ステータス500個と既存技能17個を配置します。解放条件は `classId: wizard`、すべて1CPです。入口はメイジの同じ象限の道標です。[職業設計](../../../99_work/skilltree-astral/wizard_design.json)

| 象限 | 道 | テーマ | 新規ID | 主要（内周2・輪5・外周3の順） | K1 / K2 | GL / GH |
|---|---|---|---|---|---|---|
| NW | 導晶の道 | 共通魔導・魔法攻撃・詠唱・魔法貫通 | 5381〜5505 | 導晶の焦点 / 結晶弾の稜 / 魔導師の筆先 / 複屈折の珠 / 青硝子の杖環 / 波紋の読法 / 透晶の印面 / 導光の杖座 / 微光の魔墨 / 射出の焦距 | 無垢の屈折 / 底なしの硯 | 導光の門 / 晶窓の門 |
| NE | 三相の道 | エレメンタル・火氷雷の均等配分 | 5506〜5630 | 炉心の三角晶 / 霜花の三角晶 / 放電の三角晶 / 赤熱の分光器 / 凍雲の分光器 / 青雷の分光器 / 三稜の集束環 / 熱線の焦面 / 氷線の焦面 / 雷線の焦面 | 三相の共振 / 三稜の逆光 | 三光の門 / 三稜の門 |
| SW | 重詠の道 | アーケイン・最大MP・魔法攻撃・技能威力・貫通・詠唱 | 5631〜5755 | 重詠の初句 / 螺旋の杖芯 / 星墨の写本 / 詠唱の句点 / 魔槍の照準 / 重層の頁 / 交差する光条 / 魔力溜めの器 / 深層の余白 / 結句の魔環 | 双声の詠唱 / 深奥の放出 | 重詠の門 / 魔槍の門 |
| SE | 還晶の道 | プリズム継戦・MP回復・自己回復・持続 | 5756〜5880 | 結晶の手当 / 還流の泉脈 / 青露の小瓶 / 余韻の詠句 / 水晶の薄衣 / 呼応する水面 / 魔素の貯水槽 / 滴る晶鐘 / 結び直す術糸 / 静養の敷布 | 還命の誓詞 / 尽きぬ湧泉 | 還流の門 / 晶泉の門 |

#### 配置と接続

北西は結晶を軸にした共通魔導、北東は火・氷・雷の連携、南西は詠唱と魔力を集中するアーケイン、南東はMP回復と自己防護です。メテオから派生する3技能は、炎とアーケインをまたぐ技能間の前提に従い同じ象限にまとめます。

| 象限 | 技能（既存ID） | 種別 | 親 | GL2から | GH2から | 配置理由 |
|---|---|---|---|---:|---:|---|
| NW | エレメンタルプリズム（2262） | 能動 | `I1` | 4CP | 26CP | 結晶を設置して自分の魔法を屈折させ、共通魔導の起点にする。 |
| NW | プリズマティックダート（2456） | 能動 | `2262` | 5CP | 27CP | プリズムを取ってから、結晶を利用する射出魔法を覚える。 |
| NE | エレメンタルボール（2263） | 能動 | `I1` | 4CP | 26CP | 状態異常に反応する魔力球を三相の入口に置く。 |
| NE | ライムノヴァ（2450） | 能動 | `2263` | 5CP | 27CP | 魔力球を起点に、燃焼した相手へ氷の波を重ねる。 |
| NE | トライアドコンバージェンス（2452） | 能動 | `2263` | 5CP | 27CP | 魔力球から、三属性を収束する攻撃へつなぐ。 |
| NE | イミュレートスパーク（2266） | 能動 | `I23` | 26CP | 4CP | 反射する雷弾を反対側の入口から使えるようにする。 |
| NE | ライトニングストライク（2267） | 受動 | `I5` | 8CP | 22CP | 感電に反応して落雷する受動技能を雷弾と組み合わせる。 |
| NE | ストームチェイン（2451） | 能動 | `2267` | 9CP | 23CP | 落雷を覚えた後、敵から敵へ感電を広げる。 |
| NE | バーンメテオストライク（2265） | 受動 | `I19` | 22CP | 8CP | 炎上に反応する小型隕石で属性連携を補う。 |
| SW | メテオ（2260） | 能動 | `I1` | 4CP | 26CP | 隕石を呼ぶ詠唱を入口に置き、魔法槍と重詠唱へ分岐する。 |
| SW | シンダーランス（2449） | 能動 | `2260` | 5CP | 27CP | メテオの火から貫通する炎の槍へ進む。 |
| SW | アーケインランス（2453） | 能動 | `2260` | 5CP | 27CP | メテオから魔力を収束する槍へ進み、魔法貫通を生かす。 |
| SW | アーケインオーバーロード（2454） | 能動 | `2260` | 5CP | 27CP | メテオから魔力を蓄える大技へ進み、最大MPを生かす。 |
| SE | セルフヒール（2261） | 能動 | `I1` | 4CP | 26CP | 自己回復を先に取り、継戦用の魔力補給と防護へ分岐する。 |
| SE | マナサイフォン（2455） | 能動 | `2261` | 5CP | 27CP | セルフヒールから攻撃命中による魔力回収へ進む。 |
| SE | マナヴェール（2457） | 能動 | `2261` | 5CP | 27CP | セルフヒールから、魔力の薄衣による防護とMP回復へ進む。 |
| SE | プリズムコンディション（2264） | 受動 | `I19` | 22CP | 8CP | 状態異常の付与地点をMPの補給路に変えて継戦する。 |

#### 数値の基準と到達コスト

北西は詠唱短縮 +5.2、北東は雷ダメージ +4.1、南西は最大MP +227、南東は回復量 +7.8 です。いずれもキーストーン2個を含む象限合計です。[PPとCPの配分](#ppとcpの配分)

| 象限 | 小・主要・道標123個の合計 | K1単体 | K2単体 |
|---|---|---|---|
| NW | ACCURACY +3.6、AGILITY +7、ATTACK +2、CAST_TIME_REDUCTION +4、DEFENSE +3、ENERGY_REGEN +2、HP_REGEN +1.7、INTELLIGENCE +9、MAGIC_ATTACK +7、MAGIC_DEFENSE +5、MAGIC_DEFENSE_PENETRATION_RATE +1.7、MANA_COST_REDUCTION +2.4、MAX_ENERGY +48、MAX_HEALTH +45、MAX_MANA +165、MP_REGEN +7.1、SKILL_DAMAGE_INCREASE +4.7、VITALITY +4 | MAGIC_DEFENSE_PENETRATION_RATE +0.5、MAX_HEALTH -6、SKILL_DAMAGE_INCREASE +1.2 | CAST_TIME_REDUCTION +1.2、DEFENSE -2、MAGIC_ATTACK +2 |
| NE | ACCURACY +1.8、AGILITY +7、ATTACK +2、CAST_TIME_REDUCTION +0.4、DEFENSE +3、ENERGY_REGEN +2、FIRE_DAMAGE_INCREASE +3.2、FIRE_PENETRATION +0.8、HP_REGEN +1.7、ICE_DAMAGE_INCREASE +3.2、ICE_PENETRATION +0.8、INTELLIGENCE +8、LIGHTNING_DAMAGE_INCREASE +3.2、LIGHTNING_PENETRATION +0.8、MAGIC_DEFENSE +5、MANA_COST_REDUCTION +0.9、MAX_ENERGY +51、MAX_HEALTH +45、MAX_MANA +153、MP_REGEN +4.8、SKILL_DAMAGE_INCREASE +2.4、VITALITY +4 | DEFENSE -2、FIRE_DAMAGE_INCREASE +0.9、ICE_DAMAGE_INCREASE +0.9、LIGHTNING_DAMAGE_INCREASE +0.9 | FIRE_PENETRATION +0.2、ICE_PENETRATION +0.2、LIGHTNING_PENETRATION +0.2、MAX_HEALTH -7 |
| SW | ACCURACY +1.8、AGILITY +7、ATTACK +2、CAST_TIME_REDUCTION +4.2、DEFENSE +3、ENERGY_REGEN +2、HP_REGEN +1.7、INTELLIGENCE +9、MAGIC_ATTACK +7、MAGIC_DEFENSE +5、MAGIC_DEFENSE_PENETRATION_RATE +1.7、MANA_COST_REDUCTION +1.3、MAX_ENERGY +48、MAX_HEALTH +45、MAX_MANA +212、MP_REGEN +4.8、SKILL_DAMAGE_INCREASE +6.6、VITALITY +4 | CAST_TIME_REDUCTION +1、MAX_HEALTH -9、MAX_MANA +15 | DEFENSE -2、MAGIC_DEFENSE_PENETRATION_RATE +0.5、SKILL_DAMAGE_INCREASE +1.6 |
| SE | ACCURACY +1.3、AGILITY +7、ATTACK +2、BUFF_DURATION_INCREASE +6.7、CAST_TIME_REDUCTION +2、DEFENSE +3、ENERGY_REGEN +2、HEALING_INCREASE +6.4、HP_REGEN +4、INTELLIGENCE +8、MAGIC_DEFENSE +5、MANA_COST_REDUCTION +3.6、MAX_ENERGY +48、MAX_HEALTH +50、MAX_MANA +165、MAX_SHIELD +16、MP_REGEN +10、VITALITY +4 | BUFF_DURATION_INCREASE +1.8、HEALING_INCREASE +1.4、MAGIC_ATTACK -1 | DEFENSE -2、MANA_COST_REDUCTION +1.1、MP_REGEN +1.1 |

両入口から最初の主要まで7CP。K1・K2 および GL・GH の象限別最短コストは共通ひな形に従い、各技能は上の配置表に示します。技能への最長は両入口を通じて27CPです。

#### 受け入れ条件

- ステータス500個、技能17個、親道標からの8接続を含む578接続が一致する。
- 各象限に親道標から4CP以内の能動技能があり、すべての技能が両道標から30CP以内。設計JSONで親技能を指定した技能は、その親だけを接続先とする。
- 共通スロット、可視系統の幾何・通路・到達性、配分上限、スキーマ・表示精度・参照を照合する。[全体検証](../../../99_work/skilltree-astral/validate_astral.py)

### アークメイジ領域

専用ステータス500個と既存技能16個を配置します。解放条件は `classId: archmage`、すべて1CPです。入口はメイジの同じ象限の道標です。[職業設計](../../../99_work/skilltree-astral/archmage_design.json)

| 象限 | 道 | テーマ | 新規ID | 主要（内周2・輪5・外周3の順） | K1 / K2 | GL / GH |
|---|---|---|---|---|---|---|
| NW | 星槍の道 | 星術・無属性攻撃・魔法貫通・魔法陣との共鳴 | 5881〜6005 | 星条の照準 / 星槍の尖端 / 天球の軸受 / 流星の星図 / 軌道の計算尺 / 光条の刻み目 / 星弾の射表 / 重力井の縁 / 恒星の焦点 / 星座の結線 | 天墜の観測 / 星核の放射 | 星槍の門 / 天球の門 |
| NE | 縛環の道 | 拘束陣・状態持続・位置制御・再使用 | 6006〜6130 | 縛陣の結び目 / 静止の円周 / 引力の鎖環 / 押し波の刻線 / 捕縛の目盛 / 留め針の陣紋 / 閉環の鍵 / 折返しの円弧 / 歩幅の観測 / 退路の封印 | 時縛の約定 / 引力の反転 | 縛鎖の門 / 閉環の門 |
| SW | 慈星の道 | 支援陣・回復量・支援力・バフ持続 | 6131〜6255 | 慈星の灯皿 / 澄明の水盤 / 施療の陣筆 / 治癒の光輪 / 活泉の陣紋 / 香炉の残り火 / 清めの水鏡 / 守夜の祈祷 / 星辰の薬杯 / 巡礼の結び | 慈雨の奉献 / 白燈の誓願 | 慈雨の門 / 泉灯の門 |
| SE | 星盾の道 | 守護陣・シールド・防御・蘇生 | 6256〜6380 | 守星の台座 / 星盾の継手 / 避雷の外郭 / 防陣の杭 / 星環の胸板 / 反照の鏡面 / 盾座の留金 / 結界の外縁 / 金環の盾架 / 夜明けの護符 | 天幕の結界 / 不落の星城 | 盾座の門 / 金環の門 |

#### 配置と接続

北西に星術の攻撃、北東に敵の移動を制御する陣、南西に浄化・回復・行動力補給、南東にシールドと蘇生を置きます。強化陣は守護陣への前提なので、南東の入口で取得します。

| 象限 | 技能（既存ID） | 種別 | 親 | GL2から | GH2から | 配置理由 |
|---|---|---|---|---:|---:|---|
| NW | アストラルレイ（2394） | 能動 | `I1` | 4CP | 26CP | 自分の魔法陣から放つ光線を星術の初手にする。 |
| NW | メテオサークル（2463） | 能動 | `I5` | 8CP | 22CP | 流星陣を敷き、継続攻撃と他の星術の起点にする。 |
| NW | スターフォール（2464） | 能動 | `I19` | 22CP | 8CP | 自分の陣と共鳴する範囲攻撃を選ぶ。 |
| NW | アストラルスピア（2465） | 能動 | `W3_3` | 21CP | 19CP | 陣の数を生かし、星槍の単体攻撃を伸ばす。 |
| NW | オービタルヴォレー（2466） | 能動 | `I23` | 26CP | 4CP | 複数の敵へ星弾を配る連撃を反対側から選べる。 |
| NE | バインドサークル（2392） | 能動 | `I1` | 4CP | 26CP | 敵を引き寄せて拘束する陣を制御の起点にする。 |
| NE | リパルションサークル（2462） | 能動 | `2392` | 5CP | 27CP | 拘束を覚えた後、敵を押し返す陣を選べる。 |
| NE | ステイシスサークル（2461） | 能動 | `I19` | 22CP | 8CP | 静止の陣で進軍を遅らせ、拘束までの時間を得る。 |
| NE | グラビティノヴァ（2467） | 能動 | `I23` | 26CP | 4CP | 重力による押し戻しを反対側の制御手段にする。 |
| SW | ヒールサークル（2391） | 能動 | `I1` | 4CP | 26CP | 回復の陣を支援の入口で取得する。 |
| SW | クリアサークル（2393） | 能動 | `I19` | 22CP | 8CP | 状態異常を祓い、味方が行動を続けられるようにする。 |
| SW | ヴィガーサークル（2460） | 能動 | `2393` | 23CP | 9CP | 浄化の陣から、味方の行動力を補給する陣へ進む。 |
| SW | リニューアルサークル（2459） | 能動 | `I23` | 26CP | 4CP | 継続回復の陣をもう一方の入口から使えるようにする。 |
| SE | セレスティアルサークル（2389） | 能動 | `I1` | 4CP | 26CP | 仲間を強化する陣を、味方を守る結界の起点にする。 |
| SE | イージスサークル（2458） | 能動 | `2389` | 5CP | 27CP | 強化陣の先で、シールドを補給する守護陣を取る。 |
| SE | リボーンプロテクトサークル（2395） | 能動 | `I19` | 22CP | 8CP | 倒れた仲間を呼び戻す陣を、陣地防衛の奥に置く。 |

#### 数値の基準と到達コスト

北西は技能威力 +7.5、北東は状態異常持続 +1.5、南西は支援力 +19、南東は最大シールド +51 です。いずれもキーストーン2個を含む象限合計です。[PPとCPの配分](#ppとcpの配分)

| 象限 | 小・主要・道標123個の合計 | K1単体 | K2単体 |
|---|---|---|---|
| NW | ACCURACY +5.2、AGILITY +7、ATTACK +2、CAST_TIME_REDUCTION +2.9、DEFENSE +3、ENERGY_REGEN +2、HP_REGEN +1.7、INTELLIGENCE +9、MAGIC_ATTACK +7、MAGIC_DEFENSE +5、MAGIC_DEFENSE_PENETRATION_RATE +1.6、MAX_ENERGY +53、MAX_HEALTH +45、MAX_MANA +152、MP_REGEN +3.8、NONE_DAMAGE_INCREASE +3.2、SKILL_DAMAGE_INCREASE +6.3、VITALITY +4 | MAGIC_ATTACK +2、MAX_HEALTH -8、NONE_DAMAGE_INCREASE +0.6 | DEFENSE -2、MAGIC_DEFENSE_PENETRATION_RATE +0.4、SKILL_DAMAGE_INCREASE +1.2 |
| NE | ACCURACY +2.3、AGILITY +7、ATTACK +2、CONDITION_DURATION_INCREASE +1.2、COOLDOWN_REDUCTION +4.3、DEFENSE +3、ENERGY_REGEN +2、HP_REGEN +1.7、INTELLIGENCE +8、MAGIC_DEFENSE +5、MAGIC_DEFENSE_PENETRATION_RATE +0.6、MANA_COST_REDUCTION +3.2、MAX_ENERGY +51、MAX_HEALTH +45、MAX_MANA +162、MP_REGEN +6.1、RANGED_DEFENSE +3、SKILL_DAMAGE_INCREASE +4、VITALITY +4 | CONDITION_DURATION_INCREASE +0.3、COOLDOWN_REDUCTION +0.9、MAX_HEALTH -8 | DEFENSE -2、MANA_COST_REDUCTION +1、SKILL_DAMAGE_INCREASE +1.1 |
| SW | ACCURACY +1.3、AGILITY +7、ATTACK +2、BUFF_DURATION_INCREASE +7.5、CAST_TIME_REDUCTION +1.6、DEFENSE +3、ENERGY_REGEN +2、HEALING_INCREASE +6.3、HP_REGEN +2.8、INTELLIGENCE +8、MAGIC_DEFENSE +5、MANA_COST_REDUCTION +2.3、MAX_ENERGY +52、MAX_HEALTH +45、MAX_MANA +152、MP_REGEN +7.7、SUPPORT_POWER +17、VITALITY +4 | HEALING_INCREASE +1.3、MAGIC_ATTACK -2、SUPPORT_POWER +2 | BUFF_DURATION_INCREASE +1.8、HEALING_INCREASE +0.7、MAX_HEALTH -8 |
| SE | ACCURACY +1.3、AGILITY +7、ATTACK +2、BUFF_DURATION_INCREASE +3.5、DAMAGE_REDUCTION_RATE +3、DEFENSE +4、ENERGY_REGEN +2、HP_REGEN +1.7、INTELLIGENCE +8、KNOCKBACK_RESISTANCE +3.4、MAGIC_DEFENSE +5、MANA_COST_REDUCTION +0.9、MAX_ENERGY +48、MAX_HEALTH +54、MAX_MANA +158、MAX_SHIELD +45、MP_REGEN +3.8、RANGED_DEFENSE +4、SHIELD_RECHARGE_REDUCTION +2、VITALITY +4 | DAMAGE_REDUCTION_RATE +0.6、MAGIC_ATTACK -2、MAX_SHIELD +6 | KNOCKBACK_RESISTANCE +1.2、SHIELD_RECHARGE_REDUCTION +0.4、SKILL_DAMAGE_INCREASE -1.6 |

両入口から最初の主要まで7CP。K1・K2 および GL・GH の象限別最短コストは共通ひな形に従い、各技能は上の配置表に示します。技能への最長は両入口を通じて27CPです。

#### 受け入れ条件

- ステータス500個、技能16個、親道標からの8接続を含む577接続が一致する。
- 各象限に親道標から4CP以内の能動技能があり、すべての技能が両道標から30CP以内。設計JSONで親技能を指定した技能は、その親だけを接続先とする。
- 共通スロット、可視系統の幾何・通路・到達性、配分上限、スキーマ・表示精度・参照を照合する。[全体検証](../../../99_work/skilltree-astral/validate_astral.py)

## 開発者用エディター

- ローカル Web エディターは `60_tool/master-data-editor/` に配置します。
- ノード定義、配置、接続の編集は同エディターから行います。
- JSON Schema と意味検証に成功したデータだけを保存し、保存前ファイルをバックアップします。
- JSON Schema が追加された場合、汎用 JSON テキスト編集と Schema 検証をフォールバックとして使用します。
- ゲーム内表示シミュレーションでは現在職とプレイヤーレベルを指定し、旧 Paper 版と同じ祖先職・レベル条件でノードと両端が可視な edge だけを表示します。
- 既存 Paper 環境のスキルツリー表示設定と `/masterdata reload` は旧版の運転手順で扱います。Minestom の表示設定と反映方法はスキルツリーの移植とともに確定します。[マスタデータエディタの手順](../../../60_tool/master-data-editor/README.md)
- ステータス効果は`75.shared.status`の日本語名と整形済み値を一覧・キャンバスのホバー・詳細へ表示し、編集候補も日本語名付きで提示します。保存JSONには従来どおり不変IDだけを記録します。
- ノードタグは`76.shared.tag`のうち`SKILLTREE_NODE`に適用できる定義を日本語名・説明付きで一覧、キャンバス、詳細、編集候補へ表示します。保存JSONにはタグIDだけを記録し、未定義または対象外のタグは保存しません。
- スキル効果は`30.features.skill`から日本語名・種別を読み、一覧・キャンバスのホバー・詳細へ表示します。説明文は表示・取得しません。保存JSONには従来どおり`skillId`だけを記録します。
- キャンバスはWebの「スキルツリー編集」画面と同じ配色・形（PPは円、CPは角丸四角、中心を結ぶ直線の接続）で描き、`notable`・`keystone`・`gateway`タグとrootを枠で区別します。ノードの大きさは最も近いノードとのブロック距離に合わせて縮め、枠を重ねません。
- キャンバスの最大ノード表示サイズは32～140pxで変更でき、ブラウザのローカル設定へ保持します。構造JSONのブロック座標やPlugin表示サイズは変更しません。

## progression

ノードを標準的に解放できる段階は、タグ、接続、コストとカテゴリ設計を合わせて判断します。後続ノードを前提ノードより早い段階へ配置しません。

## 正本参照

- JSON 契約: [docs.skilltree.JSONスキーマ定義.md](../../35.features.skilltree/docs.skilltree.JSONスキーマ定義.md)
- JSON Schema: [schemas](../../35.features.skilltree/schemas/)
- タグカタログ: [v1.tags.yml](../../76.shared.tag/v1.tags.yml)
- 既存データと画面の仕様を移植時に照合します。[旧 Paper のスキルツリー実装](../../../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/feature/skilltree/service/SkillTreeService.java)
- [APIのスキルツリー編集](../../../20_api/AstralRecordApi/AstralRecordApi/Controllers/SkillTreeEditorController.cs)
