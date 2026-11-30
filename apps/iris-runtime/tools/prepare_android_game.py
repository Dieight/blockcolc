"""Prepare a personal offline import from an existing licensed MC 26.2 installation.

Only the pinned client, libraries, three required Fabric mods and indexed assets
are selected. This tool never reads launcher accounts, tokens, saves or options.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import tempfile
import zipfile

LOCK = Path(__file__).resolve().parents[1] / "android/game-lock.json"


def copy_checked(out, name, source, size, algorithm, expected):
    if source.stat().st_size != size:
        raise ValueError(f"Unexpected size for {name}")
    digest = hashlib.new(algorithm)
    with source.open("rb") as src, out.open(name,"w") as dst:
        while data := src.read(256*1024):
            dst.write(data)
            digest.update(data)
    if digest.hexdigest() != expected:
        raise ValueError(f"Unexpected file version: {name}")


def prepare(root, instance, index, output):
    recipe = json.loads(LOCK.read_bytes())
    source_mods = {}
    expected_mods = {e["sha256"]:e for e in recipe["files"] if e["path"].startswith("mods/")}
    sizes = {e["size"] for e in expected_mods.values()}
    for path in (instance/"mods").glob("*.jar"):
        if path.stat().st_size in sizes:
            with path.open("rb") as f:
                digest = hashlib.file_digest(f, "sha256").hexdigest()
            if digest in expected_mods:
                source_mods[expected_mods[digest]["path"]] = path
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=output.parent, prefix=".game-", suffix=".part", delete=False) as staged:
        temp = Path(staged.name)
    try:
        with zipfile.ZipFile(temp, "w", compression=zipfile.ZIP_STORED) as archive:
            for entry in recipe["files"]:
                name = entry["path"]
                if name == "client.jar":
                    source = instance / (instance.name + ".jar")
                elif name == "assets/indexes/32.json":
                    source = index
                elif name.startswith("mods/"):
                    if name not in source_mods:
                        raise ValueError(f"Missing pinned {name} in the local Fabric instance")
                    source = source_mods[name]
                else:
                    source = root / name
                copy_checked(archive, name, source, entry["size"], "sha256", entry["sha256"])
            objects = {v["hash"]:v["size"] for v in json.loads(index.read_bytes())["objects"].values()}
            for digest, size in sorted(objects.items()):
                name = f"assets/objects/{digest[:2]}/{digest}"
                copy_checked(archive, name, root/name, size, "sha1", digest)
        os.replace(temp, output)
        print(f"{len(recipe['files'])} pinned files and {len(objects)} asset objects. Personal import: {output.stat().st_size} bytes.")
    finally:
        temp.unlink(missing_ok=True)


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--minecraft-root", type=Path, required=True)
    p.add_argument("--instance", type=Path, required=True)
    p.add_argument("--index", type=Path, help="Exact official asset index 32 for MC 26.2, if the launcher has since updated it")
    p.add_argument("--output", type=Path, required=True)
    args = p.parse_args()
    prepare(args.minecraft_root, args.instance, args.index or args.minecraft_root/"assets/indexes/32.json", args.output)
