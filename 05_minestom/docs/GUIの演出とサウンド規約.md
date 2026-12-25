# GUI の演出とサウンド規約

ゲームサーバーの GUI と操作音を実装・改修するときの共通基準です。Minecraft の RPG 感を残しつつ、深紺と古金を基調としたダークファンタジー調の雰囲気を全画面で維持します。[Minestom の設計目次](ARCHITECTURE.md) · [GUI の可否表示](GUIの可否表示.md)

## 雰囲気の指針

- **世界観**: ブロックや装備・経験値といった Minecraft の RPG 感を保ちながら、重厚で神秘的なダークファンタジー調（古びた羊皮紙、深紺の盤面、古金の装飾、落ち着いた金属音・鐘音）で統一します。
- **配色**: 無装飾の白テキストを並べず、役割ごとに色を揃えます。
  - 見出し・合計額・重要値: `GOLD`
  - 目標・注目・進行案内: `YELLOW`
  - 説明・補足・手順: `GRAY`
  - 区切り・無効・補足注釈: `DARK_GRAY`
  - 警告・不可逆操作・破棄・不可: `RED`
  - 受領可能・確定・達成: `GREEN`
  - 情報見出し・進行中: `AQUA`
- **禁止表現**: コミカルな村人ボイス（`entity.villager.trade`）、甲高いアーケード調ビープ、説明のない素のバニラ素材ボタン、操作時の無音放置を避けます。

## リソースパック GUI 規約

- すべてのチェスト画面は `ActionMenu` を使い、操作域以外の余白は `GuiChrome.fillPanel` / `GuiChrome.fillFrame`（`panel` / `frame`）で埋めます。
- **戻る／閉じるボタンの排他・配置規約**: 画面の終了・戻り導線は原則として最下段中央（`size - 5`、6 行チェストなら 49、5 行なら 40、3 行なら 22、1 行なら 4）の 1 箇所に統一します。`GuiChrome.exitButton` を使い、戻り先がある画面では「戻る」（`PLAYER_HEAD` / `back` / `GuiSound.SELECT`）、コマンド・NPC から直接開いた画面など戻り先がない画面では「閉じる」（`BARRIER` / `close` / `GuiSound.CLOSE`）のどちらか一方だけを置き、同じ画面に「戻る」と「閉じる」を並存させません。確認画面のキャンセル（`RED_CONCRETE` / `cancel` / `GuiSound.CANCEL`）とも重複配置しません。
- **ページ送りの共通化**: ページ付き一覧では `GuiChrome.pageButton` / `GuiChrome.pageButtons` を使い、先頭・末尾ページでも無効アイコン（`disabled`）を表示したうえでクリック時に `GuiSound.DENY` を鳴らします。
- 共通操作ボタンは生のバニラ素材をそのまま使わず、必ず `GuiChrome` / `GuiResourcePackIcons` / `InventoryMenusPaperArt` で役割を適用します。`(role, material)` は `50_resourcepack/gui-icons.json` の完全一致でのみ適用されるため、未登録の組み合わせを使いません。

| 役割 | 指定する role | 既定素材 | 用途 |
|:--|:--|:--|:--|
| 確定・実行 | `confirm` | `LIME_CONCRETE` | 売却確定、購入確定、受領、装備適用、装着確定 |
| 取消・破棄 | `cancel` | `RED_CONCRETE` | キャンセル、破棄、中断、解除、クリア |
| 閉じる | `close` | `BARRIER` | 画面を閉じる |
| 戻る | `back` | `PLAYER_HEAD` / `ARROW` / `CHEST` / `COMPASS` / `EMERALD` / `MAP` / `WRITABLE_BOOK` | 前の画面へ戻る |
| ページ・移動 | `previous` / `next` / `up` / `down` / `disabled` | `PLAYER_HEAD` | ページ送り、スクロール、無効矢印 |
| 数量増減 | `increase` / `decrease` | `LIME_CONCRETE` / `RED_CONCRETE` | 数量・金額・設定値の増減 |
| 処理中・待機 | `processing` | `CLOCK` | 読込中、送信中、クールダウン |
| 未設定・ロック | `unset` | `GRAY_DYE` | 未設定枠、ロック枠、未達成ステップ |
| 案内・ガイド | `guide` | `KNOWLEDGE_BOOK` | 操作ガイド、手順説明 |
| 通貨・合計 | `currency` | `PLAYER_HEAD` | 所持金、合計売却額、報酬ゴールド |
| 機能アイコン | `quest` / `adventure` / `item_protection` / `inventory` / `storage` / `settings` / `skill` | 台帳定義素材 | 各機能の見出し・入口・切替 |
| 頭・不可 | `mob_head_*` / `skill_unavailable` | `PAPER` / `BARRIER` | モブ討伐対象・冒険記録、使用不可スキル |

