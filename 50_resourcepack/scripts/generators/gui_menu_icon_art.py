"""Draw original high-contrast menu symbols on the 32px distribution grid."""

from __future__ import annotations

from math import ceil


Pixel = tuple[int, int, int, int]
Point = tuple[int, int]
SIZE = 32

TRANSPARENT = (0, 0, 0, 0)
INK = (24, 15, 10, 255)
STEEL_LIGHT = (218, 211, 198, 255)
STEEL = (158, 150, 139, 255)
STEEL_SHADE = (92, 86, 79, 255)
STONE_LIGHT = (176, 168, 158, 255)
STONE = (126, 119, 111, 255)
STONE_SHADE = (78, 72, 67, 255)
BLUE_LIGHT = (138, 178, 208, 255)
BLUE = (72, 112, 148, 255)
BLUE_SHADE = (42, 66, 94, 255)
TEAL_LIGHT = (142, 234, 242, 255)
TEAL = (40, 153, 168, 255)
TEAL_SHADE = (26, 106, 120, 255)
LAVENDER = (172, 134, 196, 255)
VIOLET = (104, 68, 128, 255)
VIOLET_SHADE = (66, 40, 88, 255)
RED_LIGHT = (212, 92, 98, 255)
RED = (158, 42, 53, 255)
RED_SHADE = (88, 20, 28, 255)
EMBER_LIGHT = (246, 174, 96, 255)
EMBER = (208, 110, 48, 255)
EMBER_SHADE = (132, 58, 24, 255)
GOLD_LIGHT = (240, 207, 123, 255)
GOLD = (201, 154, 54, 255)
GOLD_SHADE = (120, 83, 26, 255)
PARCHMENT_LIGHT = (248, 238, 210, 255)
PARCHMENT = (239, 224, 186, 255)
PARCHMENT_SHADE = (191, 166, 120, 255)
LEATHER_LIGHT = (164, 112, 70, 255)
LEATHER = (114, 72, 42, 255)
LEATHER_SHADE = (64, 39, 23, 255)
EMERALD_LIGHT = (150, 222, 142, 255)
EMERALD = (78, 158, 86, 255)
EMERALD_SHADE = (42, 96, 54, 255)


class Canvas:
    def __init__(self) -> None:
        self.pixels = [[TRANSPARENT] * SIZE for _ in range(SIZE)]

    def rectangle(self, left: int, top: int, right: int, bottom: int, color: Pixel) -> None:
        for y in range(top, bottom):
            self.pixels[y][left:right] = [color] * (right - left)

    def ellipse(self, left: int, top: int, right: int, bottom: int, color: Pixel) -> None:
        width = right - left
        height = bottom - top
        for y in range(top, bottom):
            for x in range(left, right):
                dx = (2 * (x - left) + 1 - width) / width
                dy = (2 * (y - top) + 1 - height) / height
                if dx * dx + dy * dy <= 1:
                    self.pixels[y][x] = color

    def polygon(self, points: tuple[Point, ...], color: Pixel) -> None:
        edges = tuple(zip(points, points[1:] + points[:1]))
        for y in range(min(point[1] for point in points), max(point[1] for point in points)):
            scan_y = y + 0.5
            intersections = sorted(
                x1 + (x2 - x1) * (scan_y - y1) / (y2 - y1)
                for (x1, y1), (x2, y2) in edges
                if min(y1, y2) <= scan_y < max(y1, y2)
            )
            for left, right in zip(intersections[::2], intersections[1::2]):
                start, end = ceil(left - 0.5), ceil(right - 0.5)
                self.pixels[y][start:end] = [color] * (end - start)

    def outlined(self) -> list[list[Pixel]]:
        # Two-pixel contour separates the pale artwork from bright slot themes.
        pixels = [[TRANSPARENT] * SIZE for _ in range(SIZE)]
        for y, row in enumerate(self.pixels):
            for x, color in enumerate(row):
                if not color[3]:
                    continue
                for dy in range(-2, 3):
                    for dx in range(-2, 3):
                        if dx * dx + dy * dy <= 4 and 0 <= x + dx < SIZE and 0 <= y + dy < SIZE:
                            pixels[y + dy][x + dx] = INK
        for y, row in enumerate(self.pixels):
            for x, color in enumerate(row):
                if color[3]:
                    pixels[y][x] = color
        return pixels


