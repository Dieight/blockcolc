"""Run real immersive-UI weather and accessibility scenarios on an installed device pair.

Eight pairwise cases cross four skies with orientation, theme, motion, and quality. --matrix full
enumerates all 64 combinations. Each case opens the overview and five real pages from independent
SQLite workspaces. Use --list for the complete schedule and --cases to select exact case IDs.
"""

import argparse
from itertools import product
import json
from pathlib import Path
import subprocess
import sys


SKIES = [("noon", "clear", 720), ("snow", "snow", 720), ("storm", "storm", 970), ("night", "clear", 60)]
PAGES = {"quick", "overview", "tasks", "statistics", "study", "settings", "friends"}
FACTORS = [("portrait", "landscape"), ("light", "dark"), ("paper", "cinematic"), ("normal", "reduced")]


def schedule(matrix):
    rows = []
    bases = [(0, 0, 0, 0), (0, 0, 1, 1), (0, 1, 0, 1), (0, 1, 1, 0)]
    for i, (sky, weather, minutes) in enumerate(SKIES):
        combinations = product(range(2), repeat=4) if matrix == "full" else (
            bases[i], tuple(1 - b for b in bases[i]),
        )
        for bits in combinations:
            orientation, theme, quality, motion = (axis[b] for axis, b in zip(FACTORS, bits))
            number = 16 * i + sum(bit << j for j, bit in enumerate(bits))
            rows.append({"id": f"w{number:02}", "sky": sky, "weather": weather, "minutes": minutes,
                         "orientation": orientation, "theme": theme, "quality": quality, "motion": motion})
    return rows


def validate(path, case, suite):
    manifest = json.loads(path.read_text(encoding="utf-8"))
    observed = {f["scene"]: f["observed"] for f in manifest["facts"] if "observed" in f}
    conditions = observed.get("conditions", {})
    actual = (conditions.get("quality"), conditions.get("theme"), conditions.get("reduceMotion"),
              conditions.get("orientation"), conditions.get("weather"), conditions.get("minutes"))
    expected = (case["quality"], case["theme"], case["motion"] == "reduced", 2 if case["orientation"] == "landscape" else 1,
                case["weather"], case["minutes"])
    scenes = {row["scene"]: row for row in manifest["stills"]}
    required = PAGES if suite == "world-pages" else {"quick", "overview", "quick-return"}
    missing = sorted(required - set(scenes))
    if not manifest["complete"] or actual != expected or missing or any(not row["arrived"] for row in manifest["transitions"]):
        raise ValueError(f"complete={manifest['complete']}, conditions={actual}, missing={missing}")
    if suite == "world-pages":
        projected = {p["action"] for p in scenes["overview"]["targets"] if p["id"] == p["action"]}
        needed = {"nav/" + site for site in ("tasks", "statistics", "study", "settings", "friends")}
        if needed - projected:
            raise ValueError(f"Overview hid physical navigation targets {sorted(needed - projected)}")
        entered = {t["action"] for t in manifest["transitions"] if t["from"] == "overview" and t["arrived"] and t.get("physicalId") == t["action"]}
        if needed - entered:
            raise ValueError(f"Unverified touches {sorted(needed - entered)}")
    else:
        if any(key not in observed for key in ("quick-lighting", "overview-lighting", "quick-return-lighting")):
            raise ValueError("Missing three real renderer-uniform receipts")
    return {"conditions": conditions, "stills": {k: s["screen"]["file"] for k, s in scenes.items()},
            "transitions": len(manifest["transitions"]), "lighting": {k: v for k, v in observed.items() if k.endswith("-lighting")}}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--round", type=int, default=3)
    parser.add_argument("--matrix", choices=["pairwise", "full"], default="pairwise")
    parser.add_argument("--cases", nargs="+")
    parser.add_argument("--checks", choices=["both", "overview", "pages"], default="both")
    parser.add_argument("--video", action="store_true", help="Also retain continuous MP4s")
    parser.add_argument("--list", action="store_true")
    args = parser.parse_args()
    planned = schedule(args.matrix)
    if args.cases:
        selected = set(args.cases)
        if selected - {c["id"] for c in planned}:
            parser.error("Some selected IDs are outside this schedule; inspect --list")
        planned = [c for c in planned if c["id"] in selected]
    if args.list:
        print(json.dumps(planned, indent=2))
        return
    if args.serial is None or args.output is None:
        parser.error("--serial and --output are required for device capture")
    directory = args.output
    directory.mkdir(parents=True, exist_ok=True)
    suites = ["world-overview", "world-pages"] if args.checks == "both" else ["world-" + args.checks]
    summary = {"matrix": args.matrix, "planned": planned, "results": []}
    for case in planned:
        for suite in suites:
            group = f"r{args.round}-{case['orientation']}-{suite}-{case['quality']}-{case['id']}"
            case_dir = directory / case["id"]
            cmd = [sys.executable, str(Path(__file__).with_name("capture-immersive-pages.py")), "--adb", args.adb,
                   "--serial", args.serial, "--round", str(args.round), "--output", str(case_dir), "--profile", suite,
                   "--case-id", case["id"], "--orientation", case["orientation"], "--theme", case["theme"],
                   "--quality", case["quality"], "--motion", case["motion"], "--start-minutes", str(case["minutes"]),
                   "--start-weather", case["weather"]]
            if args.video:
                cmd.append("--video")
            exit_code = subprocess.run(cmd, check=False).returncode
            row = {"id": case["id"], "suite": suite, "group": group, "exitCode": exit_code, "verified": False}
            try:
                row.update(validate(case_dir / (group + "-world.json"), case, suite))
                row["verified"] = exit_code == 0
            except (ValueError, OSError, KeyError) as error:
                row["error"] = str(error)
            summary["results"].append(row)
            (directory / "weather-results.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    if any(not row["verified"] for row in summary["results"]):
        sys.exit("Device matrix has open cases; see weather-results.json")


if __name__ == "__main__":
    main()
