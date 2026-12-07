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
