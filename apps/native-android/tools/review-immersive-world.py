"""Inspect physical-screen, native-Surface and timed journey receipts from capture-immersive-pages.py.

Usage: python review-immersive-world.py ROUND_DIRECTORY --out REVIEW_DIRECTORY
Requires Pillow, NumPy and OpenCV. Evidence evaluation is offline and never starts an emulator.
Pass --scores reviewer.json to merge a human's scene-specific observations after inspection.
"""

import argparse
import hashlib
import json
from pathlib import Path
import re
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw


STATIONS = ("tasks", "statistics", "study", "friends", "settings")
BUSINESS_STATES = ("focus", "rest", "report")
FOCUS_SCENES = {"quick", "duration-preview", "armed", "focus"}
FOCUS_EDGES = {("quick", "duration-preview"), ("duration-preview", "quick"),
    ("duration-preview", "armed"), ("armed", "focus"),
}
ROUTE_SCENES = set(STATIONS) | {"quick", "overview"}
ROUTE_EDGES = {("quick", "overview"), ("overview", "quick")} | {
    ("overview", a) for a in STATIONS} | {(a, "overview") for a in STATIONS} | {(a, "quick") for a in STATIONS}
OLDER_SCENES = ROUTE_SCENES | {"overview-routes"}
OLDER_EDGES = {(a, b) for a, b in ROUTE_EDGES if a != "overview" or b not in STATIONS} | {
    ("overview-routes", a) for a in STATIONS} | {("overview", "overview-routes"), ("overview-routes", "overview")}
MAIN_SCENES, MAIN_EDGES = FOCUS_SCENES | ROUTE_SCENES, FOCUS_EDGES | ROUTE_EDGES
FLOW_EDGES = {("focus", "report"), ("report", "rest"), ("rest", "waiting"), ("waiting", "focus"), ("report", "quick")}


def read_frame(root, ref):
    name = ref["file"]
    if not re.fullmatch(r"[a-zA-Z0-9_.-]+\.png", name):
        raise ValueError(f"Invalid frame path {name!r}")
    path = root / name
    if "sha256" in ref and hashlib.sha256(path.read_bytes()).hexdigest() != ref["sha256"]:
        raise ValueError(f"Digest mismatch in {name}")
    with Image.open(path) as image:
        image.load()
        return image.convert("RGB")


