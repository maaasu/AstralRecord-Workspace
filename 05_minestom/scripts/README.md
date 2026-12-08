# AstralRecord コンテンツ開発ツール（試作）

このフォルダーは、TypeScript を検証し、ゲームサーバーに渡す JavaScript とマニフェストを作ります。既定カタログは空です。ここにゲーム実装、Java の呼び出し経路、配布操作はありません。

## 開発時

`05_minestom/scripts` で実行します。

```sh
npm ci --ignore-scripts
npm run typecheck
npm test
npm run build
npm run watch
```

- `src/skills/`、`src/bosses/`、`src/mobs/` に定義を置き、`catalog.json` にたとえば `{"kind":"skill","id":"example","source":"src/skills/example.ts"}` を登録します。
- `@astralrecord/api` から種別に合う `defineSkill`、`defineBoss` または `defineMob` を名前付きで読み込み、`export default defineSkill({ id: "example", ... })` の形で、登録と同じ ID を明記します。継続的に使う共通処理は `src/shared/` へ置きます。
- 実行コードの読み込みは上記 API 名と `.ts` を明記したローカルの静的 import に限定します。ハンドラは同期処理です。実際に利用できる操作や実行制限は Java 側の Script API が決定します。
- watch は 100 ms 間隔で開発用ソースの内容を確認し、250 ms のデバウンス後にバックグラウンドの Node プロセスで検証します。変更された依存ファイルを参照するエントリだけ再バンドルします。型検査は同じ入力スナップショット上で行い、キャッシュを再利用します。入力が失敗した場合、直前の正常なマニフェストを維持します。

## 生成物

`dist/current.json` は JSON データのみです。例：

```json
{"schemaVersion":1,"apiVersion":1,"entries":[{"kind":"skill","id":"example","file":"bundles/<SHA-256>.js","sha256":"<SHA-256>"}]}
```

ハッシュは小文字16進数64文字。各ファイルは同期式の評価結果として既定の定義を返します。輸送・取り込み時はマニフェストの版、パス、ハッシュ、評価結果の ID/形状をサーバー側でも検証してください。バンドルを用意してから、同一ディレクトリの一時ファイルを rename してマニフェストを更新します。内容が変わらなければ再公開しません。旧バンドルの削除は行いません。運用で削除するには、保持対象となる公開版・実行中の版を確認する必要があります。

同じ `dist` への同時公開は拒否します。プロセス強制終了で `dist/.build-lock` が残る場合、別の公開プロセスがないことを確認してから取り除いてください。稼働環境への配布、マスタ照合、VM の制限や例外復旧はこの CLI では行いません。

## 確認事項

- 開発・CI に Node.js 22 以上、TypeScript 5.9.3（Apache-2.0）、esbuild 0.28.2（MIT）を使用。後者のプラットフォーム別実行物を含め npm ロックファイルで固定。型検査と依存情報付きのバンドル生成が目的です。Java サーバー、Maven/GraalVM、既存配布手順、REST API に変更はありません。
- Node.js 24.22.3 / npm 11.19.1の Linux 環境で CLI を検証しました。Windows の watch と成果物差し替え、Java/GraalJS による成果物の取り込み、実機の描画と入力は未検収です。
- 作業の計測対象は編集差分の再ビルド範囲です。共有依存だけを変更した試験で、対象1件を再構築し無関係な1件を再利用することを確認。実ゲームのMSPT、GC、メモリ比較は未実施です。
