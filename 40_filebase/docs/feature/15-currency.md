# Currency 設計

## 役割

Currency は、交換、通行、討伐証明、アカウント機能解放などに使用する item 形式の通貨・証です。個別通貨の ID・価格・上限値は各通貨 YAML・ショップ YAML・Minestom 実装を正本とします。

## 設計方針

- 入手元と主な消費先（または所持効果の用途）を少なくとも1つずつ成立させます。
- 同じ用途の通貨・証を別名で重複させません。
- 有効期限を設ける場合は、失効日時と交換終了の運用を同時に定めます。
- 寄付等で付与する有償通貨は通常通貨と別 ID で管理し、売却不可・トレード不可・無期限とします。付与は API 経由の個別配送メールで行います。
- ストレージ拡張・遠隔アクセス・スキル枠解放などのシステム用の証は、通貨インベントリに所持している間のみ効果を発揮し、売却不可・トレード不可・非消費とします。
- 通常アイテムと異なる管理挙動は Minestom の実装範囲と照合します。

## progression

最初に標準入手できる段階を基準にします。複数進行帯で使う場合も値を都度変更しません。

## 正本参照

- YAML スキーマ: [docs.currency.YAMLスキーマ定義.md](../../10.features.item/99.currency/docs.currency.YAMLスキーマ定義.md)
- 個別通貨 YAML: [`10.features.item/99.currency/`](../../10.features.item/99.currency/)
- Minestom 実装: [feature/economy](../../../05_minestom/src/main/java/dev/astralrecord/server/feature/economy)
