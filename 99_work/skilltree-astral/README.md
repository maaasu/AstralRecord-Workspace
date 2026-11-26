# 星脈スキルツリー（astral）の生成と検証

リポジトリルートから順番に実行します。Python 3.12 の標準ライブラリを使います。

```powershell
$python = 'C:/Users/user/.local/bin/python3.12.exe'
foreach ($script in @(
    'generate_adventurer.py',
    'generate_swordsman.py',
    'generate_pp.py',
    'generate_hunter.py',
    'generate_mage.py',
    'generate_tier2.py',
    'validate_astral.py',
    'rebuild_presets.py'
)) {
    & $python -B -X utf8 "99_work/skilltree-astral/$script"
    if ($LASTEXITCODE -ne 0) { throw "$script の実行に失敗しました" }
}
```

| スクリプト | 担当 |
|---|---|
| `generate_adventurer.py` | root、冒険者120個、ジャスト回避、中心から4入口への接続を配置する。構造ファイルがない場合はここで作成する。 |
| `generate_swordsman.py` | `swordsman_design.json` から2661〜2900と既存技能5個を配置する。 |
| `generate_pp.py` | 無料列と小円を十字に配置し、各軸の外周を共通の菱形と18個の直線で結ぶ。既存PP134個の配置だけを更新する。 |
| `generate_hunter.py` | `hunter_design.json` から2901〜3140と既存技能5個を配置する。 |
| `generate_mage.py` | `mage_design.json` から3141〜3380と既存技能5個を配置する。 |
| `generate_tier2.py` | 一次職の道標から二次職を配置する。共通の `tier2_template.json` と `tier: 2` の各職設計を読み、採番順に下表の6職を生成する。各職500ステータスと既存技能を配置し、採番を6380まで進める。 |
| `validate_astral.py` | 保存済みの構造とノードを検証する。職業マスタから可視系統を求め、距離・交差・到達性、兄弟職のスロット、スキーマ・タグ・ステータス・表示精度を照合する。象限別合計、各主要・キーストーン・道標・技能への最短CP、PP主要・末端への最短PPを表示する。 |
| `rebuild_presets.py` | `preset_routes.json` の入口、技能の優先順、PPの第1・第2方角を使い、進行プリセットを職業・行ごとに再計算する。 |

`--check` は再計算した結果とYAMLを比較します。予算、接続、行間の包含、使用許可、技能の種別・レベル・シジル適合を検査します。代替技能が尽きたプリセットはファイル単位で保留し、レベル・枠・技能を表示します。エディターによる全項目の保存検証には `POST /api/master-data/validate` にファイルの `path` とYAML原文の `raw` を渡します。

| 二次職の設計（生成順） | ステータスID | 既存技能数 |
|---|---|---:|
| [paladin_design.json](paladin_design.json) | 3381〜3880 | 17 |
| [swordmaster_design.json](swordmaster_design.json) | 3881〜4380 | 17 |
| [sharpshooter_design.json](sharpshooter_design.json) | 4381〜4880 | 10 |
| [phantom_archer_design.json](phantom_archer_design.json) | 4881〜5380 | 17 |
| [wizard_design.json](wizard_design.json) | 5381〜5880 | 17 |
| [archmage_design.json](archmage_design.json) | 5881〜6380 | 16 |

`astral_common.py` がJSONの入出力、領域更新、整数座標による幾何検証、グラフ探索と集計を担当します。`profession.py` は初級職の設計データを解釈します。`slotOrder`・`coords`・`edges` は3職で共通です。各職の表示・効果・技能割り当てはその職の設計データに収録しています。

各生成処理は担当の配置・内部接続・親からの入口を更新します。道標から外側の職業へ向かう接続は外側の職業が所有します。番号順で保存するため、領域を個別に再生成しても、ほかの領域の配置や接続を維持できます。


## 二次職を追加する場合

`tier2_template.json` の `slotOrder` が各象限の採番順、`coords` が正規座標、`edges` が内部接続、`entrances` が親道標と入口の対応です。`rings` は六角形の巡回順、`notable`・`keystone`・`gateway` は特殊スロットを示します。

後続の職は `paladin_design.json` と同じ形式で `<classId>_design.json` を追加します。`parentClass` に一次職、`firstId` に確保した500連番の先頭を指定します。NW・NE・SW・SEへ125個ずつ割り当てます。`packages` が表示と効果、各象限の `assign` がスロットからパッケージへの対応です。技能は既存IDを `skills` のキーとし、親スロット名または親技能ID、正規座標、配置理由を記載します。生成・検証は設計ファイルを自動検出します。

二次職のCP出力は、同じ象限で一次職の GL2 または GH2 を取得した状態からの追加コストです。各象限で4CP以内の能動技能、両道標から全技能への30CP上限を検査します。125個の合計で主能力の+21.67上限、他の主能力の合計0、攻撃速度+20・移動速度+15の上限を照合します。通常123個の効果合計と K1・K2 の単体効果を個別に出力します。技能の能動・受動は当該スキル定義の `passive:` で判定します。
