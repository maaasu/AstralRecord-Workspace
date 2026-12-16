"""Generate the Java dodge-charge bitmap and a preview using its GUI geometry."""

import argparse
import io
import json
import runpy
from pathlib import Path
from zipfile import ZipFile

from PIL import Image, ImageDraw

PACK = Path(__file__).resolve().parents[2]
FONT = PACK / 'assets/astralrecord/font/dodge_charges.json'
ATLAS = PACK / 'assets/astralrecord/textures/font/dodge_charges.png'
MARKER = PACK / 'versions/dodge-charges-hud-version.txt'
GLYPH = 0xE120
STEPS = 6
SIZE = 12
TILE = 48
RED = 227
START = '    // BEGIN ASTRALRECORD DODGE CHARGES HUD V2\n'
END = '    // END ASTRALRECORD DODGE CHARGES HUD V2\n'
VERSION = b'2'
ATTACK_RIGHT = 1
OPEN_RIGHT = 2
OFFHAND_RIGHT = 3
ATTACK_LEFT_OFFSET = 97
ATTACK_SIZE = 18


def layout_code(maximum, hotbar_mode):
    return (hotbar_mode << 3) | maximum


def valid_layout(layout):
    return 1 <= (layout & 7) <= 6 and ATTACK_RIGHT <= (layout >> 3) <= OFFHAND_RIGHT


def attack_indicator_rect(width, height):
    return width // 2 + ATTACK_LEFT_OFFSET, height - 20, ATTACK_SIZE, ATTACK_SIZE


