# quest YAML スキーマ定義

クエスト単体のマスター定義です。設計方針は [Quest 設計](../docs/feature/51-quest.md) を参照してください。

## スキーマ定義

| Field | Type | Required | Description |
|:---|:---|:---|:---|
| `schemaVersion` | number | yes | スキーマ版（初期値は `1`） |
| `id` | string | yes | クエスト ID |
| `type` | string | yes | `QUEST` |
| `name` | string | yes | GUI 表示名（カラーコード可） |
| `description` | string[] | no | GUI lore 表示用説明 |
| `icon` | string | no | Minecraft `Material` 名（未指定は `PAPER`） |
| `repeat.mode` | string | yes | `ONCE` / `REPEATABLE` / `COOLDOWN` |
| `repeat.cooldownSeconds` | number | no | `COOLDOWN` の再受領待機秒（完了・報酬受取時から開始） |
| `completion.mode` | string | yes | `AUTO` / `NPC` |
| `completion.turnInNpcId` | ref | no | 報告先 NPC（未指定時は受領元 NPC） |
| `objectives` | object[] | yes | 目標一覧（`KILL_MOB` / `GATHERING`） |
| `acceptRequirements.items` | object[] | no | 受領に必要なアイテム |
| `rewards.exp` | number | no | アカウント・クラス EXP |
| `rewards.gold` | number | no | Gold 通貨 |
| `rewards.items` | object[] | no | 報酬アイテム |

### objectives

| Field | Type | Required | Description |
|:---|:---|:---|:---|
| `id` | string | yes | クエスト内の目標 ID |
| `type` | string | yes | `KILL_MOB` / `GATHERING` |
| `targetId` | ref | yes | mob または gathering ID |
| `level` | number | no | `KILL_MOB` 時の対象 Mob レベル（未指定時は全レベル一致） |
| `label` | string | no | GUI 表示名 |
| `amount` | number | yes | 必要数 |

### item

| Field | Type | Required | Description |
|:---|:---|:---|:---|
| `itemId` | ref | yes | item ID |
| `category` | string | yes | `material` / `consumable` 等 |
| `amount` | number | yes | 数量 |
| `consume` | boolean | requirementのみ | 受領時に消費する場合 `true` |
