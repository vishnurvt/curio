"""Turn the frames from shop/e2e/record-demo.ts into the animation in the README.

uv run --no-project --with pillow python ops/make_demo.py <folder with frames>
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from PIL import Image

frames = Path(sys.argv[1])
target = Path(__file__).resolve().parents[1] / "docs" / "images" / "demo.gif"
target.parent.mkdir(parents=True, exist_ok=True)
steps = json.loads((frames / "frames.json").read_text("utf-8"))
pictures = [Image.open(frames / step["file"]).convert("RGB") for step in steps]

# One set of colours for all frames, so nothing flickers.
together = Image.new("RGB", (pictures[0].width, sum(p.height for p in pictures)))
for i, picture in enumerate(pictures):
    together.paste(picture, (0, i * picture.height))
colours = together.quantize(128, dither=Image.Dither.NONE)
small = [picture.quantize(palette=colours, dither=Image.Dither.NONE) for picture in pictures]
small[0].save(
    target,
    save_all=True,
    append_images=small[1:],
    duration=[int(step["seconds"] * 1000) for step in steps],
    loop=0,
    optimize=True,
)
print(f"wrote {target} ({target.stat().st_size / 1e6:.1f} MB)")
