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

# Vanilla Minecraft UI palette (crisp black outline, stone bevel, vibrant heart/bossbar hues)
OUTLINE = (16, 16, 16, 255)
GAUGE_OUTLINE = (16, 16, 16, 175)
STONE_HI = (152, 152, 152, 175)
STONE_MID = (96, 96, 96, 175)
STONE_DARK = (56, 56, 56, 175)
EMPTY_NEUTRAL_HI = (50, 50, 50, 120)
EMPTY_NEUTRAL_MID = (36, 36, 36, 120)
EMPTY_NEUTRAL_LO = (24, 24, 24, 120)

GAUGE_FILL_ALPHA = 190
GAUGE_NOTCH_ALPHA = 150

SHIELD_HI, SHIELD_MID, SHIELD_LO = (130, 252, 255), (42, 206, 224), (20, 126, 146)
SHIELD_NOTCH = (14, 88, 104)
TINT_HI, TINT_MID, TINT_LO = (255, 255, 255), (224, 224, 224), (160, 160, 160)
TINT_NOTCH = (112, 112, 112)

# Minecraft-style square warning badge. White is tinted by the server; outline and '!' stay dark.
WARNING = (
    ".oooooo.",
    "o******o",
    "o**##**o",
    "o**##**o",
    "o******o",
    "o**##**o",
    "o******o",
    ".oooooo.",
)
WARNING_PALETTE = {".": (0, 0, 0, 0), "o": OUTLINE, "*": (255, 255, 255, 255), "#": (24, 24, 24, 255)}
WARNING_CHAR = "\ue003"
GAUGE_BACK = "\ue00f"
GAUGE_SEGMENTS = 15
GAUGE_SEG_WIDTH = 3
GAUGE_STEPS = GAUGE_SEGMENTS * GAUGE_SEG_WIDTH  # 45 exact 1px steps
GAUGE_WIDTH = GAUGE_SEGMENTS * GAUGE_SEG_WIDTH + (GAUGE_SEGMENTS - 1) + 6  # 65px (~1.2x of 55px)
GAUGE_COLUMNS = 7
GAUGE_BASE = 0xE010
SHIELD_BASE = 0xE040
CAST_BASE = 0xE070

TELEGRAPHS = (
    "mob_telegraph_lane",
    "mob_telegraph_lane_fill",
    "mob_telegraph_circle",
    "mob_telegraph_circle_fill",
    "mob_telegraph_surface",
    "mob_telegraph_surface_fill",
    "mob_telegraph_ring_border",
    "mob_telegraph_wedge",
    "mob_telegraph_wedge_fill",
)
TELEGRAPH_3D_TEXTURES = (
    "mob_telegraph_beam_air",
    "mob_telegraph_beam_air_fill",
    "mob_telegraph_sphere_air",
    "mob_telegraph_sphere_air_fill",
    "mob_telegraph_box_face",
    "mob_telegraph_box_fill",
)
TELEGRAPH_3D_MODELS = (
    "mob_telegraph_beam",
    "mob_telegraph_beam_fill",
    "mob_telegraph_sphere",
    "mob_telegraph_sphere_fill",
    "mob_telegraph_cuboid",
    "mob_telegraph_cuboid_fill",
    "mob_telegraph_cylinder",
    "mob_telegraph_cylinder_fill",
)
PULSE = (0.72, 0.86, 1.0, 0.86)
# Minecraft's item/entity translucent shaders discard fragments with alpha < 0.1 (~26/255).
AIR_MIN_ALPHA = 28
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
    """1x 8x8 vanilla Minecraft blocky gauge cell (used for non-cues / Bedrock fallback cells)."""
    image = Image.new("RGBA", (8, 8), (0, 0, 0, 0))
    px = image.load()
    for x in range(8):
        px[x, 1] = OUTLINE
        px[x, 6] = OUTLINE
    for y in range(1, 7):
        px[0, y] = OUTLINE
        px[7, y] = OUTLINE
    for x in range(1, 7):
        px[x, 2] = (255, 255, 255, 255) if lit else (64, 64, 64, 255)
        px[x, 3] = (228, 228, 228, 255) if lit else (42, 42, 42, 255)
        px[x, 4] = (212, 212, 212, 255) if lit else (36, 36, 36, 255)
        px[x, 5] = (148, 148, 148, 255) if lit else (24, 24, 24, 255)
    return image


