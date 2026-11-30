"""Compile the optional Fabric bridge against an explicitly supplied local 26.2 installation.

Only this project's classes, metadata and authored world resources are written to the output JAR.
"""
import argparse
import json
from pathlib import Path
import os
import platform
import re
import subprocess
import tempfile
import zipfile
from bridge_assets import write_resources

ROOT = Path(__file__).resolve().parent


def host_library(item):
    rules = item.get("rules")
    if rules is None:
        return True
    host = {"Windows":"windows", "Darwin":"osx", "Linux":"linux"}[platform.system()]
    allowed = False
    for rule in rules:
        target = rule.get("os", {})
        if (target.get("name", host) == host and not rule.get("features")
            and re.search(target.get("arch", ".*"), platform.machine(), re.I)
            and re.search(target.get("version", ".*"), platform.version())):
            allowed = rule["action"] == "allow"
    return allowed


def artifacts(mc_root, instance):
    metadata = json.loads((instance / (instance.name + ".json")).read_text("utf-8-sig"))
    client = instance / (instance.name + ".jar")
    with zipfile.ZipFile(client) as jar:
        version = json.loads(jar.read("version.json"))
    if version["id"] != "26.2":
        raise ValueError("Expected Minecraft 26.2")
    libraries = []
    for item in metadata["libraries"]:
        coords = item["name"].split(":")
        if len(coords) > 3 or not host_library(item):
            continue
        group, name, version = coords
        path = mc_root / "libraries" / group.replace(".", "/") / name / version / f"{name}-{version}.jar"
        if not path.is_file():
            raise FileNotFoundError(path)
        libraries.append(path)
    mods = {}
    for path in (instance / "mods").glob("*.jar"):
        with zipfile.ZipFile(path) as jar:
            if "fabric.mod.json" not in jar.namelist():
                continue
            mod_id = json.loads(jar.read("fabric.mod.json"))["id"]
            if mod_id in {"iris", "sodium", "fabric-api"}:
                if mod_id in mods:
                    raise ValueError(f"Multiple installed versions of {mod_id}")
                mods[mod_id] = path
    missing = {"iris", "sodium", "fabric-api"} - mods.keys()
    if missing:
        raise ValueError(f"Missing installed mods: {missing}")
    return client, libraries, mods


def build(mc_root, instance, output):
    compile_bridge(*artifacts(mc_root, instance), output)


def javac(work, destination, classpath, sources):
    # Argument files avoid the Windows process command-line size limit.
    args = ["--release","25","-encoding","UTF-8","-proc:none","-cp",classpath,"-d",str(destination),*map(str,sources)]
    argfile = work / "javac.args"
    argfile.write_text("\n".join('"' + a.replace("\\","/").replace('"','\\"') + '"' for a in args), "utf-8")
    subprocess.run(["javac","-J-Dfile.encoding=UTF-8","@"+str(argfile)],check=True)


def compile_bridge(client, libraries, mods, output):
    libs = list(libraries)
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        work = Path(temp)
        classes = work / "classes"
        classes.mkdir()
        with zipfile.ZipFile(mods["fabric-api"]) as jar:
            for entry in json.loads(jar.read("fabric.mod.json"))["jars"]:
                name = entry["file"]
                nested = work / Path(name).name
                nested.write_bytes(jar.read(name))
                libs.append(nested)
        sources = sorted((ROOT / "src/main/java").rglob("*.java"))
        classpath = os.pathsep.join(str(p) for p in [client, *libs, *mods.values()])
        javac(work, classes, classpath, sources)
        test_classes = work / "test-classes"
        test_classes.mkdir()
        test_classpath = os.pathsep.join([str(classes), classpath])
        javac(work, test_classes, test_classpath, [ROOT / "src/test/java/com/blockcolc/iris/EarlySceneDecodeTest.java"])
        subprocess.run(["java","com.blockcolc.iris.EarlySceneDecodeTest",str(work / "fixture")],
                       env={**os.environ, "CLASSPATH": str(test_classes) + os.pathsep + test_classpath}, check=True)
        jar_path = work / "bridge.jar"
        with zipfile.ZipFile(jar_path,"w",compression=zipfile.ZIP_DEFLATED) as jar:
            write_resources(jar)
            for root in [classes, ROOT / "src/main/resources"]:
                for source in sorted(root.rglob("*")):
                    if source.is_file():
                        jar.write(source,source.relative_to(root).as_posix())
        os.replace(jar_path, output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--minecraft-root", required=True, type=Path)
    parser.add_argument("--instance", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    build(args.minecraft_root.resolve(), args.instance.resolve(), args.output.resolve())