def equipment(canvas: Canvas) -> None:
    canvas.polygon((
        (9, 6), (13, 6), (16, 10), (19, 6), (23, 6),
        (25, 18), (22, 25), (20, 28), (12, 28), (10, 25), (7, 18),
    ), STEEL_SHADE)
    canvas.polygon(((10, 10), (14, 11), (16, 14), (16, 24), (12, 24), (9, 18)), STEEL_LIGHT)
    canvas.polygon(((16, 14), (18, 11), (22, 10), (23, 18), (20, 24), (16, 24)), STEEL)
    canvas.polygon(((7, 4), (12, 4), (14, 8), (10, 15), (5, 15), (2, 11), (3, 7)), STEEL_SHADE)
    canvas.polygon(((7, 4), (11, 4), (12, 7), (9, 11), (4, 11), (3, 8)), STEEL)
    canvas.polygon(((7, 4), (11, 4), (7, 8), (3, 8)), STEEL_LIGHT)
    canvas.polygon(((20, 4), (25, 4), (29, 7), (30, 11), (27, 15), (22, 15), (18, 8)), STEEL_SHADE)
    canvas.polygon(((21, 4), (25, 4), (28, 7), (27, 11), (23, 11), (20, 7)), STEEL)
    canvas.rectangle(13, 25, 19, 28, GOLD)


def skill(canvas: Canvas) -> None:
    canvas.polygon((
        (16, 3), (25, 3), (27, 6), (21, 13), (27, 13),
        (25, 18), (8, 29), (11, 21), (5, 21), (4, 17),
    ), TEAL_SHADE)
    canvas.polygon(((16, 3), (25, 3), (19, 14), (26, 14),
                    (9, 28), (15, 18), (5, 18)), TEAL)
    canvas.polygon(((16, 3), (21, 3), (13, 15), (18, 15),
                    (9, 27), (13, 18), (5, 18)), TEAL_LIGHT)


def currency(canvas: Canvas) -> None:
    for y in (19, 12, 5):
        canvas.polygon(((3, y), (29, y), (29, y + 5), (24, y + 9),
                        (8, y + 9), (3, y + 5)), GOLD_SHADE)
        canvas.polygon(((3, y + 1), (9, y + 3), (22, y + 3), (21, y + 8),
                        (9, y + 8), (3, y + 5)), GOLD)
        canvas.polygon(((9, y - 2), (23, y - 2), (29, y + 1), (28, y + 4),
                        (23, y + 6), (9, y + 6), (4, y + 4), (3, y + 1)), GOLD_LIGHT)
    canvas.polygon(((12, 5), (21, 5), (24, 7), (20, 9), (12, 9), (8, 7)), GOLD)


def settings(canvas: Canvas) -> None:
    canvas.polygon((
        (12, 3), (20, 3), (20, 7), (22, 8), (25, 5), (28, 8),
        (25, 11), (26, 13), (29, 13), (29, 19), (26, 19), (25, 21),
        (28, 24), (25, 27), (22, 24), (20, 25), (20, 29), (12, 29),
        (12, 25), (10, 24), (7, 27), (4, 24), (7, 21), (6, 19),
        (3, 19), (3, 13), (6, 13), (7, 11), (4, 8), (7, 5),
        (10, 8), (12, 7),
    ), STEEL)
    canvas.polygon((
        (28, 8), (25, 11), (26, 13), (29, 13), (29, 19), (26, 19),
        (25, 21), (28, 24), (25, 27), (22, 24), (20, 25), (20, 29),
        (12, 29), (12, 25), (10, 24), (7, 27), (4, 24), (10, 22),
        (16, 21), (23, 16), (24, 10),
    ), STEEL_SHADE)
    canvas.polygon(((12, 3), (20, 3), (20, 6), (14, 7), (12, 11),
                    (8, 13), (7, 10), (4, 8), (7, 5), (10, 8), (12, 7)), STEEL_LIGHT)
    canvas.ellipse(9, 9, 23, 23, STEEL_SHADE)
    canvas.ellipse(11, 11, 21, 21, INK)


