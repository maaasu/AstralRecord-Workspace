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
    # 16px 表示でも左右の余白と鍵穴が揃うように 2px 単位で描く。
    canvas.rectangle(12, 4, 20, 8, STEEL_LIGHT)
    for x, corner in ((8, 10), (20, 20)):
        canvas.rectangle(x, 8, x + 4, 14, STEEL)
        canvas.rectangle(corner, 6, corner + 2, 8, STEEL_LIGHT)
    canvas.rectangle(6, 14, 26, 28, STEEL_SHADE)
    canvas.rectangle(6, 14, 26, 26, STEEL)
    canvas.rectangle(6, 14, 26, 16, STEEL_LIGHT)
    canvas.rectangle(14, 18, 18, 24, TRANSPARENT)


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
    # 鍵は輪郭も 2px に揃え、16px に間引いたとき片側の縁だけが消えるのを防ぐ。
    step = 2 if role == "equipment_slot_locked" else 1
    neighbors = ((0, -step), (-step, 0), (step, 0), (0, step))
    pixels = [[TRANSPARENT] * SIZE for _ in range(SIZE)]
    for y in range(step, SIZE - step):
        for x in range(step, SIZE - step):
            if shape[y][x][3]:
                pixels[y][x] = shape[y][x]
            elif any(shape[y + dy][x + dx][3] for dx, dy in neighbors):
                pixels[y][x] = CONTOUR
    return pixels
