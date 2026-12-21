# AstralArchitect companion ticket CLI

Codex がチケットを調査し、`candidate.schem` のみを安全に編集するための標準ライブラリ専用 Python CLI です。ワールド適用・削除・ロールバックは行いません。実チケット作業時は `$astralarchitect-builder` の `invoke_ticket_cli.py` 経由で呼び出します。

## コマンド一覧（開発・手動検証用）

`--help` を除き成功・失敗とも stdout に JSON 1 件を出力します（失敗時は非 0 終了）。`live` は起動時 JSON を出力して待機します。

```text
python ticket_cli.py info <ticket-dir>
python ticket_cli.py palette <ticket-dir>
python ticket_cli.py get-block <ticket-dir> <x> <y> <z>
python ticket_cli.py slice <ticket-dir> --y <y> --x-min <x1> --x-max <x2> --z-min <z1> --z-max <z2>
python ticket_cli.py surface <ticket-dir> --x-min <x1> --x-max <x2> --z-min <z1> --z-max <z2>
python ticket_cli.py diff <ticket-dir> --limit 1000
python ticket_cli.py preview <ticket-dir> [--source | --ops <ops.json> | --plan <plan.json> --stage <rough|detail>] --eye <x> <y> <z> --target <x> <y> <z> --output <new.png>
python ticket_cli.py apply-ops <ticket-dir> [--ops <ops.json> | --plan <plan.json>] [--expect-candidate-sha256 <hash>]
```

## 3D プレビュー・ライブ 3D ビューアー

- **`preview`**: 候補をローカル PNG に簡易描画する。`--clip-y` で上部を非表示、`--style clay` で無地形状確認、`--pick X Y` で PNG 座標（左上 `0 0`）の最初に描画寄与したブロック座標・状態を照会できる（別レンダラーの画像座標とは混用しない）。
- **`live` / `live-ops` / `live-export` / `live-stop`**: `127.0.0.1` の空きポートで閲覧専用 WebGL 2 ビューアーを起動する。チケットと同一版（26.3 / 1.21.11）のクライアント JAR が検出された場合（または `--minecraft-jar` 指定時）はゲームモデル・テクスチャで描画する。詳細は [ライブ 3D ビューアー](../../../.codex/skills/astralarchitect-builder/references/ticket-contract.md#プレビュー設計書ライブビューアー運用) を参照。

## 編集操作と安全制約

- `apply-ops` は JSON 配列、`{"operations": [...]}`、単一操作、NDJSON を受け付け、座標はすべてワールド座標。基本操作は `set`（任意 `expect` 付き）・`fill`・`replace`・`line`（スキーマ詳細は `ticket_cli.py` および [ticket-contract.md](../../../.codex/skills/astralarchitect-builder/references/ticket-contract.md)）。
- 設計書 v1（`--plan`）による部品・反復・鏡映、`reapplyRough`、`roof_sheet`（`shiftX` / `span` / `stairs` 自動階段化）の仕様と JSON 記述例は [設計書 v1 仕様](../../../.codex/skills/astralarchitect-builder/references/blueprint.md) を正本とする。
- `expect` 不一致時は一切書き込まず、全操作をメモリ検証後に同一ディレクトリ一時ファイルから `os.replace` で原子置換する。更新時に未使用 Palette 項目を除去して連番化する。
- `plugins/AstralArchitect/.locks/<ticket-id>.lock` で Java プラグインと排他制御する。`source.schem` は SHA-256 照合のみ（書込禁止）、既存 Block Entity 座標への状態変更は拒否する。
- 読取上限は `slice` / `surface` 1 回 16,384 セル。編集展開上限は 500 万ブロックまたはチケット総ブロック数の大きい方、CLI 読込の絶対安全上限は 2,000 万ブロック。
- 候補反映後は必ずゲーム内で `/architect ticket validate <ID>` を実行する。`preview` / `live-export` が返す `baseCandidateSha256`（設計書は `stageSha256` も併用）を `apply-ops` へ渡して競合を防止する。

## テスト

```powershell
python -m unittest discover -s tests -v
```
