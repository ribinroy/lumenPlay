#!/usr/bin/env python3
"""
Tiny fake Jellyfin server (with a subtitle search, as its OpenSubtitles plugin answers) for the
product-video capture.

LumenPlay's debug DEMO MODE browses fictional in-memory servers but has no playable media. For
the video, a local-only patch in the demo build points demo *Jellyfin playback* (and the player's
"Search online…") at this server on the Mac, which answers with a fictional title ("Paper
Lanterns") whose stream is the procedurally generated film from film.py. Nothing here talks to
a real media server; every title, line and file is invented.

    python3 fake_jellyfin.py FILM_DIR [--port 8096]

FILM_DIR = film.py's output (movie.mp4 + trickplay/320/*.jpg).
"""
import json
import os
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

FILM = sys.argv[1]
PORT = int(sys.argv[sys.argv.index("--port") + 1]) if "--port" in sys.argv else 8096
MOVIE = os.path.join(FILM, "movie.mp4")
TICKS = 10_000
DUR_MS = 108 * 60 * 1000
SRC = "src-paper-lanterns"

LINES = [
    "Every summer, the same pier.",
    "You're late. The ferry's already lit.",
    "I made you one with a blue paper sky.",
    "Do they ever come back down?",
    "Only the ones that carry a wish too heavy.",
    "Then I'll write a small one.",
    "The harbour looks different from the water.",
    "Smaller. Kinder, maybe.",
    "Hold it steady until the flame catches.",
    "There. Let it go.",
    "Fifty lanterns, and you still count them all.",
    "Someone has to remember where they went.",
    "Next year, same night?",
    "Same night. Same pier.",
]


