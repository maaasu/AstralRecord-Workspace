"""保存済みの定義と配置を読み、系統ごとの表示・経路・配分を検証する。"""
from collections import Counter
from decimal import Decimal, ROUND_HALF_UP
from fractions import Fraction
from heapq import heappop, heappush
from itertools import combinations
import re

from astral_common import (
    FILEBASE, ROOT_ID, STRUCTURE, TREE, WORK, check_geometry, distances, edge_pair, effect_totals, format_effects,
    graph, read_json, read_node, report_costs, report_quadrant, require, tenths,
)
from asymmetric_layout import ADVENTURER_RING_ANCHOR, point_seg_dist
from capture_baseline import BASELINE, ROLES, quadrant_nodes
from generate_adventurer import ADVENTURER_ANCHORS, JUST_DODGE_ID, QUADRANTS, SLOTS, build_adventurer
from generate_pp import ARMS, START_RING_IDS, build_pp, build_pp_nodes
from generate_tier2 import build_tier2, designs as tier2_designs, quadrant_ids
from profession import SPECIAL, build, slot_ids
from rebalance import Budget, totals
from rebuild_presets import load_classes


def matches(value, rule, defs):
    """node.v1.schema.json が使う制約を同ファイルから取得する。"""
    if "$ref" in rule:
        return matches(value, defs[rule["$ref"].split("/")[-1]], defs)
    if "oneOf" in rule:
        return sum(matches(value, option, defs) for option in rule["oneOf"]) == 1
    if "const" in rule:
        return value == rule["const"] and type(value) is type(rule["const"])
    if "enum" in rule:
        return value in rule["enum"]
    if rule.get("type") == "array" and not isinstance(value, list):
        return False
    if "allOf" in rule and not all(matches(value, part, defs) for part in rule["allOf"]):
        return False
    if "if" in rule and matches(value, rule["if"], defs) and not matches(value, rule["then"], defs):
        return False
    kind = rule.get("type")
    if kind is None:
        if "contains" in rule:
            count = sum(matches(item, rule["contains"], defs) for item in value)
            return rule.get("minContains", 1) <= count <= rule.get("maxContains", len(value))
        if "maxItems" in rule:
            return isinstance(value, list) and len(value) <= rule["maxItems"]
        if "properties" in rule or "required" in rule:
            kind = "object"
    match kind:
        case "object":
            props = rule.get("properties", {})
            return (isinstance(value, dict) and len(value) >= rule.get("minProperties", 0)
                    and value.keys() >= set(rule.get("required", []))
                    and (rule.get("additionalProperties", True) or value.keys() <= props.keys())
                    and all(matches(value[k], props[k], defs) for k in props.keys() & value.keys()))
        case "array":
            return (isinstance(value, list) and len(value) >= rule.get("minItems", 0)
                    and all(matches(item, rule["items"], defs) for item in value)
                    and (not rule.get("uniqueItems") or len(set(value)) == len(value)))
        case "string":
            return (isinstance(value, str) and rule.get("minLength", 0) <= len(value) <= rule.get("maxLength", len(value))
                    and re.search(rule.get("pattern", ""), value) is not None)
        case "integer":
            return type(value) is int and rule["minimum"] <= value <= rule["maximum"]
        case "number":
            return (type(value) in (int, float) and Decimal(str(value)).is_finite()
                    and value > rule.get("exclusiveMinimum", -float("inf")))
    raise ValueError(f"未対応のスキーマ制約 {rule}")


