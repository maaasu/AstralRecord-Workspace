# Dungeon 設計

## 役割

Dungeon は、入場条件、道中、節目、ボス、報酬、退出条件を一連の攻略単位として束ねます。生成・入場演出・進行・報酬・退出のランタイム処理は Minestom の `feature/challenge` 実装を、個別ダンジョンの報酬数値や構成は各ダンジョン YAML を正本とします。

## 設計方針

- 想定人数、所要時間、失敗条件、再挑戦条件、主な報酬を定めます。道中とボスには事前準備した装備・消耗品・スキルを試す役割を持たせます。
- ダンジョン外の進行必須品を極端な低確率報酬や未受取破棄のリスク（クリア報酬の受取期限は30秒）だけに依存させません。
- 生成規模は `144×144` ブロック・10〜12部屋を標準基準とし、テーマや攻略意図で変える場合は個別定義で根拠を説明できる範囲に留めます。個別調整が不要な項目はサーバー既定値を利用します。
- `recommendedLevel` は受付に表示する推奨プレイヤーレベルであり、設計メタデータの `progression` や Mob の実レベルと混同しません。
- `clearRewards` は踏破時点でダンジョン内にいる参加者ごとに独立抽選します。実報酬画面には確率を表示せず、設定確率の閲覧はカルトグラフのアーカイブに限定します。
- 固有防具の構成・製作必要数・個体ごとのステータス付与は [ダンジョン固有防具](16-equipment.md#ダンジョン固有防具) に従います。

## 共通クリア報酬

各ダンジョンの踏破報酬には、個別クリア報酬に加えて [共通クリア報酬テーブル](../../80.shared.loot/table/v1.dungeon_common_clear_rewards.yml) を適用します。抽選候補・数量・確率の正本は同テーブル YAML とします。
また、`encounter.normalMobPool` / `encounter.eliteMobPool` の直接ドロップ（`drops.items`）のうち、`clearRewards` に未指定のアイテムは自動でクリア報酬にも抽選対象として補完され、カルトグラフのアーカイブ一覧にも反映されます（`normalMobPool` の設定を優先し、同一プール内で重複するアイテムは高確率側・同率時は少量側を採用、`drops.lootTable` は重複防止のため対象外）。

## progression

標準攻略段階を記載します。準備コンテンツは `P-1`〜`P`、道中とボスは `P`、更新報酬は `P`〜`P+1` を基準にします。

## 正本参照

- YAML スキーマ: [docs.dungeon.YAMLスキーマ定義.md](../../65.features.dungeon/docs.dungeon.YAMLスキーマ定義.md)
- 個別ダンジョン YAML: [`65.features.dungeon/`](../../65.features.dungeon/)
- 共通クリア報酬: [v1.dungeon_common_clear_rewards.yml](../../80.shared.loot/table/v1.dungeon_common_clear_rewards.yml)
- Minestom 実装: [feature/challenge](../../../05_minestom/src/main/java/dev/astralrecord/server/feature/challenge)
