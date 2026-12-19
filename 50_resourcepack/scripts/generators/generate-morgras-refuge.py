"""Build the Morgras moss-tomb refuge slab, iron grave-lantern and root/stone ward (Java pack version 3)."""

import argparse
import itertools
import json
import math
from io import BytesIO
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2] / 'assets/astralrecord'
NAME = 'morgras_refuge'
FACES = ('up', 'down', 'north', 'south', 'east', 'west')

# モス・トゥームの地下遺跡（mossy stone bricks / soul lantern / rooted dirt）と揃えた配色
PALETTE = {
    'iron': (54, 58, 60),       # 錆びた古鉄の枠・鎖
    'root': (82, 58, 36),       # 這う古根
    'stone': (86, 92, 84),      # 苔むした遺跡石
    'moss_dark': (42, 68, 34),  # 深い暗苔
    'moss': (88, 132, 54),      # 苔の縁取り・紋様
    'soul': (108, 166, 158),    # 落ち着いたソウルランタンの墓火
    'light': (196, 224, 148),   # 安全床の芯（淡い胞子灯）
}


def texture():
    atlas = Image.new('RGBA', (64, 64))
    for i, rgb in enumerate(PALETTE.values()):
        for x, y in itertools.product(range(8), repeat=2):
            light = ((x * 13 + y * 7 + x * y) % 19) - 9
            atlas.putpixel((i * 8 + x, 32 + y), tuple(max(0, min(255, c + light)) for c in rgb) + (255,))
    # 地下墓所の床に馴染む苔石タイル: 暗い石縁と這う苔の中に、淡い胞子灯のひし形紋が段階点灯する
    for stage in range(3):
        tile = Image.new('RGBA', (16, 16))
        d = ImageDraw.Draw(tile)
        d.rectangle((0, 0, 15, 15), fill=(46, 54, 44, 196), outline=PALETTE['moss_dark'])
        d.rectangle((1, 1, 14, 14), outline=PALETTE['stone'])
        # 四隅の古苔のかたまりと鉄鋲
        for dx, dy in [(1, 1), (1, -1), (-1, 1), (-1, -1)]:
            cx = 2 if dx > 0 else 13
            cy = 2 if dy > 0 else 13
            tile.putpixel((cx, cy), PALETTE['iron'] + (255,))
            tile.putpixel((cx + dx, cy), PALETTE['moss_dark'] + (255,))
            tile.putpixel((cx, cy + dy), PALETTE['moss_dark'] + (255,))
            tile.putpixel((cx + dx, cy + dy), PALETTE['moss'] + (255,))
        # 段階的に中心から外側へ灯る墓火・胞子のひし形紋
        for radius in range(1, 5):
            if radius <= stage + 1:
                colour = PALETTE['light' if radius == 1 or stage == 2 else 'soul']
            else:
                colour = PALETTE['moss']
            d.line([(8, 7 - radius), (8 + radius, 7), (8, 7 + radius), (8 - radius, 7), (8, 7 - radius)],
                   fill=colour)
        tile.putpixel((8, 7), PALETTE['light'] + (255,))
        atlas.alpha_composite(tile, (16 * stage, 0))
    return atlas


def box(lo, hi, surface, angle=0, emission=0):
    if isinstance(surface, int):
        u = 4 * surface
        uv = [u, 0, u + 4, 4]
        faces = ('up', 'down')
        light = 12
    else:
        u = 2 * list(PALETTE).index(surface)
        uv = [u, 8, u + 2, 10]
        faces = FACES
        light = emission
    entry = {'from': lo, 'to': hi, 'shade': light == 0, 'light_emission': light,
             'faces': {f: {'uv': uv, 'texture': '#badge'} for f in faces}}
    if angle:
        entry['rotation'] = {'angle': angle, 'axis': 'y', 'origin': [8, 8, 8]}
    return entry


def tile(stage):
    # 苔石の基盤に、低い苔むした石柱の隅石を置く（派手な金の鋲は使わない）
    parts = [box([0, 8, 0], [16, 8.08, 16], stage)]
    for x, z in itertools.product((0.8, 13.2), repeat=2):
        parts.append(box([x, 8.08, z], [x + 2.0, 8.6, z + 2.0], 'stone'))
        parts.append(box([x + 0.25, 8.6, z + 0.25], [x + 1.75, 8.95, z + 1.75], 'moss_dark'))
        if stage >= 1:
            parts.append(box([x + 0.55, 8.95, z + 0.55], [x + 1.45, 9.2, z + 1.45],
                             'light' if stage == 2 else 'soul', emission=14))
    return parts


