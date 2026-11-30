"""Build the two release splits with locked public compile inputs in a private build directory.

Only the APKs created by build_pack belong in a release. Game client classes and
Fabric mods are javac inputs. This build never downloads a game asset index or world.
"""
import argparse
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from urllib.parse import quote
import zipfile

import build_pack

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT.parent))
from build_bridge import compile_bridge

MODS = {
    "mods/fabric-api.jar": "P7dR8mSH/versions/UWwhUX3k/fabric-api-0.160.0%2B26.2.jar",
    "mods/iris.jar": "YL57xq9U/versions/gxZWWnKH/iris-fabric-1.11.4%2Bmc26.2.jar",
    "mods/sodium.jar": "AANobbMI/versions/xJZxADzI/sodium-fabric-0.9.2%2Bmc26.2.jar",
}
CLIENT = "https://piston-data.mojang.com/v1/objects/2dc72797acbc1b63fc16a11c4ac393605f453754/client.jar"
LIBRARIES = {
    "fabric-loader", "sponge-mixin", "datafixerupper", "authlib", "brigadier",
    "gson", "guava", "fastutil", "joml", "slf4j-api", "asm", "asm-tree",
}


def fetch(cache, url, sha):
    dest = cache / sha
    if dest.is_file():
        build_pack.verify(dest, sha)
        return dest
    with tempfile.NamedTemporaryFile(dir=cache, delete=False) as handle:
        temp = Path(handle.name)
    try:
        subprocess.run(["curl", "--fail", "--location", "--silent", "--show-error", "--retry", "3",
                        "--proto", "=https", "--proto-redir", "=https", "--max-time", "300",
                        "--output", str(temp), url], check=True)
        build_pack.verify(temp, sha)
        temp.replace(dest)
        return dest
    finally:
        temp.unlink(missing_ok=True)


def compile_inputs(cache, amethyst, work):
    libraries = []
    mods = {}
    for item in json.loads((ROOT / "game-lock.json").read_bytes())["files"]:
        path = item["path"]
        if path == "client.jar":
            client = fetch(cache, CLIENT, item["sha256"])
        elif path in MODS:
            mods[Path(path).stem] = fetch(cache, "https://cdn.modrinth.com/data/" + MODS[path], item["sha256"])
        elif path.startswith("libraries/") and Path(path).parts[-3] in LIBRARIES:
            origin = "https://maven.fabricmc.net/" if path.startswith(("libraries/net/fabricmc/", "libraries/org/ow2/asm/")) else "https://libraries.minecraft.net/"
            libraries.append(fetch(cache, origin + quote(path.removeprefix("libraries/")), item["sha256"]))
    with zipfile.ZipFile(amethyst) as vendor:
        for name in vendor.namelist():
            if name.startswith("assets/components/lwjgl3/3.4.1/") and name.endswith(".jar"):
                library = work / Path(name).name
                library.write_bytes(vendor.read(name))
                libraries.append(library)
    bridge = work / "blockcolc-view.jar"
    compile_bridge(client, libraries, mods, bridge)
    return bridge


def build(args):
    args.output.mkdir(parents=True, exist_ok=True)
    args.cache.mkdir(parents=True, exist_ok=True)
    amethyst = fetch(args.cache, build_pack.PUBLISHER + "Amethyst-Android/releases/download/1.1.7/Amethyst.apk",
                     build_pack.AMETHYST)
    license_file = fetch(args.cache, "https://raw.githubusercontent.com/AngelAuraMC/Amethyst-Android/1.1.7/LICENSE",
                         build_pack.LICENSE)
    with tempfile.TemporaryDirectory(dir=args.cache) as directory:
        work = Path(directory)
        bridge = compile_inputs(args.cache, amethyst, work)
        for abi in args.abi or build_pack.JRE:
            name = "jre25-android-" + ("arm64" if abi == "arm64-v8a" else abi) + ".tar.xz"
            jre = fetch(args.cache, build_pack.PUBLISHER + "angelauramc-openjdk-build/releases/download/download_jre25/" + name,
                        build_pack.JRE[abi])
            staging = work / abi
            staging.mkdir()
            suffix = ".exe" if sys.platform == "win32" else ""
            pack = argparse.Namespace(amethyst=amethyst, license=license_file, bridge=bridge, abi=abi, jre=jre,
                android_jar=args.android_jar, ndk=args.ndk, aapt2=args.tools / ("aapt2" + suffix),
                zipalign=args.tools / ("zipalign" + suffix), package=args.package, code=args.code,
                output=args.output / ("iris-" + abi + ".apk"))
            build_pack.package(pack, staging)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for field in ("cache", "output", "android-jar", "ndk", "tools"):
        parser.add_argument("--" + field, type=lambda s: Path(s).resolve(), required=True)
    parser.add_argument("--package", choices=("com.blockcolc.preview", "com.blockcolc.app"), required=True)
    parser.add_argument("--code", type=int, required=True)
    parser.add_argument("--abi", choices=build_pack.JRE, action="append")
    args = parser.parse_args()
    if not 0 < args.code <= 2100000000:
        parser.error("Invalid Android versionCode")
    build(args)
