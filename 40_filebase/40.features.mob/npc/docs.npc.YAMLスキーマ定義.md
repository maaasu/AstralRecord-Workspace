# NPC YAML スキーマ定義

非戦闘 Mob（`category: NPC`）の固有項目を定義します。共通項目（`schemaVersion`, `id`, `type`, `category`, `name`, `entityType`, `baseStats`, `equipment`, `ai.idle` 等）は [Mob 共通スキーマ](../docs.mob.YAMLスキーマ定義.md) を参照してください。NPC は非戦闘のため `ai.targeting` / `ai.combat` / `drops` は定義しません。

ブロック型 NPC の表示仕様・配置運用は [NPC 設計](../../docs/feature/49-npc.md) および [ワールド配置データ](../../../60_tool/db/world-placement/README.md)、実例は [`v1.alchemy_merchant.yml`](v1.alchemy_merchant.yml)・[`v1.armor_craftsman.yml`](v1.armor_craftsman.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | 説明 |
|:---|:---|:--:|:---|
| `damageImmune` | Boolean | 推奨 | `true` 推奨。ダメージを受けない NPC として扱う |
| `interactions.leftClick` | Action[] | - | 左クリック時に順次実行するアクション配列 |
| `interactions.rightClick` | Action[] | - | 右クリック時に順次実行するアクション配列 |

### Action

| キー | 型 | 必須 | 説明 |
|:---|:---|:--:|:---|
| `id` | String | yes | アクション ID（`message` / `gui` / `command` / `restore_status`） |
| `params` | Map<String, String> | - | アクション固有パラメータ |

### サポートされるアクション

| `id` | `params` | 説明 |
|:---|:---|:---|
| `message` | `message` | チャットメッセージを送信 |
| `gui` | `type`, `shopId` | 指定 GUI を開く。`type`: `SHOP`（`shopId` 必須、`NPC_ONLY` 可）/ `SELL` / `CLASS` / `STORAGE` / `CURRENCY_EXCHANGE` / `MARKET` / `LOGIN_BONUS` / `SKILL_FORGET` / `PARTY_BOARD` / `REBIRTH` / `PET_CENTER`（Pet マスタ `rules.facilityId` と一致する NPC で使用） |
| `command` | `command` | プレイヤーとしてコマンドを実行（先頭 `/` は任意） |
| `restore_status` | （なし） | HP / MP / ENG / Shield を最大値まで回復 |