def vanilla_heart() -> Image.Image:
    """8x8 vanilla Minecraft pixel heart icon at E000/EA00."""
    art = (
        ".oo..oo.",
        "oWHooRRo",
        "oWRRRRRo",
        "oRRRRRdo",
        ".oRRRdo.",
        "..oRdo..",
        "...oo...",
        "........",
    )
    pal = {
        ".": (0, 0, 0, 0),
        "o": OUTLINE,
        "W": (255, 255, 255, 255),
        "H": (255, 130, 130, 255),
        "R": (255, 19, 19, 255),
        "d": (180, 14, 14, 255),
    }
    image = Image.new("RGBA", (8, 8))
    for y, row in enumerate(art):
        for x, ch in enumerate(row):
            image.putpixel((x, y), pal[ch])
    return image


def segmented_gauge(
    filled: int,
    height: int,
    *,
    bar_hi,
    bar_mid,
    bar_lo,
    notch_lit,
) -> Image.Image:
    """1x semi-transparent vanilla Minecraft bossbar-style notched gauge (15 segments x 3px = 45 steps, 65px wide)."""
    w, h = GAUGE_WIDTH, height
    image = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = image.load()

    # Crisp square 1px semi-transparent black pixel outline (matching Minecraft HUD/bossbar aesthetic)
    for x in range(w):
        px[x, 0] = GAUGE_OUTLINE
        px[x, h - 1] = GAUGE_OUTLINE
    for y in range(h):
        px[0, y] = GAUGE_OUTLINE
        px[w - 1, y] = GAUGE_OUTLINE

    # Subtle 1px stone/iron end caps on left & right (x=1, w-2) and inner black divider (x=2, w-3)
    for y in range(1, h - 1):
        cap = STONE_HI if y == 1 else (STONE_DARK if y == h - 2 else STONE_MID)
        px[1, y] = cap
        px[w - 2, y] = cap
        px[2, y] = GAUGE_OUTLINE
        px[w - 3, y] = GAUGE_OUTLINE

    lit_px = max(0, min(GAUGE_STEPS, filled))
    inner_top = 1
    inner_bot = h - 2
    empty_hi = EMPTY_NEUTRAL_HI
    empty_mid = EMPTY_NEUTRAL_MID
    empty_lo = EMPTY_NEUTRAL_LO

    consumed = 0
    for segment in range(GAUGE_SEGMENTS):
        bx = 3 + segment * (GAUGE_SEG_WIDTH + 1)
        if segment > 0:
            # Fine notched style: subtle semi-transparent notch ticks between segments
            notch_x = bx - 1
            seg_lit = consumed < lit_px
            for y in range(inner_top, inner_bot + 1):
                if y == inner_top or y == inner_bot:
                    px[notch_x, y] = GAUGE_OUTLINE
                elif seg_lit:
                    px[notch_x, y] = (*notch_lit, GAUGE_NOTCH_ALPHA)
                else:
                    px[notch_x, y] = GAUGE_OUTLINE

        for dx in range(GAUGE_SEG_WIDTH):
            x = bx + dx
            if consumed + dx < lit_px:
                for y in range(inner_top, inner_bot + 1):
                    if y == inner_top:
                        colour = bar_hi
                    elif y == inner_bot and inner_bot > inner_top:
                        colour = bar_lo
                    else:
                        colour = bar_mid
                    px[x, y] = (*colour, GAUGE_FILL_ALPHA)
            else:
                for y in range(inner_top, inner_bot + 1):
                    if y == inner_top:
                        px[x, y] = empty_hi
                    elif y == inner_bot and inner_bot > inner_top:
                        px[x, y] = empty_lo
                    else:
                        px[x, y] = empty_mid
        consumed += GAUGE_SEG_WIDTH

    return image


