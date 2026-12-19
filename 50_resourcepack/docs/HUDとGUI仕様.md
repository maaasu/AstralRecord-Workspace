# HUD・GUI・パネル仕様

Java Edition と Bedrock Edition の GUI、HUD、挑戦パネル、キー操作メニューの仕様と検証方法です。概要・ディレクトリ構成・ビルド手順は [README](../README.md) を参照してください。

## GUI

所持品と作業台などの標準の画面は、紺と金の枠と天体の装飾で揃えます。Java 版の Plugin 管理の1～6行チェストは、互換版1の管理パックの適用成功後に、木の外枠、赤いリボンの見出し帯、標準に近い灰色の面と金の角飾りの背景と、淡い金色の見出しを送信時だけ重ねます。ガイドの章画面も同じ配色です。背景は `scripts/generators/generate-gui-panels.py` で生成します。通常のチェストや作業画面はクライアントのテクスチャを使います。統合版は Classic・Pocket の各画面に背景を指定し、チェストを使う Plugin メニューにも適用します。

通常の所持品には「AstralRecord」の銘板を表示し、2×2 クラフト欄の矢印と見出しを隠します。Java 版は通常の所持品だけでレシピボタンを背景に溶け込ませ、作業台・かまど類では紺色の本として表示します。ボタンの操作は既存どおりです。統合版 Classic は緑の本を天体のアイコンに差し替え、Pocket はクラフトタブを使います。

ページ移動、確認、取消などの共通操作は紺の台座と金縁で揃え、機能別のアイコンと透過ダミーは既存の絵柄を使います。プレイ中の HUD ホットバーは青灰色で揃え、選択中は金縁を青緑の光が巡ります。対応画面は [GUI対応表](GUI_COVERAGE.md) に記載しています。

武器職人のカテゴリ選択は、全8武器種と補助装備に9種類の専用ピクセルアイコンを使います。Java 版と統合版で同じ絵柄を表示します。統合版のカタログ登録は Proxy 起動時に行います。

所持装備の条件不足・破損は、武器種、防具の部位、採集道具など25種類の灰色のシルエットで表示します。条件不足には小さな錠、破損には赤いひびの印を重ねます。カルトグラフとクロスボウなどの特殊工具は共通の絵柄を使います。Java 版と統合版に同じ50アイコンを配布します。

ダンジョンのカルトグラフは、部屋の入口・攻略済み・進入可能・進行中・未発見、現在地の8方向、通路の接続方向と開閉を16pxの専用図形で示します。両版で同じ32px配布テクスチャを使い、標準のチェストスロットと部屋選択の操作を維持します。`scripts/generators/generate-cartograph-gui.py --check --preview <PNGパス>` で原画と両版配布画像を確認できます。プレビューの出力には Pillow が必要です。

原画の出典と再生成方法は [gui-source](../../sources/gui-source/README.md) にあります。両配布パックへ `licenses/NOTICE-GUI.txt`（配布時はルートへ収録） を含めます。共通アイコン、両版の背景、Java の所持品とコンテナは、各生成スクリプトの `--check` で検証し、`--preview <path>` で素材を使った配置図を出力できます。HUD ホットバーは `generate-java-hotbar.py` と `generate-bedrock-hotbar.py` で検証できます。

### 冒険記録のモブの頭

冒険記録の一覧と詳細では、モブの外見に対応する頭を表示します。ゾンビ、スケルトン、ウィザースケルトン、ピグリンはバニラの頭アイテムを使います。その他の現行モブ28種、色違い4種、専用ボス3種には `mob_head_*` の35種類のGUIアイコンを用意しています。バニラのクリーパーとエンダードラゴンの頭も選択に対応します。

追加分は実モデルの頭部とテクスチャを斜め上から描画した32px透過PNGで、Java・統合版で同じ絵柄を使います。サンバード、セレネア、ニクセロンは既存の専用モデルから頭部・顔の部分を抽出します。JavaはGUIモデル、統合版は既存Geyserのgeneratedアイテム経路を使用し、ゲーム内のモブ本体は変更しません。Pluginと両版パックを一緒に更新し、統合版ではパックのカタログを読み込むProxyを再起動してから再接続します。