def lantern(stage):
    # 古鉄の檻に淡い魂火を封じた地下墓所の吊り灯籠。降下に合わせて古根と鉄の飾り爪が開く。
    parts = [
        # 上部の鎖・笠
        box([7.2, 14.5, 7.2], [8.8, 18.0, 8.8], 'iron'),
        box([4.2, 12.2, 4.2], [11.8, 14.5, 11.8], 'iron'),
        box([5.2, 14.0, 5.2], [10.8, 15.2, 10.8], 'moss_dark'),
        # 下部の台座と石の重り
        box([4.4, 2.0, 4.4], [11.6, 3.8, 11.6], 'iron'),
        box([5.8, 0.2, 5.8], [10.2, 2.0, 10.2], 'stone'),
        box([7.0, -2.0, 7.0], [9.0, 0.2, 9.0], 'moss_dark'),
        # 中央の墓火・胞子灯の芯（暗所でも安全地帯がひと目で分かるよう発光）
        box([5.6, 4.2, 5.6], [10.4, 11.8, 10.4], 'soul', emission=14),
        box([6.6, 5.2, 6.6], [9.4, 10.8, 9.4], 'light', emission=15),
    ]
    # 鉄の四隅フレーム
    for cx, cz in itertools.product((4.5, 10.3), repeat=2):
        parts.append(box([cx, 3.8, cz], [cx + 1.2, 12.2, cz + 1.2], 'iron'))
    # 降下に応じて外へ開く古根・鉄の飾り爪（ステージ 0 → 1 → 2）
    for axis in ('x', 'z'):
        for sign in (-1, 1):
            for n in range(3):
                reach = 4.5 + n * 1.15 + stage * 0.65
                xy = [8.0, 8.0]
                xy[0 if axis == 'x' else 1] += sign * reach
                x, z = xy
                y = 3.5 + n * 2.1
                mat = 'root' if n == 0 else 'moss' if n == 1 else ('light' if stage == 2 else 'soul')
                em = 13 if n == 2 else 0
                parts.append(box([x - 0.85, y, z - 0.85], [x + 0.85, y + 1.8, z + 0.85], mat, emission=em))
    return parts


def ward():
    # 着弾時に安全床の周囲から立ち上がる、苔むした墓石と古根の護り壁（派手なミント盾を廃止）
    parts = []
    for axis in ('x', 'z'):
        for sign in (-1, 1):
            for n in range(-3, 4):
                height = 5.5 + (3 - abs(n)) * 1.6
                wide = 8.0 + n * 2.9
                edge = 8.0 + sign * 12.2
                x, z = (wide, edge) if axis == 'x' else (edge, wide)
                mat = 'stone' if n % 2 == 0 else 'root'
                parts.append(box(
                    [x - 1.35, 3.5, z - 0.85] if axis == 'x' else [x - 0.85, 3.5, z - 1.35],
                    [x + 1.35, 3.5 + height, z + 0.85] if axis == 'x' else [x + 0.85, 3.5 + height, z + 1.35],
                    mat,
                ))
                cap_mat = 'moss' if abs(n) > 1 else 'soul'
                parts.append(box(
                    [x - 1.1, 3.5 + height, z - 0.7] if axis == 'x' else [x - 0.7, 3.5 + height, z - 1.1],
                    [x + 1.1, 4.9 + height, z + 0.7] if axis == 'x' else [x + 0.7, 4.9 + height, z + 1.1],
                    cap_mat,
                    emission=12 if cap_mat == 'soul' else 0,
                ))
            # 四方の基点に立つ古鉄の墓標
            px, pz = (8.0, 8.0 + sign * 12.2) if axis == 'x' else (8.0 + sign * 12.2, 8.0)
            parts.append(box([px - 1.0, 3.5, pz - 1.0], [px + 1.0, 14.5, pz + 1.0], 'iron'))
            parts.append(box([px - 0.65, 14.5, pz - 0.65], [px + 0.65, 16.0, pz + 0.65], 'light', emission=14))
    return parts


def model(elements):
    return {'ambientocclusion': False, 'textures': {'badge': 'astralrecord:item/' + NAME}, 'elements': elements}


def files():
    output = {}
    png = BytesIO()
    texture().save(png, format='PNG', optimize=True)
    output[ROOT / 'textures/item' / (NAME + '.png')] = png.getvalue()

    def write(path, value):
        output[path] = (json.dumps(value, indent=2) + '\n').encode()

    for shape, models in [('tile', [tile(i) for i in range(3)]), ('lantern', [lantern(i) for i in range(3)]),
                          ('ward', [ward()])]:
        name = f'{NAME}_{shape}'
        refs = []
        for i, elements in enumerate(models):
            part = name + (f'_{i}' if i else '')
            write(ROOT / 'models/item' / (part + '.json'), model(elements))
            refs.append({'type': 'minecraft:model', 'model': 'astralrecord:item/' + part})
        case = refs[0] if len(refs) == 1 else {
            'type': 'minecraft:range_dispatch', 'property': 'minecraft:custom_model_data',
            'index': 0, 'fallback': refs[0],
            'entries': [{'threshold': i, 'model': refs[i]} for i in range(1, len(refs))]}
        write(ROOT / 'items' / (name + '.json'), {'model': case})
    return output


