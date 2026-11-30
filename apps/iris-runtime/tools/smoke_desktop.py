"""Exercise MC + Sodium + Iris with an isolated demo profile. No account credentials needed.

This is a desktop compatibility test, not Android performance evidence. The supplied
local game, libraries and shader pack are never distributed. Run with Python 3.11+ and JDK 25.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from build_bridge import artifacts, build, host_library


def publish_scene(bridge, block):
    objects = bridge / "objects"
    objects.mkdir(parents=True, exist_ok=True)

    def save(data, ext):
        sha = hashlib.sha256(data).hexdigest()
        (objects / (sha + ext)).write_bytes(data)
        return sha

    # A known 16x16 island and visible center block for this transport test.
    palette = [b"minecraft:air", block.encode("ascii")]
    section = struct.pack(">IH", 0x42435331, len(palette))
    section += b"".join(struct.pack(">H", len(p)) + p for p in palette)
    section += struct.pack(">HHHH", 256, 1, 3840, 0)
    data = {"format":1,"sections":[{"x":0,"y":4,"z":0,"hash":save(section,".blocks")}],
            "camera":{"x":8,"y":72,"z":24,"yaw":180,"pitch":29},
            "dayTicks":6000,"raining":False,"thundering":False,"witnessX":8,"witnessY":64,"witnessZ":8,
            "animals":[{"id":1,"species":"cow","x":9.5,"y":65,"z":9.5,"yaw":45}]}
    digest = save(json.dumps(data).encode(), ".json")
    temp = bridge / "current.tmp"
    temp.write_text(digest, encoding="ascii")
    temp.replace(bridge / "current")
    return digest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ["minecraft-root", "instance", "shader", "work"]:
        parser.add_argument("--" + key, required=True, type=Path)
    parser.add_argument("--second-shader", type=Path, help="Also exercise a live switch to this local standard pack")
    parser.add_argument("--verify-invalid", action="store_true", help="Require a failure receipt on a deliberately damaged final pack")
    args = parser.parse_args()
    root, instance, shader, work = [p.resolve() for p in [args.minecraft_root, args.instance, args.shader, args.work]]
    work.mkdir(parents=True, exist_ok=False)
    profile = work / "game"
    for name in ["mods","shaderpacks","config","bridge"]:
        (profile / name).mkdir(parents=True, exist_ok=True)
    client, libs, mods = artifacts(root, instance)
    for name, mod in mods.items():
        shutil.copyfile(mod, profile/"mods"/(name+".jar"))
    build(root, instance, profile/"mods/blockcolc-view.jar")
    shutil.copyfile(shader, profile/"shaderpacks/local-smoke.zip")
    if args.second_shader:
        shutil.copyfile(args.second_shader, profile/"shaderpacks/second.zip")
    (profile/"config/iris.properties").write_text("enableShaders=true\nshaderPack=local-smoke.zip\n", "ascii")
    (profile/"options.txt").write_text("onboardAccessibility:false\nrenderDistance:4\nsimulationDistance:5\nmaxFps:30\npauseOnLostFocus:false\n", "utf-8")
    metadata = json.loads((instance / (instance.name + ".json")).read_text("utf-8-sig"))
    for item in metadata["libraries"]:
        parts = item["name"].split(":")
        if len(parts) == 4 and host_library(item):
            native = item.get("downloads",{}).get("artifact",{}).get("path")
            if native and (root/"libraries"/native).is_file():
                libs.append(root/"libraries"/native)
    classpath=os.pathsep.join(str(p) for p in [*libs, client])
    bridge = profile / "bridge"
    digest = publish_scene(bridge, "minecraft:grass_block")
    vm = ["-Xmx2500m","--enable-native-access=ALL-UNNAMED","-Dblockcolc.iris.view=true","-Dblockcolc.iris.diagnostics=true",
          "-Dfabric.gameJarPath="+str(client),"-cp",classpath,metadata["mainClass"],
          "--demo","--version","26.2","--gameDir",".","--assetsDir",str(root/"assets"),
          "--assetIndex",metadata["assetIndex"]["id"],"--accessToken","0","--username","Player",
          "--graphicsBackend","opengl","--width","640","--height","480"]
    argfile = work/"vm.args"
    argfile.write_text("\n".join('"'+s.replace("\\","/").replace('"','\\"')+'"' for s in vm), "utf-8")
    with (work/"client.log").open("wb") as log:
        proc=subprocess.Popen(["java","-Dfile.encoding=UTF-8","-Dfabric.noGui=true","@../vm.args"],cwd=profile,stdout=log,stderr=subprocess.STDOUT)
        print(f"Isolated demo JVM PID {proc.pid}",flush=True)
        receipts=[]
        try:
            for phase in range(3 if args.second_shader else 2):
                deadline=time.monotonic()+180
                while time.monotonic()<deadline:
                    if proc.poll() is not None:
                        raise RuntimeError(f"Minecraft exited {proc.returncode}, see {log.name}")
                    if (bridge/"failure.txt").exists():
                        raise RuntimeError((bridge/"failure.txt").read_text("utf-8"))
                    if (bridge/"frame.json").exists():
                        receipt=json.loads((bridge/"frame.json").read_text("utf-8"))
                        if receipt["revision"]==digest and receipt["shader"]==("second.zip" if phase==2 else "local-smoke.zip"):
                            receipts.append(receipt)
                            print(json.dumps(receipt),flush=True)
                            break
                    time.sleep(.2)
                else:
                    raise TimeoutError(f"No live chunk receipt for phase {phase}; see {log.name}")
                if phase==0:
                    digest=publish_scene(bridge,"minecraft:gold_block")
                elif phase==1 and args.second_shader:
                    (profile/"config/iris.properties").write_text("enableShaders=true\nshaderPack=second.zip\n","ascii")
            if args.verify_invalid:
                (profile/"shaderpacks/broken.zip").write_bytes(b"not a zip")
                (profile/"config/iris.properties").write_text("enableShaders=true\nshaderPack=broken.zip\n","ascii")
                deadline=time.monotonic()+60
                while not (bridge/"failure.txt").is_file():
                    if proc.poll() is not None or time.monotonic()>=deadline:
                        raise RuntimeError("Iris did not report the damaged pack")
                    time.sleep(.1)
                print("Damaged shader rejected: "+(bridge/"failure.txt").read_text("utf-8"),flush=True)
            (work/"desktop-result.json").write_text(json.dumps(receipts,indent=2),"utf-8")
        finally:
            if proc.poll() is None:
                proc.terminate()
                try: proc.wait(10)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()


if __name__ == "__main__":
    main()
