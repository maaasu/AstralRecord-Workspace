"""隔離された既存の1.21.11撮影フィクスチャで、配布ZIPを着用したフレームを保存する。"""
import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import time
import zipfile


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("pack", type=Path)
    ap.add_argument("fixture", type=Path, help="client-proof-stable.py と client-agent.jar を含む既存の検証環境")
    ap.add_argument("output", type=Path)
    ap.add_argument("--port", type=int, default=27367)
    ap.add_argument("--control-only", action="store_true")
    ap.add_argument("--items", nargs="+", help="撮影する武器のアセット名を空白区切りで指定")
    ap.add_argument("--side", choices=["left", "right","both"], default="both")
    args = ap.parse_args()
    spec = importlib.util.spec_from_file_location("stable", args.fixture / "client-proof-stable.py")
    lib = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(lib)
    runner = lib.module
    work = args.output.resolve()
    work.mkdir(exist_ok=True, parents=True)
    runner.RUN_ROOT = work
    runner.USER = "MossArtQA"
    runner.GAME_PORT, runner.RCON_PORT = args.port, args.port + 1
    with zipfile.ZipFile(args.pack) as pack:
        assert "assets/minecraft/items/trident.json" in pack.namelist()
    items = json.loads((Path(__file__).resolve().parents[2] / "item-models.json").read_bytes())["items"]
    selected = {row["id"] for row in items if row["id"].startswith("stone_moss_")}
    if args.items:
        if set(args.items) - selected or args.control_only:
            ap.error("対象には登録済みのストーンモス武器を指定してください。")
        selected = set(args.items)
    runner.ITEMS = {row["id"]: (row["base_item"].split(":")[1], row["custom_model_data"]) for row in items}
    runner.ITEMS["plain_trident"] = ("trident", 0)
    runner.SHOTS = [("nox_reference","nox_sword",None,"idle","right"),
                    ("plain_trident","plain_trident",None,"idle","right")]
    if not args.control_only:
        for item in (i for i in items if i["id"] in selected):
            name, number = item["id"], item["custom_model_data"]
            runner.ITEMS[name+"_virtual"] = ("trident", number)
            runner.SHOTS.extend([(name+"_first",name,None,"idle","right"),
                                 (name+"_third",name,None,"third_front","right"),
                                 (name+"_rear",name,None,"third_back","right"),
                                 (name+"_hold",name+"_virtual",None,"draw_full","right")])
            if item["base_item"] == "minecraft:bow":
                for state in ("swing2","draw_early","draw_mid","draw_full"):
                    runner.SHOTS.append((name+"_"+state,name,None,state,"right"))
            elif name in ("stone_moss_sword","stone_moss_wand"):
                runner.SHOTS.append((name+"_swing2",name,None,"swing2","right"))
    shutil.copy2(args.fixture/"client-agent.jar",work/"client-agent.jar")
    server = work/"server"
    server.mkdir(exist_ok=True)
    old = lib.art/"held-pose-correction/java-1.21.11-proof/server"
    for name in ("server.jar","eula.txt"):
        if not (server/name).exists():
            shutil.copy2(old/name, server/name)
    for port in (runner.GAME_PORT,runner.RCON_PORT):
        with socket.socket() as s:
            s.bind(("127.0.0.1",port))
    password = secrets.token_hex(16)
    real_rcon = runner.Rcon
    runner.Rcon = lambda port, unused: real_rcon(port,password)
    (server/"server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={runner.GAME_PORT}\nenable-rcon=true\n"
        f"rcon.port={runner.RCON_PORT}\nrcon.password={password}\n"
        "online-mode=false\nenforce-secure-profile=false\ngenerate-structures=false\n"
        "level-type=minecraft:flat\ngamemode=creative\ndifficulty=peaceful\n"
        "spawn-protection=0\nview-distance=4\nsimulation-distance=4\n")
    sides = ("right","left") if args.side=="both" else (args.side,)
    with (server/"run.log").open("wb") as log:
        proc = subprocess.Popen([runner.JAVA,"-Xms320M","-Xmx1200M","-XX:ActiveProcessorCount=3",
                                 "-jar","server.jar","nogui"],cwd=server,stdout=log,stderr=subprocess.STDOUT,
                                stdin=subprocess.DEVNULL,creationflags=subprocess.CREATE_NO_WINDOW)
        link = None
        try:
            until = time.monotonic()+120
            while time.monotonic() < until and proc.poll() is None:
                try:
                    link = real_rcon(runner.RCON_PORT,password)
                    break
                except (OSError, RuntimeError):
                    time.sleep(.5)
            if link is None:
                raise RuntimeError(f"検証サーバーを起動できませんでした。詳細は {log.name}")
            link.command("gamerule minecraft:show_advancement_messages false")
            for side in sides:
                runner.run(side,args.pack.resolve(),None,70,left_main=side=="left")
        finally:
            if link:
                try:
                    link.command("stop")
                finally:
                    link.close()
            try:
                proc.wait(15)
            except subprocess.TimeoutExpired:
                proc.terminate()
                proc.wait(10)
    print("SHA-256",hashlib.sha256(args.pack.read_bytes()).hexdigest())


if __name__ == "__main__":
    main()
