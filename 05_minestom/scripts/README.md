# TypeScript スキル開発ツール

TypeScript で記述したスキル定義を型検査し、Minestom サーバー（GraalJS）へ渡す JavaScript バンドルとマニフェスト（`dist/current.json`）を生成します。ゲームサーバーの通常運転に Node.js は不要です。

## 要件

- Node.js 22 以上（開発・ビルド時のみ）

## コマンド

`05_minestom/scripts` で実行します。

```powershell
npm ci --ignore-scripts
npm run typecheck
npm run build
npm run watch
```

## 構成と登録方法

- `src/skills/`（および必要に応じて `src/bosses/`・`src/mobs/`）に定義を置き、`src/shared/` に共通処理をまとめます。
- `catalog.json` に `{"kind":"skill","id":"example","source":"src/skills/example.ts"}` の形式で登録します。
- `@astralrecord/api` から `defineSkill` 等を名前付き import し、`export default defineSkill({ id: "example", ... })` の形で登録 ID と一致させます。ハンドラは同期処理で、ローカル `.ts` の静的 import のみ許可されます。

## 生成物

`dist/current.json` と `dist/bundles/<SHA-256>.js` を生成します。

```json
{"schemaVersion":1,"apiVersion":1,"entries":[{"kind":"skill","id":"example","file":"bundles/<SHA-256>.js","sha256":"<SHA-256>"}]}
```

- ビルド時はバンドルを書き出してから一時ファイルをリネームし、`dist/current.json` を原子的に更新します。
- 同一 `dist/` への同時公開はロック（`dist/.build-lock`）で拒否します。異常終了でロックが残った場合のみ、他プロセスがないことを確認して削除してください。
