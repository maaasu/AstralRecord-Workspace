# HUD・GUI・パネル仕様

Java Edition と Bedrock Edition の GUI、HUD、挑戦パネル、キー操作メニュー、TAB リスト、スキル詠唱表示のパック仕様と検証方法です。概要・ビルド手順は [README](../README.md) を参照してください。

## GUI

チェスト GUI 全体は、共通の焦げ茶の木枠・四隅金具・臙脂の見出し帯と、バニラ風の明灰石面・窪みスロット（文字焼き込みなし）で統一します。標準の 1〜6 行チェスト（`panel_1.png`〜`panel_6.png` / `U+EA10`〜`U+EA15`）に加え、主要機能ごとの専用配置背景を JE パックの互換マーカー適用後に切り替えます。

- **装備・スキル・図鑑・ステータスシート**:
  - 装備（6 行、`versions/equipment-panel-version.txt` = `1` / manifest `equipmentPanel: "1"`）: `panel_equipment.png`（`U+EA28`）。空き装備枠（`equipment_slot_*`）は 16 px グリッドの彫り込みシルエット（32 px 等倍配布）で統一します。
  - スキルマネージャー（6 行、`versions/skill-and-bestiary-panels-version.txt` = `1` / manifest `skillAndBestiaryPanels: "1"`）: `panel_skill_manager.png`（`U+EA29`）。下段は上から左クリックと通常攻撃、パッシブ、アクション、プリセットの順で、未設定枠（`skill_left` / `skill_passive` / `skill_active`）およびロック枠（`skill_locked`）も 16 px 彫り込みシルエットで装着済みスキルと見分けやすくします。
  - 冒険記録の図鑑（6 行、同マーカー）: `panel_bestiary.png`（`U+EA2A`）。上段にサマリー、出現場所、絞り込み、ドロップ検索、中央 4 行に 36 体を表示します。出現場所は Mob 一覧の `spawnSources` を使い、Web 図鑑と同じ判定で複数の場所に分類できます。
  - プレイヤー情報・冒険記録モブ詳細（5 行、`versions/status-sheet-panel-version.txt` = `1` / manifest `statusSheetPanel: "1"`）: タブ連動背景（`panel_status_player_0..6.png` / `U+EA30`〜`U+EA36`、`panel_status_adventure_0..6.png` / `U+EA38`〜`U+EA3E`）と 9×9 ツールチップ字形（`astralrecord:status_icons` / `U+E620`〜`U+E626`）。
- **主要メニュー専用レイアウト（6 行、`versions/menu-layout-panels-version.txt` = `1` / manifest `menuLayoutPanels: "1"`）**:
  - `panel_list_action.png`（`U+EA40`）: カレンシー・メール一覧・アイテム保護（上 5 行＋最下行 45/47/49/53）
  - `panel_trash.png`（`U+EA41`）: ゴミ箱一覧（上 5 行＋最下行 45/46/47/49/52/53）
  - `panel_quest_board.png`（`U+EA42`）: クエスト一覧（中央 7×4 窪みボード＋最下行 45/49/53）
  - `panel_quest_detail.png`（`U+EA43`）: クエスト詳細（13・19〜25・28〜34・49）
  - `panel_guide_list.png`（`U+EA44`）: ガイド章一覧（上 5 行＋49）
  - `panel_guide_chapter.png`（`U+EA45`）: ガイド章詳細（4・22・28〜34・49・51）
  - `panel_mail_detail.png`（`U+EA46`）: メール詳細（4・22・45・49・53）
  - `panel_list_paged.png`（`U+EA47`）: 汎用ページ付き一覧（上 5 行＋最下行 45/49/53）
- **その他専用背景・BE 共有**: オーブ遠隔アクセストークン所持時のオーブ一覧（6 行、`versions/orb-remote-panel-version.txt` = `1` / manifest `orbRemotePanel: "1"`）は `panel_orb_remote.png`（`U+EA26`）へ切り替えます。BE は Classic / Pocket の各画面定義（`bedrock/ui/`）と共通 32 px アイコン（`status_*` / `adventure_reward` / `equipment_slot_*` / `skill_*` / `bestiary_*`）を適用します。背景は `scripts/generators/generate-gui-panels.py` で生成します。共通アイコンの契約と対応範囲は [GUI 対応表](GUI_COVERAGE.md) を参照してください。

