# エリヴァ超大陸のスポナー配置プレビュー

`continent.py` はコピーしたワールドの全域16m地表スキャンと既存Filebaseを読み、配置候補をJSONへ出力する。既存の設置一覧を読まず、実サーバーの配置、共有マスタ、Filebaseを変更しない。出力は `previewOnly: true` であり、公開用の完成マスタではない。

## 西側道路沿い Lv.15～45 モード

`--policy 60_tool/dev/spawner-planner/policies/eriva-westroad.json` を指定すると、半径64mだけの道路進行プレビューになる。指定しなければ従来の全大陸ポリシーを使う。開始地点と推奨プレイヤーレベルの下限は引き続きワールドマスタから読み、道路モードは推奨プレイヤーレベルの下限が15でなければ拒否する。`fieldSpawnerIds` は草原・森林それぞれ Lv.15,18,21,24,27,30,33,36,39,42,45 の `eriva_westroad_*_spawner` を厳密に参照する。全IDの実在と対応するEnemyレベルを検証し、未登録Enemyからのdraftは作らない。

開始地点から検出したdirt_path道路の4近傍距離を初期値にし、`road.terrainExtension` があれば道路の先の地表をDijkstra法で探索する。新しい区画は水面0列、安全列64以上、内部高低差8以下、隣接候補高度差2以下が必要。4近傍1辺を16mとして物理距離を積算する。道路区画自体は従来の条件を保つ。細い森林内の空間を経路に使えても、配置候補は安全列128以上・内部高低差4以下を維持する。

目的区画は `targetCells` に北側の原点 `(-1056,-544)` と火山北西側の原点 `(64,1168)` を指定する。北側は既存道路の原点 `(-1152,1216)`、距離704mから地形を2,720mたどる累計3,424mの経路を保つ。火山方向は累計1,584mで到達する別の枝として追加し、短い枝のレベルをLv.45へ引き上げない。さらに火山南東の `(416,1536)`（累計2,048m）と南岸の `(304,1728)`（累計1,904m）へ枝を伸ばす。探索矩形はX[-2000,800)、Z[-960,2112)、距離上限3,808m。北東の将来Lv.100超の領域へは延ばさない。

`targetCells` は非空・重複なしの16m整列座標の配列。従来の単一 `targetCell` も使えるが、両方の同時指定は拒否する。元の道路を起点とする1回の探索から各経路を復元し、共有する辺を重複させず、分岐間に架空の辺を作らない。全目的区画への到達と、少なくとも最遠の目的区画がLv.45の距離に達することを要求する。目的地へ回り道を強制する処理はない。

火山南側のX[64,272)、Z[1440,1664)だけ、`localSlopeOverrides` で経路探索用の区画内高低差上限を8から11へ広げる。対象は到着側の区画原点で判定し、探索矩形内の16m整列領域と、既定値より大きく16以下の整数だけを受け付ける。複数領域が重なる場合は最大値を使う。水面0、安全列64以上、隣接候補高度差2以下と、スポナー中心の高低差4以下・安全列128以上は維持する。既存の北側・火山北西経路はセル列と距離を維持する。経路は地表集計上の推定であり、この局所緩和で実際の通行可能性を保証するものではない。

配置範囲は道路・推定経路の中心から384m、候補中心は320m以内かつ `384m - 出現半径` 以内。範囲外の解析済み非水域は `reserved_future`。範囲内でも地表接続を得られない区画は `terrain_barrier` として未配置にし、水域・未生成・計測失敗・足場不足・急斜面は個別の理由を保持する。出現円が後続地域、未知区画、開始地点48m保護範囲に触れる候補は拒否する。全モード共通で、溶岩・マグマブロックを検出した16m区画に出現円が触れる候補も除く。区画内の危険ブロックの正確な位置がないため、区画全体を保守的に除外する。

