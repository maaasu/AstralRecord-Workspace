"""1.21.11 の撮影原本を検査し、左右の握り・引き・長押しの比較表を作る。"""
import argparse
import hashlib
import io
import json
from pathlib import Path
from zipfile import ZipFile, ZIP_STORED

from PIL import Image

from render_models import BOWS, NAMES, PREFIX, sheet


def compare_sword_wand(previous, current, output):
    # 撮影時の画角を揃え、修正前後で同じフレーム座標を切り出す。
    views = (
        ("sword", "first", "剣の鍔と刃元", (809, 459, 1257, 720)),
        ("wand", "first", "ワンドの軸と留め石", (933, 410, 1245, 720)),
        ("sword", "hold", "剣の長押し", (610, 110, 1280, 720)),
        ("wand", "hold", "ワンドの長押し", (610, 110, 1280, 720)),
    )
    tiles = []
    width, height = 410, 280
    with ZipFile(previous) as archive:
        old = json.loads(archive.read("right/input.json"))
        new = json.loads((current / "input.json").read_bytes())
        for field in ("client", "framebuffer", "fov", "gui_scale"):
            if old[field] != new[field]:
                raise ValueError(f"撮影条件が異なります {field}")
        for kind, state, label, crop in views:
            name = f"{PREFIX}{kind}_{state}.png"
            sources = (("初版", archive.read("right/" + name)),
                       ("今回の配布版", (current / "screenshots" / name).read_bytes()))
            for revision, data in sources:
                with Image.open(io.BytesIO(data)) as original:
                    detail = original.convert("RGB").crop(crop)
                detail.thumbnail((width, height-29), Image.Resampling.LANCZOS)
                tile = Image.new("RGB",(width,height),(45,57,57))
                tile.paste(detail,((width-detail.width)//2,29))
                tiles.append((label+"　"+revision,tile))
    sheet("剣とワンドの修正前後","Java Edition 1.21.11 実機　／　右手・画角70°　／　同一範囲の切り出し",
          tiles,output/"sword-wand-revision.png",width,height,2)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("pack",type=Path)
    p.add_argument("right",type=Path)
    p.add_argument("left",type=Path)
    p.add_argument("output",type=Path)
    p.add_argument("--originals",type=Path)
    p.add_argument("--previous",type=Path,help="比較に使用する修正前の原寸撮影ZIP")
    args = p.parse_args()
    inputs = {"右":args.right,"左":args.left}
    digest = hashlib.sha256(args.pack.read_bytes()).hexdigest()
    expected = {"nox_reference","plain_trident"}
    for kind in NAMES:
        states = ["first","third","rear","hold"]
        if kind in BOWS:
            states += ["swing2","draw_early","draw_mid","draw_full"]
        elif kind in ("sword","wand"):
            states.append("swing2")
        expected.update(PREFIX+kind+"_"+state for state in states)
    for folder in inputs.values():
        info = json.loads((folder/"input.json").read_bytes())
        assert info["sha256"] == digest and info["client"] == "1.21.11" and info["fov"] == 70
        assert set(info["shots"]) == expected == {path.stem for path in (folder/"screenshots").glob("*.png")}
    args.output.mkdir(exist_ok=True,parents=True)
    w,h = 288,183
    def frame(side,kind,state):
        with Image.open(inputs[side]/"screenshots"/f"{PREFIX}{kind}_{state}.png") as source:
            assert source.size == (1280,720)
            if state in ("third","rear"):
                source = source.crop((410,260,870,605))
            im = source.convert("RGB")
            im.thumbnail((w,h-22),Image.Resampling.LANCZOS)
        tile = Image.new("RGB",(w,h),(45,57,57))
        tile.paste(im,((w-im.width)//2,22))
        return tile
    hands, rears, virtual = [],[],[]
    for kind,label in NAMES.items():
        for state in ("first","third"):
            for hand in inputs:
                hands.append((label+"・"+hand,frame(hand,kind,state)))
        for hand in inputs:
            rears.append((label+"・"+hand,frame(hand,kind,"rear")))
            virtual.append((label+"・"+hand,frame(hand,kind,"hold")))
    sheet("Java版の握り位置","1.21.11 実クライアント　／　左から一人称・右手／左手、三人称・右手／左手",
          hands,args.output/"java-hands.png",w,h,4)
    sheet("Java版の三人称・背面","1.21.11 実クライアント　／　右手と左手　／　プレイヤー周囲を切り出し",
          rears,args.output/"java-rear.png",w,h,4)
    sheet("Java版の仮想トライデント","1.21.11 実クライアント　／　各武器の番号を持つトライデントを構えた状態",
          virtual,args.output/"java-ring.png",w,h,4)
    motion = []
    for kind in BOWS:
        for hand in inputs:
            for state,title in (("swing2","腕振り"),("draw_early","引き始め"),("draw_mid","中間"),("draw_full","最大")):
                motion.append((NAMES[kind]+"・"+hand+"　"+title,frame(hand,kind,state)))
    sheet("Java版の弓の通常攻撃と引き","1.21.11 実クライアント　／　左右の利き手で同じ攻撃・使用を撮影",
          motion,args.output/"java-client-bows.png",w,h,4)
    if args.previous:
        compare_sword_wand(args.previous,args.right,args.output)
    if args.originals:
        with ZipFile(args.originals,"w",ZIP_STORED) as archive:
            for folder in inputs.values():
                archive.write(folder/"input.json",f"{folder.name}/input.json")
                for src in sorted((folder/"screenshots").glob("*.png")):
                    archive.write(src,f"{folder.name}/{src.name}")


if __name__=="__main__":
    main()
