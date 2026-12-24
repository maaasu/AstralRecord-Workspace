"""Draw the faint silhouettes shown in empty equipment-screen slots."""

from gui_equipment_state_icon_art import EQUIPMENT_DRAWINGS
from gui_menu_icon_art import Canvas, Pixel, SIZE, STEEL, STEEL_LIGHT, STEEL_SHADE, TRANSPARENT

# 空き枠の目印は暗い石色に沈め、装備中の実物より目立たないようにする。
CONTOUR = (30, 25, 22, 255)


def pet(canvas: Canvas) -> None:
    # ペット枠の足跡。肉球と4本の指で、鞍の素材と関係なく用途を伝える。
    canvas.ellipse(8, 15, 24, 28, STEEL_SHADE)
    canvas.ellipse(9, 16, 23, 26, STEEL)
    canvas.ellipse(11, 17, 18, 22, STEEL_LIGHT)
    for left, top in ((4, 9), (10, 4), (17, 4), (23, 9)):
        canvas.ellipse(left, top, left + 6, top + 8, STEEL_SHADE)
        canvas.ellipse(left + 1, top + 1, left + 5, top + 6, STEEL)
        canvas.rectangle(left + 2, top + 2, left + 4, top + 4, STEEL_LIGHT)


def locked(canvas: Canvas) -> None:
    # 将来拡張用の枠。南京錠で「まだ使えない」ことを示す。
    canvas.ellipse(9, 3, 23, 19, STEEL_SHADE)
    canvas.ellipse(12, 6, 20, 16, TRANSPARENT)
    canvas.rectangle(9, 11, 23, 15, TRANSPARENT)
    canvas.rectangle(9, 10, 12, 16, STEEL_SHADE)
    canvas.rectangle(20, 10, 23, 16, STEEL_SHADE)
    canvas.rectangle(6, 15, 26, 29, STEEL_SHADE)
    canvas.rectangle(7, 16, 25, 28, STEEL)
    canvas.rectangle(7, 16, 25, 18, STEEL_LIGHT)
    canvas.ellipse(14, 19, 18, 23, STEEL_SHADE)
    canvas.rectangle(15, 22, 17, 26, STEEL_SHADE)


# 役割名の末尾と、描く絵柄。メインハンドは剣、補助装備は盾の絵柄を流用する。
SLOT_DRAWINGS = {
    "helmet": EQUIPMENT_DRAWINGS["helmet"],
    "chestplate": EQUIPMENT_DRAWINGS["chestplate"],
    "leggings": EQUIPMENT_DRAWINGS["leggings"],
    "boots": EQUIPMENT_DRAWINGS["boots"],
    "skillbook": EQUIPMENT_DRAWINGS["skillbook"],
    "main_hand": EQUIPMENT_DRAWINGS["sword"],
    "offhand": EQUIPMENT_DRAWINGS["offhand"],
    "amulet": EQUIPMENT_DRAWINGS["amulet"],
    "talisman": EQUIPMENT_DRAWINGS["talisman"],
    "charm": EQUIPMENT_DRAWINGS["charm"],
    "core": EQUIPMENT_DRAWINGS["core"],
    "relic": EQUIPMENT_DRAWINGS["relic"],
    "pet": pet,
    "locked": locked,
}
EQUIPMENT_SLOT_ROLES = {f"equipment_slot_{kind}": kind for kind in SLOT_DRAWINGS}


def ghost(pixel: Pixel) -> Pixel:
    red, green, blue, alpha = pixel
    luma = (54 * red + 183 * green + 19 * blue) // 256
    gray = 62 + 3 * luma // 10
    return gray - 2, gray, gray + 6, alpha


def equipment_slot_icon(role: str) -> list[list[Pixel]]:
    canvas = Canvas()
    SLOT_DRAWINGS[EQUIPMENT_SLOT_ROLES[role]](canvas)
    shape = [[ghost(pixel) if pixel[3] else pixel for pixel in row] for row in canvas.pixels]
    # 1px の暗い縁だけを付け、外周 1px は透過のまま残す。
    pixels = [[TRANSPARENT] * SIZE for _ in range(SIZE)]
    for y in range(1, SIZE - 1):
        for x in range(1, SIZE - 1):
            if shape[y][x][3]:
                pixels[y][x] = shape[y][x]
            elif any(shape[y + dy][x + dx][3] for dx, dy in ((0, -1), (-1, 0), (1, 0), (0, 1))):
                pixels[y][x] = CONTOUR
    return pixels
