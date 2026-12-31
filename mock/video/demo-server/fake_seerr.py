#!/usr/bin/env python3
"""
Tiny fake Seerr (Jellyseerr / Overseerr) server, to try LumenPlay's Requests by hand: searching,
seasons, 4K, states, cancelling, quota and permission errors. Every title is invented, nothing is
stored or downloaded, and it talks to nobody.

    python3 fake_seerr.py [--port 5516] [--host 127.0.0.1]

--host 0.0.0.0 lets a TV on your network reach it (Settings → Servers → Requests → <this Mac>:5516).
Sign in:  API key "demo-key" · email "alex@example.com" + password "demo" · Jellyfin name "alex" + "demo".
Users:    Admin (1), Alex (2, may request, also in 4K), Kim (3, may not request).
Like the real server (v3.5): session cookie SameSite=Lax, no CORS headers.
Special:  "Broken Lift" always answers 500; the 5th movie request in a run is over the quota.
"""
import argparse
import json
import re
import secrets
import threading
import time
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

KEY = "demo-key"
MOVIE_QUOTA = 4
USERS = {
    1: {"id": 1, "displayName": "Admin", "permissions": 2},
    2: {"id": 2, "displayName": "Alex", "permissions": 32 | 1024},
    3: {"id": 3, "displayName": "Kim", "permissions": 0},
}
# id → (title, year, overview, season episode counts; None = a movie)
TITLES = {
    ("movie", 995001): ("Glass Harbor", 2025, "A harbor pilot hears a distress call in her own voice.", None),
    ("movie", 995003): ("The Paper Tiger Club", 2023, "Four shy accountants start a self-defence class.", None),
    ("movie", 995004): ("Night Tram", 2024, "The last tram gains one passenger at every stop.", None),
    ("movie", 995006): ("Lantern Coast", 2022, "Two cousins row from light to light.", None),
    ("movie", 995007): ("The Violet Hour", 2021, "A piano tuner and a night nurse share one apartment.", None),
    ("movie", 995009): ("Broken Lift", 2020, "Requests for this one always fail.", None),
    ("tv", 995002): ("North of Winter", 2023, "A ferry family keeps an ice road open.", [8, 8, 6]),
    ("tv", 995005): ("Signal Ridge", 2024, "A relay station forwards messages between two towns.", [10, 10, 8, 8]),
}
PENDING, APPROVED, DECLINED = 1, 2, 3
lock = threading.Lock()
sessions = {}  # cookie → user id
quick = {}     # secret → polls so far
requests = []  # {"id", "status", "type", "tmdbId", "is4k", "seasons", "user", "at"}
media = {("tv", 995002): {"status": 4, "status4k": 1, "seasons": {1: 5}}}


def add(kind, tmdb, user, seasons=(), is4k=False, status=PENDING):
    r = {"id": len(requests) + 1 if not requests else requests[-1]["id"] + 1, "status": status, "type": kind, "tmdbId": tmdb,
         "is4k": is4k, "seasons": list(seasons), "user": user, "at": time.time()}
    requests.append(r)
    m = media.setdefault((kind, tmdb), {"status": 1, "status4k": 1, "seasons": {}})
    if status in (PENDING, APPROVED):
        f = "status4k" if is4k else "status"
        if m[f] == 1:
            m[f] = 2 if status == PENDING else 3
        if not is4k:
            for s in seasons:
                m["seasons"].setdefault(s, 2 if status == PENDING else 3)
    return r


add("movie", 995007, 2, status=DECLINED)
add("movie", 995006, 2, status=APPROVED)


def request_json(r):
    m = media.get((r["type"], r["tmdbId"]), {})
    return {"id": r["id"], "status": r["status"], "type": r["type"], "is4k": r["is4k"], "requestedBy": USERS[r["user"]],
            "seasons": [{"seasonNumber": s, "status": r["status"]} for s in r["seasons"]],
            "media": {"tmdbId": r["tmdbId"], "mediaType": r["type"], "status": m.get("status", 1), "status4k": m.get("status4k", 1)}}


def info(kind, tmdb):
    m = media.get((kind, tmdb))
    if not m:
        return None
    return {"tmdbId": tmdb, "mediaType": kind, "status": m["status"], "status4k": m["status4k"],
            "seasons": [{"seasonNumber": n, "status": s, "status4k": 1} for n, s in m["seasons"].items()],
            "requests": [request_json(r) for r in requests if (r["type"], r["tmdbId"]) == (kind, tmdb)]}


