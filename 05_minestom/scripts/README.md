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

- `src/skills/`・`src/mobs/`・`src/bosses/` に定義を置き、`src/shared/` に共通処理をまとめます。
- 新規の `.ts` ファイルは `export default defineSkill({ id: "...", onCast(ctx) { ... } })` / `defineMob(...)` / `defineBoss(...)` の形式で置けば、`catalog.json` への手動追記なしで自動検出・バンドルされます（既存の `catalog.json` 登録も引き続き有効です）。
- `@astralrecord/api` の汎用コマンド（`damageArea`, `spawnProjectile`, `telegraph`, `scheduleTimer`, `buff`, `heal`, `particle`, `sound`, `moveToward`, `setPhase` 等）を返すことで、Java サーバーのビルド・再起動なしでスキル・モブ・ボスロジックをホットリロードできます。
- サーバー側では `ASTRAL_CONTENT_SCRIPTS_DIR`（または `<serverRoot>/scripts/dist`）を指定すると `DynamicContentRuntime` が `dist/current.json` を自動監視し、保存から即座に新世代へ切り替わります。
- リソースパックも同時にホットリロードする場合は `node 50_resourcepack/scripts/watch-overlay.mjs` を起動し、サーバー側で `ASTRAL_RESOURCEPACK_MANIFEST`（または `<serverRoot>/resourcepack/pack-manifest.json`）を指定します。

## 生成物

`dist/current.json` と `dist/bundles/<SHA-256>.js` を生成します。

```json
{"schemaVersion":1,"apiVersion":1,"entries":[{"kind":"skill","id":"example","file":"bundles/<SHA-256>.js","sha256":"<SHA-256>"}]}
```

- ビルド時はバンドルを書き出してから一時ファイルをリネームし、`dist/current.json` を原子的に更新します。
- 同一 `dist/` への同時公開はロック（`dist/.build-lock`）で拒否します。異常終了でロックが残った場合のみ、他プロセスがないことを確認して削除してください。