def adventure(canvas: Canvas) -> None:
    canvas.polygon(((11, 3), (21, 3), (27, 8), (29, 13), (29, 20), (24, 27),
                    (20, 29), (12, 29), (5, 24), (3, 20), (3, 11), (8, 5)), GOLD_SHADE)
    canvas.polygon(((11, 3), (21, 3), (27, 8), (28, 18), (24, 24), (19, 27),
                    (11, 27), (5, 23), (3, 19), (3, 11), (8, 5)), GOLD)
    canvas.polygon(((11, 3), (21, 3), (24, 5), (15, 5), (8, 8), (5, 16), (3, 18),
                    (3, 11), (8, 5)), GOLD_LIGHT)
    canvas.polygon(((11, 7), (20, 7), (24, 11), (25, 19), (20, 24), (12, 24),
                    (7, 20), (7, 12)), BLUE_SHADE)
    canvas.polygon(((11, 7), (20, 7), (24, 11), (12, 23), (7, 20), (7, 12)), BLUE)
    canvas.polygon(((22, 9), (19, 19), (11, 23), (13, 13)), INK)
    canvas.polygon(((22, 9), (19, 18), (14, 13)), PARCHMENT)
    canvas.polygon(((14, 15), (18, 19), (11, 23)), RED_LIGHT)


def guide(canvas: Canvas) -> None:
    canvas.polygon(((2, 7), (8, 6), (16, 10), (24, 6), (30, 7), (30, 26),
                    (24, 26), (16, 29), (8, 26), (2, 26)), LEATHER_SHADE)
    canvas.polygon(((3, 6), (8, 5), (15, 8), (15, 26), (8, 23), (3, 24)), PARCHMENT_SHADE)
    canvas.polygon(((3, 6), (8, 5), (13, 7), (13, 22), (8, 20), (3, 21)), PARCHMENT)
    canvas.polygon(((17, 8), (24, 5), (29, 6), (29, 24), (24, 23), (17, 26)), PARCHMENT_SHADE)
    canvas.polygon(((19, 8), (24, 5), (29, 6), (29, 21), (24, 20), (19, 22)), PARCHMENT)
    canvas.polygon(((5, 11), (9, 11), (11, 12), (11, 15), (9, 14), (5, 14)), LEATHER_SHADE)
    canvas.polygon(((21, 12), (24, 11), (27, 11), (27, 14), (24, 14), (21, 15)), LEATHER_SHADE)
    canvas.polygon(((14, 24), (18, 24), (18, 30), (16, 28), (14, 30)), RED)


def quest(canvas: Canvas) -> None:
    canvas.polygon(((8, 3), (24, 3), (24, 29), (16, 23), (8, 29)), RED_SHADE)
    canvas.polygon(((8, 3), (21, 3), (21, 25), (16, 22), (8, 28)), RED)
    canvas.polygon(((8, 3), (21, 3), (21, 6), (11, 6), (11, 25), (8, 28)), RED_LIGHT)
    canvas.rectangle(14, 8, 18, 15, PARCHMENT)
    canvas.rectangle(14, 17, 18, 21, PARCHMENT)


