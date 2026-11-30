"""Capture or verify four real source skies per orientation/theme/quality/motion shard.

--plan and --verify-only are offline. No saved phase or prior build is inferred from a filename.
"""
import argparse
import csv
import hashlib
from itertools import product
import json
from pathlib import Path
import subprocess
import sys

SOURCE = (("noon", 720, "clear", False), ("snow", 720, "snow", False),
          ("storm", 970, "rain", True), ("night", 60, "clear", False))
SCENES = {"pages": ("quick", "overview", "tasks", "statistics", "study", "settings", "friends", "input"),
          "business": ("focus", "report", "rest")}
MARKER = {"quick": "clock/scale", "overview": "overview/summary", "tasks": "open/projects",
          "statistics": "day/range", "study": "open/achievements", "settings": "settings/appearance",
          "friends": "account/open", "input": "input", "focus": "clock/focus", "report": "report/face", "rest": "clock/rest"}


def shard(n):
    return {"shard": n, "orientation": "landscape" if n & 1 else "portrait", "theme": "dark" if n & 2 else "light",
            "quality": "cinematic" if n & 4 else "paper", "motion": "reduced" if n & 8 else "normal",
            "cases": ["w%02d" % (n + 16 * i) for i in range(4)]}


def read_images(directory, manifest):
    files = [s[k] for s in manifest["stills"] for k in ("screen", "before", "after")]
    files.extend(f for t in manifest["transitions"] for f in t["frames"])
    for ref in files:
        name = ref["file"]
        if Path(name).name != name:
            raise ValueError("Invalid image name " + name)
        path = directory / name
        with path.open("rb") as image:
            if image.read(8) != b"\x89PNG\r\n\x1a\n":
                raise ValueError("Invalid PNG " + name)
            image.seek(0)
            if hashlib.file_digest(image, "sha256").hexdigest() != ref["sha256"]:
                raise ValueError("Image digest mismatch " + name)


