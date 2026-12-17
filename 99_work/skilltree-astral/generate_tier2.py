"""共通の二次職ひな形と各職の設計から、ステータス・技能・一次職入口を配置する。"""
from astral_common import TREE, WORK, make_node, read_json, read_node, require, save_region, tenths, write_json
from profession import slot_ids

SIGNS = {"NW": (-1, -1), "NE": (1, -1), "SW": (-1, 1), "SE": (1, 1)}


def designs():
    for path in sorted(WORK.glob("*_design.json")):
        design = read_json(path)
        if design.get("tier") == 2:
            require(path.stem == design["classId"] + "_design", f"{path.name} の職業IDが不一致")
            yield design


def quadrant_ids(design, template, quadrant):
    first = design["firstId"] + 125 * list(SIGNS).index(quadrant)
    return {slot: first + i for i, slot in enumerate(template["slotOrder"])}


def build_tier2(design, template, parent):
    cls = design["classId"]
    nodes, positions, edges, anchors = {}, {}, [], set()
    require(design["quadrants"].keys() == SIGNS.keys(), f"{cls} の象限が不足")
    for q in SIGNS:
        layout = design["quadrants"][q]
        q_template = template["quadrants"][q]
        ids = quadrant_ids(design, template, q)
        require(len(ids) == 125 and ids.keys() == layout["assign"].keys(), f"{cls} {q} の割り当てが不正")
        for slot, n in ids.items():
            x, z = q_template["coords"][slot]
            positions[n] = tenths(x), tenths(z)
            package = design["packages"][layout["assign"][slot]]
            display = package["name"], package["icon"], package["tags"]
            nodes[n] = make_node(n, cls, display, package["values"])
        edges.extend((ids[a], ids[b]) for a, b in q_template["edges"])
        parent_ids = slot_ids(parent, parent["quadrants"][q])
        for gate, entrance in template["entrances"].items():
            anchors.add(parent_ids[gate])
            edges.append((parent_ids[gate], ids[entrance]))
        skills = layout["skills"]
        ids.update({key: int(key) for key in skills})
        for key, skill in skills.items():
            n = ids[key]
            require(n not in positions and not design["firstId"] <= n < design["firstId"] + 500,
                    f"{cls} {q} の技能IDが重複 {n}")
            x, z = skill["coords"]
            positions[n] = tenths(x), tenths(z)
            edges.append((ids[skill["parent"]], n))
    return nodes, positions, edges, anchors


def main():
    template = read_json(WORK / "tier2_template.json")
    sequence_path = TREE / "node-id-sequence.json"
    sequence = read_json(sequence_path)
    reserved = set()
    for design in sorted(designs(), key=lambda d: d["firstId"]):
        cls = design["classId"]
        parent = read_json(WORK / (design["parentClass"] + "_design.json"))
        nodes, points, links, anchors = build_tier2(design, template, parent)
        require(not reserved.intersection(points), f"{cls} の予約IDが他職と重複")
        reserved.update(points)
        for n, node in nodes.items():
            path = TREE / "nodes" / f"{n}.json"
            if path.exists():
                existing = read_node(n)
                require(existing["nodeId"] == str(n) and existing.get("unlockCondition") == {"classId": cls}
                        and existing["pointType"] == "CP" and existing["pointCost"] == 1
                        and all(e["type"] == "status" for e in existing["effects"]),
                        f"{n} は {cls} のステータスノードとして更新できない")
        for n in points.keys() - nodes.keys():
            skill = read_node(n)
            require(skill["unlockCondition"] == {"classId": cls}
                    and any(e["type"] == "skill" for e in skill["effects"]), f"{n} の技能参照が不正")
        save_region(nodes, points, links, anchors)
        sequence["lastIssuedNodeId"] = str(max(int(sequence["lastIssuedNodeId"]), max(nodes)))
        write_json(sequence_path, sequence)


if __name__ == "__main__":
    main()