def load_catalogs():
    source = (FILEBASE / "76.shared.tag/v1.tags.yml").read_text(encoding="utf-8")
    tags = set()
    for tag, entry in re.findall(r"^  - id: (\w+)\s*\n((?:    [^\n]*\n?)+)", source, re.M):
        applies = re.search(r"^    appliesTo: \[([^\]]+)\]", entry, re.M)
        if applies and "SKILLTREE_NODE" in [s.strip() for s in applies[1].split(",")]:
            tags.add(tag)
    source = (FILEBASE / "75.shared.status/v1.status_types.yml").read_text(encoding="utf-8").split("\nstatuses:\n")[1]
    precision = {}
    primary = set()
    for key, entry in re.findall(r"^  - \{ id: (\w+),(.*)\}", source, re.M):
        digits = re.search(r"decimalPlaces: (\d+)", entry)
        precision[key] = int(digits[1]) if digits else 0
        if re.search(r"category: PRIMARY\s*(?:,|$)", entry):
            primary.add(key)
    return tags, precision, primary


def class_parents():
    parents = {}
    for path in (FILEBASE / "20.features.class").glob("*.yml"):
        source = path.read_text(encoding="utf-8")
        cls = re.search(r"^id: (\w+)$", source, re.M)[1]
        block = re.search(r"^unlockClassLevel:\s*\n((?:  [^\n]*\n?)+)", source, re.M)
        parents[cls] = set(re.findall(r"^  - class: (\w+)", block[1], re.M)) if block else set()
    return parents


def ancestors(cls, parents, visiting=frozenset()):
    require(cls in parents and cls not in visiting, f"職業の親参照が不正 {cls}")
    result = {cls}
    for parent in parents[cls]:
        result.update(ancestors(parent, parents, visiting | {cls}))
    return result


def check_region(positions, edges, expected, expected_edges, anchors=()):
    for n, point in expected.items():
        require(positions.get(n) == point, f"設計座標と異なるノード {n}")
    local = set(expected) | set(anchors)
    actual = {e for e in edges if set(e) <= local and set(e).intersection(expected)}
    require(actual == {tuple(sorted(e)) for e in expected_edges}, "領域内または入口の接続が設計と異なる")


def check_pp(nodes, positions, edges, neighbors):
    points, expected = build_pp()
    pp = {n for n, node in nodes.items() if node["pointType"] == "PP"}
    require(pp == points.keys() and len(pp) == 135, "PPノードの集合が異なる")
    require(all(not nodes[n].get("unlockCondition") for n in pp), "PPに解放条件がある")
    require(set(START_RING_IDS) <= pp and all(nodes[n]["pointCost"] == 0 for n in START_RING_IDS),
            "開始リングの0PP構成が不正")
    check_region(positions, edges, points, expected)
    expected_nodes = build_pp_nodes()
    require(expected_nodes.keys() == pp - {ROOT_ID}, "PP生成定義のID集合が異なる")
    for n, definition in expected_nodes.items():
        require(nodes[n] == definition, f"PP {n} の定義が設計と異なる")
    root = nodes[ROOT_ID]
    require(root["name"] == "&dメディテーション" and root["pointCost"] == 0 and not root.get("statusChoice")
            and root["effects"] == [{"type": "skill", "skillId": "adventurer_meditation"}], "rootの効果または費用が異なる")
    _, _, primary = load_catalogs()
    maxima = Counter()
    for n in pp:
        node = nodes[n]
        for effect in node["effects"]:
            if effect.get("status") in primary:
                require(effect["modifierType"] == "FLAT", f"PP {n} の基本能力値に倍率がある")
                maxima[effect["status"]] += effect["value"]
        if choice := node.get("statusChoice"):
            for option in choice["options"]:
                maxima[option["status"]] += choice["value"]
    require(maxima == dict(STRENGTH=25, DEXTERITY=25, INTELLIGENCE=25, VITALITY=25, AGILITY=17, LUCK=17),
            f"PPの基本能力値上限が異なる {maxima}")
    print("PPの基本能力値上限　筋力25、器用さ25、知力25、体力25、敏捷性17、幸運17")
    cost = {ROOT_ID: 0}
    queue = [(0, ROOT_ID)]
    while queue:
        current, n = heappop(queue)
        if cost[n] != current:
            continue
        for other in neighbors[n]:
            if other in pp:
                total = current + nodes[other]["pointCost"]
                if total < cost.get(other, float("inf")):
                    cost[other] = total
                    heappush(queue, (total, other))
    require(sum(nodes[n]["pointCost"] for n in pp) == 132, "全取得PPが132と異なる")
    print(f"PP 全{len(pp)}ノード・全取得 {sum(nodes[n]['pointCost'] for n in pp)}PP")
    for direction, _, free, route_a, route_b, major, outer, first in ARMS:
        end = first + 17
        exit_id = outer[-1]
        ids = [*route_a, *route_b, major, *outer, *range(first, end + 1)]
        chosen = sum("statusChoice" in nodes[n] for n in ids)
        strong = sum("notable" in nodes[n]["tags"] for n in ids)
        fixed = sum("statusChoice" not in nodes[n] and len(nodes[n]["effects"]) == 1 for n in ids)
        require((chosen, fixed, strong) == (16, 14, 2), f"{direction}のPP内訳が設計と異なる")
        require((cost[major], cost[exit_id]) == (5, 11) and 24 <= cost[end] <= 29,
                f"{direction}の最短PPが設計と異なる ({cost[major]}, {cost[exit_id]}, {cost[end]})")
        print(f"PP {direction}　選択{chosen}・固定{fixed}・強{strong}・無料{len(free)}、"
              f"主要 {major} は {cost[major]}PP、出口 {exit_id} は {cost[exit_id]}PP、末端 {end} は {cost[end]}PP")