原稿・出典は [gui-source/mob-heads](../../sources/gui-source/mob-heads/README.md) を参照してください。`scripts/generators/generate-mob-head-icons.py --check --preview <PNGパス>` で35種の両版配布PNGと16pxスロットの見本を検証できます（Pillow・NumPyが必要）。プレビューは配布用描画データによるオフスクリーン画像です。実クライアントの表示確認とは区別します。

### クエスト追跡HUD

対応パックの接続では、受注中の依頼名と条件ごとの進捗を左上に自動表示します。両版とも背景は透明で、Java版では同じ左上の領域に章ガイドと受注中のクエストを並べます。受注順に最大3件・計10行を使い、収まらない依頼や条件は種類別に件数を表示します。Javaは接続ごとの互換版に応じた専用フォントを使い、専用フォントの大きな負ascent、GUI判定、RGB座標マーカーを同時に満たした頂点だけを再配置します。各字形の字送りは直後の負spaceで相殺し、通常ActionBarの中央寄せ幅を変えません。低い画面では既存の個人情報HUDを避けるため、クエスト欄の位置と倍率を調整します。75.0、84.0、88.0、97.1の描画経路に対応するoverlayを持ちます。コアシェーダー上書きはMojangの非サポート機能なので、新版追加時は公式資産との差分とコンパイルを再検証します。

Javaの互換版3・4は、ガイドを青緑、クエストを金の菱形と見出しで示します。風景の上には本文・数値と1pxの進捗線が重なり、文字の右下に1pxの影が付きます。同時表示する行全体で最大10行です。文字マーカーの青成分は下位4ビットが行、bit 4がガイド、bit 5が影です。見出し・目的・達成アイコンにもbit 4を使用します。旧クエストのフレームと見出し帯マーカーには面積ゼロの頂点を割り当てます。manifest の `java.questTrackingHud` と接続ごとのパック適用成功を照合します。

統合版は互換版2を使い、`geyseropt:astralrecord_quest_hud:` の専用TIPを、座標・ペーパードール余白の後、チャットの前に表示します。透明なJSON UIパネルの高さが件数に追従し、本文はネイティブの影付きラベルで描画されます。ガイドの案内はチャットに届きます。表示対象なし・設定OFF・バックエンド切替・更新途絶はクエスト表示を解除します。

`python scripts/generators/generate-quest-hud-java.py --check --preview <PNG> --preview-pack <配布ZIP>` は、配布したアトラス・フォント定義、4形式のシェーダー、サーバーの字送りを照合し、GUI倍率4（論理画面640×360）の左HUDを透過PNGにします。`--preview-rows <JSON>` でプレイヤーの状態例、`--preview-background <画像>` で比較用背景を指定できます。統合版の `python scripts/validators/preview-quest-hud-bedrock.py --preview <PNG> --pack <配布mcpack> --bedrock-font <font.brarchiveまたは字形PNGのフォルダ>` は、JSON UIのラベル位置・行間・影と、指定したクライアントの標準Unicode字形を描画します。`--background <風景画像>` を付けると、その風景上で文字と透明な余白を確認できます。Windows版1.26.6501.0ではインストール先の `data/resource_packs/vanilla/__brarchive/font.brarchive` を使用しました。フォント指定を省いた場合は、Javaパックの代替書体を用いて10行・省略・解除等の配置を検査します。両方とも配布データの静的描画で、端末のフォント設定・画面倍率・実クライアントの表示は個別に確認します。

