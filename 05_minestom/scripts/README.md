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
- `@astralrecord/api` の汎用コマンド（`damageArea`, `damageEntity`, `spawnProjectile`, `telegraph`, `scheduleTimer`, `buff`, `heal`, `particle`, `sound`, `moveToward`, `setPhase`, `spawnDisplay`, `playSprite`, `setEntityModel`, `setImmune`, `bossBar`, `spawnMob` 等）を返すことで、Java サーバーのビルド・再起動なしでスキル・モブ・ボスロジックとリソースパック演出をホットリロードできます。
- 開発環境（Dev2）では、ゲーム内から `/content reload [all|skill|master|pack]` を実行することで、TS 増分ビルド・関連 YAML マスター（スキル／モブ／ボス／バフ）の差分同期と Dev API 高速シード・Java 版差分オーバーレイパック生成＆オンライン Java プレイヤー全員への強制配信を 3 並列で一括実行できます（CLI からは `60_tool/dev-content-reload.bat` でも実行可能）。
- サーバー側では `ASTRAL_CONTENT_SCRIPTS_DIR`（または `<serverRoot>/scripts/dist`）を `DynamicContentRuntime` が自動監視し、保存または `/content reload` から即座に新世代へ切り替わります。
- リソースパックを常駐監視でホットリロードする場合は `node 50_resourcepack/scripts/watch-overlay.mjs`（ワンショット差分配信は `--once --diff-only --publish-dir <dir> --public-base <https-url>`）を使用します。

## 生成物

`dist/current.json` と `dist/bundles/<SHA-256>.js` を生成します。

```json
{"schemaVersion":1,"apiVersion":1,"entries":[{"kind":"skill","id":"example","file":"bundles/<SHA-256>.js","sha256":"<SHA-256>"}]}
```

- ビルド時はバンドルを書き出してから一時ファイルをリネームし、`dist/current.json` を原子的に更新します。
- 同一 `dist/` への同時公開はロック（`dist/.build-lock`）で拒否します。異常終了でロックが残った場合のみ、他プロセスがないことを確認して削除してください。