def check_nodes(nodes, positions):
    schema = read_json(TREE / "schemas/node.v1.schema.json")
    tags, precision, primary = load_catalogs()
    choice_statuses = schema["$defs"]["statusChoiceOption"]["properties"]["status"]["enum"]
    require(set(choice_statuses) == primary, "選択候補のスキーマが共有PRIMARYカタログと不一致")
    classes = {}
    for n, node in nodes.items():
        require(matches(node, schema, schema["$defs"]) and node["nodeId"] == str(n), f"{n} がノードスキーマと不整合")
        require(set(node["tags"]) <= tags, f"{n} に未対応のタグ")
        cls = node.get("unlockCondition", {}).get("classId")
        classes[n] = cls
        if cls:
            require(node["pointType"] == "CP" and node["pointCost"] == 1, f"{n} の職業コストが不正")
        x, z = positions[n]
        r_sq = x * x + z * z
        require(145 ** 2 <= r_sq <= 775 ** 2, f"{n} が非対称クラスター円盤の有効半径(14.5..77.5)外")
        for effect in node["effects"]:
            if effect["type"] == "status":
                key = effect["status"]
                require(key in precision, f"{n} に未知のステータス {key}")
                value = Decimal(str(effect["value"]))
                unit = Decimal(1).scaleb(-precision[key])
                require(value == value.quantize(unit), f"{n} の {key} が表示精度の単位外")
                if value > 0:
                    require(value.quantize(unit, rounding=ROUND_HALF_UP) > 0, f"{n} の {key} が+0表示")
    return classes


def check_lineages(positions, edges, neighbors, classes, parents):
    entrances = {tuple(sorted((ADVENTURER_RING_ANCHOR[q], first))) for q, (first, _, _) in QUADRANTS.items()}
    for a, b in edges:
        ax, az = positions[a]
        bx, bz = positions[b]
        require(point_seg_dist(0, 0, ax / 10, az / 10, bx / 10, bz / 10) >= 14.5,
                f"{a}–{b} が中央聖域(r<14.5)へ侵入")
        if bool(classes[a]) != bool(classes[b]):
            require(tuple(sorted((a, b))) in entrances, f"{a}–{b} が正規の開始リング入口以外でPPと職業を接続")
    lineages = {c: ancestors(c, parents) for c in set(classes.values()) - {None}}
    leaves = [c for c in lineages if not any(c in family - {child} for child, family in lineages.items())]
    for cls in sorted(leaves):
        visible = {n: point for n, point in positions.items() if classes[n] in lineages[cls] | {None, "adventurer"}}
        links = [(a, b) for a, b in edges if a in visible and b in visible]
        require(distances(ROOT_ID, neighbors, visible).keys() == visible.keys(), f"{cls} に可視経路の途切れ")
        minimum = check_geometry(visible, links)
        print(f"{cls}　{len(visible)}ノード・{len(links)}接続、最小距離 {minimum:.4f} ブロック")


