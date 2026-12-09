# AstralRecord ゲームサーバー（Minestom）

`05_minestom/` は AstralRecord ゲームサーバーの主系統です。開発環境では Dev2 として運転します。旧 Paper 版の機能を引き継ぐときは、[Paper 移行台帳](PAPER_MIGRATION.md) で既存実装・前提・未検収の操作を確認します。

Dev2 は Java 25 と Minestom の Minecraft 26.3 正式版（`2026.12.07a-26.3`、プロトコル 777）で動作します。ゲームサーバー、既存 REST API の参照、言語設定はすべて Java で実装しています。

陽冠のサンバードの `-Dastralrecord.boss.sunbird.experimentalMechanics=true` は、隔離環境で専用技4種とバードメテオを試す設定です。既定は無効です。旧版の場外処理・瞬間移動・帰還タックルも検証対象です。専用リソースパック演出と実機検収が済むまでは稼働チャネルで有効にしないでください。

セレネアの試験用設定は既定で無効です。隔離環境でのみ確認します。

- `astralrecord.boss.selenea.experimentalMechanics`: 専用会場の通常技・大技、月影渡り、跳躍床。
- `astralrecord.boss.selenea.experimentalSupport`: 上記と併用し、写本守・転送門・残像・爆発を試験。
- `astralrecord.boss.selenea.verifiedVelocityPackRoute`: 内部チャネルをクライアントから転送しない AstralRecordProxy と非公開の Modern Forwarding 経路を確認した環境でのみ、統合版の適用通知を受ける。

Java の外観は、配布物ハッシュと互換版 `java.seleneaPresentation="1"` が一致し、同じ接続でパック適用に成功した場合だけ切り替えます。統合版は対応 Geyser/Velocity の適用通知が必要です。未適用時は標準ウィッチと粒子を使います。両版で画面・音・跳躍の高さ・遅延適用を確認するまでは稼働環境に広げません。

ジャストドッジの専用演出は、Java では対応パックを適用した接続だけに表示します。統合版の専用演出は既定で無効です。非公開の Modern Forwarding、クライアントから内部チャネルを転送しない AstralRecordProxy、対応 Geyser 経路を隔離環境で確認した場合に限り、`astralrecord.skillEffects.verifiedVelocityPackRoute=true` で適用通知を受けます。専用演出が無効でも、標準の音と粒子は残ります。

Java 版では配布マニフェストで対応が確認できるパックを適用すると、討伐報酬とダンジョン・ボスの勝利リザルトが専用の枠で表示されます。ダンジョンをクリアしたときは、その場にいる参加者にファンファーレが一度だけ鳴ります。レベルアップ音にも対応版を使います。未適用の接続や旧版パックには、標準の表示と効果音を使います。枠に収まらない長いリザルトも標準の表示で内容を確認できます。

統合版のボス・ダンジョン開始画像と短音は既定では標準表示です。非公開の Modern Forwarding、内部チャネルをクライアントから転送しない AstralRecordProxy、対応 Geyser パックを検証した環境だけで `astralrecord.challengeCountdown.verifiedVelocityPackRoute=true` を指定します。各接続で既存の適用通知を確認できた場合だけ専用画像と音に切り替えます。 ダンジョンクリア音も同じ検証済み経路で `astralrecord.dungeonClearSound.verifiedVelocityPackRoute=true` を指定し、クリア音パックの通知を受けた接続だけ専用音に切り替えます。

釣りの試験起動は既定で無効です。`astralrecord.fishing.loopbackPreview=true` を指定し、ゲームの待受・共有API・配置APIがすべて数値ループバックの場合に限り、隔離検証用の釣りを組み込みます。釣果の確定先は隔離APIのSQLです。所持品の送信中は同じ操作IDと内容をメモリに保持します。ここではプレイヤー本人による魚の討伐を検証し、稼働環境への配布やペット攻撃の検証は対象外です。

ペットの基本戦闘の試験起動も既定で無効です。隔離環境でゲームとAPIを数値ループバックに限定したうえで、`astralrecord.pet.basicCombatPreview=true` を指定すると、索敵・追跡・基本攻撃の検証ができます。ペットの支援スキル、被弾・死亡と運用環境の適用は対象外です。

