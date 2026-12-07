# 別JVMの戦闘スモーク

`SplitCombatLoad.java` はループバックに限定した隔離試験。別JVMのJavaプロトコル操作で、試験用のパンチ入力から `SkillCasting` と承認済みヒールオーラを実行し、実 `CombatMob` の攻撃、スキル完了、MP消費、停止を確認する。プレイヤー状態とマスタは試験用。製品の `SkillActions` やアクションリング、Velocity/Geyser、保存API、実ボスは通らない。

## 実行

Java 25、通常の配布JAR（環境変数 `JAR` に絶対パス）、bashを使用。現在のディレクトリをこのフォルダーとする。一時ディレクトリは試験専用。本番環境・プレイヤーデータは使わない。

```bash
run=$(mktemp -d /tmp/ar-combat-repro.XXXXXX)
mkdir "$run/classes" "$run/control" "$run/graal"
"$JAVA_HOME/bin/javac" --release 25 -cp "$JAR" -d "$run/classes" ChallengeLoad.java SplitCombatLoad.java
flags=(-XX:-UsePerfData -Xms256m -Xmx512m "-Dpolyglot.engine.userResourceCache=$run/graal" -cp "$JAR:$run/classes" SplitCombatLoad)
cd "$run"
timeout -s QUIT -k 8s 65s "$JAVA_HOME/bin/java" "${flags[@]}" server "$run/control" 2 2 2 6 >server.log 2>&1 &
server=$!
timeout -s QUIT -k 8s 65s "$JAVA_HOME/bin/java" "${flags[@]}" client "$run/control" 2 2 2 6 >client.log 2>&1 &
client=$!
rc=0; wait "$server" || rc=$?; wait "$client" || rc=$?; test "$rc" -eq 0
```

引数はプレイヤー数・モブ数・準備秒・測定秒。サーバーのCPU・tickはサーバーJVM単体、クライアントの受信量は接続・準備を含むセッション全体。世代 `407a7929…` のJARで別PIDの2接続・モブ2体、6秒の疎通を確認。18入力、6発動と6回のMP消費、12回のモブ攻撃、双方正常停止。短時間かつビルドと並行した試験であり、性能評価・収容人数の根拠にしない。

## 本測定

専用ホストで別々のCPU割当、同じJAR・マスタ・世界・入力頻度を固定し、準備30–60秒、定常60–120秒を各3回以上比較する。20接続から始め、密集・分散、実挑戦、スキルあり・なしを別条件にする。MSPT p50/p95/p99/最大・50ms超、JFR GC停止、サーバーCPU、クライアント脱落を別集計。JFRの試験マーカーは `astralrecord.SplitCombatMeasurement`。旧ケースとは母集団と条件が異なる。実クライアント、統合版、保存、障害復旧の検収が済むまで接続上限は確定しない。

## 20接続・500体の密集追試

追加プロファイルは、1つの共有フィールドだけで、20ヘッドレスTCP接続と実AIの `CombatMob` 500体を動かします。25×20の固有座標・幅約21mの密集配置で、全員を1つのInstanceに配置します。本番マスターや実プレイヤーは使いません。試験プレイヤーのみ初期・上限HPを1024とし、実Mobの致死ダメージ直前だけ上限まで補給します。命中やダメージ量は変更しません。準備と測定の補給回数・回復HP・回/分を別々に出力します。パック、Geyser/Velocity、通常挑戦、実戦の製品操作は対象外です。小規模スモークの6引数と模擬マスターは変更しません。

```bash
export JAVA_HOME=/path/to/temurin-25
# CPU番号は例。専用ホストで使用できる、できれば物理コアも異なるCPUを指定。
bash run-split-dense-500.sh /path/to/built/server.jar /tmp/ar-dense-500-run01 0-3 4-5
# コンパイルと座標の検査だけ（サーバーとクライアントは起動しない）。
bash run-split-dense-500.sh /path/to/built/server.jar /tmp/ar-dense-500-check 0-3 4-5 --check
```

Linux・Bash 5.1以降・GNU taskset/timeout・Python 3を使用します。別JVMをCPU affinityで分け、許されたCPU範囲と互いの重複がないことを確認します。サーバー384–1024 MiB、クライアント256–512 MiBで、両JVMが起動時に実affinity・JavaのCPU数・heap上限を検証します。サーバーのDispatcher設定と実行スレッドは元の試験と同じです。共有された物理コアやホスト上の他プロセスのCPUを排除する機能はないので、事前に専用ホスト側で確保してください。

準備60秒・定常120秒。測定前後に20人が同じInstanceにいて全体で500体が生存し、**各接続のサーバー側trackingが500体**であることを相互に確認します。これは実クライアントの描画上限ではありません。条件未達、接続断、スキル未完遂、被弾なしは無効とし、縮退したまま結果を比較しないでください。計測済みJARのハッシュ、JFR（サーバーのみ）、CPU割当・スキル実行数・MSPT・GCを各出力先に残します。別の出力先で3回以上反復し、本番の上限には直接使いません。

正常・失敗時ともクライアント切断・入力停止を優先し、0人・0接続・0試験状態を確認します。その後、各Mobを担当tickスレッドで退場させ、全完了と残存Entityゼロを確認して後続tickでInstanceを解除します。期限内に退場できなければ解除を強行せず停止し、最初の例外を保持します。測定中に死亡した試行、Minestom内部例外（停止処理中を含む）が出た試行は有効な結果としません。


### 隔離環境の測定例

2026-12-08 JST、Minestom 2026.12.07b-26.3、Temurin 25.0.5.1。配布JARのSHA-256:
`f57b53f28934a9c3e2a14c783f23f6816231fddf7624e7a79ea53a7434da3365`。
サーバーCPU 0–3、操作側CPU 4–5。1 Instance・20接続・実AI500体、全接続の追跡500体。
準備60秒・定常120秒でTPS 20.00、MSPT p95 2.282 / p99 10.174 / 最大44.489 ms、50ms超 0 / 2,400 tick。
計測中に試験用HPを66回補給（死亡0）、スキル1,120回・モブの実攻撃60,000回、双方正常終了。

同条件で確認できた測定例は1回。版・成果物・終了手順の異なる試行と比較して速度改善を算出しません。
通常攻略、実地形／実パック、統合版、保存を含めた本番収容上限の検証ではありません。

### 80接続の初回比較

同じ配布JARで行った40・60・80接続の集中比較と、80接続の二分割は [集中・分散の測定記録](SPLIT_CAPACITY_80.md) を参照。派生プロファイルを用いた隔離試験であり、実クライアント込みの上限ではありません。