def gauge_atlas(height: int, *, bar_hi, bar_mid, bar_lo, notch_lit) -> Image.Image:
    rows = math.ceil((GAUGE_STEPS + 1) / GAUGE_COLUMNS)
    cell_width, cell_height = GAUGE_WIDTH, height
    atlas = Image.new("RGBA", (cell_width * GAUGE_COLUMNS, cell_height * rows))
    for filled in range(GAUGE_STEPS + 1):
        tile = segmented_gauge(
            filled,
            height,
            bar_hi=bar_hi,
            bar_mid=bar_mid,
            bar_lo=bar_lo,
            notch_lit=notch_lit,
        )
        atlas.paste(tile, (filled % GAUGE_COLUMNS * cell_width, filled // GAUGE_COLUMNS * cell_height))
    return atlas


def gauge_chars(base: int) -> list[str]:
    chars = [chr(base + index) for index in range(GAUGE_STEPS + 1)]
    chars += ["\0"] * (-len(chars) % GAUGE_COLUMNS)
    return ["".join(chars[row:row + GAUGE_COLUMNS]) for row in range(0, len(chars), GAUGE_COLUMNS)]


def generate():
    outputs = {}
    symbols = (vanilla_heart(), small_cell(True), small_cell(False))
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
        7, bar_hi=TINT_HI, bar_mid=TINT_MID, bar_lo=TINT_LO, notch_lit=TINT_NOTCH
    )
    outputs[TEXTURE / "mob_overhead_shield.png"] = gauge_atlas(
        5, bar_hi=SHIELD_HI, bar_mid=SHIELD_MID, bar_lo=SHIELD_LO, notch_lit=SHIELD_NOTCH
    )
    outputs[TEXTURE / "mob_overhead_cast.png"] = gauge_atlas(
        5, bar_hi=TINT_HI, bar_mid=TINT_MID, bar_lo=TINT_LO, notch_lit=TINT_NOTCH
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
        "mob_telegraph_surface": animated([surface(pulse) for pulse in PULSE]),
        "mob_telegraph_surface_fill": surface_fill(),
        "mob_telegraph_ring_border": animated([ring_border(pulse) for pulse in PULSE]),
        "mob_telegraph_wedge": animated([wedge(pulse) for pulse in PULSE]),
        "mob_telegraph_wedge_fill": wedge_fill(),
        "mob_telegraph_beam_air": animated([beam_air(pulse) for pulse in PULSE]),
        "mob_telegraph_beam_air_fill": beam_air_fill(),
        "mob_telegraph_sphere_air": animated([sphere_air(pulse) for pulse in PULSE]),
        "mob_telegraph_sphere_air_fill": sphere_air_fill(),
        "mob_telegraph_box_face": animated([box_face(pulse) for pulse in PULSE]),
        "mob_telegraph_box_fill": box_fill(),
    }
    for name in TELEGRAPHS:
        outputs[ITEM_TEXTURES / f"{name}.png"] = textures[name]
        if textures[name].height > textures[name].width:
            outputs[ITEM_TEXTURES / f"{name}.png.mcmeta"] = json.dumps(
                {"animation": {"frametime": 3, "interpolate": True}}, indent=1) + "\n"
        model_data = flat_wedge_model(name) if "wedge" in name else flat_model(name)
        outputs[MODELS / f"{name}.json"] = json.dumps(model_data, indent=2) + "\n"
        outputs[ITEMS / f"{name}.json"] = json.dumps(
            {"model": {"type": "minecraft:model", "model": f"astralrecord:item/{name}"}}, indent=2) + "\n"
    for tex_name in TELEGRAPH_3D_TEXTURES:
        outputs[ITEM_TEXTURES / f"{tex_name}.png"] = textures[tex_name]
        if textures[tex_name].height > textures[tex_name].width:
            outputs[ITEM_TEXTURES / f"{tex_name}.png.mcmeta"] = json.dumps(
                {"animation": {"frametime": 3, "interpolate": True}}, indent=1) + "\n"
    models_3d = {
        "mob_telegraph_beam": beam_model("mob_telegraph_beam_air"),
        "mob_telegraph_beam_fill": beam_model("mob_telegraph_beam_air_fill"),
        "mob_telegraph_sphere": sphere_model("mob_telegraph_sphere_air"),
        "mob_telegraph_sphere_fill": sphere_model("mob_telegraph_sphere_air_fill"),
        "mob_telegraph_cuboid": cuboid_model("mob_telegraph_box_face"),
        "mob_telegraph_cuboid_fill": cuboid_model("mob_telegraph_box_fill"),
        "mob_telegraph_cylinder": cylinder_model("mob_telegraph_sphere_air", "mob_telegraph_beam_air"),
        "mob_telegraph_cylinder_fill": cylinder_model("mob_telegraph_sphere_air_fill", "mob_telegraph_beam_air_fill"),
    }
    for name in TELEGRAPH_3D_MODELS:
        outputs[MODELS / f"{name}.json"] = json.dumps(models_3d[name], indent=2) + "\n"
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
                        shaded = shade(radius)
                        if shaded is not None:
                            coverage += 1
                            if colour is None or radius < colour[0]:
                                colour = (radius, shaded)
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


def surface(pulse):
    """Borderless translucent danger surface tile for gap-free ring interiors."""
    return Image.new("RGBA", (32, 32), (*DANGER_BODY, round(72 * pulse)))


def surface_fill():
    """Borderless translucent amber-gold charge tile for gap-free ring fills."""
    return Image.new("RGBA", (32, 32), (*CHARGE, 108))


def ring_border(pulse):
    """Crisp thin circular border with transparent interior for exact ring outlines."""
    def shade(radius):
        if radius >= .955:
            return (*DANGER_RIM, round(240 * pulse))
        if radius >= .925:
            return (*DANGER_EDGE, round(155 * pulse))
        return None
    return disc(128, shade)


def wedge(pulse):
    """Supersampled isosceles triangle: apex at (0.5, 0) (V=0), base across [0, 1] at V=1."""
    size = 64
    samples = 4
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    px = image.load()
    for y in range(size):
        for x in range(size):
            cov = 0
            for sy in range(samples):
                for sx in range(samples):
                    u = (x + (sx + .5) / samples) / size
                    v = (y + (sy + .5) / samples) / size
                    if abs(u - .5) <= .5 * v:
                        cov += 1
            if cov:
                alpha = round((62 + 34 * (y / size)) * pulse * cov / samples ** 2)
                px[x, y] = (*DANGER_BODY, alpha)
    return image


def wedge_fill():
    size = 64
    samples = 4
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    px = image.load()
    for y in range(size):
        for x in range(size):
            cov = 0
            for sy in range(samples):
                for sx in range(samples):
                    u = (x + (sx + .5) / samples) / size
                    v = (y + (sy + .5) / samples) / size
                    if abs(u - .5) <= .5 * v:
                        cov += 1
            if cov:
                alpha = round((118 if y >= size - 4 else 98) * cov / samples ** 2)
                px[x, y] = (*CHARGE, alpha)
    return image


def beam_air(pulse):
    """High-transparency 3D beam/cylinder wall texture with a hollow interior to avoid layered opacity."""
    image = Image.new("RGBA", (32, 32), (0, 0, 0, 0))
    pixels = image.load()
    for x in range(32):
        side = min(x, 31 - x)
        if side <= 1:
            colour = (*DANGER_RIM, max(AIR_MIN_ALPHA, round(78 * pulse)))
        elif side == 2:
            colour = (*DANGER_EDGE, max(AIR_MIN_ALPHA, round(42 * pulse)))
        else:
            continue
        for y in range(32):
            pixels[x, y] = colour
    return image


def beam_air_fill():
    """High-transparency fill for 3D crossed-plane beams and cylinder walls."""
    image = Image.new("RGBA", (32, 32))
    pixels = image.load()
    for x in range(32):
        side = min(x, 31 - x)
        alpha = 56 if side <= 1 else AIR_MIN_ALPHA
        for y in range(32):
            pixels[x, y] = (*CHARGE, alpha)
    return image


def sphere_air(pulse):
    """High-transparency 3D sphere/cylinder cap ring with a clear interior."""
    def shade(radius):
        if radius >= .9:
            return (*DANGER_RIM, max(AIR_MIN_ALPHA, round(86 * pulse)))
        if radius >= .84:
            return (*DANGER_EDGE, max(AIR_MIN_ALPHA, round(44 * pulse)))
        return None
    return disc(64, shade)


def sphere_air_fill():
    return disc(64, lambda radius: (*CHARGE, 60 if radius >= .9 else AIR_MIN_ALPHA))


def box_face(pulse):
    """High-transparency 3D cuboid face with subtle glowing perimeter and clear interior."""
    image = Image.new("RGBA", (32, 32), (0, 0, 0, 0))
    px = image.load()
    for y in range(32):
        for x in range(32):
            edge = min(x, 31 - x, y, 31 - y)
            if edge <= 1:
                px[x, y] = (*DANGER_RIM, max(AIR_MIN_ALPHA, round(84 * pulse)))
            elif edge == 2:
                px[x, y] = (*DANGER_EDGE, max(AIR_MIN_ALPHA, round(44 * pulse)))
    return image


def box_fill():
    image = Image.new("RGBA", (32, 32))
    px = image.load()
    for y in range(32):
        for x in range(32):
            edge = min(x, 31 - x, y, 31 - y)
            px[x, y] = (*CHARGE, 58 if edge <= 1 else AIR_MIN_ALPHA)
    return image


def flat_model(name):
    face = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{name}"},
        "elements": [{"from": [0, 7.99, 0], "to": [16, 8.01, 16], "shade": False, "light_emission": 15,
                      "faces": {"up": face, "down": face}}],
    }


