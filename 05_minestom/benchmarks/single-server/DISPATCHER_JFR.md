# Dispatcher 1 / 2 / 4 の連続 JFR 計測

## 条件

- Minestom **2026.12.07a-26.3**（Java protocol 777）。Temurin **25.0.5.1+2**、Linux x86_64、JVM認識9 CPU（CPU affinity 0–8）。隔離用コードの基準 `43584c062ee8df1a8f6973bc4995a60db9bd69d2`、対応JAR SHA-256 `cf440c1f611f21fdf384f10e8b475a32fde02d52b8797e25538886035e1741f4`。
- すべて新規JVMで、1→2→4→2→4→1→4→1→2の順に直列実行。設定なしの既定値を1とし、2/4だけ `-Dminestom.dispatcher-threads` を渡す。JVM条件はJFR profile、`-Xms384m -Xmx1024m -XX:-UsePerfData` で固定。
- `ChallengeLoad.java` の20ヘッドレスJava TCP接続、生成ダンジョン2＋生成ボス会場2の**実 ChallengeRuns**、試験用のCombatMob 14体。4件がRUNNING、同一インスタンスの共有がないこと、接続継続、処理終了後のCLOSEDを確認。既存テストのスキル直接呼び出し・移動要求は維持。ウォームアップ5秒後に各10秒測定。TCPクライアントはサーバーと同じ JVM にあり、圧縮は無効。
- MSPTは既存 `ServerTickMonitorEvent` の p95・p99・最大（nearest rank）。CPUはOS MXBeanのプロセスCPU時間差÷経過実時間で、CPU何コア分かを表す（クライアントとJFR込み）。`GCms` はGC MXBeanの差分、停止時間は測定区間と重なる **JFR `jdk.GCPhasePause`** の合計・最大を別集計する。下位 `GCPhasePauseLevel*` は二重計上しない。JFRの区間は既存測定範囲の前後に加えた `astralrecord.DispatcherMeasurement` の開始・終了を使う。CPUサンプル件数はCPU時間ではない。

## 再現

新規の出力先を指定してください。既存サーバー・DBには接続しません。録画と生成物は `/tmp` 等の隔離先、待受はループバックの動的ポートです。計測中は同じホストで他の負荷試験を行わないでください。

```sh
export JAVA_HOME=/path/to/temurin-25
bash run-dispatcher-jfr.sh /path/to/built/server.jar /tmp/dispatcher-jfr-new
python3 summarize-dispatcher-jfr.py /tmp/dispatcher-jfr-new > /tmp/dispatcher-jfr-new.csv
```

スクリプトは開始時にJARを出力先にコピーして実行物を固定します。記録には試行順、JVM/Minestom、入力ハッシュ、試行の標準出力、JFR、実際のスレッド名が残ります。

## MinestomネイティブJFRの注意点

JDKイベントと独自区間イベントは取得できましたが、このshaded JARではネイティブの `minestom.ServerTickTime`・`minestom.ChunkGeneration`・`minestom.ChunkLoading` が記録されません。ピン留めMinestomの `EventsJFR.jfrAvailable()` は `org.graalvm.nativeimage.VMRuntime` が見つかるとネイティブイメージとみなして false を返し、AstralRecordのGraalJS同梱JARはこのクラスを含みます。したがってCSVのネイティブイベント列は**未取得の空欄**であり、「チャンク処理がゼロ」ではありません。この計測のためにJARクラス・JFR判定・本番設定は変更していません。

その後の配布JARでは、`pom.xml` の shade 設定で `org/graalvm/nativeimage/VMRuntime.class` を除外し、ネイティブイベントを記録できるようにしました（GraalJS はネイティブイメージ専用の経路でしかこのクラスを参照しません）。依存の更新でこのクラスが戻ると、起動時に警告を出します。上の結果は除外前のJARによるものです。

## 結果

[全9回の集計CSV](dispatcher-jfr.csv) · [実行条件と各回の生計測行](dispatcher-jfr-evidence.txt)

| Dispatcher | MSPT p95範囲 | MSPT p99範囲 | 最大MSPT範囲 | プロセスCPU（コア相当） | JFR区間内のGC停止 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 既定1 | 1.078–7.454 ms | 2.357–26.145 ms | 7.323–49.588 ms | 0.218–0.274 | 14.505–16.704 ms（JFR 2回分） |
| 2 | 2.848–12.668 ms | 6.430–33.491 ms | 16.968–63.376 ms | 0.236–0.390 | 12.746–17.246 ms（JFR 3回分） |
| 4 | 2.424–2.634 ms | 7.278–19.304 ms | 14.662–45.145 ms | 0.206–0.257 | 12.386–22.565 ms（JFR 3回分） |

- 9回すべて20接続、挑戦4件、Mob 14体の実AI、直接スキル200回。TPSは 19.97–19.99。各GC記録区間には最外層のJFR停止が1件ずつあった。
- JFRの `jdk.ThreadStart` で正常終了した8回すべてに `Ms-TickScheduler` と、既定時は `Ms-Tick-0`、2/4指定時は指定数の `Ms-Tick-N` を確認。両種のスレッド名に対応するJFR実行サンプル数もCSVへ記録した。
- 6回目（既定1）は10.013秒の計測とChallengeRuns終了処理を通過したが、Minestom本体の `Shutting down all thread pools` 後に停止完了が出ず、計測終了から約50秒後にこの隔離環境だけ中断した。JFR保存とスレッドダンプは取得できなかった。MSPTは計測済みとして残し、停止成功・GC停止とは別扱い。以後の3回は同じJAR・計測条件で65秒の実行制限を付け、すべて正常終了。再現スクリプトは各試行の上限到達時にQUITを送り、診断ログを試みてから強制終了する。
- この固定の小規模負荷では4指定の p95 のばらつきが小さかったが、既定1の最良値よりは速くなく、最大値・GCとも設定間で重なる。10秒で ~200 tick の3反復という限界もある。**既定値は変更しない**。実運用人数も、この検証からは決められない。
- 必要な次の比較：クライアントを別JVMに分離、固定ワールド・実マスタ・同じ圧縮設定で長時間反復し、Java／統合版、実際のスキル入力、固有ボス行動、REST保存を追加。起動、ワールド読み込み、停止は通常tickと別区間にする。ネイティブMinestom JFRの取得可否と停止待ちの原因は別件で確認する。
