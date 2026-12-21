# Enchant 設計

## 役割

Enchant は、エンチャントオーブから装備へ付与・上書き・数値再抽選する効果の共通抽選マスタです。装備個体側には抽選候補を持たせず、オーブが `enchantMasterId` で本マスタを参照します。

## 設計方針

- `WEAPON` / `ARMOR` / `ACCESSORY` ごとに候補を分け、各候補に安定した `effectId`・ステータス・補正種別・値幅・正の相対重みを定義します。
- 同一装備に同じ `effectId` は重複しません。全空き枠付与（`FILL_ALL_EMPTY`）が成立するよう、対象装備の標準 `maxSlots` 以上の候補数を用意します。
- アクセサリーの候補は武器・防具の候補を統合しつつ、装備可能数に合わせて FLAT の値幅および SCALAR の 1 を超える増加分を半減する基準とします。
- 無属性のダメージ増加・耐性・耐性上限補正は、火・氷・雷の各属性候補より控えめに配分します。
- `SCALAR` は同一装備上の同一ステータスの `FLAT` 合計（基礎・強化・エンチャント・ルーン合算）に適用します。最終ダメージ倍率のような割合ステータスは `FLAT` のポイント加算とします。
- 上位段階（中級・上級）の候補マスタは、下位段階と `effectId`・ステータス・種別・下限・重みを同期し、上限のみを段階倍率（中級 1.5 倍、上級 2 倍。`SCALAR` は 1 を超える増加分に適用）で拡張します。
- 数値再抽選は未固定の付与済み効果から一様に選び、重みを効果選択に使いません。個別候補の値幅と重みは各 YAML を正本とします。

## progression

共通マスタ自身は入手物ではないため、参照するオーブと対象装備の最も早い標準入手段階を基準にコメントを付けます。

## 正本参照

- YAML スキーマ: [docs.enchant.YAMLスキーマ定義.md](../../12.features.enchant/docs.enchant.YAMLスキーマ定義.md)
- 個別候補 YAML: [`12.features.enchant/`](../../12.features.enchant/)
- 関連スキーマ: [equipment](../../10.features.item/20.equipment/docs.equipment.YAMLスキーマ定義.md)、[orb](../../10.features.item/40.orb/docs.orb.YAMLスキーマ定義.md)
- ステータス: [v1.status_types.yml](../../75.shared.status/v1.status_types.yml)
