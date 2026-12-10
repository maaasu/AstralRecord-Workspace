"""Author the shared action-ring HUD layers and Java bitmap font from the skill sprites."""

import argparse
import base64
from hashlib import sha256
from io import BytesIO
import json
import math
from pathlib import Path
from fractions import Fraction

from PIL import Image, ImageDraw


ROOT = Path(__file__).resolve().parents[2]
ART = ROOT / "sources/action-ring-hud"
SIZE = 96
SCALE = 3
CENTER = 48
SLOTS = 8
COLUMNS = 16
GOLD = (224, 178, 84, 255)
GOLD_BRIGHT = (247, 222, 152, 255)
BRONZE = (132, 88, 38, 255)
WALNUT_DARK = (32, 19, 11, 255)
OBSIDIAN = (24, 19, 17, 255)
BURGUNDY = (108, 24, 34, 255)
TEAL_GEM = (47, 174, 188, 255)
TEAL_GLINT = (146, 232, 238, 255)
TIMER = (72, 194, 206, 255)
STATES = {
    "cooldown": ((232, 174, 78, 255), "clock"),
    "mana": ((168, 130, 228, 255), "drop"),
    "energy": ((96, 214, 158, 255), "bolt"),
    "blocked": ((222, 86, 98, 255), "cross"),
}


def direction_name(slot, count):
    turn = Fraction(slot, count)
    if SLOTS % turn.denominator == 0:
        return str(int(turn * SLOTS))
    return f"n{turn.denominator}_{turn.numerator}"


def point(slot, radius, count):
    angle = math.tau * slot / count
    return CENTER + math.sin(angle) * radius, CENTER - math.cos(angle) * radius


class Canvas:
    def __init__(self):
        self.image = Image.new("RGBA", (SIZE * SCALE, SIZE * SCALE))
        self.draw = ImageDraw.Draw(self.image)

    @staticmethod
    def scaled(values):
        return tuple(round(value * SCALE) for value in values)

    def polygon(self, points, color, outline=None):
        self.draw.polygon([self.scaled(p) for p in points], fill=color, outline=outline, width=SCALE)

    def line(self, points, color, width=1):
        self.draw.line([self.scaled(p) for p in points], fill=color, width=round(width * SCALE))

    def ellipse(self, x, y, radius, color, outline=None, width=1):
        self.draw.ellipse(self.scaled((x-radius, y-radius, x+radius, y+radius)),
                          fill=color, outline=outline, width=round(width * SCALE))

    def arc(self, x, y, radius, start, stop, color, width=1):
        self.draw.arc(self.scaled((x-radius, y-radius, x+radius, y+radius)),
                      start, stop, color, round(width * SCALE))

    def rect(self, box, color, radius=0):
        self.draw.rounded_rectangle(self.scaled(box), round(radius*SCALE), fill=color)

    def image96(self):
        return self.image.resize((SIZE, SIZE), Image.Resampling.LANCZOS)


def diamond(x, y, r):
    return [(x, y-r), (x+r, y), (x, y+r), (x-r, y)]


def cut_square(x, y, r, cut):
    return [(x-r+cut,y-r), (x+r-cut,y-r), (x+r,y-r+cut), (x+r,y+r-cut),
            (x+r-cut,y+r), (x-r+cut,y+r), (x-r,y+r-cut), (x-r,y-r+cut)]


def opening(frame, count):
    art = Canvas()
    progress = (frame + 1) / 8
    ease = 1 - (1-progress)**2
    radius = 22 + 21 * ease
    fade = round(255 * ease)
    # Interior rings remain faint so the scenery and crosshair read through the center.
    art.ellipse(CENTER, CENTER, 22 * ease, (20, 15, 13, round(44*ease)),
                (128, 90, 44, round(135*ease)))
    art.ellipse(CENTER, CENTER, radius-2, None, (36, 22, 14, round(205*ease)))
    for slot in range(count):
        angle = slot * 360 / count - 90
        extent = 7 + 13 * ease
        art.arc(CENTER, CENTER, radius, angle-extent, angle+extent, (32, 19, 11, fade), 2.6)
        art.arc(CENTER, CENTER, radius-0.4, angle-extent, angle+extent, (138, 94, 42, fade))
        art.arc(CENTER, CENTER, radius-0.4, angle-9*ease, angle+9*ease, (206, 162, 76, fade))
        x, y = point(slot, 14 + 16 * ease, count)
        border = (134, 94, 44, round(228 * ease))
        art.polygon(cut_square(x,y,10.4*ease,3.2*ease), (22,17,15,round(138*ease)), border)
        art.polygon(cut_square(x,y,8.7*ease,2.6*ease), (34,22,20,round(146*ease)))
        dx, dy = point(slot, radius, count)
        art.polygon(diamond(dx,dy,2.5*ease), (48,28,14,fade))
        art.polygon(diamond(dx,dy,1.8*ease), (47,174,188,fade))
        art.polygon(diamond(dx,dy,0.85*ease), (146,232,238,fade))
    return art.image96()