- **所持品**: 銘板を表示し、2×2 クラフト欄の矢印・見出しを非表示にします（JE は通常所持品のみレシピボタンを背景同色化、BE Classic は天体アイコンへ差し替え）。
- **共通操作・ホットバー**: 共通操作は紺台座＋金縁、プレイ中 HUD ホットバーは青灰色＋選択時金縁（`generate-java-hotbar.py` / `generate-bedrock-hotbar.py` で検証）。
- **専用アイコン群**: 武器職人カテゴリ 9 種、装備条件不足・破損シルエット 50 種、ダンジョンカルトグラフ（16 px 設計・32 px 配布、`scripts/generators/generate-cartograph-gui.py --check --preview <PNG>`）。
- **出典・再生成**: 原画の出典と再生成手順は [gui-source](../sources/gui-source/README.md) を参照し、両パックへ `licenses/NOTICE-GUI.txt`（配布時ルート収録）を含めます。

### 冒険記録のモブの頭

バニラ頭アイテムを使う種（ゾンビ・スケルトン・ウィザースケルトン・ピグリン・クリーパー・エンダードラゴン）を除く現行モブ・色違い・専用ボス 35 種に `mob_head_*` の 32 px 透過 PNG を両版共通で配布します（JE は GUI モデル、BE は Geyser generated アイテム経路）。原稿・出典は [gui-source/mob-heads](../sources/gui-source/mob-heads/README.md)、検証は `python scripts/generators/generate-mob-head-icons.py --check --preview <PNG>`（Pillow・NumPy 必要）で行います。

## クエスト追跡 HUD

- **JE（互換版 3・4）**: manifest `java.questTrackingHud` 照合。専用フォントの負 ascent・GUI 判定・RGB 座標マーカーが揃う頂点のみを 4 世代オーバーレイ（75.0 / 84.0 / 88.0 / 97.1）のコアシェーダーで左上へ再配置します（青成分: 下位 4 bit＝行、bit 4＝ガイド、bit 5＝影）。互換版 4 は `astralrecord:quest_hud_pixel_text`（ASCII はバニラ、日本語・記号は GNU Unifont 17.0.01 JP 優先、実幅は `hud-metadata/quest-hud-pixel-advances.txt`）を使います。旧 Noto Sans CJK JP Bold（`licenses/OFL-NotoSansJP.txt`）は互換維持します。出典・ライセンスは [字形の出典](../licenses/NOTICE-Quest-Pixel.txt)・[Unifont ライセンス](../licenses/LICENSE-Unifont-17.0.01.txt)（配布 ZIP 同梱）。
- **BE（互換版 2）**: `geyseropt:astralrecord_quest_hud:` の専用 TIP を透明 JSON UI パネルで表示します。
- **再生成・検証**:
  - JE: `python scripts/generators/generate-quest-hud-java.py --clients-dir <4版JAR> --vanilla-assets <assets> --check`（プレビュー時は `--preview <PNG> --preview-pack <ZIP>`）
  - BE: `python scripts/validators/preview-quest-hud-bedrock.py --preview <PNG> --pack <mcpack> --bedrock-font <font.brarchiveまたはPNGフォルダ>`

## アクションリング CT HUD

