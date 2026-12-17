"""Render each acquired photo once and measure the app/world pixel difference.

Input must be the verified source CSV from capture-world-fit.py. The keyboard top reported by
Android limits the app-content region for an active editor. Human scores remain in the source CSV.
"""
import argparse
from collections import defaultdict
import csv
import json
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont


def compare(row):
    if not int(row["beforeNs"]) < int(row["screenNs"]) < int(row["afterNs"]):
        raise ValueError("PixelCopy does not bracket " + row["photo"])
    with Image.open(row["photo"]) as sw, Image.open(row["before"]) as first, Image.open(row["after"]) as last:
        if first.size != last.size:
            raise ValueError("Surface resized during " + row["photo"])
        x,y = int(row["surfaceX"]),int(row["surfaceY"])
        l,t = max(0,x),max(0,y)
        r,b = min(sw.width,x+first.width),min(sw.height,y+first.height)
        if row["imeTop"]:
            b=min(b,int(row["imeTop"]))
        if r<=l or b<=t:
            raise ValueError("No app-owned screen above the system IME")
        box = (l-x,t-y,r-x,b-y)
        before = np.asarray(first.convert("RGB").crop(box),dtype=np.int16)
        after = np.asarray(last.convert("RGB").crop(box),dtype=np.int16)
        screen = np.asarray(sw.convert("RGB").crop((l,t,r,b)),dtype=np.int16)
    channel = np.maximum(np.minimum(before,after)-screen, screen-np.maximum(before,after))
    outliers = (channel.max(axis=2) > 30).astype(np.uint8)
    regions = cv2.morphologyEx(outliers,cv2.MORPH_OPEN,np.ones((5,5),np.uint8))
    _,_,stats,_ = cv2.connectedComponentsWithStats(regions,connectivity=8)
    largest = sorted(stats[1:],key=lambda a:int(a[4]),reverse=True)[:4]
    return {"appBounds":[l,t,r,b],"bracketMs":round((int(row["afterNs"])-int(row["beforeNs"]))/1e6,2),
            "differentPercent":round(100*outliers.mean(),3),"largeRegions":[
            {"x":int(ax)+l,"y":int(ay)+t,"width":int(aw),"height":int(ah),"percent":round(100*area/outliers.size,3)}
            for ax,ay,aw,ah,area in largest if area >= max(16,outliers.size//1000)]}


def sheet(group, scenes, rows, out, number):
    landscape = int(group[0]) & 1
    cw,ch = (380,211) if landscape else (190,408)
    canvas = Image.new("RGB",(4*cw,len(scenes)*(ch+28)),"#202524")
    draw=ImageDraw.Draw(canvas)
    for y,scene in enumerate(scenes):
        for x,sky in enumerate(("noon","snow","storm","night")):
            row=next((r for r in rows if r["scene"]==scene and r["sourceSky"]==sky),None)
            if row is None:
                continue
            ox,oy=x*cw,y*(ch+28)
            if row["sharedPhoto"]=="True":
                draw.text((ox+4,oy+ch//2),"Same canonical noon photo",fill="#b2bbbd")
            else:
                with Image.open(row["photo"]) as image:
                    image.thumbnail((cw-6,ch),Image.Resampling.LANCZOS)
                    canvas.paste(image,(ox+(cw-image.width)//2,oy))
            draw.text((ox+4,oy+ch+3),scene+" / "+row["case"]+" / "+sky,fill="white",font=ImageFont.load_default(size=14))
    canvas.save(out / ("g%02d-%s-%d.jpg" % (int(group[0]),group[1],number)),quality=94)


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("source",type=Path)
    p.add_argument("--out",required=True,type=Path)
    a=p.parse_args()
    a.out.mkdir(parents=True,exist_ok=True)
    with a.source.open(encoding="utf-8-sig",newline="") as f:
        rows=list(csv.DictReader(f))
    groups=defaultdict(list)
    residual={}
    for row in rows:
        groups[row["shard"],row["scope"]].append(row)
        if row["photo"] not in residual:
            residual[row["photo"]]=compare(row)
    for group,items in groups.items():
        scenes=list(dict.fromkeys(r["scene"] for r in items))
        for i in range(0,len(scenes),3):
            sheet(group,scenes[i:i+3],items,a.out,1+i//3)
    (a.out/"raw-window-differences.json").write_text(json.dumps(residual,indent=2),encoding="utf-8")
    print("Reviewed pixel alignment of %d unique device photographs; visual ratings remain open." % len(residual))


if __name__ == "__main__":
    main()
