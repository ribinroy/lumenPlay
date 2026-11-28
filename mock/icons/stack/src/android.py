"""Spectrum icon → Android vector drawables (launcher foreground/background + TV banner)."""
import sys, os
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

RES, FONTS = sys.argv[1], sys.argv[2]
A = 'xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"'
f = lambda v: f"{v:.2f}".rstrip("0").rstrip(".")

def rrect(x, y, w, h, r):
    return (f"M{f(x+r)},{f(y)} h{f(w-2*r)} a{f(r)},{f(r)} 0 0 1 {f(r)},{f(r)} v{f(h-2*r)} "
            f"a{f(r)},{f(r)} 0 0 1 {f(-r)},{f(r)} h{f(-(w-2*r))} a{f(r)},{f(r)} 0 0 1 {f(-r)},{f(-r)} "
            f"v{f(-(h-2*r))} a{f(r)},{f(r)} 0 0 1 {f(r)},{f(-r)} z")

def play(cx, cy, s):  # same curve as the SVG concepts
    w, r = s * 0.9, s * 0.12
    x0 = cx - w * 0.4
    return (f"M{f(x0)},{f(cy - s/2 + r)} Q{f(x0)},{f(cy - s/2)} {f(x0 + r*0.9)},{f(cy - s/2 + r*0.5)} "
            f"L{f(x0 + w - r*0.7)},{f(cy - r*0.4)} Q{f(x0 + w)},{f(cy)} {f(x0 + w - r*0.7)},{f(cy + r*0.4)} "
            f"L{f(x0 + r*0.9)},{f(cy + s/2 - r*0.5)} Q{f(x0)},{f(cy + s/2)} {f(x0)},{f(cy + s/2 - r)} Z")

def lin(x1, y1, x2, y2, stops):
    items = "".join(f'<item android:offset="{o}" android:color="{c}"/>' for o, c in stops)
    return (f'<aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="{f(x1)}" '
            f'android:startY="{f(y1)}" android:endX="{f(x2)}" android:endY="{f(y2)}">{items}</gradient></aapt:attr>')

def mark():  # the Spectrum mark in its 100-unit box (cards rotate around 50,56)
    cards = [(20, 28, -18, "#FFFFB35C"), (22, 30, -9, "#FF9B7BFF"), (24, 32, 0, "#FF38D0E6")]
    out = ""
    for x, y, rot, col in cards:
        out += (f'<group android:rotation="{rot}" android:pivotX="50" android:pivotY="56">'
                f'<path android:fillColor="{col}" android:pathData="{rrect(x, y, 56, 38, 8)}"/></group>')
    out += ('<group android:rotation="8" android:pivotX="50" android:pivotY="56">'
            f'<path android:pathData="{rrect(26, 36, 56, 38, 8)}">{lin(0, 36, 0, 74, [(0, "#FFFFFFFF"), (1, "#FFD9E6FF")])}</path>'
            f'<path android:fillColor="#FF141B31" android:pathData="{play(54, 55, 15)}"/></group>')
    return out

def write(name, body):
    with open(os.path.join(RES, "drawable", name), "w") as fh:
        fh.write('<?xml version="1.0" encoding="utf-8"?>\n' + body + "\n")

# adaptive icon: 108dp canvas, mark scaled into the 66dp safe zone
write("ic_launcher_background.xml",
      f'<!-- LumenPlay "Spectrum" icon background (mock/icons/stack/spectrum-*). -->\n'
      f'<vector {A} android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">'
      f'<path android:pathData="M0,0h108v108h-108z">{lin(0, 0, 108, 108, [(0, "#FF141B31"), (1, "#FF070A14")])}</path></vector>')
write("ic_launcher_foreground.xml",
      f'<!-- LumenPlay "Spectrum": cards in three service colours behind the player screen (generic, no service marks). -->\n'
      f'<vector {A} android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">'
      f'<group android:translateX="14" android:translateY="14" android:scaleX="0.8" android:scaleY="0.8">{mark()}</group></vector>')

# in-app logo (header top-left): the mark alone, cropped tight (its bounds are ~13..87 × ~15..85)
write("logo_mark.xml",
      f'<!-- LumenPlay "Spectrum" mark, no background: the in-app header logo. -->\n'
      f'<vector {A} android:width="26dp" android:height="26dp" android:viewportWidth="76" android:viewportHeight="76">'
      f'<group android:translateX="-12" android:translateY="-12">{mark()}</group></vector>')

# wordmark as outlines: "Lumen" ExtraBold + "Play" Regular, 31 px, tracking -0.8, baseline y=101
def text_path(font_file, text, size, x, baseline, tracking):
    font = TTFont(os.path.join(FONTS, font_file))
    gs, cmap, upem = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm
    hmtx, k = font["hmtx"], size / upem
    pen, cx = SVGPathPen(gs), x
    for ch in text:
        g = cmap[ord(ch)]
        gs[g].draw(TransformPen(pen, (k, 0, 0, -k, cx, baseline)))
        cx += hmtx[g][0] * k + tracking
    return pen.getCommands(), cx

lumen, end = text_path("manrope_extrabold.ttf", "Lumen", 31, 146, 101, -0.8)
play_t, _ = text_path("manrope_regular.ttf", "Play", 31, end, 101, -0.8)
write("banner.xml",
      f'<!-- LumenPlay TV banner: "Spectrum" mark + LumenPlay wordmark (Manrope, outlined). -->\n'
      f'<vector {A} android:width="320dp" android:height="180dp" android:viewportWidth="320" android:viewportHeight="180">'
      f'<path android:pathData="M0,0h320v180h-320z">{lin(0, 0, 320, 180, [(0, "#FF11172A"), (1, "#FF060811")])}</path>'
      f'<group android:translateX="12" android:translateY="27" android:scaleX="1.26" android:scaleY="1.26">{mark()}</group>'
      f'<path android:fillColor="#FFF6F7FB" android:pathData="{lumen}"/>'
      f'<path android:fillColor="#FFE6E8F1" android:pathData="{play_t}"/></vector>')
print("wrote banner.xml, ic_launcher_foreground.xml, ic_launcher_background.xml")
