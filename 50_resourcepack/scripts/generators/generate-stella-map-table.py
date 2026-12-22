"""測量卓のJava表示部品から、両版の立体モデルと象嵌の原画を生成する。"""
import argparse
import json
import math
import os
import random
import re
import subprocess
import tempfile
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
BEDROCK = ROOT / "bedrock"
JAVA = ROOT / "assets/astralrecord"
SURFACE = 1.045
ATLAS = 256
DIAL = 128

# 16px の手描き調の材質。地形は小さな縮尺でも、隣の模型と違う色面が残るようにする。
COLORS = {
    "sculk": "172343", "dark_prismarine": "204b51", "deepslate_tiles": "282635",
    "chiseled_polished_blackstone": "392d41", "cobbled_deepslate": "464653",
    "stripped_dark_oak_wood": "553125", "dark_oak_planks": "603b24",
    "warped_planks": "146660", "spruce_wood": "654126", "spruce_planks": "a9743e",
    "gold_block": "efb750", "chiseled_copper": "b75e39", "exposed_cut_copper": "ce8057",
    "oxidized_cut_copper": "388978",
    "oxidized_copper": "209b8d", "cyan_concrete": "126b77", "diamond_block": "3ad3cd",
    "sea_lantern": "e2ffe9", "red_terracotta": "c23725", "green_terracotta": "526828",
    "grass_block": "8eb748", "green_concrete": "3b6a37", "light_blue_concrete": "45bde8",
    "lime_terracotta": "78a535", "moss_block": "688a38", "mossy_cobblestone": "607151",
    "mossy_stone_bricks": "797d61", "stone_bricks": "928678", "polished_tuff": "5c635e",
    "cracked_stone_bricks": "685f61", "smooth_sandstone": "f5dfa5", "sand": "f3c572",
    "cut_sandstone": "e7b976", "red_sandstone": "c86a27", "blue_ice": "5189d6",
    "packed_ice": "a1d5f5", "snow_block": "ebf6ff", "light_blue_terracotta": "7689ba",
    "amethyst_block": "9161cc", "purpur_block": "d397dd", "budding_amethyst": "a979cd",
    "calcite": "ffece5", "chiseled_stone_bricks": "968c7f",
    "orange_terracotta": "b85926", "yellow_terracotta": "edb64b",
}


def enamel():
    """紺色の素地に真鍮の分度目盛と細い航路環を彫る。実際の接続線より暗く抑える。"""
    rng = random.Random(348)
    top = Image.new("RGBA", (DIAL, DIAL))
    pen = ImageDraw.Draw(top)
    for y in range(0, DIAL, 2):
        for x in range(0, DIAL, 2):
            grain = rng.randrange(-4, 5)
            light = round(5 * math.cos((x + y) * .05))
            pen.rectangle((x, y, x + 1, y + 1), (16 + grain, 30 + grain + light, 53 + grain + light))
    for inset, tone in [(5, "#b28550"), (7, "#487575"), (12, "#263f51"),
                        (30, "#2f4756"), (48, "#385660")]:
        pen.ellipse((inset, inset, 127 - inset, 127 - inset), outline=tone)
    for i in range(72):
        angle = i * math.pi / 36
        length = 5 if i % 9 == 0 else 3 if i % 3 == 0 else 1
        points = [(round(63.5 + r * math.cos(angle)), round(63.5 + r * math.sin(angle)))
                  for r in (56, 56 - length)]
        pen.line(points, "#b79a6a" if length > 1 else "#427779")
    for i in range(4):
        corner = [(7, 21), (7, 7), (21, 7), (20, 8), (9, 8), (9, 15)]
        pen.line(corner, "#997043")
        pen.polygon([(14, 10), (18, 14), (14, 18), (10, 14)], outline="#c8994d")
        pen.rectangle((13, 13, 15, 15), "#39b6ab")
        top = top.transpose(Image.Transpose.ROTATE_90)
        pen = ImageDraw.Draw(top)
    for _ in range(115):
        x, y = rng.randint(9, 118), rng.randint(9, 118)
        if math.hypot(x - 64, y - 64) < 51:
            pen.point((x, y), rng.choice(["#537879", "#4e7988", "#779290", "#ad9151"]))
    return top


