# AstralRecord リソースパック

Java Edition と Bedrock Edition に戦闘 HUD、討伐リザルト、ダメージ数値、アクションリング、アイテムモデル、武器通常攻撃と釣りの演出、GUI 共通アイコンを配布します。配布するアイテムの外観は [item-models.json](item-models.json)、GUI 専用の 221 種・269 割り当ては [gui-icons.json](gui-icons.json) で管理します。

両版のパックは Minestom と既存 Paper 環境で共用します。Minestom で表示できる画面・演出は機能ごとの実装で確認し、詳細仕様は `docs/` 配下の各資料を照合してください。[Minestom の設計目次](../05_minestom/docs/ARCHITECTURE.md)

## ディレクトリ構成

| パス | 役割 |
|:--|:--|
| `assets/` | Java Edition パック本体（`astralrecord` / `minecraft` 名前空間） |
| `bedrock/` | Bedrock Edition パック本体 |
| `overlays/` | Java フォーマット別のシェーダーオーバーレイ（`quest_hud_84` / `88` / `97`） |
| `fallbacks/` | Java アイテム定義（`java-items/`）と Bedrock attachable（`bedrock-attachables/`）のフォールバック |
| `sources/` | 原画・生成元の入力素材（`gui-source/`、`java-gui-native/`、`action-ring-hud/`） |
| `versions/` | 配布パックへ収録する互換版マーカー（`*-version.txt`）と検証ハッシュ（`*.sha256`） |
| `hud-metadata/` | サーバー・Geyser 拡張・ツールと共用する HUD 台帳・字幅データ |
| `licenses/` | 同梱ライセンス・出典文書（`NOTICE-GUI.txt` を含む） |
| `blockbench/` | Blockbench 編集元と 32×32 ピクセル原画 |
| `scripts/` | ビルド入口（`build-resourcepack.ps1`）、ビルド部品（`builders/`）、生成器（`generators/`）、検証器（`validators/`） |
| `docs/` | 作業ルール、確認手順、機能別の詳細仕様書 |
| `dist/` | ビルド生成物（`AstralRecordResourcePack.zip` / `.mcpack`、`.gitignore` 対象） |

## ドキュメント一覧

- 作業規約・確認手順: [作業ルール](docs/作業ルール.md) · [描画の確認](docs/描画の確認.md) · [装備の見た目](docs/装備の見た目.md) · [GUI対応表](docs/GUI_COVERAGE.md)
- 詳細仕様:
  - [HUD・GUI・パネル仕様](docs/HUDとGUI仕様.md)（GUI、モブの頭、クエスト追跡 / アクションリング CT / ドッジ回数 / 現在地 / 戦闘 HUD、頭上表示、挑戦パネル、キー操作メニュー）
  - [ボス・戦闘演出・効果音仕様](docs/ボスと演出仕様.md)（モルグラス、サンバード、セレネア、ニクセロン、不死鳥、釣り、ダメージ数値、アクションリング、武器通常攻撃、プレイヤースキル演出、効果音）
  - [アイテムモデル・着用防具・ワールド表示仕様](docs/アイテムとワールド表示仕様.md)（アイテムモデル、ツールチップ、握り位置、2D アイテム、着用防具、編集元台帳、ウェイストーン・NPC・受付）

## 対象と構成

- Java Edition 1.21.11〜26.3（リソースパック形式 75.0〜97.1）は `astralrecord:damage_number` フォントを使います。縁付きの数字と記号を収録します。Minestom は `damage-number-motion.json` の到達点を送り、Java クライアントの表示エンティティがヒットごとに上昇・縮小・フェードを補間します。
- Bedrock Edition は `astralrecord:damage_number` クライアントエンティティを使います。数字をカメラに向けて中央に揃え、上昇しながら縮小・フェードさせます。小数と `＜0.1` の表示には `damage-number-decimals-version.txt` の互換版1が必要です。表示に対応するパックを適用していない接続では、Geyser が標準のテキストを表示します。

## ビルド

```powershell
powershell -ExecutionPolicy Bypass -File 50_resourcepack/scripts/build-resourcepack.ps1
```

`dist/AstralRecordResourcePack.zip`（Java Edition）と `dist/AstralRecordResourcePack.mcpack`（Bedrock Edition）を生成します。各種素材の再生成スクリプトは `scripts/generators/`、検証スクリプトは `scripts/validators/` に配置しています。

## サーバー配布

### Minestom Dev2

