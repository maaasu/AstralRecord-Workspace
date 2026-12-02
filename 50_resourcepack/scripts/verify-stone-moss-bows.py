"""配布用の弓の弦受け、つがえる位置、引き・腕振りの独立性を数値で確認する。"""

import argparse
import ast
from contextlib import ExitStack
from functools import cache
import json
import math
import operator
from pathlib import Path
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[1]
BOWS = ("stone_moss_shortbow", "stone_moss_bow", "stone_moss_longbow")
TOLERANCE = 0.00002  # モデル座標の px。書き出し時の小数丸めを含む。
OPS = {ast.Add: operator.add, ast.Sub: operator.sub, ast.Mult: operator.mul, ast.Div: operator.truediv}
MATH = {
    "sin": lambda degrees: math.sin(math.radians(degrees)),
    "cos": lambda degrees: math.cos(math.radians(degrees)),
    "atan": lambda number: math.degrees(math.atan(number)),
    "sqrt": math.sqrt,
}


def reader(stack, archive, directory):
    if archive:
        source = stack.enter_context(ZipFile(archive))
        return lambda path: json.loads(source.read(path))
    return lambda path: json.loads((directory / path).read_bytes())


def require(condition, message):
    if not condition:
        raise ValueError(message)


def rotate(point, pivot, angles):
    x, y, z = (p - c for p, c in zip(point, pivot))
    ax, ay, az = map(math.radians, angles)
    x, y = x * math.cos(az) - y * math.sin(az), x * math.sin(az) + y * math.cos(az)
    x, z = x * math.cos(ay) + z * math.sin(ay), -x * math.sin(ay) + z * math.cos(ay)
    y, z = y * math.cos(ax) - z * math.sin(ax), y * math.sin(ax) + z * math.cos(ax)
    return [n + c for n, c in zip((x, y, z), pivot)]


def element_point(element, fractions=(0.5, 0.5, 0.5)):
    point = [a + f * (b - a) for a, b, f in zip(element["from"], element["to"], fractions)]
    r = element.get("rotation", {})
    if "axis" in r:
        angles = [r["angle"] if axis == r["axis"] else 0 for axis in "xyz"]
    else:
        angles = [r.get(axis, 0) for axis in "xyz"]
    return rotate(point, r.get("origin", (0, 0, 0)), angles)


def java_bow(read, item):
    max_gap = 0
    for suffix in ("", "_pull_0", "_pull_1", "_pull_2"):
        model = read(f"assets/astralrecord/models/item/custom/{item}{suffix}.json")
        pieces = {e["name"]: e for e in model["elements"]}
        centers = []
        tips = []
        for side, outer in (("Upper", 1), ("Lower", 0)):
            cord = pieces[side + " continuous flax bowstring"]
            tip = element_point(pieces[side + " string nock cap"])
            tips.append(tip)
            max_gap = max(max_gap, math.dist(element_point(cord, (0.5, outer, 0.5)), tip))
            centers.append(element_point(cord, (0.5, 1 - outer, 0.5)))
        max_gap = max(max_gap, math.dist(*centers))
        require(("Nocked arrow shaft" in pieces) == bool(suffix), f"{item}{suffix}: 矢の待機・使用分岐")
        if suffix:
            arrow_tail = element_point(pieces["Nocked arrow shaft"], (1, 0.5, 0.5))
            max_gap = max(max_gap, math.dist(centers[0], arrow_tail))
        else:
            grip = element_point(pieces["Shaped leather-wrapped handle"])
            span = tips[0][1] - tips[1][1]
            brace = centers[0][0] - grip[0]
    require(max_gap < TOLERANCE, f"{item}: Javaの弦・矢の隙間 {max_gap:g} px")
    return max_gap, span, brace


@cache
def expression_tree(expression):
    return ast.parse(expression, mode="eval").body