ADVENTURER_EFFECT_MINIMA = {
    "NORMAL_ATTACK_DAMAGE_INCREASE": Fraction(1, 5),
    "ACCURACY": Fraction(1, 5),
    "CRITICAL_RATE": Fraction(1, 5),
    "SKILL_DAMAGE_INCREASE": Fraction(1, 5),
    "MAX_HEALTH": Fraction(3),
    "MAX_MANA": Fraction(3),
    "MAX_ENERGY": Fraction(2),
}


def check_allocation(nodes, budget, precision):
    reference = read_json(BASELINE)
    baseline_minima = {s: Fraction(str(v)) for s, v in reference["minimumPositive"].items()}
    adventurer_minima = baseline_minima | ADVENTURER_EFFECT_MINIMA
    allowed = {tuple(keys) for keys in reference["smallCombinations"]}
    combinations_used = Counter()
    counts = Counter()
    issues, exceptions = [], []
    for cls, quadrant, ids in quadrant_nodes():
        minima = adventurer_minima if cls == "adventurer" else baseline_minima
        small_max = Counter()
        small_count = 0
        specials = []
        for n in ids:
            node = nodes[n]
            effects = node["effects"]
            positive = {e["status"]: Fraction(str(e["value"])) for e in effects if e["value"] > 0}
            require(positive and all(e["type"] == "status" for e in effects), f"{n} に正のステータス効果がない")
            for e in effects:
                stat, value = e["status"], Fraction(str(e["value"]))
                # 正の実例がない代償は、表示精度と負の象限合計で検査する。
                if not value or abs(value) < minima.get(stat, 0):
                    counts["minimum"] += 1
                    issues.append(f"{cls} {quadrant} {n} {stat} {float(value):g} が最小値未満")
            if ROLES.isdisjoint(node["tags"]):
                counts["small"] += 1
                small_count = max(small_count, len(positive))
                for stat, value in positive.items():
                    small_max[stat] = max(small_max[stat], value)
                if len(effects) > 1:
                    combo = tuple(sorted(e["status"] for e in effects))
                    combinations_used[combo] += 1
                    if combo not in allowed:
                        issues.append(f"{cls} {quadrant} {n} に基準外の複合効果 {combo}")
            else:
                counts["special"] += 1
                specials.append((n, positive))
        for n, positive in specials:
            # 正の効果数が多いか、共通の能力で小ノードの最大値を超えるか。
            # 象限内に同じ能力の小ノードがなければ、調整前の最小値と比較する。
            if len(positive) <= small_count and not any(
                    v > max(small_max[s], minima.get(s, 0)) for s, v in positive.items()):
                issues.append(f"{cls} {quadrant} {n} の主要・キーストーン・道標が小ノード相当")
        for sign, actual in totals(nodes[n] for n in ids).items():
            for stat in sorted(actual.keys() | budget.baseline[cls][quadrant][sign].keys()):
                digits = precision[stat]
                target = budget.target(cls, quadrant, sign, stat, digits)
                # 効果の最小値より細かい目標は配れないため、最小値の半分までの差を許容する。
                tolerance = max(abs(target) / 20, Fraction(1, 10 ** digits), minima.get(stat, 0) / 2)
                delta = actual[stat] - target
                if abs(delta) <= tolerance:
                    continue
                message = (f"{cls} {quadrant} {stat} {sign} 目標 {float(target):g}、"
                           f"実際 {float(actual[stat]):g}、差 {float(delta):+g}、許容幅 {float(tolerance):g}")
                if (stat in {"MAX_HEALTH", "MAX_MANA", "MAX_ENERGY"} and sign == "positive"
                        and 0 < delta <= target / 10):
                    exceptions.append(message)
                else:
                    issues.append(message)
    print(f"CP小ノード {counts['small']} 個、主要・キーストーン・道標 {counts['special']} 個、"
          f"効果の最小値違反 {counts['minimum']} 件")
    print("複合小ノード " + ("、".join(f"{' + '.join(k)} {v}個" for k, v in sorted(combinations_used.items())) or "0個"))
    print(f"最大HP・最大MP・最大ENGの+10%例外 {len(exceptions)} 件")
    for message in exceptions:
        print(message)
    for message in issues:
        print(message)
    require(not issues, f"CP配分の不一致 {len(issues)} 件")