def srt(prefix=""):
    out, n, t = [], 1, 4_000
    while t < DUR_MS:
        line = LINES[(n - 1) % len(LINES)]
        a, b = t, t + 3_400

        def ts(ms):
            return "%02d:%02d:%02d,%03d" % (ms // 3_600_000, ms // 60_000 % 60, ms // 1000 % 60, ms % 1000)

        out.append(f"{n}\n{ts(a)} --> {ts(b)}\n{prefix}{line}\n")
        n += 1
        t += 5_200
    return "\n".join(out).encode()


def thumbs():
    d = os.path.join(FILM, "trickplay", "320")
    sheets = len([f for f in os.listdir(d) if f.endswith(".jpg")]) if os.path.isdir(d) else 0
    return min(DUR_MS // 10_000, sheets * 100)


def item(item_id):
    size = os.path.getsize(MOVIE) if os.path.exists(MOVIE) else 0
    return {
        "Id": item_id, "Name": "Paper Lanterns", "Type": "Movie", "ProductionYear": 2022,
        "Overview": "Every summer a lantern maker and a night-ferry pilot meet on the same pier for one evening. This year, one of them doesn't come.",
        "RunTimeTicks": DUR_MS * TICKS, "OfficialRating": "PG", "Genres": ["Romance", "Drama"],
        "CommunityRating": 7.9, "ProviderIds": {"Imdb": "tt9000102", "Tmdb": "990002"},
        "UserData": {"PlaybackPositionTicks": int(DUR_MS * 0.22) * TICKS, "Played": False},
        "Chapters": [
            {"Name": "The Pier", "StartPositionTicks": 0},
            {"Name": "Paper and Flame", "StartPositionTicks": 14 * 60_000 * TICKS},
            {"Name": "The Night Ferry", "StartPositionTicks": 31 * 60_000 * TICKS},
            {"Name": "Fifty Lanterns", "StartPositionTicks": 52 * 60_000 * TICKS},
            {"Name": "Low Tide", "StartPositionTicks": 74 * 60_000 * TICKS},
            {"Name": "Same Night, Same Pier", "StartPositionTicks": 95 * 60_000 * TICKS},
        ],
        "MediaSources": [{
            "Id": SRC, "Name": "Paper Lanterns", "Container": "mp4", "RunTimeTicks": DUR_MS * TICKS,
            "Bitrate": 1_600_000, "Size": size, "SupportsDirectPlay": True, "SupportsDirectStream": True,
            "MediaStreams": [
                {"Index": 0, "Type": "Video", "Codec": "h264", "Profile": "High", "Width": 1280, "Height": 720,
                 "BitDepth": 8, "RealFrameRate": 24, "VideoRange": "SDR", "BitRate": 1_400_000},
                {"Index": 1, "Type": "Audio", "Codec": "aac", "Channels": 2, "Language": "eng",
                 "DisplayTitle": "English - AAC - Stereo", "IsDefault": True},
                {"Index": 2, "Type": "Audio", "Codec": "aac", "Channels": 2, "Language": "ger",
                 "DisplayTitle": "Deutsch - AAC - Stereo"},
                {"Index": 3, "Type": "Subtitle", "Codec": "subrip", "Language": "eng",
                 "DisplayTitle": "English - SRT", "IsExternal": True},
            ] + [{"Index": 4 + i, "Type": "Subtitle", "Codec": "subrip", "Language": lang,
                  "DisplayTitle": f"{lang} - SRT", "IsExternal": True} for i, lang in enumerate(DOWNLOADED)],
        }],
        "Trickplay": {SRC: {"320": {"Width": 320, "Height": 180, "TileWidth": 10, "TileHeight": 10,
                                    "ThumbnailCount": thumbs(), "Interval": 10_000}}},
    }


# languages "downloaded" through RemoteSearch (listed as extra external streams from then on)
DOWNLOADED = []
ISO2 = {"en": "eng", "de": "ger", "es": "spa", "fr": "fre"}

OS_RESULTS = [
    ("en", "Paper.Lanterns.2022.1080p.WEB.EN", 18234, True, False),
    ("en", "Paper.Lanterns.2022.SDH.EN", 6120, False, True),
    ("de", "Paper.Lanterns.2022.German.WEB", 4410, False, False),
    ("es", "Paper.Lanterns.2022.ES", 2988, False, False),
    ("fr", "Paper.Lanterns.2022.FR.HDR", 1874, False, False),
]
# every other language (the search sheet's language list) finds one release; Thai none (the empty sheet)
for _c in "ita por dut swe nor dan fin pol cze hun gre tur rus ukr ara heb hin mal tam tel kan ben jpn kor chi vie ind".split():
    ISO2[_c] = _c
    OS_RESULTS.append((_c, f"Paper.Lanterns.2022.{_c.upper()}.WEB", 1200, False, False))


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stderr.write("%s %s\n" % (self.command, self.path[:160]))

    def send(self, code, body=b"", ctype="application/json"):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def js(self, obj):
        self.send(200, json.dumps(obj).encode())

    def file(self, path, ctype):
        size = os.path.getsize(path)
        rng = self.headers.get("Range")
        start, end = 0, size - 1
        code = 200
        if rng:
            m = re.match(r"bytes=(\d*)-(\d*)", rng)
            if m:
                if m.group(1):
                    start = int(m.group(1))
                    if m.group(2):
                        end = min(int(m.group(2)), size - 1)
                else:
                    start = size - int(m.group(2))
                code = 206
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        if code == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        if self.command == "HEAD":
            return
        with open(path, "rb") as f:
            f.seek(start)
            left = end - start + 1
            try:
                while left > 0:
                    chunk = f.read(min(256 * 1024, left))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    left -= len(chunk)
            except (BrokenPipeError, ConnectionResetError):
                pass

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        u = urlparse(self.path)
        p = u.path
        if re.match(r"^/Users/[^/]+/Items/[^/]+$", p):
            return self.js(item(p.rsplit("/", 1)[1]))
        if p.startswith("/MediaSegments/"):
            return self.js({"Items": []})
        if p.startswith("/Shows/"):
            return self.js({"Items": [], "TotalRecordCount": 0})
        m = re.match(r"^/Videos/[^/]+/stream", p)
        if m:
            return self.file(MOVIE, "video/mp4")
        m = re.match(r"^/Videos/[^/]+/Trickplay/(\d+)/(\d+)\.jpg$", p)
        if m:
            f = os.path.join(FILM, "trickplay", m.group(1), m.group(2) + ".jpg")
            return self.file(f, "image/jpeg") if os.path.exists(f) else self.send(404)
        if re.match(r"^/Videos/.+/Subtitles/.+", p):
            return self.send(200, srt(), "application/x-subrip")
        # the server's subtitle search (RemoteSearch, as the OpenSubtitles plugin answers)
        m = re.match(r"^/Items/[^/]+/RemoteSearch/Subtitles/([a-z]{3})$", p)
        if m:
            return self.js([{"Id": f"open-subtitles-{7000 + i}", "ThreeLetterISOLanguageName": ISO2[lang],
                             "Name": rel, "Format": "srt", "ProviderName": "Open Subtitles", "Author": "lanternkeeper",
                             "DownloadCount": dl, "IsHashMatch": match, "HearingImpaired": hi, "FrameRate": 24.0}
                            for i, (lang, rel, dl, match, hi) in enumerate(OS_RESULTS) if ISO2[lang] == m.group(1)])
        return self.send(404, b"{}")

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n:
            self.rfile.read(n)
        p = urlparse(self.path).path
        if p.startswith("/Sessions/Playing"):
            return self.send(204)
        m = re.match(r"^/Items/[^/]+/RemoteSearch/Subtitles/open-subtitles-(\d+)$", p)
        if m:
            i = int(m.group(1)) - 7000
            if 0 <= i < len(OS_RESULTS):
                DOWNLOADED.append(ISO2[OS_RESULTS[i][0]])
                return self.send(204)
        return self.send(404, b"{}")


if __name__ == "__main__":
    print(f"fake Jellyfin on :{PORT}, film {FILM}", flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
