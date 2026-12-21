# ゲーム進行フロー YAML スキーマ定義

マスター参照をノードにして攻略や入手の流れを矢印で表す設計図データです。配置先は `v1.<id>.yml`、型・必須項目の正本は [`schemas/game-flow.v1.schema.json`](schemas/game-flow.v1.schema.json) です。ゲームサーバー / API は読み込みません。

図の構成方針・エディタ上の見方は [Game Flow 設計](../docs/feature/95-game_flow.md)、保存範囲と更新手順は [ゲーム進行フローの事前確認と更新](../docs/ゲーム進行フローの事前確認と更新.md)、実例は [`v1.beginner_onboarding.yml`](v1.beginner_onboarding.yml) を参照してください。

## スキーマ定義

| キー | 意味 |
|:---|:---|
| `schemaVersion` | `1` 固定 |
| `type` | `GAME_FLOW` 固定 |
| `id` | ファイル名に含める一意の ID |
| `name` | フローの表示名 |
| `icon` | 他フローからの参照時に使う Minecraft `Material` 名（任意） |
| `description` | フロー全体の目的や前提（任意） |
| `classes` | 対象職業の `class:<id>` 一覧（任意。省略時は全職業） |
| `nodes` | ノード一覧 |
| `nodes[].id` | フロー内で一意なノード ID（英小文字・数字・`_`） |
| `nodes[].ref` | `config.yml` の `referenceResolver` 接頭辞付き参照 ID。ほか `game_flow:<id>` / `progression_preset:<id>` / `currency:gold` / `plugin:login_bonus` / 組み込み通貨 ID も指定可 |
| `nodes[].icon` | ノードの Minecraft `Material` 名（任意。参照先アイコンより優先） |
| `nodes[].role` | 参照なしの進行操作ノードに `action` を指定（`ref` と `role` の両方を省略するとメモ／付箋） |
| `nodes[].label` | 操作・メモの表示名、または参照ノードの表示名上書き（`ref` と `label` のいずれか必須） |
| `nodes[].note` | 目的・条件・周回数などの補足（任意） |
| `nodes[].classes` | 該当職業の `class:<id>` 一覧（任意。省略時は全職業共通） |
| `nodes[].x` / `nodes[].y` | 図上の配置座標（整数） |
| `nodes[].width` / `nodes[].height` | 付箋の幅・高さ（任意。幅 `96` 以上・高さ `48` 以上、省略時は `140` × `64`。付箋ノード専用） |
| `edges` | 矢印・注釈線の一覧 |
| `edges[].from` / `edges[].to` | 始点・終点のノード ID（自己ループ・同一ペア重複不可） |
| `edges[].fromPort` / `edges[].toPort` | 接続面（任意: `top` / `right` / `bottom` / `left`） |
| `edges[].label` | 流れの種類（例: `ドロップ` / `素材` / `交換` / `開封` / `挑戦`、任意） |
| `edges[].note` | 補足（任意） |
| `edges[].classes` | 該当職業の `class:<id>` 一覧（任意。省略時は全職業共通） |

## 検証制約

- 保存先が `95.design.game_flow/v1.<id>.yml` であること。
- ノード ID の重複、未存在ノード参照、自己ループ、同一始点・終点の重複がないこと。
- `nodes[].ref` と `classes` の参照先マスタが存在すること。
