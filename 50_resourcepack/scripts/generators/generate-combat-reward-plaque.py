"""Build the dark-fantasy pixel-art combat reward plaque artwork."""

from __future__ import annotations

import argparse
import json
from io import BytesIO
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / "assets/astralrecord"
BEDROCK = ROOT / "bedrock"
WIDTH = 192
JAVA_ASCENT = 24
JAVA_LINE_PITCH = 10
JAVA_BOTTOM_PAD = 11
BEDROCK_ATLAS_SIZE = 256
BEDROCK_FRAME_TOP = 30
BEDROCK_FRAME_BOTTOM = 140

# Shared Dark Fantasy pixel palette
OUTLINE = (18, 10, 6, 255)
WOOD_DARK = (27, 16, 8, 255)
WOOD_0 = (45, 27, 15, 255)
WOOD_LIGHT = (99, 65, 40, 255)
BRONZE_DARK = (74, 48, 18, 255)
BRONZE_LIGHT = (207, 161, 62, 255)
GOLD_BRIGHT = (235, 208, 130, 255)
GOLD_CREAM = (255, 240, 184, 255)
RIBBON = (88, 20, 28, 255)
TEAL = (40, 153, 168, 255)
TEAL_GLINT = (142, 234, 242, 255)

RARE_DARK = (36, 21, 56, 255)
RARE_MID = (74, 41, 110, 255)
RARE_EDGE = (165, 122, 230, 255)
RARE_CORNER = (223, 196, 255, 255)
RARE_FLASH = (255, 240, 255, 255)

PANEL_FILL_ALPHA = 212
FRAME_STYLES = (("normal", 0xE710), ("rare", 0xE720), ("rare_glint", 0xE750))

# E700..E708. The two organic drops are the only silhouettes not in the lore atlas.
LORE_ICONS = (0xD, None, 0xE, 0x1, 0xA, None, 0xB, 0xF, 0xC)
HIDE_PIXELS = (
    "                ",
    "   ooooo        ",
    "  olmlllooo     ",
    "  olhhmmlllooo  ",
    "  omhmmmlllmso  ",
    "   ommmmlhhmso  ",
    "   olllllhmmmo  ",
    "  olhhlmhhmmso  ",
    "  olhmmlmmssoo  ",
    " olmmmlmmsso    ",
    " ommmslmsoo     ",
    "  oosslmso      ",
    "    ooooso      ",
    "        o       ",
)
FOOD_PIXELS = (
    "                ",
    "     ooooo      ",
    "   oohhhhloo    ",
    "  ohhllllhhlo   ",
    "  ohllmmmlhho   ",
    " ollmmmmlmlho   ",
    " olmmssmmmllo   ",
    " olmsmmmlmhoo   ",
    " olmmmlmlho     ",
    "  olllmlho      ",
    "   oohhhlo      ",
    "     oooo       ",
)


def rgba(path: Path) -> Image.Image:
    with Image.open(path) as source:
        return source.convert("RGBA")


