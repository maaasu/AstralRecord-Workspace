"""既存の4本のPP軸の配置と、新しいPPノード定義を生成する。"""
from astral_common import ROOT_ID, TREE, write_json

# 方角、外向き単位ベクトル、無料列、小円の2経路、主要、外周7個、直線の先頭。
ARMS = (
    ("北", (0, -1), [1049], [1056, 1057, 1058], [1059, 1074, 1075], 1084, list(range(1495, 1502)), 2468),
    ("東", (1, 0), [1050, 1052], [1060, 1061, 1062], [1063, 1072, 1073], 1081, [1502, 1503, 1504, 1511, 1512, 1513, 1514], 2486),
    ("南", (0, 1), [1055], [1064, 1065, 1066], [1067, 1076, 1077], 1082, list(range(1515, 1522)), 2504),
    ("西", (-1, 0), [1048, 1054], [1068, 1069, 1070], [1071, 1078, 1079], 1083, list(range(1488, 1495)), 2522),
)


PRIMARY = {
    "STRENGTH": ("パワー", "BLAZE_POWDER", ("strength", "ember")),
    "DEXTERITY": ("テクニック", "ARROW", ("dexterity",)),
    "INTELLIGENCE": ("マインド", "ENCHANTED_BOOK", ("intelligence", "astral")),
    "VITALITY": ("タフネス", "OAK_SAPLING", ("durability",)),
    "AGILITY": ("アジリティ", "FEATHER", ("agility", "wind")),
    "LUCK": ("ラック", "GOLD_NUGGET", ("luck",)),
}

FREE = {
    1049: "STRENGTH", 1050: "DEXTERITY", 1052: "AGILITY",
    1055: "VITALITY", 1048: "INTELLIGENCE", 1054: "LUCK",
}

CHOICES = {
    "北": ("STRENGTH", ("VITALITY", "RED_DYE"), ("AGILITY", "ORANGE_DYE")),
    "東": ("DEXTERITY", ("AGILITY", "LIME_DYE"), ("STRENGTH", "GREEN_DYE")),
    "南": ("VITALITY", ("INTELLIGENCE", "BROWN_DYE"), ("LUCK", "YELLOW_DYE")),
    "西": ("INTELLIGENCE", ("DEXTERITY", "CYAN_DYE"), ("LUCK", "PURPLE_DYE")),
}

FIXED = {
    "北": (
        ("ATTACK", 1, "アタック", "IRON_SWORD", ("offense",)),
        ("NORMAL_ATTACK_DAMAGE_INCREASE", 0.5, "ノーマルダメージ", "STONE_SWORD", ("offense", "strength")),
        ("SKILL_DAMAGE_INCREASE", 0.5, "スキルダメージ", "BOOK", ("offense", "intelligence", "astral")),
        ("ACCURACY", 0.5, "エイム", "SPYGLASS", ("offense", "agility")),
    ),
    "東": (
        ("MAX_ENERGY", 5, "エナジーII", "ENDER_PEARL", ("resource", "energy")),
        ("ENERGY_REGEN", 1, "エナジーリジェネ", "BAMBOO", ("energy",)),
        ("ENERGY_COST_REDUCTION", 0.2, "エナジーセーブ", "BAMBOO", ("resource", "energy")),
        ("COOLDOWN_REDUCTION", 0.2, "クールダウン", "CLOCK", ("resource",)),
    ),
    "南": (
        ("MAX_HEALTH", 10, "ライフII", "HEART_OF_THE_SEA", ("resource", "health", "starlight")),
        ("DEFENSE", 1, "ガード", "OBSIDIAN", ("defense", "durability", "stone")),
        ("MAGIC_DEFENSE", 1, "魔法ガード", "ENCHANTED_GOLDEN_APPLE", ("defense", "astral")),
        ("KNOCKBACK_RESISTANCE", 1, "ノックバックガード", "IRON_BOOTS", ("defense", "durability")),
    ),
    "西": (
        ("MAX_MANA", 10, "マナII", "AMETHYST_SHARD", ("resource", "mana", "azure")),
        ("MP_REGEN", 1, "マナリジェネ", "PRISMARINE_CRYSTALS", ("resource", "mana", "azure")),
        ("MANA_COST_REDUCTION", 0.2, "マナセーブ", "INK_SAC", ("resource", "mana")),
        ("CAST_TIME_REDUCTION", 0.2, "クイックキャスト", "WRITABLE_BOOK", ("intelligence", "mana")),
    ),
}