## 開発と検証

Java の正本は `05_minestom/src/main/java/dev/astralrecord/dev2`、日本語辞書は `05_minestom/config/lang` に置きます。起動、ゲーム機能、共有 API 連携の責務は[設計目次](docs/ARCHITECTURE.md)を参照してください。

作業ツリーのルートから `60_tool\01-deploy-debug.bat -BuildOnly` を実行すると、サーバーをビルドし、配布 JAR を確認できます。ローカルの JDK 25 と Maven を使う場合は `mvn -f 05_minestom/pom.xml clean verify` を実行します。

Dev2 の再起動付き配布は[01番](../60_tool/01-deploy-debug/README.md)、稼働中のメソッド本体のホットスワップは[02番](../60_tool/02-deploy-debug-plugin-only/README.md)、配布の復旧は `01-deploy-debug.bat -RecoverOnly` を使います。[配布・復旧の詳細](../60_tool/19-minestom-dev2-deploy/README.md)

運転先の `99_Dev/config` には API 接続設定、内部 CA、Velocity 転送鍵、パック配信設定を置きます。共有 DB にクエストを保存するには `skilltree-definition.json` に既存 API が配布する定義原文を、`skilltree-runtime.json` にその SHA-256（`generation`）、公開版番号（`publication_revision`）、ゲームサーバー用ランタイムキー（`runtime_key`）を設定します。Dev2 は自身のサーバー ID と起動ごとのセッションを使います。これらの環境固有ファイルとプレイヤーデータはデプロイ先で管理します。

スキルツリーの閲覧と選択画面は既定で表示します。表示を止めるには `-Dastralrecord.skilltree.preview=false`、統合版だけ止めるには `-Dastralrecord.skilltree.bedrockPreview=false` を指定します。既定では閲覧と習得済みの能力補正の反映のみです。能力補正を一時停止する場合は `-Dastralrecord.skilltree.modifiers=false` を指定します。この場合は新規習得も停止します。習得と保存を検証する場合は従来どおり `-Dastralrecord.skilltree.preview=true` と `-Dastralrecord.skilltree.unlock=true` の両方を明示してください。初期ポイントは既存の使用許可と同じ設定を参照し、通信断後は新規保存せず元の操作を照会します。振り直しとWeb編集は未対応です。

## 参加と確認

Java 版 26.3 でロビーのサーバー選択を開き、カボチャの「Dev2 に接続」を選びます。ロビーと Dev2 の間では Velocity modern forwarding を使用します。統合版の入口は既存の Geyser と Floodgate です。