def confirmed(frame):
    art = Canvas()
    progress = frame / 7
    x, y = CENTER, 40
    pulse = 17 + math.sin(math.pi * progress) * 4
    art.ellipse(x, y, pulse+3, None, (228, 178, 82, round(105*(1-progress))), 1.2)
    art.ellipse(x, y, 16, (44, 16, 21, 176), (154, 102, 42, 255), 1.9)
    art.ellipse(x, y, 13.3, None, (242, 210, 136, 180))
    for quarter in range(4):
        angle = quarter * 90 - 90
        art.arc(x,y,17,angle-19,angle+19,GOLD,1.4)
        phase = math.radians(angle) + math.pi*progress/6
        dx, dy = x+math.cos(phase)*pulse, y+math.sin(phase)*pulse
        art.polygon(diamond(dx,dy,1.9), (48, 28, 14, 255))
        art.polygon(diamond(dx,dy,1.3), TEAL_GLINT if quarter % 2 else GOLD_BRIGHT)
    return art.image96()


def selected(slot, count, flash=None):
    art = Canvas()
    x, y = point(slot, 30, count)
    angle = slot * 360 / count - 90
    art.arc(CENTER,CENTER,43,angle-19,angle+19,(92,24,30,255),3.5)
    art.arc(CENTER,CENTER,43,angle-16,angle+16,GOLD,1.7)
    art.polygon(cut_square(x,y,11.2,3.4), (68,22,28,142), GOLD)
    art.polygon(cut_square(x,y,9.3,2.6), (30,20,18,136))
    dx, dy = point(slot,43,count)
    art.polygon(diamond(dx,dy,3.5), (68,20,26,255), GOLD)
    art.polygon(diamond(dx,dy,1.8), GOLD_BRIGHT)
    if flash is not None:
        pulse = (244, 168, 96)[flash]
        art.arc(CENTER,CENTER,40-flash,angle-16,angle+16,(247,222,152,pulse),1.4)
        art.polygon(diamond(dx,dy,2.4-flash*0.25), (255,242,202,pulse))
    return art.image96()


def status(slot, name, count):
    art = Canvas()
    color, symbol = STATES[name]
    x, y = point(slot, 41, count)
    art.polygon(diamond(x,y,5.5), (22,15,12,255), color)
    if symbol == "clock":
        art.ellipse(x,y,2.7,None,color,0.8)
        art.line([(x,y-1.6),(x,y),(x+1.1,y+0.8)],color,0.8)
    elif symbol == "drop":
        art.polygon([(x,y-3),(x+2.2,y),(x+1.5,y+2.2),(x-1.5,y+2.2),(x-2.2,y)],color)
    elif symbol == "bolt":
        art.polygon([(x+0.6,y-3.2),(x-2.2,y+0.3),(x-0.1,y+0.3),
                     (x-0.6,y+3.2),(x+2.2,y-0.5),(x+0.2,y-0.5)],color)
    else:
        art.line([(x-1.6,y-1.6),(x+1.6,y+1.6)],color,1.2)
        art.line([(x+1.6,y-1.6),(x-1.6,y+1.6)],color,1.2)
    return art.image96()


def gauge(x, y, width, fraction, color):
    art = Canvas()
    left, right = x - width/2, x + width/2
    art.rect((left, y-1.9, right, y+1.9), (22,15,12,255), 1.6)
    if fraction:
        art.rect((left+0.9, y-0.9, left+0.9+(width-1.8)*fraction, y+0.9), color, 0.55)
    return art.image96()


def layers(count):
    prefix = "opening" if count == SLOTS else f"opening_n{count}"
    for frame in range(8):
        yield f"{prefix}_{frame}", 0xe401+frame, opening(frame, count)
        yield f"confirmed_{frame}", 0xe409+frame, confirmed(frame)
    for slot in range(count):
        direction = direction_name(slot, count)
        yield f"selected_{direction}", 0xe420+slot, selected(slot, count)
        for frame in range(3):
            yield f"selected_{direction}_{frame}", 0xe4d0+slot*3+frame, selected(slot,count,frame)
        for index, name in enumerate(STATES):
            yield f"{name}_{direction}", 0xe428+index*8+slot, status(slot,name,count)
        x, y = point(slot, 17, count)
        for step in range(1,11):
            yield f"gauge_{direction}_{step}", 0xe470+slot*10+step-1, gauge(x,y,11,step/10,GOLD)
    for step in range(25):
        yield f"timer_{step}", 0xe450+step, gauge(CENTER,50,20,step/24,TIMER)


def skill_layer(tile, slot, count):
    x, y = (CENTER, 40) if slot == SLOTS else point(slot, 30, count)
    size = 22 if slot == SLOTS else 18
    cell = Image.new("RGBA", (SIZE, SIZE))
    cell.alpha_composite(tile.resize((size,size),Image.Resampling.LANCZOS),
                         (round(x-size/2),round(y-size/2)))
    return cell


def png(image):
    stream = BytesIO()
    image.save(stream, format="PNG", optimize=True)
    return stream.getvalue()


