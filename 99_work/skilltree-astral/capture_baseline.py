"""調整前のコミットに保存された実ノードから、検証用の基準値を再現する。"""
import argparse
from io import BytesIO
import json
from pathlib import PurePosixPath
import subprocess
from zipfile import ZipFile

from astral_common import FILEBASE, WORK, read_json, require, write_json
from generate_adventurer import QUADRANTS, SLOTS
from generate_tier2 import quadrant_ids
from profession import slot_ids
from rebalance import totals

BASELINE = WORK / "rebalance_baseline.json"
ROLES = {"gateway", "keystone", "notable"}


def quadrant_nodes():
    template = read_json(WORK / "tier2_template.json")
    for path in sorted(WORK.glob("*_design.json")):
        cls = path.stem.removesuffix("_design")
        design = read_json(path)
        for q, (first, _, _) in QUADRANTS.items():
            if cls == "adventurer":
                ids = [first + i for i in range(len(SLOTS))]
            elif design.get("tier") == 2:
                ids = list(quadrant_ids(design, template, q).values())
            else:
                slots = slot_ids(design, design["quadrants"][q])
                ids = [slots[s] for s in design["slotOrder"]]
            yield cls, q, ids


def capture(commit):
    directory = "40_filebase/35.features.skilltree/nodes"
    archive = subprocess.check_output(["git", "archive", "--format=zip", commit, directory], cwd=FILEBASE.parent)
    with ZipFile(BytesIO(archive)) as zipped:
        nodes = {int(PurePosixPath(path).stem): json.loads(zipped.read(path))
                 for path in zipped.namelist() if path.endswith(".json")}
    classes = {}
    all_minima, single_minima, combinations = {}, {}, set()
    visited = set()
    for cls, q, ids in quadrant_nodes():
        groups = totals(nodes[n] for n in ids)
        classes.setdefault(cls, {})[q] = {
            sign: {s: float(v) if v.denominator != 1 else int(v) for s, v in sorted(values.items())}
            for sign, values in groups.items()}
        for n in ids:
            node = nodes[n]
            require(n not in visited and node["unlockCondition"] == {"classId": cls}, f"基準の所属が不正 {n}")
            visited.add(n)
            small = ROLES.isdisjoint(node["tags"])
            effects = node["effects"]
            if small and len(effects) > 1:
                combinations.add(tuple(sorted(e["status"] for e in effects)))
            for e in effects:
                s, value = e["status"], e["value"]
                if value > 0:
                    all_minima[s] = min(value, all_minima.get(s, value))
                    if small and len(effects) == 1:
                        single_minima[s] = min(value, single_minima.get(s, value))
    expected = {n for n, v in nodes.items() if v["pointType"] == "CP"
                and all(e["type"] == "status" for e in v["effects"])}
    require(visited == expected, "基準に未集計のCPステータスノードがある")
    return {"commit": commit, "classes": classes, "minimumPositive": dict(sorted((all_minima | single_minima).items())),
            "smallCombinations": [list(keys) for keys in sorted(combinations)]}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="保存済みの基準値と照合する")
    args = parser.parse_args()
    baseline = read_json(BASELINE)
    result = capture(baseline["commit"])
    require(baseline["classes"] == result["classes"], "調整前の象限合計が保存値と一致しない")
    if args.check:
        require(result == baseline, "基準コミットから求めた検証値と一致しない")
    else:
        # 初回に保存した職業順を維持する。
        write_json(BASELINE, baseline | {k: result[k] for k in ("minimumPositive", "smallCombinations")})
    print(f"基準コミット {baseline['commit']} の全職業・全象限を照合")