互換版4の専用本文 `astralrecord:quest_hud_pixel_text` は、章名、操作文、クエスト名、進行数をMinecraft風のピクセル字形と黒い1px影で表示します。ASCIIはクライアント標準の `minecraft:font/ascii.png` を参照します。日本語・記号は1.21.11の `jp=true` のプロバイダ順でGNU Unifont 17.0.01のJPパッチを優先し、共通字形で補います。1字あたり8×8または16×16の元画素を論理8px高で描きます。文字マーカー・負ascent（−3840）ともに一致する頂点だけが新版の対象です。3,323文字の実幅は `hud-metadata/quest-hud-pixel-advances.txt` に記録します。旧版のNoto Sans CJK JP Bold（`licenses/OFL-NotoSansJP.txt`）は既存の字形・字送りのまま残ります。

現行版の再生成は `python scripts/generators/generate-quest-hud-java.py --clients-dir <4版の公式JARのフォルダ> --vanilla-assets <ランチャーのassetsフォルダ>`、再検証は同じ引数に `--check` を付けます。Minecraft 1.21.11の公式client.jarのSHA-1は `ba2df812c2d12e0219c489c4cd9a5e1f0760f5bd`、内蔵ASCII PNGのSHA-256は `e8646f1ed1f4bfd597d262cca3d8fac88ceaaa62807bbd5e607b2e3fe41c928a`。資産index 29のSHA-1は `39cafd4fd3edc4a1e3c2f20bd83ea3382dab43f1`。同indexの `font/include/unifont.json` は `402ded0eebd448033ef415e861a17513075f80e7`、`font/unifont_jp.zip` は `590470ab0f17afb73a4e41d9cb56fdbe069d275a`、`font/unifont.zip` は `ccd5ac4767ce0a9c71d1dd62f2dc25449789b5dd`（いずれもSHA-1）です。生成元と配布条件は [字形の出典](../../licenses/NOTICE-Quest-Pixel.txt)、[Unifontのライセンス](../../licenses/LICENSE-Unifont-17.0.01.txt) に記載しています。両文書は配布ZIPにも同梱します。

### アクションリング CT HUD

Java版の管理パックで `java.actionRingCooldownHud = "2"` の適用に成功した接続だけに表示します。ホットバーの左下に、設定済みのスキルを選択リングと同じ順序・角度で表示します。先頭は真上で、残りは時計回りに等間隔です。金色の弧は各枠の残り割合、数字は切り上げた残り秒数（最大999秒。1000秒以上は999+）、青緑のひし形は使用可能、灰色の点はクールタイム以外の使用条件が未成立の状態です。空き枠は描画しません。オフハンド枠とクエスト表示を避け、左側に収まらない場合は縮小します。描画寸法が確保できない場合は表示を省略します。同じ字形を持つ旧配布パックでは右側に描画されます。

`python scripts/generators/generate-action-ring-cooldown.py --check --preview <PNGパス>` で既存のカウントダウン素材を使う専用フォントとアトラスを検証できます。左下の座標とクエスト欄との分離は `python scripts/validators/validate-action-ring-cooldown-layout.py` で4世代分を検証します。プレビューはゲーム内撮影ではありません。

### ドッジ回数 HUD

Java 版は `java.dodgeChargesHud = "2"` の管理パックの適用成功後、画面表示の「ドッジ回数表示」がオンのときに、ホットバーの右に最大ストック数（1〜6）と同じ個数のアイコンを表示します。右側にオフハンド枠があれば枠の外に置き、右利きの場合はバニラの攻撃インジケーターが表示される領域を確保します。空の枠は青灰色、使用可能な枠は金縁と青緑、次に回復する枠は青緑の充填量を段階的に変えて示します。横一列に収まらない場合は、最大ストック数に合わせて1〜3列の小型グリッドに切り替えます。アクションリング CT HUD とはホットバーを挟んで反対側に配置します。表示寸法を確保できない場合は省略します。

`python scripts/generators/dodge_charges_hud.py --check --preview <PNGパス> --client-jar <公式JavaクライアントJAR>` でアトラスとフォントを照合し、配布用ホットバーとバニラの攻撃インジケーターの画像を使った配置図を出力します。`python scripts/generators/generate-quest-hud-java.py --check` で4世代のシェーダーと、現在地・アクションリング CT HUD との配置を検証します。プレビューは配布画像から作った静的な見本です。