def dark_fantasy_plaque(height: int, style: str) -> Image.Image:
    """Draw a chunky 2x-pixel-grid dark-fantasy deepslate plaque (192px wide, last opaque column x=190)."""
    rare = style != "normal"
    glint = style == "rare_glint"
    inner_w = WIDTH - 2  # 190px -> 95 half-res pixels
    sw = inner_w // 2
    sh = max(12, (height + 1) // 2)
    low = Image.new("RGBA", (sw, sh), (0, 0, 0, 0))
    px = low.load()

    base_rgb = (30, 21, 40) if rare else (28, 24, 22)
    wood_hi = RARE_MID if rare else WOOD_LIGHT
    wood_md = RARE_DARK if rare else WOOD_0
    wood_lo = (21, 11, 33, 255) if rare else WOOD_DARK
    gold_hi = RARE_CORNER if rare else GOLD_BRIGHT
    gold_md = RARE_EDGE if rare else BRONZE_LIGHT
    gold_lo = RARE_MID if rare else BRONZE_DARK
    gem_hi = RARE_FLASH if rare else TEAL_GLINT
    gem_md = RARE_EDGE if rare else TEAL

    for y in range(sh):
        for x in range(sw):
            dc = min(x + y, (sw - 1 - x) + y, x + (sh - 1 - y), (sw - 1 - x) + (sh - 1 - y))
            if dc < 1:
                continue
            if dc == 1 or x == 0 or x == sw - 1 or y == 0 or y == sh - 1:
                px[x, y] = OUTLINE
                continue
            if x == 1 or x == sw - 2 or y == 1 or y == sh - 2:
                grain = (x * 31 + y * 17) % 5 == 0
                if y == 1 or x == 1:
                    px[x, y] = wood_hi if not grain else wood_md
                else:
                    px[x, y] = wood_lo if not grain else wood_md
                continue
            if x == 2 or x == sw - 3 or y == 2 or y == sh - 3:
                px[x, y] = gold_hi if (y == 2 or x == 2) else gold_lo
                continue
            if x == 3 or x == sw - 4 or y == 3 or y == sh - 4:
                px[x, y] = OUTLINE
                continue
            bx, by = x % 8, y % 4
            h = ((x * 73856093) ^ (y * 19349663)) % 13
            delta = -4 if (by == 0 or (bx == 0 and (y // 4) % 2 == 0) or (bx == 4 and (y // 4) % 2 == 1)) else 0
            delta += 4 if h == 0 else (-3 if h == 1 else 0)
            r = max(0, min(255, base_rgb[0] + delta))
            g = max(0, min(255, base_rgb[1] + delta))
            b = max(0, min(255, base_rgb[2] + delta))
            px[x, y] = (r, g, b, PANEL_FILL_ALPHA)

    # Chunky pixel corner clasps + jewel
    for cx, cy, sx, sy in ((1, 1, 1, 1), (sw - 2, 1, -1, 1), (1, sh - 2, 1, -1), (sw - 2, sh - 2, -1, -1)):
        for i in range(4):
            px[cx + sx * i, cy] = gold_hi if i < 2 else gold_md
            px[cx, cy + sy * i] = gold_hi if i < 2 else gold_md
        px[cx + sx, cy + sy] = gem_hi
        px[cx + sx * 2, cy + sy] = gem_md
        px[cx + sx, cy + sy * 2] = gem_md

    # Top-center crest ornament
    mid = sw // 2
    for dx in range(-5, 6):
        px[mid + dx, 1] = gold_hi if abs(dx) <= 2 else gold_md
        px[mid + dx, 2] = (RARE_MID if rare else RIBBON) if abs(dx) <= 2 else gold_lo
    px[mid, 1] = gem_hi
    px[mid, 2] = gem_md

    if glint:
        gx, gy = sw - 5, 4
        px[gx, gy] = RARE_FLASH
        for dx, dy in ((-1, 0), (1, 0), (0, -1), (0, 1)):
            px[gx + dx, gy + dy] = RARE_CORNER

    frame = low.resize((inner_w, height), Image.Resampling.NEAREST)
    image = Image.new("RGBA", (WIDTH, height))
    # Last opaque column x=190 gives the Java bitmap exactly 192px of advance.
    image.paste(frame, (1, 0))
    return image


def loot_sprite(rows: tuple[str, ...], colors: tuple[str, ...]) -> Image.Image:
    sprite = Image.new("RGBA", (16, 16))
    palette = dict(zip("osmlh", (tuple(bytes.fromhex(color)) + (255,) for color in colors)))
    for y, row in enumerate(rows):
        for x, pixel in enumerate(row):
            if pixel != " ":
                sprite.putpixel((x, y), palette[pixel])
    return sprite


def loot_icons(lore: Image.Image) -> Image.Image:
    hide = loot_sprite(HIDE_PIXELS, ("0b0f18", "6d4833", "996747", "c69464", "efd2a1"))
    food = loot_sprite(FOOD_PIXELS, ("0b0f18", "783a47", "ad5760", "d98078", "f7c8a5"))
    strip = Image.new("RGBA", (16 * len(LORE_ICONS), 16))
    for index, lore_index in enumerate(LORE_ICONS):
        if lore_index is None:
            icon = hide if index == 1 else food
        else:
            left = lore_index * 16
            icon = lore.crop((left, 0, left + 16, 16))
        strip.paste(icon, (16 * index, 0))
    return strip


def legacy_divider() -> Image.Image:
    """Keep the E709 bitmap advance with an antique gold pixel-art divider."""
    image = Image.new("RGBA", (151, 6))
    px = image.load()
    for x in range(150):
        px[x, 3] = BRONZE_DARK if (x < 6 or x >= 144) else BRONZE_LIGHT
    mid = 75
    for dx in range(-2, 3):
        px[mid + dx, 2] = GOLD_BRIGHT
        px[mid + dx, 3] = GOLD_CREAM
        px[mid + dx, 4] = BRONZE_LIGHT
    px[mid, 1] = GOLD_CREAM
    px[mid, 5] = BRONZE_DARK
    return image


def rare_glint_sprite() -> Image.Image:
    sprite = Image.new("RGBA", (16, 16))
    for y in range(5, 10):
        for x in range(5, 10):
            distance = abs(x - 7) + abs(y - 7)
            if distance <= 2:
                sprite.putpixel((x, y), RARE_FLASH if distance < 2 else (*RARE_CORNER[:3], 136))
    return sprite


def java_height(lines: int) -> int:
    return JAVA_ASCENT + (lines - 1) * JAVA_LINE_PITCH + JAVA_BOTTOM_PAD


def font_json() -> dict:
    providers = []
    for style, first_glyph in FRAME_STYLES:
        for lines in range(5, 11):
            providers.append({
                "type": "bitmap",
                "file": f"astralrecord:font/combat_reward_plaque_{style}_{lines}.png",
                "height": java_height(lines),
                "ascent": JAVA_ASCENT,
                "chars": [chr(first_glyph + lines - 5)],
            })
    providers.extend((
        {"type": "bitmap", "file": "astralrecord:font/combat_reward_plaque_icons.png",
         "height": 10, "ascent": 8, "chars": ["".join(chr(0xE700 + i) for i in range(len(LORE_ICONS)))]},
        {"type": "bitmap", "file": "astralrecord:font/combat_reward_plaque_divider.png",
         "height": 6, "ascent": 4, "chars": ["\ue709"]},
        {"type": "space", "advances": {chr(0xE731): WIDTH, **{
            chr(0xE740 + bit): 1 << bit for bit in range(8)
        }}},
        {"type": "reference", "id": "minecraft:default"},
    ))
    return {"providers": providers}


def png(image: Image.Image) -> bytes:
    output = BytesIO()
    image.save(output, format="PNG", optimize=False, compress_level=9)
    return output.getvalue()


def outputs() -> dict[Path, bytes]:
    java_font = JAVA / "textures/font"
    glint = rare_glint_sprite()
    result: dict[Path, bytes] = {}
    for style, _ in FRAME_STYLES:
        for lines in range(5, 11):
            frame = dark_fantasy_plaque(java_height(lines), style)
            result[java_font / f"combat_reward_plaque_{style}_{lines}.png"] = png(frame)
        if style != "rare_glint":
            texture = Image.new("RGBA", (BEDROCK_ATLAS_SIZE, BEDROCK_ATLAS_SIZE))
            frame = dark_fantasy_plaque(BEDROCK_FRAME_BOTTOM - BEDROCK_FRAME_TOP, style)
            texture.paste(frame, (0, BEDROCK_FRAME_TOP))
            if style == "rare":
                texture.paste(glint, (WIDTH, 0))
            result[BEDROCK / f"textures/entity/combat_reward_plaque/{style}.png"] = png(texture)

    icons = loot_icons(rgba(java_font / "tooltip_icons.png"))
    result[java_font / "combat_reward_plaque_icons.png"] = png(icons)
    result[java_font / "combat_reward_plaque_divider.png"] = png(legacy_divider())
    result[JAVA / "font/combat_reward_plaque.json"] = (json.dumps(font_json(), ensure_ascii=True, indent=2) + "\n").encode()
    atlas = Image.new("RGBA", (BEDROCK_ATLAS_SIZE, BEDROCK_ATLAS_SIZE))
    atlas.paste(icons, (0, 0))
    result[BEDROCK / "font/glyph_E7.png"] = png(atlas)
    result[ROOT / "versions/combat-reward-plaque-version.txt"] = b"1"
    result[BEDROCK / "combat-reward-plaque-version.txt"] = b"3"
    return result


def preview(path: Path) -> None:
    java_font = JAVA / "textures/font"
    short = rgba(java_font / "combat_reward_plaque_normal_5.png")
    tall = rgba(java_font / "combat_reward_plaque_rare_glint_10.png")
    atlas = rgba(BEDROCK / "textures/entity/combat_reward_plaque/rare.png")
    icons = rgba(java_font / "combat_reward_plaque_icons.png")
    bedrock_frame = atlas.crop((0, BEDROCK_FRAME_TOP, WIDTH, BEDROCK_FRAME_BOTTOM))
    bedrock_y = 8 + short.height + 6
    icons_y = tall.height + 14
    height = max(bedrock_y + bedrock_frame.height, icons_y + icons.height) + 8
    sheet = Image.new("RGBA", (WIDTH * 2 + 24, height))
    sheet.paste(short, (8, 8))
    sheet.paste(tall, (WIDTH + 16, 8))
    sheet.paste(bedrock_frame, (8, bedrock_y))
    sheet.paste(icons, (WIDTH + 16, icons_y))
    path.parent.mkdir(parents=True, exist_ok=True)
    sheet.resize((sheet.width * 3, sheet.height * 3), Image.Resampling.NEAREST).save(path)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="fail if generated files differ")
    parser.add_argument("--preview", type=Path, help="show the actual texture and icon pixels as PNG")
    args = parser.parse_args()
    stale = []
    for path, content in outputs().items():
        if args.check:
            current = path.read_bytes() if path.is_file() else None
            if current is not None and path.suffix == ".json":
                current = current.replace(b"\r\n", b"\n")
            if current != content:
                stale.append(str(path.relative_to(ROOT)))
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
    if stale:
        raise SystemExit("Generated reward plaque assets differ: " + ", ".join(stale))
    if args.preview:
        preview(args.preview)


if __name__ == "__main__":
    main()