def check_adventurer(nodes, positions, edges, neighbors, classes):
    definitions, points, links = build_adventurer()
    check_region(positions, edges, points, links, ADVENTURER_ANCHORS)
    require(all(nodes[n] == node for n, node in definitions.items()) and classes[JUST_DODGE_ID] == "adventurer",
            "冒険者の定義が設計と異なる")
    for q, (first, _, _) in QUADRANTS.items():
        ids = {s: first + i for i, (s, _) in enumerate(SLOTS)}
        report_quadrant("冒険者 " + q, nodes, set(ids.values()) - {ids["K"]}, ids["K"])
        costs = report_costs(q, ADVENTURER_RING_ANCHOR[q], neighbors, set(ids.values()),
                             {s: ids[s] for s in ("N1", "W2L", "W2H", "K", "G3L", "G3H")})
        require([costs[s] for s in ("N1", "K", "G3L", "G3H")] == [4, 8, 9, 9], "冒険者の到達コストが不正")


def check_professions(nodes, positions, edges, neighbors, classes, parents):
    first_tier = {
        "swordsman": (2661, {1202, 1203, 1204, 1352, 1361}),
        "hunter": (2901, {1282, 1283, 1284, 1353, 1355}),
        "mage": (3141, {1347, 1348, 1349, 1351, 1354}),
    }
    template = read_json(WORK / "swordsman_design.json")
    slots_by_class = {}
    for cls in first_tier:
        design = read_json(WORK / f"{cls}_design.json")
        definitions, points, links, anchors = build(cls, design)
        if cls in first_tier:
            first, skill_ids = first_tier[cls]
            require(definitions.keys() == set(range(first, first + 240)) and points.keys() - definitions.keys() == skill_ids,
                    f"{cls} の240個のIDか技能IDが異なる")
            for key in ("slotOrder", "quadrantCoords", "quadrantEdges"):
                require(design[key] == template[key], f"{cls} のひな形 {key} が異なる")
            for i, q in enumerate(QUADRANTS):
                layout = design["quadrants"][q]
                require(layout["firstId"] == first + 60*i and len(design["slotOrder"]) == 60
                        and layout["adventurerGate"] == template["quadrants"][q]["adventurerGate"],
                        f"{cls} {q} の範囲または冒険者道標が異なる")
        check_region(positions, edges, points, links, anchors)
        require(set(points) == {n for n in nodes if classes[n] == cls}, f"{cls} の所属ノード集合が不正")
        require(all(nodes[n] == node for n, node in definitions.items()), f"{cls} の定義が設計と異なる")
        slots_by_class[cls] = {}
        for q, layout in design["quadrants"].items():
            ids = slot_ids(design, layout)
            for s, n in ids.items():
                slots_by_class[cls][q, s] = positions[n]
            skills = layout["skills"]
            require(all(any(e["type"] == "skill" for e in nodes[ids[s]]["effects"]) for s in skills), f"{cls} の技能が不正")
            targets = {s: n for s, n in ids.items() if s in SPECIAL or s in skills}
            report_quadrant(cls + " " + q, nodes, {ids[s] for s in design["slotOrder"] if s != "KY"}, ids["KY"])
            for gate, n in layout["adventurerGate"].items():
                report_costs(f"{cls} {q} {gate}", int(n), neighbors, set(ids.values()), targets)
    require(first_tier.keys() <= slots_by_class.keys(), "初級職の設計ファイル不足")
    for a, b in combinations(slots_by_class, 2):
        if parents[a] & parents[b]:
            left, right = slots_by_class[a], slots_by_class[b]
            require(all(left[k] == right[k] for k in left.keys() & right.keys()), f"兄弟職 {a}・{b} のスロット座標が異なる")
    shield = {c: effect_totals(nodes, [n for n in nodes if classes[n] == c])["SHIELD_BREAK"]
              for c in ("hunter", "swordsman")}
    require(4 * shield["hunter"] <= shield["swordsman"], "ハンターの破盾がソードマンの1/4を超過")
    print(f"シールド破壊　ハンター {shield['hunter']:+g}、ソードマン {shield['swordsman']:+g}")


