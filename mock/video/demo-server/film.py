#!/usr/bin/env python3
"""
"Paper Lanterns" - a fictional, procedurally generated night-harbour clip used as the demo
film inside LumenPlay's player for the product video (no real footage anywhere).

Renders a seamless loop (lanterns rising over water, stars, a pier, a slow dusk -> night ->
blue-hour sky cycle) and pipes raw frames into ffmpeg.

    python3 film.py OUT_DIR [--seconds 180] [--loops 36]

Writes OUT_DIR/clip.mp4 (one loop) and OUT_DIR/movie.mp4 (the loop repeated, stream-copied,
= the "movie" the fake server streams), plus OUT_DIR/trickplay/320/N.jpg (Jellyfin-style
10x10 tile sheets of 320x180 seek previews every 10 s).
"""
import math
import os
import subprocess
import sys

import numpy as np

W, H, FPS = 1280, 720, 24
HORIZON = 432


def lerp(a, b, t):
    return a + (b - a) * t


def smooth(t):
    return t * t * (3 - 2 * t)


# sky keyframes over the loop phase: (phase, top, horizon, sunGlow)
KEYS = [
    (0.00, (26, 20, 58), (196, 96, 74), 1.0),
    (0.30, (12, 16, 46), (78, 64, 120), 0.45),
    (0.62, (5, 7, 20), (28, 32, 66), 0.15),
    (0.85, (8, 16, 38), (46, 78, 112), 0.30),
    (1.00, (26, 20, 58), (196, 96, 74), 1.0),
]


def sky_at(p):
    for (p0, t0, h0, g0), (p1, t1, h1, g1) in zip(KEYS, KEYS[1:]):
        if p0 <= p <= p1:
            u = smooth((p - p0) / (p1 - p0))
            return (np.array([lerp(a, b, u) for a, b in zip(t0, t1)], np.float32),
                    np.array([lerp(a, b, u) for a, b in zip(h0, h1)], np.float32),
                    lerp(g0, g1, u))
    return np.array(KEYS[0][1], np.float32), np.array(KEYS[0][2], np.float32), 1.0


def ridge(xs, seed, amp, base):
    r = np.random.default_rng(seed)
    y = np.zeros_like(xs, dtype=np.float32)
    for k in range(5):
        f = r.uniform(0.002, 0.012) * (k + 1)
        y += amp / (k + 1.3) * np.sin(xs * f + r.uniform(0, 6.28))
    return base - np.abs(y) - amp * 0.3


_sprites = {}


def sprite(rad):
    rad = max(2, int(rad))
    s = _sprites.get(rad)
    if s is None:
        ax = np.arange(-rad, rad + 1, dtype=np.float32)
        d2 = ax[None, :] ** 2 + ax[:, None] ** 2
        s = np.exp(-d2 / (2 * (rad / 2.6) ** 2)).astype(np.float32)
        _sprites[rad] = s
    return s


def add_sprite(img, cx, cy, rad, color, k):
    s = sprite(rad)
    r = s.shape[0] // 2
    x0, y0 = int(cx) - r, int(cy) - r
    x1, y1 = x0 + s.shape[1], y0 + s.shape[0]
    sx0, sy0 = max(0, -x0), max(0, -y0)
    sx1, sy1 = s.shape[1] - max(0, x1 - W), s.shape[0] - max(0, y1 - H)
    if sx1 <= sx0 or sy1 <= sy0:
        return
    patch = s[sy0:sy1, sx0:sx1, None] * (np.array(color, np.float32) * k)
    img[y0 + sy0:y0 + sy1, x0 + sx0:x0 + sx1] += patch


