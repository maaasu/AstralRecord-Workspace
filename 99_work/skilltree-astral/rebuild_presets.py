"""スキルツリーの経路設計から進行プリセットの購入ノードと技能使用許可を再計算する。"""
import argparse
from collections import Counter, deque
from functools import cache
import re

from astral_common import FILEBASE, ROOT_ID, STRUCTURE, WORK, distances, edge_pair, graph, read_json, read_node, require
from rebalance import earned_class_points, initial_points

PRESETS = FILEBASE / "90.shared.progression_preset"
BINDING = re.compile(r'^      - \{slot: (\d+), skill: "skill:(\w+)"[^\n]*\}', re.M)


def field(text, name, default=None):
    match = re.search(rf"^{name}: *([^\n]*)", text, re.M)
    return match[1].strip() if match else default


def block(text, name):
    match = re.search(rf"^{name}:[^\n]*(?:\n[ \t]+[^\n]*)*", text, re.M)
    return match[0] if match else ""


def load_classes():
    result = {}
    for path in (FILEBASE / "20.features.class").glob("v1.*.yml"):
        text = path.read_text(encoding="utf-8")
        parents = re.findall(r"- class: (\w+)\n    level: (\d+)", block(text, "unlockClassLevel"))
        result[field(text, "id")] = (int(field(text, "maxLevel")), parents,
                                     set(re.findall(r"skill:(\w+)", block(text, "usableSkills"))))
    return result


def budgets(classes, cls, level, class_level):
    initial_pp, _ = initial_points()
    result = {"PP": level - 1 + initial_pp}

    def collect(current, value):
        maximum, parents, _ = classes[current]
        require(1 <= value <= maximum, f"{current} の職業Lv{value}が範囲外")
        points = earned_class_points(current, value)
        if result.get(current, -1) >= points:
            return
        result[current] = points
        for parent, required in parents:
            collect(parent, int(required))

    collect(cls, class_level)
    return result


@cache
def skill(skill_id):
    text = (FILEBASE / "30.features.skill" / f"v1.{skill_id}.yml").read_text(encoding="utf-8")
    slots = re.findall(r"level:\s*(\d+),\s*slots:\s*(\d+)", block(text, "sigilSlotsByLevel"))
    return (field(text, "passive") is not None, int(field(text, "requiredLevel", 1)),
            int(field(text, "maxLevel", 1)), "bindRequired: false" in block(text, "passive"),
            [(int(level), int(count)) for level, count in slots],
            set(re.findall(r"\b\d{2}[a-z]\d{5}\b", block(text, "allowedSigilIds"))),
            set(re.findall(r"[\w]+", block(text, "tags"))))


@cache
def book_skills(item_id):
    path, = (FILEBASE / "10.features.item/20.equipment").rglob(f"v1.{item_id}.*.yml")
    text = path.read_text(encoding="utf-8")
    definition = block(text, "equipment")
    require(re.search(r"(?m)^  slot: SKILLBOOK$", definition), f"{item_id} は技能書ではない")
    section = re.search(r"(?m)^  usableSkills:[^\n]*(?:\n    [^\n]*)*", definition)
    return set(re.findall(r"skill:(\w+)", section[0])) if section else set()


def path_from(starts, targets, neighbors, allowed):
    """複数の購入済み地点から最短の追加経路を選ぶ。職業領域は全て1CP。"""
    previous = dict.fromkeys(sorted(starts))
    queue = deque(previous)
    while queue:
        node = queue.popleft()
        if node in targets:
            path = []
            while previous[node] is not None:
                path.append(node)
                node = previous[node]
            return list(reversed(path))
        for other in neighbors[node]:
            if other in allowed and other not in previous:
                previous[other] = node
                queue.append(other)
    return []


