# NPC YAML スキーマ定義

NPC 用の filebase YAML 定義です。

共通キーの `schemaVersion`, `id`, `type`, `category`, `name`, `entityType`, `baseStats`, `equipment`, `ai.idle` は
[../docs.mob.YAMLスキーマ定義.md](../docs.mob.YAMLスキーマ定義.md) を参照してください。

NPC は戦闘を行わないため、`ai.targeting`, `ai.combat`, `drops` は定義しません。

`entityType` には Bukkit EntityType に加えて Bukkit block Material（例: `BARREL`, `ANVIL`）を指定できます。
block Material の場合は `Interaction` entity を当たり判定に、`BlockDisplay` を見た目に使う構成で表示し、通常 NPC と同じ display text、ambient particle、左クリック/右クリック interaction を扱います。
配置座標は block NPC の中心として扱います。block Material NPC の pitch は `0` として扱います。`CHEST` / `TRAPPED_CHEST` / `ENDER_CHEST` は BlockDisplay で描画されないため、表示用には `ItemDisplay` を使い、指定されたチェスト系 Material の見た目を維持します。

補足:

- block Material NPC は `Interaction` entity を当たり判定に、`BlockDisplay` を見た目に使います。
- 配置座標は block NPC の中心として扱います。
- block Material NPC の pitch は `0` として扱います。

---

## スキーマ定義

| キー | 型 | 必須 | 説明 |
|:--|:--|:--:|:--|
| `damageImmune` | Boolean | 推奨 | `true` を推奨。プレイヤーや環境ダメージを受けない NPC として扱う |
| `interactions.leftClick` | Action[] | - | 左クリック時に順番に実行するアクション |
| `interactions.rightClick` | Action[] | - | 右クリック時に順番に実行するアクション |

### Action

| キー | 型 | 必須 | 説明 |
|:--|:--|:--:|:--|
| `id` | String | yes | アクション ID。現在は `message` / `gui` / `command` / `restore_status` をサポート |
| `params` | Map<String, String> | - | アクションごとの追加パラメータ |

### サポートされるアクション

| `id` | `params` | 説明 |
|:--|:--|:--|
| `message` | `message` | チャットメッセージを送信する |
| `gui` | `type`, `shopId` | GUI を開く。`SHOP` は `shopId` 必須で、`access: NPC_ONLY` のショップもこの導線から開ける。`SELL` は売却 GUI、`CLASS` は職業選択 GUI、`STORAGE` はストレージ GUI、`CURRENCY_EXCHANGE` は Plugin 組み込み通貨だけを扱う専用両替 GUI、`MARKET` はプレイヤー間の Gold 建てマーケット GUI、`LOGIN_BONUS` はログインボーナス GUI、`SKILL_FORGET` は習得済みスキルの忘却 GUI、`PARTY_BOARD` は現在のサーバーで公開中のパーティー掲示板 GUI、`REBIRTH` は転生 GUI、`PET_CENTER` はペットの孵化・配合・施設復活 GUI |
| `command` | `command` | プレイヤーとしてコマンドを実行する。先頭の `/` はあってもなくてもよい |
| `restore_status` | （なし） | 現在の HP / MP / ENG / Shield を最大値まで回復する。回復阻害中も実行する |

`PET_CENTER` はペットマスターの `rules.facilityId` と一致するNPCから開きます。ペット操作時も施設へのアクセスを確認し、一般のペット一覧から施設機能を直接実行しません。

---

## 配置運用

NPC YAML はテンプレート定義のみを管理します。配置座標の保存先は、local モードではプラグインのデータフォルダにある `npc_locations.yml`、API モードでは配置 API です。

- 配置コマンド: `/npc place <npcId> [x y z]`（`/mob npc place` の短縮）。local モードと、更新キーを設定した Dev API モードで使用できます。
- 座標変更: 既存配置を削除して再配置
- 一括読込: local モードではワールド読込後に `npc_locations.yml` から復元し、API モードでは `/worldplacements reload` で再取得

---

## YAML 例

### 職業案内 NPC

```yaml
schemaVersion: 1
id: class_guide
type: MOB
category: NPC
name: "&b職業案内人ミラ"
title: "&7Class Guide"
level: 1
entityType: PLAYER
nameVisible: true
damageImmune: true
icon: BOOK
lore:
  - "&7職業の特徴と転向条件を案内する。"
  - "&7右クリックで職業選択 GUI を開ける。"
tags:
  - npc
  - class_guide

baseStats:
  - status: MAX_HEALTH
    value: 100
  - status: MOVEMENT_SPEED
    value: 0

ai:
  idle:
    behavior: STATIONARY

interactions:
  leftClick:
    - id: message
      params:
        message: "&b職業案内人ミラ&7: 進みたい道を選んでみて。"
  rightClick:
    - id: gui
      params:
        type: CLASS
```

### 装備商人 NPC

```yaml
schemaVersion: 1
id: equipment_merchant
type: MOB
category: NPC
name: "&6装備商人ダレン"
title: "&7Starter Equipment"
level: 1
entityType: PLAYER
nameVisible: true
damageImmune: true
icon: EMERALD
lore:
  - "&7旅立ちに必要な初期装備を扱う商人。"
tags:
  - npc
  - shop

baseStats:
  - status: MAX_HEALTH
    value: 100
  - status: MOVEMENT_SPEED
    value: 0

ai:
  idle:
    behavior: STATIONARY

interactions:
  rightClick:
    - id: gui
      params:
        type: SHOP
        shopId: armor_shop
```
