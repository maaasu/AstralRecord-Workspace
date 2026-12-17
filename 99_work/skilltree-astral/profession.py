"""初級職と同じ形式の四象限設計を読み、割り当てたスロットだけを生成する。"""
from astral_common import WORK, make_node, read_json, require, save_region, tenths

SPECIAL = {"NI": "N1", "WL3": "N2", "WM3": "N3", "WH3": "N4", "O4": "N5",
           "O10": "N6", "KY": "K", "GL2": "G", "GH2": "G"}


def slot_ids(design, layout):
    ids = {slot: layout["firstId"] + i for i, slot in enumerate(design["slotOrder"])}
    return {**ids, **{slot: int(n) for slot, n in layout["skills"].items()}}


def build(profession, design):
    nodes, positions, edges, anchors = {}, {}, [], set()
    for quadrant, layout in design["quadrants"].items():
        ids = slot_ids(design, layout)
        q_coords = design["quadrantCoords"][quadrant]
        q_edges = design["quadrantEdges"][quadrant]
        for slot, n in ids.items():
            x, z = q_coords[slot]
            require(n not in positions, f"{profession} のID重複 {n}")
            positions[n] = tenths(x), tenths(z)
            if slot in layout["skills"]:
                continue
            key = design["assign"][quadrant][slot]
            if slot in SPECIAL:
                require(key == SPECIAL[slot], f"{profession} {quadrant} {slot} の役割が不正")
                name, icon, tags = design["specialDisplays"][quadrant][key]
                prefix, tag = {"K": ("&c", "keystone"), "G": ("&b", "gateway")}.get(key, ("&6", "notable"))
                display = (prefix + name, icon, ["status", tag, *tags])
                values = design["specialEffects"][quadrant][key]
            else:
                display = design["smallDisplays"][key]
                values = design["smallPackages"][key]
            nodes[n] = make_node(n, profession, display, values)
        gates = {slot: int(n) for slot, n in layout["adventurerGate"].items()}
        anchors.update(gates.values())
        ids.update(gates)
        absent = {"SK1", "SK2"} - layout["skills"].keys()
        edges.extend((ids[a], ids[b]) for a, b in q_edges if a not in absent and b not in absent)
    return nodes, positions, edges, anchors


def generate(profession):
    design = read_json(WORK / f"{profession}_design.json")
    save_region(*build(profession, design))
