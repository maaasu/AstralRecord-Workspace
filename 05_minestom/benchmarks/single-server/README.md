# Minestom単一プロセスの隔離負荷スモーク

構成検討用です。既存サーバーやDBに接続せず、Minestomの待受をループバックの動的ポートに限定します。オフライン認証は検証用であり、本番では使いません。実測値は短時間の計測で、実プレイヤーの収容人数や本番の切替判断には使えません。

## ケース

- `MobOnlyBaseline.java`：プレイヤー0、無AIのMinestom Zombieを500・1,000・2,000・3,000体、1または10のメモリ上インスタンスに配置。2.2秒準備、4.5秒測定。8件合格。
- `TcpMobMatrix.java`：ログイン・構成・PLAYを実際にTCPで通過するヘッドレスJava接続が20・40・80・100・200。無AIのMinestom Zombieが500・1,000・2,000・3,000体。1または10インスタンス、移動要求1接続あたり約4回/秒、可視エンティティ、測定中の接続数、ネットワークフレーム数を検査。圧縮を無効化。3秒準備、5秒測定。40ケース完了。
- `ChallengeLoad.java`：20 TCP接続、実際の `ChallengeRuns` を4件同時実行（生成ダンジョン2、生成Observatoryボス会場2）。個別インスタンスと参加者、終了時の4件解放を確認。出現した14体はテストマスタの `CombatMob`。 `mage_heal_aura` をJava処理へ直接160回渡したもので、入力・詠唱・消費の通し試験や実際のボス固有ギミックではありません。8.057秒測定。これは履歴CSVの旧Java版。現在の試験コードはサーバー開始前にJAR内の承認済みTypeScriptと模擬マスタを検証し、固定したヒールオーラを渡します。詠唱・消費・クライアント入力を通すものではありません。

## 再現

Java 25とMinestom 26.3、TypeScript版のヒールオーラを含む隔離用JARを用意し、現在のディレクトリをこのフォルダーにします。統計は標準出力に出ます。複数試験を同時に走らせないでください。設定例は計測時と同じです。

```sh
java -XX:-UsePerfData -Xms384m -Xmx768m  --class-path "$JAR" --source 25 MobOnlyBaseline.java
java -XX:-UsePerfData -Xms384m -Xmx1024m --class-path "$JAR" --source 25 TcpMobMatrix.java 20,40 500,1000 1,10 3 5
java -XX:-UsePerfData -Xms384m -Xmx1024m --class-path "$JAR" --source 25 TcpMobMatrix.java 20,40 2000,3000 1,10 3 5
java -XX:-UsePerfData -Xms384m -Xmx1024m --class-path "$JAR" --source 25 TcpMobMatrix.java 80,100,200 500,1000,2000,3000 1,10 3 5
java -XX:-UsePerfData -Xms384m -Xmx1024m --class-path "$JAR" --source 25 ChallengeLoad.java 20 1 1 3 8 4
```

履歴CSVを再現する場合は、CSV記載の基点における同時点の試験コードとJARを使います。現在の試験は旧Java版のヒールオーラへフォールバックしません。

TCP試験の引数は接続数リスト、モブ数リスト、インスタンス数リスト、準備秒、測定秒。挑戦モードは末尾に挑戦件数を足します（モブ数は未使用、インスタンス数1は出発ロビーです）。TCPクライアントは同じJVMの仮想スレッドにあり、CPU・GC・ヒープは**クライアントを含むプロセス全体**です。TCP試験は公式クライアント、Geyser、Velocityは使用しません。ネットワーク量は圧縮なしの下りフレーム原文です。

## 計測結果と制約

[実TCP40ケース](tcp-mob-matrix.csv) · [モブのみ8ケース](idle-mob.csv) · [挑戦スモーク](challenge.csv)

- 200 TCP、3,000体では、1→10インスタンスで下り170.71→17.64 MB/5秒。一方、MSPT p99は70.698→58.909 msで、どちらも50 msを超えました。平均TPSだけでは停止気味の瞬間を見落とせます。
- 挑戦4件では19.98 TPS、p95 21.532、p99 45.142、最大176.094 msでした。1回の外れ値が生じた理由は特定していません。
- 計測時：Linux x86_64の隔離ホスト、Temurin 25.0.5.1+2、JDK認識9 CPU、Minestom 2026.12.07a-26.3 / Java protocol 777。比較対象 `f5201b5f` の依存と同じMinestom。実行JARは `eff952a6b` 側の検証物（SHA-256 `bd9fc161b33716f31ed973d378c32c7e5dfee628eb2db31fe6577ec4ddcc5c39`）で、対象コミットそのものの全サーバー実行ではありません。
- タイミングはMinestomの `ServerTickMonitorEvent`、CPUはOS MXBeanのプロセスCPU時間差、GCはGC MXBeanの収集時間差です。GC時間差は停止時間の実測ではありません。JFRは未取得。90～101個ほどのtickから求めたp99は最大値に近く、再現性・上限を保証しません。
- 次の検収：専用マシンでクライアントを別JVMまたは別ホストへ分離し、固定マスタ・世界・ゲーム操作・圧縮設定で複数回、十分に準備して反復します。JFRで `minestom.ServerTickTime`、チャンク生成・読み込み、CPUサンプル、GC停止を収集し、実サーバーとクライアント表示の結果を別計上します。実Geyser経路、モブAI・ボス固有行動、保存/API、参加・退出・停止の通しを含めるまでは、運用上の人数は決めません。