def check_tier2_template(template):
    slots = template["slotOrder"]
    notable, keys, gates = (template[k] for k in ("notable", "keystone", "gateway"))
    require(len(set(slots)) == len(slots) == 125, "二次職ひな形の125スロットが不正")
    require([len(notable), len(keys), len(gates)] == [10, 2, 2]
            and len(set(notable + keys + gates)) == 14, "二次職の役割数が不正")
    require(template["entrances"] == {"GL2": "EL", "GH2": "EH"}, "二次職の入口が不正")
    require(template["quadrants"].keys() == QUADRANTS.keys(), "二次職ひな形の4象限が不足")
    for q, q_tpl in template["quadrants"].items():
        require(set(slots) == q_tpl["coords"].keys(), f"二次職ひな形 {q} の125スロット座標が不正")
        q_edges = [tuple(e) for e in q_tpl["edges"]]
        require(len(q_edges) >= len(slots) + 6, f"二次職ひな形 {q} のクラスター構造(ループ)が不足")
        for a, b in q_edges:
            require(a in q_tpl["coords"] and b in q_tpl["coords"], f"二次職ひな形 {q} の接続先が不正 {a}-{b}")
        for slot, (x, z) in q_tpl["coords"].items():
            r2 = x * x + z * z
            require(55.0 ** 2 <= r2 <= 77.5 ** 2, f"{q}:{slot} が二次職の範囲外")


def check_tier2_costs(cls, q, template, ids, skills, parent_ids, neighbors, nodes):
    notable, keys, gates = (template[k] for k in ("notable", "keystone", "gateway"))
    targets = {s: ids[s] for s in notable + keys + gates}
    targets.update({s: int(s) for s in skills})
    allowed = set(ids.values()) | {int(s) for s in skills}
    active = set()
    for s in skills:
        skill_id, = [e["skillId"] for e in nodes[int(s)]["effects"] if e["type"] == "skill"]
        source = (FILEBASE / f"30.features.skill/v1.{skill_id}.yml").read_text(encoding="utf-8")
        if not re.search(r"^passive\s*:", source, re.M):
            active.add(s)

    early = []
    for gate in template["entrances"]:
        costs = report_costs(f"{cls} {q} {gate}", parent_ids[gate], neighbors, allowed, targets)
        require(6 <= min(costs[s] for s in notable) <= 9
                and all(18 <= costs[s] <= 32 for s in keys)
                and all(16 <= costs[s] <= 36 for s in gates), f"{cls} {q} {gate} の到達CPが範囲外")
        for s in skills:
            require(costs[s] <= 30, f"{s} が30CPを超過")
            if s in active and costs[s] <= 4:
                early.append(f"{q}/{gate}/{s}={costs[s]}CP")
    return early


def tier2_main_stats():
    source = (FILEBASE.parent / "00_docs/20_ゲームデザイン設計書/data/class_stat_remake.yml").read_text(encoding="utf-8")
    return dict(re.findall(r"^  (\w+):\n    mainStats: \[(STRENGTH|DEXTERITY|INTELLIGENCE)\]$", source, re.M))


