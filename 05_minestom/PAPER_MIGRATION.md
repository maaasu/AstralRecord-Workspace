# AstralRecord｜Paper から Minestom への移行手順書

各チャットは下の担当表から **1つの ID** を選び、同じプレイヤー操作を Paper と Minestom で比較する。既存の Dev2 実装を活かし、画面、音、入力、保存結果まで一致した範囲を記録する。**正式移行の判定は最後の R2 で行う。**

基準はローカル `develop` の `e2793b19c`。以下の「既存」はこのコミットのコードで確認した範囲で、実機合格は別に記録する。作業前に最新の `develop` と進行中の作業を照合する。[Dev2 の現行仕様](README.md) ／ [Paper 側の仕様](../PLUGIN_GUIDE.md) ／ [リポジトリの作業規約](../AGENTS.md)

## 1. チャットの始め方

現在の基盤から着手する順番と、そのままチャットに貼る依頼文は[引き継ぎ目次](handoff/README.md)にあります。すべての担当で、Paperと揃えるプレイヤー体験・データ契約を特定した上で、Minestomに適した内部設計を検討します。ワールド、ダンジョン・ボスのインスタンス、Mobは高性能モデルが設計を先行し、それ以外でも広範な改善案は同じ設計レビューに回します。

1. 統合担当は **S0** で各 ID の担当・先行条件・共有ファイルの編集順を決める。既存の所持品、統合版 UI、メニューアートなどの作業は `git worktree list`、`git branch --no-merged develop`、該当パスの履歴と差分で照合する。合流済みなら残る差だけを担当する。
2. 実装担当は最新のローカル `develop` を基点に専用ブランチ・作業ツリーを用意し、下の依頼文を使う。同一 ID が大きい場合は `G11-a` のように枝番を付け、対象画面・スキル群・ボス・マスター ID とその所有者を明記する。
3. 「先行」欄は**統合までに必要な契約**を示す。先に進められる比較・調査は並列でよい。実装担当は結果をチャットに返し、**統合担当だけがこの MD の該当行を更新する**。これで各ブランチが同じ進捗表を同時に編集せずに済む。

```text
05_minestom/PAPER_MIGRATION.md の〈ID・担当名〉を実装してください。
最新 develop と進行中の作業を確認し、Paper の入口・該当する全操作/ID、
Dev2 に既にある処理・残差、担当ファイル、共有ファイルの編集順を最初に示してください。
通常の入口から接続し、担当行の合格例と第5・6節の該当項目を検証してください。
最後に ID、基点と実装コミット、変更パス、試験した操作/環境/結果、
未確認事項、先行・後続 ID、必要な共有登録を返してください。
```

**進捗の記録方法**　初期状態は全 ID とも「未検収」。担当確定 → 実装中 → 統合済 → 実機合格の順に、統合担当が行末に「状態・担当・コミット・検証記録の場所」を追記する。既存の機能は比較試験だけで合格にできる。外部継続・代替・廃止を選ぶ場合は対象操作、利用者への影響、合意者、代替の確認結果を同じ行に残す。部分合格の枝番が残る親 ID は開いたままにする。

## 2. 移行元を数え、移行先を決める

| 探すもの | 正本と照合方法 |
|---|---|
| コマンド・権限 | [CommandRegister.java](../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/core/CommandRegister.java) の動的登録は別名込み74件。実行クラスからサブコマンド、補完、権限、コンソール可否、GUI と同じ処理に至る経路を拾う。管理・診断用の `/test`、`/testskilltree` にも維持・代替・廃止の判断を残す。 |
| コマンド外の起動経路 | [AstralRecord.java](../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/AstralRecord.java) の初期化、イベント、executor、タイマー、再読込、停止処理を辿る。同階層の `core`、`shared`、`infrastructure`、[plugin.yml](../10_plugin/AstralRecord/src/main/resources/plugin.yml) と突き合わせる。クリック、パケット、NPC、定期処理、外部 API からしか始まらない操作も担当行に割り当てる。 |
| コンテンツと資産 | [Paper の feature 一覧](../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/feature) の Java・Kotlin、[filebase](../40_filebase)、[リソースパック](../50_resourcepack) を照合する。各担当は登録された個別 ID と定義上の ID を突き合わせ、未登録・孤立・重複と意図的な例外を記録する。UI と音は第4節も適用する。 |
| データ境界 | 動的データは [共有 API](../20_api/AstralRecordApi) 経由、マスター原稿は `40_filebase`、DB の契約は [Database 設計書](../00_docs/40_Database設計書)。配置 API の環境と手動再読込はマスター自動再読込と別に照合する。設定・辞書・個人設定・地形の実体も移送対象を個別に決める。 |
| 他プロセス | [10_plugin](../10_plugin) の RPG 本体、Paper ロビー、Velocity プロキシ、Geyser 拡張、AstralArchitect は別成果物。ゲーム処理の移行先は `05_minestom`。ロビー移動、転送、統合版変換、建築ツールは現行プロセスとの結合を先に試す。旧 Pumpkin/PatchBukkit 互換層は Dev2 の実装先に含めない。 |

