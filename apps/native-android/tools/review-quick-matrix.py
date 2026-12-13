"""Make four photographic sheets for the full 48-case matrix. Read only acquired device files."""

import argparse
import hashlib
import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("captures", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    path = args.captures / "captures.json"
    if path.is_file():
        rows = json.loads(path.read_text(encoding="utf-8"))
    else:
        candidates = sorted(args.captures.glob("*world-readability*-manifest.json"))
        if not candidates:
            raise ValueError("No compact readability evidence exists in this directory")
        rows = [r for f in candidates for r in json.loads(f.read_text(encoding="utf-8"))["samples"]]
    grouped = {}
    args.out.mkdir(parents=True, exist_ok=True)
    for row in rows:
        if row.get("page") != "quick" or not row.get("orientation"):
            continue
        name = row["file"]
        if Path(name).name != name:
            raise ValueError(f"Invalid device image path {name!r}")
        data = args.captures.joinpath(name).read_bytes()
        if "sha256" in row and hashlib.sha256(data).hexdigest() != row["sha256"]:
            raise ValueError(f"Digest mismatch in {name}")
        grouped.setdefault((row["orientation"], row["quality"]), []).append(row)
    source = {}
    for (direction, quality), scenes in grouped.items():
        cols, cell_width, cell_height = (3, 320, 718) if direction == "portrait" else (2, 620, 313)
        scenes.sort(key=lambda r: (r["theme"], r["reduceMotion"], ("noon", "snow", "night").index(r["scene"])))
        canvas = Image.new("RGB", (cols * cell_width, ((len(scenes) + cols - 1) // cols) * cell_height), "#232424")
        draw = ImageDraw.Draw(canvas)
        for i, scene in enumerate(scenes):
            origin = (i % cols * cell_width, i // cols * cell_height)
            with Image.open(args.captures / scene["file"]) as img:
                img.thumbnail((cell_width - 10, cell_height - 37), Image.Resampling.LANCZOS)
                canvas.paste(img, (origin[0] + (cell_width - img.width) // 2, origin[1]))
            row_title = " / ".join((scene["theme"], "reduced" if scene["reduceMotion"] else "normal", scene["scene"]))
            draw.text((origin[0] + 7, origin[1] + cell_height - 30), row_title, fill="white", font=ImageFont.load_default(size=16))
        filename = f"{direction}-{quality}.jpg"
        canvas.save(args.out / filename, quality=94)
        source[filename] = [row["file"] for row in scenes]
    (args.out / "sheets.json").write_text(json.dumps(source, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Rendered {sum(map(len, grouped.values()))} actual device screenshots in {len(grouped)} sheets")


if __name__ == "__main__":
    main()