def result(kind, tmdb):
    title, year, overview, _ = TITLES[kind, tmdb]
    d = {"id": tmdb, "mediaType": kind, "overview": overview, "voteAverage": 7.4, "mediaInfo": info(kind, tmdb)}
    d.update({"title": title, "releaseDate": f"{year}-03-01"} if kind == "movie" else {"name": title, "firstAirDate": f"{year}-03-01"})
    return d


def details(kind, tmdb):
    seasons = TITLES[kind, tmdb][3]
    d = result(kind, tmdb)
    d.update({"genres": [{"id": 1, "name": "Drama"}], "externalIds": {}, "credits": {"cast": [
        {"id": 1, "name": "Mara Ellison", "character": "Wren"}, {"id": 2, "name": "Theo Vance", "character": "Captain Hale"}], "crew": []}})
    if kind == "movie":
        d["runtime"] = 104
    else:
        d["episodeRunTime"] = [48]
        d["seasons"] = [{"seasonNumber": i + 1, "name": f"Season {i + 1}", "episodeCount": n, "airDate": f"{TITLES[kind, tmdb][1] + i}-03-01"} for i, n in enumerate(seasons)]
    return d


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_):
        pass  # (never prints a key, a cookie or a password)

    def say(self, code, body=None, cookie=None):
        print(self.command, urlparse(self.path).path, code, flush=True)
        data = b"" if body is None else json.dumps(body).encode()
        self.send_response(code)
        if cookie:
            self.send_header("Set-Cookie", f"connect.sid={cookie}; Path=/; HttpOnly; SameSite=Lax")
        if code != 204:
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def user(self):
        if self.headers.get("X-API-Key") == KEY:
            return USERS.get(int(self.headers.get("X-API-User") or 1))
        c = SimpleCookie(self.headers.get("Cookie") or "").get("connect.sid")
        return USERS.get(sessions.get(c.value)) if c else None

    def sign_in(self, uid):
        sid = secrets.token_urlsafe(24)
        sessions[sid] = uid
        self.say(200, USERS[uid], sid)

    def handle_any(self):
        n = int(self.headers.get("Content-Length") or 0)
        try:
            body = json.loads(self.rfile.read(n) or b"{}")
        except ValueError:
            body = {}
        u = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        if not u.path.startswith("/api/v1/"):
            return self.say(404, {"message": "Not found"})
        with lock:
            self.route(self.command, u.path[len("/api/v1"):], q, body)

    do_GET = do_POST = do_DELETE = handle_any

    def route(self, method, path, q, body):
        if path == "/status":
            return self.say(200, {"version": "3.5.2", "commitTag": "fake"})
        if path == "/settings/public":
            return self.say(200, {"initialized": True, "applicationTitle": "Movie Night", "mediaServerType": 2, "mediaServerLogin": True, "localLogin": True,
                                  "movie4kEnabled": True, "series4kEnabled": False, "partialRequestsEnabled": True, "enableSpecialEpisodes": False,
                                  "jellyfinServerName": "Media Room"})
        if path == "/auth/local":
            return self.sign_in(2) if (body.get("email"), body.get("password")) == ("alex@example.com", "demo") else self.say(403, {"message": "Access denied."})
        if path == "/auth/jellyfin":
            return self.sign_in(2) if (body.get("username"), body.get("password")) == ("alex", "demo") else self.say(401, {"message": "INVALID_CREDENTIALS"})
        if path == "/auth/jellyfin/quickconnect/initiate":
            secret = secrets.token_hex(8)
            quick[secret] = 0
            return self.say(200, {"code": "123456", "secret": secret})
        if path == "/auth/jellyfin/quickconnect/check":
            if q.get("secret") not in quick:
                return self.say(404, {"message": "Quick Connect session not found or expired"})
            quick[q["secret"]] += 1
            return self.say(200, {"authenticated": quick[q["secret"]] > 1})
        if path == "/auth/jellyfin/quickconnect/authenticate":
            return self.sign_in(2) if quick.pop(body.get("secret"), 0) > 1 else self.say(403, {"message": "Access denied."})
        me = self.user()
        if not me:
            return self.say(403, {"error": "You do not have permission to access this endpoint"})
        page = {"page": 1, "totalPages": 1}
        if path == "/auth/me":
            return self.say(200, me)
        if path == "/auth/logout":
            c = SimpleCookie(self.headers.get("Cookie") or "").get("connect.sid")
            if c:
                sessions.pop(c.value, None)
            return self.say(200, {"status": "ok"})
        if path == "/user":
            if not me["permissions"] & 2:
                return self.say(403, {"error": "You do not have permission to access this endpoint"})
            return self.say(200, {"pageInfo": {"pages": 1, "page": 1, "results": len(USERS)}, "results": list(USERS.values())})
        if path == "/search":
            text = q.get("query", "").lower()
            return self.say(200, {**page, "results": [result(*k) for k, t in TITLES.items() if text in t[0].lower()]})
        if path == "/discover/trending":
            return self.say(200, {**page, "results": [result(*k) for k in TITLES]})
        m = re.fullmatch(r"/(movie|tv)/(\d+)", path)
        if m:
            k = (m[1], int(m[2]))
            return self.say(200, details(*k)) if k in TITLES else self.say(500, {"message": "Unable to retrieve title."})
        m = re.fullmatch(r"/user/(\d+)/quota", path)
        if m:
            used = self.used(int(m[1]))
            return self.say(200, {"movie": {"limit": MOVIE_QUOTA, "days": 7, "used": used, "remaining": max(0, MOVIE_QUOTA - used), "restricted": used >= MOVIE_QUOTA},
                                  "tv": {"used": 0, "restricted": False}})
        if path == "/request" and method == "GET":
            mine = [r for r in reversed(requests) if not q.get("requestedBy") or r["user"] == int(q["requestedBy"])]
            return self.say(200, {"pageInfo": {"pages": 1, "page": 1, "results": len(mine)}, "results": [request_json(r) for r in mine]})
        if path == "/request" and method == "POST":
            return self.create(me, body)
        m = re.fullmatch(r"/request/(\d+)", path)
        if m and method == "DELETE":
            return self.cancel(me, int(m[1]))
        self.say(404, {"message": "Not found"})

    def used(self, uid):
        return sum(1 for r in requests if r["user"] == uid and r["type"] == "movie" and r["status"] != DECLINED)

    def create(self, me, body):
        time.sleep(0.4)
        kind, tmdb, is4k = body.get("mediaType"), body.get("mediaId"), bool(body.get("is4k"))
        if (kind, tmdb) not in TITLES:
            return self.say(500, {"message": "Unable to retrieve title."})
        if tmdb == 995009:
            return self.say(500, {"message": "Something went wrong."})
        if not me["permissions"] & (2 | 32) or (is4k and not me["permissions"] & (2 | 1024)):
            return self.say(403, {"message": f"You do not have permission to make {'4K ' if is4k else ''}{'movie' if kind == 'movie' else 'series'} requests."})
        if kind == "movie" and self.used(me["id"]) >= MOVIE_QUOTA:
            return self.say(403, {"message": "Movie Quota exceeded."})
        m = media.get((kind, tmdb), {"status": 1, "status4k": 1, "seasons": {}})
        seasons = []
        if kind == "movie":
            if m["status4k" if is4k else "status"] > 1:
                return self.say(409, {"message": "Request for this media already exists."})
        else:
            wanted = body.get("seasons")
            every = range(1, len(TITLES[kind, tmdb][3]) + 1)
            seasons = [s for s in (every if wanted == "all" else wanted or []) if s in every and s not in m["seasons"]]
            if not seasons:
                return self.say(202, {"message": "No seasons available to request"})
        self.say(201, request_json(add(kind, tmdb, me["id"], seasons, is4k)))

    def cancel(self, me, rid):
        r = next((x for x in requests if x["id"] == rid), None)
        if not r:
            return self.say(404, {"message": "Request not found."})
        if not me["permissions"] & 2 and (r["user"] != me["id"] or r["status"] != PENDING):
            return self.say(401, {"message": "You do not have permission to delete this request."})
        requests.remove(r)
        k = (r["type"], r["tmdbId"])
        m, f = media[k], "status4k" if r["is4k"] else "status"
        for s in r["seasons"]:
            if m["seasons"].get(s) in (2, 3):
                del m["seasons"][s]
        if not any((x["type"], x["tmdbId"]) == k and x["is4k"] == r["is4k"] and x["status"] != DECLINED for x in requests) and m[f] in (2, 3):
            m[f] = 1
        self.say(204)


if __name__ == "__main__":
    a = argparse.ArgumentParser(description="Fake Seerr server for trying LumenPlay's Requests")
    a.add_argument("--port", type=int, default=5516)
    a.add_argument("--host", default="127.0.0.1")
    o = a.parse_args()
    print(f"fake Seerr on http://{o.host}:{o.port} (API key: {KEY})", flush=True)
    ThreadingHTTPServer((o.host, o.port), Handler).serve_forever()
