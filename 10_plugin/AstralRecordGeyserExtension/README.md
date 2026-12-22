# AstralRecord Geyser Extension

Velocity 上の Geyser（Geyser API 2.11.2 / Java 21）へ、AstralRecord のカスタムプレイヤーヘッド、カスタムアイテム、Bedrock 向けリソースパック配布・参加判定、各種戦闘・演出・HUD 変換を提供する Maven モジュールです。

## ビルド・導入

1. `60_tool/deploy/network-plugins/build.bat` を実行する（単体ビルドは `-Target Extension`）。
2. 生成された `output/AstralRecordGeyserExtension.jar` を Velocity の `plugins/Geyser-Velocity/extensions/` へ配置する（RPG 本体や `AstralRecordProxy.jar` は入れない）。
3. Geyser の `gameplay.enable-custom-content: true` と `gameplay.force-resource-packs: true` を有効化する。
4. `plugins/Geyser-Velocity/extensions/astralrecordgeyser/config.yml` に `api.baseUrl` と認証（`api.apiKey` または環境変数 `ASTRALRECORD_API_KEY`）を設定する。本番では `api.allowInsecureTls: false` を厳守する。
5. API 起動・マスター seed・統合版パック公開の後に Proxy を再起動する。

## 機能一覧（現行仕様）

各パック識別子・アセット構成・互換バージョンの正本は [50_resourcepack/docs/](../../50_resourcepack/docs/) および本モジュール実装を参照します。

| カテゴリ | 仕組み・変換対象 | 対応確認・フォールバック |
|:--|:--|:--|
| 必須パック・参加判定 | 起動時と約 1 分間隔で `GET /api/resource-packs/manifest` を確認し、SHA-256 変化時のみ `.mcpack` を取得・検証して `SessionLoadResourcePacksEvent` で配布。`SessionLoginEvent` で強制配布設定・検証済みパック一致・`action-ring-hud.sha256` を確認 | 条件未達時は日本語理由で切断。Velocity から `hasRequiredResourcePack(UUID)` / `actionRingHudRevision(UUID)` で参照（接続終了で破棄） |
| カスタムヘッド | `BuiltinHeadTextures` 定数（`PROFILE`）、`GET /api/geyser/heads` のマスター `iconTexture`（`PROFILE`）、登録ユーザー UUID のスキン（`SKIN_HASH`）を `GeyserDefineCustomSkullsEvent` で登録 | 解決済みユーザー UUID スキンは `player-head-skins.json` へ永続キャッシュ（起動時最大 8 並行・全体 30 秒・HTTP 429 打切） |
| カスタムアイテム・防具非表示 | 起動時にパック直下 `astralrecord_item_models.json` を検証し `GeyserDefineCustomItemsEvent` で `astralrecord:<id>` を登録（3D・`render_mode: generated` 2D・`max_stack_size`・鍛冶型・ポーション対応）。`armor: true` 対象は `astralrecord:hidden_armor_<id>` も登録し `custom_model_data.flags[0]` で閲覧者別非表示を切替 | 登録済みマッピング削除・描画方式変更を伴う更新は Proxy 再起動まで現行パックを維持。`armor: true` と `generated` / `held_weapon` 併記は拒否 |
| ツールチップ・クエスト HUD | `item-tooltips-version.txt`（互換版 1）と字形・枠画像を検証し Proxy 経由で RPG へ通知。クエスト追跡 HUD は `quest-tracking-hud-version.txt`（互換版 2）と `sendJsonUIData` 利用可否を確認し専用 TIP（`geyseropt:astralrecord_quest_hud:`、最大 10 行）で左上 `chat_stack` へ表示 | サーバー切替・5 秒無更新で Proxy が自動消去（失敗時再試行）。非対応接続では専用送信を行わない |
| ダメージ・通常攻撃・スキル・釣り・報酬 | パック互換版を確認して印付き TextDisplay を各専用エンティティ（`damage_number`, `weapon_attack`, `skill_effect`, `fishing_visual`, `combat_result` / `combat_reward_plaque` 可変時間・幅対応）へ変換。弓・ワンド・スタッフの軌跡/着弾パック対応も通知 | 非対応パック接続では元の TextDisplay 変換または RPG 側代替パーティクル・標準表示へフォールバック |
| ボス・召喚・ワールド表示 | 印付きエンティティ／TextDisplay を専用モデル（`sunbird` / `sunbird_skill`, `selenea` / `selenea_skill`, `archmage_phoenix`, `nyxeron` / `nyxeron_skill`, `world_display`, `reception_display`）へ変換。ボス姿勢・無敵・本体 yaw は UUID 下位ビットパックとエンティティプロパティで同期（詳細は実装・[ボスと演出仕様](../../50_resourcepack/docs/ボスと演出仕様.md)） | パック非対応時は元モブ／粒子予兆／通常 TextDisplay を表示。操作判定・当たり判定は常に RPG 側が所有 |
| 旧 RPG 互換機能 | 現行のスキル選択はホットバー切替方式。アクションリング（ActionBar JSON UI / `action_ring_panel`）と仮想トライデント（`held_weapon: true`）は旧 RPG 互換として維持 | サーバー切替・解除通知・8 秒無更新で仮想武器表示を解除 |

