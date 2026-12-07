# スキルの同梱初期版

この成果物の正本は src/skills/hunter-build-up.ts、src/skills/hunter-spell-step.ts、src/skills/mage-arcane-flow.ts、src/skills/mage-fireball.ts、src/skills/mage-frost-ball.ts、src/skills/mage-heal-aura.ts、src/skills/paladin-defense-conversion.ts、src/skills/paladin-guard-convert.ts、src/skills/paladin-holy-smash.ts、src/skills/swordsman-shield-activate.ts、src/skills/wizard-arcane-lance.ts、src/skills/wizard-arcane-overload.ts、src/skills/wizard-mana-siphon.ts、src/skills/wizard-prismatic-dart.ts、src/skills/wizard-self-heal.ts と、そこから読み込む既存Script APIです。サーバー同梱用の current.json と bundles/*.js は生成物なので、直接編集しません。初期版の生成には TypeScript 5.9.3 と esbuild 0.28.2（既存 npm lockfile）を使用します。ゲームサーバーの通常運転に Node.js は不要です。

## 検証

05_minestom/scripts で npm ci --ignore-scripts を実行後、node --test tests/bundled-skill-seed.test.mjs を実行します。専用の一時ディレクトリで、ビルドアップ・クラッシュアロー・スペルステップ・アーケインフロー・ファイアボール・フロストボール・ヒールオーラ・防御変換・ガードコンバート・ホーリースマッシュ・盾起動・アーケインランス・アーケインオーバーロード・マナヴェール・マナサイフォン・プリズマティックダート・セルフヒールの17件をビルドし、同梱先のマニフェストとJSの原文、およびレビュー済みSHA-256を照合します。稼働環境、REST API、外部スクリプトの承認設定は変更しません。

- current.json: 685c133902d671d7f9f7e15c3573a1c03013421d4a1620522580ff0d7c0a1bd4
- クラッシュアローモジュール: f23a364a3aaeb992947a0482e1073befce34d36a875187d4576fd3a58b6eea19
- ビルドアップモジュール: 9467fc4de22e7f6d6de892a6beadd02723333becaced9e1af494d336716dff04
- スペルステップモジュール: 27ce76b55ebfa603579d51a002f25dd95dbad12037a5f6e850c2bf82aaafdb94
- アーケインフローモジュール: d6fdcf24f93140b75c2545d3b9cf3539d5446ae801ede3fa005adb60d4c317c3
- ファイアボールモジュール: 46a819544668d60752926cbfdeb286236b8d9ff0edd452ca8a8c3b50916ad25b
- フロストボールモジュール: 85f67b33ef986f60dd3d9ddd0f6c40c181d424cd47872fcd25d99f9bfc4318da
- ヒールオーラモジュール: 42900f2d2200c00a007e755776808673961eff6437d0e2f6cdc69c618e044a06
- 防御変換モジュール: 52f7db823ea3010c575684ff38b577c4fb955425fc16b7dae667645c03d45138
- ガードコンバートモジュール: 60ac9e24fcf76d3f0b273d18135f972c9d5b80d21d79e91a65eb000e7dfc639e
- ホーリースマッシュモジュール: e19bbb3bddb554fd1dc11429c90b7e119400911473cf24c12ed392d29e6daa28
- 盾起動モジュール: 4bdf91c5474a5f767f573be1e8c613a95b86e38c8e22fd66bd8723aab1da53b0
- アーケインランスモジュール: 65427a0690cb6fa71488b7e57d399ba5bae402026950fce7afc49dc7db28ddf9
- アーケインオーバーロードモジュール: 60d5a2895d1a718fd5843ac479d2fdd2952feebee7c1a8dee02a2c071bd59366
- マナヴェールモジュール: f557aed688c0fe5dd6fd5be86bd3a1fa71d4f9fb4bfff1d40b963c60674587dc
- マナサイフォンモジュール: 5fc8faf0ef21ca7c7d89ea10ed3d1d3d7f6077404f770ed5d38c7edfb5eec831
- プリズマティックダートモジュール: 89d335b53e96e0af77a1091e1ce707b953819d966f596c3e840867985aef68bb
- セルフヒールモジュール: 8eb8a45138302b9ca5fcf52e766a9ca8aeb7406e9ecf3fb8fc1c464196346cdc

初期版を更新するときは、同じ入力範囲で生成し直し、ソース差分・出力・両方のSHA-256をレビューしてから、初期版の承認値と一緒に差し替えます。Gitの行末変換で原文ハッシュが変わらないように、同梱先の .gitattributes で対象2種類を指定しています。これは外部候補を自動承認する仕組みではありません。

## 外部版を使うサーバーの移行

通常のゲーム用JARでは17件すべてが必須です。外部成果物を利用する環境は、クラッシュアローを含む17件の成果物と対応する承認済みSHA-256を新JARより前に用意してください。RESTマスターでは `hunter_spell_step` と `paladin_guard_convert` がバインド必須です。旧16件だけの成果物は欠落として扱います。稼働中は採用せず現在の有効な世代を保ち、起動時は承認済み current と last-known-good のどちらにも17件揃っていなければ停止します。同梱版への暗黙の切り替えや、旧Java実装へのフォールバックはありません。

## 確認事項

- 既存の開発依存のみ。新規ライブラリ・環境の変更、実環境への配布・再起動はこの差分の対象外です。
- 稼働JARへの取り込み・実機挙動は起動側の検収と分けます。