class Tree:
    def __init__(self):
        structure = read_json(STRUCTURE)
        self.position = {int(p["nodeId"]): (p["x"], p["z"]) for p in structure["nodes"]}
        self.nodes = {n: read_node(n) for n in self.position}
        self.neighbors = graph(self.nodes, [edge_pair(e) for e in structure["edges"]])
        for adjacent in self.neighbors.values():
            adjacent.sort()
        self.grants = {n: {e["skillId"].removeprefix("skill:") for e in node["effects"] if e["type"] == "skill"}
                       for n, node in self.nodes.items()}

    def pool(self, n, cls):
        node = self.nodes[n]
        return "PP" if node["pointType"] == "PP" else node.get("unlockCondition", {}).get("classId", cls)

    def quadrant(self, n):
        x, z = self.position[n]
        return ("N" if z < 0 else "S") + ("W" if x < 0 else "E")

    def pp_order(self, directions):
        def rank(n):
            x, z = self.position[n]
            arm = ("E" if x > 0 else "W") if abs(x) > abs(z) else ("S" if z > 0 else "N")
            return (self.nodes[n]["pointCost"] > 0, (directions + "NESW").index(arm), abs(x) + abs(z), n)
        return sorted((n for n in self.nodes if self.nodes[n]["pointType"] == "PP"), key=rank)

    def cp_order(self, cls, route, pools):
        eligible = {n for n in self.nodes if self.nodes[n]["pointType"] == "CP" and self.pool(n, cls) in pools}
        region = {n for n in eligible if self.quadrant(n) == route["quadrant"]}
        adventurer = {n for n in region if self.pool(n, cls) == "adventurer"}
        order = [ROOT_ID]
        if cls != "adventurer":
            entry = route["entrance"]
            path = path_from(order, {entry}, self.neighbors, adventurer)
            require(path and len(path) <= pools["adventurer"], f"{cls}: 冒険者道標の予算・経路を再設計してください")
            order.extend(path)

        # 後の行で必要になる技能への投資も、余剰ポイントの配分より先に行う。
        for target in route["skills"]:
            candidates = {n for n in region if target in self.grants[n]}
            if candidates:
                order.extend(path_from(order, candidates, self.neighbors, region))
        # 代替に使える技能までの経路を先に買い、残りを同じ象限で埋める。
        skills = {n for n in region if self.grants[n]} - set(order)
        while skills:
            path = path_from(order, skills, self.neighbors, region)
            if not path:
                break
            order.extend(path)
            skills.difference_update(path)
        reached = set(order)
        # 初期CPで対象象限を取り切れる場合は、接続順に他象限へ進む。
        for allowed in (region, eligible):
            for n in order:
                for other in self.neighbors[n]:
                    if other in allowed and other not in reached:
                        reached.add(other)
                        order.append(other)
        return order

    def allocate(self, cls, level, previous, limits, order):
        owned = set(previous)
        spent = Counter()
        for n in owned:
            spent[self.pool(n, cls)] += self.nodes[n]["pointCost"]
        # 別の入口を後で購入すると、先に見送った職業ノードも到達可能になる。
        previous_count = -1
        while len(owned) != previous_count:
            previous_count = len(owned)
            for n in order:
                if n in owned:
                    continue
                node = self.nodes[n]
                pool = self.pool(n, cls)
                if (node.get("unlockCondition", {}).get("playerLevel", 0) <= level
                        and spent[pool] + node["pointCost"] <= limits[pool]
                        and (n == ROOT_ID or any(other in owned for other in self.neighbors[n]))):
                    owned.add(n)
                    spent[pool] += node["pointCost"]
        return owned

    def verify(self, cls, level, selected, limits, previous):
        require(ROOT_ID in selected and previous <= selected, "rootまたは前行のノードが欠けている")
        require(set(distances(ROOT_ID, self.neighbors, selected)) == selected, "未接続の購入ノード")
        spent = Counter()
        for n in selected:
            node = self.nodes[n]
            condition = node.get("unlockCondition", {})
            require(condition.get("classId", cls) in limits and condition.get("playerLevel", 0) <= level,
                    f"{n} の解放条件を満たさない")
            spent[self.pool(n, cls)] += node["pointCost"]
        require(all(value <= limits[pool] for pool, value in spent.items()), "購入ポイント超過")
        for n in {b for a in selected for b in self.neighbors[a]} - selected:
            node = self.nodes[n]
            pool = self.pool(n, cls)
            if pool in limits and node.get("unlockCondition", {}).get("playerLevel", 0) <= level:
                require(node["pointCost"] > limits[pool] - spent[pool], f"{n} の購入に使える残高がある")
        return spent


def compatible(candidate, passive, level, binding):
    kind, required, maximum, bind_free, slots, allowed, _ = skill(candidate)
    rank_match = re.search(r"skillLevel: (\d+)", binding)
    rank = int(rank_match[1]) if rank_match else 1
    attachments = re.findall(r'slot: (\d+), item: "item:(\w+)"', binding)
    capacity = max((count for threshold, count in slots if threshold <= rank), default=0)
    return (kind == passive and required <= level and rank <= maximum
            and not (bind_free and (rank > 1 or attachments))
            and all(int(index) <= capacity and item in allowed for index, item in attachments))


