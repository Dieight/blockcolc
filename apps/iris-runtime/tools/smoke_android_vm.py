"""Exercise the split's actual embedded HotSpot through its JLI, without a GL device.

Requires an explicitly named Android QA emulator. The probe runs in shell-owned
temporary storage. It creates, strictly maps, times, corrupts and removes a local
CDS archive. Times cover fresh ART/JLI/JDK process + java -version; no MC/world.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import shutil
import statistics
import subprocess
import sys
import tempfile
import uuid
import zipfile


def guest_script():
    """Emit a standalone /system/bin/sh probe for the emulator serial console."""
    return """#!/system/bin/sh
set -eu
image=${1:?absolute directory containing jre and native}
jar=${2:?absolute path to read-only probe.jar or signed split.apk}
scratch=${3:?writable temporary directory}
pairs=${4:-4}
case "$pairs" in ''|*[!0-9]*|0) exit 2;; esac
work=$(mktemp -d "$scratch/blockcolc-cds.XXXXXXXX") || exit 1
trap 'rm -rf "$work"' EXIT
cd "$work"
probe() {
  CLASSPATH="$jar" LD_LIBRARY_PATH="$image/native" /system/bin/app_process64 /system/bin \\
    com.blockcolc.iris.android.JvmClassCache "$1" "$image" "$work/classes.jsa" 0
}
probe dump > dump.log 2>&1 || { tail -c 2500 dump.log; exit 1; }
stat -c 'archiveBytes=%s' classes.jsa
probe trace > trace.log 2>&1 || { tail -c 2500 trace.log; exit 1; }
grep -F 'java.lang.Object source: shared objects file' trace.log
grep -c 'source: shared objects file' trace.log
i=1
while [ "$i" -le "$pairs" ]; do
  if [ "$((i % 2))" -eq 1 ]; then modes='plain shared'; else modes='shared plain'; fi
  for mode in $modes; do
    read -r start rest < /proc/uptime
    probe "$mode" > sample.log 2>&1 || { tail -c 2500 sample.log; exit 1; }
    read -r end rest < /proc/uptime
    grep -qi 'openjdk version' sample.log
    echo "pair=$i mode=$mode startUptime=$start endUptime=$end"
  done
  i=$((i + 1))
