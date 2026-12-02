"""Draw equipment silhouettes and their two unavailable states on the GUI grid."""

from gui_menu_icon_art import (
    Canvas, INK, Pixel, SIZE, STEEL, STEEL_LIGHT, STEEL_SHADE, TRANSPARENT,
    equipment as chestplate,
)
from gui_weapon_category_icon_art import WEAPON_CATEGORY_DRAWINGS


def sword(canvas: Canvas) -> None:
    canvas.polygon(((6, 29), (3, 26), (12, 17), (16, 20)), STEEL_SHADE)
    canvas.polygon(((6, 27), (5, 25), (12, 18), (14, 20)), STEEL)
    canvas.polygon(((8, 16), (21, 5), (29, 3), (27, 11), (16, 23)), STEEL)
    canvas.polygon(((8, 16), (21, 5), (29, 3), (13, 20)), STEEL_LIGHT)
    canvas.polygon(((6, 11), (8, 12), (22, 24), (20, 27), (4, 14)), STEEL_SHADE)
    canvas.polygon(((6, 11), (8, 12), (22, 24), (20, 25), (4, 13)), STEEL_LIGHT)


def spear(canvas: Canvas) -> None:
    canvas.polygon(((7, 28), (19, 10), (21, 11), (9, 30)), STEEL_SHADE)
    canvas.polygon(((7, 28), (19, 10), (20, 11), (8, 29)), STEEL_LIGHT)
    canvas.polygon(((17, 12), (19, 6), (26, 3), (25, 10), (20, 14)), STEEL)
    canvas.polygon(((17, 12), (19, 6), (26, 3), (20, 12)), STEEL_LIGHT)


def bow(canvas: Canvas) -> None:
    canvas.polygon(((12, 5), (14, 5), (14, 11), (6, 24), (5, 27), (3, 27),
                    (4, 23), (12, 10)), STEEL_LIGHT)
    canvas.polygon(((12, 4), (20, 4), (26, 8), (28, 13), (27, 18), (22, 24),
                    (15, 27), (5, 29), (3, 26), (13, 24), (19, 21), (23, 17),
                    (24, 13), (22, 9), (18, 7), (12, 7)), STEEL)
    canvas.polygon(((12, 4), (20, 4), (26, 8), (28, 13), (25, 13), (23, 9),
                    (18, 6), (12, 6)), STEEL_LIGHT)
    canvas.polygon(((24, 13), (28, 13), (27, 18), (23, 22), (20, 20), (23, 17)), STEEL_SHADE)


def fishing_rod(canvas: Canvas) -> None:
    canvas.polygon(((3, 26), (13, 14), (16, 16), (7, 30)), STEEL_SHADE)
    canvas.polygon(((8, 23), (15, 12), (21, 6), (25, 3), (28, 4), (27, 6),
                    (23, 8), (17, 15), (10, 25)), STEEL_LIGHT)
    canvas.rectangle(25, 5, 27, 14, STEEL)
    canvas.ellipse(9, 16, 16, 24, STEEL)
    canvas.rectangle(11, 18, 14, 22, STEEL_LIGHT)
    canvas.ellipse(23, 12, 29, 18, STEEL_LIGHT)
    canvas.rectangle(24, 15, 28, 17, STEEL_SHADE)


def pickaxe(canvas: Canvas) -> None:
    canvas.polygon(((4, 27), (19, 9), (23, 12), (8, 30)), STEEL_SHADE)
    canvas.polygon(((4, 27), (19, 9), (21, 10), (6, 28)), STEEL)
    canvas.polygon(((5, 8), (12, 4), (20, 4), (26, 8), (29, 13), (29, 18),
                    (25, 13), (18, 10), (11, 9)), STEEL)
    canvas.polygon(((5, 8), (12, 4), (20, 4), (26, 8), (29, 13), (23, 9), (13, 7)), STEEL_LIGHT)