両版のパックをビルドし、配布用アーカイブとハッシュを共有 API・Web の配布物に含めます。Dev2 の Java パックの配信設定と参加確認は、対象版の Minestom の手順に従います。統合版は独立した Proxy と Geyser 拡張の配布経路を確認します。[ビルド・配置の入口](../60_tool/README.md) · [Minestom の開発・運転](../05_minestom/README.md#ビルド配布運転) · [Geyser 拡張](../10_plugin/AstralRecordGeyserExtension/README.md)

### 既存 Paper チャネル

Minestom Dev2 向けの API と両版パックは [05 番](../60_tool/05-deploy-api-resourcepack/README.md) で更新します。マニフェスト方式の Dev2 は、05 の配布成功後に [01 番](../60_tool/01-deploy-debug/README.md) で起動すると新しい Java パックを取得します。統合版は Geyser 拡張の取得周期とクライアントの再接続で反映されます。

1. 既存の Paper 環境で配布が必要な場合は、API・Web・Plugin を有効にした設定で `paper-deploy-debug.bat` を実行します。API の配置物に両版のパックと最新ハッシュを含め、対応する RPG Plugin を各チャンネルに配置します。[既存 Paper の配布手順](../60_tool/01-deploy-debug/Paper.md)
2. [Geyser Extension の導入手順](../10_plugin/AstralRecordGeyserExtension/README.md) に従って、同じ Velocity 上の AstralRecordProxy と Geyser 拡張を更新します。Geyser で `gameplay.enable-custom-content: true` と `gameplay.force-resource-packs: true` を設定して再起動します。拡張は起動時と以後約60秒ごとに Bedrock パックを確認し、新しい接続へ配布します。
3. RPG Plugin で `resourcePack.managed.enabled: true` を設定し、`resourcePack.managed.publicBaseUrl` に Java ZIP の公開 Web を指定します。Java ZIP は公開 Web の受信上限 250 MiB 以内に収め、配置後に `/resource-packs/java/{sha1}.zip` から取得した ZIP の SHA-1 が API のマニフェストと一致することを確認します。Paper の `server.properties` は `resource-pack=` と `require-resource-pack=false` にして、RPG Plugin の管理配布に一本化します。

#### 参加条件

- Java 版の RPG チャンネルは、API が公開した固定 HUD 対応リビジョンのパックについて、接続の構成段階で `SUCCESSFULLY_LOADED` を受け取ってから参加を許可します。`ACCEPTED` と `DOWNLOADED` の段階では待機します。拒否した場合は、サーバー一覧で AstralRecord を選び、「編集」から「サーバーリソースパック」を「有効」にして再接続してください。
- 統合版は、固定 HUD 対応リビジョンを含む管理パックを Geyser がその接続の配布対象に登録し、強制配布の交渉を完了してから参加を許可します。拒否した場合や読み込みに失敗した場合は、サーバーに再接続し、表示されたパックのダウンロードと適用を許可してください。Geyser の公開 API で確認できるのは、配布対象の登録と接続単位の交渉完了までです。
- アクションリングの台帳や固定 HUD を更新したら、両版のパックを API に公開し、対応する RPG Plugin と Geyser 拡張を配置して再起動します。プレイヤーはサーバーへ再接続して更新を適用します。

RPG Plugin の `resourcePack.bedrockNamePrefixes` は、Velocity の Floodgate の接続名接頭辞と一致させます。現行環境では `.` を使います。Java アカウントとリンクした統合版プレイヤーを受け付ける場合は、各 RPG バックエンドにも Floodgate を導入し、Velocity 側で `send-floodgate-data: true` を設定して同じ `key.pem` を使います。RPG バックエンドへの接続は Velocity 経由に制限します。

後続の機能は RPG の `ResourcePackService.hasRequiredPack(UUID)` で接続の適用済み判定を参照できます。Java 版では構成段階から引き継いだ適用結果を、統合版では RPG が Proxy から受け取った固定 HUD 対応リビジョンを使います。統合版の参加制御は Geyser と Velocity の段階で実行され、RPG への通知はチャンネルに接続した後に届きます。Velocity からは Geyser 拡張の `hasRequiredResourcePack(UUID)` で現在の統合版接続を確認できます。

#### 参加条件の検証

- Purpur 1.21.11 の隔離サーバーで、Java 版の承諾・ダウンロード完了・別の要求 ID への成功応答では参加を待機し、対象の読み込み成功で参加したことを確認しました。拒否、ダウンロード失敗、読み込み失敗、非対応リビジョン、配布情報なしの場合に、対応する日本語の切断理由を確認しました。同じプレイヤーが再接続すると、新しい要求を照合しました。
- Velocity 4.3.1 上の Geyser 2.12.1 で、統合版のパック広告・スタック・交渉完了後の参加、交渉中の拒否、非対応リビジョン、強制配布無効時の切断を確認しました。交渉中の拒否と転送・読み込み失敗には、Geyser が返す共通理由に対して日本語の案内を返します。
- 検証にはプロトコル試験クライアントを使いました。製品クライアントの切断画面と固定 HUD の描画、Floodgate リンク済みアカウントの実接続は未確認です。

## 仕様アンカー（他資料・スキルからの参照用）

### アイテムモデル

アイテムモデルの登録台帳・命名・両版生成の詳細は [アイテムモデル](docs/アイテムとワールド表示仕様.md#アイテムモデル) を参照してください。

### 武器の握り位置

武器の握り座標と基準の詳細は [武器の握り位置](docs/アイテムとワールド表示仕様.md#武器の握り位置) を参照してください。

### 着用防具

着用防具の契約と検証の詳細は [着用防具](docs/アイテムとワールド表示仕様.md#着用防具) を参照してください。

### プレイヤースキル演出

プレイヤースキル演出の定義と両版表示の詳細は [プレイヤースキル演出](docs/ボスと演出仕様.md#プレイヤースキル演出) を参照してください。