def tile(name):
    base = bytes.fromhex(COLORS[name])
    rng = random.Random(name)
    image = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            edge = min(x, 15 - x, y, 15 - y)
            level = rng.randint(-8, 8)
            if "oak" in name or "spruce" in name or name == "warped_planks":
                level += round(13 * math.cos(y * 4 + x // 7 * .7)) - (16 if y in (0, 15) else 0)
            elif "bricks" in name or "tiles" in name:
                if y % 5 == 0 or (x + 4 * (y // 5 % 2)) % 8 == 0:
                    level -= 30
                elif y % 5 == 1:
                    level += 13
            elif name in {"gold_block", "red_terracotta", "diamond_block", "oxidized_copper"}:
                level += (44, -32, 14, 0)[min(edge, 3)] + max(0, 4 - abs(6 - (x + y) % 14)) * 6
                if x == 15 or y == 15:
                    level = -58
            elif "copper" in name:
                level += (35, -37, 0)[min(edge, 2)]
                if abs(7.5 - x) + abs(7.5 - y) in (5, 8):
                    level -= 38
                if x in (2, 13) and y in (2, 13):
                    level += 56
            elif "ice" in name or "amethyst" in name or "purpur" in name:
                level += (x // 3 * 9 + y // 2 * 13) % 40 - 12
                if (x + y) % 9 < 2 or edge == 0:
                    level += 22
            elif name in {"grass_block", "moss_block", "green_concrete", "mossy_cobblestone"}:
                level += ((x // 2 * 23 + y // 2 * 43 + (x // 2) * (y // 2)) % 48) - 19
            elif "sandstone" in name:
                level += round(math.sin(y * 7) * 12)
            image.putpixel((x, y), tuple(max(0, min(255, channel + level)) for channel in base))
    pen = ImageDraw.Draw(image)
    if name == "sea_lantern":
        # 四隅の灯と中央塔を、露出を上げても輪郭が読める緑青の灯枠で囲う。
        pen.rectangle((0, 0, 15, 15), outline="#305b58")
        pen.rectangle((1, 1, 14, 14), outline="#559d91")
        pen.rectangle((2, 2, 13, 13), outline="#a6e3c5")
        for x in (1, 12):
            for y in (1, 12):
                pen.rectangle((x, y, x + 2, y + 2), "#977036")
                pen.point((x + 1, y + 1), "#ffe291")
    elif name == "cyan_concrete":
        pen.polygon([(1, 7), (7, 1), (14, 7), (7, 14)], fill="#199593", outline="#11444e")
        pen.line([(2, 7), (7, 2), (12, 7)], "#66c9bb")
        pen.line([(6, 6), (8, 6)], "#ceffe9")
    elif name == "chiseled_copper":
        pen.polygon([(4, 7), (7, 4), (11, 7), (7, 11)], fill="#20605b", outline="#e2a561")
        pen.rectangle((7, 6, 8, 7), "#68c7b3")
    elif name == "chiseled_stone_bricks":
        for edge in (1, 5):
            pen.rectangle((edge, edge, 15 - edge, 15 - edge), outline="#5e5952")
            pen.line([(edge + 1, 14 - edge), (edge + 1, edge + 1), (14 - edge, edge + 1)], "#bdb2a0")
    return image


def java_parts(jar):
    source = Path(__file__).with_name("StellaTablePieces.java")
    with tempfile.TemporaryDirectory() as folder:
        output = Path(folder) / "table.json"
        subprocess.run(["javac", "-encoding", "UTF-8", "-proc:none", "-cp", jar,
                        "-d", folder, source], check=True)
        subprocess.run(["java", "-cp", folder + os.pathsep + str(jar),
                        "dev.astralrecord.server.feature.world.stellaseed.StellaTablePieces",
                        output], check=True)
        return json.loads(output.read_text(encoding="utf8"))


def texture_tiles(pieces):
    names = sorted({p[0] for model in pieces.values() for group in model.values() for p in group})
    atlas = Image.new("RGBA", (ATLAS, ATLAS))
    atlas.paste(enamel(), (0, 0))
    offsets = {}
    for index, name in enumerate(names):
        x, y = index % 16 * 16, DIAL + index // 16 * 16
        if y >= ATLAS:
            raise ValueError("測量卓のテクスチャ領域を超えています")
        atlas.paste(tile(name), (x, y))
        offsets[name] = (x, y)
    return atlas, offsets


def dimensions(part):
    name, x, y, z, w, h, d, yaw = part
    deg = math.degrees(yaw)
    turns = yaw / (math.pi / 2)
    if math.isclose(turns, round(turns), abs_tol=1e-6):
        if round(turns) % 2:
            w, d = d, w
        return name, x, y, z, w, h, d, 0.0
    # ダイヤ形操作部品・最前線ピンの 45° 回転はモデル回転属性としてそのまま保持する。
    return name, x, y, z, w, h, d, deg


def cube(part, offsets):
    name, x, y, z, w, h, d, deg = dimensions(part)
    # Bedrock は X の向きが逆。縮尺変更の支点を模型の底面に置く。
    start = [round(16 * v, 6) for v in (-x - w / 2, y, z - d / 2)]
    size = [round(16 * v, 6) for v in (w, h, d)]
    u, v = offsets[name]
    uv = {side: {"uv": [u, v], "uv_size": [16, 16]} for side in ("north", "east", "south", "west")}
    uv.update({side: {"uv": [u + 16, v + 16], "uv_size": [-16, -16]} for side in ("up", "down")})
    if name == "sculk" and w > 3 and d > 3:
        uv["up"] = {"uv": [DIAL, DIAL], "uv_size": [-DIAL, -DIAL]}
    item = {"origin": start, "size": size, "uv": uv}
    if abs(deg) > 1e-4:
        item["pivot"] = [round(16 * (-x), 6), round(16 * y, 6), round(16 * z, 6)]
        item["rotation"] = [0, round(deg, 4), 0]
    return item


def geometry(pieces, offsets):
    definitions = json.loads((BEDROCK / "entity/stella_map_table.entity.json").read_text(encoding="utf8"))
    models = definitions["minecraft:client_entity"]["description"]["geometry"]
    if pieces.keys() != models.keys():
        raise ValueError(f"測量卓の部品と表示定義の不一致 {pieces.keys() ^ models.keys()}")
    result = []
    for name, identifier in models.items():
        bones = []
        for group, items in pieces[name].items():
            bone = {"name": group, "pivot": [0, SURFACE * 16, 0]}
            if group != "piece":
                bone["parent"] = "piece"
            bone["cubes"] = [cube(p, offsets) for p in items]
            bones.append(bone)
        result.append({
            "description": {"identifier": identifier, "texture_width": ATLAS, "texture_height": ATLAS,
                            "visible_bounds_width": 12 if name == "table" else 2,
                            "visible_bounds_height": 3, "visible_bounds_offset": [0, 1, 0]},
            "bones": bones,
        })
    return {"format_version": "1.16.0", "minecraft:geometry": result}


def java_element(part, offsets, table):
    name, x, y, z, w, h, d, deg = dimensions(part)
    # 模型は天板上面、卓は足元を基点にする。卓はモデル座標の上限に収めるため半寸で格納。
    size = 8 if table else 16
    # Piece の X/Z は中心、Y は底面。上端は必ず底面 + 高さから計算する。
    bottom = y if table else y - SURFACE

    def point(px, py, pz):
        return [round(8 + size * v, 6) for v in (px, py, pz)]

    u, v = offsets[name]
    faces = {side: {"uv": [u / 16, v / 16, (u + 16) / 16, (v + 16) / 16], "texture": "#atlas"}
             for side in ("north", "east", "south", "west", "up", "down")}
    if name == "sculk" and w > 3 and d > 3:
        faces["up"]["uv"] = [0, 0, 8, 8]
    element = {"from": point(x - w / 2, bottom, z - d / 2),
               "to": point(x + w / 2, bottom + h, z + d / 2), "faces": faces}
    if abs(deg) > 1e-4:
        # Java モデルの回転角度は ±45° / ±22.5° にスナップ。
        snapped = round(deg / 22.5) * 22.5
        element["rotation"] = {"origin": point(x, bottom, z), "axis": "y", "angle": snapped}
    if name == "sea_lantern":
        element.update({"shade": False, "light_emission": 15})
    return element


def check_placement(model, parts, table):
    """FIXED の変換を戻し、Java版のクリック判定用の中心・底面と各辺に一致するか確かめる。"""
    fixed = model["display"]["fixed"]
    if fixed["rotation"] != [0, 180, 0]:
        raise ValueError("ItemDisplayRenderer の Y 軸半回転を補正してください")
    for part, element in zip(parts, model["elements"], strict=True):
        _, x, y, z, w, h, d, _ = dimensions(part)
        low, high = [[(p - 8) * scale / 16 for p, scale in zip(element[k], fixed["scale"])]
                     for k in ("from", "to")]
        actual = ((low[0] + high[0]) / 2, low[1] + (0 if table else SURFACE), (low[2] + high[2]) / 2,
                  *(b - a for a, b in zip(low, high)))
        if any(abs(a - b) > 1e-6 for a, b in zip(actual, (x, y, z, w, h, d))):
            raise ValueError(f"模型と当たり判定がずれています {part} -> {actual}")


def java_models(pieces, offsets):
    for name, bones in pieces.items():
        if name.endswith("_route") or name.startswith("dot_") or name == "cluster":
            continue  # 線・広域ドット・クラスタはJava側の可変サイズBlockDisplay。
        for cleared in ([False, True] if "gold" in bones else [False]):
            model = "stella_map_" + name + ("_cleared" if cleared else "")
            table = name == "table"
            scale = 2 if table else 1
            parts = bones["piece"] + bones.get("gold" if cleared else "slate", [])
            yield JAVA / f"items/{model}.json", {
                "model": {"type": "minecraft:model", "model": f"astralrecord:world/{model}"}
            }
            definition = {
                "ambientocclusion": False,
                "textures": {"atlas": "astralrecord:item/world/stella_map_table", "particle": "#atlas"},
                # ItemDisplayRenderer の Y 軸半回転を打ち消し、北を常に -Z に揃える。
                "display": {"fixed": {"rotation": [0, 180, 0], "scale": [scale, scale, scale]}},
                "elements": [java_element(p, offsets, table) for p in parts],
            }
            check_placement(definition, parts, table)
            yield JAVA / f"models/world/{model}.json", definition


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server-jar", type=Path, default=ROOT.parent / "05_minestom/target/server.jar")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    pieces = java_parts(args.server_jar.resolve())
    # 接続線は縦横1区画分を用意し、方向・斜辺・縮尺は既存のアニメーションで調整。
    for key, material in (("gold_route", "gold_block"), ("copper_route", "exposed_cut_copper")):
        pieces[key] = {"piece": [[material, 0, SURFACE, 0, 1, .012, .037, 0]]}
    atlas, offsets = texture_tiles(pieces)
    model = geometry(pieces, offsets)
    mesh = BEDROCK / "models/entity/stella_map_table.geo.json"
    texture = BEDROCK / "textures/entity/world/stella_map_table.png"
    java_texture = JAVA / "textures/item/world/stella_map_table.png"
    for file, data in [(mesh, model), *java_models(pieces, offsets)]:
        if args.check:
            if json.loads(file.read_text(encoding="utf8")) != data:
                raise SystemExit(f"測量卓の形状が一致しません {file}")
            continue
        text = json.dumps(data, indent=2)
        # 座標と面ごとのUVを1行に収め、造形の差分を見やすくする。
        text = re.sub(r"\[[\s\d.,-]+\]", lambda m: json.dumps(json.loads(m[0])), text)
        text = re.sub(r'\{\s*"uv": (\[[^]]+\]),\s*("(?:uv_size|texture)": [^}]+?)\s*\}',
                      r'{"uv": \1, \2}', text)
        file.write_text(text + "\n", encoding="utf8")
    for file in (texture, java_texture):
        if args.check:
            with Image.open(file) as saved:
                if saved.size != atlas.size or saved.convert("RGBA").tobytes() != atlas.tobytes():
                    raise SystemExit(f"測量卓の原画と一致しません {file}")
        else:
            atlas.save(file)
    print(f"測量卓の形状・配置と原画を確認しました（{len(offsets)}素材）")


if __name__ == "__main__":
    main()