| 操作 | 内容 |
| --- | --- |
| 参加 | データロードの開始を表示し、既存キャラクターの装備・バッグ・ホットバー反映後に参加通知、ロード完了と規約を表示 |
| `/inventory`、`/equipment` | バッグの表示更新と装備画面。GUIを開いている間も、バッグ右端の矢印で表示行を切り替えられる。所持品・ホットバー・装備の変更はその場で反映し、まとめて保存 |
| メインハンドに武器を持って攻撃操作 | Java 版は左クリック、統合版は攻撃ボタン。武器に応じた近接攻撃・弓矢・魔法弾で敵を攻撃 |
| `/skill gui`、メニューの「スキル」 | 習得スキルを確認し、使用するスキルをバインドする |
| `/skilltree help`、`/skilltree node highlight [true\|false]`、`/skilltree node filter [ステータス[:ステータス…]]` | 初期ポイントを確認し、自分の画面でスキルノードや指定した能力値を持つノードをビームで強調する。`node filter clear` で絞り込みを解除 |
| 武器を持って「使う」 | Java 版は視点で選択し、攻撃で発動する。スキルを1枠だけ設定している場合は即時発動。統合版は仮想ホットバーの1～8から選び、攻撃で発動、「使う」で取り消す |
| 倉庫NPCを右クリック、または統合版の「使う」 | 下段のバッグ・ホットバーから預け、上段の倉庫から取り出す。選択中のキャラクターの倉庫へ保存 |
| `/trash`（`/g`、`/gomi`）、メニューの「ゴミ箱」 | 破棄する品を仮置きし、確認画面で破棄を確定。閉じると未確定の品を所持品へ戻す |
| `/item` | 管理用アイテム一覧を開き、カテゴリ・レア度・タグで絞り込んで取得する |
| `/item load <itemId>`、`/item get <itemIdまたは名前> [数量] [プレイヤー名]` | 管理者とコンソール向け。公開済みマスターの照合・再読込とアイテムの付与。コンソールから付与するときはプレイヤー名を指定 |
| `/enhance <装備名> <強化値\|+増分\|-減分> [プレイヤー名]` | 管理者とコンソール向け。対象のバッグにある装備の強化値と耐久値を変更。装備名はタブ補完のバッグ番号付き指定にも対応 |
| `/currency`、`/c`、`/gold` | 通貨別の残高を表示。下段の通貨をクリックするとカレンシーへ移す。ゴールドの合計はメニューのカレンシーアイコンと両替所で確認でき、星核を持つと残高画面からも両替所を開ける |
| `/sell`、`/shop <ショップ名またはID>` | 売却品の選択、商品購入・レシピ交換。売却コマンドは管理者用で、一般プレイヤーは買取NPCから利用。ショップコマンドは公開店舗を開く |
| `/market`、マーケット仲介人 | 出品・購入・取り下げ・売上受取。コマンドは管理者用。オンライン中のWeb購入は確定後にメールで受け取れる。保留の確認は参加直後とマーケットを開いた直後、それ以外は20〜30秒ごと |
| `/send <プレイヤー名>` | 拠点またはスキルツリーワールドにいる同一サーバーの相手へ、選択した品とゴールドを送る |
| 通常インベントリ右側の情報アイコン | 所持オーブの一覧を開く。オーブを選び、使用できる装備を確認 |
| `/lobby` | 確定待ちの変更と選択スロット・視線を保存し、ロビーへ戻る |
| `/astral` | 登録情報を表示し、現在選択しているキャラクターを再読み込み |
| `/astral character` | 選択キャラクターのレベル、職業、経験値、所持品・装備・習得スキルの件数を確認 |
| メニューの「プレイヤー情報」「プレイヤー一覧」、`/pi`、`/player info` | 本人の能力値・装備・クラス・習得スキルを確認。他のプレイヤーは一覧またはプレイヤー名指定で名前・レベル・クラスを確認 |
| `/setting` | 表示言語を本のアイコンから選択 |
| 村長を右クリック、または統合版の「使う」 | スタリット・ノクスの「村長の依頼」で討伐依頼を受注。対象を倒した後、同じ掲示板で報告して報酬を受け取る |
| `/quest` | 選択キャラクターの受注一覧・進捗・破棄の確認 |
| メニューの「パーティー」、`/party`、`/pt` | パーティー画面で作成・招待・メンバーを確認。掲示板はパーティー画面から開き、戻るボタンでパーティー画面に戻る |
| `/guide` | ガイドの章一覧、手順と進み具合を表示。章の達成報酬はメールで自動送付 |
| `/pet` | 管理者向けのペット施設、`name` で改名、`level` で成長度を設定。通常の装備と解除はバッグ・装備画面から |
| `/server-info` | 全チャンネルのEXP・DROPブーストと残り時間を表示 |
| `/astral language ja`、`/astral language en` | 表示言語を選択。`en` は英語辞書（`config/lang/en.json`）がある間だけ選べ、ない間は「準備中」と案内する。訳文がない項目は日本語にフォールバック |
| `/astral npcs` | 通常 NPC の定義数・配置数を表示 |
| `/astral world starlit_nox`、`skill_tree`、`skyhaven_isle` | 指定したワールドの開始地点に移動 |
| `/astral world arneria_island` | 地形が配置済みの Dev2 でアルネリア始まりの島へ移動 |

### Dev2 のリソースパック

Java 版リソースパックの配信元は `config/resource-pack.json` で選びます。固定配信では `url`（HTTPS）、`sha1`（40桁）、`force`（必須適用なら `true`）を指定します。パック更新時は URL と SHA-1 を一緒に更新します。

