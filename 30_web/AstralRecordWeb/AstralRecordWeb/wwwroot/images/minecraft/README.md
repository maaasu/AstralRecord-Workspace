# Minecraft Material icons

Web スキルツリーと討伐モブ図鑑で使う Minecraft Material の PNG アイコンを配置するディレクトリです。ファイル名は小文字の Minecraft Material ID とします。

## 権利・出典

- 画像は Mojang Studios / Microsoft の著作物に由来し、[Minecraft Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines) に従って利用します。
- 入手経路は [MC Icons API](https://mc-icons.com/api)（`https://mc-icons.com/download/{material}/thumb`）および正規の Minecraft Java Edition クライアント JAR（アイテム・ブロックテクスチャと `ja_jp.json`）です。
- `chain.png` は Minecraft Java Edition 1.21.9 での `iron_chain` 改名に伴う互換 alias です。

## 再生成・追加方針

- 対象は `40_filebase/35.features.skilltree/nodes/*.json` の `icon` および `40_filebase/40.features.mob/{enemy,boss}/*.yml` の装備 6 スロットで使用する Material です。
- クライアント JAR から生成する場合は、`assets/minecraft/textures/item/<material>.png`（16×16）を最近傍補間で 128×128 へ拡大します。
  - 革防具は既定色 `#A06540` で着色し `_overlay` を重ねます。
  - アイテム用テクスチャがないブロック（`carved_pumpkin` / `moss_block` / `spruce_leaves` / `flowering_azalea` / `end_rod` 等）は `textures/block/` の代表面を使用し、`spruce_leaves` は `#619961` で着色します。
- 未配置の Material スロットは Web 側で汎用アイコン「✦」とアイテム名を表示します（防具の装飾は素材名・模様名をテキスト表示）。
