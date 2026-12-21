# 建物全体から部品を設計する

新築・全体改修では AI が JSON の設計書（v1）を保持し、CLI で決定的にブロック操作へ展開する。CLI 引数・`reapplyRough`・`roof_sheet` 階段化の厳密な適用条件は [ticket_cli.py README](../../../../10_plugin/AstralArchitect/tools/README.md#部品を使う建築) を正本とする。

## 設計手順（境界 → 粗モデル → 一間 → 展開）

1. **参考観察の記録**: 確認したい見え方（1〜3 項目）、中距離で先に目に入る大きな面と手前から奥への重なり順を記録する。
2. **共通条件の固定**: 原点・正面・床高、幅・奥行・高さ、動線、固定する間取り・開口・地形・目印、通路断面、柱・梁・屋根支持のワールド座標を控える。
3. **複数案の `rough` 比較**: 同じ候補を起点に骨格案（床・壁・柱・梁・開口・屋根輪郭・反る棟先・横破風）を `detail: []` の粗素材で組む。
4. **固定視点の比較と採否**: `--eye` / `--target`・倍率を揃えて `preview --plan ... --stage rough`（必要に応じ `--style clay`）を撮影する。断面で支持と空間を照合し、原案も候補に含めて採用案と落選理由を記録する（満たす案がなければ再設計）。
5. **代表一間の試作と反復**: 採用案の代表一間へ窓・縁・軒・材切替を試作し、納まりを確認してから `detail` 展開する。端数が出る壁には専用部品を割り当て、共有柱の所有部品を明確にする。
6. **鏡映と全周検査**: 対称側は `mirror` で展開し、入口・地形接続・家具は個別配置する。前後左右・屋根・室内を同視点で検証し、大きな輪郭変更は `rough` に戻す。通路は `slice --plan <plan.json> --stage detail` で床と頭上を層ごとに検査する。

## 屋根の輪郭と葺き替え

- 遠景で主棟と左右の軒の立ち上がり・張り出しを決め、反る棟先の内側の空抜けを側面・斜視の粗モデルで確認する（縁や小破風で塞ぐ場合は仕上げ前に修正）。
- 主屋根を葺き替える場合は、旧部材と残す壁・窓・梁の接合座標を分離し、旧屋根の空気撤去を新屋根 `roof_sheet` より前に配置して断面と斜視で孤立片がないか確認する。

## 設計書 v1 スキーマ

```json
{
  "version": 1,
  "origin": [100, 64, 200],
  "parts": {
    "pier": {
      "rough": [{"op": "fill", "from": [0, 0, 0], "to": [0, 4, 0], "block": "minecraft:stone_bricks"}],
      "detail": [{"op": "set", "at": [1, 4, 0], "block": "minecraft:stone_brick_stairs[facing=east,half=top]"}]
    }
  },
  "placements": [
    {"part": "pier", "at": [-3, 0, 0], "repeat": {"count": 3, "step": [0, 0, 4]}},
    {"part": "pier", "at": [3, 0, 0], "mirror": "x", "repeat": {"count": 3, "step": [0, 0, 4]}}
  ]
}
```

- **座標と展開**: 全座標は XYZ 順の整数。配置先は `origin + placement.at + i × step + 鏡映後の部品座標`（`i = 0..count-1`、`mirror`: `"x"` 東西 / `"z"` 南北反転、`step` は世界軸）。
- **段階と優先**: `rough`（全配置の骨格）→ `detail`（全配置の仕上げ）の順で適用し、重複座標は後の操作が優先。改修で仕上げ直前に骨格を再適用したい部品には `"reapplyRough": true` を指定できる。
- **鏡映と検査**: 階段・扉・接続方向は自動変換される（向き付きブロックは `facing` 等を明示。非対応時は左右別部品で定義）。局所修理や `expect` / `replace` には従来の `--ops` を併用する。

## `roof_sheet`（断面からの屋根面生成）

```json
{
  "op": "roof_sheet",
  "at": [0, 4, 0],
  "offsets": [-4, 0, 4],
  "sections": [
    {"z": 0, "heights": [1, 9, 1], "undersides": [0, 7, 0], "span": [-4, 4]},
    {"z": 4, "heights": [1, 9, 1], "undersides": [0, 7, 0], "span": [-4, 4], "shiftX": 2},
    {"z": 8, "heights": [1, 7, 1], "undersides": [0, 5, 0], "span": [-2, 2], "shiftX": 3}
  ],
  "block": "minecraft:dark_prismarine",
  "slab": "minecraft:dark_prismarine_slab",
  "stairs": "minecraft:waxed_weathered_cut_copper_stairs"
}
```

- **`offsets` / `sections[].z`**: `at` 基準の狭義昇順整数（ローカル X / Z 制御点）。`heights` は `at.y` 基準の天端の半段数（区間線形/双線形補間後、最近傍半段へ丸め、同距離は上方向）。
- **`undersides`（任意）**: 全断面で指定する場合、`heights` と同順で下端の半段数を指定（各制御点で天端より低くする）。省略時の下端は自身と前後左右天端の最小値 − 1 半段。
- **`span` / `shiftX`（任意）**: `span: [左端, 右端]` は全断面で指定または全省略し、各断面で出力するローカル X 範囲を絞る。`shiftX` は断面ごとの X 平行移動（省略時 `0`）。両者とも Z 方向線形補間・最近傍整数丸め（半分は正方向）。補間格子の面積は操作・体積上限内に収める。
- **`block` / `slab` / `stairs`**: いずれもプロパティなしで指定（`slab` は `_slab`、任意の `stairs` は `_stairs`）。返り棟先で同一 X/Z に上下 2 面が重なる場合は別部品に分ける。`stairs` の置換条件詳細は [ticket_cli.py README](../../../../10_plugin/AstralArchitect/tools/README.md#roof_sheet-の階段材) を参照。
