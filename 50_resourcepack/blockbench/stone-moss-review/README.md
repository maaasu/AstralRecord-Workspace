# ストーンモスの武器

石とクレイでノクスを補強した序盤武器8種。石の欠けは明暗の異なる面で作り、クレイは石と軸をまたいで厚みを持たせた。木目は軸に沿わせ、革巻きは帯の段にした。苔色を石の割れや留め具の一部に置いた。[先行3種とノクス](pilot.png)・[Java版の8種](weapons.png)・[統合版の8種](bedrock-weapons.png)

## 装備マスターとの連携

ゲーム実装を取り込んだ `develop` の `40_filebase/10.features.item/20.equipment/v1.<マスターID>.<アセット名>.yml` から `icon` と `customModelData` を照合した。全8件を正式値で登録。握りはJavaモデルの座標で、統合版ではどの武器も握りを `grip` の原点に置いている。

| 表示名 | アセット名 | マスターID | base_item | customModelData | 握り [x, y, z] | 遠目で残す形 |
|---|---|---|---|---:|---|---|
| ストーンモス・ソード | `stone_moss_sword` | `20a00466` | `minecraft:iron_sword` | 220466 | [8, 2.96, 8] | 切先へ収束する刃の稜線、石を載せた低い鍔 |
| ストーンモス・ハンマー | `stone_moss_hammer` | `20a00467` | `minecraft:mace` | 220467 | [8, 4.7, 8] | 厚い打面、頭をまたいで柄を挟むクレイの帯 |
| ストーンモス・スピア | `stone_moss_spear` | `20a00468` | `minecraft:trident` | 220468 | [8, 4, 8] | 長い木軸、小さな留め具から立つ石の穂 |
| ストーンモス・ボウ | `stone_moss_bow` | `20a00469` | `minecraft:bow` | 220469 | [5.94, 8, 8] | 上下へ弧を描く木の弓身と中央の握り |
| ストーンモス・ショートボウ | `stone_moss_shortbow` | `20a00470` | `minecraft:bow` | 220470 | [5.94, 8, 8] | 短く張り出す弓身と幅のある開口 |
| ストーンモス・ロングボウ | `stone_moss_longbow` | `20a00471` | `minecraft:bow` | 220471 | [5.94, 8, 8] | 長く浅い弧と細い開口 |
| ストーンモス・ワンド | `stone_moss_wand` | `20a00472` | `minecraft:blaze_rod` | 220472 | [8, 4.7, 8] | 短い握りと片側へ露出する焦点の石 |
| ストーンモス・スタッフ | `stone_moss_staff` | `20a00473` | `minecraft:wooden_shovel` | 220473 | [8, 4.7, 8] | 二股で石を受け、杖頭の中央に窓を残す長軸 |

## 原稿と配布ファイル

Blockbench 5.2.2 の隔離したWeb版で、ノクス原稿を開いてから制作した。ソード・ショートボウ・スタッフを同じ斜め視点で比較し、残り5種に補強の意匠を展開した。[編集原稿25点](../items/)・[32×32ピクセル原画8点](../pixel-art/)

- [登録台帳](../../item-models.json)が素材、番号、握り、GUIスプライト、長押しの使用を指定する。[握り基準](../../item-model-grip-targets.json)が左右の一・三人称と弓の引き姿勢を検査する。
- [編集元台帳](../equipment-source-manifest.json)に、新規106ファイルのパスとSHA-256を記録した。通常の5種は各11ファイル、引き3段階を持つ弓は各17ファイル。手持ちアトラス・GUI用原画・共用スロットPNGを含む。[変更ファイル一覧](changes.txt)
- [Java配布モデル](../../assets/astralrecord/models/item/custom/)は、通常8・弓引き9・長押し8。統合版は各武器に[形状](../../bedrock/models/entity/items/)、[attachable](../../bedrock/attachables/)、[アニメーション](../../bedrock/animations/)を持つ。
- Javaのスピアは基本素材そのものがトライデントのため、既存のビルド分岐を補い、通常使用でも長押しでも同じ使用姿勢を選ぶ。両方の振り分けでスロットは同じPNGを表示する。

## 配布アセットの描画

確認画像は制作したモデル、UV、PNGまたは製品クライアントの描画から作成した。全体比較は同じ斜め正面の正投影・光源・縮尺で、武器ごとの自動拡大はしていない。統合版の一人称パネルは左右の掌に対する取付位置の近接図、三人称パネルは腕の骨に取り付けた標準体型である。[統合版の握り](bedrock-hands.png)・[Java版の地面と額縁](java-ground-fixed.png)

| 弓 | 弦受け間 | 握りから弦まで | 論理16pxアイコンの幅×高さ |
|---|---:|---:|---:|
| ショートボウ | 12.66モデルpx | 3.82モデルpx | 12×12 |
| ボウ | 15.36モデルpx | 3.02モデルpx | 9×14 |
| ロングボウ | 19.96モデルpx | 2.23モデルpx | 7×15 |

Java版は各弓の待機・引き3段階、統合版は引き量0～1を0.01刻みで評価した。実際の弦受け中心・弦の端・弦中央・矢筈の距離を照合。最大誤差はJavaの全12状態で0.00000130モデルpx、統合版の303状態で0.00000001モデルpx未満だった。Blockbenchでも引き4状態・攻撃5状態を各弓で再生した。通常攻撃では握りを固定したまま武器が振れ、使用中は上下の弓身と弦がしなり、矢筈が弦中央を追う。[Java版の引きモデル](java-draw.png)・[統合版の引き](bedrock-draw.png)・[統合版の通常攻撃](bedrock-swing.png)