### 新しい機能のフォルダ構成

作業ルートからの相対パス。新しい担当は `feature/<機能名>` と対応するテストパッケージを使用し、イベントやコマンドを `core` から接続する。既存実装の場所と各パッケージの責務は[設計目次](docs/ARCHITECTURE.md)を参照する。下の `FishingService.java` などは**追加例**。小さな機能は必要なファイルだけを作る。

```text
05_minestom/
  src/main/java/dev/astralrecord/dev2/
    Main.java                                      配布JARの起動入口
    core/Dev2Server.java                           起動と各機能の組み立て
    infrastructure/api/AstralApi.java              共有APIの通信窓口
    infrastructure/api/CharacterRuntime.java       キャラクターのセッション・保存の調整
    infrastructure/master/MasterData.java          世代を検証したマスターの公開
    feature/inventory/persistence/InventoryStore.java  所持品・装備の版付き更新
    feature/inventory/gui/InventoryMenusLayout.java    GUI枠と保存スロットの対応
    feature/fishing/service/FishingService.java        追加例　釣りの開始・決着・中断
    feature/fishing/gui/FishingMenus.java              追加例　釣り固有の画面
  src/test/java/dev/astralrecord/dev2/
    feature/fishing/service/FishingServiceTest.java    追加例　二重決着の検証
  config/lang/                   ja.json と機能別の日本語辞書
  pom.xml                        Java 25・固定 Minestom・成果物の構成
  Start-Minestom.ps1             起動・停止
40_filebase/                     ID・報酬・コンテンツ定義
50_resourcepack/                 両版の画像・モデル・フォント・音源
60_tool/19-minestom-dev2-deploy/  配布物リストと検証
```

画面は `InventoryMenus`・`QuestMenus`・`ActionMenu` を、通信・保存は既存の `AstralApi`・`CharacterRuntime`・`InventoryStore` を起点にする。Bukkit の listener や scheduler に依存する部分だけを Minestom のイベント、インスタンス、タスクへ対応付け、登録と解除を対で設計する。辞書を分ける場合は読み込み側と配布対象リストの両方に追加し、既存の配布順序を保つ。API 接続設定、内部 CA、転送鍵、ランタイムキー、個人データは運転環境で管理する。[Dev2 ソース](src/main/java/dev/astralrecord/dev2) ／ [既存テスト](src/test/java/dev/astralrecord/dev2) ／ [配布仕様](../60_tool/19-minestom-dev2-deploy/README.md)

## 3. 機能別の担当表

「Paper」欄の小文字は `feature/` 直下のフォルダ名。59フォルダの主担当を一度ずつ割り当てた。横断する操作は、処理を所有する担当と画面・音を所有する担当が同じシナリオで確認する。「既存」が明記されていない行は最新コードと実機で差を確定する。

### 共通基盤と接続

