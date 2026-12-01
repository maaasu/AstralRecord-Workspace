# ホームのクラス・スキルツリー画像

2026-12-02 作成。キャラクター画像は Mojang / Microsoft の Minecraft Java Edition 26.1 の既定スキン・防具テクスチャと、Astral Record の Java リソースパックの武器モデル・テクスチャを使って描画した。

| クラス | 既定スキン | 武器モデル | 防具 | ポーズ |
| --- | --- | --- | --- | --- |
| ソードマン | Steve（wide） | ノクスソード `nox_sword`、CustomModelData 21001 | 鉄のチェストプレート | 踏み込みながら右手の剣を振りかぶる |
| ハンター | Efe（wide） | ノクスボウの最大引き絞り `nox_bow_pull_2`、CustomModelData 21002 | なし | 左手で弓を持ち、右手で弦を引く |
| メイジ | Makena（wide） | ノクススタッフ `nox_staff`、CustomModelData 21003 | なし | 右手で杖を掲げ、左腕を前に伸ばす |

`render_classes.py` は `C:/AstralRecord-Worktrees/.tools/home-art/` に置く。隣の `held-equipment-render/render.py` から直方体の生成と回転処理を読み込み、`50_resourcepack/item-models.json` の握り位置に武器を取り付ける。スキンは頭・胴・両腕・両脚と外側レイヤーを描画する。斜め前からわずかに見上げる構図で、テクスチャのサンプリングと512px版への縮小に最近傍法を使う。1024×1024の透過 PNG をスクリプトと同じ場所に、透過 WebP（1024px と512px、品質86）をこのディレクトリに出力する。

`render_skilltree.py` は `40_filebase/35.features.skilltree/structures/astral.json` の配置と接続を読み、`nodes/*.json` のポイント種別・アイコンに対応づけて描画する。Web と同じ X・Z 平面に投影してルートを中心に16:9で切り出す。丸は PP、角は CP、金の線は接続を示す。ノードの内側には `wwwroot/images/minecraft/` の該当 PNG を使い、周辺を暗くフェードさせる。ノード名は描画しない。1600×900 と800×450 の WebP をこのディレクトリに出力する。

リポジトリのルートで実行する。必要なライブラリは NumPy と Pillow。

```powershell
$art = 'C:/AstralRecord-Worktrees/.tools/home-art'
$python = 'C:/AstralRecord-Worktrees/.tools/held-equipment-render/.venv/Scripts/python.exe'
$clientJar = 'C:/AstralRecord-Worktrees/.tools/mob-equipment-render/cache/26.1.jar'
& $python -B "$art/render_classes.py" . $clientJar
& $python -B "$art/render_skilltree.py" .
```