8アイコンは両版のアーカイブから読み、所持品、通常ホットバー、選択中ホットバーの実画像で比較した。統合版Classicの所持品セルにはWindows版1.26.6501.0の標準素材を使った。画像内の実寸欄はGUI倍率1と2で、原寸表示時に論理16pxと32pxになる。単色化した3弓にはそれぞれ異なる長さと開口が残る。[実寸アイコン比較](slots.png)

## 実クライアントと確認範囲

**Java Edition 1.21.11**　隔離したサーバーと製品版クライアントで、配布ZIPを適用して撮影。1280×720、画角70°、GUI倍率2。利き手を切り替え、各46枚、計92枚のフレームバッファを保存した。各手の2枚は既存ノクス剣・通常トライデントの対照。8種全ての一人称待機、三人称の前後、実際にトライデント使用入力を押したときの専用姿勢を確認した。3弓は腕振り2 tickと、引き5・15・22 tickも左右で撮影した。[左右の握り](java-hands.png)・[背面の握り](java-rear.png)・[弓の実機撮影](java-client-bows.png)・[長押しの実機撮影](java-ring.png)・[原寸撮影92枚](../../dist/stone-moss-java-1.21.11.zip)

実機撮影は正式マスターと一致する基本素材・番号を装備させて行った。RPGプラグイン経由の交換、プレイヤーがアクションリング設定を切り替えてからの解放・持ち替え、Java 26.xでの製品クライアント描画は未確認。1.21.11の起動ログには既存モデル181件のテクスチャ参照警告があり、追加前の `develop` と同じ181件だった。今回の8種を指す警告は0件。

**統合版**　実際のMCPACKのgeometry・テクスチャ・アニメーション、Geyser用カタログ、仮想トライデントの条件を確認した。現行RPGの統合版はスキルホットバーを使う。パックには旧RPG向け仮想トライデントの主手表示があり、0・未知の番号・副手のフォールバックは標準トライデントに戻る。独立した製品版の操作・撮影環境を確保できず、実端末での一・三人称、攻撃、スキルホットバー、Proxy再接続時の描画は未確認。[統合版の互換表示](bedrock-ring.png)

## ビルド・再検証

PowerShellで `50_resourcepack` から実行する。最初の2回は出力先を分けて既存のビルドを行い、各アーカイブのバイト列を比較する。静的検査は正式マスター、106件の原稿ハッシュ、埋込アトラス、配布参照、通常／GUI／引き／仮想トライデント、未登録番号のフォールバックを照合する。

```powershell
$confirmDir = Join-Path $env:TEMP ('stone-moss-pack-' + [guid]::NewGuid())
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/build-resourcepack.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/build-resourcepack.ps1 -OutputDirectory $confirmDir
$javaPack = 'dist/AstralRecordResourcePack.zip'
$bedrockPack = 'dist/AstralRecordResourcePack.mcpack'
foreach ($packFile in @($javaPack, $bedrockPack)) {
    $repeat = Join-Path $confirmDir (Split-Path $packFile -Leaf)
    if ((Get-FileHash $packFile).Hash -ne (Get-FileHash $repeat).Hash) { throw $packFile }
}
python blockbench/stone-moss-review/verify_pack.py
python scripts/verify-stone-moss-bows.py --java-pack $javaPack --bedrock-pack $bedrockPack
$ids = (Get-Content -Raw item-models.json | ConvertFrom-Json).items.id | Where-Object { $_ -like 'stone_moss_*' }
python scripts/generate-pixel-item-assets.py --check @ids
```

| 配布パック | アーカイブ内のファイル数 | SHA-256 |
|---|---:|---|
| [Java ZIP](../../dist/AstralRecordResourcePack.zip) | 2,217 | `be07ed618107f71da1d1e3373a53bd45ab3642b8df47d5e7835cfb14441693b8` |
| [統合版 MCPACK](../../dist/AstralRecordResourcePack.mcpack) | 2,149 | `f93d32c7cd8a71891f918dfb79e13e42eab976079e62c2649ed41e9bdb44d634` |

画像の再生成にはPillowとNumPyを使う。以下の環境変数は手元の検証環境に合わせる。`MC_JAVA_12111` は1.21.11の公式client.jar、`MC_BEDROCK_VANILLA` は統合版の `data/resource_packs/vanilla`、`AR_CLIENT_FIXTURE` は既存の `client-proof-stable.py` と `client-agent.jar` を含むWindows用隔離フィクスチャを指す。

```powershell
$review = 'blockbench/stone-moss-review'
python "$review/render_models.py" $javaPack $review --pilot
python "$review/render_models.py" $javaPack $review --bedrock $bedrockPack --client-jar $env:MC_JAVA_12111
python "$review/slots.py" --bedrock-vanilla $env:MC_BEDROCK_VANILLA
$session = Join-Path $env:TEMP ('stone-moss-client-' + [guid]::NewGuid())
python "$review/capture_java.py" $javaPack $env:AR_CLIENT_FIXTURE $session
python "$review/compose_client.py" $javaPack "$session/right" "$session/left" $review --originals 'dist/stone-moss-java-1.21.11.zip'
```