def main():
    out = sys.argv[1]
    seconds = int(sys.argv[sys.argv.index("--seconds") + 1]) if "--seconds" in sys.argv else 180
    loops = int(sys.argv[sys.argv.index("--loops") + 1]) if "--loops" in sys.argv else 36
    os.makedirs(out, exist_ok=True)
    L = float(seconds)
    rng = np.random.default_rng(7)

    xs = np.arange(W, dtype=np.float32)
    ys = np.arange(H, dtype=np.float32)
    far = ridge(np.arange(W * 2, dtype=np.float32), 3, 26, HORIZON - 4)
    near = ridge(np.arange(W * 2, dtype=np.float32), 11, 40, HORIZON + 2)

    stars = np.stack([rng.uniform(0, W, 380), rng.uniform(0, HORIZON - 60, 380),
                      rng.uniform(0.3, 1.0, 380), rng.uniform(0, 6.28, 380)], 1)

    # lanterns: birth time, x, depth, sway phase, warmth
    n = 150
    lan = np.stack([rng.uniform(0, L, n), rng.uniform(80, W - 40, n), rng.uniform(0.25, 1.0, n),
                    rng.uniform(0, 6.28, n), rng.uniform(0, 1, n)], 1)
    life = 70.0

    vy, vx = np.mgrid[0:H, 0:W].astype(np.float32)
    vig = 1.0 - 0.55 * (((vx - W / 2) / (W * 0.62)) ** 2 + ((vy - H / 2) / (H * 0.7)) ** 2)
    vig = np.clip(vig, 0.35, 1.0)[..., None]
    wy = np.arange(HORIZON, H)
    depth_w = ((wy - HORIZON) / (H - HORIZON)).astype(np.float32)

    ff = subprocess.Popen([
        "ffmpeg", "-y", "-loglevel", "error",
        "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(FPS), "-i", "-",
        "-f", "lavfi", "-t", str(seconds), "-i", "anullsrc=r=48000:cl=stereo",
        "-f", "lavfi", "-t", str(seconds), "-i", "anullsrc=r=48000:cl=stereo",
        "-map", "0:v", "-map", "1:a", "-map", "2:a",
        "-c:v", "libx264", "-preset", "medium", "-crf", "24", "-g", "48", "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-b:a", "64k",
        "-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=ger",
        "-shortest", os.path.join(out, "clip.mp4"),
    ], stdin=subprocess.PIPE)

    total = int(seconds * FPS)
    for fi in range(total):
        t = fi / FPS
        p = t / L
        top, hor, glow = sky_at(p)
        night = 1.0 - min(1.0, glow * 1.4)
        img = np.empty((H, W, 3), np.float32)
        # sky
        u = (ys[:HORIZON] / HORIZON) ** 1.6
        img[:HORIZON] = (top[None, :] * (1 - u[:, None]) + hor[None, :] * u[:, None])[:, None, :]
        # low sun glow on the horizon
        gx, gy = 880 - 120 * p, HORIZON - 10
        d = ((vx[:HORIZON] - gx) / 520) ** 2 + ((vy[:HORIZON] - gy) / 190) ** 2
        img[:HORIZON] += (np.exp(-d)[..., None] * np.array([255, 150, 90], np.float32) * (0.55 * glow + 0.12))
        # moon
        mx, my = 980 - 60 * p, 150 + 30 * math.sin(p * 6.28)
        md = np.sqrt((vx[:300] - mx) ** 2 + (vy[:300] - my) ** 2)
        img[:300] += (np.clip(1 - (md - 26) / 2.5, 0, 1) * (0.25 + 0.75 * night))[..., None] * np.array([235, 232, 220], np.float32)
        img[:300] += (np.exp(-(md / 90) ** 2) * 0.25 * night)[..., None] * np.array([180, 190, 230], np.float32)
        # stars
        for sx, sy, sb, sph in stars:
            k = sb * night * (0.65 + 0.35 * math.sin(t * 2.2 + sph))
            if k > 0.05:
                ix, iy = int(sx), int(sy)
                img[iy, ix] += 255 * k
                if sb > 0.85:
                    add_sprite(img, sx, sy, 3, (200, 210, 255), 0.5 * k)
        # hills (far: hazy, near: dark), slow parallax
        off_f, off_n = int(t * 1.5) % W, int(t * 3.0) % W
        fr = far[off_f:off_f + W]
        nr = near[off_n:off_n + W]
        hill_f = (hor * 0.35 + top * 0.4)
        hill_n = (top * 0.35)
        sky = img[:HORIZON]
        sky[ys[:HORIZON, None] > fr[None, :]] = hill_f
        sky[ys[:HORIZON, None] > nr[None, :]] = hill_n
        # water: rippled, darkened reflection of the sky
        src_rows = np.clip(HORIZON - 1 - ((wy - HORIZON) * 0.9).astype(int), 0, HORIZON - 1)
        shift = (7 * np.sin(wy * 0.21 + t * 2.4) * (0.3 + depth_w) + 3 * np.sin(wy * 0.05 - t * 1.1)).astype(int)
        cols = (xs[None, :].astype(int) + shift[:, None]) % W
        refl = img[src_rows[:, None], cols]
        water = refl * (0.5 - 0.22 * depth_w)[:, None, None] + np.array([4, 10, 22], np.float32)
        band = np.exp(-((xs - gx) / 160) ** 2)[None, :] * (0.5 + 0.5 * np.sin(wy[:, None] * 0.9 + xs[None, :] * 0.02 + t * 3))
        water += (band * (40 * glow + 6) * (1 - depth_w[:, None]))[..., None] * np.array([1.0, 0.65, 0.4], np.float32)
        img[HORIZON:] = water
        img[HORIZON - 1:HORIZON + 1] = img[HORIZON - 1:HORIZON + 1] * 0.7 + hor * 0.3
        # pier (left) with a warm lamp
        deck_y = HORIZON + 38
        img[deck_y:deck_y + 10, :470] = top * 0.18
        for px in range(20, 470, 64):
            img[deck_y + 10:deck_y + 70, px:px + 7] = top * 0.15
        img[deck_y - 90:deck_y, 430:434] = top * 0.2
        lamp = 0.85 + 0.15 * math.sin(t * 5.3) * math.sin(t * 1.7)
        add_sprite(img, 432, deck_y - 92, 46, (255, 170, 90), 0.55 * lamp)
        add_sprite(img, 432, deck_y - 92, 7, (255, 230, 170), 1.6 * lamp)
        add_sprite(img, 432, deck_y + 120, 30, (255, 160, 80), 0.18 * lamp)
        # lanterns (rise from the water, sway, fade near the top)
        density = 0.45 + 0.55 * night
        for b, lx, z, ph, warm in lan:
            age = (t - b) % L
            if age > life or (b / L) % 1.0 > density + 0.05:
                continue
            rise = 5 + 13 * z
            y0 = HORIZON + 30 + 230 * (z - 0.25)
            cy = y0 - age * rise
            if cy < -40:
                continue
            cx = lx + 18 * math.sin(age * 0.35 + ph) * z + age * 2.2 * (z - 0.5)
            size = 4 + 12 * z
            fade = min(1.0, age / 3.0) * min(1.0, max(0.0, (cy + 40) / 160))
            col = (255, 150 + 50 * warm, 70 + 40 * warm)
            flick = 0.9 + 0.1 * math.sin(t * 7 + ph * 3)
            add_sprite(img, cx, cy, size * 3.2, col, 0.38 * fade * flick)
            add_sprite(img, cx, cy, size * 0.9, (255, 225, 170), 1.1 * fade * flick)
            ry = HORIZON + (HORIZON - cy) * 0.9
            if HORIZON < ry < H:
                add_sprite(img, cx + 3 * math.sin(t * 2 + ph), ry, size * 2.2, col, 0.16 * fade)
        img *= vig
        img += rng.normal(0, 2.2, (H, W, 1)).astype(np.float32)
        ff.stdin.write(np.clip(img, 0, 255).astype(np.uint8).tobytes())
        if fi % 240 == 0:
            print(f"frame {fi}/{total}", flush=True)
    ff.stdin.close()
    ff.wait()

    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-stream_loop", str(loops - 1),
                    "-i", os.path.join(out, "clip.mp4"), "-map", "0", "-c", "copy",
                    "-movflags", "+faststart", os.path.join(out, "movie.mp4")], check=True)
    tp = os.path.join(out, "trickplay", "320")
    os.makedirs(tp, exist_ok=True)
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-skip_frame", "nokey", "-i", os.path.join(out, "movie.mp4"),
                    "-vf", "fps=1/10,scale=320:180,tile=10x10,format=yuvj420p", "-q:v", "5", "-start_number", "0",
                    os.path.join(tp, "%d.jpg")], check=True)
    print("done")


if __name__ == "__main__":
    main()
