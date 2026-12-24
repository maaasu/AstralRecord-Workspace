# Guide YAML スキーマ定義

ゲーム内ガイド GUI に表示する手順・達成条件・案内アクションを定義します。報酬オブジェクトの構造検証の正本は [`schemas/guide-rewards.v3.schema.json`](schemas/guide-rewards.v3.schema.json) です。

章構成や個別ガイドの設計方針は [Guide 設計](../docs/feature/09-guide.md)、表示文の書き方は [プレイヤー向け文言](../../00_docs/10_開発ルール/企画と表示/プレイヤー向け文言.md)、実例は [`v3.beginner_grassboar_hunt.yml`](v3.beginner_grassboar_hunt.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | 説明 |
|:---|:---|:--:|:---|
| `schemaVersion` | Integer | ○ | スキーマバージョン（現在は `3`） |
| `id` | String | ○ | ガイド ID |
| `category` | String | ○ | ガイド分類（`beginner` / `equipment` / `skill` / `world` / その他） |
| `displayOrder` | Integer | ○ | 同一カテゴリ内の表示順（昇順） |
| `title` | String | ○ | GUI 一覧・詳細画面のタイトル |
| `iconMaterial` | String | × | Minecraft `Material` 名（未指定・不正時は `WRITABLE_BOOK`） |
| `summary` | String | × | 一覧表示用の短い説明 |
| `rewards` | Object | × | 達成報酬（全手順達成時にアカウント単位で1回付与。不要時は省略） |
| `rewards.gold` | Integer | × | 報酬ゴールド（0以上の整数） |
| `rewards.items[]` | List | × | 報酬メール添付品の一覧 |
| `rewards.items[].itemId.ref` | String | 条件 | `item:<ID>` 形式のアイテム参照（`items[]` 要素で必須） |
| `rewards.items[].category` | String | 条件 | アイテムマスタのカテゴリ（個体 ID 必須の `pet` / `pet_egg` は対象外） |
| `rewards.items[].amount` | Integer | 条件 | 配布個数（1以上の整数） |
| `steps[]` | List | ○ | 表示手順（1件以上必須。配列順は表示順のみを決め、達成順は問わない） |
| `steps[].id` | String | ○ | ガイド内で一意な手順 ID（公開後は意味を変更せず、別手順は新 ID とする） |
| `steps[].text` | String | ○ | 手順名（対象を具体的に明記） |
| `steps[].details` | List | × | 手順の具体的な操作説明行 |
| `steps[].action` | Object | × | 詳細画面で手順をクリックしたときの案内アクション |
| `steps[].action.type` | String | 条件 | `NAVIGATE_NPC` または `OPEN_MENU`（未知の値は読み込みエラー） |
| `steps[].action.npcId` | String | 条件 | `NAVIGATE_NPC` 時の案内対象 NPC マスタ ID |
| `steps[].action.menuId` | String | 条件 | `OPEN_MENU` 時の起動メニュー ID（`mail` / `skill_bind` / `equipment`） |
| `steps[].action.description` | String | × | クリック時動作の説明文（カラーコード可） |
| `steps[].condition.type` | String | ○ | 達成条件種別（後述） |
| `steps[].condition.targetId` | String | × | 条件対象 ID（`targetIds` 未指定時に使用。未指定時は同 `type` 全対象に一致） |
| `steps[].condition.targetIds` | List | × | 条件対象 ID の候補配列（いずれか1つに一致で達成。`targetId` と併記時は OR 条件） |
| `steps[].condition.level` | Integer | × | `MOB_DEFEATED` の対象 Mob レベル（未指定時は全レベルに一致） |

## 達成条件種別

| `condition.type` | `targetId` / `targetIds` | 達成タイミング |
|:---|:---|:---|
| `PLAYER_LOGGED_IN` | 未使用 | ログイン時 |
| `GUIDE_OPENED` | 未使用 | ガイド一覧を開いたとき |
| `MAIN_MENU_OPENED` | 未使用 | メインメニューを開いたとき |
| `LOGIN_BONUS_CLAIMED` | 未使用 | ログインボーナス受取時 |
| `MAIL_RECEIVED` | mail ID | メール既読化・報酬受取成功時 |
| `BUNDLE_OPENED` | bundle item ID | バンドル開封・報酬付与成功時 |
| `SHOP_PURCHASED` | shop entry ID | ショップ購入・交換成功時 |
| `ITEM_EQUIPPED` | item ID | 指定アイテム装備成功時 |
| `SKILL_LEARNED` | skill ID | 素材消費を伴うスキル習得成功時 |
| `SKILLTREE_NODE_UNLOCKED` | node ID | スキルツリーノード解放成功時 |
| `SKILLTREE_PP_NODE_UNLOCKED` | node ID | PP 消費ノード解放成功時 |
| `SKILLTREE_CP_NODE_UNLOCKED` | node ID | CP 消費ノード解放成功時 |
| `SKILLTREE_SKILL_NODE_UNLOCKED` | node ID | スキル効果を持つノード解放成功時 |
| `SKILL_ENHANCED` | skill ID | スキル強化成功時 |
| `SKILL_BOUND` | skill ID | スキルのアクションリング設定保存時 |
| `EQUIPMENT_BROKEN` | 未使用 | 装備耐久が 0 になったとき（初回のみ） |
| `PET_HATCHED` | 未使用 | ペット卵の孵化成功時 |
| `PET_FOLLOW_STARTED` | 未使用 | 孵化済みペット装備・追従開始時 |
| `ORB_USED` | orb item ID | オーブによる加工・操作成功時（強化は消費確定時） |
| `ACTION_RING_OPENED` | 未使用 | アクションリング表示成功時 |
| `SKILL_CAST` | 任意の skill ID | スキル実行成功時（未指定で任意スキル） |
| `WEAPON_SKILL_CAST` | `<weapon item ID>:<skill tag>` | 通常攻撃以外のスキル実行成功時 |
| `CLASS_CHANGED` | class ID | クラス変更成功時 |
| `MOB_DEFEATED` | mob master ID | 敵 Mob 討伐時 |
| `GATHERING_COMPLETED` | gathering spawner ID | 指定スポナーの採集完了時 |
| `WAYSTONE_TELEPORTED` | waystone ID | 指定ウェイストーン転送成功時 |
| `CARTOGRAPH_ROOM_TELEPORTED` | dungeon ID | カルトグラフでの攻略済み部屋転送成功時 |
| `QUEST_ACCEPTED` | quest ID | クエスト受注成功時 |
| `QUEST_COMPLETED` | quest ID | クエスト完了・報酬保存成功時 |
| `DUNGEON_CLEARED` | dungeon ID | ダンジョンのボス部屋攻略完了時 |

## クリック時アクション

- `NAVIGATE_NPC`: 同一ワールド内の指定 NPC へ座標案内・発光演出を行う。未スポーン時は登録済み配置座標を案内する。
- `OPEN_MENU`: 指定のゲーム内 GUI（`mail` / `skill_bind` / `equipment`）を開く。

## 本文参照プレースホルダー

`text` と `details` では `{item:<id>}` のようにマスタ参照プレースホルダーを使用できます。未解決の参照は内部 ID を露出せず汎用表示へフォールバックします。

| Prefix | 参照先 |
|:---|:---|
| `item:` | item マスタ表示名 |
| `class:` | class マスタ表示名 |
| `world:` | world マスタ表示名 |
| `menu:` | ゲームサーバー定義のメニュー表示名 |