def flat_wedge_model(name):
    # ItemDisplay (FIXED) rotates the model 180 deg around Y, so model +Z faces -dir (cone apex)
    # and model -Z faces +dir (wide outer arc). Map texture V=0 (apex) to +Z and V=1 (base) to -Z.
    up = {"uv": [0, 16, 16, 0], "texture": "#0"}
    down = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{name}"},
        "elements": [{"from": [0, 7.99, 0], "to": [16, 8.01, 16], "shade": False, "light_emission": 15,
                      "faces": {"up": up, "down": down}}],
    }


def beam_model(tex_name):
    """3D volumetric crossed-plane tube along local Z axis (0..16)."""
    f = {"uv": [0, 0, 16, 16], "texture": "#0"}
    f90 = {"uv": [0, 0, 16, 16], "texture": "#0", "rotation": 90}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{tex_name}"},
        "elements": [
            {"from": [0, 7.99, 0], "to": [16, 8.01, 16], "shade": False, "light_emission": 15,
             "faces": {"up": f, "down": f}},
            {"from": [7.99, 0, 0], "to": [8.01, 16, 16], "shade": False, "light_emission": 15,
             "faces": {"east": f90, "west": f90}},
            {"from": [0, 7.99, 0], "to": [16, 8.01, 16], "shade": False, "light_emission": 15,
             "rotation": {"origin": [8, 8, 8], "axis": "z", "angle": 45},
             "faces": {"up": f, "down": f}},
            {"from": [0, 7.99, 0], "to": [16, 8.01, 16], "shade": False, "light_emission": 15,
             "rotation": {"origin": [8, 8, 8], "axis": "z", "angle": -45},
             "faces": {"up": f, "down": f}},
        ],
    }