| ID・担当 | Paper の入口 | 先行 | 作業と合格例 |
|---|---|---|---|
| S0 棚卸し・統合 | 上記の登録・全 feature・外部プロジェクト | ― | 59フォルダ、74コマンド名、12件の状態保存参加処理を基準 SHA で照合。追加分、別名、非コマンド経路、作業中ブランチに担当 ID を割り当てる。各担当の ID 別チェック結果をここに集約する。 |
| S1 起動・マスター | `masterdata`、初期化・reload | S0 | 既存の `MasterData` は職業・アイテム・スキル・依頼・掲示板等を取得。各担当の追加種別を同じ世代で公開し、途中失敗は旧版を保持。初回失敗時の参加、明示再読込、定期監視、停止を試す。 |
| S2 状態保存・所有権 | `mutation`、`player/save`、状態保存参加処理 | S1 | 選択キャラ、リース、ハートビート、版付き保存の既存経路を再利用。旧データの読込→1項目更新→別キャラ・他の保存領域が不変。切断・再試行の条件は第5節。 |
| S3 ロビー・他サーバー・統合版経路 | `network`、Lobby・Proxy・Geyser 拡張 | S0 | 既存の Velocity 転送、Java/統合版の参加、`/lobby` を往復。本人 UUID と選択キャラを保ち、ロビーの選択・TAB・プロキシ経由の操作を確認。通常参加と転送失敗の双方を試す。 |
| S4 ユーザー・認可 | `user` `whitelist` `webauth` `playeradmin` | S2・S3 | 初参加、BAN、許可リスト、権限、Web ログイン、管理操作・凍結を一般/管理者で比較。GUI、別名、再参加でも同じ許可範囲。 |
| S5 キャラクター・参加/退出 | `account` `player` | S2・S3 | 既存のロード・装備反映・参加通知を起点に、作成・切替・複製/削除・進行プリセット、モード、プレイ時間、AFK、死亡復帰・移動/回避を確認。別キャラ切替時は旧状態やタイマーを引き継がない。 |
| S6 チャット・運営連携 | `discord` `history`、共通メッセージ | S3・S4 | 通常・個別・管理通知・外部中継の宛先、活動履歴、外部停止時の挙動。二人で送受信し、当事者のみの文面・再転送の重複を確認。 |

### 画面・入力・リソースパック

| ID・担当 | Paper の入口 | 先行 | 作業と合格例 |
|---|---|---|---|
| U1 メニュー・設定・入力 | `menu` `playersetting`、`shared/interaction`・`shared/gui` | S3・S5 | 言語変更と日本語フォールバックは既存。メニューアイテム・コマンド・ホットバー・長押し/解除・オフハンド・戻る/閉じる・個人設定を比較。NPC/採集/武器が同じ入力を二重消費しない。 |
| U2 インベントリの配置・操作 | バッグ・装備・共通 GUI の holder、Dev2 `InventoryMenusLayout` | U1・G1 | 第4節の枠対応表を作り、収納物とクリック対象が一致することを両版で確認。各機能の画面は機能担当が検収し、U2 が画面一覧の抜けを確認する。 |
| U3 パック配信・画像・HUD | `resourcepack` `hud` `particle`、Geyser 拡張 | S3・U1 | Java パック配信は既存。メニュー背景、アイコン、装備モデル、フォント、ゲージ、アクションリング、ダメージ・予兆・粒子を両版で比較。受諾/拒否/旧キャッシュと、軽量設定での操作・予兆の判読も試す。 |
| U4 サウンド | `sound`、各機能内の再生・停止、両版のパック | S3・U3 | 第4節の手順でキー→音源→配布物→操作を照合。GUI、戦闘、報酬などの実際の契機、送信先、音量・ピッチ、停止を両版で聴取する。 |

### 所持品・成長・戦闘・生活

