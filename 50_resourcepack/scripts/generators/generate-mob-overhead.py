"""Generate the mob nameplate glyphs and the Java mob attack telegraphs.

The nameplate mark and the Bedrock EA page are shared by both editions. The segmented gauges, the
cast warning and the ground telegraphs are Java-only assets advertised by mob-combat-cues-version.txt.
The code points and the gauge resolution are a contract with
05_minestom/src/main/java/dev/astralrecord/server/feature/mob/MobOverhead.java.
"""

import argparse
import json
import math
import sys
from pathlib import Path

from PIL import Image, ImageChops

ROOT = Path(__file__).resolve().parents[2]
FONT = ROOT / "assets/astralrecord/font"
TEXTURE = ROOT / "assets/astralrecord/textures/font"
ITEMS = ROOT / "assets/astralrecord/items"
MODELS = ROOT / "assets/astralrecord/models/item"
ITEM_TEXTURES = ROOT / "assets/astralrecord/textures/item"
BEDROCK_GLYPHS = ROOT.parent / "05_minestom/src/main/resources/mob-overhead-bedrock-glyphs.txt"

# Shared Dark Fantasy palette (matching generate-gui-panels.py / generate-dialog-ui.py)
OUTLINE = (18, 10, 6, 255)
WOOD_DARK = (27, 16, 8, 255)
BRONZE_DARK = (74, 48, 18, 255)
BRONZE = (130, 90, 31, 255)
BRONZE_LIGHT = (207, 161, 62, 255)
GOLD_BRIGHT = (235, 208, 130, 255)
GOLD_CREAM = (255, 240, 184, 255)

HP_HI, HP_MID, HP_LO = (255, 136, 142), (212, 46, 62), (128, 20, 32)
SHIELD_HI, SHIELD_MID, SHIELD_LO = (158, 244, 252), (44, 178, 198), (22, 98, 118)
TINT_HI, TINT_MID, TINT_LO = (255, 255, 255), (214, 214, 214), (132, 132, 132)

# Cast warning badge. White is tinted by the server; the exclamation mark and outline stay dark.
WARNING = (
    "...oo...",
    "..o**o..",
    ".o*##*o.",
    "o**##**o",
    "o**##**o",
    ".o*..*o.",
    "..o##o..",
    "...oo...",
)
WARNING_PALETTE = {".": (0, 0, 0, 0), "o": OUTLINE, "*": (255, 255, 255, 255), "#": (44, 26, 14, 255)}
WARNING_CHAR = "\ue003"
GAUGE_BACK = "\ue00f"
GAUGE_SEGMENTS = 10
GAUGE_SEG_WIDTH = 4
GAUGE_STEPS = GAUGE_SEGMENTS * GAUGE_SEG_WIDTH  # 40 exact 1px steps
GAUGE_WIDTH = GAUGE_SEGMENTS * GAUGE_SEG_WIDTH + (GAUGE_SEGMENTS - 1) + 6  # 55px
GAUGE_COLUMNS = 7
GAUGE_BASE = 0xE010
SHIELD_BASE = 0xE040
CAST_BASE = 0xE070

TELEGRAPHS = ("mob_telegraph_lane", "mob_telegraph_lane_fill", "mob_telegraph_circle", "mob_telegraph_circle_fill")
PULSE = (0.72, 0.86, 1.0, 0.86)
DANGER_RIM, DANGER_EDGE, DANGER_BODY = (255, 112, 64), (255, 80, 48), (230, 56, 36)
CHARGE = (255, 196, 92)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="compare the generated assets with the files on disk")
    parser.add_argument("--preview", type=Path, help="write a static PNG of the gauges and telegraph textures")
    args = parser.parse_args()
    outputs = generate()
    if args.check:
        stale = [path for path, data in outputs.items() if not same(path, data)]
        for path in stale:
            print(f"stale: {path.relative_to(ROOT).as_posix()}", file=sys.stderr)
        if stale:
            return 1
        print(f"mob overhead assets: {len(outputs)} files up to date")
    else:
        for path, data in outputs.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            if isinstance(data, Image.Image):
                data.save(path)
            else:
                path.write_text(data, encoding="utf-8")
    if args.preview:
        preview(outputs).save(args.preview)
        print(f"preview: {args.preview}")
    return 0