def preview(path):
    """Project the exported cuboids and their atlas texels into four fixed isometric views."""
    atlas = Image.open(ROOT / 'textures/item' / (NAME + '.png')).convert('RGBA')
    width, height = 248, 265
    image = Image.new('RGB', (width * 4, height), (34, 38, 34))
    font = None
    for candidate in ('C:/Windows/Fonts/meiryo.ttc', '/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc'):
        if Path(candidate).exists():
            font = ImageFont.truetype(candidate, 14)
            break

    def project(x, y, z):
        return (width / 2 + (x - z) * 3.4, height - 51 + (x + z) * 1.55 - y * 3.2)

    specs = {'up': (1, 0, 2), 'south': (2, 0, 1), 'east': (0, 2, 1)}
    for panel, title in enumerate(('予兆の開始', '墓火の灯籠が下降', '着弾直前', '着弾・護り壁')):
        stage = min(panel, 2)
        cell = Image.new('RGB', (width, height), (34, 38, 34))
        draw = ImageDraw.Draw(cell, 'RGBA')
        polygons = []

        def add_shape(shape, frame, offset, yaw=0):
            suffix = f'_{frame}' if frame else ''
            data = json.loads((ROOT / 'models/item' / f'{NAME}_{shape}{suffix}.json').read_text())
            for part in data['elements']:
                def scene(coords):
                    x, y, z = (n - 8 for n in coords)
                    a = math.radians(yaw + part.get('rotation', {}).get('angle', 0))
                    return (x * math.cos(a) + z * math.sin(a) + offset[0], y + offset[1],
                            -x * math.sin(a) + z * math.cos(a) + offset[2])

                for face, (fixed, u, v) in specs.items():
                    spec = part['faces'].get(face)
                    if not spec:
                        continue
                    lo, hi = part['from'], part['to']
                    a, b, c, d = [round(n * 4) for n in spec['uv']]
                    step = 1 if shape == 'tile' and face == 'up' else max(1, (c - a) // 2)
                    for px in range(a, c, step):
                        for py in range(b, d, step):
                            colour = atlas.getpixel((px, py))
                            if not colour[3]:
                                continue
                            ps = []
                            for du, dv in [(0, 0), (step, 0), (step, step), (0, step)]:
                                vec = list(lo)
                                vec[fixed] = hi[fixed]
                                vec[u] = lo[u] + (hi[u] - lo[u]) * min(1, (px + du - a) / (c - a))
                                vec[v] = lo[v] + (hi[v] - lo[v]) * min(1, (py + dv - b) / (d - b))
                                ps.append(scene(vec))
                            shade = 1 if face == 'up' else 0.87 if face == 'south' else 0.75
                            rgba = tuple(round(n * shade) for n in colour[:3]) + (colour[3],)
                            polygons.append((sum(x + z + y * 0.65 for x, y, z in ps) / 4, [project(*p) for p in ps], rgba))

        for gx, gz in itertools.product(range(-2, 2), repeat=2):
            pts = [project((gx + x) * 16, 0, (gz + z) * 16) for x, z in [(0, 0), (1, 0), (1, 1), (0, 1)]]
            draw.polygon(pts, fill=(52, 58, 50), outline=(66, 74, 62))
        if panel < 3:
            for x, z in itertools.product((-8, 8), repeat=2):
                add_shape('tile', stage, (x, 0.55, z))
            add_shape('lantern', stage, (0, 16 * (3.15 - 1.15 * (panel / 2)), 0), 150 * panel / 2)
        else:
            add_shape('ward', 0, (0, 3, 0))
        for depth, points, colour in sorted(polygons, key=lambda row: row[0]):
            draw.polygon(points, fill=colour)
        if font:
            draw.text((10, 6), title, font=font, fill=(228, 232, 212))
        image.paste(cell, (panel * width, 0))
    image.save(path)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--preview')
    args = parser.parse_args()
    for path, content in files().items():
        if args.check:
            actual = path.read_bytes()
            if path.suffix == '.json':
                actual = actual.replace(b'\r\n', b'\n')
            if content != actual:
                raise SystemExit(f'stale: {path}')
        else:
            path.write_bytes(content)
    if args.preview:
        preview(args.preview)
