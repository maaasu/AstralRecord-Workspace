# Mob render images

このディレクトリは、本人専用討伐モブ図鑑に表示する Minecraft Java Edition のバニラMob外観PNGです。

## 作成方法と出典

- 作成日: 2026-09-16
- 作成元: ローカルの正規 Minecraft Java Edition 26.1 クライアントデータ
- レンダリング: [minecraft-library/asset-renderer](https://github.com/minecraft-library/asset-renderer) の `entityRender3D`（Apache License 2.0）。このライブラリはクライアントJAR由来アセットを同梱せず、ローカルでレンダリングします。
- Mob画像は Mojang Studios / Microsoft の著作物に由来します。サイト上の利用は [Minecraft Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines) に従います。

`mob-viewer.mjs` は固定の許可リストから `mobId` の画像、`EntityType` の画像の順に解決します。画像を読み込めない場合は次の候補を試し、候補が尽きたら画像なしラベルを表示します。

## 装備反映画像（`id/`）

- 描画日 2026-12-02
- クライアント Minecraft Java Edition 26.1。Mojang の Piston API から取得したクライアント JAR をローカルキャッシュに保存。
- 描画ツール `C:/AstralRecord-Worktrees/.tools/mob-equipment-render/`。JDK 21、Gradle 9.4.1、[asset-renderer の固定リビジョン](https://github.com/minecraft-library/asset-renderer/tree/8c094de29ca18fab5e091880a7ba91547f29a9d6) を使用。
- `collect.py` が敵・ボスの YAML から図鑑の標準レベル（表示可能な最小レベル、レベル別定義がなければ共通定義）の装備を集計します。`BestiaryRender` がバニラの装備モデル・防具の装飾・頭に装備したブロックを描画し、バニラのアイソメトリック構図で 512 × 512 の透過 PNG を出力します。
- 手持ちアイテムは装備欄に表示します。選択レベルの装備が標準レベルと異なる場合は、エンティティ種別の画像に切り替えます。

対象の12体は次のとおりです。

```text
charon_ferryman
copper_coven_bramble_guard
eriva_camouflage_zombie
eriva_reed_archer
flower_archer_skeleton
manor_bough_archer
manor_thorn_guard
mine_bell_knocker
moss_tomb_moss_rusher
purple_tree_melza
purple_tree_velg
witch_forest_bramble_scarecrow
```
