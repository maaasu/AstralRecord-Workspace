# Mob 設計

## 役割

Mob は、戦闘対象、案内役、商業・機能提供者など、ワールド上で行動する存在の共通定義です。種別ごとの固有方針は [通常敵](46-enemy.md)・[ボス](44-boss.md)・[NPC](49-npc.md) を参照します。

## 設計方針

- 戦闘・非戦闘の役割を明確にし、不要な能力を持たせません。HP・攻撃・防御・行動阻害を同時に高くして役割のない長期戦にしません。
- Mob スキル ID は `mob_` 接頭辞とし、プレイヤー用スキルと混在させません。固有行動のロジックは Minestom の実行処理へ置き、YAML には発動距離・クールダウン・詠唱時間と少数の数値パラメーターのみを置きます。
- 使用可能なステータス ID は共有カタログ（[v1.status_types.yml](../../75.shared.status/v1.status_types.yml)）から選びます。
- ドロップの `luckAffected` は特別な設計理由がない限り `true` とし、`false` にする場合は個別定義へ理由を残します。

## 防衛戦への参加

- `ENEMY` の共通定義に `defenseEligible: true` を明示した Mob のみを防衛戦の敵候補とします（`BOSS` / `NPC` には指定不可）。
- このフラグは防衛戦の候補選択のみに使い、通常の AI・ドロップ・スポーンの意味を変えません。

## アイコンの指定

- `ENEMY` / `BOSS` は討伐記録で使う頭をマスターにも指定します。
- バニラの頭は `icon` に Material 名を指定します（例: `SKELETON_SKULL`、`DRAGON_HEAD`）。
- リソースパックの頭は `iconModel` に [GUI 台帳](../../../50_resourcepack/gui-icons.json) の `mob_head_*` 役割名を指定し、`icon` にはプレビュー用の代替素材を指定できます。
- 独自のプレイヤーヘッドは `icon: PLAYER_HEAD` と公式テクスチャの `iconTexture` を指定します。
- `levels[]` は共通定義を継承し、特定レベルで頭を変える場合のみ上書きします。`NPC` は機能・用途を示すアイコンを指定します。

## 高レベルダンジョンのシールドブレイク

- `recommendedLevel` が 7 以上のダンジョンで出現する `ENEMY` / `BOSS` は、実際に出現する Mob レベルにおける標準ソードマン構成（無強化の同レベル帯盾を1つ装備、スキルツリーの `MAX_SHIELD` 未取得）の最大 `MAX_SHIELD` を基準に、`SHIELD_BREAK` を定義します。
- 通常敵は直接攻撃1回で最大シールドのおおむね半分を削る値を初期目安とし、ボスは命中回数・多段スキル・ギミックを含めて同等以上の圧力になるよう調整します。
- 基準に使うのはダンジョン推奨レベルではなく実際に出現する Mob レベルとし、基準装備や攻撃ローテーションを見直した際は再計算します。

## progression

プレイヤーが標準的に遭遇し、対処する段階を記載します。loot・quest・spawner はこの値を基準に接続します。

## 正本参照

- YAML スキーマ: [docs.mob.YAMLスキーマ定義.md](../../40.features.mob/docs.mob.YAMLスキーマ定義.md)
- 個別 Mob YAML: [`40.features.mob/`](../../40.features.mob/)
- ステータス: [v1.status_types.yml](../../75.shared.status/v1.status_types.yml)
- Minestom 実装: [feature/mob](../../../05_minestom/src/main/java/dev/astralrecord/server/feature/mob)
