"""Capture production UI on the isolated pages APK and verify the device receipts.

Build/install :app:assemblePagesDebugPair, then run this script with --serial.
For a first world tour use --profile world-smoke --orientation portrait.
World-tour captures every directed station pair plus secondary spaces.
Use distinct output directories for successive UI revisions. --collect-group
retrieves an existing world-evidence group from a separate business flow.
"""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import threading
import time
import uuid


PACKAGE = "com.blockcolc.preview.pages"
COMPONENT = f"{PACKAGE}.test/com.blockcolc.preview.ImmersivePageInstrumentation"
REMOTE = "files/page-instrumentation"
DIRECTOR_PROFILES = ("world-director-focus", "world-director-overview", "world-director-appearance")


class DisplayRecording:
    """Retain Android's continuous encoded screen frames with device-uptime brackets."""

    def __init__(self, adb, group, output):
        self.adb, self.group, self.output = adb, group, output
        self.stop = threading.Event()
        self.clips = []
        self.error = None
        self.worker = threading.Thread(target=self.capture)

    def capture(self):
        stem = "/data/local/tmp/blockcolc-visual-" + uuid.uuid4().hex
        try:
            while not self.stop.is_set():
                number = len(self.clips) + 1
                remote = f"{stem}-{number}.mp4"
                pid_file = stem + ".pid"
                # Both uptime lines use CLOCK_BOOTTIME, also used by elapsedRealtimeNanos on Android.
                script = (f"cat /proc/uptime; screenrecord --bit-rate 3000000 --time-limit 165 {remote} & "
                          f"p=$!; echo $p > {pid_file}; wait $p; cat /proc/uptime")
                proc = subprocess.Popen(self.adb + ["shell", "-T", script], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
                try:
                    while proc.poll() is None:
                        if self.stop.wait(.4):
                            pid = subprocess.run(self.adb + ["shell", "cat", pid_file], capture_output=True, text=True)
                            value = pid.stdout.strip()
                            if value.isdecimal():
                                owner = subprocess.run(self.adb + ["exec-out", "cat", f"/proc/{value}/cmdline"], capture_output=True)
                                if b"screenrecord" in owner.stdout and remote.encode() in owner.stdout.split(b"\0"):
                                    subprocess.run(self.adb + ["shell", "kill", "-2", value], capture_output=True)
                                    break
                            time.sleep(.25)
                    stdout, stderr = proc.communicate(timeout=20)
                    times = [float(line.split()[0]) for line in stdout.decode().splitlines()
                             if re.fullmatch(r"[0-9.]+\s+[0-9.]+", line.strip())]
                    if len(times) != 2:
                        raise ValueError("Screen recorder returned no complete device-time bracket")
                    local = self.output / f"{self.group}-display-{number:02}.mp4"
                    subprocess.run(self.adb + ["pull", remote, str(local)], check=True, capture_output=True)
                    if local.stat().st_size < 64:
                        raise ValueError("Screen recorder produced an empty clip: " + stderr.decode(errors="replace"))
                    self.clips.append({"file": local.name, "deviceStartedSeconds": times[0], "deviceEndedSeconds": times[1]})
                finally:
                    if proc.poll() is None:
                        proc.terminate()
                    subprocess.run(self.adb + ["shell", "rm", "-f", remote, pid_file], capture_output=True)
                (self.output / f"{self.group}-video.json").write_text(json.dumps(self.clips, indent=2), encoding="utf-8")
        except (OSError, ValueError, subprocess.SubprocessError) as error:
            self.error = str(error)

    def __enter__(self):
        self.worker.start()
        return self

    def __exit__(self, exc_type, exc, trace):
        self.stop.set()
        self.worker.join()
        if self.error:
            print("Continuous recording unavailable: " + self.error, file=sys.stderr)


def get_world_bundle(group, read_file, output):
    name = f"{group}-world.json"
    manifest = json.loads(read_file(name))
    if manifest.get("schema") != 2 or manifest.get("group") != group:
        raise ValueError(f"Wrong world evidence manifest for {group}")
    parts = [s[k] for s in manifest["stills"] for k in ("before", "screen", "after")]
    parts.extend(f for t in manifest["transitions"] for f in t["frames"])
    seen = set()
    for part in parts:
        filename = part["file"]
        if filename in seen or not filename.startswith(group + "-"):
            raise ValueError(f"Invalid group image {filename}")
        seen.add(filename)
        data = read_file(filename)
        if data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
            raise ValueError(f"Corrupt PNG {filename}")
        width, height = struct.unpack(">II", data[16:24])
        if "width" in part and (width, height) != (part["width"], part["height"]):
            raise ValueError(f"Unexpected dimensions {filename}")
        (output / filename).write_bytes(data)
        part["sha256"] = hashlib.sha256(data).hexdigest()
    if any("-" + profile + "-" in group for profile in DIRECTOR_PROFILES):
        for still in manifest["stills"]:
            if still["scene"] in {"quick", "armed", "focus", "overview", "parallax"}:
                original = output / still["screen"]["file"]
                destination = output / (group + "-" + still["scene"] + ".png")
                shutil.copyfile(original, destination)
                still["reviewOriginal"] = destination.name
    (output / name).write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"{group}: {len(manifest['stills'])} scenes, {len(manifest['transitions'])} transitions, {len(seen)} PNGs", flush=True)
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--round", type=int, default=1)
    parser.add_argument("--profile", choices=["smoke", "matrix", "adapt", "world-smoke", "world-focus", "world-overview", "world-pages", "world-tour", "world-readability", "world-fonts", "world-gallery", "world-gallery-entry", "world-fit-pages", "world-fit-business", *DIRECTOR_PROFILES], default="world-smoke")
    parser.add_argument("--quality", choices=["paper", "cinematic", "both"])
    parser.add_argument("--orientation", choices=["portrait", "landscape", "both"])
    parser.add_argument("--collect-only", action="store_true", help="Retrieve the existing run with the same parameters.")
    parser.add_argument("--collect-group", metavar="GROUP", help="Retrieve existing world-evidence files without running the app.")
    parser.add_argument("--video", action="store_true", help="Also record a continuous Android MP4 with device-time brackets for every clip.")
    parser.add_argument("--case-id", default="", help="Optional short scenario ID used in device filenames.")
    parser.add_argument("--theme", choices=["light", "dark", "system"], default="light")
    parser.add_argument("--motion", choices=["normal", "reduced"], default="normal")
    parser.add_argument("--project", choices=["glass-work", "archive-house"],
                        help="Choose the active persisted building. Default workshops and timber-house runs get distinct filenames.")
    parser.add_argument("--start-weather", choices=["clear", "snow", "rain", "storm", "cloudy", "mist"], default="clear")
    parser.add_argument("--start-minutes", type=int, help="Use an initial clear sky at this minute of the day for a world tour (for example 60 for 1 am).")
    args = parser.parse_args()
    director = args.profile in DIRECTOR_PROFILES
    args.quality = args.quality or ("cinematic" if director else "paper")
    args.orientation = args.orientation or ("portrait" if director else "both")
    args.project = args.project or ("archive-house" if director else "glass-work")
    if director:
        args.video = True
        args.start_minutes = args.start_minutes if args.start_minutes is not None else 1020
        if (args.project != "archive-house" or args.quality != "cinematic" or args.motion != "normal"
                or args.start_weather != "clear" or args.start_minutes not in (1020, 1050)):
            parser.error("Director films use the saved timber house, cinematic quality, normal motion and clear 17:00 or 17:30.")
    if args.case_id and not re.fullmatch(r"[a-z0-9-]{1,10}", args.case_id):
        parser.error("--case-id must be 1 to 10 lowercase letters, numbers, or hyphens")
    if args.start_weather != "clear" and args.start_minutes is None:
        parser.error("--start-weather requires --start-minutes")
    if args.round < 1:
        parser.error("--round must be positive")
    if args.start_minutes is not None and (not args.profile.startswith("world-") or not 0 <= args.start_minutes < 1440):
        parser.error("--start-minutes requires a world tour and a value from 0 through 1439")
    base = [args.adb, "-s", args.serial]
    args.output.mkdir(parents=True, exist_ok=True)
    readability = args.profile == "world-readability"
    orientations = ["portrait", "landscape"] if args.orientation == "both" and not readability else [args.orientation]
    combined = []

    def read_file(name):
        if not re.fullmatch(r"[a-z0-9.-]+", name):
            raise ValueError(f"Unrecognized evidence filename {name!r}")
        return subprocess.check_output(base + ["exec-out", "run-as", PACKAGE, "cat", f"{REMOTE}/{name}"])

    if args.collect_group:
        receipt = get_world_bundle(args.collect_group, read_file, args.output)
        if not receipt["complete"]:
            raise RuntimeError(f"{args.collect_group} ended before all actions completed. Partial evidence retrieved.")
        return
    if args.profile.startswith("world-") and not readability and args.quality == "both":
        parser.error("World tours use one physical renderer quality per run. Choose paper or cinematic.")
    profiles = ["world-focus", "world-overview", "world-pages"] if args.profile == "world-smoke" else [args.profile]
    failures = []
    for profile, orientation in ((p, o) for p in profiles for o in orientations):
        group = f"r{args.round}-{orientation}-{profile}-{args.quality}" + ("-timber" if args.project == "archive-house" else "") + ("-" + args.case_id if args.case_id else "")
        if len(group) > 56:
            parser.error(f"Group name exceeds the device limit (56): {group}. Shorten --case-id.")
        run_ok = True
        video_error = False
        if not args.collect_only:
            command = base + ["shell", "am", "instrument", "-w",
                              "-e", "suite", "visuals", "-e", "visualGroup", group,
                              "-e", "orientation", orientation, "-e", "visualProfile", profile,
                              "-e", "visualQuality", args.quality, "-e", "visualTheme", args.theme, "-e", "visualMotion", args.motion,
                              "-e", "visualWeather", args.start_weather, "-e", "visualProject", args.project, COMPONENT]
            if args.start_minutes is not None:
                command[-1:-1] = ["-e", "visualStartMinutes", str(args.start_minutes)]
            print(f"Capturing {group} on {args.serial}", flush=True)
            if args.video:
                with DisplayRecording(base, group, args.output) as recording:
                    result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=False)
                if recording.error:
                    video_error = True
                    (args.output / f"{group}-video-error.txt").write_text(recording.error)
            else:
                result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=False)
            (args.output / f"{group}-instrumentation.txt").write_bytes(result.stdout)
            # Without am instrument -r, Android prints the runner's stream instead of its raw result code.
            lines = [line.strip() for line in result.stdout.splitlines()]
            result_codes = [line for line in lines if line.startswith(b"INSTRUMENTATION_CODE:")]
            run_ok = result.returncode == 0 and b"PASS visuals" in lines and all(line == b"INSTRUMENTATION_CODE: -1" for line in result_codes)
        if profile.startswith("world-") and not readability:
            receipt = get_world_bundle(group, read_file, args.output)
            if not run_ok or not receipt["complete"] or video_error:
                failures.append(group)
                print(f"{group}: incomplete. Retrieved the available evidence.", file=sys.stderr, flush=True)
            continue
        name = f"{group}-manifest.json"
        receipt = json.loads(read_file(name))
        if receipt["group"] != group or receipt["orientation"] != orientation:
            raise ValueError("Retrieved a receipt for another run.")
        if receipt.get("awardsScreenshot") == f"{group}-awards.png":
            awards = read_file(receipt["awardsScreenshot"])
            if awards[:8] != b"\x89PNG\r\n\x1a\n":
                raise ValueError("Invalid historical awards screenshot.")
            (args.output / receipt["awardsScreenshot"]).write_bytes(awards)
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
            direction = sample["orientation"] if readability else orientation
            if (width, height) != (sample["width"], sample["height"]) or (width > height) != (direction == "landscape"):
                raise ValueError(f"Device screenshot disagrees with the window receipt for {image}")
            if sample["worldGpuReadyFrames"] < 1 or sample["worldFrames"] < 1:
                raise ValueError(f"Missing submitted world frame for {image}")
            (args.output / image).write_bytes(data)
            sample["sha256"] = hashlib.sha256(data).hexdigest()
        # Keep acquired cases and their real GPU receipts even when a later case failed or was interrupted.
        (args.output / name).write_text(json.dumps(receipt, ensure_ascii=False, indent=2), encoding="utf-8")
        (args.output / name).write_text(json.dumps(receipt, ensure_ascii=False, indent=2), encoding="utf-8")
        qualities = ["paper", "cinematic"] if args.quality == "both" else [args.quality]
        controls = ([(theme, reduced, sky) for theme in ["light", "dark"] for reduced in [False, True]
                     for sky in ["noon", "snow", "night", "sunset", "storm"]] if args.profile == "matrix"
                    else [("light", False, "snow"), ("dark", True, "night")])
        expected = {(quality, theme, reduced, sky, page) for quality in qualities for theme, reduced, sky in controls
                    for page in ["timer", "statistics"]}
        expected.update((qualities[-1], "dark", True, "storm", page)
                        for page in ["settings", "tasks", "armed", "study"])
        actual = {(row["quality"], row["theme"], row["reduceMotion"], row["scene"], row["page"])
                  for row in receipt["samples"]}
        if readability:
            directions = ["portrait", "landscape"] if orientation == "both" else [orientation]
            expected = {(d, q, t, m, s, "quick") for d in directions for q in qualities for t in ("light", "dark")
                        for m in (False, True) for s in ("noon", "snow", "night")}
            actual = {(r["orientation"], r["quality"], r["theme"], r["reduceMotion"], r["scene"], r["page"]) for r in receipt["samples"]}
            for row in receipt["samples"]:
                uniforms = row.get("nativeUniforms", {})
                config = row.get("colorConfig", {})
                if (row["shot"] != "QUICK" or row["owner"] != args.project or config.get("bloom") != (row["quality"] == "cinematic")
                        or (uniforms["nightFactor"] > .7) != (row["scene"] == "night")
                        or (uniforms["clearSky"] < .5) != (row["scene"] == "snow")):
                    raise ValueError(f"Renderer receipt disagrees with actual scenario {row['file']}")
        if args.profile == "adapt":
            cases = [("natural-valley", "performance", "system", "en", "system", 35),
                     ("classic-island", "balanced", "system", "zh-CN", "pixel", 0),
                     ("ocean-island", "balanced", "light", "en", "mixed", 55),
                     ("mosaic-coast", "performance", "dark", "zh-CN", "pixel", 70)]
            expected = {(*case, page) for case in cases for page in ["timer", "statistics"]}
            actual = {(row["settlement"], row["quality"], row["theme"], row["language"], row["font"],
                       row["clarity"], row["page"]) for row in receipt["samples"]}
        if not run_ok or not receipt.get("complete") or actual != expected or len(unique) != len(expected) or video_error:
            raise RuntimeError(f"{group} incomplete. Retrieved {len(unique)} of {len(expected)} frames. Missing {sorted(expected - actual)}")
        combined.extend(receipt["samples"])
        print(f"Verified {len(unique)} PNGs from {group}", flush=True)
    if combined:
        (args.output / "captures.json").write_text(json.dumps(combined, ensure_ascii=False, indent=2), encoding="utf-8")
    if failures:
        raise RuntimeError("Incomplete world suites: " + ", ".join(failures))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError, RuntimeError) as error:
        print(error, file=sys.stderr)
        sys.exit(1)
