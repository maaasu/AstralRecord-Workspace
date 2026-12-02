"""配布モデルのUV、握り姿勢、弓アニメーションを使って比較画像を描く。"""
import argparse
import importlib.util
import io
import json
import math
import zipfile
from functools import lru_cache
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont


NAMES = {"sword": "ソード", "hammer": "ハンマー", "spear": "スピア", "bow": "ボウ",
         "shortbow": "ショートボウ", "longbow": "ロングボウ", "wand": "ワンド", "staff": "スタッフ"}
BOWS = ("shortbow", "bow", "longbow")
PREFIX = "stone_moss_"
JE = "assets/astralrecord/"
MODEL = JE + "models/item/custom/"
FACES = {
    "north": [(1,1,0),(0,1,0),(0,0,0),(1,0,0)], "east": [(1,1,1),(1,1,0),(1,0,0),(1,0,1)],
    "south": [(0,1,1),(1,1,1),(1,0,1),(0,0,1)], "west": [(0,1,0),(0,1,1),(0,0,1),(0,0,0)],
    "up": [(0,1,0),(1,1,0),(1,1,1),(0,1,1)], "down": [(0,0,1),(1,0,1),(1,0,0),(0,0,0)]}
INK = "#edece2"
MUTED = "#bcc6bd"
BOARD = "#202828"
PANEL = (45, 57, 57)
ZERO = (0, 0, 0)
ONE = (1, 1, 1)


class Pack:
    def __init__(self, path):
        self.path = Path(path)
        self.zip = zipfile.ZipFile(path) if self.path.is_file() else None

    def read(self, name):
        return self.zip.read(name) if self.zip else (self.path / name).read_bytes()

    @lru_cache(maxsize=None)
    def data(self, name):
        return json.loads(self.read(name))

    @lru_cache(maxsize=None)
    def texture(self, name):
        return np.asarray(Image.open(io.BytesIO(self.read(name))).convert("RGBA"))


def axis(index, degrees):
    a, b = (index + 1) % 3, (index + 2) % 3
    c, s = math.cos(math.radians(degrees)), math.sin(math.radians(degrees))
    m = np.eye(3)
    m[a,a] = m[b,b] = c
    m[a,b], m[b,a] = -s, s
    return m


def euler(angles, order=(2,1,0)):
    a, b, c = order
    return axis(a, angles[a]) @ axis(b, angles[b]) @ axis(c, angles[c])


def quad(lo, hi, side):
    return np.array(lo) + np.asarray(FACES[side]) * (np.array(hi) - lo)


