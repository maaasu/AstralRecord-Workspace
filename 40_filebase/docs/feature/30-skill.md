# Skill 設計

## 役割

Skill は、プレイヤーまたは Mob が実行する能動・受動能力を定義します。個別スキルの倍率・条件・演出・解放ノードは各スキル YAML と Minestom 実行スクリプトを正本とします。

## 設計方針

- 1スキルにつき、攻撃・防御・移動・回復・補助の主目的を1つ定めます。
- 発動条件、対象、コスト、クールダウン、効果範囲を組み合わせて強さを制御し、職業や装備の弱点を無条件で消す効果は避けます。
- プレイヤー向け職業スキルの ID は職業または共有職系の接頭辞（例: 共用弓技の `archer_`）＋ lowercase snake_case とし、`implementationId` と一致させます。
- リソース種別・消費量・クールダウン・詠唱時間などの共通値は top-level に定義し、`params` は実装固有の拡張が必要な場合のみ使用します。
- 当たり判定、倍率、状態異常、演出は Minestom のスキル実行処理へ定義し、YAML に既定値を重複させません。プレイヤーの判断に必要な効果値は `description` / `lore` と実装を同期します。
- 攻撃演出は当たり判定の形と発生時刻が読み取れる輪郭を優先し、持続パーティクルを常時大量に表示しません。
- スキルジェムアイテムは生成しません。初回習得・レベルアップの消費素材は `learnRequiredItems` / `levelUpRequiredItems` で通常アイテムを参照し、未指定時は無条件とします。
- レベル差分は `levels` に前レベルからの増分で定義し、ステータス補正は共有カタログの既知 ID のみ使用します。最大レベルは `maxLevel` を正本とします。
- `sigilSlotsByLevel` でレベル別シジル枠数を定義します。装着可能対象はシジル側の `targetScope`（`ALL` / `TAG` / `SKILL`）で定義し、スキル側の `allowedSigilIds` は後方互換用途のみとします。
- 新規作成・修正するプレイヤーの発動スキルには `requiredStatuses`（必要能力値）を定義します。基準は [必要能力値](../../../00_docs/20_ゲームデザイン設計書/03-装備ステータス基準.html#required-statuses) に従います。

## 表示文と lore の使い分け

- `description` はスキルの主目的を伝える抽象的な一文（目安40文字以内）に絞り、具体的な数値・条件・対象数・消費・クールダウンは書きません。
- 効果の詳細、条件、対象、数値、状態異常、発動・中断条件は `lore` へ記載し、変動値・共通値はプレースホルダーで参照して固定値を複製しません。
- Mob 用など詳細説明が不要な定義は短い `description` のみでも構いません。プレイヤー向け説明の書式と RPG としての確認項目は [Skill YAML スキーマ定義](../../30.features.skill/docs.skill.YAMLスキーマ定義.md) を正本とします。

## スキルマネージャーでの表示

- 使用許可（クラス `usableSkills`・スキルツリー・スキルブック）と、素材を消費して作成・強化する習得済み個体は分離して扱います。
- 使える・使えない・未習得のアイコン表現や画面仕様は [GUIの可否表示](../../../05_minestom/docs/GUIの可否表示.md) および Minestom のスキル実装を正本とします。

## シジル

シジルは `40_filebase/10.features.item/70.sigil/` で定義し、適用範囲をシジル側の3階層（`targetScope`: `ALL` / `TAG` / `SKILL`、`tier`）で管理します（現在は定義なし、全スキルの `allowedSigilIds` は空配列 `[]`）。

- 数値補正は `sigil.modifiers[]` でデータ駆動とし、追尾・分裂などの挙動変化は `sigil.behaviors[]` 経由で TypeScript スキル基盤へ渡します。
- 系統ごとの重複装着禁止（`equipGroupId`）と短縮率上限50%を維持します。装着は `SIGIL_ATTACH` オーブとシジルを消費して行い、**装着後の取り外しは不可**とします（変更はスキル忘却で再習得）。

## progression

標準的に習得・レベルアップ素材を入手できる段階、またはクラス・スキルツリーから使用許可を得る段階を記載します。装備（スキルブック除く）・ルーン・セット効果はスキル使用許可を付与しません。

## 正本参照

- YAML スキーマ: [docs.skill.YAMLスキーマ定義.md](../../30.features.skill/docs.skill.YAMLスキーマ定義.md)
- 個別スキル YAML: [`30.features.skill/`](../../30.features.skill/)
- Minestom 実装・スクリプト: [feature/skill](../../../05_minestom/src/main/java/dev/astralrecord/server/feature/skill)、[`05_minestom/scripts/src/skills/`](../../../05_minestom/scripts/src/skills/)
- GUI 仕様: [GUIの可否表示](../../../05_minestom/docs/GUIの可否表示.md)