def axe(canvas: Canvas) -> None:
    canvas.polygon(((4, 27), (16, 9), (20, 12), (8, 30)), STEEL_SHADE)
    canvas.polygon(((4, 27), (16, 9), (18, 10), (6, 28)), STEEL)
    canvas.polygon(((12, 7), (17, 4), (21, 5), (25, 2), (29, 7), (30, 13),
                    (28, 19), (24, 22), (20, 17), (17, 15), (13, 13)), STEEL)
    canvas.polygon(((21, 5), (25, 2), (29, 7), (30, 13), (28, 19), (24, 22),
                    (25, 16), (26, 11), (24, 7)), STEEL_LIGHT)
    canvas.polygon(((12, 7), (17, 4), (19, 5), (15, 8), (16, 12), (13, 13)), STEEL_SHADE)


def hoe(canvas: Canvas) -> None:
    canvas.polygon(((6, 27), (12, 7), (16, 7), (10, 29)), STEEL_SHADE)
    canvas.polygon(((6, 27), (12, 7), (14, 7), (8, 28)), STEEL)
    canvas.polygon(((10, 5), (26, 5), (29, 7), (29, 11), (24, 11), (24, 9),
                    (10, 9)), STEEL_LIGHT)
    canvas.rectangle(12, 7, 29, 9, STEEL)


def helmet(canvas: Canvas) -> None:
    canvas.polygon(((4, 22), (4, 12), (8, 7), (14, 4), (20, 4), (26, 8),
                    (28, 12), (28, 22), (22, 24), (19, 17), (12, 17), (9, 24)), STEEL_SHADE)
    canvas.polygon(((5, 20), (5, 12), (9, 7), (14, 5), (20, 5), (25, 8),
                    (27, 12), (27, 16), (10, 16), (9, 20)), STEEL)
    canvas.polygon(((7, 13), (9, 9), (14, 6), (19, 6), (22, 8), (14, 8),
                    (10, 13)), STEEL_LIGHT)
    canvas.rectangle(7, 14, 25, 16, STEEL_LIGHT)


def leggings(canvas: Canvas) -> None:
    canvas.polygon(((6, 5), (24, 5), (25, 12), (24, 27), (17, 27), (16, 15),
                    (14, 15), (13, 29), (5, 29), (5, 14)), STEEL_SHADE)
    canvas.polygon(((7, 6), (23, 6), (23, 12), (17, 14), (13, 14), (12, 26),
                    (7, 27), (6, 14)), STEEL)
    canvas.rectangle(7, 7, 23, 10, STEEL_LIGHT)
    canvas.rectangle(14, 7, 18, 11, STEEL_SHADE)
    canvas.rectangle(8, 15, 11, 24, STEEL_LIGHT)
    canvas.rectangle(19, 13, 22, 23, STEEL)


def boots(canvas: Canvas) -> None:
    canvas.polygon(((17, 5), (26, 5), (25, 16), (28, 18), (27, 22), (15, 22),
                    (14, 19)), STEEL_SHADE)
    canvas.rectangle(17, 6, 25, 9, STEEL_LIGHT)
    canvas.polygon(((8, 9), (17, 10), (16, 20), (21, 22), (22, 27), (18, 29),
                    (3, 29), (3, 24), (7, 21)), STEEL_SHADE)
    canvas.polygon(((8, 11), (15, 12), (14, 21), (20, 23), (21, 26), (4, 26),
                    (5, 24), (9, 22)), STEEL)
    canvas.rectangle(8, 11, 16, 14, STEEL_LIGHT)
    canvas.rectangle(5, 25, 15, 27, STEEL_LIGHT)


def amulet(canvas: Canvas) -> None:
    canvas.polygon(((5, 5), (9, 5), (13, 13), (16, 15), (20, 11), (23, 5),
                    (27, 5), (24, 12), (19, 17), (13, 18), (8, 13)), STEEL)
    canvas.polygon(((13, 14), (19, 14), (23, 20), (19, 26), (15, 28),
                    (10, 25), (8, 20)), STEEL_SHADE)
    canvas.polygon(((14, 16), (19, 17), (20, 21), (17, 25), (12, 24), (11, 19)), STEEL_LIGHT)
    canvas.polygon(((17, 17), (19, 18), (20, 21), (17, 25), (13, 25)), STEEL)


