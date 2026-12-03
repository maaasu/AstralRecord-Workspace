# Guide YAML スキーマ定義

ゲーム内ガイド GUI に表示する手順、達成条件、操作方法、クリック時の案内アクションを定義します。手順の表示順と達成判定の順序は独立し、プレイヤーが条件を満たした step は記載順に関係なく達成します。GUI の物理スロット配置、条件判定、プレイヤーごとの達成状態は Plugin 側で制御します。

公開チャプターは `beginner_onboarding` の第1章「初めての討伐に挑もう」、`beginner_grassboar_hunt` の第2章「アストラルエッジで討伐依頼に挑もう」、`beginner_weapon_care` の第3章「武器を強化して、次の敵に挑もう」、`beginner_skill_tree` の第4章「スキルツリーで冒険者を育てよう」、`beginner_weapon_crafting` の第5章「討伐依頼を進めて、武器を仕立てよう」、`beginner_class_change` の第6章「自分に合った職業に転職しよう」、`beginner_moss_tomb_ruins` の第7章「モス・トゥームの地下遺跡に挑もう」です。達成数は各章の現行手順の保存済みIDを数えます。報酬のあるガイドでは、全手順を達成したときにアカウントごとに一度だけ報酬メールが自動で届きます。報酬はメール画面から受け取ります。廃止したガイドの過去記録は引き継ぎます。

## スキーマ定義

```yaml
schemaVersion: 3
id: string
category: beginner
displayOrder: 10
title: string
iconMaterial: WRITABLE_BOOK
summary: string
rewards:
  gold: 3000
  items:
    - itemId: { ref: "item:40a00011" }
      category: orb
      amount: 10
steps:
  - id: string
    text: string
    details:
      - string
    action:
      type: NAVIGATE_NPC
      npcId: string
      description: string
    condition:
      type: ACTION_RING_OPENED
      targetId: string
      targetIds:
        - string
      level: 2
```

| Key | Required | Description |
|---|---:|---|
| `schemaVersion` | yes | スキーマバージョン。現状は `3`。 |
| `id` | yes | ガイド ID。 |
| `category` | yes | ガイド分類。Plugin は `beginner` / `equipment` / `skill` / `world` / その他の順で表示する。 |
| `displayOrder` | yes | 同一カテゴリ内の表示順。小さい順に表示する。 |
| `title` | yes | GUI 一覧と詳細画面のタイトル。 |
| `iconMaterial` | no | Bukkit `Material` 名。未指定または不正な場合は `WRITABLE_BOOK` にフォールバックする。 |
| `summary` | no | 一覧 lore の短い説明。 |
| `rewards` | no | このガイドの達成報酬。報酬のないガイドでは省略する。 |
| `rewards.gold` | no | メールで受け取るゴールド。0以上の整数。 |
| `rewards.items[]` | no | 報酬メールの添付品。 |
| `rewards.items[].itemId.ref` | yes when item exists | `item:<ID>` 形式のアイテムマスター参照。 |
| `rewards.items[].category` | yes when item exists | アイテムマスターと同じカテゴリ。既存の個体IDを必要とするペット・ペット卵は対象外。 |
| `rewards.items[].amount` | yes when item exists | 配る個数。1以上の整数。 |
| `steps[]` | yes | GUI に表示する手順。1件以上必要。配列順は表示順だけを決め、達成順を強制しない。 |
| `steps[].id` | yes | Guide 内で一意な手順 ID。公開後は意味を変更せず、別手順には新しい ID を使用する。 |
| `steps[].text` | yes | 白色で表示する手順名。敬語ではなく「～する」の形式を基本とする。手順名だけで対象が分かるよう、倒すモブ・使うアイテム・話すNPCを名指しする（例: 「グラスボア（昼）かナイトボーン（夜）を1体倒す」）。「昼か夜の敵」のような総称や条件だけの表現は使わず、具体的になるなら長くなってもよい。 |
| `steps[].details` | no | 手順の具体的な操作方法。複数行を指定し、Plugin は灰色で表示する。場所・時間帯・画面名・入力操作を、実際のGUIの表記に合わせて書く。書き方とレビュー項目は [プレイヤー向け表示文](../../00_docs/10_AIパーソナライズ/共通/プレイヤー向け表示文.md) に従う。 |
| `steps[].action` | no | 詳細画面の手順 item をクリックしたときの型付き案内動作。 |
| `steps[].action.type` | yes when action exists | `NAVIGATE_NPC` または `OPEN_MENU`。未知の値は読み込みエラーとする。 |
| `steps[].action.npcId` | yes for `NAVIGATE_NPC` | 案内対象の NPC マスタ ID。画面には ID を表示しない。 |
| `steps[].action.menuId` | yes for `OPEN_MENU` | 起動するメニュー ID。`mail`、`skill_bind`、`equipment` を使用できる。 |
| `steps[].action.description` | no | クリック時に実行される動作の説明。指定時は details の下へ表示し、カラーコードを反映する。カラーコード未指定時は灰色。スキルマネージャーを開く操作は紫色を使用する。 |
| `steps[].condition.type` | yes | Plugin が解釈する達成条件種別。API では文字列として扱う。 |
| `steps[].condition.targetId` | no | 条件対象 ID。`targetIds` 未指定時に使用し、未指定時は同じ type の全対象に一致する。 |
| `steps[].condition.targetIds` | no | 条件対象 ID の候補配列。いずれか1つに一致したとき達成する。`targetId` と併記した場合はどちらかに一致すればよい。 |
| `steps[].condition.level` | no | `MOB_DEFEATED` の対象 Mob レベル。未指定時は全レベルに一致する。 |