| ID・担当 | Paper の入口 | 先行 | 作業と合格例 |
|---|---|---|---|
| G1 所持品・装備・倉庫 | `inventory` `storage` | S2・S5 | バッグ・装備・ホットバー移動とプリセット適用は既存。倉庫、ゴミ箱、装備切替、上限/満杯、個体とスタックを試す。移動後に再接続し、数量と個体 UUID を照合。 |
| G2 アイテム使用・強化 | `item`、アイテム/エンチャント定義 | G1・S1 | 使用条件、耐久/修理、強化、セット効果、ポーション・袋・オーブ・フック・キャストディスク、アイテム共有を実際の使用経路で確認。失敗・中断時も消費/付与は仕様通り。 |
| G3 職業・能力値・転生 | `class` `playerclass` `status` `buff` `condition` `rebirth` | S5・G1 | 基礎値・職業・装備個体による最大HPと持ち替えを統合済み。[G3-A1 実機照合](#g3-a1-装備個体と最大hpの実機照合)。経験値、解放、バフや状態異常の重ね掛けと解除、転生前後の値と表示を同じキャラで比較。 |
| G4 スキルツリー・習得 | `skilltree`、ノード/構造・世代定義 | S1・S2・G3 | 前提、ポイント消費、習得・リセット、表示、通知、再接続を確認。確定操作の連打で二重消費しない。 |
| G5 戦闘・訓練 | `combat` `trainingdummy` | G2・G3 | 通常攻撃、命中、ダメージ、回避、死亡、訓練人形の計測を同条件で比較。Dev2 の NPC 左クリック処理と対 Mob ダメージを個別に確認。 |
| G6 プレイヤースキル | `skill`、職業別 executor とバインド | U1・G4・G5 | 通常・アクティブ・パッシブを登録 ID ごとに割当。詠唱→発動/中断→消費・再使用・効果消滅、Java/統合版の操作と本人/周囲への演出を照合。 |
| G7 Mob・スポナー・戦利品 | `mob` `spawner` `loot` | W1・G5 | Mob/NPC の役割を分け、AI、個別 Mob スキル、出現条件・上限・再出現、討伐者判定、ドロップを確認。再読込で二重湧きせず、討伐イベントは一度だけ届く。 |
| G8 採集・釣り | `gathering` `fishing` | W1・G1 | 採集点/復活、竿の使用、魚・エリア・ルール、失敗/中断・獲得を比較。成功時だけ在庫と依頼進捗が一度変わることを Q1 と結合確認。 |
| G9 ペット | `pet` | G1・W1 | 召喚、追従、収納・鞄、ワールド移動、退出→再参加を試し、個体と内容が一致。 |

### 経済・交流・進行

| ID・担当 | Paper の入口 | 先行 | 作業と合格例 |
|---|---|---|---|
| E1 通貨・売買・レシピ | `currency` `sell` `shop` | S2・G1 | 残高、売却、商品購入、レシピの素材・通貨・納品を照合。不足/満杯/通信断で残高と在庫を突合する。 |
| E2 市場・プレイヤー間取引 | `market` `trade` | E1・S3 | 出品→購入/取消、二人取引→確定/中断。双方の残高・個体を検証し、二人同時購入・片方切断でも所有者が一人に定まる。 |
| E3 パーティー | `party` | S3・S5 | 募集・招待・参加・退出・リーダー交代・チャットを複数人で試す。インスタンス入場資格と切断後の所属を確認。 |
| E4 特典・通知 | `vip` `donation` `channelboost` | S2・S3・E1 | アカウント特典、オンライン有償操作、寄付通知、チャンネルブーストをテスト用データで確認。チャネル移動・再送でも特典と消費が重複しない。 |
| Q1 依頼・掲示板 | `quest`、村長・受付、進捗イベント | S1・S2・G7・G8・E1 | 受注・一覧・破棄は既存。アイテム受注条件、採集イベント接続、討伐進捗、報酬付与が残る。受付→条件達成→受取→再参加まで、消費と報酬を正確に一回ずつ確認。 |
| Q2 メール・ログインボーナス | `mail` `loginbonus` | S5・G1・E1 | 未読数表示、一覧/本文、添付受取、定期通知、日付境界、受取済み復元を比較。アカウント/キャラの単位を維持。 |
| Q3 ガイド・冒険記録 | `guide` `adventurerecord` | Q1・Q2・G7 | 初心者案内、章進行・自動通知・章報酬、討伐/ダンジョン/ドロップの記録・開示条件を照合。過去の進行から再開し、既達報酬を再付与しない。 |

### ワールド・インスタンス

| ID・担当 | Paper の入口 | 先行 | 作業と合格例 |
|---|---|---|---|
| W1 ワールド・配置・移動 | `world` `worldplacement` `teleporter` | S1・S5 | 既存の3ワールド、地形読込、通常 NPC 表示と受付を足場に、スポーン/帰還、ウェイストーン解放、配置の読込・編集・再読込を照合。ワールド・座標・向き・配置数が再起動後も一致。 |
| W2 設置表示・建築運用 | `textdisplay` `serverrecord` `builder`、AstralArchitect | S4・W1 | 表示・記録の生成/撤去、権限付き建築 GUI、範囲選択・schematic と外部建築サーバーの境界を決める。WorldEdit/FAWE 依存操作を選んだ環境で完遂し、一般ユーザーは実行不可。 |
| W3 ボス | `boss`、個別 encounter | G7・E3・W1 | 入場→専用インスタンス→ギミック→勝利/全滅/離脱→帰還。報酬・参加者・観戦者と終了時のタスク/Entity 解放をボス ID ごとに確認。 |
| W4 ダンジョン | `dungeon`、部屋・ドロップ定義 | G7・E3・W1 | 地図耐久、部屋生成、鍵・宝箱・報酬・帰還、途中切断を確認。同時に二組で入り進行、Mob、戦利品が混ざらない。 |
| W5 防衛戦 | `defense`、管理 Web からの開催 | G7・E3・W1 | 開催→参加/離脱→ウェーブ→終了/精算を確認。途中再起動と二重精算、運営側の表示も試す。 |

### Paper コマンドから担当を引く

表内は先頭の `/` を省略。以下は基準の74登録名で、各担当はサブコマンド・別名も同じ操作で検収する。Dev2 専用入口（例 `/equipment`）と Paper の入口（例 メインメニューの装備枠）の双方を通す。

| 担当 | 登録名 |
|---|---|
| S0・S1 | S0 `test` ／ S1 `masterdata` |
| S3・S4 | S3 `lobby` ／ S4 `user ban uperm uuid whitelist wl web` |
| S5・S6 | S5 `account am player pi flyspeed` ／ S6 `message adminmessage adminmsg` |
| U1・U3・U4 | U1 `menu setting` ／ U3 `particle p` ／ U4 `sound` |
| G1・G2 | G1 `inventory trash g gomi storage` ／ G2 `item showitem si enhance` |
| G3・G4・G5・G6 | G3 `status statusbuff level exp class` ／ G4 `skilltree testskilltree` ／ G5 `dummy` ／ G6 `skill` |
| G7・G8・G9 | G7 `mob npc mobspawnerdisplay`（配置操作は W1 と結合）／ G8 `gathering` ／ G9 `pet` |
| E1・E2・E3・E4 | E1 `currency c gold sell shop` ／ E2 `market send` ／ E3 `party pt` ／ E4 `server-info` |
| Q1・Q3 | Q1 `quest` ／ Q3 `guide` |
| W1・W2 | W1 `world wtp adminitem teleporter worldplacements instancetp` ／ W2 `textdisplay serverrecord builder bg` |
| W3・W4・W5 | W3 `boss bosstp` ／ W4 `dungeon dungeontp drop` ／ W5 `defense` |

## 4. インベントリの配置とリソースパックの音を照合する

### U2｜画面に見える枠、押した枠、保存先を合わせる

[GUI 対応表](../50_resourcepack/GUI_COVERAGE.md) の画面系列から各担当に割り当てる。通常の所持品・クラフト枠・金床・統合版フォーム・HUD も対象にする。各画面の実際の open・描画・クリック処理を結び、**入口／版と表示モード／上段・下段・物理枠／表示・アイコン／押した結果／保存先／戻り先**をチャットの記録に1行ずつ残す。ページ送り、空・満杯、ロック中、権限不足、確認ダイアログで配置や操作が変わる場合は行を分ける。

| Paper で再現する操作 | 比較する位置・観察結果 |
|---|---|
| バッグを開いて1行スクロール | 画面の物理枠は0始まり。内容は **9–16、18–25、27–34** の8列×3行、右列は **17＝上、26＝情報、35＝下**。初期位置の物理9は保存先 `BAG 1`、1行下げると `BAG 9`。右列へのクリックで所持品が移動しない。 |
| ホットバー・装備を入れ替える | ホットバー物理0–8と保存先1–9を照合し、副手を別に試す。装備画面は **10＝スキル本、11/20/29/38＝頭/胴/脚/足、19/21＝主手/副手**。アクセサリーやペット枠、予約枠にも同じ確認を行う。表示アイコン、装着中の個体、再参加後の個体を照合する。 |
| メイン→装備→戻る→閉じる | Paper はメインの **12＝装備、49＝閉じる**、装備の **49＝戻る**。基準コミットの Dev2 装備は **45＝バッグ、49＝操作モード、53＝プリセット**。担当はこの差を解消するか、操作変更の合意を記録する。閉じた後にプレイヤー自身の所持品とホットバーが復元されることも確認。 |

Paper の [バッグ枠](../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/feature/inventory/service/NormalInventoryLayout.java)・[メイン画面](../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/feature/menu/view/screen/MainMenuScreenView.java)・[装備画面](../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/feature/menu/view/screen/EquipmentMenuScreenView.java) と、Dev2 の [枠変換](src/main/java/dev/astralrecord/dev2/feature/inventory/gui/InventoryMenusLayout.java)・[実際のクリック処理](src/main/java/dev/astralrecord/dev2/feature/inventory/gui/InventoryMenus.java) を同じ操作で読む。

Java、統合版の Classic/Pocket と対象フォームで、パック適用時・未適用時のスクリーンショットと操作結果を対で残す。背景と当たり判定のずれ、タップ、連打、Shift・数字キー・ドラッグなど対応する入力、キャンセル・途中切断を確認する。絵柄の正本は [GUI アイコン定義](../50_resourcepack/gui-icons.json)、Java の背景は [java-gui-native](../50_resourcepack/java-gui-native)、統合版 UI は [bedrock/ui](../50_resourcepack/bedrock/ui)。移動試験は画面を開き直し、個体 UUID と数量まで照合する。

### U4｜音源の収録からゲーム内で聞こえる瞬間まで追う

1. 基準の [sounds.json](../50_resourcepack/assets/astralrecord/sounds.json) は **65イベント**、[sounds 配下](../50_resourcepack/assets/astralrecord/sounds) は **81個の Ogg**。イベントと音源が一対多になるものもある。両者を突き合わせ、武器、GUI、挑戦カウントダウン、ボス、クリア、レベルアップ、焚き火に担当 ID を付ける。
2. Paper の [GameplaySound](../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/feature/resourcepack/service/GameplaySound.java)、[GUI の共通処理](../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/shared/gui/sound)、個々の `playSound`・`stopSound`、`/sound`、アイテム・スキル・採集マスターの音指定を照合する。標準音を直接使う操作にも担当を付ける。Dev2 の Java パック要求・結果通知は既存。基準時点で専用音の再生と統合版の対応通知の取り込みは未確認。
3. ローカルで `pwsh -File .\50_resourcepack\scripts\build-resourcepack.ps1` を実行して両版の配布 ZIP を検査する。Java の定義と Ogg、生成された統合版の `sounds/sound_definitions.json` と Ogg、能力ごとの版マーカーを照合。Java はマニフェスト・URL・SHA-1 と適用結果、統合版は Geyser 拡張→Proxy→ゲームサーバーへの接続別の対応通知を照合する。`campfire.recover` は Java 専用。[パック仕様と生成手順](../50_resourcepack/README.md)
4. 各イベントについて **ゲーム内の契機／キー・候補音源／聞き手と位置／カテゴリ・音量・ピッチ／回数・停止条件／非対応時の挙動** を記録する。対応版、未適用または旧版で、本人と別プレイヤーが実際の操作を行い聴取する。

| 試験場面 | 合格例 |
|---|---|
| GUI 上段の装飾枠を通常クリック | 対応パックでは `astralrecord:gui.dummy` が操作者に1回。拒否音が重ならず隣の人は無音、所持品も変化しない。 |
| 剣で通常攻撃／挑戦を中断 | `combat.attack.sword` から3候補の Ogg が解決する。接続ごとの対応音を試聴。挑戦カウントダウンは中断時に停止し、再入場時に前回の音が残らない。 |
| ボス部屋クリア／通常部屋・失敗・報酬画面再表示 | `dungeon.clear` は成功時の在室参加者に1回。後者の操作では0回。対象外のプレイヤーにも漏れず、非対応接続では仕様の標準音になる。 |

## 5. 各チャットの完了条件

- [ ] **入口と後始末**　Paper の通常操作と同じ開始条件・権限で Minestom の登録入口まで到達する。正常、失敗、二重入力、切断、再参加、再起動を試し、終了した画面・タスク・Entity・遅れて返った API 応答が次のセッションを変更しない。
- [ ] **旧データを往復**　隔離した検証データで、Paper にあるキャラ・装備個体・進捗を読み、Minestom で1操作し、再参加または Paper から結果を再読込する。所有者 UUID、選択キャラ、数量・残高、版、未変更フィールドを比較する。Paper の保存参加12件はプレイ時間・アカウント・ウェイストーン・設定・冒険記録・操作・ガイド・ログボ・依頼・習得・バインド・ツリー。担当外の値が空で上書きされていないことも確かめる。
- [ ] **障害と同時操作**　古いセッション/版の更新を拒否し、タイムアウトで保存結果が不明なら同じ操作 ID・同じ内容で照会/再送する。購入・報酬・取引は先行保存を確認し、同時確定や通信断でも付与・引落しが各1回になる。HTTP 待機でゲームの tick を止めない。[既存の保存契約](../00_docs/10_AIパーソナライズ/プラグイン/プレイヤー状態の保存.md)
- [ ] **プレイヤーへの結果**　該当機能の Java/統合版画面、入力、音、パック非対応時の操作を確認。受け入れ結果は基点 SHA・クライアント版・パック版・入力・期待結果・実測・証跡とともに返す。未実施の版やシナリオを明記し、後続担当を付ける。
- [ ] **変更の検証**　既存テストを実行し、データ保全・スロット変換・版競合など共通不変条件に不足があればテストを追加。コンテンツ固有の値は対象バリデーター、操作・画面・音はゲーム内で確認する。以下は作業ルートから実行する**配布を伴わない** Dev2 の検査。JDK 25 と Maven が必要。依存がキャッシュ済みなら `-Offline` を追加できる。

```powershell
.\60_tool\19-minestom-dev2-deploy.bat -BuildOnly
```

この入口は Maven の `clean verify`、成功テスト件数、固定 Minestom のハッシュ、`05_minestom/target/server.jar`、辞書、起動スクリプトを検査する。API・filebase・パック・Proxy・Geyser を変更した場合はその成果物も検証する。filebase の型・列挙・参照が変わるときは編集ツールと旧読込側の互換性を確認する。

### G3-A1 装備個体と最大HPの実機照合

2026年12月5日、Java 26.3 で `AstralRecord#0`（キャラLv1・冒険者職業Lv13）を使用した。Paper は装備画面を閉じて確定した後の `/status` 表示、Dev2 はクライアントの最大HP属性を測った。ノクスヘルム `20a00009` は同じ装備個体UUIDの1個を両版の装備とバッグで照合した。

| 操作 | Paper 最大HP表示 | Dev2 最大HP属性 |
| --- | ---: | ---: |
| 装備を外した状態で参加 | 226 | 219.4 |
| ノクスヘルムを着用 | 231 | 224.4 |
| 簡素な武器と木の釣り竿を持ち替え | 231 | 224.4 |
| ヘルムを着けたままロビー経由で再参加 | 231 | 224.4 |
| ノクスヘルムを取り外し | 226 | 219.4 |

着脱による最大HPの増減は両版で5。絶対値は装備を外した状態でも差があり、Paper は整数表示する。実機で使った主手2品のHP補正は0。上限が変わる持ち替えと、装備画面の選択・保存後の最終枠での反映は `HeldSlotHealthTest` で検証した。試験後に付与したヘルムを回収し、退避していた所持品の数量と選択枠の復元を保存データから確認した。

95テストが成功した `db9d6142310e23ab9e3b6454fb9bfc38534e511a` をDEV-01で03:37から再起動配布し、起動・参加と配布JARのSHA-256 `EFCC6DDAD5638012D64EAD11B5A951895812D45A816091BA62CDA0FB83DAFA44` の一致を確認した。Dev2で適用したJavaパックのSHA-1は `0761d0ebb680f7ee395e8ef3365970748fa58a7d`。装備以外の補正内訳と統合版の照合はG3の残件。

## 6. 共有ファイルの統合と正式切替

### R1｜マージ担当が1件ずつ統合する

1. 実装前に共有箇所の編集担当を決める。`Main.registerEvents/registerCommands`、`AstralApi`、`MasterData`、保存の版・セッション、共通入力、辞書と配布リスト、GUI/音のカタログが対象。共有契約が未確定なら小さい先行変更で型・イベント・所有者・失敗時の動作を確定し、後続はそのコミットを基点にする。各チャットから共有登録は一度だけ取り込む。
2. 担当の差分・先行 ID・第5節の結果を確認。専用ブランチで対象ファイルだけを stage・コミットしてから **最新のローカル `develop` にリベース**する。競合がなくても双方の変更を読んで、イベントの二重登録や優先順、コマンド別名、同じ辞書キー、保存欄の消失、GUI 枠の取り合い、パックの旧ハッシュを確認する。
3. リベース後の組合せで Dev2 ビルドと独立環境で可能な境界試験を行う。例は「ロビー→参加→装備変更→退出→再参加」「村長→討伐→報酬→所持品」「2人で取引→片側切断」「画面の戻る→音1回→所持品復元」。共有 Dev2 が必要な実機項目は試験担当とともに記録する。`develop` が進んだら再リベースと影響範囲の再検証を繰り返す。その後、統合担当が **`develop` 側で `git merge --no-ff <担当ブランチ>`** を実行し、マージ先 SHA で対象検証と登録を再確認する。[統合手順](../.codex/skills/astralrecord-code-version-commit-develop/SKILL.md)
4. Dev2 で実機確認する版を一つに揃える。新クラス・登録・辞書・依存を伴う配布は DEV-01 で無人を確認し、再起動付きの 01/19 番で実施する。02 番のホットスワップはロード済みクラスの対応するメソッド本体の変更用。切替候補は通常起動から試す。デプロイを実行した担当が対象版・配布物ハッシュ・開始/終了状況を記録する。[Dev2 配布手順](../60_tool/19-minestom-dev2-deploy/README.md)

### R2｜運用担当が正式移行を判定する

| 順序 | 実施・記録すること | 次へ進む条件 |
|---|---|---|
| 1. 対象を締める | S0 から W5 の全 ID と枝番、R1 の統合結果を確認。作業開始後に Paper へ増えた機能・マスター・資産を基準 SHA との差分から再集計。外部継続の Lobby・Proxy・Geyser・建築経路も通す。 | 未割当・未検収・重大な回帰が0件。代替/廃止は合意記録があり、実機合格はマージ後の版に結び付いている。 |
| 2. リハーサル | 本番相当の隔離環境で旧 Paper のデータを退避→復元→Minestom へ接続→保存→旧側から読戻す。API/DB・配置・ワールド・パック・辞書・個人設定・Proxy 経路・旧成果物を揃え、復元所要時間と担当者を記録。 | 本番用の配布先・起動/停止・接続先切替・旧版復帰の具体手順を運用担当が確認済み。DB 変更は旧版と共存できる順序で適用・再実行・復元できる。 |
| 3. 切替前 | 対象チャネル・時刻・責任者を決め、Paper の新規入場を止める。退場・保存・処理中取引の確定後に最終退避し、共有データの書込主体を切り替える。API の接続先、内部 CA、Velocity 鍵、サーバー ID、クエスト保存用の定義世代・公開版・ランタイムキー、パックの URL/ハッシュを対象環境で照合。 | 旧・新が同じキャラを同時に書き込まない。新側の起動・マスター版・ワールド・接続の準備が揃う。 |
| 4. 段階公開 | テスト参加者で Java/統合版から参加→装備→依頼/戦闘→取引→退出→再参加。合格後に対象チャネルを順に開く。Paper 時の同時接続条件を基準に、tick 時間・保存失敗/滞留・切断率・パック失敗・例外を比較する。 | 事前に運用側が記録した許容値と観察時間を満たし、取得・消費・再接続後のデータが一致。 |
| 5. 異常時の切戻し | 所持品消失・重複、誤権限、保存不一致、参加不能などで公開を停止。新規入場を閉じ、進行中操作と最終書込を特定し、新側を正常停止。切替後の正当な更新を維持/照合してから旧 Paper と Proxy 経路を戻し、試験ユーザーで読書きと再接続を確認。差分の保全が未確定なら受付を閉じたまま復旧する。 | 旧経路の復旧とデータ照合を運用担当が確認。Dev2 の `19-minestom-dev2-deploy.bat -RecoverOnly` は中断した配布ファイルと稼働状態の復旧用。本番 DB・プレイヤー進捗はリハーサル済みの復元経路で扱う。 |
| 6. 完了 | 公開した Git SHA、JAR/両版パック・API/DB・マスターの版、試験記録、判定者、日時、旧版保管場所と保管期限をこの ID に記録。 | 運用担当が正式移行を宣言できる。 |

**正式移行の記録欄**　判定：未実施 ／ 対象チャネル：― ／ 公開版・証跡：― ／ 判定者・日時：― ／ 旧版保管先・期限：―