def party(canvas: Canvas) -> None:
    canvas.polygon(((19, 6), (25, 4), (28, 7), (28, 12), (26, 15), (20, 15), (18, 12)), BLUE_SHADE)
    canvas.polygon(((19, 6), (25, 4), (28, 7), (25, 9), (25, 13), (19, 13)), BLUE_LIGHT)
    canvas.rectangle(20, 9, 25, 13, PARCHMENT)
    canvas.polygon(((18, 20), (21, 17), (26, 17), (29, 20), (29, 26), (18, 26)), BLUE_SHADE)
    canvas.polygon(((18, 20), (21, 17), (26, 17), (26, 24), (18, 24)), BLUE)
    canvas.polygon(((6, 7), (12, 5), (16, 8), (16, 14), (13, 17), (7, 17), (5, 14), (5, 9)), VIOLET)
    canvas.polygon(((6, 7), (12, 5), (15, 8), (12, 10), (12, 15), (5, 14), (5, 9)), LAVENDER)
    canvas.rectangle(7, 10, 13, 14, PARCHMENT)
    canvas.polygon(((3, 22), (7, 19), (13, 19), (17, 22), (17, 28), (3, 28)), VIOLET)
    canvas.polygon(((3, 22), (7, 19), (13, 19), (14, 25), (3, 25)), LAVENDER)


def players(canvas: Canvas) -> None:
    canvas.polygon(((7, 3), (22, 3), (27, 7), (27, 26), (24, 29), (6, 29),
                    (4, 26), (4, 6)), BLUE_SHADE)
    canvas.polygon(((8, 5), (22, 5), (25, 8), (25, 26), (8, 26)), PARCHMENT_SHADE)
    canvas.polygon(((9, 5), (22, 5), (24, 7), (24, 24), (9, 24)), PARCHMENT)
    canvas.polygon(((7, 3), (11, 3), (11, 27), (6, 27), (4, 25), (4, 6)), BLUE)
    canvas.rectangle(6, 6, 9, 10, GOLD_LIGHT)
    canvas.rectangle(6, 21, 9, 25, GOLD)
    for y in (6, 16):
        canvas.ellipse(13, y, 18, y + 4, LEATHER_SHADE)
        canvas.polygon(((12, y + 8), (14, y + 6), (18, y + 6), (20, y + 8), (20, y + 9), (12, y + 9)),
                       LEATHER_SHADE)
        canvas.rectangle(21, y + 6, 25, y + 8, BLUE_SHADE)


def mail(canvas: Canvas) -> None:
    canvas.polygon(((5, 6), (27, 6), (29, 8), (29, 24), (27, 26),
                    (5, 26), (3, 24), (3, 8)), LEATHER)
    canvas.polygon(((5, 6), (27, 6), (28, 8), (28, 22), (26, 24),
                    (5, 24), (3, 22), (3, 8)), PARCHMENT_SHADE)
    canvas.polygon(((3, 8), (16, 17), (28, 8), (28, 11), (16, 20), (3, 11)), LEATHER_SHADE)
    canvas.polygon(((5, 6), (27, 6), (28, 8), (16, 16), (3, 8)), PARCHMENT)
    canvas.polygon(((14, 15), (18, 15), (20, 17), (20, 21), (18, 23),
                    (14, 23), (12, 21), (12, 17)), RED_SHADE)
    canvas.polygon(((14, 15), (18, 15), (19, 17), (19, 19),
                    (17, 21), (13, 21), (12, 19), (12, 17)), RED)
    canvas.rectangle(14, 16, 17, 19, RED_LIGHT)


def warp(canvas: Canvas) -> None:
    canvas.polygon(((13, 3), (25, 3), (29, 7), (29, 26), (26, 29), (14, 29),
                    (14, 24), (23, 24), (23, 9), (13, 9)), STONE_SHADE)
    canvas.polygon(((13, 3), (25, 3), (27, 6), (27, 24), (23, 26), (14, 26),
                    (14, 24), (23, 24), (23, 8), (13, 8)), STONE)
    canvas.polygon(((13, 3), (25, 3), (27, 6), (13, 6)), STONE_LIGHT)
    canvas.rectangle(25, 9, 28, 14, STONE_LIGHT)
    canvas.rectangle(25, 16, 28, 21, STONE)
    canvas.polygon(((3, 13), (13, 13), (13, 8), (24, 16), (13, 24),
                    (13, 19), (3, 19)), TEAL_SHADE)
    canvas.polygon(((3, 13), (13, 13), (13, 8), (23, 15), (13, 21),
                    (13, 18), (3, 18)), TEAL)
    canvas.polygon(((3, 13), (13, 13), (13, 8), (22, 14), (15, 13),
                    (15, 16), (3, 16)), TEAL_LIGHT)