def small_cell(lit: bool) -> Image.Image:
    """1x 8x8 pixel-art single segment block (used for non-cues / Bedrock fallback cells)."""
    image = Image.new("RGBA", (8, 8), (0, 0, 0, 0))
    px = image.load()
    for x in range(1, 7):
        px[x, 1] = OUTLINE
        px[x, 6] = OUTLINE
    for y in range(2, 6):
        px[0, y] = OUTLINE
        px[7, y] = OUTLINE
    for x in range(1, 7):
        px[x, 2] = (232, 224, 214, 255) if lit else (64, 56, 52, 255)
        px[x, 5] = (140, 132, 126, 255) if lit else (24, 20, 18, 255)
    for y in range(3, 5):
        for x in range(1, 7):
            if lit:
                px[x, y] = (255, 255, 255, 255) if x == 1 else ((180, 174, 168, 255) if x == 6 else (228, 224, 220, 255))
            else:
                px[x, y] = (38, 32, 30, 255)
    return image


def small_crest() -> Image.Image:
    """Minimal 8x8 antique gold diamond stud kept at E000/EA00 for legacy slot stability."""
    art = (
        "........",
        "...oo...",
        "..oGgo..",
        ".oGgDgo.",
        "..oDdo..",
        "...oo...",
        "........",
        "........",
    )
    pal = {".": (0, 0, 0, 0), "o": OUTLINE, "G": GOLD_CREAM, "g": GOLD_BRIGHT, "D": BRONZE_LIGHT, "d": BRONZE_DARK}
    image = Image.new("RGBA", (8, 8))
    for y, row in enumerate(art):
        for x, ch in enumerate(row):
            image.putpixel((x, y), pal[ch])
    return image


def segmented_gauge(filled: int, height: int, *, bar_hi, bar_mid, bar_lo, tintable_frame: bool = False) -> Image.Image:
    """1x crisp Minecraft pixel-art segmented bar (10 blocks x 4px = 40 exact steps, 55px wide)."""
    w, h = GAUGE_WIDTH, height
    image = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = image.load()

    rim_hi = (224, 214, 198, 255) if tintable_frame else BRONZE_LIGHT
    rim_bright = (255, 248, 232, 255) if tintable_frame else GOLD_BRIGHT
    rim_mid = (168, 158, 144, 255) if tintable_frame else BRONZE
    rim_dark = (88, 80, 72, 255) if tintable_frame else BRONZE_DARK
    rim_shadow = (42, 36, 32, 255) if tintable_frame else WOOD_DARK
    tip_bright = (255, 252, 240, 255) if tintable_frame else GOLD_CREAM

    # Outer dark outline (chamfered ends)
    for x in range(1, w - 1):
        px[x, 0] = OUTLINE
        px[x, h - 1] = OUTLINE
    for y in range(1, h - 1):
        px[0, y] = OUTLINE
        px[w - 1, y] = OUTLINE

    # Top & bottom bronze/iron pixel rim
    for x in range(2, w - 2):
        px[x, 1] = rim_hi if x % 5 != 0 else rim_bright
        px[x, h - 2] = rim_dark if x % 5 != 0 else rim_shadow

    # Left & right ornamental end caps
    mid_y = h // 2
    for cx in (1, w - 2):
        for y in range(1, h - 1):
            px[cx, y] = rim_mid if y < mid_y else rim_dark
        px[cx, mid_y] = tip_bright
    for cx in (2, w - 3):
        for y in range(2, h - 2):
            px[cx, y] = OUTLINE

    lit_px = max(0, min(GAUGE_STEPS, filled))
    inner_top = 2
    inner_bot = h - 3
    consumed = 0
    for segment in range(GAUGE_SEGMENTS):
        bx = 3 + segment * (GAUGE_SEG_WIDTH + 1)
        if segment > 0:
            for y in range(inner_top, inner_bot + 1):
                px[bx - 1, y] = OUTLINE
            px[bx - 1, 1] = rim_mid
            px[bx - 1, h - 2] = OUTLINE

        for dx in range(GAUGE_SEG_WIDTH):
            x = bx + dx
            if consumed + dx < lit_px:
                for y in range(inner_top, inner_bot + 1):
                    if y == inner_top:
                        colour = (255, 240, 184) if (dx == 0 and not tintable_frame) else bar_hi
                    elif y == inner_bot and inner_bot > inner_top:
                        colour = bar_lo
                    else:
                        colour = bar_hi if dx == 0 else (bar_lo if dx == GAUGE_SEG_WIDTH - 1 else bar_mid)
                    px[x, y] = (*colour, 255)
            else:
                for y in range(inner_top, inner_bot + 1):
                    if y == inner_top:
                        colour = (44, 37, 34)
                    elif y == inner_bot and inner_bot > inner_top:
                        colour = (20, 17, 16)
                    else:
                        colour = (32, 27, 25)
                    px[x, y] = (*colour, 255)
        consumed += GAUGE_SEG_WIDTH

    return image


