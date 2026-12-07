#!/usr/bin/env bash
# Usage: JAVA_HOME=/path/to/jdk25 ./run-dispatcher-jfr.sh /exact/server.jar /tmp/new-results
set -euo pipefail
export LC_ALL=C TZ=UTC
src=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
jar=$(realpath "$1")
out=$(realpath -m "$2")
: "${JAVA_HOME:?Use the pinned Java 25 toolchain}"
test ! -e "$out"
mkdir -p "$out"
cp --reflink=auto -- "$jar" "$out/benchmark.jar"
jar="$out/benchmark.jar"
# A fixed order balances early/middle/late runs; every run is a new JVM.
order=(1 2 4 2 4 1 4 1 2)
{
  "$JAVA_HOME/bin/java" -version 2>&1
  sha256sum "$jar" "$src/ChallengeLoad.java" "$src/run-dispatcher-jfr.sh"
  uname -srm
  getconf _NPROCESSORS_ONLN
  grep Cpus_allowed_list /proc/self/status
} >"$out/environment.txt"
python3 - "$src/ChallengeLoad.java" "$out/ChallengeLoad.java" <<'PY'
from pathlib import Path
import sys
source = Path(sys.argv[1]).read_text()
# Start/end markers surround only the existing challenge sample; game operations remain identical.
a = '      TICKS.set(samples);\n      Thread.sleep(seconds*1000L);\n      TICKS.set(null);'
b = '''      var window = new DispatcherMeasurement();
      window.begin();
'''+a+'''
      window.end();
      window.commit();'''
assert source.count(a) == 1
source = source.replace(a,b)+'''
@jdk.jfr.Name("astralrecord.DispatcherMeasurement")
class DispatcherMeasurement extends jdk.jfr.Event {}
'''
Path(sys.argv[2]).write_text(source)
PY
"$JAVA_HOME/bin/javac" --release 25 --class-path "$jar" -d "$out" "$out/ChallengeLoad.java"
"$JAVA_HOME/bin/jfr" configure --input "$JAVA_HOME/lib/jfr/profile.jfc" --output "$out/settings.jfc" \
  '+astralrecord.DispatcherMeasurement#enabled=true' '+astralrecord.DispatcherMeasurement#threshold=0ms' \
  '+minestom.ServerTickTime#enabled=true' '+minestom.ServerTickTime#threshold=0ms' \
  '+minestom.ChunkGeneration#enabled=true' '+minestom.ChunkGeneration#threshold=0ms' \
  '+minestom.ChunkLoading#enabled=true' '+minestom.ChunkLoading#threshold=0ms' \
  'jdk.ThreadStart#enabled=true' 'jdk.ExecutionSample#enabled=true' \
  'jdk.InitialEnvironmentVariable#enabled=false' 'jdk.InitialSystemProperty#enabled=false' \
  'jdk.GCPhasePause#enabled=true' 'jdk.GCPhasePause#threshold=0ms'
cd "$out"
for i in "${!order[@]}"; do
  n=${order[$i]}
  name="$(printf '%02d' "$((i+1))")-d$n"
  flags=()
  if [[ "$n" != 1 ]]; then flags+=("-Dminestom.dispatcher-threads=$n"); fi
  status=0
  timeout --signal=QUIT --kill-after=10s 65s "$JAVA_HOME/bin/java" -XX:-UsePerfData -Xms384m -Xmx1024m "${flags[@]}" \
    "-XX:StartFlightRecording=settings=$out/settings.jfc,filename=$out/$name.jfr,dumponexit=true" \
    --class-path "$jar:$out" ChallengeLoad 20 1 1 5 10 4 >"$out/$name.log" 2>&1 || status=$?
  printf "%s exit=%s\n" "$name" "$status" >>"$out/exits.txt"
  grep 'ACTUAL_CHALLENGE_RUNS' "$out/$name.log" || true
done
