"""Build the Morgras sanctuary mosaic, hanging lantern and impact ward (Java pack version 3)."""

import argparse
import itertools
import json
import math
from io import BytesIO
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1] / 'assets/astralrecord'
NAME = 'morgras_refuge'
FACES = ('up', 'down', 'north', 'south', 'east', 'west')
PALETTE = {
    'bronze': (141, 92, 37), 'gold': (251, 198, 83), 'stone': (30, 70, 65),
    'jade': (43, 171, 150), 'mint': (132, 251, 216), 'light': (255, 246, 197),
}


def texture():
    atlas = Image.new('RGBA', (64, 64))
    for i, rgb in enumerate(PALETTE.values()):
        for x, y in itertools.product(range(8), repeat=2):
            light = ((x * 13 + y * 7 + x * y) % 19) - 8
            atlas.putpixel((i * 8 + x, 32 + y), tuple(max(0, min(255, c + light)) for c in rgb) + (255,))
    # Transparent corners reveal the arena rock, while the nested leaf seals keep the refuge footprint readable.
    for stage in range(3):
        tile = Image.new('RGBA', (16, 16))
        d = ImageDraw.Draw(tile)
        d.rectangle((0, 0, 15, 15), fill=(28, 112, 100, 175), outline=PALETTE['mint'])
        for n in range(3):
            for dx, dy in [(1, 1), (1, -1), (-1, 1), (-1, -1)]:
                cx, cy = (1 if dx > 0 else 14), (1 if dy > 0 else 14)
                tile.putpixel((cx + n * dx, cy), PALETTE['gold'] + (255,))
                tile.putpixel((cx, cy + n * dy), PALETTE['gold'] + (255,))
        for radius in range(1, 5):
            colour = PALETTE['light' if radius <= stage + 1 else 'jade']
            d.line([(8, 7-radius), (8+radius, 7), (8, 7+radius), (8-radius, 7), (8, 7-radius)],
                   fill=colour)
        atlas.alpha_composite(tile, (16 * stage, 0))
    return atlas


def box(lo, hi, surface, angle=0):
    if isinstance(surface, int):
        u = 4 * surface
        uv = [u, 0, u + 4, 4]
        faces = ('up', 'down')
    else:
        u = 2 * list(PALETTE).index(surface)
        uv = [u, 8, u + 2, 10]
        faces = FACES
    entry = {'from': lo, 'to': hi, 'shade': False, 'light_emission': 15,
             'faces': {f: {'uv': uv, 'texture': '#badge'} for f in faces}}
    if angle:
        entry['rotation'] = {'angle': angle, 'axis': 'y', 'origin': [8, 8, 8]}
    return entry


def tile(stage):
    parts = [box([0, 8, 0], [16, 8.08, 16], stage)]
    for x, z in itertools.product((1, 13), repeat=2):
        parts.append(box([x, 8.09, z], [x+2, 8.65, z+2], 'bronze'))
        parts.append(box([x+.35, 8.65, z+.35], [x+1.65, 8.9, z+1.65], 'gold'))
    return parts


def lantern(stage):
    # A stepped, suspended crystal and a downward bronze arrow. Each pair of wings unfolds towards impact.
    parts = []
    for y, size, height, mat in [(-3, 1, 2, 'light'), (-1, 2, 2, 'mint'), (1, 3, 2, 'gold'),
                                 (3, 4, 2, 'bronze'), (5, 4.6, 5, 'jade'), (10, 4.2, 1, 'gold'),
                                 (11, 3.6, 2, 'mint'), (13, 2.4, 2, 'light'), (15, 1, 2, 'gold')]:
        parts.append(box([8-size, y, 8-size], [8+size, y+height, 8+size], mat, 45))
    for axis in ('x', 'z'):
        for sign in (-1, 1):
            for n in range(3):
                reach = 4.8 + n * 1.35 + stage * .5
                xy = [8, 8]
                xy[0 if axis == 'x' else 1] += sign * reach
                x, z = xy
                y = 3 + 2*n
                parts.append(box([x-1, y, z-1], [x+1, y+2, z+1], 'gold' if n < 2 else 'light'))
    return parts


def ward():
    # Four faceted, open shields lift off the OLD island during the five-tick impact.
    parts = []
    for axis in ('x', 'z'):
        for sign in (-1, 1):
            for n in range(-3, 4):
                tip = 5 + abs(n) * 2
                wide = 8 + n * 3
                edge = 8 + sign * 12.5
                x, z = (wide, edge) if axis == 'x' else (edge, wide)
                for y, height, colour in [(tip, 2.4, 'mint'), (tip+2.4, .9, 'light')]:
                    parts.append(box([x-1.7, y, z-.7] if axis == 'x' else [x-.7, y, z-1.7],
                                     [x+1.7, y+height, z+.7] if axis == 'x' else [x+.7, y+height, z+1.7], colour))
            x, z = (8, 8+sign*12.5) if axis == 'x' else (8+sign*12.5, 8)
            parts.append(box([x-.8, 8.6, z-.8], [x+.8, 15.8, z+.8], 'gold'))
    return parts