def uv_rect(a, b, c, d, size, turn):
    return np.roll(np.array([(a,b), (c,b), (c,d), (a,d)]) / size, -(turn // 90), axis=0)


def java(pack, name, stage=""):
    model = pack.data(MODEL + name + stage + ".json")
    textures = model["textures"]
    result = []
    for cube in model["elements"]:
        rot = cube.get("rotation", {})
        pivot = np.array(rot.get("origin", ZERO))
        if "axis" in rot:
            idx = "xyz".index(rot["axis"])
            matrix = axis(idx, rot["angle"])
            if rot.get("rescale"):
                scale = np.full(3, 1 / math.cos(math.radians(rot["angle"])))
                scale[idx] = 1
                matrix = np.diag(scale) @ matrix
        else:
            matrix = euler([rot.get(k, 0) for k in "xyz"])
        for face, data in cube["faces"].items():
            ref = data["texture"]
            while ref.startswith("#"):
                ref = textures[ref[1:]]
            ns, tex = ref.split(":")
            verts = (quad(cube["from"], cube["to"], face) - pivot) @ matrix.T + pivot
            uv = uv_rect(*data["uv"], 16, data.get("rotation", 0))
            result.append((verts, uv, pack.texture(f"assets/{ns}/textures/{tex}.png")))
    return result


def bounds(mesh):
    points = np.concatenate([face[0] for face in mesh])
    return points.min(0), points.max(0)


def raster(mesh, width, height, camera=(.43,.19,1), scale=10, center=None, anchor=None, bg=PANEL):
    eye = np.asarray(camera, dtype=float)
    eye /= np.linalg.norm(eye)
    right = np.cross([0,1,0], eye)
    right /= np.linalg.norm(right)
    view = np.array([right, -np.cross(eye, right), eye])
    if center is None:
        lo, hi = bounds(mesh)
        center = (lo + hi) / 2
    anchor = anchor or (width / 2, height / 2)
    image = np.empty((height, width, 3), dtype=np.uint8)
    image[:] = bg
    depth = np.full((height, width), -np.inf)
    for points, uv, tx in mesh:
        screen = (points - center) @ view.T
        screen[:,:2] = screen[:,:2] * scale + anchor
        a, b, _, d = screen
        x0, y0 = np.maximum(np.floor(screen[:,:2].min(0)), [0,0]).astype(int)
        x1, y1 = np.minimum(np.ceil(screen[:,:2].max(0)), [width,height]).astype(int)
        edges = np.stack((b[:2] - a[:2], d[:2] - a[:2]))
        if x1 <= x0 or y1 <= y0 or abs(np.linalg.det(edges)) < 1e-9:
            continue
        ys, xs = np.mgrid[y0:y1, x0:x1]
        weights = (np.stack([xs + .5, ys + .5], axis=-1) - a[:2]) @ np.linalg.inv(edges)
        z = a[2] + weights @ [b[2] - a[2], d[2] - a[2]]
        mask = ((weights >= 0) & (weights <= 1)).all(-1) & (z > depth[y0:y1, x0:x1])
        if not mask.any():
            continue
        h, w = tx.shape[:2]
        coords = (uv[0] + weights[mask] @ np.stack([uv[1]-uv[0], uv[3]-uv[0]])) * [w,h]
        ix, iy = np.clip(coords.astype(int), [0,0], [w-1,h-1]).T
        pixels = tx[iy,ix]
        solid = pixels[:,3] >= 128
        yy, xx = ys[mask][solid], xs[mask][solid]
        normal = np.cross(points[1]-points[0], points[3]-points[0])
        normal /= max(np.linalg.norm(normal), 1e-9)
        light = .79 + .21 * abs(normal @ [-.40,.80,.44])
        image[yy,xx] = (pixels[solid,:3] * light).astype(np.uint8)
        depth[yy,xx] = z[mask][solid]
    return Image.fromarray(image)


@lru_cache(maxsize=None)
def font(size):
    for name in ("C:/Windows/Fonts/meiryo.ttc", "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc", "DejaVuSans.ttf"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            continue
    return ImageFont.load_default()


def sheet(title, subtitle, rows, path, width, height, columns):
    gap, margin, header = 5, 20, 90
    out = Image.new("RGB", (2*margin + columns*width + (columns-1)*gap,
                            margin + header + math.ceil(len(rows)/columns)*(height+gap)), BOARD)
    pen = ImageDraw.Draw(out)
    pen.text((margin,10), title, font=font(28), fill=INK)
    pen.text((margin,55), subtitle, font=font(14), fill=MUTED)
    for i, (label, tile) in enumerate(rows):
        x, y = margin+(i%columns)*(width+gap), header+(i//columns)*(height+gap)
        out.paste(tile,(x,y))
        pen.text((x+9,y+5), label, font=font(15), fill=INK, stroke_width=1, stroke_fill=BOARD)
    out.save(path)


def gallery(pack, output, pilot=False):
    kinds = ("sword","shortbow","staff") if pilot else tuple(NAMES)
    ids = ([("nox_sword","ノクス・ソード"),("nox_bow","ノクス・ボウ"),("nox_staff","ノクス・スタッフ")] if pilot else [])
    ids += [(PREFIX + k, "ストーンモス・" + NAMES[k]) for k in kinds]
    meshes = [java(pack,name) for name,_ in ids]
    height, width = 334, 235
    scale = min((height-58) / (bounds(m)[1][1]-bounds(m)[0][1]) for m in meshes)
    rows = []
    for (_, label), mesh in zip(ids, meshes):
        base, top = bounds(mesh)
        center = (base+top)/2
        tile = raster(mesh,width,height,scale=scale,center=center,anchor=(width/2,height/2+13))
        rows.append((label,tile))
    sheet("ノクスとストーンモス" if pilot else "ストーンモスの武器",
          "斜め正面　／　共通の照明・正投影・縮尺",rows,output,width,height,3 if pilot else 4)


def compare_profiles(previous, current, output):
    width, height = 340, 255
    rows = []
    # 剣は全形と鍔の正面、ワンドは握りを合わせて、新旧を同じ縮尺で比べる。
    for kind, label, camera, center, scale, baseline in (
        ("sword", "剣の全形", (.46,.17,1), (8,8.55,8), 12.5, 142),
        ("sword", "鍔の正面", (0,0,1), (8,5.6,8), 44, 129),
        ("wand", "ワンドの全形", (.32,.09,1), (8,4.7,8), 19, 196),
    ):
        stages = ("初版の石鍔","高さ調整後") if kind == "sword" else ("初版","現在")
        for stage, pack in zip(stages,(previous,current)):
            mesh = java(pack,PREFIX+kind)
            tile = raster(mesh,width,height,camera,scale,center=center,anchor=(width/2,baseline))
            rows.append((label+"　"+stage,tile))
    sheet("ストーンモスの剣とワンド","左は初版、右は今回の配布モデル　／　各段は同じ照明・向き・縮尺",
          rows,output/"sword-wand-shapes.png",width,height,2)


@lru_cache(maxsize=1)
def bow_verifier():
    path = Path(__file__).resolve().parents[2] / "scripts/verify-stone-moss-bows.py"
    spec = importlib.util.spec_from_file_location("bow_verifier", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def moved(mesh, matrix, offset=ZERO):
    return [(v @ matrix.T + offset, uv, tex) for v, uv, tex in mesh]


def bedrock(pack, item, view=None, hand=1, draw=0, swing=0, virtual=False):
    desc = pack.data(f"attachables/{item}.json")["minecraft:attachable"]["description"]
    alias = ""
    model_key = "default"
    if virtual:
        desc = pack.data("attachables/trident.entity.json")["minecraft:attachable"]["description"]
        alias = f"weapon_{item}_"
        controller = pack.data("render_controllers/held_weapon.render_controllers.json")
        ctrl = controller["render_controllers"]["controller.render.astralrecord.held_" + item]
        model_key = ctrl["geometry"].split(".")[1]
    geo = next(g for g in pack.data(f"models/entity/items/{item}.geo.json")["minecraft:geometry"]
               if g["description"]["identifier"] == desc["geometry"][model_key])
    texture = pack.texture(desc["textures"][model_key] + ".png")
    dim = [geo["description"]["texture_width"], geo["description"]["texture_height"]]
    anim = pack.data(f"animations/{item}.animation.json")["animations"]
    clips = []
    if view:
        pose = "first_person_off" if view == "first_person" and hand == -1 and "first_person_off" in desc["animations"] else view
        clips.append(anim[desc["animations"][alias + pose]])
    elif "arrow" in {b["name"] for b in geo["bones"]}:
        clips.append(anim[desc["animations"]["first_person"]])
    if draw and not virtual:
        clips.append(anim[desc["animations"]["draw"]])
    if swing:
        clips.append(anim[desc["animations"][alias + "attack"]])
    poses = {}
    for clip in clips:
        for bone, pose in bow_verifier().sample_bone_pose(clip,draw,swing).items():
            poses.setdefault(bone,{}).update(pose)
    raw_angles = np.array([-1,1,-1])
    parents = {}
    faces = []
    for bone in geo["bones"]:
        name = bone["name"]
        p = np.asarray(bone.get("pivot", ZERO))
        pose = {} if name == "grip" and not view else poses.get(name,{})
        angles = np.array(bone.get("rotation",ZERO)) + pose.get("rotation",np.zeros(3))
        m = euler(angles*raw_angles) @ np.diag(pose.get("scale",ONE))
        t = p - m @ p + pose.get("position",np.zeros(3))
        if "parent" in bone:
            pm, pt = parents[bone["parent"]]
            m, t = pm @ m, pm @ t + pt
        elif view:
            t -= [0,24,0]
        parents[name] = (m,t)
        if np.linalg.norm(m) < 1e-9:
            continue
        for cube in bone.get("cubes",[]):
            lo, size = np.array(cube["origin"]), np.array(cube["size"])
            inflate = cube.get("inflate",0)
            center = np.array(cube.get("pivot",ZERO))
            local = euler(np.array(cube.get("rotation",ZERO))*raw_angles)
            for face,data in cube["uv"].items():
                u,v = data["uv"]
                w,h = data["uv_size"]
                if face in ("up","down"):
                    u,v,w,h = u+w,v+h,-w,-h
                uv = uv_rect(u,v,u+w,v+h,dim,data.get("uv_rotation",0))
                coords = quad(lo-inflate,lo+size+inflate,face)
                # Bedrock stores the box along -X. Face names and their UV corner order stay in editor space.
                coords[:,0] = 2*lo[0] + size[0] - coords[:,0]
                coords = (coords-center) @ local.T + center
                faces.append((coords @ m.T + t, uv, texture))
    return faces


def player_box(lo, hi, color, skin, part, start=0, end=1):
    if skin is None:
        tex = np.array([[(*color,255)]],dtype=np.uint8)
        return [(quad(lo,hi,f).astype(float),np.zeros((4,2)),tex) for f in FACES]
    u,v,x,y,z = {"head":(0,0,8,8,8), "torso":(16,16,8,12,4),
                 "right_arm":(40,16,4,12,4), "left_arm":(32,48,4,12,4),
                 "right_leg":(0,16,4,12,4), "left_leg":(16,48,4,12,4)}[part]
    rects = {"north":(z,z,x,y),"south":(2*z+x,z,x,y),"east":(z+x,z,z,y),"west":(0,z,z,y),
             "up":(z,0,x,z),"down":(z+x,0,x,z)}
    faces = []
    for face,(du,dv,w,h) in rects.items():
        top, bottom = (1-end,1-start) if face not in ("up","down") else (0,1)
        if face == "up" and end < 1:
            du,dv,w,h = z,z+y-3,x,1
        uv = uv_rect(u+du,v+dv+h*top,u+du+w,v+dv+h*bottom,[64,64],0)
        faces.append((quad(lo,hi,face).astype(float),uv,skin))
    return faces


def player_scene(pack, item, first, hand, virtual=False, skin_texture=None):
    view = "first_person" if first else "third_person"
    tool = bedrock(pack,item,view,hand,virtual=virtual)
    skin, cloth = (179,138,112), (87,121,121)
    part = "right_arm" if hand==1 else "left_arm"
    if first:
        arm = euler([-95,-45,-115]) if hand == 1 else np.eye(3)
        # Minecraft の通常右腕の回転。副手は独立した左腕の原点を使う。
        wrist = player_box([-1.8,-2.2,-2.0],[1.8,1.4,1.8],skin,skin_texture,part,0,.3)
        return moved(tool + wrist,arm)
    pivot = np.array([-5*hand,22,0])
    palm = np.array([-6*hand,15,1])
    arm = axis(0,18)
    tool = moved(tool,arm,pivot+arm@(palm-pivot))
    body = player_box([-4,12,-2],[4,24,2],cloth,skin_texture,"torso")
    body += player_box([-4,24,-4],[4,32,4],skin,skin_texture,"head")
    for sign in (1,-1):
        x = -6*sign
        side = "right" if sign==1 else "left"
        body += player_box([min(0,-4*sign),0,-2],[max(0,-4*sign),12,2],(73,83,97),skin_texture,side+"_leg")
        limb = player_box([x-2,12,-2],[x+2,24,2],skin,skin_texture,side+"_arm")
        body += moved(limb,arm,pivot-arm@pivot) if sign == hand else limb
    return body + tool


def bedrock_hands(pack, output, skin):
    rows, virtuals = [], []
    w,h = 238,208
    for kind in NAMES:
        item = PREFIX + kind
        for first,hand in ((True,1),(True,-1),(False,1),(False,-1)):
            mesh = player_scene(pack,item,first,hand,skin_texture=skin)
            if first:
                tile = raster(mesh,w,h,(0,0,-1),8.5,center=[0,5,0],anchor=(w/2+hand*18,h/2+10))
            else:
                tile = raster(mesh,w,h,(-1.5*hand,.22,-1.3),4.9,center=[0,16,0],anchor=(w/2,h/2+12))
            rows.append((NAMES[kind],tile))
        mesh = player_scene(pack,item,True,1,virtual=True,skin_texture=skin)
        virtuals.append((NAMES[kind],raster(mesh,w,h,(0,0,-1),8.5,center=[0,5,0],anchor=(w/2+18,h/2+10))))
    sheet("統合版の握り位置","一人称の掌・主手／副手、 三人称・主手／副手　／　配布モデルと握り原点を使った再現",
          rows,output/"bedrock-hands.png",w,h,4)
    sheet("統合版の仮想トライデント","旧RPG互換　／　配布コントローラから選んだ8種　／　一人称・主手の掌",
          virtuals,output/"bedrock-ring.png",w,h,4)


def bow_states(je, be, output):
    jrows, brows, attacks = [], [], []
    w,h = 232,224
    for kind in BOWS:
        name = PREFIX + kind
        jmodel = je.data(MODEL+name+".json")
        handle = next(e for e in jmodel["elements"] if e.get("name")=="Shaped leather-wrapped handle")
        origin = (np.asarray(handle["from"])+handle["to"])/2
        for stage, frac in enumerate((0,.25,.70,1)):
            label = NAMES[kind] + "　" + ("待機","引き始め","中間","最大")[stage]
            m = java(je,name,"" if stage==0 else f"_pull_{stage-1}")
            jrows.append((label,raster(m,w,h,scale=9.4,center=origin,anchor=(w*.48,h*.55))))
            m = moved(bedrock(be,name,draw=frac),np.diag([-1,1,1]))
            brows.append((label,raster(m,w,h,scale=9.4,center=ZERO,anchor=(w*.48,h*.55))))
        for stage,frac in enumerate((0,1/6,.5,1)):
            label = NAMES[kind] + "　" + ("待機","振り始め","振り中","復帰")[stage]
            m = moved(bedrock(be,name,swing=frac),np.diag([-1,1,1]))
            attacks.append((label,raster(m,w,h,scale=9.4,center=ZERO,anchor=(w*.48,h*.55))))
    sheet("Java版の弓の引き段階","待機モデルと3つの使用モデル　／　握りの座標・画角・縮尺は各列で共通",jrows,output/"java-draw.png",w,h,4)
    sheet("統合版の弓の引き段階","引き量 0・25・70・100%　／　配布geometryとMolangによる弦・矢の位置",brows,output/"bedrock-draw.png",w,h,4)
    sheet("統合版の弓の通常攻撃","振りの経過 0・1/6・1/2・1　／　使用入力を解除した状態の攻撃アニメーション",attacks,output/"bedrock-swing.png",w,h,4)


def other_views(pack, output):
    rows = []
    w,h=183,162
    for kind in NAMES:
        name=PREFIX+kind
        mesh=java(pack,name)
        model=pack.data(MODEL+name+".json")
        for view,label in (("ground","地面"),("fixed","額縁")):
            d=model["display"][view]
            m=euler(d.get("rotation",ZERO),(0,1,2))@np.diag(d.get("scale",ONE))
            shape=moved(mesh,m,np.array(d.get("translation",ZERO))-m@np.full(3,8))
            rows.append((NAMES[kind]+"・"+label,raster(shape,w,h,scale=6.0,center=[0,0,0],anchor=(w/2,h*.56))))
    sheet("Java版の地面・額縁","配布モデルの ground・fixed 表示姿勢　／　同じ縮尺",rows,output/"java-ground-fixed.png",w,h,4)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("java", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--pilot", action="store_true")
    parser.add_argument("--bedrock", type=Path)
    parser.add_argument("--previous-java",type=Path,help="剣の鍔とワンドの比較元として使うJava版ZIP")
    parser.add_argument("--client-jar",type=Path,help="手の模型に使う1.21.11標準スキンの入ったクライアントJAR")
    args = parser.parse_args()
    args.output.mkdir(parents=True,exist_ok=True)
    gallery(Pack(args.java), args.output/("pilot.png" if args.pilot else "weapons.png"), args.pilot)
    if args.previous_java:
        compare_profiles(Pack(args.previous_java),Pack(args.java),args.output)
    if args.bedrock:
        je,be=Pack(args.java),Pack(args.bedrock)
        skin=Pack(args.client_jar).texture("assets/minecraft/textures/entity/player/wide/steve.png") if args.client_jar else None
        bedrock_hands(be,args.output,skin)
        bow_states(je,be,args.output)
        other_views(je,args.output)
        meshes=[moved(bedrock(be,PREFIX+k),np.diag([-1,1,1])) for k in NAMES]
        height,width=334,235
        scale=min((height-58)/(bounds(m)[1][1]-bounds(m)[0][1]) for m in meshes)
        rows=[("ストーンモス・"+label,raster(m,width,height,scale=scale,anchor=(width/2,height/2+13)))
              for label,m in zip(NAMES.values(),meshes)]
        sheet("統合版のストーンモスの武器","斜め正面　／　共通の照明・正投影・縮尺",rows,args.output/"bedrock-weapons.png",width,height,4)
