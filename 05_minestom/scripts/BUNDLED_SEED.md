# 防御変換の同梱初期版

この成果物の正本は src/skills/paladin-defense-conversion.ts と、そこから読み込む既存Script APIです。サーバー同梱用の current.json と bundles/*.js は生成物なので、直接編集しません。初期版の生成には TypeScript 5.9.3 と esbuild 0.28.2（既存 npm lockfile）を使用します。ゲームサーバーの通常運転に Node.js は不要です。

## 検証

05_minestom/scripts で npm ci --ignore-scripts を実行後、node --test tests/bundled-defense-seed.test.mjs を実行します。専用の一時ディレクトリで、パラディンの防御変換1件だけをビルドし、同梱先のマニフェストとJSの原文、およびレビュー済みSHA-256を照合します。本番カタログ、稼働環境、REST API、外部スクリプトの承認設定は変更しません。

- current.json: 7eda53ee736d10811d00a14680a363c9930bb1ac5052a6b31f7f612dc78aa521
- 防御変換モジュール: 52f7db823ea3010c575684ff38b577c4fb955425fc16b7dae667645c03d45138

初期版を更新するときは、同じ入力範囲で生成し直し、ソース差分・出力・両方のSHA-256をレビューしてから、初期版の承認値と一緒に差し替えます。Gitの行末変換で原文ハッシュが変わらないように、同梱先の .gitattributes で対象2種類を指定しています。これは外部候補を自動承認する仕組みではありません。

## 確認事項

- 既存の開発依存のみ。新規ライブラリ・環境の変更、ゲームの起動設計、通常配布への接続はこの差分の対象外です。
- 稼働JARへの取り込み・実機挙動は起動側の検収と分けます。
