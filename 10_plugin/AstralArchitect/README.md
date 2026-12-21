# AstralArchitect

FastAsyncWorldEdit で選択した局所範囲をチケットとして保存し、AI が作成した候補を差分検証・適用・ロールバックする独立 Paper プラグインです。建築デザインは Codex（[`$astralarchitect-builder`](../../.codex/skills/astralarchitect-builder/SKILL.md)）が担当し、プラグインは範囲保存・検証・適用・ロールバック・チケット管理のみを担当します。

## 対象環境

- Minecraft Java Edition 26.3 / Java 25 / Paper 26.3（Dev は PumpkinMC + PatchBukkit）
- FastAsyncWorldEdit-Paper 2.16.3（必須依存）
- Python 3.10 以上（[companion ticket CLI](tools/README.md)）

## 安全境界と開発方針

- プレイヤー操作はクリエイティブモードかつ `astralarchitect.use` 権限必須（全チケット操作は `astralarchitect.admin`）。コンソールは `help` / `list` / `info` / `delete` / `restore` / `reload` のみ使用可能。
- `source.schem` は作成時の不変正本（SHA-256 不一致は改ざんとして拒否）。AI 候補は必ず専用 CLI 経由で `candidate.schem` のみ編集する。
- 適用時は `source.schem`、ロールバック時は `applied.schem` との差分および現在ワールドとの競合を再検証し、選択範囲外は変更しない。Block Entity / Entity / Biome の変更は拒否する。
- PatchBukkit 上では FAWE の World Native Access で適用・ロールバック前後のブロックを読み戻す。
- 実装規約は [`$astralrecord-code`](../../.codex/skills/astralrecord-code/SKILL.md) に従い、新規 `public` 型・メソッドには日本語 JavaDoc を付ける。

## 基本フローとコマンド

1. WorldEdit / FAWE で選択範囲を指定し、基準ブロックへ照準を合わせて `/architect ticket create <名前>` を実行する。
2. チケット ID を使い、`$astralarchitect-builder` で建築候補を作成する（詳細は [ticket CLI](tools/README.md) および [設計書仕様](../../.codex/skills/astralarchitect-builder/references/blueprint.md)）。
3. `/architect ticket validate <ID>` → `/architect ticket apply <ID>` で検証・適用する。必要に応じて `rollback`、完了後は `delete`（trash へ移動）を実行する。

| コマンド | 説明 |
|:--|:--|
| `/architect help` | 使い方と基本フローを表示 |
| `/architect ticket create <名前>` | 現在の選択範囲と照準先ブロックからチケットを作成 |
| `/architect ticket list` / `info <ID>` | 操作可能なチケットの一覧 / 範囲・基準座標・状態を表示 |
| `/architect ticket validate <ID>` | 候補の形式・範囲・危険な変更を検査し `READY` へ遷移 |
| `/architect ticket apply <ID>` | 検証済み候補の差分をワールドへ適用 |
| `/architect ticket rollback <ID>` | 適用済み差分を元データへ復元 |
| `/architect ticket delete <ID>` / `restore <ID>` | チケットを trash へ移動 / trash から復元 |
| `/architect reload` | 設定を再読込（管理者専用） |

- チャットのチケット ID・保存先・座標はクリックコピー可能。ID 引数は Tab 補完に対応（操作権限内のみ、`restore` は復元先未存在のもののみ）。

## チケット保存構造と状態遷移

実行中データはサーバーの `plugins/AstralArchitect/` 配下に保存する（サイズ上限は `config.yml` の総ブロック数で制御。200×200×200 級の分割処理は対象外）。

| パス | 役割 |
|:--|:--|
| `config.yml` | プラグイン設定（既定 262,144 ブロック上限、trash 保持日数既定 7 日） |
| `.locks/` | worker 処理および CLI / プラグイン間の排他ロック（AI 編集禁止） |
| `tickets/<id>/ticket.json` | 所有者・ワールド・範囲・基準座標・状態・SHA-256 |
| `tickets/<id>/source.schem` | チケット作成時の Sponge Schematic v3（不変） |
| `tickets/<id>/candidate.schem` | 専用 CLI が原子的に更新する AI 編集候補 |
| `tickets/<id>/applied.schem` | 適用時に固定したロールバック用データ |
| `tickets/<id>/attachments/` | プレイヤーが任意配置する参考画像 |
| `trash/` | 削除済みチケットの一時保管領域 |

```text
CREATED -> READY -> APPLYING -> APPLIED -> ROLLING_BACK -> ROLLED_BACK
             ^                                              |
             +----------------------------------------------+
任意の状態 -> TRASHED -> 復元前の状態
```

- 候補編集だけでは `READY` にならず、ゲーム内 `validate` が必須。
- 適用・ロールバック・削除・復元の途中で停止した場合は、同一コマンドの再実行で安全に完了できる（中間状態のまま削除不可）。

## AI による編集とビューアー

- `.schem` バイナリは直接編集せず、`$astralarchitect-builder` の信頼済みラッパー経由で `tools/ticket_cli.py` を使用する（サーバー側 `plugins/AstralArchitect/` へ CLI は配置しない）。
- 読取・編集操作・3D プレビュー・ライブ 3D ビューアーの仕様は [tools/README.md](tools/README.md) および [ticket-contract.md](../../.codex/skills/astralarchitect-builder/references/ticket-contract.md) を参照。

## ビルド・検証・配置

`10_plugin/AstralArchitect/` でプラグイン本体と CLI のテストを実行する。

```powershell
mvn clean test package
python -m unittest discover -s tools -p 'test_*.py'
```

実サーバーへのビルド・配置はワークスペースの配置スクリプト（[deploy.bat](../../60_tool/deploy/astralarchitect/deploy.bat)）を使用する。既定配置先は `60_tool/deploy/astralarchitect/astralarchitect-deploy.config.json` で管理し、`AstralArchitect.jar` のみを更新する（サーバーは自動再起動しない）。

```powershell
# ビルドして既定の開発サーバーへ配置（ビルドのみは -BuildOnly、別先は -PluginsDirectory "<dir>"）
.\60_tool\deploy\astralarchitect\deploy.bat
```