def check_tier2_budget(cls, q, main, nodes, ids, budget):
    totals = Counter()
    for n in ids.values():
        for effect in nodes[n]["effects"]:
            totals[effect["status"]] += Decimal(str(effect["value"]))
    for stat in {"STRENGTH", "DEXTERITY", "INTELLIGENCE"} - {main}:
        require(totals[stat] == 0, f"{cls} {q} の主能力外 {stat} が {totals[stat]}")
    for stat, limit in [(main, Decimal("21.67")), ("ATTACK_SPEED", 20), ("MOVEMENT_SPEED", 15)]:
        limit = Fraction(limit) * budget.factor(cls, stat)
        require(totals[stat] <= limit, f"{cls} {q} の {stat} が上限 {limit} を超過")
    print(f"{cls} {q} 全125個　{main} {totals[main]:+g}、攻撃速度 {totals['ATTACK_SPEED']:+g}、"
          f"移動速度 {totals['MOVEMENT_SPEED']:+g}")


def check_tier2(nodes, positions, edges, neighbors, classes, parents, budget):
    template = read_json(WORK / "tier2_template.json")
    check_tier2_template(template)
    keys, gates = template["keystone"], template["gateway"]
    expected = {"paladin": (3381, set(range(1522, 1535)) | set(range(2433, 2437))),
                "swordmaster": (3881, set(range(2402, 2419))),
                "sharpshooter": (4381, {2240, 2241, 2242, 2255, 2257, 2258, 2438, 2443, 2444, 2446}),
                "phantom_archer": (4881, {2256, 2259, *range(2419, 2433), 2540}),
                "wizard": (5381, {*range(2260, 2268), *range(2449, 2458)}),
                "archmage": (5881, {2389, *range(2391, 2396), *range(2458, 2468)})}
    main_stats = tier2_main_stats()
    designs = {d["classId"]: d for d in tier2_designs()}
    require(expected.keys() <= designs.keys(), "指定二次職の設計不足")
    old_points = [point for n, point in positions.items() if classes[n] not in designs]
    # 技能の前提を外す設計変更を、生成結果との照合とは独立に検出する。
    skill_parents = {
        (2240, 2438), (2241, 2443), (2242, 2444), (2257, 2446), (2260, 2449),
        (2260, 2453), (2260, 2454), (2261, 2455), (2261, 2457), (2262, 2456),
        (2263, 2450), (2263, 2452), (2267, 2451), (2389, 2458), (2392, 2462),
        (2393, 2460), (2403, 2415),
    }
    reference = {}
    for cls, design in designs.items():
        require(cls in main_stats, f"{cls} の単一の主能力を職業設計から取得できない")
        parent = design["parentClass"]
        require(parents[cls] == {parent}, f"{cls} の親職がマスターと不一致")
        parent_design = read_json(WORK / (parent + "_design.json"))
        definitions, points, local_edges, anchors = build_tier2(design, template, parent_design)
        skills = points.keys() - definitions.keys()
        if cls in expected:
            first, skill_ids = expected[cls]
            require(definitions.keys() == set(range(first, first + 500)) and skills == skill_ids,
                    f"{cls} の予約ID・既存技能IDが不正")
        require(points.keys() == {n for n in nodes if classes[n] == cls}
                and all(nodes[n] == definition for n, definition in definitions.items()), f"{cls} の定義不一致")
        incident = {e for e in edges if e[0] in points or e[1] in points}
        require(incident == {tuple(sorted(e)) for e in local_edges}, f"{cls} に設計外の接続")
        check_region(positions, edges, points, local_edges, anchors)
        prerequisites = {(int(p["parent"]), int(s)) for q in design["quadrants"].values()
                         for s, p in q["skills"].items() if p["parent"] in q["skills"]}
        require(prerequisites == {(a, b) for a, b in skill_parents if b in skills},
                f"{cls} の技能間前提が不一致")
        for parent_skill, child in prerequisites:
            require(neighbors[child] == [parent_skill], f"{child} が親技能の終端でない")
        for q, layout in design["quadrants"].items():
            ids = quadrant_ids(design, template, q)
            for s, n in ids.items():
                point = positions[n]
                require(point == reference.setdefault((q, s), point), f"{cls} {q} {s} の共通座標が不一致")
                require(all((point[0]-x)**2 + (point[1]-z)**2 >= 20**2 for x, z in old_points),
                        f"{cls} {q} {s} が既存領域から2ブロック未満")
                roles = set(nodes[n]["tags"]) & {"notable", "keystone", "gateway"}
                role = {k for k in ("notable", "keystone", "gateway") if s in template[k]}
                require(roles == role, f"{n} の役割タグが不正")
            for s in gates + keys:
                require(len(neighbors[ids[s]]) == 1, f"{q} {s} が終端になっていない")
            for s in keys:
                values = [e["value"] for e in nodes[ids[s]]["effects"]]
                require(min(values) < 0 < max(values), f"{q} {s} の長所・短所が不足")
            check_tier2_budget(cls, q, main_stats[cls], nodes, ids, budget)
            regular = [n for s, n in ids.items() if s not in keys]
            print(f"| {cls} {q} | " + " | ".join(format_effects(effect_totals(nodes, group))
                  for group in [regular, *([ids[s]] for s in keys)]) + " |")
            parent_ids = slot_ids(parent_design, parent_design["quadrants"][q])
            early = check_tier2_costs(cls, q, template, ids, layout["skills"], parent_ids, neighbors, nodes)
            require(early, f"{cls} {q} に4CP以内の能動技能がない")
            print(f"{cls} の早期能動技能 " + "、".join(early))