done
printf invalid-cds > classes.jsa
if probe verify > strict.log 2>&1; then echo 'Corrupt archive accepted'; exit 1; fi
probe auto > auto.log 2>&1 || { tail -c 2500 auto.log; exit 1; }
grep -i 'openjdk version' auto.log
echo 'corruptionRejected=true automaticFallback=true'
"""


def run(args):
    def adb(*cmd, timeout=180):
        proc = subprocess.run([str(args.adb), "-s", args.serial, *cmd], stdout=subprocess.PIPE,
                              stderr=subprocess.STDOUT, text=True, encoding="utf-8",
                              errors="replace", timeout=timeout)
        if proc.returncode:
            raise RuntimeError(proc.stdout[-4000:])
        return proc.stdout.strip()

    if not re.fullmatch(r"emulator-\d+", args.serial) or adb("emu", "avd", "name").splitlines()[0] != args.avd:
        raise ValueError("VM smoke requires the explicitly named QA emulator")
    abi = adb("shell", "getprop", "ro.product.cpu.abi")
    root = "/data/local/tmp/blockcolc-vm-" + uuid.uuid4().hex
    class_name = "com.blockcolc.iris.android.JvmClassCache"
    archive = root + "/classes.jsa"
    with args.split.open("rb") as src:
        digest = hashlib.file_digest(src, "sha256").hexdigest()
    report = {"avd": args.avd, "abi": abi, "splitSha256": digest, "samples": [],
              "metric": "guest uptime around fresh app_process + split JLI + java -version",
              "timerResolutionMs": 10, "worldMeasured": False, "complete": False}

    def save():
        args.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    def probe(mode, timed=False):
        env = ["CLASSPATH=" + root + "/probe.jar", "LD_LIBRARY_PATH=" + root + "/native"]
        cmd = " ".join(env) + " " + shlex.join(["/system/bin/app_process64", "/system/bin",
            class_name, mode, root, archive, "0"])
        if not timed:
            return adb("shell", "cd " + root + " && " + cmd)
        out = adb("shell", "cd " + root + " && cat /proc/uptime && " + cmd + " && cat /proc/uptime")
        if "openjdk version" not in out.lower():
            raise RuntimeError("JDK version missing: " + out[-2000:])
        up = re.findall(r"(?m)^(\d+\.\d+)\s+\d+\.\d+\s*$", out)
        if len(up) != 2:
            raise RuntimeError("Missing guest timing boundaries: " + out[-2000:])
        return round((float(up[1]) - float(up[0])) * 1000)

    try:
        with tempfile.TemporaryDirectory(prefix="blockcolc-vm-") as td:
            image = Path(td)
            with zipfile.ZipFile(args.split) as z:
                meta = json.loads(z.read("assets/blockcolc-iris/pack.json"))
                if meta["abi"] != abi:
                    raise ValueError("Split ABI does not match guest")
                with zipfile.ZipFile(image / "probe.jar", "w") as jar:
                    dex = z.read("classes.dex")
                    if class_name.replace(".", "/").encode() not in dex:
                        raise ValueError("Rebuild the feature split with the JvmClassCache entry point")
                    jar.writestr("classes.dex", dex)
                for entry in z.infolist():
                    name = entry.filename
                    if name.startswith("assets/blockcolc-iris/jre/"):
                        relative = name.removeprefix("assets/blockcolc-iris/")
                    elif name.startswith("lib/" + abi + "/"):
                        relative = "native/" + name.removeprefix("lib/" + abi + "/")
                    else:
                        continue
                    path = image / relative
                    if not path.resolve().is_relative_to(image) or entry.is_dir():
                        raise ValueError("Unexpected split path: " + name)
                    path.parent.mkdir(parents=True, exist_ok=True)
                    with path.open("wb") as dst, z.open(entry) as src:
                        shutil.copyfileobj(src, dst)
            adb("shell", "mkdir", root)
            adb("push", str(image) + "/.", root + "/", timeout=300)
        adb("shell", "chmod", "444", root + "/probe.jar")
        probe("dump")
        report["archiveBytes"] = int(adb("shell", "stat", "-c", "%s", archive))
        trace = probe("trace")
        report["sharedClassLoads"] = len(re.findall(r"source: shared objects file", trace))
        if not re.search(r"java\.lang\.Object source: shared objects file", trace):
            raise RuntimeError("Strict CDS run did not map java.lang.Object: " + trace[-2000:])
        for pair in range(args.pairs):
            order = ["plain", "shared"] if pair % 2 == 0 else ["shared", "plain"]
            for mode in order:
                report["samples"].append({"pair": pair + 1, "mode": mode, "ms": probe(mode, True)})
                save()
        report["medianMs"] = {mode: statistics.median(s["ms"] for s in report["samples"] if s["mode"] == mode)
                              for mode in ("plain", "shared")}
        adb("shell", "printf invalid-cds > " + archive)
        # -Xshare:on must actually reject the corruption, and production auto must launch.
        try:
            probe("verify")
        except RuntimeError:
            report["corruptionRejectedByStrictVM"] = True
        else:
            raise RuntimeError("Corrupted archive was accepted in strict mode")
        out = probe("auto")
        if "openjdk version" not in out.lower():
            raise RuntimeError("No running JDK after archive corruption: " + out[-2000:])
        report.update(automaticFallback=True, complete=True)
    except Exception as exc:
        report["error"] = str(exc)
        raise
    finally:
        try:
            adb("shell", "rm", "-rf", root)
        finally:
            save()
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    if sys.argv[1:] == ["--guest-script"]:
        sys.stdout.buffer.write(guest_script().encode("utf-8"))
        sys.exit(0)
    p = argparse.ArgumentParser(description=__doc__)
    p.epilog = ("For a serial console without adb: use --guest-script alone to emit the guest shell script. "
                "Run it with IMAGE PROBE_JAR SCRATCH [PAIRS] on the guest. Use a read-only JAR and absolute paths.")
    p.add_argument("--adb", required=True, type=Path)
    p.add_argument("--serial", required=True)
    p.add_argument("--avd", required=True)
    p.add_argument("--split", required=True, type=Path)
    p.add_argument("--report", required=True, type=Path)
    p.add_argument("--pairs", type=int, default=4)
    a = p.parse_args()
    if a.pairs < 1:
        p.error("--pairs must be positive")
    run(a)
