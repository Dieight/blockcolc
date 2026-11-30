"""Verify split inheritance and removal on a freshly provisioned test Android device.

The base must be absent to start. Uses only a named adb serial. Both APKs must
carry the same test certificate. No application data is cleared or uninstalled.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("adb", "base", "split", "report"):
        p.add_argument("--"+name, type=Path, required=True)
    p.add_argument("--serial", required=True)
    p.add_argument("--package", choices=["com.blockcolc.preview"], required=True)
    a = p.parse_args()
    def adb(*cmd):
        out = subprocess.check_output([a.adb, "-s", a.serial, *cmd], text=True, timeout=180).strip()
        if "Failure [" in out or out.startswith("Error:"):
            raise RuntimeError(out)
        return out
    def paths():
        return adb("shell", "pm", "path", a.package).splitlines()
    def identity():
        dump = adb("shell", "dumpsys", "package", a.package)
        fields = {}
        for key in ["userId", "appId", "firstInstallTime"]:
            hit = re.search(r"^\s*" + key + r"=(.+)$", dump, re.MULTILINE)
            if hit:
                fields[key] = hit.group(1).strip()
        assert "firstInstallTime" in fields and ("appId" in fields or "userId" in fields), fields
        return fields

    assert not adb("shell","pm","list","packages",a.package), "Test requires a fresh isolated device"
    assert "Success" in adb("install", str(a.base))
    initial, before = paths(), identity()
    assert len(initial) == 1 and initial[0].endswith("/base.apk"), initial
    remote = "/data/local/tmp/blockcolc-iris-split.apk"
    session = None
    try:
        adb("push", str(a.split), remote)
        session = re.search(r"\[(\d+)\]", adb("shell","pm","install-create","-r","-p",a.package)).group(1)
        assert "Success" in adb("shell","pm","install-write",session,"blockcolc_iris.apk",remote)
        assert "Success" in adb("shell","pm","install-commit",session)
        session = None
        present = paths()
        assert len(present) == 2 and any(s.endswith("/split_blockcolc_iris.apk") for s in present), present
        assert identity() == before
        assert "Success" in adb("shell","pm","uninstall",a.package,"blockcolc_iris")
        after = paths()
        assert len(after) == 1 and after[0].endswith("/base.apk") and identity() == before
        report = {"device":adb("shell","getprop","ro.product.model"),"api":adb("shell","getprop","ro.build.version.sdk"),
                  "abi":adb("shell","getprop","ro.product.cpu.abi"),"package":a.package,
                  "baseBytes":a.base.stat().st_size,"splitBytes":a.split.stat().st_size,
                  "installIdentity":before,"pathCounts":[len(initial),len(present),len(after)]}
        with a.split.open("rb") as f:
            report["splitSha256"] = hashlib.file_digest(f,"sha256").hexdigest()
        a.report.write_text(json.dumps(report,indent=2), encoding="utf-8")
        print(json.dumps(report), flush=True)
    finally:
        if session:
            adb("shell","pm","install-abandon",session)
        adb("shell","rm","-f",remote)


if __name__ == "__main__":
    main()
