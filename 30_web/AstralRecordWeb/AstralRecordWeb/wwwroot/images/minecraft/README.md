# Minecraft Material icons

このディレクトリは、Webスキルツリーと討伐モブ図鑑で使うBukkit MaterialのPNGアイコンです。ファイル名は小文字のMinecraft Material IDです。

## 対象と取得日

- 対象調査日: 2026-09-16
- 取得対象: `40_filebase/35.features.skilltree/nodes/*.json` にある73種類の `icon`
- 配置済み: 73種類

## 出典

55種類は、Skill Tree Editorの既存キャッシュから2026-09-16にそのままコピーしました。Editorは [MC Icons API](https://mc-icons.com/api) の次のPNG取得経路を使用します。

```text
https://mc-icons.com/download/{material}/thumb
```

キャッシュに無かった次の17種類は、2026-09-16に同じURLからPNGとして取得しました。

```text
comparator, conduit, copper_grate, globe_banner_pattern, iron_axe,
iron_trapdoor, lead, music_disc_tears, netherite_axe, netherite_block,
netherite_chestplate, reinforced_deepslate, respawn_anchor, sea_lantern,
totem_of_undying, warden_spawn_egg, waxed_oxidized_copper_lantern
```

`chain` はMC Iconsの同経路が404でした。Minecraft Java Edition 1.21.9でChain blockがIron Chainへ改名されたことを[公式リリース記事](https://www.minecraft.net/nl-nl/article/minecraft-java-edition-1-21-9)で確認し、2026-09-16に取得した同じMaterialの`iron_chain`画像を`chain.png`として置いています。

```text
https://mc-icons.com/download/iron_chain/thumb
```

既存キャッシュ内ファイルの元のダウンロード日時は記録されていません。このディレクトリへコピーした日は上記のとおりです。画像の変換、合成、別Materialへの置換は行っていません。`chain.png`だけは上記の旧Material名との互換aliasです。

## 討伐モブ図鑑の装備

2026-12-02 に `40_filebase/40.features.mob/{enemy,boss}/*.yml` の共通定義とレベル別定義を調査しました。装備6スロットで使う Material は38種類です。防具の装飾は素材名と模様名をテキストで表示します。

配置済みの9種類は既存のPNGを使用します。

```text
amethyst_shard, blaze_rod, book, bow, clock, iron_axe, iron_sword,
netherite_chestplate, shield
```

残りの29種類は同日に MC Icons API の `/download/{material}/thumb` から取得を試みましたが、すべて HTTP 502 でした。そのため、図鑑の外見描画で取得した正規の Minecraft Java Edition 26.1 クライアント JAR（`C:/AstralRecord-Worktrees/.tools/mob-equipment-render/cache/26.1.jar`、リポジトリ外）から次の方法で作成しました。

- `assets/minecraft/textures/item/<material>.png`（16×16）を最近傍補間で 128×128 に拡大。
- 革防具は既定の革の色 `#A06540` で着色し、`_overlay` テクスチャを重ねる。
- アイテム用テクスチャの無いブロック（`carved_pumpkin`, `moss_block`, `spruce_leaves`, `flowering_azalea`, `end_rod`）は `textures/block/` の代表面を使い、`spruce_leaves` はトウヒの葉の固定色 `#619961` で着色。
- 作成日: 2026-12-02。画像は Mojang Studios / Microsoft の著作物に由来し、[Minecraft Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines) に従って利用します。

アイコンが見つからない Material のスロットには、汎用アイコン「✦」とアイテム名を表示します。

```text
bell, carved_pumpkin, chainmail_boots, chainmail_chestplate, chainmail_helmet,
chainmail_leggings, copper_ingot, diamond_helmet, end_rod, flowering_azalea,
glow_ink_sac, golden_axe, iron_pickaxe, leather_boots, leather_chestplate,
leather_helmet, leather_leggings, moss_block, netherite_boots, netherite_helmet,
netherite_hoe, netherite_leggings, netherite_shovel, soul_lantern, spruce_leaves,
stick, stone_axe, stone_sword, wooden_hoe
```

アイテム名と防具の装飾名は Minecraft Java Edition 26.1 の `ja_jp.json` を参照しています。