def placement(width, height, layout):
    """Return the origin, tile size, stride, columns and bounds of the charge grid."""
    maximum, hotbar_mode = layout & 7, layout >> 3
    x = width // 2 + 94
    if hotbar_mode == ATTACK_RIGHT:
        x = width // 2 + ATTACK_LEFT_OFFSET + ATTACK_SIZE + 3
    elif hotbar_mode == OFFHAND_RIGHT:
        x += 30
    location_left = max(188, width - 180)
    location_bottom = min(432, height - (134 if location_left < width / 2 + 154 else 4))
    limit = width - 4
    top = height - 4 - SIZE
    row_width = 14 * maximum - 2
    if top >= 4 and x + row_width <= limit and (x + row_width <= location_left or top >= location_bottom + 4):
        return x, top, SIZE, 14, maximum, row_width, SIZE

    columns = min(3, maximum, (limit - x + 1) // 8)
    if columns > 0:
        grid_height = 8 * ((maximum + columns - 1) // columns) - 1
        if x + 8 * columns - 1 > location_left and height - 4 - grid_height < location_bottom + 4:
            columns = min(columns, (location_left - x + 1) // 8)
        if columns > 0:
            grid_height = 8 * ((maximum + columns - 1) // columns) - 1
            top = height - 4 - grid_height
            if top >= 4:
                return x, top, 7, 8, columns, 8 * columns - 1, grid_height
    return x, height - 4, 0, 0, 1, 0, 0


def geometry(marker, width, height):
    red, slot, layout = marker
    if red != RED or not valid_layout(layout) or not 0 <= slot < (layout & 7):
        return None
    x, y, size, stride, columns, _, _ = placement(width, height, layout)
    return (x + stride * (slot % columns), y + stride * (slot // columns), size, size), (255,) * 4


def injection(version):
    guard = '#if defined(IS_GUI)' if version in ('26.2', '26.3') else '#if 1'
    vertex = 'gl_VertexIndex' if version == '26.3' else 'gl_VertexID'
    fog = '' if version in ('26.2', '26.3') else '        sphericalVertexDistance = 0.0;\n        cylindricalVertexDistance = 0.0;\n'
    return START + f'''{guard}
    // R=227: green is the charge slot. R=226: blue's low 3 bits are the ring layer.
    // Layout: three bits for maximum charges, then the right-side vanilla HUD mode.
    int dodgeLayout = questType == 226 ? questCode.b >> 3 : questCode.b;
    int dodgeMaximum = dodgeLayout & 7;
    int dodgeHotbarMode = dodgeLayout >> 3;
    bool dodgeLayoutValid = dodgeMaximum >= 1 && dodgeMaximum <= 6
        && dodgeHotbarMode >= {ATTACK_RIGHT} && dodgeHotbarMode <= {OFFHAND_RIGHT};
    bool dodgeGlyph = questType == {RED} && dodgeLayoutValid && questCode.g < dodgeMaximum;
    bool dodgeRing = questType == 226 && dodgeLayoutValid;
    vec4 dodgeBounds = vec4(0.0);
    if (questProjection && (dodgeGlyph || dodgeRing)
            && questScreen.y > questHeight + 4000.0 && questScreen.y < questHeight + 4120.0) {{
        vec2 viewport = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        float screenWidth = floor(viewport.x + 0.5);
        float screenHeight = floor(questHeight + 0.5);
        float hotbarCenter = floor(screenWidth * 0.5);
        // Vanilla places a hotbar attack indicator opposite the main hand, even with an empty offhand.
        float left = hotbarCenter + (dodgeHotbarMode == {OFFHAND_RIGHT} ? 124.0
            : dodgeHotbarMode == {ATTACK_RIGHT} ? {ATTACK_LEFT_OFFSET + ATTACK_SIZE + 3}.0 : 94.0);
        float locationLeft = max(188.0, screenWidth - 180.0);
        float locationBottom = min(432.0,
            screenHeight - (locationLeft < screenWidth * 0.5 + 154.0 ? 134.0 : 4.0));
        float limit = screenWidth - 4.0;
        float top = screenHeight - 16.0;
        float rowRight = left + float(14 * dodgeMaximum - 2);
        bool row = top >= 4.0 && rowRight <= limit && (rowRight <= locationLeft || top >= locationBottom + 4.0);
        int columns = dodgeMaximum;
        float stride = 14.0;
        float size = 12.0;
        float gridWidth = rowRight - left;
        float gridHeight = size;
        if (!row) {{
            columns = min(min(3, dodgeMaximum), int(floor((limit - left + 1.0) / 8.0)));
            if (columns > 0) {{
                int rows = (dodgeMaximum + columns - 1) / columns;
                if (left + float(8 * columns - 1) > locationLeft
                        && screenHeight - 4.0 - float(8 * rows - 1) < locationBottom + 4.0) {{
                    columns = min(columns, int(floor((locationLeft - left + 1.0) / 8.0)));
                }}
            }}
            columns = max(0, columns);
            int rows = (dodgeMaximum + columns - 1) / max(1, columns);
            gridWidth = float(8 * columns - 1);
            gridHeight = float(8 * rows - 1);
            top = screenHeight - 4.0 - gridHeight;
            stride = 8.0;
            size = columns > 0 && top >= 4.0 ? 7.0 : 0.0;
        }}
        if (size > 0.0) {{
            dodgeBounds = vec4(left, top, left + gridWidth, top + gridHeight);
        }} else {{
            columns = 1;
            stride = 0.0;
            top = screenHeight - 4.0;
        }}
        if (dodgeGlyph) {{
            vec2 origin = vec2(left, top);
            origin += stride * vec2(questCode.g % columns, questCode.g / columns);
            int corner = {vertex} & 3;
            if ((questScreen.y - questHeight > 4037.0) != (corner == 1 || corner == 2)) {{
                corner ^= 2;
            }}
            vec2 pixel = origin + size * vec2(corner >= 2 ? 1.0 : 0.0,
                corner == 1 || corner == 2 ? 1.0 : 0.0);
            gl_Position.xy = (vec2(-1.0, 1.0) + pixel / viewport * vec2(2.0, -2.0)) * gl_Position.w;
            vertexColor = vec4(1.0, 1.0, 1.0, Color.a);
{fog}        }}
    }}
#endif
''' + END


def atlas_image():
    atlas = Image.new('RGBA', ((STEPS + 1) * TILE, TILE))
    for stage in range(STEPS + 1):
        tile = Image.new('RGBA', (TILE, TILE))
        draw = ImageDraw.Draw(tile)
        rim = [(24, 2), (39, 10), (45, 24), (39, 38), (24, 46), (9, 38), (3, 24), (9, 10)]
        core = [(24, 10), (37, 18), (38, 29), (24, 39), (10, 29), (11, 18)]
        draw.polygon(rim, fill='#091622')
        draw.line(rim + rim[:1], fill='#d4a75b' if stage == STEPS else '#607389', width=3)
        draw.polygon(core, fill='#263847')
        if stage:
            charge = Image.new('L', tile.size)
            ImageDraw.Draw(charge).polygon(core, fill=255)
            cutoff = 40 - 5 * stage
            charge.paste(0, (0, 0, TILE, cutoff))
            tile.paste('#84ddd8' if stage == STEPS else '#559b9b', (0, 0, TILE, TILE), charge)
            if stage == STEPS:
                draw.line([(14, 21), (24, 11), (35, 18)], fill='#dcfaf1', width=3)
        # The bitmap provider measures the nonzero alpha edge. The text fragment discards alpha 1.
        tile.putpixel((TILE - 1, TILE - 1), (255, 255, 255, 1))
        atlas.paste(tile, (stage * TILE, 0))
    return atlas


def generate(check):
    atlas = atlas_image()
    font = {'providers': [
        {'type': 'space', 'advances': {chr(GLYPH + STEPS + 1): -(SIZE + 1)}},
        {'type': 'bitmap', 'file': 'astralrecord:font/dodge_charges.png',
         'height': SIZE, 'ascent': -4096,
         'chars': [''.join(chr(GLYPH + step) for step in range(STEPS + 1))]},
    ]}
    buffer = io.BytesIO()
    atlas.save(buffer, format='PNG')
    font_text = json.dumps(font, indent=2) + '\n'
    if check:
        assert FONT.read_text(encoding='utf-8') == font_text, f'Stale {FONT}'
        assert ATLAS.read_bytes() == buffer.getvalue(), f'Stale {ATLAS}'
        assert MARKER.read_bytes() == VERSION, f'Stale {MARKER}'
    else:
        FONT.write_text(font_text, encoding='utf-8', newline='\n')
        ATLAS.write_bytes(buffer.getvalue())
        MARKER.write_bytes(VERSION)
    for stage in range(STEPS + 1):
        cell = atlas.crop((stage * TILE, 0, (stage + 1) * TILE, TILE))
        assert cell.getchannel('A').getbbox()[2] == TILE


def preview(path, client_jar):
    with Image.open(ATLAS) as atlas:
        tiles = [atlas.crop((index * TILE, 0, (index + 1) * TILE, TILE))
                 for index in range(STEPS + 1)]
    # Use the same placement and artwork as the deployed action ring.
    ring_geometry = runpy.run_path(str(PACK / 'scripts/generate-quest-hud-java.py'))['ring_geometry']
    ring_atlas = PACK / 'assets/astralrecord/textures/font/action_ring_cooldown.png'
    with Image.open(ring_atlas) as source:
        ring_hub = source.crop((448, 112, 560, 224))
        ring_ready = source.crop((336, 112, 448, 224))
    sprites = PACK / 'assets/minecraft/textures/gui/sprites/hud'

    def sprite(name, size):
        with Image.open(sprites / name) as source:
            return source.convert('RGBA').resize(size, Image.Resampling.NEAREST)

    hotbar = sprite('hotbar.png', (182, 22))
    offhand_frame = sprite('hotbar_offhand_right.png', (29, 24))
    with ZipFile(client_jar) as vanilla:
        def vanilla_sprite(name):
            with Image.open(io.BytesIO(vanilla.read(f'assets/minecraft/textures/gui/sprites/hud/{name}.png'))) as source:
                return source.convert('RGBA')

        attack_background = vanilla_sprite('hotbar_attack_indicator_background')
        attack_progress = vanilla_sprite('hotbar_attack_indicator_progress').crop((0, 9, 18, 18))

    crop = 86
    examples = (
        (640, 360, ATTACK_RIGHT, [6, 6, 3, 0, 0, 0]),
        (444, 250, OPEN_RIGHT, [6]),
        (320, 180, OFFHAND_RIGHT, [6, 6, 3, 0, 0, 0]),
        (271, 180, OFFHAND_RIGHT, [6]),
        (271, 180, OFFHAND_RIGHT, [6, 6, 3, 0, 0, 0]),
    )
    line_height = crop * 2 + 4
    sheet = Image.new('RGBA', (1280, line_height * len(examples) + 74), '#172732')
    for index, (width, height, mode, stages) in enumerate(examples):
        layout = layout_code(len(stages), mode)
        y_offset = index * line_height
        scene = Image.new('RGBA', (width, crop), '#263948')
        scene.alpha_composite(hotbar, (width // 2 - 91, crop - 22))
        if mode == OFFHAND_RIGHT:
            scene.alpha_composite(offhand_frame, (width // 2 + 91, crop - 24))
        if mode == ATTACK_RIGHT:
            x, y, _, _ = attack_indicator_rect(width, height)
            scene.alpha_composite(attack_background, (x, y - height + crop))
            scene.alpha_composite(attack_progress, (x, y - height + crop + 9))
        for slot, stage in enumerate(stages):
            (x, y, size, _), _ = geometry((RED, slot, layout), width, height)
            cell = tiles[stage].copy()
            cell.putpixel((TILE - 1, TILE - 1), (0, 0, 0, 0))
            if size:
                scene.alpha_composite(cell.resize((size, size), Image.Resampling.LANCZOS),
                                      (x, y - height + crop))
        for slot, tile in ((8, ring_hub), (80, ring_ready), (81, ring_ready), (82, ring_ready)):
            (x, y, size, _), _ = ring_geometry((226, slot, layout << 3), width, height)
            if size:
                tile = tile.resize((round(size), round(size)), Image.Resampling.LANCZOS)
                scene.alpha_composite(tile, (round(x), round(y - height + crop)))
        sheet.alpha_composite(scene.resize((width * 2, crop * 2), Image.Resampling.NEAREST), (0, y_offset))
        ImageDraw.Draw(sheet).text((4, y_offset + 4), f'{width} x {height} (2x)', fill='white')
    atlas_top = line_height * len(examples) + 4
    for stage, tile in enumerate(tiles):
        sheet.alpha_composite(tile, (4 + stage * 58, atlas_top))
        ImageDraw.Draw(sheet).text((19 + stage * 58, atlas_top + 53), str(stage), fill='white')
    sheet.save(path)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--preview', type=Path)
    parser.add_argument('--client-jar', type=Path, help='Official Java client JAR for the vanilla attack indicator sprite')
    args = parser.parse_args()
    if args.preview and not args.client_jar:
        parser.error('--preview requires --client-jar')
    generate(args.check)
    if args.preview:
        preview(args.preview, args.client_jar)
