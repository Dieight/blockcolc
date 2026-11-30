"""Verify an aligned split's Android identity, architecture, contents and optional release signer."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import zipfile

ABIS = ("arm64-v8a", "x86_64")


def check(apk, tools, package, code, abi, signer=None):
    suffix = ".exe" if sys.platform == "win32" else ""
    size = apk.stat().st_size
    if not 0 < size <= 250_000_000:
        raise ValueError("Split exceeds the download budget")
    subprocess.run([tools / ("zipalign" + suffix), "-c", "-P", "16", "4", apk], check=True)
    badging = subprocess.check_output([tools / ("aapt2" + suffix), "dump", "badging", apk], text=True)
    identity = dict(re.findall(r"(\w+)='([^']*)'", badging.splitlines()[0]))
    if (identity.get("name"), identity.get("versionCode"), identity.get("split")) != (package, str(code), "blockcolc_iris"):
        raise ValueError("Incorrect Android package, version or split name")
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        root = "assets/blockcolc-iris/"
        if len(set(names)) != len(names) or not {"AndroidManifest.xml", "classes.dex", root + "pack.json"} <= set(names):
            raise ValueError("Invalid split layout")
        if {name.split("/")[1] for name in names if name.startswith("lib/")} != {abi}:
            raise ValueError("Incorrect native ABI")
        info = json.loads(archive.read(root + "pack.json"))
        if (info["package"], info["code"], info["abi"], info["split"]) != (package, code, abi, "blockcolc_iris"):
            raise ValueError("Pack descriptor differs from Android metadata")
        if hashlib.sha256(archive.read("AndroidManifest.xml")).hexdigest() != info["manifestSha256"]:
            raise ValueError("Manifest digest mismatch")
        if any(n.startswith("assets/") and not n.startswith(root) for n in names):
            raise ValueError("Unexpected asset root")
        if any(n.startswith(root) and not (n[len(root):].startswith(("jre/", "lwjgl/", "licenses/"))
               or n[len(root):] in {"mods/blockcolc-view.jar", "sources.txt", "legal-aliases.json", "game-lock.json", "pack.json"})
               for n in names):
            raise ValueError("Unexpected bundled game or resource file")
    if signer:
        result = subprocess.check_output(["java", "-jar", tools / "lib/apksigner.jar", "verify", "--verbose",
                                          "--print-certs", apk], text=True)
        found = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$", result, re.M)
        if [value.lower() for value in found] != [signer.lower()]:
            raise ValueError("The split signer differs from the base APK signer")
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    return dict(abi=abi, apk=apk.name, sha256=digest, bytes=size)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tools", type=Path, required=True)
    parser.add_argument("--package", required=True, choices=("com.blockcolc.app", "com.blockcolc.preview"))
    parser.add_argument("--code", type=int, required=True)
    parser.add_argument("--abi", choices=ABIS, required=True)
    parser.add_argument("--signer", help="Required SHA-256 signer digest for a signed candidate")
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    print(json.dumps(check(args.apk, args.tools, args.package, args.code, args.abi, args.signer)))