def assign(row, level, permitted, changes):
    """使用可能な元の枠を確保し、同じ能動・受動種別で技能タグの近い候補を割り当てる。"""
    matches = list(BINDING.finditer(row))
    assigned = {}
    unresolved = []
    for passive in (False, True):
        rows = [m for m in matches if ("    passives:" in row[:m.start()]) == passive]
        taken = set()
        for m in rows:
            if m[2] in permitted and compatible(m[2], passive, level, m[0]):
                taken.add(m[2])
                assigned[m.start()] = m[2]
        candidates = {}
        for m in rows:
            if m.start() not in assigned:
                choices = [s for s in permitted - taken if compatible(s, passive, level, m[0])]
                tags = skill(m[2])[-1]
                candidates[m.start()] = sorted(choices, key=lambda s: (
                    -len(tags & skill(s)[-1]), s.split("_")[0] != m[2].split("_")[0], s))
        # 増加路で競合を解き、代替が少ない枠や1番枠を不用意に失わない。
        owners = {}
        def place(index, seen):
            for s in candidates[index]:
                if s in seen:
                    continue
                seen.add(s)
                if s not in owners or place(owners[s], seen):
                    owners[s] = index
                    return True
            return False
        for m in rows:
            if m.start() in candidates and not place(m.start(), set()):
                unresolved.append((level, "passives" if passive else "skills", int(m[1]), m[2]))
        assigned.update((index, s) for s, index in owners.items())
    for m in reversed(matches):
        new = assigned.get(m.start())
        if new and new != m[2]:
            section = "passives" if "    passives:" in row[:m.start()] else "skills"
            changes.append((level, section, int(m[1]), m[2], new))
            row = row[:m.start(2)] + new + row[m.end(2):]
    return row, unresolved


def rebuild(text, route, tree, classes):
    header, *rows = re.split(r"(?=^  - level: )", text, flags=re.M)
    cls = field(header, "classId")
    owned = set()
    changes, missing, output = [], [], [header]
    previous_level = 0
    for row in rows:
        level = int(re.match(r"  - level: (\d+)", row)[1])
        require(level > previous_level and (previous_level or level == 1), "レベル順が不正")
        limits = budgets(classes, cls, level, int(re.search(r"^    classLevel: (\d+)", row, re.M)[1]))
        if not previous_level:
            order = [ROOT_ID, *tree.pp_order(route["pp"]), *tree.cp_order(cls, route, limits)]
        previous_level = level
        selected = tree.allocate(cls, level, owned, limits, order)
        tree.verify(cls, level, selected, limits, owned)
        owned = selected
        node_list = ", ".join(map(str, sorted(owned)))
        row, changed = re.subn(r"(?m)^(    nodes: )\[[^\]\n]*\]", rf"\g<1>[{node_list}]", row)
        require(changed == 1, "nodes 行の形式が異なる")
        permitted = classes[cls][2].union(*(tree.grants[n] for n in owned))
        for book in re.findall(r'slot: SKILLBOOK, item: "item:(\w+)"', row):
            permitted.update(book_skills(book))
        row, unavailable = assign(row, level, permitted, changes)
        if not unavailable:
            for passive in (False, True):
                bindings = [m for m in BINDING.finditer(row) if ("    passives:" in row[:m.start()]) == passive]
                slots = {int(m[1]) for m in bindings}
                require(len(slots) == len(bindings) == len({m[2] for m in bindings}), "技能または枠が重複")
                empty_active = re.search(r"(?m)^    skills:[ \t]*\[[ \t]*\][ \t]*(?:#[^\n]*)?$", row)
                require(passive or 1 in slots or empty_active, "アクションリング1番が空")
                for binding in bindings:
                    require(binding[2] in permitted and compatible(binding[2], passive, level, binding[0]),
                            f"Lv{level} の技能 {binding[2]} が使用条件を満たさない")
        output.append(row)
        missing.extend(unavailable)
    require(rows, "レベル行がない")
    return "".join(output), changes, missing


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="書き込まず生成結果と現物を比較")
    args = parser.parse_args()
    routes = read_json(WORK / "preset_routes.json")
    files = sorted(PRESETS.glob("v1.*.yml"))
    require({p.name[3:-4] for p in files} == routes.keys(), "経路設計とプリセットの一覧が不一致")
    tree, classes = Tree(), load_classes()
    blocked = dirty = rows = 0
    for path in files:
        data = path.read_bytes()
        text = data.decode("utf-8").replace("\r\n", "\n")
        result, changes, missing = rebuild(text, routes[field(text, "id")], tree, classes)
        if missing:
            blocked += 1
            print(path.name, "代替不足", missing)
            continue
        rows += result.count("  - level: ")
        dirty += result != text
        if result != text and not args.check:
            path.write_bytes(result.encode("utf-8"))
        for change in changes:
            print(path.name, *change)
    print(f"検証成功 {len(files)-blocked}/{len(files)}件、{rows}行、生成差分 {dirty}件")
    raise SystemExit(1 if blocked or (args.check and dirty) else 0)


if __name__ == "__main__":
    main()