マニフェスト方式を使う場合は `public_base`（プレイヤーがアクセスできるパスなしの HTTPS 公開基点）と `action_ring_panel`（期待する小文字64桁のパネル版）を指定します。起動時に既存 API のマニフェストを取得し、公開基点の `/resource-packs/java/<sha1>.zip` で配信します。取得に失敗した場合や SHA-1・パネル版が一致しない場合は起動を中止します。この方式の `force` は既定で `true` です。マニフェストの更新は再起動時に反映されます。

[05 番で API とパックを配布](../60_tool/05-deploy-api-resourcepack/README.md)し、成功後に 01 番を実行してください。固定配信から移行するときは `url`・`sha1` を削除し、公開サイトの HTTPS 基点を `public_base` に、配布済み API マニフェストの `java.actionRingPanel` を `action_ring_panel` に設定します。パネル版を変更した配布では、再起動前にこの値も更新してください。

必須の Java パックは入場前に要求し、適用完了を最大60秒待ちます。辞退・失敗・時間切れの場合は再参加を案内します。任意パックは初回スポーン後に要求します。対応パックを適用すると、専用フォントで左上にガイドの章と次のステップ、受注中の依頼を表示します。右上には現在地と装備スキルのクールタイム、画面下には HP・MP・ENG と個人情報を表示します。マニフェスト方式のカスタム GUI は適用完了と `guiTheme: "1"` が揃うと有効になります。パック未適用時や統合版では、アクションバーの標準文字で HP とクエスト進捗を読み取れます。統合版への配信は Geyser が担当します。

ダンジョン・ボスの挑戦情報は、対応する Java パックでは右上の HUD、統合版とパック未適用時は標準サイドバーに表示します。参加確認・準備・開始待ちに続いて、経過時間、死亡数、参加者、ダンジョンの攻略部屋数とクリア後の帰還までの時間を表示します。

ダンジョン・ボスの死亡数は、復活待ち時間が終わって通常復帰するときに増えます。上限に達していても復活陣を使えます。復活陣や勝利で復帰すると、保留中の死亡数を消費しません。復活待ちで退出・切断するとその死亡が確定します。通常復帰後はボス戦で5秒間、ダンジョンで3秒間、黄色く発光してダメージを受けません。

モブの頭上には名前とHPゲージを表示します。HPは数値や見出しを付けず、名前より狭い横棒で残量を示します。シールドを持つ個体には水色のゲージを添えます。フィールドの遠距離攻撃と樹光陣の詠唱中は、名前の上に技名と発動までの詠唱ゲージを重ね、残り3分の1で赤に変えます。Java版では待機中に半透明になります。移動・HP変化・詠唱の最後から1秒間は不透明で表示します。統合版では待機中の文字を減光します。HPをボスバーに表示する防衛核と釣りの解放個体は頭上に名前だけを表示します。Java版では配布マニフェストの `mobOverhead: "1"` と同じSHA-1のパックを適用すると専用字形になります。`mobCombatCues: "1"` も一致すると、HPを幅42ピクセルの細いゲージにし、シールドはその1ピクセル下の帯として同じ行に重ね、詠唱に警告の紋章を使います。同じ接続には、遠距離攻撃の詠唱中にモブの足元から標的の足元へ向けた射線の帯（標的距離と発動射程の大きい方より4ブロック先まで。弾の最大到達距離が上限）と発射の瞬間に先端へ届く充填を、樹光陣には着弾範囲の円と着弾の瞬間に縁へ届く充填を表示します。予告は表示だけで、攻撃の判定と時刻は変わりません。統合版と未対応の接続では、従来の粒子と頭上の詠唱ゲージで確認できます。統合版は既存の開始演出またはダンジョンクリア音の検証済みVelocity経路で、Geyserから名札対応パックの適用が通知されると専用字形になります。名札だけの運用では、同じ経路を確認して `astralrecord.mobOverhead.verifiedVelocityPackRoute=true` を指定します。

