"""Build the debug instrumentation or observe a real Iris TextureView on an isolated preview AVD.

Install a preview base APK and its feature split signed with the same local test
key before running the probe. Pass the bridge directory from smoke_desktop.py.
"""
import argparse
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile
import uuid

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT.parent / "native-android"
PROBE = "com.blockcolc.iris.test/.RenderProbe"


def build(args, temp):
    sdk = args.android_jar
    tools = args.build_tools
    suffix = ".exe" if os.name == "nt" else ""
    sources = [*sorted((ROOT / "android-test").glob("*.java")),
               ANDROID / "app/src/main/java/com/blockcolc/preview/iris/IrisDownloads.java",
               ANDROID / "app/src/main/java/com/blockcolc/preview/iris/IrisGameImport.java",
               ANDROID / "world-core/src/main/java/com/blockcolc/world/iris/IrisShaderLibrary.java"]
    classes = temp / "classes"
    classes.mkdir()
    subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-classpath", sdk,
                    "-d", classes, *sources], check=True)
    with zipfile.ZipFile(temp / "probe.jar", "w") as jar:
        for entry in sorted(classes.rglob("*.class")):
            jar.write(entry, entry.relative_to(classes).as_posix())
    subprocess.run(["java", "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8",
                    "--min-api", "26", "--lib", sdk, "--output", "dex.zip", "probe.jar"], cwd=temp, check=True)
    subprocess.run([tools / ("aapt2"+suffix), "link", "-I", sdk, "--manifest",
                    ROOT / "android-test/AndroidManifest.xml", "-o", "probe.apk"], cwd=temp, check=True)
    with zipfile.ZipFile(temp / "probe.apk", "a") as apk, zipfile.ZipFile(temp / "dex.zip") as dex:
        apk.writestr("classes.dex", dex.read("classes.dex"))
    subprocess.run([tools / ("zipalign"+suffix), "-f", "4", "probe.apk", "aligned.apk"], cwd=temp, check=True)
    subprocess.run(["java", "-jar", tools / "lib/apksigner.jar", "sign", "--ks", args.debug_keystore,
                    "--ks-key-alias", "androiddebugkey", "--ks-pass", "pass:android", "--key-pass", "pass:android",
                    "--out", args.output, "aligned.apk"], cwd=temp, check=True)


def run(args, temp):
    def adb(*command, timeout=240):
        return subprocess.check_output([args.adb, "-s", args.serial, *command], text=True,
                                       encoding="utf-8", errors="replace", timeout=timeout).strip()
    emulator=bool(re.fullmatch(r"emulator-\d+",args.serial))
    if emulator:
        if args.physical or adb("emu","avd","name").splitlines()[0]!=args.avd:
            raise ValueError("Specify the dedicated preview AVD by name")
    elif not args.physical or "arm64-v8a" not in adb("shell","getprop","ro.product.cpu.abilist").split(","):
        raise ValueError("Select the authorized arm64 device with --physical and --serial")
    if "split_blockcolc_iris.apk" not in adb("shell","pm","path","com.blockcolc.preview"):
        raise ValueError("Install the matching preview base and Iris split first")
    digest = (args.scene / "current").read_text("ascii").strip()
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ValueError("Invalid bridge pointer")
    scene = temp / "scene.zip"
    import json
    manifest = args.scene / "objects" / (digest+".json")
    records = json.loads(manifest.read_bytes())["sections"]
    hashes = {record["hash"] for record in records}
    if len(records)>131072 or any(not re.fullmatch(r"[0-9a-f]{64}", value) for value in hashes):
        raise ValueError("Invalid section manifest")
    with zipfile.ZipFile(scene, "w") as z:
        for entry in [args.scene / "current", manifest, *(args.scene / "objects" / (h+".blocks") for h in sorted(hashes))]:
            z.write(entry,entry.relative_to(args.scene).as_posix())
    fixture_id=uuid.uuid4().hex
    targets = []
    try:
        adb("install","--no-incremental","-r",args.probe)
        for name, path in [("game", args.game), ("shader", args.shader), ("scene", scene)]:
            target=f"/data/local/tmp/blockcolc-probe-{fixture_id}-{name}.zip"
            targets.append(target)
            adb("push",path,target)
        adb("shell","wm","dismiss-keyguard")
        extra=["-e","expectUnsupported","true"] if args.expect_unsupported else []
        if args.early_graphics: extra+=["-e","earlyGraphics","true"]
        if args.fresh_runtime: extra+=["-e","freshRuntime","true"]
        if args.physical: extra+=["-e","physical","true"]
        output=adb("shell","am","instrument","-w","-r","-e","fixtureId",fixture_id,*extra,PROBE,timeout=360)
        args.report.write_text(output,encoding="utf-8")
        expected="GL capability rejected after " if args.expect_unsupported else "Presented live frame after "
        if "INSTRUMENTATION_CODE: -1" not in output or expected not in output:
            raise RuntimeError("Unexpected render outcome. See the local probe report.")
    finally:
        for target in targets:
            adb("shell","rm","-f",target)


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    modes=p.add_subparsers(dest="mode",required=True)
    b=modes.add_parser("build")
    r=modes.add_parser("run")
    for parser,names in [(b,("android-jar","build-tools","debug-keystore","output")),
                         (r,("adb","probe","game","shader","scene","report"))]:
        for name in names:
            parser.add_argument("--"+name,required=True,type=lambda x:Path(x).resolve())
    r.add_argument("--serial",required=True)
    target=r.add_mutually_exclusive_group(required=True)
    target.add_argument("--avd",help="Exact name of the isolated emulator")
    target.add_argument("--physical",action="store_true",help="Use the specified physical arm64 QA device and its isolated preview package")
    r.add_argument("--expect-unsupported",action="store_true",help="Verify explicit GPU rejection on a known unsupported device")
    r.add_argument("--early-graphics",action="store_true",help="Enable the same early GL check as the optional settings switch")
    r.add_argument("--fresh-runtime",action="store_true",help="Reset only the derived runtime image in a probe-owned AVD fixture before measuring")
    args=p.parse_args()
    with tempfile.TemporaryDirectory() as folder:
        (build if args.mode=="build" else run)(args,Path(folder))