### 現在地HUD

Java 版では、対応する管理パックを適用すると、現在地・性能情報・装備スキル・挑戦状況・効果を右上に表示します。配布マニフェストの `java.locationHud` が `6` または `7` のパックでは、クエスト・ガイドと同じ Minecraft のドット文字を使います。半透明の暗い背景は各行の文字とアイコンの幅に合わせ、項目間の空行は透明にします。エリアのレベルは金色、MSPT と Ping は値に応じて緑・黄・赤で表示します。

互換版7ではワールド名に羅針盤（U+EB00）、エリア名に木の道標（U+EB01）、装備スキルに鋼の剣（U+EB02）を添えます。暗い行背景の不透明度は約35%で、補助ラベルは淡い銀灰色です。既存の効果アイコンも同じ大きさで表示します。

互換版4・5では従来の影付き書体で表示します。いずれも画面が狭い場合は他の HUD に重ならないよう縮小します。`scripts/generators/generate-quest-hud-java.py --check` でフォント・シェーダー・配置を検証できます。

互換版5では性能情報の下に装備スキルのCT一覧を追加します。最大12アクティブ枠と重複しない左クリック1枠を表示し、CT中は黄色の秒数、一般的な発動条件を満たすと緑の「準備完了」を使います。最大32行へ拡張し、ボス・ダンジョンと効果のページ表示を維持します。互換版4の適用済みクライアントには従来の16行用マーカーを送り、CT一覧は表示しません。

### 戦闘 HUD と討伐リザルト

- 対応パックを適用したJava版では、戦闘アクションバーの左上に本人のレベル・所持Goldと、正式クラス名・レベル・EXPの2行を専用フォントで重ねます。統合版の個人情報はサイドバーに表示します。
- 両版の標準HUDも戦闘行に合わせて、HPはハート、吸収ハートのMPは雫、満腹度のENGは稲妻で表示します。MPの半分表示は吸収ハートの仕様に従い、残量ゼロでは雫が消えます。