def item_protection(canvas: Canvas) -> None:
    canvas.polygon(((8, 9), (12, 3), (20, 3), (24, 9), (24, 20), (8, 20)), STEEL_SHADE)
    canvas.polygon(((8, 9), (12, 3), (20, 3), (23, 7), (19, 8),
                    (14, 8), (11, 11), (11, 17), (8, 17)), STEEL_LIGHT)
    canvas.polygon(((12, 10), (14, 7), (18, 7), (20, 10), (20, 17), (12, 17)), TRANSPARENT)
    canvas.polygon(((7, 13), (25, 13), (27, 15), (27, 27),
                    (25, 29), (7, 29), (5, 27), (5, 15)), GOLD_SHADE)
    canvas.polygon(((7, 13), (24, 13), (25, 15), (25, 25),
                    (23, 27), (7, 27), (5, 25), (5, 15)), GOLD)
    canvas.polygon(((7, 13), (24, 13), (25, 15), (9, 17), (9, 25), (5, 25), (5, 15)), GOLD_LIGHT)
    canvas.ellipse(13, 17, 19, 23, INK)
    canvas.rectangle(14, 21, 18, 26, INK)


def trash(canvas: Canvas) -> None:
    canvas.polygon(((5, 12), (27, 12), (24, 29), (8, 29)), LEATHER_SHADE)
    canvas.polygon(((6, 12), (19, 12), (19, 27), (9, 27)), LEATHER_LIGHT)
    canvas.polygon(((19, 12), (26, 12), (23, 27), (19, 27)), LEATHER)
    canvas.polygon(((11, 15), (14, 15), (15, 26), (12, 26)), LEATHER_SHADE)
    canvas.polygon(((19, 15), (22, 15), (21, 26), (18, 26)), LEATHER_SHADE)
    canvas.polygon(((10, 4), (21, 4), (21, 8), (25, 8), (29, 10),
                    (28, 14), (4, 14), (3, 10), (7, 8), (10, 8)), STONE_SHADE)
    canvas.polygon(((10, 4), (19, 4), (19, 8), (25, 8), (28, 10),
                    (4, 10), (7, 8), (10, 8)), STONE_LIGHT)
    canvas.polygon(((8, 24), (25, 24), (24, 28), (8, 28)), STONE)


def status_resource(canvas: Canvas) -> None:
    canvas.polygon(((16, 29), (4, 17), (3, 10), (7, 5), (13, 5), (16, 9),
                    (19, 5), (25, 5), (29, 10), (28, 17)), GOLD_SHADE)
    canvas.polygon(((16, 27), (5, 16), (4, 10), (8, 6), (13, 6), (16, 10),
                    (19, 6), (24, 6), (28, 10), (27, 16)), GOLD)
    canvas.polygon(((4, 10), (8, 6), (13, 6), (16, 10), (19, 6), (24, 6),
                    (26, 8), (16, 12), (6, 11)), GOLD_LIGHT)
    canvas.polygon(((16, 25), (7, 16), (6, 11), (9, 8), (13, 8), (16, 12),
                    (19, 8), (23, 8), (26, 11), (25, 16)), RED_SHADE)
    canvas.polygon(((16, 23), (8, 15), (7, 11), (10, 8), (13, 8), (16, 12),
                    (19, 8), (22, 8), (24, 11), (23, 15)), RED)
    canvas.polygon(((9, 10), (13, 9), (14, 13), (11, 16), (8, 13)), RED_LIGHT)
    canvas.rectangle(10, 10, 12, 12, PARCHMENT_LIGHT)
    canvas.polygon(((16, 23), (18, 25), (16, 28), (14, 25)), TEAL)
    canvas.rectangle(15, 24, 17, 26, TEAL_LIGHT)


