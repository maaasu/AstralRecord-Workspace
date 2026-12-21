# スキルツリー（astral）の生成と検証

共有 Filebase の `astral` データを生成・検証するためのスクリプト群です。Minestom 側の実装は [Minestom の設計目次](../../05_minestom/docs/ARCHITECTURE.md) を参照してください。

リポジトリルートから Python 3.12（標準ライブラリのみ）で順番に実行します。

```powershell
# 非対称レイアウトを変更した場合のみ --sync-designs で各設計JSONの座標・接続を更新
# python -B -X utf8 "99_work/skilltree-astral/asymmetric_layout.py" --sync-designs
foreach ($script in @(
    'generate_pp.py',
    'generate_adventurer.py',
    'generate_swordsman.py',
    'generate_hunter.py',
    'generate_mage.py',
    'generate_tier2.py'
)) {
    python -B -X utf8 "99_work/skilltree-astral/$script"
    if ($LASTEXITCODE -ne 0) { throw "$script の実行に失敗しました" }
}
python -B -X utf8 "99_work/skilltree-astral/validate_astral.py"
$validationCode = $LASTEXITCODE
python -B -X utf8 "99_work/skilltree-astral/rebuild_presets.py"
if ($LASTEXITCODE -ne 0) { throw "プリセットの再計算に失敗しました" }
python -B -X utf8 "99_work/skilltree-astral/rebuild_presets.py" --check
if ($LASTEXITCODE -ne 0) { throw "プリセットの照合に失敗しました" }
if ($validationCode -ne 0) { throw "スキルツリー配分・構造の検証に失敗しました" }
```

## スクリプト一覧

| スクリプト | 担当 |
|---|---|
| `asymmetric_layout.py` | 非対称クラスター円盤の座標・接続生成と `--sync-designs` による各設計 JSON 更新 |
| `generate_pp.py` | 0PP 開始リング（7 ノード）と PP4 幹線（134 ノード）および構造ファイルの生成 |
| `generate_adventurer.py` | `adventurer_design.json` から冒険者 120 ノードと入口接続を生成 |
| `generate_swordsman.py` / `generate_hunter.py` / `generate_mage.py` | 一次職 3 職（2661〜3380）と既存技能を生成 |
| `generate_tier2.py` | `tier2_template.json` と `tier: 2` 各職設計から二次職 6 職（3381〜6380）を生成 |
| `capture_baseline.py` / `rebalance.py` | 基準ファイル `rebalance_baseline.json` の取得・照合と象限別目標値の算出 |
| `validate_astral.py` | 距離・交差・到達性・スキーマ・タグ・ステータス・象限合計目標を検証 |
| `rebuild_presets.py` | `preset_routes.json` から進行プリセットを再計算・`--check` 照合 |

共通処理は `astral_common.py`（JSON 入出力・幾何検証・集計）と `profession.py`（一次職設計解釈）に集約しています。

## 基準値・プリセットの前提

- `rebalance_baseline.json` は固定基準入力であり、通常再生成では更新しません。許容差は「目標絶対値の 5%」「表示精度 1 単位」「最小正効果の半分」の最大値（最大 HP/MP/ENG の正合計のみ +10% まで許容）。
- プリセット初期値は PP 5、本人と開放済み祖先クラス各 4 CP（冒険者はレベルごと +2 CP、他職は +1 CP）。`--check` は予算・接続・包含・使用許可・シジル適合を検証します。

## 二次職の設計と追加

| 二次職設計（生成順） | ステータス ID | 既存技能数 |
|---|---|---:|
| [paladin_design.json](paladin_design.json) | 3381〜3880 | 17 |
| [swordmaster_design.json](swordmaster_design.json) | 3881〜4380 | 17 |
| [sharpshooter_design.json](sharpshooter_design.json) | 4381〜4880 | 10 |
| [phantom_archer_design.json](phantom_archer_design.json) | 4881〜5380 | 17 |
| [wizard_design.json](wizard_design.json) | 5381〜5880 | 17 |
| [archmage_design.json](archmage_design.json) | 5881〜6380 | 16 |

新規二次職を追加する場合は `paladin_design.json` と同形式で `<classId>_design.json`（`parentClass`・`firstId`・4 象限×125 スロットの `packages` / `assign`・`skills`）を配置すれば、生成・検証が自動検出します（各象限 4 CP 以内の能動技能、両道標から全技能 30 CP 上限、主能力・速度上限を `validate_astral.py` で照合）。
