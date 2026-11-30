"""Build one unsigned Android feature split, without copying the user's game to it.

The caller signs the aligned output with the same certificate as the base APK.
Inputs are pinned release binaries and a locally compiled blockcolc-view.jar.
"""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import shutil
import platform
import io
import sys
import subprocess
import tarfile
import tempfile
import zipfile
from xml.etree import ElementTree as ET

PUBLISHER = "https://github.com/AngelAuraMC/"
AMETHYST = "6b5579e93f50a62f4d96279683bb447325e5a4de9015deae787eee56c248211f"
JRE = {
    "arm64-v8a": "d3eb7afe2240c26728a1bb440502c5f18ac3883e932d202dd7f0c9bcbbce4c37",
    "x86_64": "7fca862ee1b2d5fe23cd9c9c3d9b7ad3c241947ad1a6cc9464ef2e674867105d",
}
LICENSE = "e3a994d82e644b03a792a930f574002658412f62407f5fee083f2555c5f23118"
ANDROID = "{http://schemas.android.com/apk/res/android}"
ROOT = "assets/blockcolc-iris/"
NATIVE = {
    "libEGL_mesa.so", "libglapi.so", "libzink_dri.so", "libglxshim.so",
    "libSDL2.so", "libSDL3.so", "libopenal.so", "libspirv-cross-c-shared.so",
    "libc++_shared.so", "libcutils.so", "libpojavexec.so", "libpojavexec_awt.so",
    "libbytehook.so", "libexithook.so", "liblinkerhook.so", "libjnidispatch.so",
    "libzstd-jni-1.5.7-6-dhcompat.so",
}


def verify_bridge(path):
    root=Path(__file__).resolve().parents[1]
    sys.path.insert(0,str(root))
    from poplar_assets import write_resources
    resources=root/"src/main/resources"
    allowed={p.relative_to(resources).as_posix():p.read_bytes() for p in resources.rglob("*") if p.is_file()}
    generated=io.BytesIO()
    with zipfile.ZipFile(generated,"w") as jar:
        write_resources(jar)
    with zipfile.ZipFile(generated) as jar:
        allowed.update({name:jar.read(name) for name in jar.namelist()})
    with zipfile.ZipFile(path) as bridge:
        names=bridge.namelist()
        if len(names)!=len(set(names)) or not set(allowed).issubset(names):
            raise ValueError("Incomplete or duplicate bridge resources")
        for name in names:
            if name in allowed:
                if bridge.read(name)!=allowed[name]:
                    raise ValueError("Unexpected bridge resource content: "+name)
            elif not (name.startswith("com/blockcolc/iris/") and name.endswith(".class") and ".." not in name):
                raise ValueError("Unexpected bridge member: "+name)
        if "com/blockcolc/iris/BlockcolcView.class" not in names:
            raise ValueError("Missing Fabric bridge entry point")


def verify(path, sha):
    with path.open("rb") as f:
        if hashlib.file_digest(f, "sha256").hexdigest() != sha:
            raise ValueError(f"Incorrect input digest: {path.name}")


def write(out, path, data, stored=False):
    info = zipfile.ZipInfo(path)
    info.compress_type = zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED
    out.writestr(info, data)


def write_jre(out, archive):
    aliases = {}
    expanded = 0
    with tarfile.open(archive, "r|xz") as tar:
        for entry in tar:
            path = PurePosixPath(entry.name)
            if path.is_absolute() or ".." in path.parts:
                raise ValueError(entry.name)
            if entry.isdir() or not path.parts or path.parts[0] == "bin":
                continue  # The Android host starts the VM in-process.
            if entry.issym():
                if path.parts[0] != "legal":
                    raise ValueError(f"Unexpected JRE symlink: {path}")
                aliases[str(path)] = entry.linkname
            elif entry.isfile():
                data = tar.extractfile(entry).read()
                write(out, ROOT + "jre/" + str(path), data)
                expanded += len(data)
            else:
                raise ValueError(f"Unexpected JRE member: {path}")
    write(out, ROOT + "legal-aliases.json", json.dumps(aliases, sort_keys=True))
    return expanded