def status_primary(canvas: Canvas) -> None:
    canvas.rectangle(5, 4, 27, 9, GOLD_SHADE)
    canvas.rectangle(6, 4, 26, 7, GOLD)
    canvas.rectangle(7, 4, 23, 6, GOLD_LIGHT)
    canvas.rectangle(5, 23, 27, 28, GOLD_SHADE)
    canvas.rectangle(6, 23, 26, 26, GOLD)
    canvas.rectangle(7, 23, 23, 25, GOLD_LIGHT)
    canvas.rectangle(7, 8, 25, 24, PARCHMENT_SHADE)
    canvas.rectangle(8, 8, 24, 22, PARCHMENT)
    canvas.rectangle(8, 9, 18, 20, PARCHMENT_LIGHT)
    for y in (11, 15, 19):
        canvas.rectangle(10, y, 16, y + 2, LEATHER_SHADE)
        canvas.rectangle(18, y, 22, y + 2, BLUE_SHADE)
    canvas.ellipse(19, 18, 27, 26, RED_SHADE)
    canvas.ellipse(20, 19, 26, 25, RED)
    canvas.rectangle(21, 20, 24, 22, RED_LIGHT)


def status_offense(canvas: Canvas) -> None:
    canvas.polygon(((27, 4), (28, 5), (27, 10), (14, 23), (9, 18), (22, 5)), STEEL_SHADE)
    canvas.polygon(((27, 4), (25, 8), (12, 21), (10, 19), (23, 6)), STEEL_LIGHT)
    canvas.polygon(((27, 5), (26, 9), (14, 21), (13, 20), (25, 8)), STEEL)
    canvas.polygon(((7, 14), (10, 13), (19, 22), (18, 25), (15, 24), (8, 17)), GOLD_SHADE)
    canvas.polygon(((8, 14), (10, 14), (18, 22), (16, 23), (9, 16)), GOLD)
    canvas.polygon(((8, 14), (10, 14), (14, 18), (12, 19)), GOLD_LIGHT)
    canvas.polygon(((11, 20), (13, 22), (8, 27), (6, 25)), LEATHER_SHADE)
    canvas.polygon(((11, 20), (12, 21), (8, 25), (7, 24)), LEATHER_LIGHT)
    canvas.ellipse(3, 24, 9, 30, GOLD_SHADE)
    canvas.ellipse(4, 25, 8, 29, RED)
    canvas.rectangle(5, 25, 7, 27, RED_LIGHT)


def status_defense(canvas: Canvas) -> None:
    canvas.polygon(((5, 4), (27, 4), (27, 16), (23, 24), (16, 29), (9, 24), (5, 16)), GOLD_SHADE)
    canvas.polygon(((6, 5), (26, 5), (26, 16), (22, 23), (16, 27), (10, 23), (6, 16)), GOLD)
    canvas.polygon(((6, 5), (25, 5), (25, 7), (8, 7), (8, 16), (6, 16)), GOLD_LIGHT)
    canvas.polygon(((8, 7), (24, 7), (24, 16), (20, 22), (16, 25), (12, 22), (8, 16)), BLUE_SHADE)
    canvas.polygon(((8, 7), (16, 7), (16, 24), (12, 21), (8, 16)), BLUE)
    canvas.polygon(((9, 8), (15, 8), (15, 14), (9, 14)), BLUE_LIGHT)
    canvas.rectangle(14, 7, 18, 24, STEEL_SHADE)
    canvas.rectangle(15, 7, 17, 23, STEEL_LIGHT)
    canvas.rectangle(8, 13, 24, 17, STEEL_SHADE)
    canvas.rectangle(9, 14, 23, 16, STEEL_LIGHT)
    canvas.rectangle(14, 13, 18, 17, GOLD)
    canvas.rectangle(15, 14, 17, 16, GOLD_LIGHT)


