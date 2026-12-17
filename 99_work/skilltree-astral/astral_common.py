"""スキルツリーの入出力・グラフ・幾何・集計。座標の内部単位は0.1ブロック。"""
from collections import Counter, deque
from decimal import Decimal
from itertools import combinations
from math import sqrt
from pathlib import Path
import json


WORK = Path(__file__).resolve().parent
FILEBASE = WORK.parents[1] / "40_filebase"
TREE = FILEBASE / "35.features.skilltree"
STRUCTURE = TREE / "structures/astral.json"
ROOT_ID = 1047


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write_json(path, data):
    content = (json.dumps(data, ensure_ascii=False, indent=2, allow_nan=False) + "\n").encode("utf-8")
    if not path.exists() or path.read_bytes() != content:
        path.write_bytes(content)


def read_node(node_id):
    return read_json(TREE / "nodes" / f"{node_id}.json")


def make_node(node_id, profession, display, values):
    name, icon, tags = display
    return {
        "$schema": "../schemas/node.v1.schema.json",
        "schemaVersion": 1,
        "nodeId": str(node_id),
        "name": name,
        "icon": icon,
        "tags": list(tags),
        "pointType": "CP",
        "pointCost": 1,
        "effects": [{"type": "status", "status": key, "modifierType": "FLAT", "value": value}
                    for key, value in values.items()],
        "unlockCondition": {"classId": profession},
    }


def tenths(value):
    scaled = Decimal(str(value)) * 10
    require(scaled == int(scaled), f"座標 {value} が0.1刻みではない")
    return int(scaled)


def blocks(value):
    return value // 10 if value % 10 == 0 else value / 10


def edge_pair(edge):
    return tuple(sorted((int(edge["sourceNodeId"]), int(edge["targetNodeId"]))))


def save_region(nodes, positions, edges, anchors):
    """入口の親側は anchors。次の領域から自分の道標への接続はその領域が所有する。"""
    structure = read_json(STRUCTURE) if STRUCTURE.exists() else {
        "$schema": "../schemas/structure.v1.schema.json", "schemaVersion": 1,
        "structureId": "astral", "name": "スキルツリー", "rootNodeId": str(ROOT_ID),
        "nodes": [], "edges": [],
    }
    placed = {int(p["nodeId"]) for p in structure["nodes"]} | positions.keys()
    require(anchors <= placed, f"先に入口を生成してください {sorted(anchors - placed)}")
    owned = positions.keys() - anchors
    local = owned | anchors
    base = [p for p in structure["nodes"] if int(p["nodeId"]) not in positions]
    base.extend({"nodeId": str(n), "x": blocks(x), "y": 0, "z": blocks(z)}
                for n, (x, z) in positions.items())
    kept = []
    for edge in structure["edges"]:
        a, b = edge_pair(edge)
        if not ({a, b} <= local and owned.intersection((a, b))):
            kept.append((a, b))
    merged = kept + [tuple(sorted(edge)) for edge in edges]
    require(len(set(merged)) == len(merged), "領域の接続が重複している")
    structure["nodes"] = sorted(base, key=lambda p: int(p["nodeId"]))
    structure["edges"] = [{"sourceNodeId": str(a), "targetNodeId": str(b)} for a, b in sorted(merged)]
    for n, node in nodes.items():
        write_json(TREE / "nodes" / f"{n}.json", node)
    write_json(STRUCTURE, structure)
    print(f"領域の配置 {len(owned)}、接続 {len(edges)}、構造全体の配置 {len(base)}")


def graph(positions, edges):
    neighbors = {node: [] for node in positions}
    for a, b in edges:
        require(a != b and a in positions and b in positions, f"不正な接続 {a}–{b}")
        neighbors[a].append(b)
        neighbors[b].append(a)
    require(len(edges) == len(set(edges)), "無向接続の重複")
    return neighbors


def distances(start, neighbors, allowed):
    result = {start: 0}
    queue = deque([start])
    while queue:
        node = queue.popleft()
        for other in neighbors[node]:
            if other in allowed and other not in result:
                result[other] = result[node] + 1
                queue.append(other)
    return result


def orientation(a, b, c):
    return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])


def intersects(a, b, c, d):
    for axis in (0, 1):
        if max(a[axis], b[axis]) < min(c[axis], d[axis]) or max(c[axis], d[axis]) < min(a[axis], b[axis]):
            return False
    return orientation(a, b, c) * orientation(a, b, d) <= 0 and orientation(c, d, a) * orientation(c, d, b) <= 0


def check_geometry(positions, edges):
    require(len(set(positions.values())) == len(positions), "可視ノードの座標が重複")
    minimum = min(((ax-bx)**2 + (az-bz)**2, a, b)
                  for (a, (ax, az)), (b, (bx, bz)) in combinations(positions.items(), 2))
    squared, a, b = minimum
    require(squared >= 17**2, f"可視ノード {a}・{b} の間隔が1.7未満")
    for (a, b), (c, d) in combinations(edges, 2):
        if a not in (c, d) and b not in (c, d):
            require(not intersects(positions[a], positions[b], positions[c], positions[d]),
                    f"可視接続 {a}–{b} と {c}–{d} が交差")
    # ノードと非接続辺のクリアランスを 1.0 ブロック以上確保する（3D台座と導線の接触誤認を防止）。
    for n, (nx, nz) in positions.items():
        for ea, eb in edges:
            if n in (ea, eb):
                continue
            ax, az = positions[ea]
            bx, bz = positions[eb]
            if max(ax, bx) + 10 < nx or min(ax, bx) - 10 > nx or max(az, bz) + 10 < nz or min(az, bz) - 10 > nz:
                continue
            dx, dz = bx - ax, bz - az
            l2 = dx * dx + dz * dz
            if l2 == 0:
                dist_sq = (nx - ax) ** 2 + (nz - az) ** 2
            else:
                t = max(0.0, min(1.0, ((nx - ax) * dx + (nz - az) * dz) / l2))
                px, pz = ax + t * dx, az + t * dz
                dist_sq = (nx - px) ** 2 + (nz - pz) ** 2
            require(dist_sq >= 10**2, f"可視ノード {n} が非接続辺 {ea}–{eb} に1.0ブロック未満で接近 ({sqrt(dist_sq)/10:.3f})")
    return sqrt(squared) / 10


def effect_totals(nodes, ids):
    result = Counter()
    for n in ids:
        for effect in nodes[n]["effects"]:
            if effect["type"] == "status":
                result[effect["status"]] += effect["value"]
    return result


def format_effects(values):
    return "、".join(f"{key} {value:+g}" for key, value in sorted(values.items()))


def report_quadrant(label, nodes, regular, keystone):
    print(f"| {label} | {format_effects(effect_totals(nodes, regular))} | "
          f"{format_effects(effect_totals(nodes, [keystone]))} |")


def report_costs(label, start, neighbors, allowed, targets):
    costs = distances(start, neighbors, allowed)
    print(label, " ".join(f"{slot}={costs[node]}" for slot, node in targets.items()), "CP")
    return {slot: costs[node] for slot, node in targets.items()}