- Java 版は管理配布パックの適用成功後に `astralrecord:combat_hud` を使います。通常アクションバーの HP・MP・ENG は専用アイコン、現在値と最大値、10段階ゲージで表示します。個人情報HUD対応パックでは専用の等幅数字を使い、ゲージを数値の下に並べます。配布マニフェストの `java.wideCombatMeter` が `1` のパックでは、24ピクセル幅のゲージ字形を使います。個人情報HUDの互換版3以降では幅5ピクセルの等幅数字と、アイコンや数値の間に広い余白を使います。戦闘の補足情報はリソースの下の行へ分けます。互換版4では正式クラス名と、戦闘行の右上に状態異常アイコンと残り秒数を表示します。正式名の字形はOFLのDotGothic16を用い、`scripts/generators/generate-class-name-hud.py` で再生成できます。書体と字形は `scripts/generators/generate-gameplay-hud.py` で再生成できます。HP が25%以下のときは通常の10 tick 更新でゲージが明滅します。従来のリザルト本文では紋章が光る見出しと金の区切り線を使います。
- 互換版5以降では、戦闘行と個人情報にMinecraft標準に近いピクセル字形と白・灰の数値を使い、個人情報の項目は空白で分けます。現在有効なバフ・デバフは、状態異常の秒数と重ならない位置に最大6個のアイコンで並べます。
- 互換版6では、HP・MP・ENGの間隔を数値の桁に応じて調整し、通常は約268ピクセルに広げます。個人情報をその左端付近に寄せ、クラス名に高さ最大9ピクセルの小さい日本語字形を使います。
- Java版の戦闘・個人情報・状態異常の文字と、互換版6のクラス名は、表示寸法と送り幅を保った2倍解像度のビットマップを使います。クラス名は18ピクセル以内の原画を9ピクセルの高さに収め、GUIスケールが小さい場合にも細い線を判別しやすくします。
- 統合版は `ui/hud_screen.json` で通常のテキストアクションバーに金縁のプレートを描画し、HP・MP・ENG のラベルと数値を表示します。Geyser 拡張 1.6.0 以降は、必要な紋章アセットを登録した接続で、受取人専用のリザルト TextDisplay に `astralrecord:combat_result` モデルを割り当てます。既存の本文表示を使い、紋章はクライアントで弾んで光り、フェードします。
- 報酬プレートは討伐対象のレア度に応じて 4 段階の枠を使い分けます。最下位（フィールドモブ・ダンジョンモブ: `common` `U+E760〜E765`）は半透明スレートに細い暗灰枠のみ、中位（フィールドボス: `field_boss` `U+E770〜E775`）は木枠とブロンズ縁・四隅の鋲、上位（ダンジョンボス・ダンジョンクリア: `dungeon_boss` `U+E780〜E785`）は深紺スレートに銀青縁・角金具とティール宝石、最上位（ボス討伐: `normal` `U+E710〜E715` / `rare` `U+E720〜E725`）は金縁・角金具・ティール宝石・頂上紋章付き（レア時は紫縁）を使います。Java版は `java.combatRewardPlaque` が文字列 `"2"` の管理パックの適用成功後に、`astralrecord:combat_reward_plaque` フォントで背景と本文を重ねます。統合版は本文を一度に表示し、枠の高さを行数に合わせます。互換版2の統合版パックを Geyser 拡張 1.21.0 と AstralRecordProxy 1.6.4 以降で配布すると、RPG が指定した表示時間の最後の0.5秒で枠が薄くなります。
- `scripts/generators/generate-combat-reward-plaque.py` は Java 版の 5〜10 行用の 4 段階枠と統合版の伸縮用テクスチャを生成します。共通アイコンには `tooltip_icons.png` の絵柄と、毛皮・肉の報酬用アイコンを使います。両パックに `combat-reward-plaque-version.txt` を収録します（Java版 `2`、統合版 `3`）。`--check` で配布素材を照合し、`--preview <PNGパス>` で各段階の枠とアイコンの画素を確認できます。
- Java版と互換版3の統合版では、表示内容に合わせて報酬枠を横へ広げ、品名・個数・確率を1行に表示します。複数ページの枠は同じ幅を使います。統合版で横幅の指定を反映するには Geyser 拡張 1.22.0 と AstralRecordProxy 1.6.5 以降が必要です。
- パックを使えない接続は各版の通常テキストで読めます。更新は両パックを公開した後に RPG Plugin と Geyser 拡張へ反映し、クライアントを再接続します。

### モブの頭上表示

両版の配布パックに `mob-overhead-version.txt`（`1`）を収録します。Java版は適用済みのSHA-1と配布マニフェストの `mobOverhead` が一致すると、名札用の日本語ピクセル書体とバニラ風のハートアイコン（`U+E000`）・ゲージセル字形（`U+E001`・`U+E002`）に切り替わります。統合版は検証済みのGeyser／Velocity経路で適用が通知された接続で、同じハートアイコン（`U+EA00`）とゲージセル字形（`U+EA01`・`U+EA02`）を使います。統合版の名札字形は `glyph_EA.png`（16pxセル）に収録し、一覧にない文字は元の標準字形で表示します。Java版は8×8ピクセル字形をそのまま等倍基準で描画します。