メニューの道具を使うと、メインメニューを開きます。Java 版で、配布マニフェストの `menuPanel: "1"` と同じ SHA-1 のパックを適用した接続では、目の前にパネルとして表示します。W A S D で選び、スペースで決定、スニークで閉じます。プレイヤー設定も同じ形式で開き、W S で項目、A D で値、W で上端のタブを選びます。設定は戻る・閉じるときに保存します。操作中は見えない座席に乗せて移動を止め、攻撃・アイテムの使用・持ち替え・捨てる・F キーも受け付けません。攻撃を受けたとき（盾や回避で防いだ場合も含む）、ほかの機能に移動させられたとき、ほかの画面が開いたとき、パネルの上で開いた所持品画面を操作したときは閉じます。挑戦開始のカウントダウンなど、ほかの機能がタイトルを出すときは先に閉じ、その表示が消えるまではチェスト画面で開きます（`shared/hud/TitleYield`）。プレイヤー設定の「メニューの形式」（`MENU_STYLE`）でチェスト画面を選べます。統合版とパック未適用の接続はチェスト画面で開きます。文言は `config/lang/ja.json` の `menu_panel_*` と `setting_tab_*` です。字形の詳細は [リソースパックの説明](../50_resourcepack/README.md#キー操作メニュー) を参照してください。

日本語の文面は `config/lang/ja.json` にあります。表示言語の選択は共有設定（`dbo.user_setting` の `LANGUAGE`）に保存し、サーバー間で引き継ぎます。共有設定を取得するまでは日本語で案内します。

### ユーザーとキャラクターの管理

| 操作 | 内容 |
| --- | --- |
| `/user permission`、`/uperm` | 登録ユーザーの権限を `PLAYER`（0）または `ADMIN`（99）に変更 |
| `/ban` | 登録済み Minecraft ID に無期限または日数指定の BAN を設定 |
| `/whitelist`、`/wl` | ローカル運用で許可リストを切り替え、Minecraft ID を指定して追加・削除 |
| `/account`、`/am` | キャラクターの作成、改名、切替、UUID 照会、モード変更（`/am`）、複製と上書き確認、削除 |
| `/exp <正の整数> [プレイヤー名]` | 管理者が対象キャラクターにプレイヤー経験値を付与する。対象を省略すると本人。コンソールからは対象名を指定 |
| `/test`、`/test nexus <a\|b>` | ゲーム内の管理者が固定スキンを自分の前に10秒間表示する。通常プレイヤーモードのキャラクターでは、指定したテスト起源のネクサスの聖典も取得できる |
| `/testskilltree [ワールド名]` | 管理者またはコンソールが対象ワールドの表示を集計する。省略時は `skill_tree` が対象で、ゲーム内では自分の描画状態も表示 |
| `/gamemode <survival\|creative\|adventure\|spectator> [プレイヤー名]` | 管理者によるゲームモード変更。省略時は本人。コンソールでは対象名を指定する |

初参加では共有 API にユーザーとスロット 0 のキャラクターを登録します。再参加では保存済みの選択を取得します。選択を切り替えるときは旧キャラクターの所持品、選択スロット、視線を保存します。

既定では共有 API が Dev2 チャンネルの BAN と参加可否を判定します。管理画面に Dev2 チャンネルを登録し、ゲーム内から BAN を更新する場合は `config/user-management.yml` の `api.networkModerationKey` を設定します。中央管理時の許可リストは管理画面で変更します。ローカルでの運用には同じファイルで `network.enabled: false` を指定し、Paper の `plugin.whitelistEnabled`、`plugin.whitelistUsers`、`plugin.debugUsers` を設定します。

管理コマンドは実行時に共有 API で実効管理者権限を確認します。デバッグユーザーの例外は `/user permission` と `/uperm` に適用します。DB の管理者には、Java 版の F3＋F4 と F3＋N で必要な権限レベル2を接続中に同期します。チャットとキー操作は同じ権限確認を通り、クリエイティブとアドベンチャーへの変更でキャラクターモードを保存します。サバイバルとスペクテイターへの変更は管理者モードのキャラクターで利用できます。

開発環境で進行プリセットを使うには、`config/api.json` の `placement_environment` を `dev`、`progression_presets_enabled` を `true` にして起動します。ゲーム内の管理者が `/account progression <プリセットID> [プレイヤー名] [レベル]` を実行すると、対象が選択中の通常プレイヤーモードのキャラクターに適用されます。プレイヤー名を省略すると自分が対象です。

例として `/account progression adventurer_chapter_5_clear` は冒険者の第5章クリア時点を再現します。レベル省略時は最後のチェックポイント（この例ではプレイヤーLv3・職業Lv11）を使います。レベルを1～50で指定すると、そのレベル以下で最後のチェックポイントの構成を使います。適用するとバッグ、ホットバー、装備がプリセットの内容に置き換わり、職業、スキルツリー、習得スキルと設定枠、指定ガイドの達成状態が反映されます。

### ワールド管理コマンド

| コマンド | 操作 |
| --- | --- |
| `/mob` | `list`、`spawn <Mob ID>`、`delete <Mob ID・NPC ID・個体UUID>`、`load`。`spawner list` で定義と配置件数を照会し、`spawner item <ID> [個数]` で管理アイテムを取得 |
| `/npc`（`/mob npc`） | `place <NPC ID> [x y z]`、`remove <NPC ID>`、`list`、`reload` |
| `/mobspawnerdisplay <normal\|light\|off>` | 本人に表示する Mob・採集スポナーの目印を切り替え。`normal` は近くで詳細も表示し、`light` はブロック表示のみ |
| `/dummy` | `place <ID>`、`remove <ID>`、`open <ID>`、`reload`。攻撃ダメージを確認し、設定画面で防御・魔法防御・シールドを調整 |
| `/gathering` | `load`、`list`、`spawn <採集ID>`、`spawner list`、`spawner reload`、`spawner item <ID> [個数]`。設置アイテムを持って右クリックし、管理者モードでは撤去する配置へ視線を合わせて左クリック |

管理操作の実行前に実効管理者権限を照会します。スポナー表示は実効管理者が管理者モードのキャラクターを選択しているときに利用でき、表示モードは共有のプレイヤー設定に保存します。

NPC の追加・撤去は `config/api.json` の `placement_write_key` で Dev 配置 API に保存します。Mob スポナーは共有配置 API で管理し、ゲームからは `/mob load` で配置を再取得できます。

Paper の既存配置を引き継ぐ場合は、採集スポナーの `gathering_spawners.yml` と訓練人形の `training-dummies.yml` を Dev2 の `data/` に配置します。

## 挑戦の受付と報酬

| 操作 | 内容 |
| --- | --- |
| 受付ゲートでスニーク、または `/dungeon start <ID>` | ボス・ダンジョンの挑戦受付。ダンジョンでは討伐で次の区画を開放する |
| `/boss horologium`、`/boss cancel`、`/dungeon leave` | 拠点・ハブからホロロギウムを受け付ける。挑戦の中止・退出にも使用 |
| `/drop` | 踏破後、会場で未受取報酬を開き直す。バッグの空きに応じて単体受取や一括受取ができる |
| `/defense join`、`/defense leave`、`/defense status` | 防衛戦の参加・離脱・進行確認。開催と段階報酬のメール配送には既存の運営 Web と API を使う |
| `/bosstp`、`/dungeontp`、`/instancetp` | 管理者用の受付転送。進行中の挑戦には `/boss instances` の一覧から観戦で移動できる |

ダンジョンとボスの開始前の10秒間、対応する Java パック（`challengePanel: "1"` と同じ SHA-1）を適用した接続には挑戦開始パネルを表示します。ダンジョンでは、確定した配置から部屋と通路が組み上がる様子を表示します。ボスでは、マスタの称号、説明文、特徴タグ、推奨レベル、最大人数を表示します。文言は `config/lang/ja.json` の `challenge_panel_*` です。パネルを作れない場合（パック未適用、統合版、配置未確定など）は、従来のカウントダウンを表示します。字形の詳細は [リソースパックの説明](../50_resourcepack/README.md#挑戦開始パネル) を参照してください。ダンジョンで新しい部屋に入ると、3秒間ダメージを受けません。この間は黄色く発光します（`ar_invulnerable` チーム）。

パーティーで入る場合は、同じ受付でメンバー全員が参加を確認します。受付は既存の共有マスターから取得します。受付の固定地形は下記のワールド配置に従い、ワールドマスターに定義がない受付は `worlds/<ワールドID>` に配置します。ボスや防衛の会場テンプレートは `worlds/boss_field/<会場ID>` に配置します。会場テンプレートの `region` は Paper の階層と Dev2 の階層の両方に対応し、挑戦ごとに専用のコピーを使います。

防衛戦は `config/defense-runtime.json` に運営 Web の `server_id` と API の `runtime_key` を設定すると有効になります。開催前にコア、入口、出現地点、報酬段階と防衛対象 Mob を設定します。報告と報酬は同一操作IDでAPIに送ります。APIが応答する間は正常停止時にも送信し、障害で未確定の分は再起動時に失われます。

## ワールド管理と配置

| コマンド | 操作 |
| --- | --- |
| `/world [list\|info\|tp\|loaded\|reload\|time]`、`/wtp <worldId>` | ワールド選択 GUI、マスターとロード済みの一覧、詳細、スポーンへの移動、定義の再読込、時刻の設定 |
| `/adminitem` | 空いているホットバーにワールド転送用のネザースターを用意。右クリックで管理者権限を再確認して GUI を開く |
| `/worldplacements reload` | Dev 配置 API の NPC、スポナー、ウェイストーンを再読込。管理者とサーバーのコンソールから実行可能 |
| `/teleporter set <名前> <true\|false> <解除ゴールド> [アイコン]`、`/teleporter [remove <ID>\|list\|reload]` | ウェイストーンの保存・削除・一覧・再読込。現地で解除すると、ゴールドの減算と解除状態を選択キャラクターに一括保存 |
| `/textdisplay place <ID> <本文>`、`/textdisplay [remove\|list\|reload]` | 固定テキストを保存・削除・一覧・再読込。本文だけを指定した場合は ID を自動発行 |
| `/serverrecord [back\|help]`、`/serverrecord [place <種別> [ID]\|remove <ID>\|list\|refresh]` | 一般プレイヤーは拠点から記録ワールドへ移動して帰還できる。管理者はランキング表示を配置・削除・更新できる |
| `/bg [upload\|load]`、`/builder [upload\|load]` | 管理者用の建築 GUI。領域編集、コピーと貼り付け、直前の編集の取り消し、建築ファイルの登録と読込 |
| `//wand`、`//pos1`、`//pos2`、`//hpos1`、`//hpos2` | 建築範囲を二点で指定。クリエイティブで木斧の左クリックが始点、右クリックが終点。本人にだけ、Java 版では半透明の面と輪郭、統合版では角のガラスを表示。`//desel` で選択を解除 |
| `//set <ブロック>`、`//replace <ブロックID> <ブロック>`、`//copy`、`//paste [-a]`、`//undo`、`//redo` | 管理者の範囲編集。選択、クリップボード、直前1件の履歴を `/bg` と共有する。`//paste -a` は空気を除いて貼り付ける |

管理者がクリエイティブで建築すると、階段の向き・上下・角、ハーフブロックの結合、原木の軸、フェンスの接続などを Vibenilla Placement が決めます。常設ワールドでは中クリックで照準先のブロックを取れます。手置き・破壊・建具の開閉による変更はまとめて保存し、チャンクをアンロードする前と正常停止時にも書き出します。

塗りつぶしと置換には Minestom Async WorldEdit（MAW）の編集処理を使います。上のコマンドと `/bg` は同じ編集上限と保存処理を使います。

### Paper から引き継ぐデータ

- 地形は Paper を停止してから、ワールドマスターの `baseWorldPath` にある `plugins/AstralRecord/worlds/` 以下の階層を保って Dev2 の `worlds/` にコピーします。記録ワールドは `worlds/base/server_record/`、建築用の平地は `worlds/overworld/super_flat/` です。各ワールドには `level.dat` と、`region/` または `dimensions/minecraft/overworld/region/` が必要です。Dev2 は配置済みの通常ワールドを起動時にロードし、分類別の地形がない場合は従来の `worlds/<ワールドマスターID>/` を参照します。`worlds/boss_field/` の会場テンプレートは挑戦開始時に読み込みます。
- NPC、スポナー、ウェイストーンは [配置移行ツール](../60_tool/world-placement/README.md) で旧データを Dev の配置 API へ取り込みます。既に Dev 配置 API を使用している場合は、Dev2 の `config/api.json` に同じ `placement_base` を設定します。ゲーム内でウェイストーンを保存・削除する場合は、同ファイルの `placement_write_key` に Dev 配置専用の書込キーを設定します。
- `config/api.json` の `server_id`（既定 `Dev2`、Paper の `api.serverId`）はスキルツリーの実行時登録と参加可否・BAN 更新に使います。`channel_name`（既定 `Dev2`、Paper の `network.channelName`）はチャンネルブーストの発動先に使います。`placement_environment`（既定 `dev`、Paper の `worldPlacements.environment`）は `dev` または `channels` で、配置の書き込みには `dev` と `placement_write_key` が必要です。`channels` の場合は `placement_base` を `ConnectionStrings:WorldPlacement` が設定された通常の共有 API に向けてください。Dev 専用配置 API では `channels` の取得が 404 になります。
- ランキング会場からの帰還位置は共有API経由で `dbo.user_setting` の内部キー `SERVER_RECORD_RETURN` に保存します。帰還完了時には保存値を空にします。旧YAMLにだけ帰還位置があるプレイヤーは切替前に会場から戻るか、切替後に既定の拠点へ帰還できます。固定テキスト・ランキング表示の配置は `data/text_displays.yml`、`data/server_records.yml` に保存します。Dev2 の `data/` に同名のファイルがあれば、そのファイルを使用します。初回取込元は `config/server-displays.yml` の `legacyDirectory` で指定でき、未指定時は `plugins/AstralRecord`、そこに対象ファイルがなければ `DEV2_PAPER_DATA` を参照します。`99_Dev` の起動スクリプトは、隣接する `10_Dev/plugins/AstralRecord` があれば `DEV2_PAPER_DATA` の既定にします。表示設定が読めない場合は旧版の自動取込を保留し、Dev2 の既存データで起動します。設定を直して再起動すると取込を再試行します。
- 建築ファイルの Web 登録を使う場合は、`config/api.json` の `builder_dev_key` と `config/builder.json` の `web_base_url` を設定します。建築操作の `max_blocks` は既定で100,000です。読み込める建築ファイルは、Dev2 にあるブロック状態を使う Sponge Schematic v3 です。

## 運転

`C:\server\AstralRecord-Dev\99_Dev` で PowerShell 7 を使用します。起動中は別の PowerShell から同じ Windows ログオンセッション内で停止または NPC 状態照会ができます。

```powershell
pwsh -File .\Start-Minestom.ps1
pwsh -File .\Start-Minestom.ps1 -Action NpcStatus
pwsh -File .\Start-Minestom.ps1 -Action Stop
```

通常の待受は DEV-01 の TCP 25574 です。コンソールの `masters` で読み込み済みのマスター版と件数を確認できます。更新の確認間隔は30秒で、読み込み途中に失敗した場合は直前の版を使い続けます。

選択キャラクターの所持品と装備は接続ごとに管理し、共有 API の版付きスナップショットで保存します。既存 Dev へはロビーのサーバー選択から移動できます。最大HPには基礎値、職業補正、装備プリセットの有効な個体と選択中の主手の補正を反映します。着脱時、持ち替え時、再参加時に更新します。

アルネリアで討伐を試すときは、同名の地形を Dev2 の `worlds/overworld/arneria_island` に配置して起動します。ゲームサーバーは起動時に配置 API から、そのワールドで有効なスポナーを読み込みます。

切り替え直前の PumpkinMC 一式は同階層の `PumpkinMC_Dev` に保存しています。こちらにも同じポートの設定があります。旧版に戻すときは、先に Minestom を正常停止してポートの解放を確認してください。
