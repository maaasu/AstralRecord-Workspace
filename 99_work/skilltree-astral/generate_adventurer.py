from astral_common import ROOT_ID, make_node, save_region


JUST_DODGE_ID = 1350

# 座標は交差・距離判定のため 0.1 ブロックを 1 とする整数で保持する。
QUADRANTS = {
    "NW": (2541, -1, -1),
    "NE": (2571, +1, -1),
    "SW": (2601, -1, +1),
    "SE": (2631, +1, +1),
}

# スロット、正規座標 (u, v)、NW / NE / SW / SE のパッケージ。
SLOTS = (
    ("E", (27, 27), ("STR", "DEX", "INT", "VIT")),
    ("A1", (49, 28), ("HP", "HP", "HP", "STR")),
    ("B1", (68, 35), ("VIT", "VIT", "VIT", "DEX")),
    ("A2", (29, 49), ("ATK", "ATK", "MP", "INT")),
    ("B2", (35, 68), ("STR", "DEX", "INT", "HP")),
    ("N1", (64, 64), ("N1", "N1", "N1", "N1")),
    ("D1", (78, 78), ("NADMG", "ACC", "SKDMG", "RES")),
    ("D2", (92, 92), ("NADMG", "ACC", "SKDMG", "RES")),
    ("D3", (106, 106), ("NADMG", "ACC", "SKDMG", "RES")),
    ("K", (122, 122), ("K", "K", "K", "K")),
    ("C1L", (91, 35), ("VIT", "ENG", "MPR", "DEF")),
    ("W0L", (113, 47), ("DEF", "AGI", "MDEF", "STR")),
    ("W1L", (131, 36), ("HP", "ENG", "MP", "MDEF")),
    ("W2L", (148, 50), ("N2", "N2", "N2", "N2")),
    ("W3L", (139, 69), ("DEF", "VIT", "MDEF", "STR")),
    ("W4L", (118, 68), ("VIT", "HP", "VIT", "AGI")),
    ("ML", (105, 80), ("STR", "DEX", "INT", "DEX")),
    ("G1L", (153, 32), ("MDEF", "DEF", "DEF", "ENG")),
    ("G2L", (175, 32), ("MDEF", "DEF", "DEF", "ENG")),
    ("G3L", (197, 33), ("G", "G", "G", "G")),
    ("C1H", (35, 91), ("AGI", "ATK", "ATK", "INT")),
    ("W0H", (47, 113), ("STR", "DEX", "INT", "DEX")),
    ("W1H", (36, 131), ("AGI", "ATK", "MDEF", "INT")),
    ("W2H", (50, 148), ("N3", "N3", "N3", "N3")),
    ("W3H", (69, 139), ("AGI", "MDEF", "VIT", "AGI")),
    ("W4H", (68, 118), ("ENG", "MDEF", "HP", "AGI")),
    ("MH", (80, 105), ("ENG", "MP", "AGI", "ATK")),
    ("G1H", (32, 153), ("MP", "MP", "ENG", "MP")),
    ("G2H", (32, 175), ("MP", "MP", "ENG", "MP")),
    ("G3H", (33, 197), ("G", "G", "G", "G")),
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

# 表示名、アイコン、タグ、FLAT 効果。
SMALL_PACKAGES = {
    "STR": ("&d紅蓮の星脈", "BLAZE_POWDER", ("status", "primary", "strength", "ember"), (("STRENGTH", 1),)),
    "DEX": ("&d銀矢の星脈", "ARROW", ("status", "primary", "dexterity"), (("DEXTERITY", 1),)),
    "INT": ("&d星詠みの星脈", "ENCHANTED_BOOK", ("status", "primary", "intelligence", "astral"), (("INTELLIGENCE", 1),)),
    "VIT": ("&d大樹の星脈", "OAK_SAPLING", ("status", "primary", "durability"), (("VITALITY", 1),)),
    "AGI": ("&d風渡りの星脈", "FEATHER", ("status", "primary", "agility", "wind"), (("AGILITY", 1),)),
    "ATK": ("&d暁刃の星脈", "IRON_SWORD", ("status", "offense"), (("ATTACK", 1),)),
    "DEF": ("&d玄岩の星脈", "OBSIDIAN", ("status", "defense", "durability", "stone"), (("DEFENSE", 1),)),
    "MDEF": ("&d星衣の星脈", "ENCHANTED_GOLDEN_APPLE", ("status", "defense", "astral"), (("MAGIC_DEFENSE", 1),)),
    "HP": ("&d灯火の星脈", "HEART_OF_THE_SEA", ("status", "resource", "health", "starlight"), (("MAX_HEALTH", 10),)),
    "MP": ("&d蒼泉の星脈", "AMETHYST_SHARD", ("status", "resource", "mana", "azure"), (("MAX_MANA", 10),)),
    "ENG": ("&d蒼穹の星脈", "ENDER_PEARL", ("status", "resource", "energy"), (("MAX_ENERGY", 5),)),
    "MPR": ("&d還流の星脈", "PRISMARINE_CRYSTALS", ("status", "resource", "mana", "azure"), (("MP_REGEN", 1),)),
    "ACC": ("&d明鏡の星環", "SPYGLASS", ("status", "offense", "agility"), (("ACCURACY", 0.5),)),
    "NADMG": ("&d剛撃の星脈", "STONE_SWORD", ("status", "offense", "strength"),
              (("NORMAL_ATTACK_DAMAGE_INCREASE", 0.5),)),
    "SKDMG": ("&d術理の星脈", "BOOK", ("status", "offense", "intelligence", "astral"),
              (("SKILL_DAMAGE_INCREASE", 0.5),)),
    "RES": ("&d三元の星脈", "PRISMARINE_SHARD", ("status", "defense", "element"),
            (("FIRE_RESISTANCE", 0.5), ("ICE_RESISTANCE", 0.5), ("LIGHTNING_RESISTANCE", 0.5))),
}

QUADRANT_PACKAGES = {
    "NW": {
        "N1": ("剛腕", "IRON_AXE", ("strength", "offense"),
               (("STRENGTH", 2), ("ATTACK", 1))),
        "N2": ("不動の構え", "SHIELD", ("strength", "defense", "durability"),
               (("MAX_HEALTH", 10), ("DEFENSE", 1), ("KNOCKBACK_RESISTANCE", 3))),
        "N3": ("重撃", "NETHERITE_SWORD", ("strength", "offense"),
               (("NORMAL_ATTACK_DAMAGE_INCREASE", 1.5), ("SHIELD_BREAK", 1))),
        "K": ("渾身", "NETHERITE_AXE", ("strength", "offense"),
              (("NORMAL_ATTACK_DAMAGE_INCREASE", 4), ("SHIELD_BREAK", 2), ("ATTACK_SPEED", -5))),
        "G": ("剛剣の道標", "LODESTONE", ("strength", "offense", "energy"),
              (("ATTACK", 1), ("MAX_ENERGY", 5))),
    },
    "NE": {
        "N1": ("鷹の目", "SPYGLASS", ("dexterity", "accuracy"),
               (("DEXTERITY", 2), ("ACCURACY", 1))),
        "N2": ("軽業", "PHANTOM_MEMBRANE", ("agility", "wind", "energy"),
               (("AGILITY", 2), ("ENERGY_REGEN", 1))),
        "N3": ("速射", "CROSSBOW", ("dexterity", "wind", "offense", "energy"),
               (("NORMAL_ATTACK_DAMAGE_INCREASE", 1), ("ENERGY_COST_REDUCTION", 1))),
        "K": ("一点集中", "SPECTRAL_ARROW", ("dexterity", "accuracy", "offense"),
              (("ACCURACY", 3), ("CRITICAL_RATE", 2), ("MAX_HEALTH", -15))),
        "G": ("疾風の道標", "RECOVERY_COMPASS", ("agility", "wind", "energy"),
              (("AGILITY", 1), ("MAX_ENERGY", 5))),
    },
    "SW": {
        "N1": ("叡智", "KNOWLEDGE_BOOK", ("intelligence", "astral", "mana"),
               (("INTELLIGENCE", 2), ("MAX_MANA", 10))),
        "N2": ("魔力循環", "CONDUIT", ("astral", "mana"),
               (("MP_REGEN", 1), ("MANA_COST_REDUCTION", 1), ("SUPPORT_POWER", 1))),
        "N3": ("術式強化", "WRITABLE_BOOK", ("intelligence", "astral", "offense"),
               (("SKILL_DAMAGE_INCREASE", 1.5), ("CAST_TIME_REDUCTION", 1))),
        "K": ("星詠みの代償", "DRAGON_BREATH", ("intelligence", "astral", "mana"),
              (("SKILL_DAMAGE_INCREASE", 3), ("MAX_MANA", 30), ("MAX_HEALTH", -20))),
        "G": ("星詠みの道標", "LECTERN", ("astral", "mana", "offense"),
              (("ATTACK", 1), ("MAX_MANA", 5))),
    },
    "SE": {
        "N1": ("頑健", "GOLDEN_APPLE", ("durability", "health"),
               (("VITALITY", 2), ("MAX_HEALTH", 10), ("HP_REGEN", 1))),
        "N2": ("鉄壁", "NETHERITE_CHESTPLATE", ("durability", "defense"),
               (("DEFENSE", 2), ("MAGIC_DEFENSE", 2))),
        "N3": ("星の加護", "TOTEM_OF_UNDYING", ("durability", "defense", "element"),
               (("FIRE_RESISTANCE", 1.5), ("ICE_RESISTANCE", 1.5),
                ("LIGHTNING_RESISTANCE", 1.5), ("NONE_RESISTANCE", 1))),
        "K": ("不屈", "RESPAWN_ANCHOR", ("durability", "defense", "health"),
              (("DAMAGE_REDUCTION_RATE", 3), ("MAX_HEALTH", 20), ("FINAL_DAMAGE_MULTIPLIER", -3))),
        "G": ("大樹の道標", "BELL", ("durability", "health", "offense"),
              (("ATTACK", 1), ("MAX_HEALTH", 5))),
    },
}

PACKAGE_TYPES = {
    "N1": ("&6", "notable"),
    "N2": ("&6", "notable"),
    "N3": ("&6", "notable"),
    "K": ("&c", "keystone"),
    "G": ("&b", "gateway"),
}


def build_packages():
    packages = {}
    for quadrant, definitions in QUADRANT_PACKAGES.items():
        packages[quadrant] = dict(SMALL_PACKAGES)
        for key, (name, icon, tags, values) in definitions.items():
            prefix, kind = PACKAGE_TYPES[key]
            packages[quadrant][key] = (prefix + name, icon, ("status", kind, *tags), values)
    return packages


def build_adventurer():
    packages = build_packages()
    nodes = {}
    positions = {ROOT_ID: (0, 0), JUST_DODGE_ID: (169, -60)}
    edges = []
    for column, (quadrant, (first_id, sx, sz)) in enumerate(QUADRANTS.items()):
        slot_ids = {"root": ROOT_ID}
        for offset, (slot, (u, v), assignments) in enumerate(SLOTS):
            node_id = first_id + offset
            slot_ids[slot] = node_id
            positions[node_id] = (sx * u, sz * v)
            name, icon, tags, values = packages[quadrant][assignments[column]]
            nodes[node_id] = make_node(node_id, "adventurer", (name, icon, tags), dict(values))

        edges.extend((slot_ids[a], slot_ids[b]) for path in PATHS for a, b in zip(path, path[1:]))
        if quadrant == "NE":
            edges.append((JUST_DODGE_ID, slot_ids["W2L"]))

    return nodes, positions, edges


def main():
    nodes, positions, edges = build_adventurer()
    save_region(nodes, positions, edges, {ROOT_ID})


if __name__ == "__main__":
    main()