Java版のパックには `mob-combat-cues-version.txt`（`2`）も収録します。配布マニフェストの `mobCombatCues` が一致する接続では、同じフォントの半透明15分割ノッチゲージ（幅65ピクセル・45段階、HP `U+E010〜E03D`、その下に重ねるシールド `U+E040〜E06D`、詠唱進捗 `U+E070〜E09D`）、重ねるための負の空白（`U+E00F`、`-66`）、詠唱の警告バッジ（`U+E003`）を使います。シールドゲージは固定の水色パレットで描画し、HPゲージ・詠唱ゲージ・警告バッジの白字形はサーバーの文字色で乗算着色します（HPゲージは残量割合に応じて緑→黄→橙→赤へ変化）。攻撃予告は、4コマで明滅する外枠 `mob_telegraph_lane`・`mob_telegraph_circle` と、内側の充填 `mob_telegraph_lane_fill`・`mob_telegraph_circle_fill` を ItemDisplay で床に重ねます。光源15・陰影なしで描き、充填はクライアントの表示補間で発射・着弾の時刻に外枠へ届きます。床の中央の警告バッジも同じ時間で不透明度を 144 から 255 へ補間し、テキストシェーダー（ワールド空間・色 #FE5030）で赤橙から白熱色へ明滅させます。統合版のEAページは従来の字形順を使用します。

`python scripts/generators/generate-mob-overhead.py` で両版のテクスチャ、Javaフォント定義、攻撃予告のモデルを再生成できます。`--check` で配布素材を照合し、`--preview <PNGパス>` でゲージ・警告・予告テクスチャの見本を描画できます。見本は配布素材の静的な描画で、実クライアントの表示確認ではありません。統合版の字形順は対応済みの接続とサーバーの契約なので、再配置する場合は互換版を更新します。

## 挑戦開始カウントダウン v1

`challenge-countdown-version.txt=1` はボス／ダンジョン開始の画像・音声が一式揃うことを表す。Java manifest は `challengeCountdown: "1"`、Bedrock は選択済みパックのマーカーと22フレーム・5短音を検証する。従来の gameplay-sounds v1 だけでは対応扱いしない。

`python scripts/generators/generate-challenge-countdown.py` は Pillow・numpy・imageio-ffmpeg を使い、同梱のライセンス済み NotoSansJP atlasから画像・名前fontを、数式合成からOgg短音を再生成する。新たなOSフォントや音源素材は不要。リングは10秒を維持し、3→1を強調。金／青緑で名前も色付けし上部へ表示する。

Bedrock Title factory はGeyserの先頭 `§r` を除いた `arcd1:b:0..10` / `arcd1:d:0..10` の完全一致だけを画像表示し、その他のTitleはバニラ定義をそのまま継承する。専用音は `astralrecord:challenge.countdown.{tick,three,two,one,start}`。各秒をサーバーから独立送信し、中断時は停止する。

### Java版の挑戦開始と地図

Java配布パックの `challenge-entry-version.txt` が `1` の場合、`challengeEntry: "1"` の互換情報を使います。既存の挑戦カウントとダンジョン生成の互換情報も揃い、パックの適用に成功した接続で、新しい石造札を表示します。ダンジョンでは残り10〜4秒で実際の区画と通路が現れ、3秒で両脇の封印が点灯し、完成図を1秒まで表示します。0秒は `ENTER` を表示します。ボス戦では冠紋と `ENGAGE` を表示します。地図が未準備の秒は同じ位置に数字と挑戦名を表示し、準備できた地図は次の通知から加わります。

`python scripts/generators/generate-challenge-entry.py --check` はPillowで描画素材の再生成結果を照合します。`--glyphs <地図のJSON文字列配列> --preview <PNGまたはGIF>` でJava版の320×240 GUIに配置した進行を描画します。地図のJSONは「ダンジョン生成カットイン」節と同じ形式です。`--boss` でボス戦、`--name <挑戦名>` で名前、`--seconds 10 4 3 1 0` で確認したい秒、`--pack <Java ZIP>` で配布版素材を指定できます。

## ダンジョン生成カットイン

Java 版の対応パックでは、ダンジョンへの転送後、開始カウントダウン中に配置図を表示します。計画された X/Z 座標と通路の中心線を配置図に縮約し、入口から石畳と部屋が現れます。方形・円形の区画とボス部屋の封印扉を描き分けています。フォントは `astralrecord:dungeon_generation`、互換版は `dungeon-generation-version.txt` の `1` です。

