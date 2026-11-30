"""Capture production UI on the isolated pages APK and verify the device receipts.

Build/install :app:assemblePagesDebugPair, then run this script with --serial.
For an initial review use --profile smoke --quality paper. A full round covers
both orientations. Use distinct output directories for successive UI revisions.
"""

import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import sys


PACKAGE = "com.blockcolc.preview.pages"
COMPONENT = f"{PACKAGE}.test/com.blockcolc.preview.ImmersivePageInstrumentation"
REMOTE = "files/page-instrumentation"


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--round", type=int, default=1)
    parser.add_argument("--profile", choices=["smoke", "matrix", "adapt"], default="matrix")
    parser.add_argument("--quality", choices=["paper", "cinematic", "both"], default="both")
    parser.add_argument("--orientation", choices=["portrait", "landscape", "both"], default="both")
    parser.add_argument("--collect-only", action="store_true", help="Retrieve the existing run with the same parameters.")
    args = parser.parse_args()
    if args.round < 1:
        parser.error("--round must be positive")
    base = [args.adb, "-s", args.serial]
    args.output.mkdir(parents=True, exist_ok=True)
    orientations = ["portrait", "landscape"] if args.orientation == "both" else [args.orientation]
    combined = []

    def read_file(name):
        if not re.fullmatch(r"[a-z0-9.-]+", name):
            raise ValueError(f"Unrecognized evidence filename {name!r}")
        return subprocess.check_output(base + ["exec-out", "run-as", PACKAGE, "cat", f"{REMOTE}/{name}"])

    for orientation in orientations:
        group = f"r{args.round}-{orientation}-{args.profile}-{args.quality}"
        run_ok = True
        if not args.collect_only:
            command = base + ["shell", "am", "instrument", "-w",
                              "-e", "suite", "visuals", "-e", "visualGroup", group,
                              "-e", "orientation", orientation, "-e", "visualProfile", args.profile,
                              "-e", "visualQuality", args.quality, COMPONENT]
            print(f"Capturing {group} on {args.serial}", flush=True)
            result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=False)
            (args.output / f"{group}-instrumentation.txt").write_bytes(result.stdout)
            run_ok = result.returncode == 0 and b"PASS visuals" in result.stdout and b"INSTRUMENTATION_CODE: -1" in result.stdout
        name = f"{group}-manifest.json"
        receipt = json.loads(read_file(name))
        if receipt["group"] != group or receipt["orientation"] != orientation:
            raise ValueError("Retrieved a receipt for another run.")
        unique = set()
        for sample in receipt["samples"]:
            image = sample["file"]
            if not image.startswith(group + "-") or image in unique:
                raise ValueError(f"Unexpected or duplicate image {image}")
            unique.add(image)
            data = read_file(image)
            if data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
                raise ValueError(f"Invalid device PNG {image}")
            width, height = struct.unpack(">II", data[16:24])
            if (width, height) != (sample["width"], sample["height"]) or (width > height) != (orientation == "landscape"):
                raise ValueError(f"Device screenshot disagrees with the window receipt for {image}")
            if sample["worldGpuReadyFrames"] < 1 or sample["worldFrames"] < 1:
                raise ValueError(f"Missing submitted world frame for {image}")
            (args.output / image).write_bytes(data)
            sample["sha256"] = hashlib.sha256(data).hexdigest()
        (args.output / name).write_text(json.dumps(receipt, ensure_ascii=False, indent=2), encoding="utf-8")
        qualities = ["paper", "cinematic"] if args.quality == "both" else [args.quality]
        controls = ([(theme, reduced, sky) for theme in ["light", "dark"] for reduced in [False, True]
                     for sky in ["noon", "snow", "night", "sunset", "storm"]] if args.profile == "matrix"
                    else [("light", False, "snow"), ("dark", True, "night")])
        expected = {(quality, theme, reduced, sky, page) for quality in qualities for theme, reduced, sky in controls
                    for page in ["timer", "statistics"]}
        expected.update((qualities[-1], "dark", True, "storm", page)
                        for page in ["settings", "tasks", "adjustment", "study"])
        actual = {(row["quality"], row["theme"], row["reduceMotion"], row["scene"], row["page"])
                  for row in receipt["samples"]}
        if args.profile == "adapt":
            cases = [("natural-valley", "performance", "system", "en", "system", 35),
                     ("classic-island", "balanced", "system", "zh-CN", "pixel", 0),
                     ("ocean-island", "balanced", "light", "en", "mixed", 55),
                     ("mosaic-coast", "performance", "dark", "zh-CN", "pixel", 70)]
            expected = {(*case, page) for case in cases for page in ["timer", "statistics"]}
            actual = {(row["settlement"], row["quality"], row["theme"], row["language"], row["font"],
                       row["clarity"], row["page"]) for row in receipt["samples"]}
        if not run_ok or not receipt.get("complete") or actual != expected or len(unique) != len(expected):
            raise RuntimeError(f"{group} incomplete. Retrieved {len(unique)} of {len(expected)} frames. Missing {sorted(expected - actual)}")
        combined.extend(receipt["samples"])
        print(f"Verified {len(unique)} PNGs from {group}", flush=True)
    (args.output / "captures.json").write_text(json.dumps(combined, ensure_ascii=False, indent=2), encoding="utf-8")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError, RuntimeError) as error:
        print(error, file=sys.stderr)
        sys.exit(1)
