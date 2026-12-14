# TypeScript コンテンツ開発ツール（スキル・モブ・ボス）

AstralRecord のスキル・モブ AI・ボスロジックは、Java の固有実装を持たず、**TypeScript + リソースパック + YAML マスターデータのみ**で作成・ホットリロードできる構成です。

このディレクトリ (`05_minestom/scripts`) は TypeScript 定義を型検査し、Minestom サーバー（GraalJS）へ渡す JS バンドルとマニフェスト（`dist/current.json`）を生成します。ゲームサーバーの通常運転に Node.js は不要です。

## ドキュメント一覧

- [スキル作成ガイド](docs/SKILL_GUIDE.md) — アクティブ／パッシブスキルの書き方、YAML・リソースパック連携、レシピ集
- [モブ・ボス作成ガイド](docs/MOB_BOSS_GUIDE.md) — フィールドモブ・ボス戦のフェーズ制御、ギミック、3D モデル・アリーナブロック制御
- [API・コマンドリファレンス](docs/API_REFERENCE.md) — `@astralrecord/api` と `@astralrecord/kit` の全フック・全コマンド・全ヘルパー一覧

## 要件・コマンド

- Node.js 22 以上（開発・ビルド時のみ）

`05_minestom/scripts` で実行します。

```powershell
npm ci --ignore-scripts
npm run typecheck
npm run build
npm run watch
```

## ディレクトリ構成と自動検出

- `src/skills/` — スキル定義 (`export default defineSkill({ id: "...", ... })`)
- `src/mobs/` — モブ AI 定義 (`export default defineMob({ id: "...", ... })`)
- `src/bosses/` — ボス戦闘定義 (`export default defineBoss({ id: "...", ... })`)
- `src/shared/api.ts` (`@astralrecord/api`) — 型契約と `defineSkill` / `defineMob` / `defineBoss`
- `src/shared/kit.ts` (`@astralrecord/kit`) — `vec` / `param` / `cmd` などの記述補助ヘルパー

`catalog.json` は廃止されており、`src/{skills,mobs,bosses}/**/*.ts` に配置したファイルは自動的に検出・型検査・バンドルされます。

## 開発環境での高速リロード

開発環境（Dev2）では、ゲーム内で `/content reload [all|skill|master|pack]` を実行することで、以下を並列に実行して再起動なしで即時反映できます（CLI からは `60_tool/dev-content-reload.bat`）。

1. TypeScript 増分ビルド → `dist/current.json` を `DynamicContentRuntime` へ原子的に再読込
2. スキル／モブ／ボス／バフ関連 YAML マスターの差分シード & サーバー内キャッシュ更新
3. Java 版差分オーバーレイリソースパック生成（`action-ring-icons.json`・3D モデル・スプライト等）＆オンライン Java プレイヤー全員への強制配信

## 生成物

`dist/current.json` と `dist/bundles/<SHA-256>.js` を生成します。ビルド時はバンドル書き込み後に一時ファイルのリネームで `dist/current.json` を原子的に更新します。同時公開はロック（`dist/.build-lock`）で排他されます。
