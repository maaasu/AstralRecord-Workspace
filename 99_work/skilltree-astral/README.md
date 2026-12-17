# スキルツリー（astral）の生成と検証

共有 Filebase の `astral` データを生成するための作業資料です。配分とプリセットの照合には旧 Paper 版のポイント計算も参照できます。Minestom 側の実装は [Minestom の設計目次](../../05_minestom/docs/ARCHITECTURE.md) と現行コードを確認します。

リポジトリルートから順番に実行します。Python 3.12 の標準ライブラリを使います。

```powershell
$python = 'C:/Users/user/.local/bin/python3.12.exe'
# 非対称レイアウトを変更した場合のみ --sync-designs で各設計JSONの座標・接続を更新する。
# & $python -B -X utf8 "99_work/skilltree-astral/asymmetric_layout.py" --sync-designs
foreach ($script in @(
    'generate_pp.py',
    'generate_adventurer.py',
    'generate_swordsman.py',
    'generate_hunter.py',
    'generate_mage.py',
    'generate_tier2.py'
)) {
    & $python -B -X utf8 "99_work/skilltree-astral/$script"
    if ($LASTEXITCODE -ne 0) { throw "$script の実行に失敗しました" }
}
& $python -B -X utf8 "99_work/skilltree-astral/validate_astral.py"
$validationCode = $LASTEXITCODE
& $python -B -X utf8 "99_work/skilltree-astral/rebuild_presets.py"
if ($LASTEXITCODE -ne 0) { throw "プリセットの再計算に失敗しました" }
& $python -B -X utf8 "99_work/skilltree-astral/rebuild_presets.py" --check
if ($LASTEXITCODE -ne 0) { throw "プリセットの照合に失敗しました" }
if ($validationCode -ne 0) { throw "スキルツリー配分・構造の検証に失敗しました" }
```

| スクリプト | 担当 |
|---|---|
| `asymmetric_layout.py` | 非対称クラスター円盤（中央聖域 `r < 14.5` 空洞化、0PP開始リング、4象限非対称の冒険者・一次職・二次職クラスター）の決定論的座標・接続生成と `--sync-designs` による各設計 JSON への書き出しを担当する。 |
| `generate_pp.py` | 0PP開始リング（7ノード）とうねる非対称PP4幹線を配置し、構造ファイルとPPノード定義（134個）を更新する。構造ファイルがない場合はここで作成する。 |
| `generate_adventurer.py` | `adventurer_design.json` の割り当てから冒険者120個を生成し、ジャスト回避と開始リング4アンカーからの入口接続を配置する。 |
| `generate_swordsman.py` | `swordsman_design.json` から2661〜2900と既存技能5個を配置する。 |
| `generate_hunter.py` | `hunter_design.json` から2901〜3140と既存技能5個を配置する。 |
| `generate_mage.py` | `mage_design.json` から3141〜3380と既存技能5個を配置する。 |
| `generate_tier2.py` | 一次職の道標から二次職を配置する。共通の `tier2_template.json` と `tier: 2` の各職設計を読み、採番順に下表の6職を生成する。各職500ステータスと既存技能を配置し、採番を6380まで進める。 |
| `capture_baseline.py` | 保存したコミットのCPノードから正負の象限合計・効果の最小値・既存の小ノードの組み合わせを取得し、`--check` で基準ファイルと照合する。 |
| `rebalance.py` | 移植元の Paper 設定から初期PP・CPを取得し、調整前の象限別基準値・全PPノード・職業マスタから配分係数と表示精度で丸めた目標を求める。 |
| `validate_astral.py` | 保存済みの構造とノードを検証する。職業マスタから可視系統を求め、距離・交差・到達性、兄弟職のスロット、スキーマ・タグ・ステータス・表示精度を照合する。職業別の f・k を出力し、象限別の正負の合計を目標と照合する。象限別合計、各主要・キーストーン・道標・技能への最短CP、PP主要・末端への最短PPを表示する。 |
| `rebuild_presets.py` | `preset_routes.json` の入口、技能の優先順、PPの第1・第2方角を使い、進行プリセットを職業・行ごとに再計算する。 |

`rebalance_baseline.json` は調整前コミット `d72e1955` のCPステータス全3,840個を、検証と同じ象限・スロットに割り当てて集計した固定入力です。各象限の `positive` は正の合計、`negative` は負の合計（符号付き）で、省略した能力値は0です。通常の再生成では更新しません。目標との差は、目標の絶対値の5%、表示精度の1単位、その能力の効果の最小値の半分のうち最も大きい値まで許容します。