def status_element(canvas: Canvas) -> None:
    canvas.ellipse(5, 6, 27, 28, GOLD_SHADE)
    canvas.ellipse(7, 8, 25, 26, GOLD)
    canvas.ellipse(10, 11, 22, 23, INK)
    canvas.polygon(((16, 3), (21, 10), (16, 15), (11, 10)), GOLD_SHADE)
    canvas.polygon(((16, 4), (20, 10), (16, 14), (12, 10)), GOLD)
    canvas.polygon(((16, 4), (16, 13), (12, 10)), GOLD_LIGHT)
    canvas.rectangle(15, 6, 17, 9, PARCHMENT_LIGHT)
    canvas.polygon(((9, 14), (15, 20), (10, 28), (4, 21)), RED_SHADE)
    canvas.polygon(((9, 15), (14, 20), (10, 26), (5, 21)), EMBER)
    canvas.polygon(((9, 15), (11, 20), (8, 24), (5, 21)), EMBER_LIGHT)
    canvas.polygon(((23, 14), (28, 21), (22, 28), (17, 20)), TEAL_SHADE)
    canvas.polygon(((23, 15), (27, 21), (22, 26), (18, 20)), TEAL)
    canvas.polygon(((23, 15), (23, 24), (18, 20)), TEAL_LIGHT)


def status_condition(canvas: Canvas) -> None:
    canvas.rectangle(12, 3, 20, 8, LEATHER_SHADE)
    canvas.rectangle(13, 4, 19, 7, LEATHER_LIGHT)
    canvas.rectangle(10, 7, 22, 10, STEEL_SHADE)
    canvas.rectangle(11, 8, 21, 9, STEEL_LIGHT)
    canvas.rectangle(12, 10, 20, 14, STEEL)
    canvas.ellipse(5, 12, 27, 29, STEEL_SHADE)
    canvas.ellipse(6, 13, 26, 28, STEEL)
    canvas.ellipse(8, 15, 24, 26, VIOLET_SHADE)
    canvas.ellipse(7, 16, 25, 28, VIOLET)
    canvas.rectangle(8, 16, 24, 20, VIOLET_SHADE)
    canvas.ellipse(9, 19, 23, 27, LAVENDER)
    canvas.rectangle(10, 23, 22, 27, VIOLET)
    canvas.rectangle(10, 16, 12, 20, STEEL_LIGHT)
    canvas.rectangle(13, 18, 15, 20, PARCHMENT_LIGHT)
    canvas.rectangle(18, 15, 20, 17, LAVENDER)


def status_utility(canvas: Canvas) -> None:
    canvas.polygon(((8, 6), (18, 6), (19, 18), (27, 21), (28, 27), (6, 27), (6, 18)), LEATHER_SHADE)
    canvas.polygon(((9, 7), (17, 7), (18, 19), (26, 22), (26, 25), (8, 25), (8, 18)), LEATHER)
    canvas.polygon(((9, 7), (14, 7), (14, 20), (24, 22), (24, 24), (9, 23)), LEATHER_LIGHT)
    canvas.rectangle(8, 6, 18, 9, GOLD)
    canvas.rectangle(9, 6, 16, 8, GOLD_LIGHT)
    canvas.rectangle(10, 25, 26, 27, INK)
    canvas.polygon(((14, 15), (4, 8), (3, 12), (5, 16), (3, 18), (7, 21), (14, 20)), PARCHMENT_SHADE)
    canvas.polygon(((13, 15), (5, 9), (4, 12), (10, 15), (5, 16), (11, 18), (13, 18)), PARCHMENT_LIGHT)
    canvas.rectangle(12, 14, 16, 19, GOLD)
    canvas.rectangle(13, 15, 15, 17, GOLD_LIGHT)


