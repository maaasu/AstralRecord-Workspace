"""正式マスターから両アーカイブの手持ち・GUI・仮想武器までを照合する。"""
import argparse
import base64
import hashlib
import json
import re
import struct
from pathlib import Path
from zipfile import ZipFile

PACK = Path(__file__).resolve().parents[2]
CUSTOM = "assets/astralrecord/models/item/custom/"


def require(test, message):
    if not test:
        raise ValueError(message)


def select(node, number, context, using=False, duration=0):
    while True:
        kind = node["type"]
        if kind == "minecraft:model":
            return node["model"]
        if kind == "minecraft:special":
            return node["base"]
        if kind == "minecraft:range_dispatch":
            prop = node["property"]
            require(prop in ("minecraft:custom_model_data","minecraft:use_duration"), prop)
            value = number if prop.endswith("custom_model_data") else duration*node.get("scale",1)
            node = next((e["model"] for e in reversed(node["entries"]) if value >= e["threshold"]),node["fallback"])
        elif kind == "minecraft:select" and node["property"]=="minecraft:display_context":
            node = next((e["model"] for e in node["cases"] if
                         context in (e["when"] if isinstance(e["when"], list) else [e["when"]])),node["fallback"])
        elif kind == "minecraft:condition" and node["property"]=="minecraft:using_item":
            node = node["on_true" if using else "on_false"]
        else:
            raise ValueError(f"未知の振り分け {kind} {node.get('property')}")


def check_master_files(masters):
    owners = {}
    for file in masters.rglob("*.yml"):
        raw = file.read_text(encoding="utf-8-sig")
        num = re.search(r"^customModelData:\s*(\d+)\s*$",raw,re.M)
        if num:
            owners.setdefault(int(num[1]),[]).append(file)
    return owners


