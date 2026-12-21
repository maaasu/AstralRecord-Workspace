# Bundle 設計

## 役割

Bundle は、複数の item または loot table を1回の開封単位としてまとめる item です。

## 設計方針

- 開封目的と主な報酬群を1つに絞ります。
- 直接定義と loot table 参照は、保守する正本が明確になる方法を選びます。
- 進行必須品を低確率の bundle だけに依存させません。
- 開封演出は報酬価値を誤認させない範囲にします。

## 開封時間と使用時演出

- 開封時間は `bundle.openTimeTicks` で tick 単位に指定します。Mob / Boss ドロップ専用は `10 tick`（0.5秒）、その他は原則省略時の既定値 `20 tick`（1秒）を使用します。
- 使用時演出（`bundle.onUse`）は Bundle 本体へ直接定義します（専用の Sound / Particle マスタは設けません）。未指定時はゲームサーバーの既定値（`block.chest.open` / `TOTEM_OF_UNDYING`）を適用します。書式はスキーマ定義を参照します。

## progression

最も早い標準入手段階を基準にし、内容物は同値から `+1` を基本とします。

## 正本参照

- YAML スキーマ: [docs.bundle.YAMLスキーマ定義.md](../../10.features.item/50.bundle/docs.bundle.YAMLスキーマ定義.md)
- 個別 Bundle YAML: [`10.features.item/50.bundle/`](../../10.features.item/50.bundle/)
