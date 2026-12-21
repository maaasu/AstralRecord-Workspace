# AstralRecord リソースパック

Java Edition と Bedrock Edition に戦闘 HUD、討伐リザルト、ダメージ数値、アクションリング、アイテムモデル、武器通常攻撃と釣りの演出、GUI 共通アイコンを配布します。配布するアイテムの外観は [item-models.json](item-models.json)、GUI 専用アイコンは [gui-icons.json](gui-icons.json) で管理します。

両版のパックは Minestom を主系統とし、既存 Paper 環境とも互換を維持します。Minestom で表示できる画面・演出は機能ごとの実装で確認し、詳細仕様は `docs/` 配下の各資料を照合してください。[Minestom の設計目次](../05_minestom/docs/ARCHITECTURE.md)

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

- 作業規約・確認手順: [作業ルール](docs/作業ルール.md) · [描画の確認](docs/描画の確認.md) · [装備の見た目](docs/装備の見た目.md) · [GUI 対応表](docs/GUI_COVERAGE.md)
- 詳細仕様:
  - [HUD・GUI・パネル仕様](docs/HUDとGUI仕様.md)（GUI、モブの頭、クエスト追跡 / アクションリング CT / ドッジ回数 / 現在地 / 戦闘 HUD、頭上表示、挑戦パネル、キー操作メニュー、TAB リスト、スキル詠唱表示）
  - [ボス・戦闘演出・効果音仕様](docs/ボスと演出仕様.md)（モルグラス、サンバード、セレネア、ニクセロン、不死鳥、釣り、ダメージ数値、アクションリング、武器通常攻撃、プレイヤースキル演出、効果音）
  - [アイテムモデル・着用防具・ワールド表示仕様](docs/アイテムとワールド表示仕様.md)（アイテムモデル、ツールチップ、握り位置、2D アイテム、着用防具、編集元台帳、ウェイストーン・NPC・受付・帰還ポータル）

## 対象と構成

- Java Edition 1.21.11〜26.3（リソースパック形式 75.0〜97.1）。ダメージ数値は `astralrecord:damage_number` フォントと `damage-number-motion.json` の補間を使います。
- Bedrock Edition は Geyser 拡張経由でクライアントエンティティ・カスタムアイテム・JSON UI を配布します（未適用接続は標準テキスト・バニラ表現へフォールバック）。

## ビルド

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File 50_resourcepack/scripts/build-resourcepack.ps1
```

`dist/AstralRecordResourcePack.zip`（Java Edition）と `dist/AstralRecordResourcePack.mcpack`（Bedrock Edition）を生成します（`-OutputDirectory <dir>` で出力先指定可。生成アーカイブはコミット対象外）。同じ入力から決定的に同一バイト列を生成し、BE の `textures/item_texture.json` が [Geyser 拡張の上限設定](../10_plugin/AstralRecordGeyserExtension/src/main/resources/bedrock-pack-validation.properties) を超える場合は書き出し前にビルドを停止します。

各種素材の再生成スクリプトは `scripts/generators/`、検証スクリプトは `scripts/validators/` に配置しています（通常ビルドに Python は不要）。

## サーバー配布

- **API・パック配布（Dev / Prod）**: [API・リソースパック配布ツール](../60_tool/deploy/api-resourcepack/README.md) で両版アーカイブとマニフェストを更新します。
- **Minestom Dev**: パック配布後に [Minestom Dev 配布ツール](../60_tool/deploy/minestom-dev/README.md) で起動すると、マニフェストから最新 Java パックを取得します。運転手順は [Minestom README](../05_minestom/README.md#ビルド配布運転) を参照してください。
- **Bedrock（Proxy / Geyser 拡張）**: [Geyser 拡張 README](../10_plugin/AstralRecordGeyserExtension/README.md) に従い `gameplay.enable-custom-content: true`・`gameplay.force-resource-packs: true` を有効化します。新規アイテム・防具・GUI カタログを追加した場合は Proxy 再起動とクライアント再接続で反映されます。
- **参加条件と互換版判定**: JE は構成段階のパック適用成功とマニフェスト互換版、BE は Geyser 拡張による管理パック登録と交渉完了を照合します。配布全体の入口は [60_tool README](../60_tool/README.md) を参照してください。

## 仕様アンカー（他資料・スキルからの参照用）

### アイテムモデル

アイテムモデルの登録台帳・命名・両版生成の詳細は [アイテムモデル](docs/アイテムとワールド表示仕様.md#アイテムモデル) を参照してください。

### 武器の握り位置

武器の握り座標と基準の詳細は [武器の握り位置](docs/アイテムとワールド表示仕様.md#武器の握り位置) を参照してください。

### 着用防具

着用防具の契約と検証の詳細は [着用防具](docs/アイテムとワールド表示仕様.md#着用防具) を参照してください。

### プレイヤースキル演出

プレイヤースキル演出の定義と両版表示の詳細は [プレイヤースキル演出](docs/ボスと演出仕様.md#プレイヤースキル演出) を参照してください。