def atlas(cells):
    rows = math.ceil(len(cells) / COLUMNS)
    image = Image.new("RGBA", (SIZE * COLUMNS, SIZE * rows))
    chars = []
    for row in range(rows):
        text = []
        for col in range(COLUMNS):
            index = row*COLUMNS+col
            code, cell = cells[index] if index < len(cells) else (0, None)
            text.append(chr(code))
            if cell is not None:
                image.paste(cell,(col*SIZE,row*SIZE))
                # Bitmap advances use rightmost nontransparent source pixel. The
                # one-alpha pixel is visually negligible and fixes advance at 49.
                image.putpixel(((col+1)*SIZE-1,(row+1)*SIZE-1),(0,0,0,1))
        chars.append("".join(text))
    return image, chars


def outputs():
    tiles = json.loads((ROOT/"bedrock/action-ring-icon-tiles.json").read_bytes())
    skills = {int(key):base64.b64decode(value) for key,value in tiles.items()}
    skill_images = {key: Image.open(BytesIO(data)).convert("RGBA") for key,data in skills.items()}
    artifacts = {}
    default_layers = {}

    def atlas_provider(name, cells):
        image, chars = atlas(cells)
        path = ART/"java"/f"{name}.png"
        if path not in artifacts:
            artifacts[path] = png(image)
        return {"type":"bitmap", "file":f"astralrecord:font/action_ring_hud/{name}.png",
                "height":48, "ascent":24, "chars":chars}

    # Smaller layouts inherit the shared timer, confirmation, and top slot.
    # Different layouts with the same direction also share one skill texture.
    for count in [SLOTS, *range(1, SLOTS)]:
        suffix = "" if count == SLOTS else f"_{count}"
        providers = []
        if count == SLOTS:
            providers.append({"type":"space","advances":{"\ue400":-49}})
        cells = []
        for name, code, image in layers(count):
            path = ART/f"{name}.png"
            if path not in artifacts:
                artifacts[path] = png(image)
            if default_layers.get(code) != name:
                cells.append((code, image))
            if count == SLOTS:
                default_layers[code] = name
        providers.append(atlas_provider(f"ring{suffix}", cells))
        slots = range(SLOTS + 1) if count == SLOTS else range(1, count)
        for slot in slots:
            direction = str(SLOTS) if slot == SLOTS else direction_name(slot, count)
            icons = [(0xe800+slot*256+key, skill_layer(image,slot,count))
                     for key,image in sorted(skill_images.items())]
            providers.append(atlas_provider(f"skills_{direction}", icons))
        if count != SLOTS:
            providers.append({"type":"reference", "id":"astralrecord:action_ring_hud"})
        artifacts[ART/"java"/f"action_ring_hud{suffix}.json"] = (
            json.dumps({"providers":providers},indent=2)+"\n").encode()
    artifacts[ART/"java/skill_tiles.sha256.json"] = (
        json.dumps({key:sha256(data).hexdigest() for key,data in sorted(skills.items())},indent=2)+"\n").encode()
    return artifacts


def preview(path):
    tiles = json.loads((ROOT/"bedrock/action-ring-icon-tiles.json").read_bytes())
    sheet = Image.new("RGB",(784,448),(22,18,16))
    draw = ImageDraw.Draw(sheet)
    for index, count in enumerate([2, 3, 4, 5, 6, 7, 8, 0]):
        x = 8 + (index % 4)*194
        y = (index // 4)*224
        draw.text((x+3,y+8), str(count) if count else "OK", fill=(242,214,138))
        if count:
            image = opening(7,count)
            image.alpha_composite(selected(1,count,1))
            for slot in range(count):
                key = str((5,6,7,8,9,10,11,1)[slot])
                tile=Image.open(BytesIO(base64.b64decode(tiles[key]))).convert("RGBA")
                image.alpha_composite(skill_layer(tile,slot,count))
            if count >= 5:
                image.alpha_composite(status(2,"cooldown",count))
                image.alpha_composite(gauge(*point(2,17,count),11,0.6,GOLD))
            image.alpha_composite(gauge(CENTER,50,20,0.75,TIMER))
        else:
            image = confirmed(6)
            tile=Image.open(BytesIO(base64.b64decode(tiles["6"]))).convert("RGBA")
            image.alpha_composite(skill_layer(tile,SLOTS,SLOTS))
        image = image.resize((192,192), Image.Resampling.NEAREST)
        sheet.paste(image,(x,y+25),image)
    path.parent.mkdir(parents=True,exist_ok=True)
    sheet.save(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--preview", type=Path)
    args = parser.parse_args()
    for path, data in outputs().items():
        actual = path.read_bytes() if path.exists() else b""
        if path.suffix == ".json":
            actual = actual.replace(b"\r\n",b"\n")
        if actual == data:
            continue
        # PNG compression varies with the local zlib build; check the pixels.
        if actual and path.suffix == ".png":
            with Image.open(BytesIO(actual)) as old, Image.open(BytesIO(data)) as new:
                if old.mode == new.mode and old.size == new.size and old.tobytes() == new.tobytes():
                    continue
        if args.check:
            parser.exit(1, f"Generated output differs: {path}\n")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    if args.preview:
        preview(args.preview)


if __name__ == "__main__":
    main()