レベルは地表探索の最短距離300mごとに3ずつ上げ、Lv.15は0～300m未満、Lv.18は300～600m未満、Lv.45は3,000m以降。周辺区画も地形をたどる距離を使い、最近傍の経路が切り替わるだけで段階が飛ぶことを避ける。水域や斜面で直接つながらない隣接区画には差が残り得る。地域名は全段階・環境で「エリヴァ南西街道」、地域IDは距離帯・環境別の被覆計算用に保持する。`terrainExtension` がない道路モードは従来の最近傍道路投影を維持する。

`manifest.progressionPolicy.mode` は互換性のため `road`。`road.nodes` は中心座標・距離・`kind: road|terrain`、`road.edges` は道路と選択した延長経路の辺を持つ。`road.maxDistanceMeters` は描画経路の最大距離、`terrainExtension.maxDistanceMeters` は周辺探索も含む上限。延長モードの `roadDistanceMeters` は地表経路距離、`distanceToRoadMeters` は道路・推定経路への平面距離。接続の根拠がない区画の前者はnull。schema 2とrevision一致を維持する。

水色点線は16m集計から推定した経路。`groundCounts` は道の柱位置を持たず、候補高度差は区画境界の段差ではない。実際の通行、障害物、橋、段差、Mob経路探索は未検証で、出現円の異環境へのスポーンも現地確認が必要。

## 実行

```powershell
python 60_tool/dev/spawner-planner/continent.py `
  --terrain C:/server/AstralRecord-CodexDev/analysis/continent-terrain.json `
  --filebase C:/AstralRecord-Workspace/40_filebase `
  --output C:/server/AstralRecord-CodexDev/analysis/continent-plan
```

Python 3.11以上とPyYAMLが必要。地形JSONはscanner schema 2で、全長方形区画を `ok` / `absent` / `failed` として列挙する。`failed` は割当済みでも未生成・読込失敗・計測失敗だった区画、`absent` はMCAに未割当の区画であり、どちらも配置しない。解析矩形の外側にも配置しない。中断時の `.part` ではなく完成したJSONを使う。

### 1ブロック単位の地形画像

コピーしたワールドを停止した状態で、MCAファイルを読み取り専用で走査して地表画像を作る。サーバーを起動せず、ワールドを生成・保存しない。`continent-terrain.json` の解析範囲内で `ok` のチャンクだけを描画し、`absent` / `failed` および読込失敗チャンクは透明にする。各ピクセルは実際の地表ブロック1個に対応し、ブロック種別の色と高度差の陰影を示す。16m区画の計画判定は画像の色に転用しない。ブロック色は概略表示であり、Minecraftのテクスチャやバイオーム色を再現しない。

```powershell
python -m pip install -r 60_tool/dev/spawner-planner/requirements-detail.txt
python 60_tool/dev/spawner-planner/terrain_detail.py `
  --world C:/server/AstralRecord-CodexDev/eriva_supercontinent `
  --terrain C:/server/AstralRecord-CodexDev/analysis/continent-terrain.json `
  --output C:/server/AstralRecord-CodexDev/analysis/terrain-detail
```

`terrain-detail.png` はRGBA画像、`terrain-detail.json` は `{schemaVersion:1, terrainFingerprint, minX, minZ, width, height, blocksPerPixel:1, image:"terrain-detail.png", imageSha256}`。`terrainFingerprint` は入力JSONの生バイトに対するSHA-256、`imageSha256` は確定したPNGの生バイトに対するSHA-256で、読取側は地形JSONと画像の両方を照合できる。画像を先に置換し、メタデータを最後に置換する。幅・高さは最大8192ブロックまで。画像上の `(pixelX,pixelZ)` はワールド座標 `(minX+pixelX,minZ+pixelZ)` に対応する。

出力ファイルは `manifest.json`、`cells.json`、`regions.json`、`proposals-32.json`、`proposals-48.json`、`proposals-64.json`。いずれもschema 2で、同じ `exportRevision` と `terrainFingerprint` を持つ。`manifest.json` を最後に置換する。読取側は各ファイルのrevisionとmanifestの一致を確認する。`exportRevision` は地形、ポリシー、参照するワールド/Enemy/Spawnerマスタ、計算器版から決まる。

