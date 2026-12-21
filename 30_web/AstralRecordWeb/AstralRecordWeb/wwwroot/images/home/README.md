# ホームのクラス・スキルツリー画像

ホーム画面で使用するクラスビジュアルおよびスキルツリー俯瞰画像を配置するディレクトリです。

## 権利・出典

- キャラクター画像は Mojang Studios / Microsoft の Minecraft Java Edition 既定スキン・防具テクスチャ（[Minecraft Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines) 準拠）と、AstralRecord の Java リソースパック（`50_resourcepack/item-models.json` および武器モデル・テクスチャ）を組み合わせてローカルレンダリングします。
- スキルツリー画像は `40_filebase/35.features.skilltree/structures/astral.json`、`nodes/*.json`、`wwwroot/images/minecraft/` のアイコンから生成します。

## クラス画像の構成と再生成方針

| クラス | 既定スキン | 武器モデル | 防具 | ポーズ |
|:--|:--|:--|:--|:--|
| ソードマン | Steve（wide） | `nox_sword`（CMD 21001） | 鉄のチェストプレート | 踏み込みながら右手の剣を振りかぶる |
| ハンター | Efe（wide） | `nox_bow_pull_2`（CMD 21002） | なし | 左手で弓を持ち、右手で弦を引く |
| メイジ | Makena（wide） | `nox_staff`（CMD 21003） | なし | 右手で杖を掲げ、左腕を前に伸ばす |

- **クラス画像**: クライアント JAR と `50_resourcepack/item-models.json` の握り位置を使って斜め前から見上げる構図で描画し、最近傍法でサンプリング・縮小して透過 WebP（1024px / 512px、品質 86）を出力します。
- **スキルツリー画像**: X・Z 平面へ投影してルート中心の 16:9 で切り出し（丸＝PP、角＝CP、金線＝接続、ノード名非表示、外周暗めフェード）、WebP（1600×900 / 800×450）を出力します。
