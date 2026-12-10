"""Regenerate the vanilla-style pixel glyph atlases and Bedrock's slot meshes.

Only Python's standard library is needed. The generated assets are tracked;
the pack build does not require Python.
"""

from pathlib import Path
import json
import struct
import zlib

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / "assets/astralrecord"
BEDROCK = ROOT / "bedrock"
SLOTS = 17
CELL_WIDTH = 8
CELL_HEIGHT = 8
JAVA_HEIGHT = 8
JAVA_ASCENT = 7
BEDROCK_WIDTH = 128
BEDROCK_HEIGHT = 16
BEDROCK_GLYPHS = "0123456789,\u2212\u2726\u25c7.<"

# Texture order matches the style codes in DisplayTextService.
STYLE_TEXTURES = ("normal", "critical", "shield", "burning", "shocked", "poison", "condition", "pet", "pet")
# Flat vanilla-style RGB fills; Bedrock drop shadows use c // 4 just like Minecraft's font renderer.
PALETTES = {
    "normal": (255, 255, 255),
    "critical": (255, 170, 0),
    "shield": (85, 255, 255),
    "burning": (255, 136, 51),
    "shocked": (196, 140, 255),
    "poison": (85, 255, 85),
    "condition": (255, 140, 210),
    "pet": (85, 255, 170),
}
STYLE_ICONS = {
    "burning": "\u25b2",
    "shocked": "\u26a1",
    "poison": "\u25cb",
    "condition": "\u25c8",
    "pet": "\u273f",
}
JAVA_GLYPHS = BEDROCK_GLYPHS + "".join(STYLE_ICONS.values())
# The Java client tints this flat white glyph mask and applies TextDisplay's native drop shadow.
JAVA_FILL = (255, 255, 255)


def write(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(content)


def write_text(path, content):
    if path.is_file() and b"\r\n" in path.read_bytes():
        content = content.replace("\n", "\r\n")
    write(path, content.encode("utf-8"))


def write_json(path, obj):
    write_text(path, json.dumps(obj, ensure_ascii=True, indent=2) + "\n")


def png(path, width, height, rows):
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))

    write(path, b"\x89PNG\r\n\x1a\n"
          + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
          + chunk(b"IDAT", zlib.compress(b"".join(b"\0" + bytes(row) for row in rows), 9))
          + chunk(b"IEND", b""))


def read_glyphs():
    """Load one labeled 8x8 pixel grid per glyph. # is foreground and . is transparent."""
    source = Path(__file__).with_name("damage-number-glyphs.txt")
    glyphs = {}
    for block in source.read_text(encoding="utf-8").strip().split("\n\n"):
        character, *rows = block.splitlines()
        if len(character) != 1 or character not in JAVA_GLYPHS or character in glyphs:
            raise ValueError(f"Unexpected glyph {character!r} in {source.name}")
        if len(rows) != CELL_HEIGHT or any(
            len(row) != CELL_WIDTH or not set(row).issubset(".#") for row in rows
        ):
            raise ValueError(f"Invalid {CELL_WIDTH}x{CELL_HEIGHT} mask for {character!r}")
        glyphs[character] = rows
    if glyphs.keys() != set(JAVA_GLYPHS):
        raise ValueError(f"Missing glyphs in {source.name}: {set(JAVA_GLYPHS) - glyphs.keys()}")
    return glyphs


def java_atlas(path, characters, glyphs):
    width = len(characters) * CELL_WIDTH
    rows = [bytearray(width * 4) for _ in range(CELL_HEIGHT)]
    for index, character in enumerate(characters):
        mask = glyphs[character]
        for y in range(CELL_HEIGHT):
            for x, pixel in enumerate(mask[y]):
                if pixel != "#":
                    continue
                offset = (index * CELL_WIDTH + x) * 4
                rows[y][offset:offset + 4] = (*JAVA_FILL, 255)
    png(path, width, CELL_HEIGHT, rows)


