"""Draw the weapon craftsman's nine category symbols on the 32px GUI grid."""

from gui_menu_icon_art import (
    BLUE, BLUE_SHADE, GOLD, GOLD_LIGHT, GOLD_SHADE, LAVENDER,
    LEATHER, LEATHER_LIGHT, LEATHER_SHADE, STEEL, STEEL_LIGHT, STEEL_SHADE,
    TEAL, TEAL_LIGHT, TEAL_SHADE, VIOLET, Canvas, Pixel,
)


def sword(canvas: Canvas) -> None:
    canvas.polygon(((10, 23), (6, 28), (3, 25), (9, 19)), LEATHER)
    canvas.polygon(((10, 17), (22, 5), (28, 4), (27, 10), (15, 22)), STEEL)
    canvas.polygon(((10, 17), (22, 5), (28, 4), (13, 20)), STEEL_LIGHT)
    canvas.polygon(((27, 8), (27, 10), (15, 22), (13, 20)), STEEL_SHADE)
    canvas.polygon(((7, 15), (18, 24), (16, 27), (5, 18)), GOLD_SHADE)
    canvas.polygon(((7, 15), (18, 24), (16, 25), (6, 17)), GOLD)


def hammer(canvas: Canvas) -> None:
    canvas.polygon(((17, 12), (22, 16), (10, 29), (5, 25)), LEATHER_SHADE)
    canvas.polygon(((17, 13), (19, 15), (7, 27), (5, 25)), LEATHER_LIGHT)
    canvas.polygon(((13, 5), (17, 3), (29, 11), (29, 15), (24, 21), (11, 13), (9, 10)), STEEL_SHADE)
    canvas.polygon(((13, 5), (17, 3), (29, 11), (24, 14), (10, 8)), STEEL_LIGHT)
    canvas.polygon(((10, 8), (24, 14), (24, 21), (11, 13), (9, 10)), STEEL)
    canvas.polygon(((16, 6), (19, 7), (16, 15), (13, 14)), GOLD)
    canvas.polygon(((25, 14), (28, 12), (28, 15), (25, 19)), BLUE_SHADE)


def spear(canvas: Canvas) -> None:
    canvas.polygon(((22, 10), (25, 13), (7, 29), (4, 26)), LEATHER_LIGHT)
    canvas.polygon(((24, 12), (25, 13), (7, 29), (6, 28)), LEATHER_SHADE)
    canvas.polygon(((17, 14), (19, 8), (29, 3), (27, 13), (21, 17)), STEEL)
    canvas.polygon(((17, 14), (19, 8), (29, 3), (20, 15)), STEEL_LIGHT)
    canvas.polygon(((18, 13), (22, 17), (19, 19), (15, 15)), GOLD)
    canvas.polygon(((7, 23), (10, 26), (7, 29), (4, 26)), TEAL_SHADE)


def bow(canvas: Canvas) -> None:
    canvas.polygon(((14, 5), (16, 5), (16, 14), (9, 25), (6, 25), (14, 13)), STEEL_LIGHT)
    canvas.polygon(((14, 4), (21, 5), (26, 10), (27, 15), (24, 21), (18, 26),
                    (7, 27), (5, 25), (14, 23), (20, 19), (22, 14), (21, 10), (15, 7)), LEATHER)
    canvas.polygon(((14, 4), (21, 5), (26, 10), (27, 15), (24, 16), (23, 11),
                    (19, 8), (14, 7)), LEATHER_LIGHT)
    canvas.polygon(((21, 13), (27, 15), (25, 19), (20, 17)), GOLD_SHADE)
    canvas.polygon(((6, 14), (10, 12), (11, 14), (24, 14), (24, 11), (30, 15),
                    (24, 18), (24, 16), (11, 16), (10, 18), (6, 17)), TEAL_LIGHT)


def shortbow(canvas: Canvas) -> None:
    canvas.rectangle(5, 12, 27, 14, STEEL_LIGHT)
    canvas.polygon(((3, 10), (7, 8), (10, 11), (10, 15), (13, 19), (19, 19), (22, 15),
                    (22, 11), (25, 8), (29, 10), (26, 12), (27, 17), (22, 23),
                    (16, 25), (10, 23), (5, 17), (6, 12)), GOLD_SHADE)
    canvas.polygon(((3, 10), (7, 8), (10, 11), (10, 15), (13, 19), (19, 19), (22, 15),
                    (22, 11), (25, 8), (29, 10), (25, 11), (25, 16), (20, 22),
                    (12, 22), (7, 16), (7, 11)), GOLD)
    canvas.rectangle(14, 19, 18, 24, LEATHER)