- 依頼書・確認プレビューなど重要度や物語性の高いカードには `DataComponents.TOOLTIP_STYLE` へ `astralrecord:shared_item` を付与し、装飾ツールチップ枠を適用します。
- 売却・ゴミ箱・破棄・保護などの確認画面では、対象件数・合計額・不可逆の注意・操作案内を色分けして明示します。

## 操作サウンド規約

- GUI・メニュー・アクションリングの操作音は原則すべて `GuiSound` 経由で再生し、各機能に生の `SoundEvent` / `player.playSound(...)` を直書きしません。
- **GUI → GUI 遷移はクリック音のみ**: 既にチェスト画面または Dialog を開いた状態で別の画面へ遷移するとき（Chest↔Chest / Chest↔Dialog / Dialog↔Dialog）は `OPEN`・`CLOSE` を鳴らさず、`SELECT` / `PAGE` / `TOGGLE` / `CONFIRM` 等の操作音だけを鳴らします。`BedrockInventoryBridge` と `DialogMenus` が遷移元を判定して `GuiSound.recordOpen` / `GuiSound.runWithoutCloseSound` を自動適用するため、新規 GUI もこれら経由で開くだけで統一されます。
- 新規画面では少なくとも「開く（ゲーム画面からの初回表示）・選択/戻る・ページ切替・確定/成功・拒否・閉じる（ゲーム画面への終了）」の各経路に `GuiSound` を接続します。

| 操作種別 | 使用する `GuiSound` | 用途 |
|:--|:--|:--|
| 画面を開く | `OPEN` | メニュー・確認画面の初期表示 |
| 選択・戻る | `SELECT` | 項目選択、タブ移動、前の画面へ戻る |
| ページ切替 | `PAGE` | ページ送り、月切替 |
| トグル切替 | `TOGGLE` | 設定オンオフ、フィルター切替 |
| 確認・進行 | `CONFIRM` | 確認画面への遷移、実行確定 |
| 取消・中断 | `CANCEL` | 確認の取り消し、選択解除 |
| 売買・取引成立 | `PURCHASE` | ショップ購入、売却完了、マーケット購入、取引成立 |
| 報酬・アイテム受取 | `CLAIM` | ダンジョン・ボス報酬チェスト、メール添付、ログインボーナスなど所持品へ受け取る操作（ファンファーレ調の `SUCCESS` ではなくアイテム移動系のバニラ音を使う） |
| 成功・完了 | `SUCCESS` | 両替成功、強化成功、設定保存、完了通知（アイテム受取を除く） |
| 拒否・不可 | `DENY` | 条件不足、無効クリック、保護中アイテム拒否 |
| 処分・破棄 | `DISCARD` | ゴミ箱処分など不可逆の破棄 |
| 保護切替 | `PROTECT_LOCK` / `PROTECT_UNLOCK` | アイテム保護の有効化・解除 |
| クエスト操作 | `QUEST_ACCEPT` / `QUEST_COMPLETE` / `QUEST_ABANDON` | 依頼の受領・完了報告・破棄 |
| リングを開く（統合版） | `RING_OPEN` | 統合版のスキル発動ホットバーを開く（チェスト音を避ける） |
| リング切替 | `RING_SWITCH` | アクションリングの枠移動 |
| 画面を閉じる | `CLOSE` | 閉じるボタンによる終了 |

## 統合版対応（右クリックなし）の GUI・操作規約

統合版（Geyser 経由・タッチ・コントローラー）ではインベントリ GUI 内の右クリック・Shift+クリック・ドロップ操作ができない、または安定しないため、**すべての GUI とワールド内操作は左クリック（通常クリック・タップ）だけで完結する設計**にします。

- **右クリック・Shift+クリック・ドロップ専用操作の禁止**: 数量切替・増減・倍率変更・削除・破棄・両替方向などの機能を、右クリック・Shift+クリック・ドロップキー（Q）のみに割り当てません。
- **操作量・モード切替ボタンの標準化**: 数量（`1個` / `半分` / `1スタック` / `全部`）や倍率・調整方向・刻み幅の切替は、画面内の**左クリックで循環するモード切替ボタン**（`GuiQuantityMode` 等）または独立した増減ボタン（`-` / `+`）で提供します。Java 版の右クリック・Shift+クリックは補助ショートカットとして併存させてよく、説明文では左クリック操作を先に案内します。
- **1枠1操作の原則**: 詳細確認・受領・報告・破棄・解除など異なる操作を右クリックやドロップに詰め込まず、詳細画面または確認画面の左クリックボタンへ出します。
- **クリック判定の互換**: `ActionMenu` の `buttonClick` / `onPlayerInventoryClick` で単一操作ボタンを実装するときは、`Click.Left` を主経路とし、操作の区別を右クリックのみに依存させません。
- **ワールド内の宝箱・特殊ブロック**: ダンジョンの報酬チェスト・宝物庫の宝箱・扉・休憩所・祝福の祭壇・帰還ブロックなどは、右クリック（`PlayerBlockInteractEvent`）だけに依存せず、**左クリック（タップ／攻撃）や接近スニーク等の代替導線**を備えます。統合版では非フルブロック（チェスト等）の `cursorPosition` がずれる場合があるため、ブロック中心への視線・距離判定（`BlockReach.canInteractBlock`）で正当な操作を通します。