JE の manifest `java.actionRingCooldownHud: "2"` / `"3"` 適用接続で、ホットバー左下に設定済みスキルをリングと同順で表示します（金弧＝残り割合、数字＝切り上げ秒数最大 `999+`、青緑ひし形＝使用可能、灰点＝条件未達）。オフハンド枠とクエスト欄を回避し、狭い画面では縮小・省略します。互換版 `3` ではプレイヤー設定により、アクションリング非表示中に中央（開いたリングと同じ中心 `(0, -12)`・半径 `60 px`）へ半透明で表示するマーカー `R=232` にも対応します。検証は `python scripts/generators/generate-action-ring-cooldown.py --check --preview <PNG>` と `python scripts/validators/validate-action-ring-cooldown-layout.py`（4 世代レイアウト検査）で行います。リング本体・ラベル・VFX は [アクションリング](ボスと演出仕様.md#アクションリング) を参照してください。

## ドッジ回数 HUD

JE の manifest `java.dodgeChargesHud: "2"` 適用接続で、ホットバー右側に最大ストック数（1〜6）のアイコンを表示します（青灰＝空、金縁＋青緑＝使用可能、段階充填＝回復中）。オフハンド枠・攻撃インジケーターを回避し、狭い画面では 1〜3 列グリッドへ切替えます。検証は `python scripts/generators/dodge_charges_hud.py --check --preview <PNG> --client-jar <JAR>` および `generate-quest-hud-java.py --check`。

## 現在地 HUD

JE で現在地・性能・装備スキル CT・挑戦状況・効果を右上に表示します。manifest `java.locationHud` が `6`・`7` のパックはドット文字と行幅合わせ半透明背景を使い、互換版 `7` は羅針盤（`U+EB00`）・道標（`U+EB01`）・剣（`U+EB02`）アイコンを添えます。互換版 `5` 以降で最大 32 行（互換版 `4` は 16 行）。検証は `python scripts/generators/generate-quest-hud-java.py --check`。

## 戦闘 HUD と討伐リザルト

- **標準 HUD**: 両版で HP＝ハート、吸収ハート（MP）＝雫、満腹度（ENG）＝稲妻に揃えます。
- **JE 戦闘行・個人情報**: `astralrecord:combat_hud` を使用。`java.wideCombatMeter: "1"` で 24 px ゲージ、互換版 4 以降で正式クラス名（DotGothic16、`scripts/generators/generate-class-name-hud.py`）と状態異常、互換版 5 以降でピクセル字形・最大 6 バフアイコン、互換版 6 で 2 倍解像度ビットマップと幅約 268 px 拡張に対応します。書体・字形は `scripts/generators/generate-gameplay-hud.py` で再生成します。
- **JE バフ HUD アイコン**: `assets/astralrecord/textures/buff_hud/` の 10×10 RGBA PNG から `scripts/generators/generate-buff-hud.py` で生成します（台帳: [バフ HUD 台帳](../hud-metadata/buff-hud-icons.json)、`U+EA00` 開始の順序維持）。検証は `uv run --with pillow==13.0.0 python scripts/generators/generate-buff-hud.py --check --preview <PNG>`。
- **BE 戦闘行・リザルト**: `ui/hud_screen.json` でテキストアクションバーに金縁プレートを描画します。Geyser 拡張 1.6.0 以降で `astralrecord:combat_result` 紋章を割り当てます。BE の討伐報酬テキスト・時間・アイテム行は Geyser ネームタグとしてまとめて描画し、BE 単独の装飾枠は無効化しています（JE の報酬プレート枠は維持）。
- **JE 報酬プレート**: レア度 4 段階（`common` `U+E760〜E765`、`field_boss` `U+E770〜E775`、`dungeon_boss` `U+E780〜E785`、`normal` `U+E710〜E715` / `rare` `U+E720〜E725`）を `astralrecord:combat_reward_plaque` で描画します（`versions/combat-reward-plaque-version.txt`: JE `2` / BE `3`、manifest `java.combatRewardPlaque: "2"`）。生成・検証は `python scripts/generators/generate-combat-reward-plaque.py --check --preview <PNG>`。

## モブの頭上表示

- **名札・基本アイコン**: 両版に `versions/mob-overhead-version.txt` = `1` を収録（JE manifest `mobOverhead`）。JE は 8×8 ピクセル書体＋ハート（`U+E000`）・ゲージセル（`U+E001`/`U+E002`）、BE は `glyph_EA.png`（16 px セル、ハート `U+EA00`・ゲージ `U+EA01`/`U+EA02`、字形順変更時は互換版更新）。
- **JE 戦闘キュー**: `versions/mob-combat-cues-version.txt` = `2`（manifest `mobCombatCues`）。15 分割ノッチゲージ（幅 65 px・45 段階: HP `U+E010〜E03D`、シールド `U+E040〜E06D`、詠唱 `U+E070〜E09D`）、重ね用負空白（`U+E00F`）、警告バッジ（`U+E003`）、床攻撃予告モデル（`mob_telegraph_lane` / `_circle` と `_fill`、テキストシェーダー色 `#FE5030` 明滅）を収録します。
- **再生成・検証**: `python scripts/generators/generate-mob-overhead.py --check --preview <PNG>`。

## 挑戦開始カウントダウン・生成図・パネル

- **カウントダウン v1**: `versions/challenge-countdown-version.txt` = `1`（JE manifest `challengeCountdown: "1"`、BE はマーカー＋ 22 フレーム＋ 5 短音を検証）。BE Title は `arcd1:b:0..10` / `arcd1:d:0..10` の完全一致のみ画像表示。専用音は `astralrecord:challenge.countdown.{tick,three,two,one,start}`。生成は `python scripts/generators/generate-challenge-countdown.py`（Pillow・numpy・imageio-ffmpeg 必要）。
- **JE 挑戦開始と地図**: `versions/challenge-entry-version.txt` = `1`（manifest `challengeEntry: "1"`）。検証は `python scripts/generators/generate-challenge-entry.py --check`（`--glyphs <JSON> --preview <PNG|GIF>` で描画確認可）。
- **ダンジョン生成カットイン**: フォント `astralrecord:dungeon_generation`、`versions/dungeon-generation-version.txt` = `1`。検証は `python scripts/generators/generate-dungeon-generation.py --check`。
- **JE 挑戦開始パネル**: `versions/challenge-panel-version.txt` = `1`（manifest `challengePanel: "1"`）。絵柄 `astralrecord:challenge_panel`（1 論理 px＝8 画素、ボス頭部は `item/gui/gui_mob_head_*.png` 参照）、文字 `astralrecord:challenge_panel_<行>`（Noto Sans JP 太さ 500/700/800 部分化、`licenses/OFL-NotoSansJP.txt`）、配置台帳 `hud-metadata/challenge-panel.json` と `challenge-panel-advances.txt`（Minestom JAR 同梱）。再生成には [google/fonts 固定コミット](https://github.com/google/fonts/tree/295d98a7a0c17c68f1341eaeea354e7960ea70d3/ofl/notosansjp) の `NotoSansJP[wght].ttf` を使い、`uv run --no-project --with pillow==13.0.0 --with fonttools==4.60.1 python 50_resourcepack/scripts/generators/generate-challenge-panel.py <TTFパス>`（検証は `--check`）で実行します。

## キー操作メニュー

JE の大型パネルタイトル表示用アセットです（`versions/menu-panel-version.txt` = `1`、manifest `menuPanel: "1"`。BE・未適用時はチェスト画面へフォールバック）。

- 絵柄 `astralrecord:menu_panel`（104×62 論理 px・1 論理 px＝8 画素、26 論理 px 幅分割、GUI アイコン原画共用）、文字 `astralrecord:menu_panel_<行>`（挑戦開始パネルの部分化フォント・字送り表を共用）、配置台帳 `hud-metadata/menu-panel.json`（Minestom JAR 同梱）。
- 再生成・検証: `uv run --no-project --with pillow==13.0.0 python 50_resourcepack/scripts/generators/generate-menu-panel.py`（検証は `--check`）。
- 挑戦開始パネル・キー操作メニューで字形番号（符号割り当て）を変更する場合は、互換版をパック生成側・ビルド・Minestom 側・`hud-metadata/*.json` の `version` で同時に引き上げます。

## TAB リスト（JE ダークファンタジー）

JE パック適用済み接続向けに Velocity Proxy（`AstralRecordProxy`）が描画する装飾とタイトル書体です（`versions/tab-list-version.txt` = `1`、BE・未適用時はテキストフォールバック）。

- 装飾 `astralrecord:tab_decor`: 上部エンブレム（240×24 px・8 フレーム `U+E000〜E007`）、区切り線（240×10 px・12 フレーム `U+E010〜E01B`）、下部フィニアル（`U+E020〜E027`）、ミニアイコン（`U+E030〜E033`）。
- 文字 `astralrecord:tab_title`: 見出し用 Cinzel Bold（`assets/astralrecord/font/tab_list/cinzel_bold.ttf`、ライセンス `licenses/OFL-Cinzel.txt`）。
- 再生成・検証: `python 50_resourcepack/scripts/generators/generate-tab-list.py` / `--check`。

## スキル詠唱・発動表示

JE の `versions/skill-cast-hud-version.txt` = `1`（manifest `skillCastHud: "1"`）で、`astralrecord:skill_cast` の進捗バー（`U+E610〜E628`）・発動装飾（`U+E629`）・インラインアイコン（`U+E600〜E603`）を重ねます。生成元は `scripts/generators/generate-skill-cast-hud.py`（BE・未適用時は装飾サブタイトルへフォールバック）。