def gauge_atlas(height: int, *, bar_hi, bar_mid, bar_lo, tintable_frame: bool = False) -> Image.Image:
    rows = math.ceil((GAUGE_STEPS + 1) / GAUGE_COLUMNS)
    cell_width, cell_height = GAUGE_WIDTH, height
    atlas = Image.new("RGBA", (cell_width * GAUGE_COLUMNS, cell_height * rows))
    for filled in range(GAUGE_STEPS + 1):
        tile = segmented_gauge(filled, height, bar_hi=bar_hi, bar_mid=bar_mid, bar_lo=bar_lo,
                               tintable_frame=tintable_frame)
        atlas.paste(tile, (filled % GAUGE_COLUMNS * cell_width, filled // GAUGE_COLUMNS * cell_height))
    return atlas


def gauge_chars(base: int) -> list[str]:
    chars = [chr(base + index) for index in range(GAUGE_STEPS + 1)]
    chars += ["\0"] * (-len(chars) % GAUGE_COLUMNS)
    return ["".join(chars[row:row + GAUGE_COLUMNS]) for row in range(0, len(chars), GAUGE_COLUMNS)]


def generate():
    outputs = {}
    symbols = (small_crest(), small_cell(True), small_cell(False))
    atlas = Image.new("RGBA", (len(symbols) * 8, 8))
    page = Image.new("RGBA", (256, 256))
    for index, glyph in enumerate(symbols):
        atlas.paste(glyph, (index * 8, 0))
        page.paste(glyph.resize((16, 16), Image.Resampling.NEAREST), (index * 16, 0))
    outputs[TEXTURE / "mob_overhead.png"] = atlas

    warning = Image.new("RGBA", (8, 8))
    warning.putdata([WARNING_PALETTE[pixel] for row in WARNING for pixel in row])
    outputs[TEXTURE / "mob_overhead_warning.png"] = warning
    outputs[TEXTURE / "mob_overhead_gauge.png"] = gauge_atlas(
        7, bar_hi=HP_HI, bar_mid=HP_MID, bar_lo=HP_LO, tintable_frame=False
    )
    outputs[TEXTURE / "mob_overhead_shield.png"] = gauge_atlas(
        5, bar_hi=SHIELD_HI, bar_mid=SHIELD_MID, bar_lo=SHIELD_LO, tintable_frame=False
    )
    outputs[TEXTURE / "mob_overhead_cast.png"] = gauge_atlas(
        5, bar_hi=TINT_HI, bar_mid=TINT_MID, bar_lo=TINT_LO, tintable_frame=True
    )

    pixel_font = json.loads((FONT / "quest_hud_pixel_text.json").read_text(encoding="utf-8"))["providers"]
    for provider in pixel_font:
        if provider["type"] == "bitmap":
            provider["ascent"] = 7
    font = {"providers": [
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead.png", "height": 8, "ascent": 7,
         "chars": ["\ue000\ue001\ue002"]},
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead_warning.png", "height": 8, "ascent": 7,
         "chars": [WARNING_CHAR]},
        # Bitmap ascent may not exceed height. The 7px segmented HP bar sits centered on the 8px row,
        # and the 5px shield bar is drawn directly underneath it after GAUGE_BACK.
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead_gauge.png", "height": 7, "ascent": 7,
         "chars": gauge_chars(GAUGE_BASE)},
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead_shield.png", "height": 5, "ascent": -1,
         "chars": gauge_chars(SHIELD_BASE)},
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead_cast.png", "height": 5, "ascent": 5,
         "chars": gauge_chars(CAST_BASE)},
        {"type": "space", "advances": {GAUGE_BACK: -(GAUGE_WIDTH + 1)}},
        *pixel_font, {"type": "reference", "id": "minecraft:default"},
    ]}
    for provider in font["providers"]:
        # The client rejects the whole font when a bitmap provider breaks this rule.
        if provider["type"] == "bitmap" and provider["ascent"] > provider.get("height", 8):
            raise ValueError(f"Bitmap ascent exceeds height: {provider['file']}")
    outputs[FONT / "mob_overhead.json"] = json.dumps(font, ensure_ascii=True, indent=2) + "\n"

    hd_font = json.loads((FONT / "quest_hud.json").read_text(encoding="utf-8"))["providers"]
    glyphs = atlas_glyphs(next(p for p in hd_font if p.get("file", "").endswith("/quest_hud_text_hd.png")))
    glyphs.update(atlas_glyphs(pixel_font[-1]))
    names = BEDROCK_GLYPHS.read_text(encoding="utf-8").strip()
    if len(names) != len(set(names)) or len(names) + len(symbols) > 256:
        raise ValueError("Mob name glyphs exceed the available unique EA page positions")
    for index, char in enumerate(names, len(symbols)):
        page.paste(glyphs[char], (index % 16 * 16, index // 16 * 16))
    outputs[ROOT / "bedrock/font/glyph_EA.png"] = page

    textures = {
        "mob_telegraph_lane": animated([lane(pulse, DANGER_RIM, DANGER_EDGE, DANGER_BODY) for pulse in PULSE]),
        "mob_telegraph_lane_fill": lane_fill(),
        "mob_telegraph_circle": animated([circle(pulse) for pulse in PULSE]),
        "mob_telegraph_circle_fill": circle_fill(),
    }
    for name in TELEGRAPHS:
        outputs[ITEM_TEXTURES / f"{name}.png"] = textures[name]
        if textures[name].height > textures[name].width:
            outputs[ITEM_TEXTURES / f"{name}.png.mcmeta"] = json.dumps(
                {"animation": {"frametime": 3, "interpolate": True}}, indent=1) + "\n"
        outputs[MODELS / f"{name}.json"] = json.dumps(flat_model(name), indent=2) + "\n"
        outputs[ITEMS / f"{name}.json"] = json.dumps(
            {"model": {"type": "minecraft:model", "model": f"astralrecord:item/{name}"}}, indent=2) + "\n"
    return outputs


def animated(frames):
    sheet = Image.new("RGBA", (frames[0].width, frames[0].height * len(frames)))
    for index, frame in enumerate(frames):
        sheet.paste(frame, (0, index * frame.height))
    return sheet


def lane(pulse, rim, edge, body):
    """U runs across the lane and V along it. Only the long edges carry detail so stretching is safe."""
    image = Image.new("RGBA", (32, 32))
    pixels = image.load()
    for x in range(32):
        side = min(x, 31 - x)
        if side <= 1:
            colour = (*rim, round(235 * pulse))
        elif side == 2:
            colour = (*edge, round(150 * pulse))
        else:
            colour = (*body, round(110 - 60 * (side - 3) / 12))
        for y in range(32):
            pixels[x, y] = colour
    return image


def lane_fill():
    image = Image.new("RGBA", (32, 32))
    pixels = image.load()
    for x in range(32):
        side = min(x, 31 - x)
        alpha = 200 if side <= 1 else round(130 - 34 * (side - 2) / 13)
        for y in range(32):
            pixels[x, y] = (*CHARGE, alpha)
    return image


def disc(size, shade):
    """Supersampled disc. shade(r) returns the RGBA of the unit radius r, or None outside it."""
    image = Image.new("RGBA", (size, size))
    pixels = image.load()
    samples = 4
    for y in range(size):
        for x in range(size):
            colour, coverage = None, 0
            for sy in range(samples):
                for sx in range(samples):
                    dx = (x + (sx + .5) / samples) / size * 2 - 1
                    dy = (y + (sy + .5) / samples) / size * 2 - 1
                    radius = math.hypot(dx, dy)
                    if radius <= 1:
                        coverage += 1
                        if colour is None or radius < colour[0]:
                            colour = (radius, shade(radius))
            if colour:
                red, green, blue, alpha = colour[1]
                pixels[x, y] = (red, green, blue, round(alpha * coverage / samples ** 2))
    return image


def circle(pulse):
    def shade(radius):
        if radius >= .9:
            return (*DANGER_RIM, round(235 * pulse))
        if radius >= .84:
            return (*DANGER_EDGE, round(140 * pulse))
        return (*DANGER_BODY, round(40 + 70 * (radius / .84) ** 2))
    return disc(64, shade)


def circle_fill():
    return disc(64, lambda radius: (*CHARGE, 190 if radius >= .9 else 120))


def flat_model(name):
    face = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{name}"},
        "elements": [{"from": [0, 7.99, 0], "to": [16, 8.01, 16], "shade": False, "light_emission": 15,
                      "faces": {"up": face, "down": face}}],
    }


def atlas_glyphs(provider):
    with Image.open(TEXTURE / provider["file"].split("/")[-1]) as image:
        rows = provider["chars"]
        width, height = image.width // len(rows[0]), image.height // len(rows)
        return {
            char: image.crop((x * width, y * height, (x + 1) * width, (y + 1) * height))
            .resize((16, 16), Image.Resampling.NEAREST)
            for y, row in enumerate(rows) for x, char in enumerate(row) if char != "\0"
        }


def same(path, data):
    if not path.is_file():
        return False
    if isinstance(data, Image.Image):
        with Image.open(path) as current:
            return current.size == data.size and current.convert("RGBA").tobytes() == data.convert("RGBA").tobytes()
    return path.read_text(encoding="utf-8") == data


def tinted(image, colour):
    """Multiply like the client text colour does. Alpha is multiplied by 255, so it is unchanged."""
    return ImageChops.multiply(image, Image.new("RGBA", image.size, (*colour, 255)))


def preview(outputs):
    """Static drawing of the distributed glyphs and textures, not a client capture."""
    scale = 4
    gauges = outputs[TEXTURE / "mob_overhead_gauge.png"]
    shields = outputs[TEXTURE / "mob_overhead_shield.png"]
    casts = outputs[TEXTURE / "mob_overhead_cast.png"]
    warning = outputs[TEXTURE / "mob_overhead_warning.png"]

    def cell(atlas, height, filled):
        x, y = filled % GAUGE_COLUMNS * GAUGE_WIDTH, filled // GAUGE_COLUMNS * height
        return atlas.crop((x, y, x + GAUGE_WIDTH, y + height))

    rows = []
    for health, shield in ((40, None), (26, None), (8, None), (31, 18)):
        row = Image.new("RGBA", (GAUGE_WIDTH + 2, 14))
        row.alpha_composite(cell(gauges, 7, health), (0, 0))
        if shield is not None:
            row.alpha_composite(cell(shields, 5, shield), (0, 8))
        rows.append(row.resize((row.width * scale, row.height * scale), Image.Resampling.NEAREST))
    for progress, colour in ((12, (255, 170, 0)), (34, (255, 85, 51))):
        row = Image.new("RGBA", (GAUGE_WIDTH + 2, 10))
        row.alpha_composite(tinted(cell(casts, 5, progress), colour), (0, 0))
        rows.append(row.resize((row.width * scale, row.height * scale), Image.Resampling.NEAREST))
        icon = Image.new("RGBA", (GAUGE_WIDTH + 2, 10))
        icon.alpha_composite(tinted(warning, colour), (0, 0))
        rows.append(icon.resize((icon.width * scale, icon.height * scale), Image.Resampling.NEAREST))

    textures = [outputs[ITEM_TEXTURES / f"{name}.png"] for name in TELEGRAPHS]
    lane_frame = textures[0].crop((0, 64, 32, 96))
    circle_frame = textures[2].crop((0, 128, 64, 192))
    lane_x = 16 + (GAUGE_WIDTH + 2) * scale + 32
    circle_x = lane_x + 64 + 32
    size = (circle_x + 192 + 16, max(16 + len(rows) * 14 * scale, 16 + 320) + 16)
    canvas = Image.new("RGBA", size, (48, 56, 46, 255))
    y_cursor = 16
    for row in rows:
        canvas.alpha_composite(row, (16, y_cursor))
        y_cursor += row.height + 8
    lane_preview = Image.new("RGBA", (32, 160))
    lane_preview.alpha_composite(lane_frame.resize((32, 160), Image.Resampling.NEAREST))
    fill_preview = textures[1].resize((24, 96), Image.Resampling.NEAREST)
    lane_preview.alpha_composite(fill_preview, (4, 64))
    canvas.alpha_composite(lane_preview.resize((64, 320), Image.Resampling.NEAREST), (lane_x, 16))
    disc_preview = circle_frame.copy()
    fill = textures[3].resize((36, 36), Image.Resampling.LANCZOS)
    disc_preview.alpha_composite(fill, (14, 14))
    canvas.alpha_composite(disc_preview.resize((192, 192), Image.Resampling.NEAREST), (circle_x, 16))
    return canvas


if __name__ == "__main__":
    sys.exit(main())