def longbow(canvas: Canvas) -> None:
    canvas.polygon(((9, 4), (11, 3), (11, 27), (9, 29)), STEEL_LIGHT)
    canvas.polygon(((9, 3), (15, 4), (20, 7), (23, 12), (24, 18), (21, 23),
                    (16, 27), (9, 29), (10, 26), (15, 24), (19, 20), (20, 16),
                    (18, 11), (15, 7), (10, 6)), LEATHER_SHADE)
    canvas.polygon(((9, 3), (15, 4), (20, 7), (23, 12), (24, 18), (21, 23),
                    (16, 27), (9, 29), (14, 26), (19, 22), (22, 17), (21, 13),
                    (18, 8), (14, 6), (10, 5)), LEATHER_LIGHT)
    canvas.polygon(((19, 12), (23, 12), (24, 19), (20, 19)), TEAL_SHADE)
    canvas.polygon(((19, 14), (23, 14), (23, 16), (20, 16)), TEAL)


def wand(canvas: Canvas) -> None:
    canvas.polygon(((17, 13), (21, 17), (10, 27), (7, 24)), LEATHER_SHADE)
    canvas.polygon(((17, 13), (19, 15), (8, 25), (7, 24)), LEATHER_LIGHT)
    canvas.polygon(((17, 12), (22, 17), (19, 20), (14, 15)), GOLD)
    canvas.polygon(((17, 13), (19, 7), (25, 5), (26, 11), (22, 16)), VIOLET)
    canvas.polygon(((18, 13), (19, 7), (25, 5), (23, 11)), LAVENDER)
    canvas.polygon(((10, 4), (12, 8), (16, 9), (12, 11), (11, 15), (9, 11),
                    (5, 10), (9, 8)), GOLD_LIGHT)


def staff(canvas: Canvas) -> None:
    canvas.polygon(((15, 13), (20, 14), (17, 27), (15, 29), (12, 28)), LEATHER_SHADE)
    canvas.polygon(((15, 13), (17, 14), (15, 28), (12, 28)), LEATHER_LIGHT)
    canvas.polygon(((9, 8), (12, 6), (13, 12), (18, 16), (22, 12), (24, 6),
                    (27, 8), (25, 16), (20, 20), (15, 20), (10, 15)), GOLD_SHADE)
    canvas.polygon(((9, 8), (12, 6), (13, 12), (18, 16), (22, 12), (24, 6),
                    (26, 7), (24, 14), (19, 19), (16, 19), (11, 14)), GOLD)
    canvas.polygon(((18, 3), (23, 8), (20, 13), (16, 13), (13, 8)), TEAL)
    canvas.polygon(((18, 3), (20, 6), (18, 11), (15, 9), (13, 8)), TEAL_LIGHT)


def offhand(canvas: Canvas) -> None:
    canvas.polygon(((24, 4), (28, 3), (28, 7), (14, 23), (12, 21)), GOLD_LIGHT)
    canvas.polygon(((24, 10), (29, 9), (28, 14), (15, 28), (13, 26)), LEATHER_LIGHT)
    canvas.polygon(((4, 9), (13, 6), (23, 9), (22, 20), (19, 25), (13, 29),
                    (7, 25), (4, 20)), GOLD_SHADE)
    canvas.polygon(((4, 9), (13, 6), (23, 9), (22, 12), (13, 10), (7, 12),
                    (7, 20), (10, 25), (13, 27), (13, 29), (7, 25), (4, 20)), GOLD)
    canvas.polygon(((7, 11), (13, 9), (20, 11), (19, 20), (17, 23), (13, 26), (8, 22)), BLUE_SHADE)
    canvas.polygon(((7, 11), (13, 9), (13, 24), (8, 22)), BLUE)
    canvas.polygon(((13, 12), (16, 16), (13, 20), (10, 16)), GOLD_LIGHT)


WEAPON_CATEGORY_DRAWINGS = {
    "weapon_category_sword": sword,
    "weapon_category_hammer": hammer,
    "weapon_category_spear": spear,
    "weapon_category_bow": bow,
    "weapon_category_shortbow": shortbow,
    "weapon_category_longbow": longbow,
    "weapon_category_wand": wand,
    "weapon_category_staff": staff,
    "weapon_category_offhand": offhand,
}


def weapon_category_icon(role: str) -> list[list[Pixel]]:
    canvas = Canvas()
    WEAPON_CATEGORY_DRAWINGS[role](canvas)
    return canvas.outlined()
