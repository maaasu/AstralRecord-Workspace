# SkillTree JSON スキーマ定義

スキルツリーのノード定義と配置・接続構造は、`40_filebase/35.features.skilltree/` 配下の JSON を正本とします。

ツリー配置方針・デザイン基準は [SkillTree 設計](../docs/feature/35-skilltree.md)、編集ツールや反映運用は [Master Data Editor README](../../60_tool/master-data-editor/README.md) を参照してください。実例は `nodes/`・`structures/` 配下の既存 JSON を参照してください。

## ディレクトリ構成

```text
35.features.skilltree/
├─ node-id-sequence.json
├─ nodes/<nodeId>.json
├─ structures/<structureId>.json
└─ schemas/
   ├─ node.v1.schema.json
   ├─ node-id-sequence.v1.schema.json
   └─ structure.v1.schema.json
```

- `nodes/`: ノードの表示・解放コスト・効果。
- `structures/`: ノード ID と相対座標・無向接続。
- `schemas/`: JSON Schema Draft 2020-12 による構文検証契約。
- `node-id-sequence.json`: エディタが最後に発行したノード ID の高水位ファイル（ゲームサーバーは読み込まない）。
- `40_filebase/config.yml` の `database[]` には登録せず、ゲームサーバーは API 経由で `nodes/`・`structures/` の JSON を取得する。

## 共通ルール

- UTF-8（BOM なし）・LF・2 スペースインデント・末尾改行ありで保存する。
- 各ファイルは `$schema` でローカルスキーマを明示し、`schemaVersion`（現在は `1`）を保持する。未知バージョンは読み込まない。
- 破壊的変更時は既存スキーマを上書きせず `*.v2.schema.json` を追加する。

## ノード定義（`schemas/node.v1.schema.json`）

| キー | 型 | 必須 | 説明 |
| --- | --- | --- | --- |
| `$schema` | String | 必須 | `../schemas/node.v1.schema.json` |
| `schemaVersion` | Integer | 必須 | 現在は `1` |
| `nodeId` | String | 必須 | 数字のみのノード ID（最大 100 文字）。ファイル名 `<nodeId>.json` と一致 |
| `name` | String | 必須 | 表示名（カラーコード可、空白のみ不可） |
| `icon` | String | 必須 | Minecraft `Material` 名（空白のみ不可） |
| `tags` | List\<String\> | 必須 | [`v1.tags.yml`](../76.shared.tag/v1.tags.yml) の `SKILLTREE_NODE` 対象タグ ID（重複不可） |
| `pointType` | String | 必須 | `CP` または `PP` |
| `pointCost` | Integer | 必須 | 解放コスト（`0` 〜 `2147483647`） |
| `unlockCondition` | Object | 任意 | 表示・有効化条件（`classId` / `playerLevel` の少なくとも一方を指定）。省略時は条件なし |
| `unlockCondition.classId` | String | 任意 | 現在クラスまたは祖先クラスとして必要なクラス ID（1 職のみ） |
| `unlockCondition.playerLevel` | Integer | 任意 | 必要プレイヤーレベル（`1` 以上） |
| `effects` | List\<Effect\> | 必須 | 解放時に有効となる固定効果（空配列可） |
| `statusChoice` | Object | 任意 | 解放時に候補から 1 つ選んで適用する基本能力値補正 |

- `nodeId` は `node-id-sequence.json` から自動採番し（初回 `1000`）、削除済み ID は再利用しない（欠番許容）。
- 職業レベルは `unlockCondition` に定義しない。`classId` は現在クラスと `unlockClassLevel[].class` を再帰的に辿った祖先職に一致する。

### `node-id-sequence.json`（`schemas/node-id-sequence.v1.schema.json`）

| キー | 型 | 必須 | 説明 |
| --- | --- | --- | --- |
| `$schema` | String | 必須 | `./schemas/node-id-sequence.v1.schema.json` |
| `schemaVersion` | Integer | 必須 | 現在は `1` |
| `lastIssuedNodeId` | String | 必須 | 最後に発行した数字のみのノード ID（最大 100 文字） |

### `effects[]`

`type` を識別子とするオブジェクト配列です（旧 `skillIds` / `statuses` は非対応）。

- **スキル効果**: `{ "type": "skill", "skillId": "<skillId>" }`
  - `type`: `skill` 固定、`skillId`: 使用許可するスキル ID（空白のみ不可）。
  - 同一 `unlockCondition.classId`（条件なし同士を含む）内で同じ `skillId` を重複定義不可（`playerLevel` の差だけでは別条件にならない）。
- **ステータス効果**: `{ "type": "status", "status": "<StatusType>", "modifierType": "FLAT" | "SCALAR", "value": <number> }`
  - `status`: [`v1.status_types.yml`](../75.shared.status/v1.status_types.yml) の ID。`SCALAR` は `0.10` = `+10%`。

### `statusChoice`

`statusChoice` 指定時は `effects` を `[]` とします。

| キー | 型 | 必須 | 説明 |
| --- | --- | --- | --- |
| `modifierType` | String | 必須 | `FLAT` 固定 |
| `value` | Number | 必須 | 選択候補に加算する正の数 |
| `options` | List | 必須 | 異なる `status` を 2 件以上指定（先頭は未選択時の既定値） |
| `options[].status` | String | 必須 | 共有ステータスカタログの `PRIMARY` 分類 ID |
| `options[].icon` | String | 必須 | 選択画面・解放後表示に使う Minecraft `Material` 名 |

## 構造定義（`schemas/structure.v1.schema.json`）

| キー | 型 | 必須 | 説明 |
| --- | --- | --- | --- |
| `$schema` | String | 必須 | `../schemas/structure.v1.schema.json` |
| `schemaVersion` | Integer | 必須 | 現在は `1` |
| `structureId` | String | 必須 | ゲームサーバー設定から選択する構造 ID |
| `name` | String | 必須 | エディタ上の表示名（空白のみ不可） |
| `rootNodeId` | String | 必須 | 到達可能性検証の起点ノード ID |
| `nodes` | List\<PlacedNode\> | 必須 | `{ nodeId, x, y, z }` の配列 |
| `edges` | List\<Edge\> | 必須 | `{ sourceNodeId, targetNodeId }` の無向接続配列 |

- `nodes[]` の `x` / `y` / `z` は `-2147483648` 〜 `2147483647` の数値（0.1 ブロック単位）で、サーバー設定の中心座標からの相対座標として扱う。ワールド名・中心座標は構造 JSON に持たない。
- `edges[]` は無向で永続 ID を持たない。小さい `nodeId` を `sourceNodeId`、大きい方を `targetNodeId` に正規化して安定ソートし、逆順重複・自己接続・未配置ノード参照を禁止する。

## 意味検証

JSON Schema に加え、保存前に以下を検証します。

- `nodeId` の重複・ファイル名不一致、および `lastIssuedNodeId` の逆行
- 同一クラス条件内での `skillId` 重複
- `tags[]` の `SKILLTREE_NODE` 対象外・未定義 ID
- 構造内の `nodeId` 重複、自己接続、正規化後の `edge` 重複、未存在 `nodeId` 参照
- `rootNodeId` の未配置、および `rootNodeId` から到達不能な配置済みノード