`50_resourcepack/` から `python scripts/generators/generate-dungeon-generation.py --check` で再生成結果を照合できます（Pillow が必要）。`--preview <PNG または GIF>` で導入を描画できます。進行を確認する場合は、Java 側で `DungeonGenerationCutin.intro()` と `frame(i)` の `TextComponent.content()` を順番に UTF-8 の JSON 文字列配列へ書き出し、`--glyphs <JSON>` を指定します。`--pack <Java ZIP>` を追加するとビルド済みパックの定義とテクスチャで描画します。既定の描画倍率はタイトルと同じ 4 倍です。

## 挑戦開始パネル

Java 版の対応パックでは、ダンジョンとボスの開始カウントダウン中に、大型のパネルをタイトルとして表示します。ダンジョンは生成図、部屋数、ボス部屋の発見状況を表示します。ボスは頭部、称号、ボスマスタの説明文（伝承）、特徴タグを表示します。どちらも0.25秒ごとに更新します。互換版は `challenge-panel-version.txt` の `1` です。Java manifest では `challengePanel: "1"` で配布します。統合版とパック未適用の接続では、従来のカウントダウンを表示します。

- 絵柄：`astralrecord:challenge_panel` のビットマップ字形です。1論理pxを8画素で描きます。256×256画素に収まらない枠と開始帯は分割しています。頭部は既存の `item/gui/gui_mob_head_*.png` を参照します。
- 文字：`astralrecord:challenge_panel_<行>` の ttf 定義です。Noto Sans JP の可変フォントを、太さ500・700・800に固定して部分化しています（JIS X 0208 と ASCII）。行ごとの縦位置は `shift` で決めます。横位置は、サーバーが小数幅の空白字形で合わせます。
- サーバー用の配置情報：`hud-metadata/challenge-panel.json` と `challenge-panel-advances.txt` です。Minestom のビルドで JAR に同梱します。字形を変えたら、パックと同じ版をサーバーにも配布します。

