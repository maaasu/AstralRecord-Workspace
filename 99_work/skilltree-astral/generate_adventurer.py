from astral_common import ROOT_ID, WORK, make_node, read_json, save_region


JUST_DODGE_ID = 1350

# 座標は交差・距離判定のため 0.1 ブロックを 1 とする整数で保持する。
QUADRANTS = {
    "NW": (2541, -1, -1),
    "NE": (2571, +1, -1),
    "SW": (2601, -1, +1),
    "SE": (2631, +1, +1),
}

# スロットと正規座標 (u, v)。
SLOTS = (
    ("E", (27, 27)),
    ("A1", (49, 28)),
    ("B1", (68, 35)),
    ("A2", (29, 49)),
    ("B2", (35, 68)),
    ("N1", (64, 64)),
    ("D1", (78, 78)),
    ("D2", (92, 92)),
    ("D3", (106, 106)),
    ("K", (122, 122)),
    ("C1L", (91, 35)),
    ("W0L", (113, 47)),
    ("W1L", (131, 36)),
    ("W2L", (148, 50)),
    ("W3L", (139, 69)),
    ("W4L", (118, 68)),
    ("ML", (105, 80)),
    ("G1L", (153, 32)),
    ("G2L", (175, 32)),
    ("G3L", (197, 33)),
    ("C1H", (35, 91)),
    ("W0H", (47, 113)),
    ("W1H", (36, 131)),
    ("W2H", (50, 148)),
    ("W3H", (69, 139)),
    ("W4H", (68, 118)),
    ("MH", (80, 105)),
    ("G1H", (32, 153)),
    ("G2H", (32, 175)),
    ("G3H", (33, 197)),
)

# 各列の隣り合うスロットを接続する。
PATHS = (
    ("root", "E"),
    ("E", "A1", "B1", "N1", "B2", "A2", "E"),
    ("N1", "D1", "D2", "D3", "K"),
    ("B1", "C1L", "W0L", "W1L", "W2L", "W3L", "W4L", "W0L"),
    ("W1L", "G1L", "G2L", "G3L"),
    ("W4L", "ML", "D2"),
    ("B2", "C1H", "W0H", "W1H", "W2H", "W3H", "W4H", "W0H"),
    ("W1H", "G1H", "G2H", "G3H"),
    ("W4H", "MH", "D2"),
)

def build_adventurer():
    design = read_json(WORK / "adventurer_design.json")
    nodes = {}
    positions = {ROOT_ID: (0, 0), JUST_DODGE_ID: (169, -60)}
    edges = []
    for quadrant, (first_id, sx, sz) in QUADRANTS.items():
        slot_ids = {"root": ROOT_ID}
        for offset, (slot, (u, v)) in enumerate(SLOTS):
            node_id = first_id + offset
            slot_ids[slot] = node_id
            positions[node_id] = (sx * u, sz * v)
            package = design["packages"][design["assign"][quadrant][slot]]
            display = package["name"], package["icon"], package["tags"]
            nodes[node_id] = make_node(node_id, "adventurer", display, package["values"])

        edges.extend((slot_ids[a], slot_ids[b]) for path in PATHS for a, b in zip(path, path[1:]))
        if quadrant == "NE":
            edges.append((JUST_DODGE_ID, slot_ids["W2L"]))

    return nodes, positions, edges


def main():
    nodes, positions, edges = build_adventurer()
    save_region(nodes, positions, edges, {ROOT_ID})


if __name__ == "__main__":
    main()
