# Skill YAML スキーマ定義

`40_filebase/30.features.skill/v<schemaVersion>.<id>.yml` に配置するスキル定義のスキーマです。

本資料はスキル YAML のカラム仕様・共通制約・説明文の記述規則のみを扱います。スキル設計方針は [Skill 設計](../docs/feature/30-skill.md)、必要能力値の決め方は [必要能力値](../../00_docs/20_ゲームデザイン設計書/03-装備ステータス基準.html#required-statuses)、個別スキルの実装と固有 `params` は `05_minestom/scripts/src/skills/` と各スキル YAML（例: [`v1.adventurer_smash.yml`](v1.adventurer_smash.yml)）を参照してください。

## カラム定義

### 基本・表示

| キー | 型 | 必須 | 既定値 | 説明 |
| --- | --- | --- | --- | --- |
| `schemaVersion` | Integer | 必須 | - | スキーマ版。現在は `1` |
| `id` | String | 必須 | - | スキル ID（小文字 snake_case）。ファイル名の `<id>` と一致させる |
| `type` | String | 必須 | - | `SKILL` 固定 |
| `implementationId` | String | 必須 | - | 実行処理の実装 ID。対応するスキル実装の ID と一致させる |
| `name` | String | 必須 | - | 表示名。`&` カラーコードを使用可能 |
| `description` | String | 任意 | `null` | `&8【概要】 &7` で始める主目的の一文（本文は目安40文字以内） |
| `icon` | String | 任意 | `null` | Minecraft の Material 名 |
| `iconTexture` | String | 任意 | `null` | `icon: PLAYER_HEAD` 時のみ適用する Base64 の `textures` 値。公式 texture URL に限定 |
| `lore` | List<String> | 任意 | `[]` | 効果詳細の説明行。1行1要素を基本とし、共通書式に従う |
| `conditionalLore` | List | 任意 | `[]` | 指定スキルの使用許可を持つ閲覧者にのみ追加表示する説明行 |
| `conditionalLore[].requiredSkillId` | String | 必須 | - | 表示条件となる `skill:` 接頭辞付きスキル参照 |
| `conditionalLore[].lines` | List<String> | 任意 | `[]` | 条件を満たした閲覧者へ追加表示する説明行。`lore` と同じ書式を使う |

### 発動・コスト・条件

| キー | 型 | 必須 | 既定値 | 説明 |
| --- | --- | --- | --- | --- |
| `cooldownTicks` | Long | 任意 | `0` | 基礎クールダウン（tick、20 tick = 1秒） |
| `cooldownId` | String | 任意 | `id` | 同一プレイヤー内でクールダウンを共有するグループ ID。空文字不可 |
| `resourceType` | String | 任意 | `MANA` | 主消費リソース種別。`MANA` / `ENERGY` / `GUARD` |
| `resourceCost` | Double | 任意 | `0` | `resourceType` で指定したリソースの消費量（0以上） |
| `manaCost` | Double | 任意 | `0` | 旧定義互換用の MP 消費量。`resourceType: ENERGY` と正数を併記した場合のみ副 MP 消費として同時消費 |
| `castTimeTicks` | Long | 任意 | `0` | 基礎詠唱時間（tick） |
| `requiredLevel` | Integer | 任意 | `1` | 必要レベル |
| `requiredStatuses[]` | List<Object> | 任意 | `[]` | 発動に必要な基本能力値一覧。パッシブスキルには指定不可 |
| `requiredStatuses[].status` | String | 必須 | - | `75.shared.status` の `PRIMARY` 分類 ID。重複指定不可 |
| `requiredStatuses[].value` | Number | 必須 | - | 発動に必要な下限値（有限の正数） |
| `onCast` | Map | 任意 | `null` | 発動時演出設定 |
| `onCast.sound` | String | 任意 | `null` | 発動時に再生する sound key |

### パッシブ・レベル成長・シジル・習得素材

| キー | 型 | 必須 | 既定値 | 説明 |
| --- | --- | --- | --- | --- |
| `passive` | Map | 任意 | `null` | パッシブ設定。省略または `null` の場合はアクティブスキル扱い |
| `passive.bindRequired` | Boolean | 任意 | `true` | `true` はパッシブ枠へのバインド必須、`false` は所持のみで常時有効 |
| `maxLevel` | Integer | 任意 | `1` | 習得済み個体の最大レベル（1以上） |
| `levels[]` | List | 任意 | `[]` | 前レベルからの加算差分（Lv.2〜現在レベルを累積加算）。`maxLevel` が2以上なら Lv.2〜`maxLevel` を重複なく定義 |
| `levels[].level` | Integer | 必須 | - | 差分を適用する到達レベル（2〜`maxLevel`） |
| `levels[].cooldownTicksDelta` | Long | 任意 | `0` | 基礎クールダウンへの加算 tick |
| `levels[].resourceCostDelta` | Double | 任意 | `0` | 基礎消費量への加算量（有限数） |
| `levels[].castTimeTicksDelta` | Long | 任意 | `0` | 基礎詠唱時間への加算 tick |
| `levels[].paramDeltas` | Map<String, Double> | 任意 | `{}` | 数値 `params` への加算差分。配列要素は `damageRatios[0]` のように index 指定 |
| `levels[].statusModifiers[]` | List | 任意 | `[]` | このスキルの計算中のみ加算するステータス補正 |
| `levels[].statusModifiers[].status` | String | 必須 | - | `75.shared.status` の既知ステータス ID |
| `levels[].statusModifiers[].value` | Double | 必須 | - | 補正値（有限数） |
| `sigilSlotsByLevel[]` | List | 任意 | `[]` | 指定レベル以降のシジル装着枠数。現在レベル以下で最大の定義を採用（重複不可・非減少） |
| `sigilSlotsByLevel[].level` | Integer | 必須 | - | 枠数を解放するレベル（1〜`maxLevel`） |
| `sigilSlotsByLevel[].slots` | Integer | 必須 | - | 装着可能枠数（0以上） |
| `allowedSigilIds` | List<String> | 任意 | `[]` | 後方互換用。新規シジルの装着可否はシジル側の `targetScope` / `requiredTags` / `targetSkillIds` で定義する（重複・空文字不可） |
| `learnRequiredItems[]` | List | 任意 | `[]` | 初回習得時の消費アイテム一覧。空なら無条件習得 |
| `learnRequiredItems[].itemId` | String | 必須 | - | 消費する有効なアイテム ID |
| `learnRequiredItems[].amount` | Integer | 任意 | `1` | 消費個数（1以上） |
| `levelUpRequiredItems[]` | List | 任意 | `[]` | レベルアップ時の消費アイテム一覧。空なら無条件強化 |
| `levelUpRequiredItems[].itemId` | String | 必須 | - | 消費する有効なアイテム ID |
| `levelUpRequiredItems[].amount` | Integer | 任意 | `1` | 消費個数（1以上） |

### 拡張パラメータ・タグ

| キー | 型 | 必須 | 既定値 | 説明 |
| --- | --- | --- | --- | --- |
| `params` | Map<String, Any> | 任意 | `{}` | 実装固有の実効値。リソース・CD・詠唱時間などの共通項目は重複定義しない |
| `tags` | List<String> | 任意 | `[]` | `76.shared.tag/v1.tags.yml` の `SKILL` 対象タグ ID |

## 共通制約

- **リソース消費**: 主消費は `resourceType` / `resourceCost` に定義します。`resourceType: ENERGY` に正の `manaCost` を併記した場合のみ、主 ENG と副 MP を同時に検証・消費します。`MANA` / `ENERGY` は各消費軽減が適用され、`GUARD` は消費軽減の対象外です。
- **必要能力値**: `requiredStatuses` には `PRIMARY` 分類の能力値のみ指定できます。装備・バフを含む現在値で発動時と詠唱完了時に判定し、不足時は発動を中止します（習得・強化・バインドは可能）。パッシブスキルへの指定は読み込みエラーになります。
- **`params` の役割**: 実装と説明文で共有する可変値のみを置きます。各キーの意味・必須条件・値域は `implementationId` に対応する実装側を正本とし、固定値の重複や共通項目の再定義を行いません。配列はヒット順などで値が異なる場合のみ使い、同倍率の複数ヒットは倍率と回数を別キーで定義します。

## 説明文プレースホルダー

`description`、`lore`、`conditionalLore[].lines` では、レベル差分と有効シジルを反映した解決済み値（`params` および一部の共通項目）をプレースホルダーで参照できます。可変数値は固定値を直書きせずプレースホルダーを使います。

| 記法 | 内容 |
| --- | --- |
| `{skill.<param>}` | 解決済み `params` の値を自動整形して表示 |
| `{skill.<param>:percent}` | 倍率を100倍して表示（例: `1.25` → `125`） |
| `{skill.<param>:seconds}` | tick 値を20で割って秒表示 |
| `{skill.<param>:integer}` | 四捨五入した整数で表示 |
| `{skill.<param>[0]:percent}` | 数値配列の指定要素を表示 |
| `{skill.<param>:percent}`（配列） | 数値配列の全要素を ` / ` 区切りで表示 |
| `{skill.name}` | 色コードを除いたスキル表示名 |
| `{skill.cooldownTicks:seconds}` | 解決済みクールダウンを秒表示 |
| `{skill.level}` / `{skill.maxLevel}` | 習得レベル・最大レベル |
| `{skill.skillDamageIncrease}` | レベル・シジル由来の `SKILL_DAMAGE_INCREASE` 合計 |
| `{skill.effectiveDamageRatio:percent}` | `damageRatio × (1 + skillDamageIncrease / 100)` |
| `{skill.effectiveChainDamageRatio:percent}` | `chainDamageRatio × (1 + skillDamageIncrease / 100)` |
| `{skill.effectiveDamageRatios:percent}` | `damageRatios` 各要素へ同じ補正を適用した配列 |

- 数値プレースホルダー（数値配列を含む）は表示処理側で黄色＋太字にします。文字列は本文の色・装飾を引き継ぎます。
- 数値は小数第2位を四捨五入して小数第1位まで表示し、末尾の `0` は省略します（例: `120.75` → `120.8`、`120.0` → `120`）。
- 未定義のプレースホルダーは `?` で表示されるため、検証スクリプトで事前に修正します。

## スキル説明の共通書式

すべてのスキル種別（アクティブ・パッシブ・通常攻撃変更・Mob 用等）と `conditionalLore[].lines` に共通書式を適用します。概要と詳細の区切りや性能欄（消費・CD・詠唱）は共通表示処理が自動付与するため、`lore` にコストやクールダウンの結合行を書かないでください。

| 内容 | 書式・色 |
| --- | --- |
| 概要（`description`） | `&8【概要】 &7` に続けて主目的を簡潔な一文で記載（本文は色変更しない） |
| 効果、攻撃、参照、範囲、対象、移動、持続 | `&b【分類】 &f`（水色ラベル＋白い本文） |
| 回復、防御、強化 | `&a【分類】 &f`（緑ラベル＋白い本文） |
| 状態、弱体 | `&d【分類】 &f`（紫ラベル＋白い本文） |
| 条件、継承、制限 | `&6【分類】 &f`（橙ラベル＋白い本文） |
| 参照能力値・ダメージ属性 | 本文中で `&b魔法攻撃力&f`、`&b氷属性&f` のように強調 |
| 状態異常・弱体の名称 | 本文中で `&d凍結&f`、`&d感電&f` のように強調 |
| 回復・防御系リソース | 本文中で `&a回復&f`、`&aシールド&f` のように強調 |
| 可変数値 | `{skill.…}` のみ記載（`&e`・`&l` は直書きしない） |

- 分類名は上表の語を使い、1行1要素を基本とします。複数種類の効果が混ざる場合は行を分けるか、全体に合う `【効果】` を使います。
- 本文中の強調は直後に `&f` で白へ戻します。数値の黄色・太字は共通表示処理へ任せます。

```yaml
description: "&8【概要】 &7氷球を放ち、着弾地点を氷晶で砕く魔法。"
lore:
  - "&b【範囲】 &f射程{skill.range}mの氷球を放つ。"
  - "&b【攻撃】 &f半径{skill.radius}mへ&b魔法攻撃力&f{skill.effectiveDamageRatio:percent}%の&b氷属性&fダメージ。"
  - "&d【状態】 &f{skill.freezeChance}%で{skill.freezeDurationTicks:seconds}秒間&d凍結&fさせる。"
```

## RPGのスキル説明としての確認

- 概要だけで技の役割が分かり、詳細から対象・範囲・参照能力値・倍率・属性・状態異常・持続・発動条件を過不足なく判断できること。
- 跳躍・後退・突進・瞬間移動などの移動を伴う技では、その動作・必要な入力・成否が効果や消費へ与える影響を残すこと。
- 貫通・反射・跳弾・遅延着弾・設置など、技の使い分けに関わる固有効果は短く明記すること。
- 壁貫通の内部判定、弾速や重力、描画・粒子・音などの実装都合を説明文へ持ち込まないこと（必要な実装情報はコメントや実装側へ置く）。
- プレイヤーが判断に使う時間は `:seconds` で秒表示し、状態名や参照式は実装の意味を推測で変えないこと。
- 無効条件・再使用条件・重複上限・中断・追加消費など判断に必要な制約は残し、重複表現や演出だけの記述は省くこと。

作成・修正後は `.codex/skills/astralrecord-skill-author/scripts/validate_skill_descriptions.py` で書式・プレースホルダー・実装用語の混入を確認します。