再生成には、[google/fonts の固定コミット](https://github.com/google/fonts/tree/295d98a7a0c17c68f1341eaeea354e7960ea70d3/ofl/notosansjp) の `NotoSansJP[wght].ttf` を使います。SHA-256 は `c2f3b4d4…0fc68f` で、スクリプトで照合します。

```powershell
uv run --no-project --with pillow==13.0.0 --with fonttools==4.60.1 python 50_resourcepack/scripts/generators/generate-challenge-panel.py <NotoSansJP[wght].ttf のパス>
```

`python 50_resourcepack/scripts/generators/generate-challenge-panel.py --check` で、生成物の構成と参照先を照合できます。字形の割り当て（文字番号）が変わる再生成では、互換版を上げます。対象は、生成スクリプトの版、`build-resourcepack.ps1`、`deploy-debug.ps1`、Minestom の `ServerResourcePack` と `JavaPackDistribution`、配置情報の `version` です。JAR とパックは別の手順で配布されるため、版をそろえないと、配布の時差の間に表示が崩れます。ライセンスは既存の `licenses/OFL-NotoSansJP.txt` に含まれます。

## キー操作メニュー

Java 版の対応パックでは、メインメニューとプレイヤー設定を、目の前に表示する大型のパネル（タイトル）として開きます。W A S D で選び、スペースで決定、スニークで閉じる・戻ります。操作中は見えない座席に乗せて移動を止めます。パネルはタイトルで描くため、挑戦開始のカウントダウンなどほかのタイトルが出るときは閉じ、その間はチェスト画面で開きます。プレイヤー設定は W S で項目、A D で値を選び、上端のタブ（一般・画面UI）は W で選びます。プレイヤー設定の「メニューの形式」でチェスト画面に戻せます。互換版は `menu-panel-version.txt` の `1` です。Java manifest では `menuPanel: "1"` で配布します。統合版、パック未適用の接続、チェスト画面を選んだ場合は、従来のチェスト画面を開きます。

- 絵柄：`astralrecord:menu_panel` のビットマップ字形です。挑戦開始パネルと同じ 104×62 論理pxで、1論理pxを8画素で描きます。背景（見出しのリボン、ボタン、タブ、一覧、説明欄、操作案内）は横26論理pxずつに分割しています。選択枠、無効の陰、スクロールのつまみ、キーの台座、説明欄のアイコンは個別の字形です。アイコンは GUI アイコンの原画を使います。
- 文字：`astralrecord:menu_panel_<行>` の ttf 定義です。挑戦開始パネルの部分化フォント（`challenge_panel/noto_sans_jp_<太さ>.ttf`）と字送り表を共有します。
- サーバー用の配置情報：`hud-metadata/menu-panel.json` です。ボタンの並び、列と行の位置、説明欄の幅などの `layout` も含みます。Minestom のビルドで JAR に同梱します。

```powershell
uv run --no-project --with pillow==13.0.0 python 50_resourcepack/scripts/generators/generate-menu-panel.py
```

`--check` で生成物の構成と参照先を照合できます。挑戦開始パネルの再生成で部分化フォントや字送り表が変わった場合も、こちらを再生成して照合します。字形の割り当てが変わる再生成では、挑戦開始パネルと同じ対象（生成スクリプト、`build-resourcepack.ps1`、`deploy-debug.ps1`、Minestom の `ServerResourcePack` と `JavaPackDistribution`、配置情報の `version`）で互換版を上げます。

## TAB リスト（Java版ダークファンタジー）

Java 版でサーバーリソースパック適用済みの接続に対し、Velocity Proxy（`AstralRecordProxy`）がダークファンタジー調の TAB ヘッダー・フッターおよびプレイヤー行を描画します。Bedrock Edition およびパック未適用時はテキスト版のフォールバックを表示します。互換版マーカーは `versions/tab-list-version.txt` の `1` です。

- 装飾：`astralrecord:tab_decor` のビットマップ字形です。Web サイト（`30_web/AstralRecordWeb/AstralRecordWeb/wwwroot/images/icon.png`）のブランドアイコンを角欠け金枠に収めた上部エンブレム（240x24px・8フレーム: `\uE000`〜`\uE007`）、蒼光・金光の走査パルス付き区切り線（240x10px・12フレーム: `\uE010`〜`\uE01B`）、下部フィニアル（8フレーム: `\uE020`〜`\uE027`）、ミニアイコン（`\uE030`〜`\uE033`）を収録します。
- 文字：`astralrecord:tab_title`（見出し `Astral Record` 用、サイズ 13.0）だけ Web サイトと同じ Cinzel Bold（`assets/astralrecord/font/tab_list/cinzel_bold.ttf`、ライセンス `licenses/OFL-Cinzel.txt`）を使い、日本語や非ラテン記号は `minecraft:default` へフォールバックします。本文・ラベル・プレイヤー行は Minecraft 標準フォントで描画します。

```powershell
python 50_resourcepack/scripts/generators/generate-tab-list.py
python 50_resourcepack/scripts/generators/generate-tab-list.py --check
```

## スキル詠唱・発動表示

Java 版の対応パック（`skill-cast-hud-version.txt` の `1`、manifest `skillCastHud: "1"`）では、スキル詠唱中と発動時にサブタイトル規模の表示と `astralrecord:skill_cast` の進捗バー（`\uE610`〜`\uE628`）・発動装飾（`\uE629`）・インラインアイコン（`\uE600`〜`\uE603`）を重ねます。生成元は `scripts/generators/generate-skill-cast-hud.py`、統合版・未適用時は同規模の装飾サブタイトルへフォールバックします。

## Bedrock reward and world-display compatibility

Combat reward text, time, and item rows are rendered together as a Geyser nametag.
The independent Bedrock decorative frame is disabled; Java reward frames are unchanged.
Animated reception packs are admitted only when both 32-frame texture sequences are complete.
Older complete static reception packs remain supported. Without a verified mandatory
pack, the Bedrock gate, reception sword, and waystone use non-interactive vanilla
markers instead of disappearing. To avoid double markers, update Paper and the
Geyser extension together; use the matching pack and reconnect.