def molang_value(source, draw, swing=0.0):
    """この3本の変形チャンネルが使用する算術・度数法・局所変数を評価する。"""
    if isinstance(source, (int, float)):
        return source
    names = {"variable.stone_moss_bow_draw": draw, "variable.stone_moss_bow_swing": swing,
             "variable.stone_moss_swing": swing}
    if "?" in source:
        predicate, values = source.split("?", 1)
        yes, no = values.split(":", 1)
        return molang_value(yes.strip() if molang_value(predicate.strip(), draw, swing) else no.strip(), draw, swing)

    def evaluate(node):
        if isinstance(node, ast.Constant) and isinstance(node.value, (int, float)):
            return node.value
        if isinstance(node, ast.Attribute):
            return names[ast.unparse(node)]
        if isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute) and ast.unparse(node.func.value) == "math":
            return MATH[node.func.attr](*(evaluate(arg) for arg in node.args))
        if isinstance(node, ast.UnaryOp) and isinstance(node.op, ast.USub):
            return -evaluate(node.operand)
        if isinstance(node, ast.BinOp):
            return OPS[type(node.op)](evaluate(node.left), evaluate(node.right))
        if isinstance(node, ast.Compare) and len(node.ops) == 1 and isinstance(node.ops[0], ast.Gt):
            return evaluate(node.left) > evaluate(node.comparators[0])
        raise ValueError(f"未対応のMolang式 {ast.dump(node)}")

    for statement in source.split(";"):
        statement = statement.strip()
        if not statement:
            continue
        if "=" in statement:
            name, expression = statement.split("=", 1)
            names[name.strip()] = evaluate(expression_tree(expression.strip()))
        else:
            return evaluate(expression_tree(statement.removeprefix("return ").strip()))
    raise ValueError(f"Molang式に戻り値がありません {source}")


def sample_bone_pose(clip, draw=0.0, swing=0.0):
    """配布clipの指定時点のbone/channelを返す。位置・Euler回転はBE座標、角度は度。"""
    time = molang_value(clip.get("anim_time_update", 0), draw, swing)

    def vector(value):
        values = value if isinstance(value, list) else [value] * 3
        return [molang_value(component, draw, swing) for component in values]

    def sample(channel):
        if not isinstance(channel, dict):
            return vector(channel)
        frames = sorted((float(second), value) for second, value in channel.items())
        if time <= frames[0][0]:
            return vector(frames[0][1])
        for (start, before), (end, after) in zip(frames, frames[1:]):
            if time <= end:
                amount = (time - start) / (end - start)
                return [a + amount * (b - a) for a, b in zip(vector(before), vector(after))]
        return vector(frames[-1][1])

    return {bone: {channel: sample(curve) for channel, curve in channels.items()}
            for bone, channels in clip["bones"].items()}


def editor_point(bedrock_point):
    # Bedrock geometry codec は書き出し時にモデル座標の X を反転する。
    x, y, z = bedrock_point
    return [-x, y, z]


def be_cube_point(cube, fractions):
    p = [o + s * f for o, s, f in zip(cube["origin"], cube["size"], fractions)]
    rx, ry, rz = cube.get("rotation", (0, 0, 0))
    return rotate(editor_point(p), editor_point(cube.get("pivot", (0, 0, 0))), (-rx, -ry, rz))