def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--java",type=Path,default=PACK/"dist/AstralRecordResourcePack.zip")
    ap.add_argument("--bedrock",type=Path,default=PACK/"dist/AstralRecordResourcePack.mcpack")
    ap.add_argument("--masters",type=Path,default=PACK.parent/"40_filebase/10.features.item")
    args=ap.parse_args()
    master_files=check_master_files(args.masters)
    registry={i["id"]:i for i in json.loads((PACK/"item-models.json").read_bytes())["items"]}
    source={i["id"]:i for i in json.loads((PACK/"blockbench/equipment-source-manifest.json").read_bytes())["items"]}
    with ZipFile(args.java) as je, ZipFile(args.bedrock) as be:
        for archive in (je,be):
            require(archive.testzip() is None and len(archive.namelist())==len(set(archive.namelist())),archive.filename)
        js=lambda path: json.loads(je.read(path))
        bs=lambda path: json.loads(be.read(path))
        catalog=bs("astralrecord_item_models.json")["items"]
        require(len(catalog)==len({r["custom_model_data"] for r in catalog}),"カタログの番号が重複")
        atlas=bs("textures/item_texture.json")["texture_data"]
        trident=bs("attachables/trident.entity.json")["minecraft:attachable"]["description"]
        ctrls=bs("render_controllers/held_weapon.render_controllers.json")["render_controllers"]
        require({"controller.render.item_default":"variable.astralrecord_rendered_weapon == 0.0"} in trident["render_controllers"],"通常トライデント")
        require(any("context.item_slot == 'main_hand'" in line and "astralrecord:held_weapon_model" in line for line in trident["scripts"]["pre_animation"]),"副手の分岐")
        names=[name for name in registry if name.startswith("stone_moss_")]
        require(len(names)==8,"ストーンモスの武器数")
        for name in names:
            item,sources=registry[name],source[name]
            num,base=item["custom_model_data"],item["base_item"].removeprefix("minecraft:")
            master,=master_files[num]
            require(master.name==f"v1.{sources['master_id']}.{name}.yml",name)
            require(re.search(r"^icon:\s*"+base.upper()+r"\s*$",master.read_text(encoding="utf-8-sig"),re.M),name+" 素材")
            require(item["java_virtual_trident"] and item["java_gui_sprite"],name)
            require([r for r in catalog if r["id"]==name]==[{"id":name,"base_item":item["base_item"],"custom_model_data":num,"held_weapon":True}],name)
            ref="astralrecord:item/custom/"+name
            dispatch=js(f"assets/minecraft/items/{base}.json")["model"]
            for path in ("assets/minecraft/items/trident.json","transformed_item_models/assets/minecraft/items/trident.json"):
                virtual=js(path)["model"]
                for node in (dispatch,virtual):
                    for held in (True,False):
                        require(select(node,num,"gui",held)==ref+"_gui",name+" GUI")
                    for mode in ("firstperson_righthand","firstperson_lefthand","thirdperson_righthand","thirdperson_lefthand","ground","fixed"):
                        require(select(node,num,mode)==ref,name+" "+mode)
                require(select(virtual,num,"firstperson_righthand",True)==ref+"_virtual_use",name+" 長押し")
                successor=struct.unpack("<f",struct.pack("<I",struct.unpack("<I",struct.pack("<f",num))[0]+1))[0]
                default=virtual["fallback"]
                for test_num in (0,successor):
                    require(select(virtual,test_num,"gui")==select(default,test_num,"gui"),name+" 既定値")
            if base=="bow":
                for ticks,stage in ((0,0),(12,0),(13,1),(17,1),(18,2),(30,2)):
                    require(select(dispatch,num,"firstperson_righthand",True,ticks)==ref+f"_pull_{stage}",name+" 引き")
            if base=="trident":
                require(select(dispatch,num,"firstperson_righthand",True)==ref+"_virtual_use",name+" 槍の通常使用")
            layer=js(CUSTOM+name+"_gui.json")["textures"]["layer0"].split(":")[1]
            icon=be.read(atlas["astralrecord."+name]["textures"]+".png")
            require(icon==je.read("assets/astralrecord/textures/"+layer+".png"),name+" 共用スプライト")
            att=bs(f"attachables/{name}.json")["minecraft:attachable"]["description"]
            geo=bs(f"models/entity/items/{name}.geo.json")["minecraft:geometry"][0]
            anim=bs(f"animations/{name}.animation.json")["animations"]
            al="weapon_"+name
            controller="controller.render.astralrecord.held_"+name
            require({controller:f"variable.astralrecord_rendered_weapon == {num}"} in trident["render_controllers"],name+" 長押し番号")
            require(ctrls[controller]["geometry"]=="geometry."+al and geo["description"]["identifier"]==att["geometry"]["default"]==trident["geometry"][al],name+" geometry")
            require(trident["textures"][al]==att["textures"]["default"] and set(att["animations"].values())<=set(anim),name+" 参照")
            for pose in ("first_person","third_person","attack"):
                require(trident["animations"][al+"_"+pose]==att["animations"][pose],name+" "+pose)
            hand_texture=be.read(att["textures"]["default"]+".png")
            require(hand_texture==je.read("assets/astralrecord/textures/item/custom/"+name+".png"),name)
            for rel,expected in sources["sha256"].items():
                raw=(PACK/rel).read_bytes()
                data=raw.replace(b"\r\n",b"\n") if rel.endswith((".json",".bbmodel")) else raw
                require(hashlib.sha256(data).hexdigest()==expected,rel)
                if rel.startswith("assets/"):
                    require(je.read(rel)==data,rel+" ZIP")
                elif rel.startswith("bedrock/"):
                    require(be.read(rel[len("bedrock/"):])==data,rel+" MCPACK")
                elif rel.endswith(".bbmodel"):
                    tx=json.loads(raw)["textures"][0]["source"]
                    require(base64.b64decode(tx.split(",",1)[1])==hand_texture,rel+" 埋込テクスチャ")
            print(name,sources["master_id"],item["base_item"],num,len(sources["sha256"]))
    for path in (args.java,args.bedrock):
        print(path.name,hashlib.sha256(path.read_bytes()).hexdigest())


if __name__=="__main__":
    main()
