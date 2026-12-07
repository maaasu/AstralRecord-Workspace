#!/usr/bin/env python3
"""Convert raw serial dispatcher trial logs and JFR events into one CSV row per trial."""
import collections
import csv
import datetime as dt
import json
import math
import os
from pathlib import Path
import re
import subprocess
import sys

EVENTS = ",".join((
    "astralrecord.DispatcherMeasurement", "minestom.ServerTickTime",
    "minestom.ChunkGeneration", "minestom.ChunkLoading",
    "jdk.GCPhasePause", "jdk.ThreadStart", "jdk.ExecutionSample",
))
MEASUREMENTS = ("mobsAliveAtSampleStart", "hostSkillCasts", "wall", "TPS", "p95",
                "p99", "max", "processCores", "GCms", "heapUsedMiB", "downWireBytes", "upMovementFrames")


def duration(value):
    match = re.fullmatch(r"PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?", value)
    if match is None:
        raise ValueError(f"Unsupported JFR event duration: {value}")
    h, m, s = (float(x or "0") for x in match.groups())
    return 3600*h + 60*m + s


def timestamp(value):
    return dt.datetime.fromisoformat(value.replace("Z", "+00:00")).timestamp()


def p(values, quantile):
    return sorted(values)[math.ceil(len(values) * quantile) - 1]


def thread_name(value):
    return value.get("javaName") or value.get("osName") or ""


def events(path):
    command = [Path(os.environ["JAVA_HOME"]) / "bin/jfr", "print", "--json", "--events", EVENTS, path]
    for event in json.loads(subprocess.check_output(command, text=True))["recording"]["events"]:
        yield event["type"], event["values"]


def trial(log):
    path = log.with_suffix(".jfr")
    lines = log.read_text().splitlines()
    host_lines = [line for line in lines if line.startswith("ACTUAL_CHALLENGE_RUNS ")]
    if len(host_lines) > 1:
        raise ValueError(f"More than one fixture per trial: {log}")
    host = dict(re.findall(r"(\w+)=([\d.]+)", host_lines[0])) if host_lines else {}
    shutdown = any("server stopped successfully" in line for line in lines)
    row = {"run": path.stem, "shutdownComplete": int(shutdown),
           **{k: host.get(k, "") for k in MEASUREMENTS}}
    recording = path.exists() and path.stat().st_size > 0
    row["jfr"] = "saved" if recording else "missing"
    if not recording or not host_lines:
        return row
    grouped = collections.defaultdict(list)
    for name, fields in events(path):
        grouped[name].append(fields)
    window, = grouped["astralrecord.DispatcherMeasurement"]
    start = timestamp(window["startTime"])
    end = start + duration(window["duration"])

    def inside(item):
        return start <= timestamp(item["startTime"]) < end

    tick_entries = [x for x in grouped["minestom.ServerTickTime"] if inside(x)]
    ticks = [1000 * duration(x["duration"]) for x in tick_entries]
    pauses = []
    for x in grouped["jdk.GCPhasePause"]:
        pause_start = timestamp(x["startTime"])
        pause_end = pause_start + duration(x["duration"])
        if pause_start < end and pause_end > start:
            pauses.append(1000 * (min(end, pause_end) - max(start, pause_start)))
    started = {thread_name(x["thread"]) for x in grouped["jdk.ThreadStart"]}
    sampled = collections.Counter(thread_name(x["sampledThread"])
                                  for x in grouped["jdk.ExecutionSample"] if inside(x))
    ticker = {n for n in started if n == "Ms-TickScheduler"}
    if tick_entries and {thread_name(x["eventThread"]) for x in tick_entries} != ticker:
        raise ValueError(f"Unexpected source for native tick events in {path}")
    dispatchers = {n for n in started if re.fullmatch(r"Ms-Tick-\d+", n)}
    expected = int(path.stem.rsplit("-d", 1)[1])
    if ticker != {"Ms-TickScheduler"} or dispatchers != {f"Ms-Tick-{i}" for i in range(expected)}:
        raise ValueError(f"Unexpected thread layout: {ticker=} {dispatchers=} {expected=}")
    row.update({"nativeMinestomTicks": len(ticks) if ticks else "",
                "nativeMinestomP95ms": f"{p(ticks,.95):.3f}" if ticks else "",
                "nativeMinestomP99ms": f"{p(ticks,.99):.3f}" if ticks else "",
                "nativeMinestomMaxMs": f"{max(ticks):.3f}" if ticks else "",
                "gcPauses": len(pauses), "gcPauseSumMs": f"{sum(pauses):.3f}",
                "gcPauseMaxMs": f"{max(pauses, default=0):.3f}",
                "ticker": "|".join(sorted(ticker)), "dispatcherStarts": "|".join(sorted(dispatchers)),
                "tickerSamples": sum(sampled[k] for k in ticker),
                "dispatcherSamples": sum(sampled[k] for k in dispatchers)})
    for name in ("minestom.ChunkGeneration", "minestom.ChunkLoading"):
        row[name + ".measuredStarts"] = sum(inside(x) for x in grouped[name]) if ticks else ""
        row[name + ".wholeRunStarts"] = len(grouped[name]) if ticks else ""
    return row


rows = [trial(p) for p in sorted(Path(sys.argv[1]).glob("[0-9][0-9]-d*.log"))]
if not rows:
    raise SystemExit("No trial logs found")
writer = csv.DictWriter(sys.stdout, fieldnames=dict.fromkeys(k for row in rows for k in row), lineterminator="\n")
writer.writeheader()
writer.writerows(rows)