## 達成条件の評価

Plugin は各 guide の全未達成 step をイベントごとに評価します。条件種別が一致し、`targetId` または `targetIds` の対象 ID に一致した step は、配列内の位置や他 step の達成状態に関係なく達成済みとして記録します。`targetIds` は候補のいずれか1つに一致すればよく、同一イベントで複数 step が一致する場合は、該当するすべての step を達成します。

達成状態はアカウント単位で `account_guide_step_progress` に保存します。既存アカウントの達成は、保存済みの手順と各章の補完条件に基づいて判定します。

第2章はアストラルエッジの習得・設定・発動と、グラスボア討伐依頼かナイトボーン討伐依頼の受注・報告で達成します。受注と報告はそれぞれ候補のいずれか1件で達成し、案内前に達成した依頼の記録も使います。習得と設定は現在の習得済みスキルと使用中のプリセットのアクションリング枠を照合して補完します。発動は第2章解放後に設定を確認できたアストラルエッジの `SKILL_CAST` 成功イベントを記録します。旧第2章の各依頼と旧第3章 `beginner_astral_edge` のスキル手順の達成記録は、対応する現行手順に引き継ぎます。

第3章は第2章クリア後に解放します。旧第4章の手順は同じガイドIDと手順IDで引き継ぎます。所持または装備している簡素な武器＋1で強化手順を補完します。第3章の強化手順はテュールのオーブで簡素な武器の＋1強化が成功したときに、修理手順はシンドリのオーブで武器の耐久値を回復したときに達成します。モスシェル討伐は1体で達成し、武器や発動スキルは問いません。

第4章は第3章クリア後に解放します。中央のメディテーション（ノードID `1047`）、PPを1以上使うノード、冒険者のCPを1以上使うノードの解放と、メディテーションのパッシブスロットへの設定で達成します。冒険者のCPに限る判定は Plugin が行うため、当該手順の `targetId` は省略します。解放済みのノードと使用中のプリセットのパッシブ枠を照合し、該当手順を補完します。