def verify(path, case, scope):
    m = json.loads(path.read_text(encoding="utf-8"))
    if not m["complete"] or m["group"] + "-world.json" != path.name:
        raise ValueError("Incomplete or mismatched device receipt")
    read_images(path.parent, m)
    stills = {s["scene"]: s for s in m["stills"]}
    observed = {f["scene"]: f["observed"] for f in m["facts"] if "observed" in f}
    arrivals = m["transitions"]
    if any(not t["arrived"] or len(t["frames"]) < 5 or not t["frames"][0]["atNs"] <= t["inputNs"] < t["frames"][-1]["atNs"] for t in arrivals):
        raise ValueError("Missing sampled arrival")
    if scope == "business":
        db = {f["scene"]: f["sqlite"] for f in m["facts"] if "sqlite" in f}
        if (len({db[s]["plan"]["id"] for s in SCENES[scope]}) != 1 or
                any(db[s]["plan"]["phase"] != s.upper() for s in SCENES[scope]) or
                db["report"]["historyCount"] != db["focus"]["historyCount"] + 1 or
                db["rest"]["reportCount"] != db["focus"]["reportCount"] + 1 or
                [(t["from"], t["to"]) for t in arrivals] != [("prepared","focus"),("focus","report"),("report","rest")]):
            raise ValueError("Missing natural deadline, committed report or corresponding SQLite state")
    else:
        named = {(t["from"], t["to"], t.get("physicalId")) for t in arrivals}
        for s in ("tasks","statistics","study","settings","friends"):
            if ("overview",s,"nav/"+s) not in named:
                raise ValueError("Missing physical travel to " + s)
        if ("notes","input","text/note-add") not in named or ("input","notes","input/cancel") not in named:
            raise ValueError("Missing editor travel")
    rows = []
    for i, (sky, minutes, kind, thunder) in enumerate(SOURCE):
        condition = case["cases"][i]
        for scene in SCENES[scope]:
            key = condition + "-" + scene
            q = observed[key]
            expected = (condition, scene, sky, minutes, kind, thunder, case["orientation"], case["theme"], case["quality"], case["motion"] == "reduced")
            values = tuple(q[k] for k in ("id","scene","sourceSky","sourceMinutes","sourceKind","thunderstorm","orientation","theme","quality","reduceMotion"))
            if values != expected or MARKER[scene] not in q["projectedIds"]:
                raise ValueError("Condition or real marker mismatch " + key)
            effective = "noon" if scene == "overview" else sky
            uniforms = q["nativeUniforms"]
            cloud, precipitation = {"noon": (.12,0.),"snow": (.5,.12),"storm": (1.,1.),"night": (.12,0.)}[sky]
            if abs(q["cloudIntensity"] - cloud) > 1e-5 or abs(q["precipitationIntensity"] - precipitation) > 1e-5:
                raise ValueError("Adopted source intensity mismatch " + key)
            if (q["effectiveSky"] != effective or (uniforms["nightFactor"] > .7) != (effective == "night") or
                    (uniforms["clearSky"] < .5) != (effective in ("snow","storm")) or
                    q["colorConfig"]["bloom"] != (case["quality"] == "cinematic") or
                    q["colorConfig"]["direct"] != (case["quality"] == "paper") or
                    q["worldShot"]["sceneMotionEnabled"] != q["expectedMotion"]):
                raise ValueError("Applied lighting, motion or renderer mismatch " + key)
            if q["sharedPhoto"] != (scene == "overview" and i > 0):
                raise ValueError("Only an explicitly observed, canonical noon overview can share a photo")
            if q["sharedPhoto"]:
                reference = observed[case["cases"][0] + "-overview"]
                canonical = reference["nativeUniforms"]
                same_light = all(abs(uniforms[k]-canonical[k]) < .01 for k in ("nightFactor","clearSky","exposure"))
                same_direction = all(abs(a-b) < .01 for a,b in zip(uniforms["sky"]["sunDirection"],canonical["sky"]["sunDirection"],strict=True))
                view, base = q["worldShot"]["camera"], reference["worldShot"]["camera"]
                same_camera = all(abs(view[k]-base[k]) < .001 for k in ("distance","pitch","azimuth","fov","width","height")) and all(
                    abs(a-b) < .001 for a,b in zip(view["target"],base["target"],strict=True))
                if not same_light or not same_direction or not same_camera or set(q["projectedIds"]) != set(reference["projectedIds"]):
                    raise ValueError("Canonical noon image could not represent independently observed source " + key)
            photo = stills[q["photoScene"]]
            if (photo["screen"]["width"] > photo["screen"]["height"]) != (case["orientation"] == "landscape"):
                raise ValueError("Photo orientation mismatch " + key)
            if scene == "study":
                room = photo["interior"]
                if not (room["active"] and room["sequence"] > 0 and room["sequence"] == room["presentedSequence"] and room["items"]):
                    raise ValueError("Unsettled interior " + key)
            ime_top = q.get("imeTop")
            if scene == "input" and (not q["imeEnabled"] or not isinstance(ime_top, int) or not 0 < ime_top < photo["screen"]["height"]):
                raise ValueError("No evidenced system keyboard region " + key)
            rows.append({"case":condition,"shard":case["shard"],"scope":scope,"scene":scene,"sourceSky":sky,
                         "effectiveSky":effective,"sharedPhoto":q["sharedPhoto"],"photo":str(path.parent/photo["screen"]["file"]),
                         "before":str(path.parent/photo["before"]["file"]),"after":str(path.parent/photo["after"]["file"]),
                         "surfaceX":photo["before"]["x"],"surfaceY":photo["before"]["y"],
                         "beforeNs":photo["before"]["atNs"],"screenNs":photo["screen"]["atNs"],"afterNs":photo["after"]["atNs"],
                         "imeTop":q.get("imeTop"),"exposure":uniforms["exposure"],"nightFactor":uniforms["nightFactor"],
                         "clearSky":uniforms["clearSky"],"cloudIntensity":q["cloudIntensity"],"precipitationIntensity":q["precipitationIntensity"],
                         "thunderstorm":q["thunderstorm"],"reviewStatus":"awaiting visual review",
                         "aesthetics":"","worldImmersion":"","legibility":"","operation":"","notes":""})
    if len(stills) != len({r["photo"] for r in rows}):
        raise ValueError("Unused or duplicate source photo")
    return rows


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--shards", nargs="+", type=int, choices=range(16), default=list(range(16)))
    p.add_argument("--scope", choices=["both", "pages", "business"], default="both")
    p.add_argument("--plan", action="store_true")
    p.add_argument("--verify-only", action="store_true")
    p.add_argument("--resume", action="store_true", help="Skip locally verified shards from the same round and installed build")
    p.add_argument("--output", type=Path)
    p.add_argument("--serial")
    p.add_argument("--adb", default="adb")
    p.add_argument("--round", type=int, default=10)
    p.add_argument("--project", choices=["glass-work","archive-house"], default="glass-work")
    a = p.parse_args()
    scopes = SCENES if a.scope == "both" else (a.scope,)
    tasks = list(product(map(shard,dict.fromkeys(a.shards)),scopes))
    if a.plan:
        print(json.dumps([dict(case, scope=scope, endpointsPerSky=list(SCENES[scope])) for case,scope in tasks], indent=2))
        return
    if a.output is None or not a.verify_only and not a.serial:
        p.error("Specify --output, and --serial only for active capture")
    if a.round <= 0:
        p.error("Round must be positive")
    a.output.mkdir(parents=True,exist_ok=True)
    good, bad = [], []
    for case, scope in tasks:
        code = "g%02d" % case["shard"]
        group = "r%d-%s-world-fit-%s-%s%s-%s" % (a.round,case["orientation"],scope,case["quality"],
                "-timber" if a.project=="archive-house" else "",code)
        folder = a.output/code
        path = folder/(group+"-world.json")
        if a.resume and not a.verify_only and path.is_file():
            try:
                good.extend(verify(path,case,scope))
                print("Reused verified local shard",group,flush=True)
                continue
            except (KeyError, ValueError, OSError):
                pass
        if not a.verify_only:
            command = [sys.executable,str(Path(__file__).with_name("capture-immersive-pages.py")),"--adb",a.adb,"--serial",a.serial,
                       "--output",str(folder),"--round",str(a.round),"--profile","world-fit-"+scope,"--case-id",code,
                       "--orientation",case["orientation"],"--quality",case["quality"],"--motion",case["motion"],
                       "--theme",case["theme"],"--project",a.project]
            exit_code = subprocess.run(command,check=False).returncode
            if exit_code:
                bad.append({"group":group,"failure":"instrumentation or collection exit %d" % exit_code})
                continue
        try:
            good.extend(verify(path,case,scope))
        except (KeyError, OSError, ValueError) as e:
            bad.append({"group":group,"failure":str(e)})
    report = {"plannedShards":len(tasks),"verifiedEndpoints":len(good),"uniquePhotos":len({r["photo"] for r in good}),"open":bad}
    name = "fit-%d-%s-shards-%s" % (a.round,a.scope,"-".join(map(str,dict.fromkeys(a.shards))))
    (a.output/(name+"-status.json")).write_text(json.dumps(report,indent=2),encoding="utf-8")
    if good:
        with (a.output/(name+"-source.csv")).open("w",encoding="utf-8-sig",newline="") as f:
            writer = csv.DictWriter(f,fieldnames=list(good[0]))
            writer.writeheader()
            writer.writerows(good)
    print(json.dumps(report,indent=2))
    if bad:
        sys.exit(1)


if __name__ == "__main__":
    main()