def status_buff(canvas: Canvas) -> None:
    canvas.polygon(((16, 3), (27, 9), (27, 23), (16, 29), (5, 23), (5, 9)), GOLD_SHADE)
    canvas.polygon(((16, 4), (26, 10), (26, 22), (16, 28), (6, 22), (6, 10)), GOLD)
    canvas.polygon(((16, 4), (25, 10), (22, 12), (16, 8), (10, 12), (7, 10)), GOLD_LIGHT)
    canvas.polygon(((16, 7), (23, 11), (23, 21), (16, 25), (9, 21), (9, 11)), TEAL_SHADE)
    canvas.polygon(((16, 8), (22, 12), (22, 20), (16, 24), (10, 20), (10, 12)), TEAL)
    canvas.polygon(((16, 10), (21, 15), (19, 17), (16, 14), (13, 17), (11, 15)), PARCHMENT_LIGHT)
    canvas.polygon(((16, 16), (21, 21), (19, 23), (16, 20), (13, 23), (11, 21)), TEAL_LIGHT)


def adventure_reward(canvas: Canvas) -> None:
    canvas.ellipse(9, 4, 19, 12, GOLD_SHADE)
    canvas.ellipse(10, 5, 18, 11, GOLD_LIGHT)
    canvas.polygon(((20, 3), (25, 8), (21, 13), (16, 8)), EMERALD_SHADE)
    canvas.polygon(((20, 4), (24, 8), (21, 12), (17, 8)), EMERALD)
    canvas.rectangle(19, 5, 21, 8, EMERALD_LIGHT)
    canvas.rectangle(10, 10, 22, 14, RED_SHADE)
    canvas.rectangle(11, 11, 21, 13, RED_LIGHT)
    canvas.ellipse(5, 12, 27, 29, LEATHER_SHADE)
    canvas.ellipse(6, 13, 26, 28, LEATHER)
    canvas.ellipse(8, 14, 19, 25, LEATHER_LIGHT)
    canvas.rectangle(14, 18, 18, 23, GOLD_SHADE)
    canvas.rectangle(15, 19, 17, 22, GOLD_LIGHT)


def status_class(canvas: Canvas) -> None:
    canvas.rectangle(4, 4, 28, 8, GOLD_SHADE)
    canvas.rectangle(5, 5, 27, 7, GOLD_LIGHT)
    canvas.polygon(((7, 8), (25, 8), (25, 23), (16, 29), (7, 23)), BLUE_SHADE)
    canvas.polygon(((8, 8), (24, 8), (24, 22), (16, 27), (8, 22)), BLUE)
    canvas.polygon(((8, 8), (15, 8), (15, 25), (8, 21)), BLUE_LIGHT)
    canvas.rectangle(11, 8, 21, 23, RED_SHADE)
    canvas.rectangle(12, 8, 20, 22, RED)
    canvas.polygon(((11, 19), (11, 13), (14, 16), (16, 12), (18, 16), (21, 13), (21, 19)), GOLD_SHADE)
    canvas.polygon(((12, 18), (12, 14), (14, 16), (16, 13), (18, 16), (20, 14), (20, 18)), GOLD_LIGHT)
    canvas.rectangle(12, 19, 20, 21, GOLD)


MENU_ICON_DRAWINGS = {
    "equipment": equipment,
    "skill": skill,
    "currency": currency,
    "settings": settings,
    "adventure": adventure,
    "guide": guide,
    "quest": quest,
    "party": party,
    "players": players,
    "mail": mail,
    "warp": warp,
    "item_protection": item_protection,
    "trash": trash,
    "status_resource": status_resource,
    "status_primary": status_primary,
    "status_offense": status_offense,
    "status_defense": status_defense,
    "status_element": status_element,
    "status_condition": status_condition,
    "status_utility": status_utility,
    "status_buff": status_buff,
    "adventure_reward": adventure_reward,
    "status_class": status_class,
}


def menu_icon(role: str) -> list[list[Pixel]]:
    canvas = Canvas()
    MENU_ICON_DRAWINGS[role](canvas)
    return canvas.outlined()
