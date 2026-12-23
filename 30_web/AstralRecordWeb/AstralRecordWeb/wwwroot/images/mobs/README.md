# Mob render images

本人専用討伐モブ図鑑に表示する Minecraft Java Edition バニラ Mob の外観 PNG を配置するディレクトリです。

## 権利・出典

- Mob 画像は Mojang Studios / Microsoft の著作物に由来し、[Minecraft Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines) に従って利用します。
- 正規の Minecraft Java Edition クライアント JAR の実アセットからローカルレンダリングして生成します（クライアント JAR 由来アセットはリポジトリに含めません）。

## 解決順と再生成方針

- `mob-viewer.mjs` は許可リストから `mobId` 専用画像（`id/`）→ `EntityType` 画像 → 画像なしラベルの順にフォールバック表示します。
- `id/` 配下の装備反映画像は、敵・ボス YAML の標準レベル（表示可能な最小レベル、レベル別定義がない場合は共通定義）の防具・防具装飾・頭装備ブロック・手持ち武器（剣・弓など）を 512×512 のアイソメトリック透過 PNG として出力します。
- 再生成は [RenderBestiaryMobs.java](../../../../../../60_tool/dev/bestiary-mob-render/RenderBestiaryMobs.java) にクライアント JAR パスと本ディレクトリを指定して実行します。
- バニラ装備は外観演出のみのため図鑑に装備アイテム名・ID 欄は設けず、選択レベルの装備が標準レベルと異なる場合は `EntityType` 画像へ切り替えます。