> Geyser 2.11.2 公開 API で確認できる範囲はパック登録・交渉後ログイン・切断理由までであり、クライアントの実描画確認とは区別する。

## ステラシードの測量卓

`stella-map-table-version.txt` と卓の全アセットが揃った接続では、Minestom の `StellaMapTable.Marker` から届く TextDisplay を `astralrecord:stella_map_table` に変換します。UUID 上位は `0x415354535354424C` です。互換版 3（下位ビット `63 = 1`）では、0〜31 がエンティティID、32〜39 が部品種別（0〜33: 卓・広場・高精細6地形・金線/銅線・簡易LOD6地形・現在地矢印・選択リング・最前線ピン・広域ドット6地形・集合クラスタ・操作部品8種）、40 が攻略済み、41 が補助強調、42〜43 が段階バリアント、44〜53 が倍率（`/256`）、54〜62 が回転角（`×360/512`）です。旧互換版 1/2（ビット `63 = 0`）も維持します。

接続時に互換版 3 の強制配布とログインを確認でき、卓のエンティティ登録があるときだけ、Proxy が現在の接続先へ `stella_map_table_v3_ready`（互換版 2 の場合は `stella_map_table_v2_ready`）を通知します。

## 固定プレイヤーヘッド同期

- ゲームサーバー側で GUI などの固定 `PLAYER_HEAD` スキンをプログラム定数として追加・変更する場合、[BuiltinHeadTextures.java](src/main/java/io/github/maaasu/astralrecordgeyser/BuiltinHeadTextures.java) の定数と登録一覧（`ALL`）も同じ変更で同期する。削除時は他用途の参照がないことを確認する。
- 登録する値は `textures` プロパティの Base64 値とし、Geyser の `PROFILE` 登録を使う。仮の Profile UUID を実プレイヤー UUID として登録しない。
- マスター由来の `icon: PLAYER_HEAD` / `iconTexture` は `GET /api/geyser/heads` から取得するため固定定数へ複製しない。実プレイヤーのスキンや NPC 全身スキン（`skin.texture`）も固定 GUI 定数と区別する。
- Geyser のヘッド定義は起動時登録であり、プレイ中の動的登録を前提にしない。登録対象の追加・変更反映には Proxy 再起動と Bedrock クライアントの再接続が必要（通常の Geyser reload は前提にしない）。

## 起動・障害時の契約

- ヘッド API 取得は起動時 1 回（タイムアウト付き・リダイレクト非追跡・重複排除）。API 接続失敗時も固定ヘッドは登録し、API 由来ヘッド未読込をエラーログへ出力する。
- `player-head-skins.json` が破損して読めない場合は元ファイルを保持したままユーザー UUID 由来登録を見送る（修復・退避後に Proxy 再起動）。
- パック取得失敗時、起動中は最後の検証済みパックを維持し、Proxy 起動時に初期パックを取得できない場合は復旧・再接続まで統合版の参加を止める。

公式参照: [Geyser Custom Skulls](https://geysermc.org/wiki/geyser/custom-skulls/) · [Geyser Extensions](https://geysermc.org/wiki/geyser/extensions/)