## 進行・地域の決め方

ワールドマスタの推奨プレイヤーレベルの下限は Lv.15。`policies/eriva-continent.json` に開始地点からの平面距離に対するLv.15～42の**提案上の目標帯**を定義する。地形経路の距離や実際にそこへ到達できる順序を示すものではない。地域名は方角、距離帯、生息環境をつないだ仮称であり、既存の正式地名ではない。海、山、橋、孤立した島は現地で別途確認する。

野外適合が確認できるエリヴァの既存スポナーを草原・森林へ使う。さらに `field_*` の既存Enemyについて、モチーフと既存の定義レベルが合う草原・森林・雪原・乾燥地の敵を明示的に選び、未登録スポナー案として示す。Enemyの架空レベルや能力値は作らない。他ワールド固有、ダンジョン専用、BossおよびBoss召喚物は自動選定しない。未登録案の `draftDefinition` はモブID、実レベル、地域、半径のみを提示し、出現間隔と上限などは別途設計が必要。既存マスタ案と未登録案は `definitionStatus` で区別する。

対象環境にある定義レベルを、目標帯と同値、次いで2レベル以内の低い値、最後に2レベル以内の高い値から選ぶ。選べない区画は `unsupported_level`。このため森林にLv.15/17/18の近郊案とLv.24以降の遠域案があり、間の空白は可視化される。雪原はLv.32、乾燥地はLv.38が最初の既存Enemyレベルなので、それより早い帯をLv.15などで埋めない。個々の候補には目標帯 `targetLevel` と実際のEnemyレベル `level` の双方を記録する。

## 地形・被覆の判断

- 16m区画の256列中、安全な地表が128列以上、高低差4以下の区画を候補にする。水が半数以上の区画、自然地面でない区画、未生成・読込失敗区画は除く。森林/雪原/乾燥地の分類はバイオーム、地面、樹木数などの推定であり、建造物の完全判定ではない。
- 開始地点の48m以内を保護する。スポーン円全体が保護円と既知スキャン矩形から外れる中心だけを許す。円が未生成・失敗区画と交差する中心も許さない。
- 地表の非水域区画を4近傍でグループ化し、`landComponentId` を付ける。水域や未解析区画を隔てた離れ地形は別グループとなるが、この接続は16m単位の粗い地表推定であり、橋・段差・断崖を歩ける証明ではない。
- 区画全体をカバーしたとするには四隅が出現円内で、足場の高度が `中心Y-3` ～ `中心Y+半径` に入り、同じ提案地域と `landComponentId` に属することを求める。これは実際の全Mob出現点を証明しない。
- 各半径で未カバー区画を最も多く覆う候補から貪欲に採用する。同点は区画の行優先順で決定する。数学的な最小配置数は保証しない。半径を大きくした案でも既存スポナーIDを使う場合はマスタ半径変更が別途必要となり、同IDの全設置へ影響し得る。

全セルには `reasonCode` と日本語の `reason` を付ける。半径別ファイルの `reasonCodes` は `cells.json` のセル順に対応し、`coveredBy` は提案IDへ対応する。`coveredCells / targetCells` は安全で対応マスタが選べる地表だけのカバー率で、ワールド全体の網羅率ではない。区画ごとの現地到達性、洞窟・屋内、水中、Mobの経路探索、異環境への実スポーン、負荷、戦闘バランスは未検証。

同時存在数の上限は、既存マスタだけなら `maxAliveUpperBound` に各設定値の単純合計を示す。未登録案を1件でも含む場合は未設計の上限を0として数えず、`maxAliveUpperBound: null` とする。`knownMaxAliveTotal` と `unknownLimitProposalCount` に内訳を記録する。いずれも実機負荷の測定値ではない。