STRONG = {
    1084: ("狙撃の心得", "FLETCHING_TABLE", ("accuracy", "offense"),
           {"ACCURACY": 3, "NORMAL_ATTACK_DAMAGE_INCREASE": 2}),
    1081: ("詠唱の心得", "ENCHANTING_TABLE", ("astral", "mana"),
           {"CAST_TIME_REDUCTION": 2, "MANA_COST_REDUCTION": 2, "MAX_MANA": 20}),
    1082: ("前衛の心得", "HEAVY_CORE", ("shield", "durability", "health"),
           {"SHIELD_BREAK": 1, "KNOCKBACK_RESISTANCE": 5, "MAX_HEALTH": 20}),
    1083: ("守護の心得", "NETHERITE_HELMET", ("defense", "health", "astral"),
           {"MAGIC_DEFENSE": 4, "HP_REGEN": 1, "SUPPORT_POWER": 2}),
    1501: ("頑丈の心得", "DIAMOND_BLOCK", ("health", "defense", "durability"),
           {"MAX_HEALTH": 30, "DEFENSE": 2}),
    1514: ("闘志の心得", "GOLDEN_HORSE_ARMOR", ("offense", "energy"),
           {"NORMAL_ATTACK_DAMAGE_INCREASE": 2, "MAX_ENERGY": 10}),
    1521: ("魔力の心得", "COPPER_BULB", ("astral", "mana", "offense"),
           {"SKILL_DAMAGE_INCREASE": 2, "MP_REGEN": 1}),
    1494: ("集中の心得", "SUNFLOWER", ("accuracy", "energy"),
           {"ACCURACY": 2, "ENERGY_REGEN": 1}),
}


def pp_node(node_id, name, icon, tags, values, cost=1):
    return {
        "$schema": "../schemas/node.v1.schema.json", "schemaVersion": 1,
        "nodeId": str(node_id), "name": name, "icon": icon, "tags": list(tags),
        "pointType": "PP", "pointCost": cost,
        "effects": [{"type": "status", "status": status, "modifierType": "FLAT", "value": value}
                    for status, value in values.items()],
    }


def choice_node(node_id, primary, alternative):
    secondary, icon = alternative
    statuses = (primary, secondary)
    name = "&d" + "／".join(PRIMARY[status][0] for status in statuses)
    tags = ("status", "primary", *(PRIMARY[status][2][0] for status in statuses))
    node = pp_node(node_id, name, icon, tags, {})
    node["statusChoice"] = {
        "modifierType": "FLAT", "value": 1,
        "options": [{"status": status, "icon": PRIMARY[status][1]} for status in statuses],
    }
    return node


def build_pp_nodes():
    nodes = {}
    for node_id, status in FREE.items():
        name, icon, tags = PRIMARY[status]
        nodes[node_id] = pp_node(node_id, "&d" + name, icon, ("status", "primary", *tags), {status: 1}, 0)

    for direction, _, _, route_a, route_b, major, outer, first in ARMS:
        primary, choice_x, choice_y = CHOICES[direction]
        intro, intro_fixed, fork, left, join, right, exit_id = outer
        choice_ids = [(route_a[0], choice_x), (route_a[2], choice_y), (route_b[0], choice_y),
                      (route_b[2], choice_x), (intro, choice_x), (fork, choice_y), (join, choice_y)]
        choice_ids += [(first + i, choice_x if i % 4 == 0 else choice_y) for i in range(0, 18, 2)]
        for node_id, alternative in choice_ids:
            nodes[node_id] = choice_node(node_id, primary, alternative)

        fixed_ids = [route_a[1], route_b[1], intro_fixed, left, right, *range(first + 1, first + 18, 2)]
        fixed_cycle = FIXED[direction]
        for index, node_id in enumerate(fixed_ids):
            # 左右は同じ効果。直線は小円2枠・外周3枠を数えた次から始める。
            cycle_index = index - 1 if node_id == right else index
            status, value, name, icon, tags = fixed_cycle[cycle_index % len(fixed_cycle)]
            nodes[node_id] = pp_node(node_id, "&d" + name, icon, ("status", *tags), {status: value})

        for node_id, cost in [(major, 2), (exit_id, 1)]:
            name, icon, tags, values = STRONG[node_id]
            nodes[node_id] = pp_node(node_id, "&6" + name, icon, ("status", "notable", *tags), values, cost)
    return nodes


def build_pp():
    positions, edges = {}, []
    for direction, (dx, dz), free, left, right, major, outer, first in ARMS:
        def place(n, step, side=0):
            positions[n] = (dx * step * 20 - dz * side, dz * step * 20 + dx * side)

        for step, n in enumerate(free, 1):
            place(n, step)
        edges.extend(zip([ROOT_ID, *free], free))
        for path, side in [(left, -10), (right, 10)]:
            for step, n in enumerate(path, len(free) + 1):
                place(n, step, side)
            edges.extend(zip([free[-1], *path], [*path, major]))
        step = len(free) + 4
        place(major, step)
        for n, (advance, side) in zip(outer, [(1, 0), (2, 0), (3, 0), (4, -10), (5, 0), (4, 10), (6, 0)], strict=True):
            place(n, step + advance, side)
        tail = range(first, first + 18)
        for offset, n in enumerate(tail, 7):
            place(n, step + offset)
        a, b, fork, left_tip, join, right_tip, end = outer
        edges.extend([(major, a), (a, b), (b, fork), (fork, left_tip), (fork, right_tip),
                      (left_tip, join), (right_tip, join), (join, end)])
        edges.extend(zip([end, *tail], tail))
    return positions, edges


if __name__ == "__main__":
    nodes = build_pp_nodes()
    for node_id, node in nodes.items():
        write_json(TREE / "nodes" / f"{node_id}.json", node)
    print(f"PPノード {len(nodes)}個を生成")