def main():
    structure = read_json(STRUCTURE)
    require((structure["structureId"], structure["name"], structure["rootNodeId"]) ==
            ("astral", "スキルツリー", str(ROOT_ID)), "構造の識別情報が異なる")
    positions = {int(p["nodeId"]): (tenths(p["x"]), tenths(p["z"])) for p in structure["nodes"]}
    require(len(positions) == len(structure["nodes"]), "配置IDが重複")
    require(all(p["y"] == 0 for p in structure["nodes"])
            and positions[ROOT_ID][0] ** 2 + positions[ROOT_ID][1] ** 2 >= 145 ** 2,
            "開始リング位置または高さが不正")
    edges = [edge_pair(e) for e in structure["edges"]]
    neighbors = graph(positions, edges)
    require(distances(ROOT_ID, neighbors, positions).keys() == positions.keys(), "rootから未到達のノードがある")
    nodes = {n: read_node(n) for n in positions}
    require(set(nodes) == {int(p.stem) for p in (TREE / "nodes").glob("*.json")}, "未配置のノード定義がある")
    high_water = int(read_json(TREE / "node-id-sequence.json")["lastIssuedNodeId"])
    require(high_water >= max(nodes), "採番の高水位が配置IDを下回る")
    classes = check_nodes(nodes, positions)
    print(f"スキルツリー　全体 {len(nodes)}ノード・{len(edges)}接続")
    parents = class_parents()
    _, precision, primary = load_catalogs()
    budget = Budget(nodes, load_classes(), primary)
    require(budget.baseline.keys() == set(classes.values()) - {None}
            and all(q.keys() == QUADRANTS.keys() for q in budget.baseline.values()), "基準値の職業・象限が不一致")
    for cls, factors in budget.f.items():
        print(f"{cls} k={budget.k[cls]} ({float(budget.k[cls]):.6f})、"
              + "、".join(f"{s}={float(f):.2f}" for s, f in sorted(factors.items())) + "、その他=1.00")
    check_lineages(positions, edges, neighbors, classes, parents)
    check_pp(nodes, positions, edges, neighbors)
    check_adventurer(nodes, positions, edges, neighbors, classes)
    check_professions(nodes, positions, edges, neighbors, classes, parents)
    check_tier2(nodes, positions, edges, neighbors, classes, parents, budget)
    check_allocation(nodes, budget, precision)


if __name__ == "__main__":
    main()