## 画面遷移とカーソル位置の維持規約

クライアントは画面が一旦 `null` へ戻ったとき（`CloseWindowPacket` または `ClearDialogPacket` の受信後）にのみマウスカーソルを画面中央へ戻すため、**GUI 間の遷移では事前に閉じるパケットを送らず次の画面で直接置き換える**。

- **Chest → Chest**: 同じ型・タイトルの更新は `ActionMenu.refreshFrom`（および統合版向け `BedrockInventoryBridge.refresh`）、別画面への遷移は `player.closeInventory()` を挟まず `BedrockInventoryBridge.open` を直接呼ぶ。
- **Dialog → Dialog**: `button` / `submitButton` / `exitAction` の中から直接次の `DialogMenus.Builder#show*` を呼び、`DialogMenus.close` や `CloseWindowPacket` を送らない。
- **Chest → Dialog**: `DialogMenus` 側でサーバー側の開中インベントリ状態を閉じる際、`CloseWindowPacket` を抑止したまま `ShowDialogPacket` で画面を直接置き換える。
- **Dialog → Chest**: `button` / `exitAction` から直接インベントリを開く（`InventoryOpenEvent` で `ClearDialogPacket` を送らず Dialog セッションのみ解除する）。
- **ゲーム画面へ戻る終了時のみ**: `player.closeInventory()` / `DialogMenus.close` / `buttonAndClose` / `exitClose` / `exitAndClose` を使い、明示的に閉じる。

## 下段インベントリオーバーレイとバッグページング規約

GUI を開いている間にプレイヤーインベントリ側（下 36 枠）の見た目だけを差し替える場合は、共通基盤 `shared/gui/PlayerInventoryOverlay` を使い、用途に応じて 2 つのモードを必ず使い分ける。

- **バッグ表示を維持する仮投影（`PlayerInventoryOverlay.projectBag`）**: 売却画面やステラの儀式画面のように、下段のバッグからアイテムを選んで仮選択中の見た目（残数・前詰め・非表示等）だけ差し替える画面で使う。共通イベント（`GameEvents`）が下段バッグの上下矢印によるページングを自動処理し、スクロール直後に登録済みプロジェクタで自動再投影するため、各画面に個別のスクロール処理を書かない。
- **下段 36 枠の完全置き換え（`PlayerInventoryOverlay.replace`）**: スキル管理画面のように、下段 36 枠すべてを独自 UI（専用スロット・独自矢印）に置き換える画面でのみ使う。このモードではバッグのページングを無効化し、下段クリックをすべて画面側ハンドラへ渡す。

## アクションバー直接送信の禁止と HUD 振り分け規約

Java 版の常設 HUD（装備スキル・現在地・クエストガイド・ステータス・バフ等）はすべて `CombatDisplay` が単一のアクションバー文字列として統合描画している。各機能が `player.sendActionBar(...)` を直接呼ぶと常設 HUD 全体が上書き・消去され、再送までの間チカチカする。**新規・既存を問わず、各機能から `player.sendActionBar(...)` を直接送信しない。**

| 表示したい情報 | 使用する表示先 | 実装例・接続口 |
|:--|:--|:--|
| 挑戦・エリア進行（討伐数・方向・状態等） | 常設 HUD パネル／サイドバー | `ChallengeHud.Row`（`DevServer.challengeHudRows` 経由） |
| ロード中・ボスの HP・ゲージ | BossBar／Title | `player.showBossBar(...)` / `player.showTitle(...)` |
| 到着・クリア・イベント演出 | Title | `player.showTitle(...)` |
| 単発の警告・境界案内・操作ヒント・視点切替 | システムチャット | `sendSystem(...)` / `player.sendMessage(...)` |
| スクリプトからの一時通知 | `CombatDisplay` 中央詳細欄 | `CombatDisplay.showScriptActionBar(...)` |

- 例外は `CombatDisplay` 本体と、統合版のスキル選択中（`suppressActionBar` により `CombatDisplay` が排他的に譲っている間）の `ActionRing` のみとする。

## 関連

- リソースパックの効果音仕様: [ボスと演出仕様（効果音）](../../50_resourcepack/docs/ボスと演出仕様.md#効果音)
- GUI 対応一覧とアイコン台帳: [GUI 対応表](../../50_resourcepack/docs/GUI_COVERAGE.md) · [gui-icons.json](../../50_resourcepack/gui-icons.json)
