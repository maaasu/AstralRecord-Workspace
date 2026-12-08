#!/usr/bin/env bash
set -euo pipefail

if (( $# < 4 || $# > 5 )) || { (( $# == 5 )) && [[ $5 != --check ]]; }; then
    echo "usage: $0 SERVER.jar NEW_OUTPUT_DIR SERVER_CPU_LIST CLIENT_CPU_LIST [--check]" >&2
    exit 2
fi
: "${JAVA_HOME:?Set JAVA_HOME to JDK 25}"
src=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
java="$JAVA_HOME/bin/java"
javac="$JAVA_HOME/bin/javac"
jar=$(realpath -e -- "$1")
out=$(realpath -m -- "$2")
check=${5:-}
[[ -f "$jar" && ! -e "$out" && ! -L "$out" ]] || { echo "Jar must exist and output must be new" >&2; exit 2; }
for tool in python3 taskset timeout sha256sum; do command -v "$tool" >/dev/null; done

limits=$(python3 - "$3" "$4" <<'PY'
import re
import sys

def parse(text):
    result = set()
    for part in text.split(","):
        m = re.fullmatch(r"(\d{1,5})(?:-(\d{1,5}))?", part)
        if not m:
            sys.exit(f"Invalid CPU list: {text}")
        first, last = int(m[1]), int(m[2] or m[1])
        if not 0 <= first <= last <= 65535:
            sys.exit(f"Invalid CPU list: {text}")
        result.update(range(first, last + 1))
    return result

def mask(ids):
    out = []
    start = prev = min(ids)
    for item in sorted(ids - {start}):
        if item != prev + 1:
            out.append(str(start) if start == prev else f"{start}-{prev}")
            start = item
        prev = item
    out.append(str(start) if start == prev else f"{start}-{prev}")
    return ",".join(out)

with open("/proc/self/status", encoding="utf-8") as status:
    available = parse(next(line.split(":", 1)[1].strip() for line in status
                           if line.startswith("Cpus_allowed_list:")))
server, client = map(parse, sys.argv[1:])
if len(server) < 2 or not client or server & client or not (server | client) <= available:
    sys.exit(f"Need disjoint masks (server >=2, client >=1) inside the permitted CPUs: {mask(available)}")
print(mask(server), len(server), mask(client), len(client))
PY
)
read -r server_cpu server_count client_cpu client_count <<< "$limits"

mkdir -- "$out"
mkdir -- "$out/classes" "$out/control" "$out/graal-server" "$out/graal-client"
cp -- "$jar" "$out/server.jar"
{
    printf 'server_cpu=%s client_cpu=%s dense=20_clients_500_mobs warm=60s sample=120s\n' "$server_cpu" "$client_cpu"
    sha256sum -- "$out/server.jar" "$src/ChallengeLoad.java" "$src/SplitCombatLoad.java"
    "$java" -version
} > "$out/fixture.txt" 2>&1

"$javac" -J-XX:-UsePerfData --release 25 -cp "$out/server.jar" -d "$out/classes" \
    "$src/ChallengeLoad.java" "$src/SplitCombatLoad.java"
cp="$out/server.jar:$out/classes"
"$java" -XX:-UsePerfData -cp "$cp" SplitCombatLoad check-dense-layout
"$java" -XX:-UsePerfData -cp "$cp" SplitCombatLoad check-dense-health
server_limits=("-XX:ActiveProcessorCount=$server_count" -Xms384m -Xmx1024m
    "-Dastralrecord.splitDense.affinity=$server_cpu" "-Dastralrecord.splitDense.cpuCount=$server_count")
client_limits=("-XX:ActiveProcessorCount=$client_count" -Xms256m -Xmx512m
    "-Dastralrecord.splitDense.affinity=$client_cpu" "-Dastralrecord.splitDense.cpuCount=$client_count")
if [[ $check == --check ]]; then
    taskset -c "$server_cpu" "$java" -XX:-UsePerfData -cp "$cp" "${server_limits[@]}" SplitCombatLoad check-dense-limits server
    taskset -c "$client_cpu" "$java" -XX:-UsePerfData -cp "$cp" "${client_limits[@]}" SplitCombatLoad check-dense-limits client
    printf 'Compilation, layout and JVM limits only: %s\n' "$out"
    exit 0
fi

cd -- "$out"
flags=(-XX:-UsePerfData -cp "$cp")
server= client=
alive() { kill -0 -- "-$1" 2>/dev/null || kill -0 "$1" 2>/dev/null; }
signal_group() { kill "-$1" -- "-$2" 2>/dev/null || kill "-$1" "$2" 2>/dev/null || true; }
await_groups() {
    local deadline=$((SECONDS+$1)) pid busy
    while ((SECONDS<deadline)); do
        busy=false
        for pid in "$server" "$client"; do
            if [[ -n $pid ]] && alive "$pid"; then busy=true; fi
        done
        if ! $busy; then return; fi
        sleep 0.05
    done
}
cleanup() {
    local status=$? pid
    trap '' INT TERM
    for pid in "$server" "$client"; do
        if [[ -n $pid ]] && alive "$pid"; then signal_group TERM "$pid"; fi
    done
    await_groups 3
    for pid in "$server" "$client"; do
        if [[ -n $pid ]]; then
            if alive "$pid"; then signal_group KILL "$pid"; fi
            wait "$pid" 2>/dev/null || true
        fi
    done
    return "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

timeout --signal=TERM --kill-after=8s 300s taskset -c "$server_cpu" "$java" \
    "${flags[@]}" "${server_limits[@]}" \
    "-Dpolyglot.engine.userResourceCache=$out/graal-server" \
    "-XX:StartFlightRecording=settings=profile,filename=$out/server.jfr,dumponexit=true" \
    SplitCombatLoad server "$out/control" 20 500 60 120 dense-500 > "$out/server.log" 2>&1 &
server=$!
timeout --signal=TERM --kill-after=8s 300s taskset -c "$client_cpu" "$java" \
    "${flags[@]}" "${client_limits[@]}" \
    "-Dpolyglot.engine.userResourceCache=$out/graal-client" \
    SplitCombatLoad client "$out/control" 20 500 60 120 dense-500 > "$out/client.log" 2>&1 &
client=$!

rc=0
finished=
wait -n -p finished "$server" "$client" || rc=$?
role=unknown
if [[ ${finished:-} == "$server" ]]; then
    role=server
    if ! alive "$server"; then server=; fi
elif [[ ${finished:-} == "$client" ]]; then
    role=client
    if ! alive "$client"; then client=; fi
fi
if (( rc != 0 )); then
    printf '%s failed (exit %s); see %s/{server,client}.log\n' "$role" "$rc" "$out" >&2
    if [[ -f "$out/control/$role-abort" ]]; then await_groups 12; fi
    exit "$rc"
fi
await_groups 12
for pid in "$server" "$client"; do
    if [[ -n $pid ]]; then
        if alive "$pid"; then
            printf 'Dense benchmark peer did not stop; see %s/{server,client}.log\n' "$out" >&2
            exit 124
        fi
        wait "$pid" || rc=$?
    fi
done
if (( rc != 0 )); then
    printf 'Dense benchmark peer failed (exit %s); see %s/{server,client}.log\n' "$rc" "$out" >&2
    exit "$rc"
fi
grep -Fqx 'SPLIT_DENSE_GUARD phase=before clients=20 liveMobs=500 minTrackedPerClient=500' "$out/server.log"
grep -Fqx 'SPLIT_DENSE_GUARD phase=after clients=20 liveMobs=500 minTrackedPerClient=500' "$out/server.log"
grep -Fqx 'SPLIT_DENSE_CLEANUP role=server worldPlayers=0 online=0 states=0' "$out/server.log"
grep -Fqx 'SPLIT_DENSE_CLEANUP role=client socketsClosed=20 inputWorkersStopped=true' "$out/client.log"
grep -q '^SPLIT_SERVER ' "$out/server.log"
grep -q '^SPLIT_CLIENT ' "$out/client.log"
grep -E '^SPLIT_(DENSE_|SERVER|CLIENT)' "$out/server.log" "$out/client.log"