第5章は第4章クリア後に表示順 `50` で解放します。アルネリアの討伐依頼（`arneria_orb_hunt`）の受注（`accept_arneria_hunt`）、対象のノクス武器またはストーンモス武器への交換（`obtain_crafted_weapon`）、依頼の報告（`report_arneria_hunt`）で達成します。受注・報告済みの依頼と、所持・装備中の対象武器を照合して補完します。武器交換の `targetIds` は武器職人ショップの商品IDです。オーブは依頼の報告時に受け取ります。

第6章は第5章クリア後に表示順 `60` で解放します。職業案内人ミラ（`class_guide`）への案内から、ソードマン、ハンター、メイジのいずれかへの転職（`change_class`）を案内します。対象の `CLASS_CHANGED` は解放前から保存し、解放時と進行の復元時には現在の職業も照合します。

第7章は第6章クリア後に表示順 `70` で解放します。モス・トゥームの地下遺跡（`middle_earth_ruins`）の `DUNGEON_CLEARED` で手順 `clear_moss_tomb_ruins` を達成します。解放後は冒険記録を照合し、すでに踏破していれば達成済みとして補完します。武器やスキルの準備、推奨プレイヤーレベルへの到達、踏破報酬の受け取りは章の達成条件に含めません。第7章の達成報酬はありません。

旧 `beginner_onboarding` の全21手順を達成済みのアカウントに限り、現行の6手順の未記録分を達成済みとして補完します。全21手順の達成記録を補完の根拠にします。

## 達成条件種別

| type | targetId / targetIds | 達成タイミング |
|:--|:--|:--|
| `PLAYER_LOGGED_IN` | 使用しない | ゲームプレイ状態でログインしたとき |
| `GUIDE_OPENED` | 使用しない | ガイド一覧を開いたとき |
| `MAIN_MENU_OPENED` | 使用しない | メインメニューを開いたとき |
| `LOGIN_BONUS_CLAIMED` | 使用しない | ログインボーナスを受け取ったとき |
| `MAIL_RECEIVED` | mail ID | メールを既読化し、報酬受取が成功したとき |
| `BUNDLE_OPENED` | bundle item ID | bundle を開封して報酬付与が成功したとき |
| `SHOP_PURCHASED` | shop entry ID | ショップの商品購入または交換が成功したとき |
| `ITEM_EQUIPPED` | item ID | 指定アイテムの装備が成功したとき |
| `SKILL_LEARNED` | skill ID | スキルマネージャーで必要素材を消費するスキル個体の習得が成功したとき |
| `SKILLTREE_NODE_UNLOCKED` | node ID | スキルツリーのノード解放が成功したとき |
| `SKILLTREE_PP_NODE_UNLOCKED` | node ID | PPを1以上消費するスキルツリーノードの解放が成功したとき |
| `SKILLTREE_CP_NODE_UNLOCKED` | node ID | CPを1以上消費するスキルツリーノードの解放が成功したとき |
| `SKILLTREE_SKILL_NODE_UNLOCKED` | node ID | スキル効果を持つスキルツリーノードの解放が成功したとき |
| `SKILL_ENHANCED` | skill ID | スキルの強化が成功したとき |
| `SKILL_BOUND` | skill ID | スキルをアクションリングへ設定して保存が成功したとき |
| `EQUIPMENT_BROKEN` | 使用しない | 武器・ツール・防具の耐久値が0になったとき。アカウント単位で初回だけ記録する |
| `PET_HATCHED` | 使用しない | 魔法の卵の孵化が成功し、孵化済みペット個体に変わったとき |
| `PET_FOLLOW_STARTED` | 使用しない | 孵化済みペットの装備が成功し、追従を開始したとき |
| `ORB_USED` | orb item ID | オーブによる装備更新・ルーン操作・シジル操作の API／正本反映が成功したとき。装備強化は抽選が失敗してもオーブ消費が確定した操作を達成し、ルーン操作はオーブ自体を消費しなくても操作成功、シジル操作は対応オーブ1個の消費を伴う操作成功で達成する |
| `ACTION_RING_OPENED` | 使用しない | アクションリングの表示に成功したとき |
| `SKILL_CAST` | 任意の skill ID | プレイヤーのスキル実行が成功したとき。未指定なら任意のスキル |
| `WEAPON_SKILL_CAST` | `<weapon item ID>:<skill tag>` | 通常攻撃を除くプレイヤーのスキル実行が成功し、主手の武器IDとスキルタグの組み合わせを記録したとき |
| `CLASS_CHANGED` | class ID | プレイヤーのクラス変更が成功したとき |
| `MOB_DEFEATED` | mob master ID | 敵 Mob を討伐したとき |
| `GATHERING_COMPLETED` | gathering spawner ID | 指定スポナーに属する採集を完了したとき |
| `WAYSTONE_TELEPORTED` | waystone ID | 指定ウェイストーンへのテレポートが成功したとき |
| `CARTOGRAPH_ROOM_TELEPORTED` | dungeon ID | カルトグラフの緑色の色ガラスで示された攻略済み部屋への実テレポートが成功したとき。テレポートによるカルトグラフ耐久値の消費はない |
| `QUEST_ACCEPTED` | quest ID | クエストの受注が成功したとき |
| `QUEST_COMPLETED` | quest ID | クエスト報酬と関連状態の保存が成功したとき。NPC方式では報告完了時 |
| `DUNGEON_CLEARED` | dungeon ID | ボス部屋を攻略し、クリア参加者として踏破記録を開始したとき |

