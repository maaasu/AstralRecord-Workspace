# 防御変換＋セルフヒール 成果物候補

この2件は tests/fixtures/dual-skill-seed だけにある候補です。通常JARに同梱済みの防御変換初期版・本番カタログ・ゲームの呼び出し先は変更していません。テスト用生成物は直接編集せず、既存の TypeScript / esbuild ビルドから再生成します。

| 成果物 | SHA-256 |
|---|---|
| current.json | bd595cb8c533fb89b263585872fed4c96d491efe03c909f26ad0f7ed69e738da |
| paladin_defense_conversion | 52f7db823ea3010c575684ff38b577c4fb955425fc16b7dae667645c03d45138 |
| wizard_self_heal | 8eb8a45138302b9ca5fcf52e766a9ca8aeb7406e9ecf3fb8fc1c464196346cdc |

05_minestom/scripts で npm ci --ignore-scripts 後、node --test tests/dual-skill-seed-candidate.test.mjs を実行します。2件を固定順で指定した一時カタログだけをビルドし、マニフェストと両バンドルを原文で比較します。Windowsの改行変換に備え、候補JSONとJSを変換しない設定を同ディレクトリに置きます。

## 確認事項

- 既存の型検査・バンドルだけを使用し、新規ライブラリ、環境、設定、配布の変更はありません。
- 準備済み候補のSHA-256は配布承認ではありません。既定シード切替は、2件を同じマスタ世代で実際に準備できるか、パッケージ起動と発動を検証してから別途行います。
