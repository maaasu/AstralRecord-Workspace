from astral_common import WORK, make_node, read_json, save_region
from asymmetric_layout import ADVENTURER_RING_ANCHOR, ADV_SLOTS, build_adventurer_layouts


JUST_DODGE_ID = 1350
ADVENTURER_ANCHORS = set(ADVENTURER_RING_ANCHOR.values())

# 座標は交差・距離判定のため 0.1 ブロックを 1 とする整数で保持する。
QUADRANTS = {
    "NW": (2541, -1, -1),
    "NE": (2571, +1, -1),
    "SW": (2601, -1, +1),
    "SE": (2631, +1, +1),
}

# スロット採番順（nodeId の対応を固定するため順序を維持する）。
SLOTS = tuple((slot, None) for slot in ADV_SLOTS)


def build_adventurer():
    design = read_json(WORK / "adventurer_design.json")
    coords_by_q, edges_by_q, just_dodge_pos = build_adventurer_layouts()
    nodes = {}
    positions = {JUST_DODGE_ID: just_dodge_pos}
    edges = []
    for quadrant, (first_id, _, _) in QUADRANTS.items():
        slot_ids = {}
        for offset, (slot, _) in enumerate(SLOTS):
            node_id = first_id + offset
            slot_ids[slot] = node_id
            positions[node_id] = coords_by_q[quadrant][slot]
            package = design["packages"][design["assign"][quadrant][slot]]
            display = package["name"], package["icon"], package["tags"]
            nodes[node_id] = make_node(node_id, "adventurer", display, package["values"])

        edges.append((ADVENTURER_RING_ANCHOR[quadrant], slot_ids["E"]))
        edges.extend((slot_ids[a], slot_ids[b]) for a, b in edges_by_q[quadrant])
        if quadrant == "NE":
            edges.append((JUST_DODGE_ID, slot_ids["W2L"]))

    return nodes, positions, edges


def main():
    nodes, positions, edges = build_adventurer()
    save_region(nodes, positions, edges, ADVENTURER_ANCHORS)


if __name__ == "__main__":
    main()