## クリック時アクション

### `NAVIGATE_NPC`

プレイヤーと同じワールドにいる指定 NPC のうち、最も近い対象を案内します。対象がスポーン中であれば座標をチャットに表示し、NPC を一時的に発光させます。スポーン中でない場合でも、登録済み配置座標があれば座標を表示します。対象が存在しない場合は汎用エラーを表示し、内部 NPC ID はプレイヤーへ表示しません。

### `OPEN_MENU`

Plugin が許可したゲーム内メニューを開きます。`mail` はメール GUI、`skill_bind` はスキルマネージャー GUI、`equipment` は装備画面を開きます。

## 本文参照

本文と details では `{item:starter_sword}` のような参照プレースホルダーを使用できます。Plugin は表示時にロード済みマスター名へ解決し、未解決の参照はプレイヤー向け画面へ内部 ID として出さないよう、汎用表示へフォールバックします。

Java版では説明欄の `{item:ID}` にアイコンとアイテム名を表示します。統合版ではアイテム名で案内します。

使用できる参照種別

| Prefix | Description |
|---|---|
| `item:` | item マスター表示名 |
| `class:` | class マスター表示名 |
| `world:` | world マスター表示名 |
| `menu:` | Plugin 側で定義するメニュー表示名 |

## YAML 例

```yaml
schemaVersion: 3
id: login_bonus_guide
category: beginner
displayOrder: 10
title: "&bログインボーナス"
iconMaterial: CHEST
summary: "&7ログインボーナスを受け取る方法を確認する。"
steps:
  - id: claim_login_bonus
    text: "&fログインボーナスを受け取る"
    details:
      - "&7ログインボーナス案内人に話しかける。"
      - "&7開いたログインボーナスGUIで、本日の日付の報酬をクリックする。"
    action:
      type: NAVIGATE_NPC
      npcId: login_bonus_clerk
      description: "&7クリックでログインボーナス案内人の場所を表示し、発光させる。"
    condition:
      type: LOGIN_BONUS_CLAIMED
  - id: receive_welcome_mail
    text: "&f初ログイン記念の贈り物をメールから受け取る"
    details:
      - "&7メールGUIを開く。"
      - "&7対象メールをクリックして報酬を受け取る。"
    action:
      type: OPEN_MENU
      menuId: mail
      description: "&7クリックでメールGUIを開く。"
    condition:
      type: MAIL_RECEIVED
      targetId: welcome_mail
```