def bedrock_bow(read, item):
    description = read(f"attachables/{item}.json")["minecraft:attachable"]["description"]
    animations = read(f"animations/{item}.animation.json")["animations"]
    clips = {alias: animations[name] for alias, name in description["animations"].items()}
    triggers = {k: v for row in description["scripts"]["animate"] for k, v in row.items()}
    swing = "variable.stone_moss_bow_swing"
    draw_var = "variable.stone_moss_bow_draw"
    require(swing + " > 0.0" in triggers["attack"] and draw_var + " <= 0.0" in triggers["attack"], f"{item}: 攻撃条件")
    require(draw_var + " > 0.0" in triggers["draw"], f"{item}: 引き条件")
    assignments = description["scripts"]["pre_animation"]
    require(any(line.startswith(draw_var + " = context.item_slot == 'main_hand' && !variable.stone_moss_bow_hold_input && query.main_hand_item_use_duration > 0.0") for line in assignments),
            f"{item}: 仮想トライデント・通常弓の入力条件")
    require(triggers["first_person"] == "context.is_first_person && context.item_slot == 'main_hand'"
            and triggers["first_person_off"] == "context.is_first_person && context.item_slot == 'off_hand'", f"{item}: 左右の手の表示条件")
    for view in ("first_person", "third_person"):
        require(clips[view]["bones"]["arrow"]["scale"] == draw_var + " > 0.0 ? 1.0 : 0.0", f"{item}: 矢の表示")
    require(sample_bone_pose(clips["first_person_off"], draw=1)["arrow"]["scale"] == [0, 0, 0], f"{item}: 副手の矢")
    attack = clips["attack"]
    require(set(attack["bones"]) == {"weapon"} and swing in attack["anim_time_update"], f"{item}: 腕振り中の固定")
    frames = sorted((float(t), p) for t, p in attack["bones"]["weapon"]["rotation"].items())
    require(frames[0][1] == frames[-1][1] == [0, 0, 0] and any(max(map(abs, p)) >= 3 for _, p in frames), f"{item}: 腕振りと復帰")
    geo = read(f"models/entity/items/{item}.geo.json")["minecraft:geometry"][0]
    bones = {bone["name"]: bone for bone in geo["bones"]}
    pivots = {name: editor_point(bone["pivot"]) for name, bone in bones.items()}
    draw = clips["draw"]["bones"]
    require(bones["grip"]["binding"] == "q.item_slot_to_bone_name(context.item_slot)" and "grip" not in draw, f"{item}: 握り")
    arrow_shaft = max(bones["arrow"]["cubes"], key=lambda c: c["size"][0])
    arrow_tail = be_cube_point(arrow_shaft, (0, 0.5, 0.5))
    require(math.dist(arrow_tail, pivots["arrow"]) < TOLERANCE, f"{item}: 矢軸と筈の支点")
    halves = []
    for side, outer in (("upper", 1), ("lower", 0)):
        limb, cord = "limb_" + side, "cord_" + side
        require(bones[cord]["parent"] == limb and bones[limb]["parent"] == "weapon", f"{item}: 可動骨階層")
        cord_cube, = bones[cord]["cubes"]
        # Geometries do not retain cube names. The solid nock is centred at
        # the string pivot and is chosen from the limb's physical cubes.
        nock = min((be_cube_point(c, (0.5, 0.5, 0.5)) for c in bones[limb]["cubes"]),
                   key=lambda p: math.dist(p, pivots[cord]))
        tip = be_cube_point(cord_cube, (0.5, outer, 0.5))
        middle = be_cube_point(cord_cube, (0.5, 1 - outer, 0.5))
        halves.append((limb, cord, nock, tip, middle))

    max_gap = 0
    for sample in range(101):
        amount = sample / 100
        pose = sample_bone_pose(clips["draw"], draw=amount)
        ends = []
        for limb, cord, nock, tip, middle in halves:
            limb_angle = pose[limb]["rotation"]
            string_angle = pose[cord]["rotation"]
            scale = pose[cord]["scale"]
            deflected = []
            for point in (tip, middle):
                stretched = [o + s * (p - o) for p, o, s in zip(point, pivots[cord], scale)]
                aimed = rotate(stretched, pivots[cord], string_angle)
                deflected.append(rotate(aimed, pivots[limb], limb_angle))
            max_gap = max(max_gap, math.dist(deflected[0], rotate(nock, pivots[limb], limb_angle)))
            ends.append(deflected[1])
        arrow_shift = editor_point(pose["arrow"]["position"])
        nocking_point = [p + s for p, s in zip(arrow_tail, arrow_shift)]
        max_gap = max(max_gap, math.dist(*ends), math.dist(ends[0], nocking_point))
    require(max_gap < TOLERANCE, f"{item}: 統合版の弦・矢の隙間 {max_gap:g} px")
    return max_gap


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-pack", type=Path, help="Java版の配布ZIP")
    parser.add_argument("--bedrock-pack", type=Path, help="統合版の配布MCPACK")
    parser.add_argument("ids", nargs="*", help="検証する弓のアセット名。省略時は3種")
    args = parser.parse_args()
    shapes = []
    with ExitStack() as stack:
        java = reader(stack, args.java_pack, ROOT)
        bedrock = reader(stack, args.bedrock_pack, ROOT / "bedrock")
        for item in args.ids or BOWS:
            require(item in BOWS, f"対象外の弓 {item}")
            je_error, span, brace = java_bow(java, item)
            be_error = bedrock_bow(bedrock, item)
            shapes.append((span, brace))
            print(f"{item} | 弦受け間 {span:.2f} px | 握りから弦 {brace:.2f} px | "
                  f"最大誤差 JE {je_error:.8f} / BE {be_error:.8f} px")
    if not args.ids:
        (sh, sb), (mh, mb), (lh, lb) = shapes
        require(sh < mh < lh and sb > mb > lb, "3本の弓身の長さ・開口の順序が異なります")


if __name__ == "__main__":
    main()