def package(args, work):
    verify(args.amethyst, AMETHYST)
    verify(args.jre, JRE[args.abi])
    verify(args.license, LICENSE)
    # The bridge is built locally. Refuse a client jar or a modpack passed by mistake.
    verify_bridge(args.bridge)
    ET.register_namespace("android", ANDROID[1:-1])
    manifest = ET.Element("manifest", {"package": args.package, "split": "blockcolc_iris",
        ANDROID + "versionCode": str(args.code), ANDROID + "isFeatureSplit": "true"})
    ET.SubElement(manifest, "uses-sdk", {ANDROID + "minSdkVersion": "26", ANDROID + "targetSdkVersion": "35"})
    app = ET.SubElement(manifest, "application", {ANDROID + "hasCode": "true"})
    ET.SubElement(app, "service", {ANDROID + "name": "com.blockcolc.iris.android.IrisRenderService",
                                  ANDROID + "process": ":iris_render", ANDROID + "exported": "false"})
    ET.ElementTree(manifest).write(work/"AndroidManifest.xml", encoding="utf-8", xml_declaration=True)
    subprocess.run([args.aapt2, "link", "-I", args.android_jar, "--manifest", "AndroidManifest.xml",
                    "-o", "unsigned.apk"], cwd=work, check=True)
    host = {"Windows":"windows-x86_64","Linux":"linux-x86_64","Darwin":"darwin-x86_64"}[platform.system()]
    clang = args.ndk / "toolchains/llvm/prebuilt" / host / "bin" / ("clang.exe" if host.startswith("windows") else "clang")
    target = "aarch64-linux-android26" if args.abi == "arm64-v8a" else "x86_64-linux-android26"
    probe = work / "libblockcolc_iris_probe.so"
    subprocess.run([clang, "--target="+target, "-std=c11", "-Wall", "-Wextra", "-Werror", "-Oz", "-fPIC", "-shared",
                    Path(__file__).with_name("gl_probe.c").resolve(), "-ldl", "-Wl,-z,max-page-size=16384", "-o", probe], check=True)
    classes = work/"classes"
    classes.mkdir()
    sources = sorted(Path(__file__).with_name("src").resolve().rglob("*.java"))
    subprocess.run(["javac", "--release", "8", "-encoding", "UTF-8", "-classpath", args.android_jar, "-d", classes,
                    *sources], check=True)
    with zipfile.ZipFile(work/"host.jar", "w") as jar:
        for source in classes.rglob("*.class"):
            jar.write(source, source.relative_to(classes).as_posix())
    subprocess.run(["java", "-cp", args.aapt2.parent/"lib/d8.jar", "com.android.tools.r8.D8",
                    "--min-api", "26", "--lib", args.android_jar, "--output", "host-dex.zip", "host.jar"],
                   cwd=work, check=True)
    with zipfile.ZipFile(work/"unsigned.apk", "a") as out, zipfile.ZipFile(args.amethyst) as vendor:
        with zipfile.ZipFile(work/"host-dex.zip") as dex:
            write(out, "classes.dex", dex.read("classes.dex"), stored=True)
        write(out, f"lib/{args.abi}/libblockcolc_iris_probe.so", probe.read_bytes(), stored=True)
        required = set(NATIVE)
        if args.abi == "arm64-v8a":
            required.update(["libvulkan_freedreno.so", "libVkLayer_khronos_timeline_semaphore.so"])
        for name in sorted(required):
            path = f"lib/{args.abi}/{name}"
            write(out, path, vendor.read(path), stored=True)
        lwjgl = "assets/components/lwjgl3/3.4.1/"
        natives = f"assets/components/lwjgl-3.4.1-natives/{args.abi}/"
        for name in sorted(vendor.namelist()):
            leaf = name.rsplit("/", 1)[-1]
            if name.startswith(lwjgl) and leaf.endswith(".jar"):
                write(out, ROOT+"lwjgl/"+leaf, vendor.read(name))
            elif name.startswith(natives) and leaf.endswith(".so"):
                write(out, f"lib/{args.abi}/"+leaf, vendor.read(name), stored=True)
            elif name.startswith("assets/licenses/") and leaf:
                write(out, ROOT+"licenses/"+leaf, vendor.read(name))
        expanded = write_jre(out, args.jre)
        write(out, ROOT+"mods/blockcolc-view.jar", args.bridge.read_bytes())
        write(out, ROOT+"game-lock.json", Path(__file__).with_name("game-lock.json").read_bytes())
        write(out, ROOT+"licenses/Amethyst-LICENSE", args.license.read_bytes())
        write(out, ROOT+"sources.txt", PUBLISHER+"Amethyst-Android/tree/1.1.7\n"
              +PUBLISHER+"angelauramc-openjdk-build/releases/tag/download_jre25\n")
        image_bytes = sum(i.file_size for i in out.infolist() if i.filename.startswith(ROOT))
        native_bytes = sum(i.file_size for i in out.infolist() if i.filename.startswith("lib/"))
        descriptor = {"schema": 1, "split": "blockcolc_iris", "package": args.package, "code": args.code,
                      "abi": args.abi, "minecraft": "26.2", "jre": 25, "jreBytes": expanded,
                      "imageBytes": image_bytes, "nativeBytes": native_bytes,
                      "manifestSha256": hashlib.sha256(out.read("AndroidManifest.xml")).hexdigest()}
        write(out, ROOT+"pack.json", json.dumps(descriptor, sort_keys=True))
    subprocess.run([args.zipalign, "-P", "16", "-f", "4", "unsigned.apk", "aligned.apk"], cwd=work, check=True)
    if (work/"aligned.apk").stat().st_size > 250_000_000:
        raise ValueError("Optional package exceeds the 250 MB download budget")
    shutil.copyfile(work/"aligned.apk", args.output)
    print(json.dumps({**descriptor, "alignedBytes": args.output.stat().st_size}, sort_keys=True))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("amethyst", "jre", "bridge", "license", "android-jar", "ndk", "aapt2", "zipalign", "output"):
        p.add_argument("--"+name, required=True, type=lambda s: Path(s).resolve())
    p.add_argument("--abi", choices=JRE, required=True)
    p.add_argument("--package", choices=("com.blockcolc.preview", "com.blockcolc.app"), required=True)
    p.add_argument("--code", type=int, required=True)
    args = p.parse_args()
    if not 0 < args.code <= 2100000000:
        p.error("Invalid base APK versionCode")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.output.parent) as tmp:
        package(args, Path(tmp))


if __name__ == "__main__":
    main()