def charm(canvas: Canvas) -> None:
    canvas.ellipse(17, 3, 28, 14, STEEL)
    canvas.ellipse(20, 6, 25, 11, TRANSPARENT)
    canvas.polygon(((19, 11), (22, 14), (18, 19), (16, 25), (7, 28), (10, 22),
                    (10, 16), (15, 12)), STEEL_SHADE)
    canvas.polygon(((16, 13), (19, 14), (15, 24), (9, 27), (11, 22), (12, 16)), STEEL_LIGHT)
    canvas.rectangle(12, 16, 18, 18, STEEL)


def talisman(canvas: Canvas) -> None:
    canvas.polygon(((11, 4), (23, 8), (25, 13), (20, 26), (16, 28), (5, 24),
                    (4, 20), (8, 7)), STEEL)
    canvas.polygon(((12, 4), (23, 8), (24, 11), (13, 8), (8, 22), (5, 23),
                    (5, 20), (9, 7)), STEEL_LIGHT)
    canvas.polygon(((24, 11), (25, 13), (20, 26), (16, 28), (5, 24), (8, 22),
                    (17, 25), (20, 23)), STEEL_SHADE)
    canvas.polygon(((16, 11), (19, 15), (17, 16), (15, 20), (12, 18),
                    (14, 15), (13, 14)), STEEL_SHADE)
    canvas.ellipse(10, 21, 15, 25, STEEL_LIGHT)


def core(canvas: Canvas) -> None:
    canvas.polygon(((16, 3), (20, 10), (26, 9), (25, 14), (29, 16), (23, 21),
                    (24, 25), (19, 25), (16, 29), (11, 23), (6, 24), (7, 19),
                    (3, 16), (9, 12), (7, 9), (13, 10)), STEEL_SHADE)
    canvas.polygon(((16, 4), (19, 11), (25, 10), (23, 15), (27, 16), (22, 19),
                    (22, 23), (18, 22), (16, 27), (12, 21), (8, 23), (9, 18),
                    (4, 16), (11, 14), (9, 10), (14, 12)), STEEL)
    canvas.polygon(((16, 9), (20, 16), (16, 22), (11, 16)), STEEL_LIGHT)


def relic(canvas: Canvas) -> None:
    canvas.polygon(((5, 27), (5, 22), (8, 21), (8, 9), (13, 4), (20, 4),
                    (25, 9), (25, 21), (28, 22), (28, 27)), STEEL_SHADE)
    canvas.polygon(((8, 21), (8, 10), (13, 5), (20, 5), (24, 9), (24, 21),
                    (20, 21), (20, 12), (17, 9), (14, 12), (14, 21)), STEEL)
    canvas.rectangle(9, 11, 12, 21, STEEL_LIGHT)
    canvas.rectangle(6, 23, 25, 25, STEEL)
    canvas.polygon(((16, 10), (19, 12), (19, 15), (13, 15), (13, 12)), STEEL_LIGHT)


def skillbook(canvas: Canvas) -> None:
    canvas.polygon(((5, 8), (12, 4), (17, 7), (22, 4), (27, 8), (27, 23),
                    (22, 24), (17, 27), (12, 24), (5, 23)), STEEL_SHADE)
    canvas.polygon(((4, 8), (10, 5), (16, 8), (16, 24), (10, 21), (4, 21)), STEEL_LIGHT)
    canvas.polygon(((17, 8), (23, 5), (28, 8), (28, 21), (23, 21),
                    (17, 24)), STEEL)
    canvas.polygon(((6, 10), (10, 9), (14, 11), (14, 13), (10, 11), (6, 12)), STEEL_SHADE)
    canvas.polygon(((6, 15), (10, 14), (14, 16), (14, 18), (10, 16), (6, 17)), STEEL_SHADE)
    canvas.polygon(((19, 11), (24, 9), (26, 10), (26, 12), (24, 11), (19, 13)), STEEL_SHADE)