def model(elements):
    return {'ambientocclusion': False, 'textures': {'badge': 'astralrecord:item/' + NAME}, 'elements': elements}


def files():
    output = {}
    png = BytesIO()
    texture().save(png, format='PNG', optimize=True)
    output[ROOT / 'textures/item' / (NAME+'.png')] = png.getvalue()

    def write(path, value):
        output[path] = (json.dumps(value, indent=2) + '\n').encode()

    for shape, models in [('tile', [tile(i) for i in range(3)]), ('lantern', [lantern(i) for i in range(3)]),
                          ('ward', [ward()])]:
        name = f'{NAME}_{shape}'
        refs = []
        for i, elements in enumerate(models):
            part = name + (f'_{i}' if i else '')
            write(ROOT / 'models/item' / (part+'.json'), model(elements))
            refs.append({'type': 'minecraft:model', 'model': 'astralrecord:item/' + part})
        case = refs[0] if len(refs) == 1 else {
            'type': 'minecraft:range_dispatch', 'property': 'minecraft:custom_model_data',
            'index': 0, 'fallback': refs[0],
            'entries': [{'threshold': i, 'model': refs[i]} for i in range(1, len(refs))]}
        write(ROOT / 'items' / (name+'.json'), {'model': case})
    return output


def preview(path):
    """Project the exported cuboids and their atlas texels into four fixed isometric views."""
    atlas = Image.open(ROOT / 'textures/item' / (NAME+'.png')).convert('RGBA')
    width, height = 248, 265
    image = Image.new('RGB', (width*4, height), (38, 40, 42))
    font = None
    for candidate in ('C:/Windows/Fonts/meiryo.ttc', '/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc'):
        if Path(candidate).exists():
            font = ImageFont.truetype(candidate, 14)
            break
    def project(x, y, z):
        return (width/2 + (x-z)*3.4, height-51 + (x+z)*1.55-y*3.2)
    # Visible face axes, matching Minecraft's face UV orientation.
    specs = {'up': (1, 0, 2), 'south': (2, 0, 1), 'east': (0, 2, 1)}
    for panel, title in enumerate(('予兆の開始', '灯籠が下降', '着弾直前', '着弾・護符が開く')):
        stage = min(panel, 2)
        cell = Image.new('RGB', (width, height), (38,40,42))
        draw = ImageDraw.Draw(cell, 'RGBA')
        polygons = []
        def add_shape(shape, frame, offset, yaw=0):
            suffix = f'_{frame}' if frame else ''
            data = json.loads((ROOT/'models/item'/f'{NAME}_{shape}{suffix}.json').read_text())
            for part in data['elements']:
                def scene(coords):
                    x,y,z = (n-8 for n in coords)
                    a = math.radians(yaw + part.get('rotation', {}).get('angle',0))
                    return (x*math.cos(a)+z*math.sin(a)+offset[0],y+offset[1],
                            -x*math.sin(a)+z*math.cos(a)+offset[2])
                for face,(fixed,u,v) in specs.items():
                    spec = part['faces'].get(face)
                    if not spec: continue
                    lo,hi = part['from'],part['to']
                    a,b,c,d = [round(n*4) for n in spec['uv']]
                    step=1 if shape=='tile' and face=='up' else max(1,(c-a)//2)
                    for px in range(a,c,step):
                        for py in range(b,d,step):
                            colour = atlas.getpixel((px, py))
                            if not colour[3]: continue
                            ps=[]
                            for du,dv in [(0,0),(step,0),(step,step),(0,step)]:
                                vec=list(lo);vec[fixed]=hi[fixed]
                                vec[u]=lo[u]+(hi[u]-lo[u])*min(1,(px+du-a)/(c-a))
                                vec[v]=lo[v]+(hi[v]-lo[v])*min(1,(py+dv-b)/(d-b))
                                ps.append(scene(vec))
                            shade=1 if face=='up' else .87 if face=='south' else .75
                            rgba=tuple(round(n*shade) for n in colour[:3])+(colour[3],)
                            polygons.append((sum(x+z+y*.65 for x,y,z in ps)/4,[project(*p) for p in ps],rgba))
        # Context floor uses a neutral block grid.
        for gx,gz in itertools.product(range(-2,2),repeat=2):
            pts=[project((gx+x)*16,0,(gz+z)*16) for x,z in [(0,0),(1,0),(1,1),(0,1)]]
            draw.polygon(pts,fill=(55,60,62),outline=(72,76,78))
        if panel < 3:
            for x, z in itertools.product((-8,8), repeat=2):
                add_shape('tile', stage, (x, .55, z))
            add_shape('lantern', stage, (0, 16*(3.15-1.15*(panel/2)), 0), 150*panel/2)
        else:
            add_shape('ward', 0, (0, 3, 0))
        for depth,points,colour in sorted(polygons,key=lambda row:row[0]):
            draw.polygon(points,fill=colour)
        if font: draw.text((10,6), title, font=font, fill=(245,238,210))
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
            if path.suffix == '.json': actual = actual.replace(b'\r\n', b'\n')
            if content != actual: raise SystemExit(f'stale: {path}')
        else:
            path.write_bytes(content)
    if args.preview: preview(args.preview)
