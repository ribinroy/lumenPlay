#!/usr/bin/env python3
"""
Privacy clean-up of the raw stick captures before they go into the video.

- codes*.png  (first-run code page): the Jellyfin server chip showed the real LAN server's name
  and address (found by discovery) -> repainted as the demo server "Media Room · media.local".
- ss*.png     (screensaver): the weather's place label (network geolocation) -> painted out.

    python3 prep_caps.py RAW_DIR CLEAN_DIR FONT_DIR
"""
import os
import shutil
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFont

raw, clean, fonts = sys.argv[1:4]
os.makedirs(clean, exist_ok=True)


def paint_out(im, box):
    """Fill box by interpolating between the rows just above and below it (smooth backdrops)."""
    a = np.asarray(im).astype(np.float32).copy()
    x0, y0, x1, y1 = box
    top, bot = a[y0 - 1, x0:x1], a[y1 + 1, x0:x1]
    for y in range(y0, y1 + 1):
        u = (y - y0 + 1) / (y1 - y0 + 2)
        a[y, x0:x1] = top * (1 - u) + bot * u
    return Image.fromarray(a.clip(0, 255).astype(np.uint8))


for f in sorted(os.listdir(raw)):
    if not f.endswith(".png"):
        continue
    src, dst = os.path.join(raw, f), os.path.join(clean, f)
    if f.startswith("codes"):
        im = Image.open(src).convert("RGB")
        im = paint_out(im, (1418, 316, 1640, 354))
        d = ImageDraw.Draw(im)
        bold = ImageFont.truetype(os.path.join(fonts, "manrope_bold.ttf"), 23)
        med = ImageFont.truetype(os.path.join(fonts, "manrope_medium.ttf"), 19)
        d.text((1424, 322), "Media Room", font=bold, fill=(244, 246, 250))
        w = d.textlength("Media Room", font=bold)
        d.text((1424 + w + 16, 326), "media.local", font=med, fill=(140, 146, 166))
        im.save(dst)
    elif f.startswith("ss"):
        im = Image.open(src).convert("RGB")
        paint_out(im, (1686, 179, 1854, 208)).save(dst)
    else:
        shutil.copy(src, dst)
print("cleaned ->", clean)
