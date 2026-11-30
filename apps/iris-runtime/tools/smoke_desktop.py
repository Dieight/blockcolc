"""Exercise MC + Sodium + Iris with an isolated demo profile. No account credentials needed.

This is a desktop compatibility test, not Android performance evidence. The supplied
local game, libraries and shader pack are never distributed. Run with Python 3.11+ and JDK 25.
"""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import tempfile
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


def stage_town(bridge, folder, digest=None):
    digest = digest or (folder / "current").read_text("ascii").strip()
    manifest = folder / "objects" / (digest + ".json")
    import re
    if not re.fullmatch("[a-f0-9]{64}", digest) or hashlib.sha256(manifest.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Invalid world pointer in {folder.name}")
    scene = json.loads(manifest.read_bytes())
    sections = scene["sections"]
    objects = bridge / "objects"
    objects.mkdir(exist_ok=True)
    hashes = {record["hash"] for record in sections}
    for key, suffix in [(digest,".json"), *((h,".blocks") for h in hashes)]:
        if not re.fullmatch("[a-f0-9]{64}",key):
            raise ValueError("Invalid section digest")
        source = folder / "objects" / (key+suffix)
        if hashlib.sha256(source.read_bytes()).hexdigest()!=key:
            raise ValueError(f"Damaged scene object {key}")
        destination = objects / source.name
        if not destination.exists():
            try: os.link(source,destination)
            except OSError: shutil.copyfile(source,destination)
    return {"name":folder.name,"revision":digest,"sections":len(sections),"animals":len(scene.get("animals",[])),
            "expectedFurnishings":len(scene.get("furnishings",[]))}


def stage_study(bridge, folder, parent):
    parent_source=json.loads((folder/"objects"/(parent["revision"]+".json")).read_bytes())["source"]
    matches=[p for p in (folder/"objects").glob("*.json")
             if json.loads(p.read_bytes())["source"].startswith(parent_source+"/study/")]
    if len(matches)!=1:
        raise ValueError("Expected one native study fixture for the selected world")
    return {**stage_town(bridge,folder,matches[0].stem),"name":folder.name+" study"}


def verify_weather(bridge,scene):
    source=json.loads((bridge/"objects"/(scene["revision"]+".json")).read_bytes())["source"]
    path=bridge/"atmosphere.json"
    previous=path.read_bytes() if path.exists() else None
    marker=bridge/"sample-weather"
    marker.touch()
    results=[]
    try:
        for label,ticks,rain in [("rain",18000,True),("snow",6000,True),("clear",12000,False)]:
            packet={"source":source,"dayTicks":ticks,"raining":rain,"thundering":False,"snowing":label=="snow"}
            # A nonzero field for the night sample must reach the GPU sky pass.
            # Clear the field for dawn/daylight. Production values come from NativeSky.
            if label=="rain":
                packet["sky"]={"phase":3,"stars":.12,"galaxy":.15,"aurora":.06,"density":1,"gain":.44,
                               "floating":False,"normal":[.82,.22,-.52],"cold":[-1.,0.,0.]}
            temp=path.with_suffix(".tmp")
            temp.write_text(json.dumps(packet),"utf8")
            temp.replace(path)
            start=time.monotonic()
            latest=None
            while time.monotonic()-start<30:
                report=bridge/"client-weather.json"
                if report.is_file():
                    latest=json.loads(report.read_bytes())
                    if (latest["source"]==source and latest["ticks"]==ticks and
                        (label!="rain" or (latest["lunarDay"]==3 and latest["nightPasses"]>0)) and
                        ((rain and latest["rain"]>.8 and latest["precipitation"]==label.upper())
                         or (not rain and latest["rain"]<.05))):
                        results.append({**latest,"case":label,"clientResponseMs":round((time.monotonic()-start)*1000)})
                        break
                time.sleep(.1)
            else:
                raise TimeoutError(f"Client did not apply {label}: {latest}")
    finally:
        marker.unlink(missing_ok=True)
        if previous is None: path.unlink(missing_ok=True)
        else: path.write_bytes(previous)
    return results


def write_camera(bridge,source_hash,x,y,z,yaw,pitch):
    seq=time.monotonic_ns()
    packet=struct.pack(">IIqdddffq",0x42435632,0,0,x,y,z,yaw,pitch,seq)+source_hash
    path=bridge/"camera.bin"
    with path.open("r+b" if path.exists() else "w+b") as stream:
        stream.write(packet); stream.flush()
        stream.seek(8); stream.write(struct.pack(">q",seq)); stream.flush()


def verify_night(bridge,scene,output):
    from PIL import Image, ImageChops, ImageStat
    data=json.loads((bridge/"objects"/(scene["revision"]+".json")).read_bytes())
    cam=data["camera"]
    source=data["source"]
    source_hash=hashlib.sha256(source.encode()).digest()
    def aim(yaw,pitch):
        write_camera(bridge,source_hash,cam["x"],cam["y"],cam["z"],yaw,pitch)
    def capture(name):
        path=bridge/"sample-sky.png"
        path.unlink(missing_ok=True)
        (bridge/"sample-sky").touch()
        end=time.monotonic()+8
        while time.monotonic()<end and not path.exists(): time.sleep(.05)
        path.replace(output/(name+".png"))
        with Image.open(output/(name+".png")) as image:
            w,h=image.size
            return image.convert("RGB").crop((w//8,h//8,w*7//8,h*5//8))
    def difference(a,b):
        return sum(ImageStat.Stat(ImageChops.difference(a,b)).mean)/3
    atmo=bridge/"atmosphere.json"
    previous=atmo.read_bytes() if atmo.exists() else None
    images=[]
    try:
        aim(90,-22)
        for index,enabled in enumerate([False,True,False]):
            field={"phase":4,"stars":1.,"galaxy":float(enabled),"aurora":float(enabled),"density":1.,
                   "gain":.44,"floating":False,"normal":[.82,.22,-.52],"cold":[-1.,0.,0.]}
            packet={"source":source,"dayTicks":18000,"raining":False,"thundering":False,"snowing":False,"sky":field}
            staged=atmo.with_suffix(".tmp")
            staged.write_text(json.dumps(packet),"utf8"); staged.replace(atmo)
            # Wait for shader exposure to settle after switching from daylight to midnight.
            time.sleep(45 if index == 0 else 3)
            images.append(capture("night-"+str(index)))
            if index==0:
                noise=difference(images[0],capture("night-repeat"))
        on=difference(images[0],images[1])
        off=difference(images[1],images[2])
        restored=difference(images[0],images[2])
        result={"enabledDifference":on,"disabledDifference":off,"restoredDifference":restored,"adjacentFrameNoise":noise}
        if min(on,off)<=max(.5,noise*2,restored*1.25):
            raise RuntimeError("No repeatable night-field difference in the rendered sky: "+str(result))
        return result
    finally:
        aim(cam["yaw"],cam["pitch"])
        if previous is None: atmo.unlink(missing_ok=True)
        else: atmo.write_bytes(previous)


def set_pointer(bridge,digest):
    temp=bridge/"next.tmp"
    temp.write_text(digest,"ascii")
    temp.replace(bridge/"current")


def wait_frame(proc,bridge,revision,shader,started,*,startup=False):
    stage_names={"1":"fabricClient","2":"openWorld","3":"clientJoined","4":"sceneApplied"}
    milestones={}
    stage_file=bridge/"startup-stage"
    while time.monotonic()-started<180:
        if proc.poll() is not None:
            raise RuntimeError(f"Minecraft exited {proc.returncode}")
        if (bridge/"failure.txt").is_file():
            raise RuntimeError((bridge/"failure.txt").read_text("utf-8"))
        if startup and stage_file.is_file():
            stage=stage_names.get(stage_file.read_text("ascii"))
            if stage and stage not in milestones:
                milestones[stage]=round((time.monotonic()-started)*1000)
        if (bridge/"frame.json").is_file():
            receipt=json.loads((bridge/"frame.json").read_bytes())
            if receipt["revision"]==revision and receipt["shader"]==shader:
                if startup: receipt["startupMilestonesMs"]=milestones
                return {**receipt,"clientReadyMs":round((time.monotonic()-started)*1000),"pid":proc.pid}
        time.sleep(.05)
    raise TimeoutError(f"No live chunk receipt for {revision}")


def verify_resources(proc,bridge,scene,shader,folder):
    import re
    rows=json.loads((folder/"expected.json").read_bytes())
    if len(rows)!=2:
        raise ValueError("Expected a two-layer native resource fixture")
    destination=bridge.parent/"resourcepacks"
    destination.mkdir(exist_ok=True)
    for row in rows:
        match=re.fullmatch(r"file/(blockcolc-([a-f0-9]{64})\.zip)",row["id"])
        if not match or not re.fullmatch("[a-f0-9]{64}",row["textureSha256"]):
            raise ValueError("Invalid native resource fixture identity")
        archive=folder/match[1]
        if hashlib.sha256(archive.read_bytes()).hexdigest()!=match[2]:
            raise ValueError("Damaged native resource fixture")
        shutil.copyfile(archive,destination/match[1])
    original=scene["revision"]
    manifest=json.loads((bridge/"objects"/(original+".json")).read_bytes())
    baseline=json.loads((bridge/"frame.json").read_bytes())
    if manifest.get("resources"):
        raise ValueError("Start this test with the procedural town's default resources")
    results=[]
    for layers in (rows[:1],rows,[]):
        if layers:
            data=json.dumps({**manifest,"resources":[r["id"] for r in layers]}).encode()
            digest=hashlib.sha256(data).hexdigest()
            (bridge/"objects"/(digest+".json")).write_bytes(data)
        else:
            digest=original
        started=time.monotonic()
        set_pointer(bridge,digest)
        report=wait_frame(proc,bridge,digest,shader,started)
        expected=layers[-1] if layers else {"id":baseline["texturePack"],"textureSha256":baseline["textureSha256"]}
        if (report["texturePack"],report["textureSha256"])!=(expected["id"],expected["textureSha256"]):
            raise RuntimeError("MC resource manager returned the wrong texture or layer")
        results.append({"layers":len(layers),"textureSha256":report["textureSha256"],"elapsedMs":report["clientReadyMs"]})
    return results


def verify_camera(bridge,scene,process_started=None):
    data=json.loads((bridge/"objects"/(scene["revision"]+".json")).read_bytes())
    cam=data["camera"]
    source=hashlib.sha256(data["source"].encode()).digest()
    tx,tz=data["witnessX"]+.5,data["witnessZ"]+.5
    dx,dz=cam["x"]-tx,cam["z"]-tz
    results=[]
    (bridge/"sample-camera").touch()
    try:
        for label,angle,scale in [("orbit",.24,1),("zoom",.24,.75),("reset",0,1)]:
            x=tx+scale*(dx*math.cos(angle)-dz*math.sin(angle))
            z=tz+scale*(dx*math.sin(angle)+dz*math.cos(angle))
            y=cam["y"] if scale==1 else data["witnessY"]+(cam["y"]-data["witnessY"])*scale
            yaw=cam["yaw"]-math.degrees(angle)
            pitch=cam["pitch"]
            started=time.monotonic()
            write_camera(bridge,source,x,y,z,yaw,pitch)
            while time.monotonic()-started<12:
                actual=bridge/"client-camera.json"
                if actual.is_file():
                    observed=json.loads(actual.read_bytes()); p=observed["camera"]
                    delta=abs((p["yaw"]-yaw+180)%360-180)
                    if (observed["revision"]==scene["revision"] and delta<.1 and abs(p["pitch"]-pitch)<.1
                            and math.dist((p["x"],p["y"],p["z"]),(x,y,z))<.12):
                        confirmed = time.monotonic()
                        pose = {"action":label,"clientResponseMs":round((confirmed-started)*1000)}
                        if process_started is not None:
                            pose["fromProcessStartMs"] = round((confirmed-process_started)*1000)
                        results.append(pose)
                        break
                time.sleep(.025)
            else:
                raise TimeoutError(f"Client did not adopt the {label} camera pose")
    finally:
        (bridge/"sample-camera").unlink(missing_ok=True)
    return results


STARTUP_OPTIONS = {
    "baseline": [],
    "early-decode": ["-Dblockcolc.earlySceneDecode=true"],
    "quick-jit": ["-XX:TieredStopAtLevel=1"],
    "both": ["-Dblockcolc.earlySceneDecode=true", "-XX:TieredStopAtLevel=1"],
}


def write_vm_args(path, vm, mode):
    args = [*STARTUP_OPTIONS[mode], *vm]
    path.write_text("\n".join('"'+s.replace("\\","/").replace('"','\\"')+'"' for s in args), "utf-8")


def stop_client(proc):
    if proc.poll() is None:
        proc.terminate()
        try:
            proc.wait(10)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()


def save_seed(proc, bridge):
    marker = bridge / "verify-region-saved"
    marker.unlink(missing_ok=True)
    (bridge / "verify-region-save").touch()
    end = time.monotonic() + 60
    while not marker.exists():
        if time.monotonic() >= end or proc.poll() is not None:
            raise RuntimeError("MC region save did not complete")
        time.sleep(.1)


def startup_order(rounds, compare_with=None):
    # A Williams design balances positions and preceding modes in four rounds.
    modes = tuple(STARTUP_OPTIONS)
    for cycle in range(rounds):
        if compare_with:
            pair = ("baseline", compare_with)
            order = pair if cycle % 2 == 0 else reversed(pair)
        else:
            order = [modes[(index + cycle) % len(modes)] for index in (0, 1, 3, 2)]
        for mode in order:
            yield cycle + 1, mode


def run_startup_suite(work, seed, scene, shader, vm, rounds, record, compare_with=None):
    failed_runs = []
    def fingerprint(path):
        with path.open("rb") as file:
            return hashlib.file_digest(file, "sha256").hexdigest()
    version = subprocess.run(["java", "-version"], capture_output=True, text=True, check=True)
    record({"operation":"suite configuration", "rounds":rounds, "compareWith":compare_with, "sceneRevision":scene["revision"],
            "java":(version.stderr or version.stdout).splitlines()[0],
            "shaderSha256":fingerprint(seed / "shaderpacks" / shader),
            "bridgeSha256":fingerprint(seed / "mods/blockcolc-view.jar")})
    for run, (cycle, mode) in enumerate(startup_order(rounds, compare_with), start=1):
        name = f"suite-{run:03d}-{mode}"
        log_path = work / (name + ".log")
        sample = {**scene, "operation":"desktop cold process", "cycle":cycle, "run":run,
                  "startupMode":mode, "jvmOptions":STARTUP_OPTIONS[mode], "log":log_path.name}
        # Each fully stopped process gets a copy of the same saved chunks,
        # Fabric caches, runtime options and shader. Copy time is outside the timer.
        with tempfile.TemporaryDirectory(dir=work) as directory:
            trial = Path(directory)
            profile = shutil.copytree(seed, trial / "game")
            bridge = profile / "bridge"
            for filename in ("frame.json","failure.txt","startup-stage","client-camera.json"):
                (bridge / filename).unlink(missing_ok=True)
            write_vm_args(trial / "vm.args", vm, mode)
            with log_path.open("wb") as log:
                started = time.monotonic()
                proc = subprocess.Popen(["java","-Dfile.encoding=UTF-8","-Dfabric.noGui=true","@../vm.args"],
                                        cwd=profile, stdout=log, stderr=subprocess.STDOUT)
                print(f"Desktop trial {run}, {mode}, PID {proc.pid}", flush=True)
                try:
                    sample.update(wait_frame(proc, bridge, scene["revision"], shader, started, startup=True))
                    sample["camera"] = verify_camera(bridge, scene, started)
                    sample["firstCameraConfirmedMs"] = sample["camera"][0]["fromProcessStartMs"]
                except (ValueError, RuntimeError, TimeoutError, OSError) as error:
                    sample["error"] = str(error)
                    failed_runs.append(run)
                finally:
                    stop_client(proc)
        if mode in ("early-decode", "both"):
            sample["earlyDecode"] = "unobserved"
            with log_path.open("r", encoding="utf-8", errors="replace") as log:
                for line in log:
                    for outcome in ("reused", "missed"):
                        if "Blockcolc early scene decode " + outcome in line:
                            sample["earlyDecode"] = outcome
        else:
            sample["earlyDecode"] = "disabled"
        record(sample)
    if failed_runs:
        raise RuntimeError(f"Desktop startup trials failed: {failed_runs}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ["minecraft-root", "instance", "shader", "work"]:
        parser.add_argument("--" + key, required=True, type=Path)
    parser.add_argument("--second-shader", type=Path, help="Also exercise a live switch to this local standard pack")
    parser.add_argument("--verify-invalid", action="store_true", help="Require a failure receipt on a deliberately damaged final pack")
    parser.add_argument("--towns",type=Path,help="CI fixture directory containing all four procedural settlements")
    parser.add_argument("--cold-runs",type=int,default=0,help="Additional process starts using the built world cache")
    parser.add_argument("--startup-mode", choices=STARTUP_OPTIONS, default="baseline",
                        help="JVM startup options for a single smoke run and its cold restarts")
    parser.add_argument("--startup-suite", type=int, default=0, metavar="ROUNDS",
                        help="Test all four JVM modes per round from an identical restored town; use 4 for balanced order")
    parser.add_argument("--compare-with", choices=("early-decode","quick-jit","both"),
                        help="Limit --startup-suite to baseline and this mode, alternating order each round")
    parser.add_argument("--verify-journal-repair",action="store_true",help="Corrupt the derived ownership journal before a cold restart and verify its repair")
    parser.add_argument("--verify-resources",type=Path,help="Exercise the two layers from the native CI resource-stack fixture")
    parser.add_argument("--verify-night", action="store_true", help="Compare final client sky pixels with galaxy/aurora off/on/off (requires Pillow)")
    parser.add_argument("--verify-study-weather", action="store_true", help="Enter the native study and observe real client time, rain and snow")
    parser.add_argument("--verify-camera",action="store_true",help="Observe real client orbit, zoom and reset on the first town")
    args = parser.parse_args()
    if args.startup_suite < 0:
        parser.error("--startup-suite cannot be negative")
    if args.compare_with and not args.startup_suite:
        parser.error("--compare-with requires --startup-suite")
    if args.startup_suite:
        if not args.towns:
            parser.error("--startup-suite needs native --towns fixtures to verify actual camera motion")
        if (args.startup_mode != "baseline" or args.cold_runs or args.second_shader or args.verify_invalid or
            args.verify_journal_repair or args.verify_resources or args.verify_night or args.verify_study_weather):
            parser.error("Run the startup suite separately from individual modes, cold restarts, and mutation tests")
    if args.verify_journal_repair and args.cold_runs<1: parser.error("Journal recovery requires a cold restart")
    if args.cold_runs<0:
        parser.error("--cold-runs cannot be negative")
    if (args.verify_camera or args.verify_study_weather or args.verify_night or args.verify_resources) and not args.towns:
        parser.error("The camera, study and weather tests require source-tagged town fixtures")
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
    if args.towns:
        names = ("natural-valley",) if args.startup_suite else ("natural-valley","mosaic-coast","ocean-island","classic-island")
        towns=[stage_town(bridge,args.towns/name) for name in names]
        phases=towns if args.startup_suite else [*towns,towns[0]]
        if args.verify_study_weather:
            room=stage_study(bridge,args.towns/"natural-valley",towns[0])
            phases[1:1]=[room,towns[0]]
    else:
        phases=[{"name":"grass","revision":publish_scene(bridge,"minecraft:grass_block")},
                {"name":"gold","revision":publish_scene(bridge,"minecraft:gold_block")}]
    vm = ["-Xmx2500m","--enable-native-access=ALL-UNNAMED","-Dblockcolc.iris.view=true","-Dblockcolc.iris.diagnostics=true",
          "-Dfabric.gameJarPath="+str(client),"-cp",classpath,metadata["mainClass"],
          "--demo","--version","26.2","--gameDir",".","--assetsDir",str(root/"assets"),
          "--assetIndex",metadata["assetIndex"]["id"],"--accessToken","0","--username","Player",
          "--graphicsBackend","opengl","--width","640","--height","480"]
    if args.verify_resources: vm.insert(1,"-Dblockcolc.iris.verifyResourceStack=true")
    write_vm_args(work / "vm.args", vm, args.startup_mode)
    receipts=[]
    selected="local-smoke.zip"
    def select_shader(name):
        path=profile/"config/iris.properties"
        temp=path.with_suffix(".next")
        temp.write_text(f"enableShaders=true\nshaderPack={name}\n","ascii")
        temp.replace(path)
    def record(data):
        receipts.append(data)
        (work/"desktop-result.json").write_text(json.dumps(receipts,indent=2),"utf-8")
        print(json.dumps(data),flush=True)
    for run in range(1+args.cold_runs):
        scenes=phases if run==0 else [phases[0]]
        if args.verify_journal_repair and run==1:
            (bridge/"recovered-section-count").unlink(missing_ok=True)
            (bridge/"owned.json").write_text("corrupt fixture","utf8")
        set_pointer(bridge,scenes[0]["revision"])
        for name in ["frame.json","failure.txt","startup-stage"]:
            (bridge/name).unlink(missing_ok=True)
        with (work/("client.log" if run==0 else f"cold-{run}.log")).open("wb") as log:
            started=time.monotonic()
            proc=subprocess.Popen(["java","-Dfile.encoding=UTF-8","-Dfabric.noGui=true","@../vm.args"],cwd=profile,stdout=log,stderr=subprocess.STDOUT)
            print(f"Isolated demo JVM PID {proc.pid}",flush=True)
            try:
                for index,scene in enumerate(scenes):
                    if index:
                        started=time.monotonic()
                        set_pointer(bridge,scene["revision"])
                    receipt=wait_frame(proc,bridge,scene["revision"],selected,started,startup=index==0)
                    if "expectedFurnishings" in scene and scene["expectedFurnishings"]!=receipt["furnishingParts"]:
                        raise ValueError("Client furnishing count differs from the native study")
                    record({**scene,**receipt,"operation":"suite seed" if args.startup_suite else "world switch" if index else "process start",
                            "startupMode":args.startup_mode,"run":run})
                    if args.verify_resources and run==0 and index==0:
                        record({"operation":"resource pack selection","samples":verify_resources(proc,bridge,scene,selected,args.verify_resources)})
                    if args.verify_night and run==0 and index==0:
                        record({"operation":"night framebuffer","shader":selected,"metrics":verify_night(bridge,scene,work)})
                    if args.verify_study_weather and run==0 and index==0:
                        record({"operation":"live weather","samples":verify_weather(bridge,scene)})
                    if args.verify_camera and run==0 and index==0:
                        record({"operation":"host camera","revision":scene["revision"],"poses":verify_camera(bridge,scene)})
                if run==0 and args.second_shader:
                    selected="second.zip"
                    started=time.monotonic()
                    select_shader(selected)
                    record({**scenes[-1],**wait_frame(proc,bridge,scenes[-1]["revision"],selected,started),"operation":"shader switch","run":run})
                if (args.verify_journal_repair or args.startup_suite) and run==0:
                    save_seed(proc, bridge)
                if args.verify_journal_repair and run==1:
                    repaired=json.loads((bridge/"owned.json").read_bytes())
                    recovered=int((bridge/"recovered-section-count").read_text())
                    if not 0<recovered<=len(repaired["tiles"]) or not repaired["sha256"]:
                        raise RuntimeError("Ownership index was not restored from saved MC regions")
                    record({"operation":"repaired ownership index","recoveredSections":recovered,"sections":len(repaired["tiles"])})
                if run==args.cold_runs and args.verify_invalid:
                    (profile/"shaderpacks/broken.zip").write_bytes(b"not a zip")
                    select_shader("broken.zip")
                    deadline=time.monotonic()+60
                    while not (bridge/"failure.txt").is_file():
                        if proc.poll() is not None or time.monotonic()>=deadline:
                            raise RuntimeError("Iris did not report the damaged pack")
                        time.sleep(.1)
                    print("Damaged shader rejected: "+(bridge/"failure.txt").read_text("utf-8"),flush=True)
            finally:
                stop_client(proc)
    if args.startup_suite:
        run_startup_suite(work, profile, phases[0], selected, vm, args.startup_suite, record, args.compare_with)


if __name__ == "__main__":
    main()
