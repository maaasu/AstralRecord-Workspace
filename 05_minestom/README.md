# AstralRecord ゲームサーバー（Minestom）

`05_minestom/` は AstralRecord の主系統 RPG ゲームサーバーです（プレイ用 `prod` と開発用 `dev` の2環境で運転します）。

## 経緯

旧 Paper プラグイン（[`10_plugin/AstralRecord/`](../10_plugin/AstralRecord/README.md)）で開発を進めてきましたが、処理性能と実装自由度の制約を解消するため、Java 25 と Minestom を用いた独自サーバー開発環境へ移行しました。共有 REST API、マスタデータ（`40_filebase/`）、リソースパック（`50_resourcepack/`）、ロビー・Velocity・Geyser 構成はそのまま引き継いでいます。

## 動作環境

- **Java**: Java 25
- **フレームワーク**: Minestom 26.3（プロトコル 777）
- **ビルド**: Maven（`pom.xml`、配布成果物は `target/server.jar` および `target/graal-compiler/*.jar`）
- **スキル定義**: TypeScript → JS バンドル（`scripts/`、サーバー実行時は GraalJS を同梱し Node.js 不要）

## ディレクトリ構成

| パス | 役割 |
| --- | --- |
| `src/` | Java ゲームサーバー本体およびテスト |
| `config/lang/` | ゲームサーバー用メッセージ辞書（`ja.json` / `en.json`）。配布対象 |
| `docs/` | サーバー設計目次（[ARCHITECTURE.md](docs/ARCHITECTURE.md)） |
| `scripts/` | TypeScript スキル定義とビルドツール（[scripts/README.md](scripts/README.md)） |
| `benchmarks/` | Windows PowerShell 向け隔離負荷ベンチマーク（[benchmarks/README.md](benchmarks/README.md)） |
| `Start-Minestom.ps1` | サーバー起動・停止・HotSwap ラッパー（配布対象） |

API 接続設定（`config/api.json`）、内部 CA、Velocity 転送鍵、リソースパック配信設定、ワールド地形、プレイヤーデータなどの環境固有ファイルはデプロイ先（例: `C:\server\AstralRecord-Dev\10_Dev`）で管理し、Git には含めません。

## ステラシード

- 広場の東にある測量卓で模型に照準を合わせると、本人にだけ四隅の光と行き先が表示されます。クリック・タップで攻略済みの星標へ直接移動し、未攻略なら最寄りの攻略済み地点まで移動して徒歩の案内を始めます。中央広場が最寄りならその場から案内します。
- 測量卓の中央の印・余白・枠や、各星標からステラマップを開けます。雑貨店の「ステラマップ」を手に持つと現在地を表示し、使用、左クリック、スニークのいずれかで地図メニューを開きます。カルトグラフの登録や耐久消費はありません。
- 広場と攻略済みの星標へは無料で移動できます。未攻略の星標は行き先に設定できます。挑戦中は歩いた周辺と足跡を記録し、地図メニューで帰り道の案内を切り替えます。
- 開拓記録は入場したワールドの所有者単位です。討伐報酬はその挑戦に入場している参加者ごとに精算します。星標の接続は `SectorCoord.neighbors(seed)`、エリアの特徴表示は `StellaSeedArea.features()` で共有します。
- 開拓に合わせて物理サイズを変えず、測量卓は常に固定11×11ブロック（模型表示幅8.64ブロック）です。表示倍率（超拡大5×5・標準9×9・縮小15×15・広域21×21・超広域31×31・全体表示）と表示中心をプレイヤーごとに独立管理し、100〜1,000エリア超でも距離に応じた詳細度（高精細／簡易／広域ドット・集合クラスタ）と差分更新で描画します。
- 測量卓の外枠（四辺の方角タブと西縁の真鍮ダイヤル）で移動・拡大・縮小・全体表示・現在地復帰を操作できます。左クリック／タップのみで全操作が完結し、集合クラスタのクリックでその地域を拡大します。
- 遠方の解放済み区画はメタデータのみで地図・GUIに表示し、チャンク生成と星標配置は近づいたときや移動時にオンデマンド実行します。管理者コマンド `/stellaseed clear <1-2000> [<player|uuid>]` および `/stellaseed clear target`（視点先）で攻略テストができます。
- Java版の測量卓モデルは適用済みパックと配布情報のSHA-1が一致し、`stellaMapTable` が `"2"` の場合に使用します。未適用時もブロック模型を選択できます。統合版は対応する Geyser 拡張とパックの適用通知（`stella_map_table_v3_ready`）を受けた接続で模型・操作部品を選択でき、それまでは台をタップすると地図メニューが開きます。

## ビルド・配布・運転

### ビルドと検証

```powershell
# ローカルの JDK 25 / Maven で検証・パッケージ化
mvn -f 05_minestom/pom.xml clean verify

# ワークスペースの配布スクリプトでビルドと成果物を確認（オフライン時は -Offline を追加）
60_tool\deploy\minestom-dev\deploy-dev.bat -BuildOnly
```

- `mvn` / JDK 25 が `PATH` にない環境では、`C:\server\AstralRecord-Dev\10_Dev\tools` の `jdk25` / `maven\bin\mvn.cmd` / `-Dmaven.repo.local=...\m2` を使用する（`--offline` 可）。

### 配布とホットスワップ

- **再起動付き配布・復旧**: [minestom-dev](../60_tool/deploy/minestom-dev/README.md)（復旧は `deploy-dev.bat -RecoverOnly`）
- **稼働中メソッド本体のホットスワップ**: [minestom-hotswap](../60_tool/deploy/minestom-hotswap/README.md)
- **ツールチェーンと配布対象の詳細**: [minestom-dev](../60_tool/deploy/minestom-dev/README.md)

### 直接運転（Dev）

デプロイ先（既定: `C:\server\AstralRecord-Dev\10_Dev`、待受 TCP 25574）で PowerShell 7 から実行します。

```powershell
pwsh -File .\Start-Minestom.ps1
pwsh -File .\Start-Minestom.ps1 -Action NpcStatus
pwsh -File .\Start-Minestom.ps1 -Action Stop
```

## 関連ドキュメント

- [設計目次](docs/ARCHITECTURE.md)
- [コマンドのタブ補完](docs/コマンドのタブ補完.md) · [例外と切断ログ](docs/例外と切断ログ.md) · [プレイヤー状態の保存](docs/プレイヤー状態の保存.md) · [GUIの可否表示](docs/GUIの可否表示.md) · [GUIの演出とサウンド規約](docs/GUIの演出とサウンド規約.md) · [システムチャット規約](docs/システムチャット規約.md)
- [TypeScript スキル開発・ビルド](scripts/README.md)
- [隔離負荷ベンチマーク](benchmarks/README.md)
- [リソースパック](../50_resourcepack/README.md)
- [旧 Paper 版の参照先](../10_plugin/AstralRecord/README.md)（旧仕様・保存契約の照合用）
