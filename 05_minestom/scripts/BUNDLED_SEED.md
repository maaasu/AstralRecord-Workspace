# スキルの同梱初期版

この成果物の正本は src/skills/mage-arcane-flow.ts、src/skills/paladin-defense-conversion.ts、src/skills/swordsman-shield-activate.ts、src/skills/wizard-self-heal.ts と、そこから読み込む既存Script APIです。サーバー同梱用の current.json と bundles/*.js は生成物なので、直接編集しません。初期版の生成には TypeScript 5.9.3 と esbuild 0.28.2（既存 npm lockfile）を使用します。ゲームサーバーの通常運転に Node.js は不要です。

## 検証

05_minestom/scripts で npm ci --ignore-scripts を実行後、node --test tests/bundled-skill-seed.test.mjs を実行します。専用の一時ディレクトリで、アーケインフロー・防御変換・盾起動・セルフヒールの4件をビルドし、同梱先のマニフェストとJSの原文、およびレビュー済みSHA-256を照合します。稼働環境、REST API、外部スクリプトの承認設定は変更しません。

- current.json: a0bae85e4db8bfc61d164c8c71d34d9ee84442e316476f297d3b4a1a23ab628f
- アーケインフローモジュール: d6fdcf24f93140b75c2545d3b9cf3539d5446ae801ede3fa005adb60d4c317c3
- 防御変換モジュール: 52f7db823ea3010c575684ff38b577c4fb955425fc16b7dae667645c03d45138
- 盾起動モジュール: 4bdf91c5474a5f767f573be1e8c613a95b86e38c8e22fd66bd8723aab1da53b0
- セルフヒールモジュール: 8eb8a45138302b9ca5fcf52e766a9ca8aeb7406e9ecf3fb8fc1c464196346cdc

初期版を更新するときは、同じ入力範囲で生成し直し、ソース差分・出力・両方のSHA-256をレビューしてから、初期版の承認値と一緒に差し替えます。Gitの行末変換で原文ハッシュが変わらないように、同梱先の .gitattributes で対象2種類を指定しています。これは外部候補を自動承認する仕組みではありません。

## 確認事項

- 既存の開発依存のみ。新規ライブラリ・環境の変更、ゲームの起動設計、通常配布への接続はこの差分の対象外です。
- 稼働JARへの取り込み・実機挙動は起動側の検収と分けます。
