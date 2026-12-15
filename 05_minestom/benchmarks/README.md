# Minestom 隔離負荷ベンチマーク

既存サーバーや DB に接続せず、ループバックの動的ポートだけで Minestom の処理負荷を計測するツールです。オフライン認証・試験データを使用するため、本番の収容上限そのものではなく変更前後の比較・ボトルネック調査に使います。

## 構成

| パス | 役割 |
| --- | --- |
| `Run-Benchmark.ps1` | Windows PowerShell 用の統一実行スクリプト（コンパイル・実行・ログ保存・JFR 録画） |
| `harnesses/` | 計測用 Java ハーネス（`MobOnlyBaseline` / `TcpMobMatrix` / `ChallengeLoad` / `SplitCombatLoad`） |
| `results/` | 計測結果の出力先（`.gitignore` 対象） |

## 事前準備

先に配布 JAR（`05_minestom/target/server.jar`）をビルドします。

```powershell
mvn -f 05_minestom/pom.xml clean verify
# または
60_tool\deploy\minestom-dev\deploy-dev.bat -BuildOnly
```

## 実行例（Windows PowerShell）

ワークスペースルートから実行します（JDK 25 は `05_minestom/tools/jdk25` → `C:\Program Files\AstralRecordControl\Java\jdk-25.0.4.1+1` → `JAVA_HOME` の順で自動解決します）。

```powershell
# 1. Mob のみのベースライン（無 AI Zombie 500〜3,000 体 × 1/10 インスタンス）
powershell -File 05_minestom\benchmarks\Run-Benchmark.ps1 -Mode mob-only

# 2. TCP 接続 × Mob 数 × インスタンス数のマトリクス計測
powershell -File 05_minestom\benchmarks\Run-Benchmark.ps1 -Mode tcp-matrix -Clients "20,40" -Mobs "500,1000" -Instances "1,10" -WarmSeconds 3 -SampleSeconds 5

# 3. 挑戦（ChallengeRuns）並行負荷計測（JFR 付き）
powershell -File 05_minestom\benchmarks\Run-Benchmark.ps1 -Mode challenge -Clients 20 -Challenges 4 -WarmSeconds 5 -SampleSeconds 10 -Jfr

# 4. サーバー JVM とクライアント JVM を分離した戦闘負荷計測
powershell -File 05_minestom\benchmarks\Run-Benchmark.ps1 -Mode split-combat -Clients 20 -Mobs 100 -WarmSeconds 5 -SampleSeconds 15 -Jfr

# ハーネスのコンパイル確認のみ実行
powershell -File 05_minestom\benchmarks\Run-Benchmark.ps1 -Mode split-combat -CompileOnly
```

## 主なオプション

- `-JarPath <path>`: 使用する JAR を明示指定（省略時は `05_minestom/target/server.jar`）
- `-JavaHome <path>`: JDK 25 のパスを明示指定
- `-DispatcherThreads <N>`: `-Dminestom.dispatcher-threads=<N>` を渡してディスパッチャスレッド数を変更
- `-Jfr`: `results/<実行ID>/server.jfr` に JFR（profile）を録画
- `-OutDir <path>`: 出力ディレクトリを指定（既定は `benchmarks/results/<日時>-<Mode>`）
- `-TimeoutSeconds <sec>`: 強制終了タイムアウト（既定 180 秒）

## 注意事項

- 複数のベンチマークを同時に実行しないでください。
- `mob-only` / `tcp-matrix` / `challenge` はクライアントを同一 JVM 内で動かすため、CPU・GC・ヒープはクライアント込みの値です。サーバー単体の負荷を見る場合は `split-combat` を使用してください。
- 実行ごとに `results/<実行ID>/environment.txt` へ JDK バージョン・JAR の SHA-256・引数を記録します。