def bedrock_atlas(path, characters, glyphs, fill):
    rows = [bytearray(BEDROCK_WIDTH * 4) for _ in range(BEDROCK_HEIGHT)]
    shadow = tuple(channel // 4 for channel in fill)
    for index, character in enumerate(characters):
        mask = glyphs[character]
        active_xs = [x for y in range(CELL_HEIGHT) for x, pixel in enumerate(mask[y]) if pixel == "#"]
        min_x = min(active_xs)
        max_x = max(active_xs)
        # Center the glyph + 1px drop shadow horizontally inside the fixed-pitch Bedrock slot.
        shadowed_width = (max_x - min_x + 1) + 1
        shift_x = (CELL_WIDTH - shadowed_width) // 2 - min_x
        for y in range(CELL_HEIGHT):
            for x, pixel in enumerate(mask[y]):
                if pixel != "#":
                    continue
                sx = x + shift_x + 1
                sy = y + 1
                if 0 <= sx < CELL_WIDTH and 0 <= sy < CELL_HEIGHT:
                    offset = (index * CELL_WIDTH + sx) * 4
                    rows[sy][offset:offset + 4] = (*shadow, 255)
        for y in range(CELL_HEIGHT):
            for x, pixel in enumerate(mask[y]):
                if pixel != "#":
                    continue
                fx = x + shift_x
                if 0 <= fx < CELL_WIDTH:
                    offset = (index * CELL_WIDTH + fx) * 4
                    rows[y][offset:offset + 4] = (*fill, 255)
    png(path, BEDROCK_WIDTH, BEDROCK_HEIGHT, rows)


def model_and_controller():
    geometry = {
        "format_version": "1.12.0",
        "minecraft:geometry": [{
            "description": {"identifier": "geometry.astralrecord.damage_number",
                            "texture_width": BEDROCK_WIDTH, "texture_height": BEDROCK_HEIGHT,
                            "visible_bounds_width": 6.5, "visible_bounds_height": 4,
                            "visible_bounds_offset": [0, 0.8, 0]},
            "bones": [],
        }],
    }
    bones = geometry["minecraft:geometry"][0]["bones"]
    for name, parent in (("rise", None), ("billboard", "rise"), ("impact", "billboard"), ("line", "impact")):
        bones.append({"name": name, **({"parent": parent} if parent else {}), "pivot": [0, 0, 0]})
    controller = {
        "arrays": {"textures": {"Array.styles": [f"Texture.{style}" for style in STYLE_TEXTURES]}},
        "geometry": "Geometry.default",
        "materials": [{"*": "Material.default"}],
        "textures": ["Array.styles[variable.style]"],
        "color": {"r": 1, "g": 1, "b": 1, "a": "1.0 - variable.fade * variable.fade"},
        "ignore_lighting": True,
        "part_visibility": [],
    }
    for slot in range(SLOTS):
        # The billboard shows the south face to the camera. Screen-right is positive X.
        x = round(slot * 2.7 - 1.4, 3)
        for glyph in range(len(BEDROCK_GLYPHS)):
            name = f"slot_{slot}_glyph_{glyph}"
            bones.append({
                "name": name, "parent": "line", "pivot": [0, 0, 0],
                "cubes": [{"origin": [x, -1.4, -0.125], "size": [2.8, 2.8, 0.125],
                           "uv": {"south": {"uv": [glyph * CELL_WIDTH, 0],
                                            "uv_size": [CELL_WIDTH, CELL_HEIGHT]}}}],
            })
            controller["part_visibility"].append({
                name: f"variable.length > {slot} && query.property('astralrecord:glyph_{slot}') == {glyph}"
            })
    # Keep the repeated entries on single lines so slot/glyph diffs stay readable.
    def compact_entries(obj, key, path):
        lines = json.dumps(obj, indent=2).splitlines()
        start = next(i for i, line in enumerate(lines) if line.strip() == f'"{key}": [')
        prefix = lines[start][:-len(lines[start].lstrip())]
        end = next(i for i in range(start + 1, len(lines)) if lines[i].startswith(prefix + "]"))
        entries = json.loads("[" + "\n".join(lines[start + 1:end]) + "]")
        lines[start + 1:end] = [prefix + "  " + json.dumps(entry) + ("," if i < len(entries) - 1 else "")
                                for i, entry in enumerate(entries)]
        write_text(path, "\n".join(lines) + "\n")

    compact_entries(geometry, "bones", BEDROCK / "models/entity/damage_number.geo.json")
    compact_entries({"format_version": "1.8.0",
                     "render_controllers": {"controller.render.astralrecord.damage_number": controller}},
                    "part_visibility", BEDROCK / "render_controllers/damage_number.render_controllers.json")


if __name__ == "__main__":
    glyphs = read_glyphs()
    write_json(JAVA / "font/damage_number.json", {
        "providers": [
            {"type": "space", "advances": {" ": 4}},
            {"type": "bitmap", "file": "astralrecord:font/damage_number.png",
             "height": JAVA_HEIGHT, "ascent": JAVA_ASCENT, "chars": [JAVA_GLYPHS]},
            {"type": "reference", "id": "minecraft:default"},
        ],
    })
    java_atlas(JAVA / "textures/font/damage_number.png", JAVA_GLYPHS, glyphs)
    for style, fill in PALETTES.items():
        # Styles with an icon reuse the shield mark's cell and mesh.
        characters = BEDROCK_GLYPHS.replace("\u25c7", STYLE_ICONS.get(style, "\u25c7"))
        bedrock_atlas(BEDROCK / f"textures/entity/damage_number/{style}.png", characters, glyphs, fill)
    model_and_controller()