def panel_residual(root, row, out, prefix):
    refs = [row[k] for k in ("before", "screen", "after")]
    if not refs[0]["atNs"] < refs[1]["atNs"] < refs[2]["atNs"]:
        raise ValueError("Raw and composed captures are not in chronological order")
    images = [read_frame(root, ref) for ref in refs]
    x, y, w, h = (refs[0][k] for k in ("x", "y", "width", "height"))
    if images[0].size != (w, h) or images[2].size != (w, h):
        raise ValueError("Raw pixel copy does not match the surface dimensions")
    if any(refs[2][k] != refs[0][k] for k in ("x", "y", "width", "height")):
        raise ValueError("Surface moved during comparison")
    screen = images[1]
    left, top = max(x, 0), max(y, 0)
    right, bottom = min(screen.width, x + w), min(screen.height, y + h)
    if right <= left or bottom <= top:
        raise ValueError("World and screen have no physical intersection")
    bounds = (left - x, top - y, right - x, bottom - y)
    before = np.asarray(images[0].crop(bounds), dtype=np.int16)
    after = np.asarray(images[2].crop(bounds), dtype=np.int16)
    composed = np.asarray(screen.crop((left, top, right, bottom)), dtype=np.int16)
    # A channel lying between the two GPU reads is compatible with ambient movement.
    error = np.maximum(np.minimum(before, after) - composed, composed - np.maximum(before, after)).max(axis=2)
    mask = (error > 30).astype(np.uint8)
    supported = cv2.morphologyEx(mask, cv2.MORPH_OPEN, np.ones((5, 5), np.uint8))
    count, _, stats, _ = cv2.connectedComponentsWithStats(supported, connectivity=8)
    regions = []
    for component in sorted(stats[1:count], key=lambda s: int(s[cv2.CC_STAT_AREA]), reverse=True)[:4]:
        bx, by, bw, bh, area = [int(n) for n in component]
        if area >= max(16, mask.size // 1000):
            regions.append({"screenBounds": [left + bx, top + by, bw, bh], "percent": round(100 * area / mask.size, 3)})
    diagnostic = np.array(screen.crop((left, top, right, bottom)))
    diagnostic[mask > 0] = (255, 58, 97)
    heat_name = prefix + "-residual.png"
    Image.fromarray(diagnostic).save(out / heat_name)
    return {"sourceFile": refs[1]["file"], "coordinateIntersection": [left, top, right, bottom],
            "totalDifferentPercent": round(100 * mask.mean(), 3), "largePersistentRegions": regions,
            "residualImage": heat_name, "bracketMs": round((refs[2]["atNs"] - refs[0]["atNs"]) / 1e6)}


def contact_sheet(root, transition, out, prefix):
    frames = transition["frames"]
    if not frames:
        return {"frames": 0, "arrival": transition["arrived"], "needsReview": "No sequence was retained"}
    stamps = [f["atNs"] for f in frames]
    if any(a >= b for a, b in zip(stamps, stamps[1:])):
        raise ValueError(f"Out-of-order sequence {prefix}")
    selected = np.linspace(0, len(frames) - 1, min(12, len(frames)), dtype=int).tolist()
    originals = [read_frame(root, f) for f in frames]
    w, h = originals[0].size
    if any(p.size != (w, h) for p in originals):
        raise ValueError(f"Window geometry changed in {prefix}")
    flags = []
    if len(frames) < 5 or not stamps[0] <= transition["inputNs"] < stamps[-1]:
        flags.append("Input not bracketed by enough chronological frames")
    tiny = [np.array(p.resize((64, 64), Image.Resampling.BOX), dtype=np.int16) for p in originals]
    deltas = [float(np.abs(b - a).mean()) for a, b in zip(tiny, tiny[1:])]
    if max(deltas, default=0) < 1:
        flags.append("Little visible motion; inspect original sequence and accessibility motion preference")
    max_gap = max((b - a) / 1e6 for a, b in zip(stamps, stamps[1:])) if len(stamps) > 1 else 0
    display_w, display_h = (max(1, round(w * 224 / max(w, h))), max(1, round(h * 224 / max(w, h))))
    cols = min(len(selected), 6)
    sheet = Image.new("RGB", (cols * (display_w + 8), ((len(selected) + cols - 1) // cols) * (display_h + 28)), "#263138")
    draw = ImageDraw.Draw(sheet)
    for cell, index in enumerate(selected):
        x = cell % cols * (display_w + 8)
        y = cell // cols * (display_h + 28)
        sheet.paste(originals[index].resize((display_w, display_h), Image.Resampling.LANCZOS), (x, y))
        draw.text((x + 2, y + display_h + 2), f"#{index} {(stamps[index] - transition['inputNs']) / 1e6:+.0f} ms", fill="white")
    name = prefix + "-journey.png"
    sheet.save(out / name)
    return {"frames": len(frames), "sheet": name, "arrival": transition["arrived"], "diagnostics": flags,
            "cameraTrace": [{"atNs": f["atNs"], "worldShot": f.get("worldShot")} for f in frames],
            "maxGapMs": round(max_gap), "visibleMeanRgbDeltas": [round(d, 2) for d in deltas]}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("captures", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--scores", type=Path, help='JSON with reviewer and rows keyed by generated receipt ID')
    parser.add_argument("--require-tour", action="store_true", help="Fail if a home station or directed station pair is missing.")
    parser.add_argument("--require-flows", action="store_true", help="Also require saved focus, rest, report and their timed or committed transitions.")
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    results = {}
    states, edges = set(), set()
    incomplete = []
    by_group = {}
    source_facts = {}
    modern_keys = set()
    modern_navigation = False
    manifests = sorted(args.captures.glob("*-world.json"))
    if not manifests:
        raise ValueError("No physical world-evidence manifests found")
    for path in manifests:
        run = json.loads(path.read_text(encoding="utf-8"))
        group = run["group"]
        if path.name != f"{group}-world.json" or run["schema"] != 2:
            raise ValueError(f"Unrecognized receipt {path.name}")
        if run.get("design") != "user-buildings-floating-ink":
            raise ValueError(f"{path.name} predates the actual-building, floating-information design")
        source_facts[group] = run.get("facts", [])
        if not run["complete"]:
            incomplete.append(group)
        group_states = {row["scene"] for row in run["stills"]}
        group_edges = {(row["from"], row["to"]) for row in run["transitions"] if row["arrived"]}
        modern = run.get("visualLanguage") == "modern-white-glow"
        modern_navigation = modern_navigation or modern
        required_states, required_edges = (ROUTE_SCENES, ROUTE_EDGES) if modern else (OLDER_SCENES, OLDER_EDGES)
        if "-world-tour-" not in group:
            required_states, required_edges = required_states | FOCUS_SCENES, required_edges | FOCUS_EDGES
        by_group[group] = {
            "complete": run["complete"],
            "missingStations": sorted(required_states - group_states),
            "missingDirectedStations": sorted(required_edges - group_edges),
        }
        video_index = args.captures / (group + "-video.json")
        clips = json.loads(video_index.read_text(encoding="utf-8")) if video_index.exists() else []
        for index, row in enumerate(run["stills"]):
            key = f"{group}-s{index:03}"
            if modern:
                modern_keys.add(key)
            states.add(row["scene"])
            results[key] = {"scene": row["scene"], "targets": row["targets"],
                            "worldShot": row.get("worldShot"), "owners": row.get("owners"),
                            **panel_residual(args.captures, row, args.out, key)}
        for index, row in enumerate(run["transitions"]):
            key = f"{group}-t{index:03}"
            if row["arrived"]:
                edges.add((row["from"], row["to"]))
            results[key] = {"from": row["from"], "to": row["to"], "action": row["action"],
                            **contact_sheet(args.captures, row, args.out, key)}
            start = row["inputNs"] / 1e9
            end = row["frames"][-1]["atNs"] / 1e9 if row["frames"] else start
            results[key]["continuousClips"] = [
                {"file": clip["file"], "approxStartSeconds": round(max(0, start - clip["deviceStartedSeconds"]), 2),
                 "approxEndSeconds": round(min(end, clip["deviceEndedSeconds"]) - clip["deviceStartedSeconds"], 2)}
                for clip in clips if clip["deviceStartedSeconds"] <= end and clip["deviceEndedSeconds"] >= start
            ]
    missing_scenes = sorted((MAIN_SCENES if modern_navigation else OLDER_SCENES | FOCUS_SCENES) - states)
    missing_flow = sorted(set(BUSINESS_STATES) - states)
    missing_edges = sorted((MAIN_EDGES if modern_navigation else OLDER_EDGES | FOCUS_EDGES) - edges)
    missing_flow_edges = sorted(FLOW_EDGES - edges)
    reviewer = None
    if args.scores:
        scored = json.loads(args.scores.read_text(encoding="utf-8"))
        reviewer = scored["reviewer"]
        if not isinstance(reviewer, str) or not reviewer.strip():
            raise ValueError("Human score receipt requires a named reviewer")
        for key, score in scored["rows"].items():
            if key not in results or any(type(score.get(k)) is not int or not 0 <= score[k] <= 3 for k in ("pixelArt", "worldIntegration", "readability")):
                raise ValueError(f"Invalid scene or human rating {key}")
            if not isinstance(score.get("observation"), str) or not score["observation"].strip():
                raise ValueError(f"Missing concrete visual observation {key}")
            if "from" in results[key] and any(not isinstance(score.get(k), str) or not score[k].strip()
                                              for k in ("departure", "inTransit", "arrival")):
                raise ValueError(f"Transition review {key} needs observations from its start, middle, and arrival")
            if key in modern_keys:
                required = ["whiteGlow", "modernLayout", "contrast"]
                if results[key]["scene"] == "overview":
                    required.append("unbackedNavigation")
                if any(not isinstance(score.get(k), str) or not score[k].strip() for k in required):
                    raise ValueError(f"Modern scene {key} needs direct visual observations for {required}")
            results[key]["humanReview"] = score
    report = {"stillsAndTransitions": results, "sqliteAndObservations": source_facts, "incompleteRuns": incomplete,
              "stationCoverageByGroup": by_group, "missingStations": missing_scenes, "missingDirectedStations": missing_edges,
              "missingBusinessStates": missing_flow, "missingBusinessTransitions": missing_flow_edges, "reviewer": reviewer,
              "awaitingHumanReview": [key for key in results if "humanReview" not in results[key]]}
    (args.out / "review.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"{len(results)} observations, {len(missing_edges)} open station paths, {len(report['awaitingHumanReview'])} awaiting visual review")
    partial_tours = [g for g, coverage in by_group.items() if "-world-tour-" in g and
                     (coverage["missingStations"] or coverage["missingDirectedStations"])]
    if args.require_tour and (missing_scenes or missing_edges or incomplete or partial_tours):
        raise ValueError("Station tour has missing captures. See review.json.")
    if args.require_flows and (missing_flow or missing_flow_edges):
        raise ValueError("Focus, rest, and report evidence is incomplete. See review.json.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError) as error:
        sys.exit(str(error))
