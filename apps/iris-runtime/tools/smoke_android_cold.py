"""Measure an installed isolated preview across complete process restarts.

Each run launches MAIN/LAUNCHER after force-stop. Activity display, Android's
reportFullyDrawn workspace milestone, and the optional live TextureView frame
are separate observations. An unavailable milestone stays null in the report.
"""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time

PACKAGE="com.blockcolc.preview"
COMPONENT=PACKAGE+"/.MainActivity"


def measure(args):
    def adb(*command):
        return subprocess.check_output([str(args.adb),"-s",args.serial,*command],text=True,
                                       encoding="utf8",errors="replace",timeout=args.timeout+15).strip()
    if args.serial.startswith("emulator-"):
        name=adb("emu","avd","name").splitlines()[0]
        if name!=args.avd:
            raise ValueError("Specify the name of the isolated preview AVD")
    if not adb("shell","pm","path",PACKAGE).startswith("package:"):
        raise ValueError("Install the isolated preview before measuring")
    if args.renderer=="iris" and "split_blockcolc_iris.apk" not in adb("shell","pm","path",PACKAGE):
        raise ValueError("Install and enable the matching optional split first")
    report={"device":adb("shell","getprop","ro.product.model"),"renderer":args.renderer,
            "clock":"device uptime immediately before MAIN/LAUNCHER dispatch","samples":[]}
    for _ in range(args.runs):
        adb("shell","am","force-stop",PACKAGE)
        # No log buffer is cleared; the epoch cutoff and the new ActivityRecord
        # identify this particular process launch.
        output=adb("shell","date +%s.%N; cat /proc/uptime; am start -W -a android.intent.action.MAIN "
                   "-c android.intent.category.LAUNCHER -n "+COMPONENT)
        epoch,uptime,*lines=output.splitlines()
        if not re.fullmatch(r"\d+\.\d+",epoch) or "LaunchState: COLD" not in lines:
            raise RuntimeError("Expected a cold MAIN/LAUNCHER launch: "+output)
        display=re.search(r"(?m)^TotalTime:\s*(\d+)",output)
        sample={"pid":adb("shell","pidof",PACKAGE),"displayMs":int(display[1]) if display else None,
                "workspaceInteractiveMs":None,"irisPresentedMs":None}
        started=float(uptime.split()[0])
        end=time.monotonic()+args.timeout
        while time.monotonic()<end:
            events=adb("logcat","-d","-T",epoch,"-s","ActivityTaskManager:I")
            full=re.search(r"Fully drawn "+re.escape(COMPONENT)+r": \+(?:(\d+)m(?!s))?(?:(\d+)s)?(?:(\d+)ms)?",events)
            if full and any(full.groups()):
                minutes,seconds,ms=(int(n or 0) for n in full.groups())
                sample["workspaceInteractiveMs"]=(minutes*60+seconds)*1000+ms
            if args.renderer=="iris":
                log=adb("logcat","-d","-T",epoch,"-s","BlockcolcIris:I")
                live=re.search(r"Presented live MC surface revision=([0-9a-f]{64}) elapsedNanos=(\d+)",log)
                if live:
                    sample.update(irisPresentedMs=round((int(live[2])/1e9-started)*1000),revision=live[1])
            if sample["workspaceInteractiveMs"] is not None and (args.renderer=="original" or sample["irisPresentedMs"] is not None):
                break
            time.sleep(.25)
        report["samples"].append(sample)
        args.report.write_text(json.dumps(report,indent=2),"utf-8")
        print(json.dumps(sample),flush=True)
        if sample["workspaceInteractiveMs"] is None or args.renderer=="iris" and sample["irisPresentedMs"] is None:
            raise RuntimeError("A required milestone was not observed; partial report saved")


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--adb",type=Path,required=True)
    p.add_argument("--serial",required=True)
    p.add_argument("--avd",help="Exact AVD name for emulator targets")
    p.add_argument("--renderer",choices=("original","iris"),required=True)
    p.add_argument("--runs",type=int,default=5)
    p.add_argument("--timeout",type=int,default=120)
    p.add_argument("--report",type=Path,required=True)
    a=p.parse_args()
    if a.runs<1 or a.timeout<1: p.error("Positive run count and timeout required")
    measure(a)