`minimumPositive` は能力別に、単一効果の小ノードで最も小さい正の値を記録します。該当する小ノードがなければ全CPステータスノードの正の最小値を使います。正の実例がない `FINAL_DAMAGE_MULTIPLIER` の代償は表示精度と負の象限合計を照合します。`smallCombinations` は基準時点で使われた複合小ノードの能力の組み合わせです。主要・キーストーン・道標は正の効果数か同じ能力の値で小ノードを上回る必要があります。

最大HP・最大MP・最大ENGの正の合計だけは、通常の許容幅を超えた場合に目標の +10% まで認め、検証時に象限と超過量を表示します。現在この例外の使用は0件です。ハンター南東のノックバック耐性（目標0.5）とメイジ南西のMP再生（目標0.8）は、最小値1より細かい目標のため、最小値の半分の許容幅0.5で1を配分しています。プリセットの再計算と `--check` は単独でも実行できます。

プリセットでは、PPに初期5、本人と開放済みの祖先クラスそれぞれに初期4を含めます。各職のレベル増加分は `rebalance.py` の `earned_class_points` で求め、冒険者はレベルごとに2CP、ほかの職は1CPを加えます。各初期値はPlugin設定 `skilltree.initialPassivePoints`・`skilltree.initialClassPoints` で指定でき、省略時は5・4です。

`--check` は再計算した結果とYAMLを比較します。予算、接続、行間の包含、使用許可、技能の種別・レベル・シジル適合を検査します。代替技能が尽きたプリセットはファイル単位で保留し、レベル・枠・技能を表示します。エディターによる全項目の保存検証には `POST /api/master-data/validate` にファイルの `path` とYAML原文の `raw` を渡します。

| 二次職の設計（生成順） | ステータスID | 既存技能数 |
|---|---|---:|
| [paladin_design.json](paladin_design.json) | 3381〜3880 | 17 |
| [swordmaster_design.json](swordmaster_design.json) | 3881〜4380 | 17 |
| [sharpshooter_design.json](sharpshooter_design.json) | 4381〜4880 | 10 |
| [phantom_archer_design.json](phantom_archer_design.json) | 4881〜5380 | 17 |
| [wizard_design.json](wizard_design.json) | 5381〜5880 | 17 |
| [archmage_design.json](archmage_design.json) | 5881〜6380 | 16 |

`astral_common.py` がJSONの入出力、領域更新、整数座標による幾何検証、グラフ探索と集計を担当します。`profession.py` は初級職の設計データを解釈します。`slotOrder`・`quadrantCoords`・`quadrantEdges` は3職で共通です。各職の表示・効果・技能割り当てはその職の設計データに収録しています。

各生成処理は担当の配置・内部接続・親からの入口を更新します。道標から外側の職業へ向かう接続は外側の職業が所有します。番号順で保存するため、領域を個別に再生成しても、ほかの領域の配置や接続を維持できます。


## 二次職を追加する場合

`tier2_template.json` の `slotOrder` が各象限の採番順、`quadrants.<NW|NE|SW|SE>.coords` が実座標（0.1ブロック刻み）、`quadrants.<NW|NE|SW|SE>.edges` が内部接続、`entrances` が親道標と入口の対応です。`notable`・`keystone`・`gateway` は特殊スロットを示します。

後続の職は `paladin_design.json` と同じ形式で `<classId>_design.json` を追加します。`parentClass` に一次職、`firstId` に確保した500連番の先頭を指定します。NW・NE・SW・SEへ125個ずつ割り当てます。`packages` が表示と効果、各象限の `assign` がスロットからパッケージへの対応です。技能は既存IDを `skills` のキーとし、親スロット名または親技能ID、実座標、配置理由を記載します。生成・検証は設計ファイルを自動検出します。

二次職のCP出力は、同じ象限で一次職の GL2 または GH2 を取得した状態からの追加コストです。各象限で4CP以内の能動技能、両道標から全技能への30CP上限を検査します。125個の合計で主能力の上限（21.67 × 0.5 × k）、他の主能力の合計0、攻撃速度・移動速度の上限（20 × k、15 × k）を照合します。通常123個の効果合計と K1・K2 の単体効果を個別に出力します。技能の能動・受動は当該スキル定義の `passive:` で判定します。