def special_tool(canvas: Canvas) -> None:
    canvas.polygon(((8, 3), (13, 4), (16, 7), (12, 11), (16, 15), (21, 11),
                    (23, 15), (21, 20), (17, 23), (12, 23), (7, 28), (3, 24),
                    (9, 18), (7, 16), (5, 12), (5, 7)), STEEL_SHADE)
    canvas.polygon(((8, 3), (13, 4), (16, 7), (12, 11), (16, 15), (21, 11),
                    (23, 15), (21, 18), (17, 20), (12, 20), (6, 26), (4, 24),
                    (10, 17), (7, 13), (6, 8)), STEEL)
    canvas.polygon(((8, 3), (13, 4), (15, 6), (10, 6), (8, 9), (9, 13),
                    (7, 13), (6, 8)), STEEL_LIGHT)
    canvas.polygon(((16, 15), (21, 11), (23, 15), (21, 16), (20, 14),
                    (17, 17)), STEEL_LIGHT)


def generic(canvas: Canvas) -> None:
    canvas.polygon(((4, 10), (15, 4), (27, 10), (27, 23), (15, 29), (4, 23)), STEEL_SHADE)
    canvas.polygon(((4, 10), (15, 4), (27, 10), (15, 16)), STEEL_LIGHT)
    canvas.polygon(((5, 12), (14, 17), (14, 27), (5, 22)), STEEL)
    canvas.polygon(((10, 7), (13, 6), (24, 12), (21, 14)), STEEL)
    canvas.polygon(((16, 18), (25, 14), (25, 17), (16, 21)), STEEL)


EQUIPMENT_DRAWINGS = {
    **{role.removeprefix("weapon_category_"): draw for role, draw in WEAPON_CATEGORY_DRAWINGS.items()},
    "sword": sword,
    "spear": spear,
    "bow": bow,
    "fishing_rod": fishing_rod,
    "pickaxe": pickaxe,
    "axe": axe,
    "hoe": hoe,
    "helmet": helmet,
    "chestplate": chestplate,
    "leggings": leggings,
    "boots": boots,
    "amulet": amulet,
    "charm": charm,
    "talisman": talisman,
    "core": core,
    "relic": relic,
    "skillbook": skillbook,
    "special_tool": special_tool,
    "generic": generic,
}

# Draw the status marks on the 16px grid so the shackle and crack stay legible.
BADGES = {
    "unavailable": (
        "..kkk..",
        ".kLLLk.",
        ".kL.Lk.",
        "kLLLLLk",
        "kLlllLk",
        ".kkkkk.",
    ),
    "broken": (
        "..k.kk.",
        ".kRkRk.",
        "kRRkRrk",
        "kRkRRrk",
        ".kRkRk.",
        "..k.kk.",
    ),
}
BADGE_COLORS = {
    "k": INK,
    "L": (222, 208, 164, 255),
    "l": (179, 156, 109, 255),
    "R": (236, 147, 126, 255),
    "r": (184, 104, 90, 255),
}

EQUIPMENT_STATE_ROLES = {
    f"equipment_{state}_{kind}": (state, kind)
    for state in BADGES
    for kind in EQUIPMENT_DRAWINGS
}


def muted(pixel: Pixel) -> Pixel:
    red, green, blue, alpha = pixel
    luma = (54 * red + 183 * green + 19 * blue) // 256
    gray = 72 + 5 * luma // 11
    return gray - 3, gray, gray + 9, alpha


def equipment_state_icon(role: str) -> list[list[Pixel]]:
    state, kind = EQUIPMENT_STATE_ROLES[role]
    canvas = Canvas()
    EQUIPMENT_DRAWINGS[kind](canvas)
    for y in range(SIZE):
        canvas.pixels[y] = [muted(pixel) if pixel[3] else pixel for pixel in canvas.pixels[y]]
    # Leave a transparent border around the item and badge in the slot.
    outlined = canvas.outlined()
    for y, row in enumerate(outlined[1:-1], start=1):
        canvas.pixels[y][1:-1] = row[1:-1]
    badge = BADGES[state]
    left = 2 * (15 - len(badge[0]))
    top = 2 * (15 - len(badge))
    for y, row in enumerate(badge):
        for x, color in enumerate(row):
            if color != ".":
                x0, y0 = left + 2 * x, top + 2 * y
                canvas.rectangle(x0, y0, x0 + 2, y0 + 2, BADGE_COLORS[color])
    return canvas.pixels