def sphere_model(tex_name):
    """3D volumetric sphere composed of 3 orthogonal glowing circles."""
    f = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{tex_name}"},
        "elements": [
            {"from": [0, 7.99, 0], "to": [16, 8.01, 16], "shade": False, "light_emission": 15,
             "faces": {"up": f, "down": f}},
            {"from": [0, 0, 7.99], "to": [16, 16, 8.01], "shade": False, "light_emission": 15,
             "faces": {"north": f, "south": f}},
            {"from": [7.99, 0, 0], "to": [8.01, 16, 16], "shade": False, "light_emission": 15,
             "faces": {"east": f, "west": f}},
        ],
    }


def cuboid_model(tex_name):
    """3D volumetric translucent cuboid with bright edges on all 6 faces."""
    f = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{tex_name}"},
        "elements": [
            {"from": [0, 0, 0], "to": [16, 16, 16], "shade": False, "light_emission": 15,
             "faces": {"north": f, "south": f, "east": f, "west": f, "up": f, "down": f}},
        ],
    }


def cylinder_model(cap_tex, wall_tex):
    """3D volumetric cylinder with top/bottom glowing discs and crossed vertical walls."""
    fc = {"uv": [0, 0, 16, 16], "texture": "#0"}
    fw = {"uv": [0, 0, 16, 16], "texture": "#1"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{cap_tex}", "1": f"astralrecord:item/{wall_tex}"},
        "elements": [
            {"from": [0, 0.01, 0], "to": [16, 0.03, 16], "shade": False, "light_emission": 15,
             "faces": {"up": fc, "down": fc}},
            {"from": [0, 15.97, 0], "to": [16, 15.99, 16], "shade": False, "light_emission": 15,
             "faces": {"up": fc, "down": fc}},
            {"from": [0, 0, 7.99], "to": [16, 16, 8.01], "shade": False, "light_emission": 15,
             "faces": {"north": fw, "south": fw}},
            {"from": [7.99, 0, 0], "to": [8.01, 16, 16], "shade": False, "light_emission": 15,
             "faces": {"east": fw, "west": fw}},
            {"from": [0, 0, 7.99], "to": [16, 16, 8.01], "shade": False, "light_emission": 15,
             "rotation": {"origin": [8, 8, 8], "axis": "y", "angle": 45},
             "faces": {"north": fw, "south": fw}},
            {"from": [0, 0, 7.99], "to": [16, 16, 8.01], "shade": False, "light_emission": 15,
             "rotation": {"origin": [8, 8, 8], "axis": "y", "angle": -45},
             "faces": {"north": fw, "south": fw}},
        ],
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
    for health, colour, shield in (
        (GAUGE_STEPS, (85, 224, 104), None),
        (24, (240, 210, 70), None),
        (12, (240, 136, 56), None),
        (5, (232, 72, 72), None),
        (34, (85, 224, 104), 20),
    ):
        row = Image.new("RGBA", (GAUGE_WIDTH + 2, 14))
        row.alpha_composite(tinted(cell(gauges, 7, health), colour), (0, 0))
        if shield is not None:
            row.alpha_composite(cell(shields, 5, shield), (0, 8))
        rows.append(row.resize((row.width * scale, row.height * scale), Image.Resampling.NEAREST))
    for progress, colour in ((14, (255, 170, 0)), (38, (255, 85, 85))):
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
