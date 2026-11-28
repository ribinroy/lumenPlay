# LumenPlay for LG and Samsung TVs

One web app (`web/`) packaged twice: `lg-webos/` (LG webOS `.ipk`) and `samsung-tizen/`
(Samsung Tizen `.wgt`). Both TVs run web apps in their own Chromium-based runtime, so one
codebase covers both. The per-TV differences live in `web/src/platform.ts` (Back key, media
keys, exit) and `web/src/engine.ts` (player: `<video>` on LG, Samsung's native **AVPlay** on
Tizen, whose `<video>` handles MKV / multi-audio files poorly).

```
tv/
├── web/             the app: TypeScript, no framework, Vite → one classic script + CSS (~60 KB)
│   ├── src/api/     Plex (PIN, read-only) · Jellyfin / Emby (Quick Connect / password, progress sync)
│   ├── src/library.ts   merged Home rows, de-duplicated by IMDb / TMDb / TVDb ids
│   ├── src/screens/     first run · Home · player · Settings
│   ├── src/engine.ts    playback: HTML5 <video> (LG, browsers) / AVPlay (Samsung)
│   └── test/        vitest (parsers, merge, focus, keys, store)
├── lg-webos/        appinfo.json + icons
├── samsung-tizen/   config.xml + icon
└── scripts/package.mjs   stages tv/build/<tv>/ and calls the TV's CLI when installed
```

## Why this layout (and not `android/ lg/ samsung/`)

- The Android app stays at the repo root (`app/`, `core/`): moving it would churn CI, Gradle
  paths and docs, and break another agent's work in flight, for no gain.
- LG and Samsung would be two copies of the same web app. One `web/` app + two thin manifest
  folders keeps a single codebase, with a folder per TV only for what really differs.
- Route: **TypeScript port of the core logic** (CLAUDE.md "route 2"). Kotlin Multiplatform
  `:core` → JS would mean refactoring the Android core (OkHttp → Ktor, DataStore…) first, a
  risk to the shipping app; the TV app needs only a slice of it (sign-in, Home rows, playback,
  progress). The parsers mirror `:core` and are unit-tested against the same field names.

## Run it

```bash
cd tv/web
npm install
npm run dev            # http://localhost:5173/?demo — fictional titles, arrow keys + Enter + Esc
npm test               # unit tests
npm run build          # dist/: index.html + app.js + style.css + fonts
```

Preview options (demo only): `?demo&screen=welcome` (first run), `?demo&keys=down,right,ok`
(replays remote keys), `?still` (no transitions, for screenshots).

## Package and install

**LG (webOS 5+, 2020 TVs on):**
1. `npm i -g @webos-tools/cli` (LG's `ares-*` tools).
2. On the TV: install **Developer Mode** from the LG Content Store, sign in with an LG developer
   account, turn on Dev Mode + Key Server (the session lasts ~50 h, then renew in the app).
3. `ares-setup-device` (add the TV's IP, passphrase from the Dev Mode app).
4. `cd tv/web && npm run package:webos` → `tv/build/com.ribin.lumenplay_0.1.0_all.ipk`
5. `ares-install -d <tv> tv/build/com.ribin.lumenplay_0.1.0_all.ipk && ares-launch -d <tv> com.ribin.lumenplay`

**Samsung (Tizen 5+, 2019 TVs on):**
1. Install Tizen Studio + the TV extensions; in the Certificate Manager create a **Samsung**
   certificate profile (author + distributor; the distributor certificate must include the TV's
   DUID) named `LumenPlay` (or set `TIZEN_PROFILE`).
2. On the TV: Apps → type `12345` → Developer mode **On**, enter the Mac's IP, restart the TV.
3. `sdb connect <tv-ip>`
4. `cd tv/web && npm run package:tizen` → `tv/build/tizen/LumenPlay.wgt`
5. `tizen install -n LumenPlay.wgt -t <tv>` and launch it from Apps.

## What works

- First run: Plex (code at plex.tv/link) · Jellyfin (address → Quick Connect code) · Emby
  (address + user + password, password never stored) — the same three cards as Android.
- Home: hero details following focus; Continue Watching (all servers, most recent first, one
  card per title), Up Next, Recently Added, Movies; server badges and progress bars.
- Player: the TV's own pipeline — `<video>` on LG, AVPlay on Samsung (the Tizen package loads
  `$WEBAPIS/webapis/webapis.js`; the page turns transparent over AVPlay's video plane) — HEVC /
  HDR / Dolby audio decoded by the TV.
  Direct play first; if the TV can't open the file, the server's HLS transcode. Resume, ±10 s
  seek that speeds up while the key is held (one real seek on release), play / pause / stop /
  FF / RW keys, backdrop while loading.
- Progress / watched sync to Jellyfin and Emby (Settings toggle, default on). **Plex stays
  read-only**, like the Android app.
- Settings: servers (sign out with a confirm press, add another), sync toggle, about.

## Known gaps (next steps)

- Not run on a real TV yet — needs the LG / Samsung developer setup above. Expect to tune:
  MKV and audio-track support vary by TV model/year; HLS fallback covers files the TV can't open.
- No audio / subtitle track picker or subtitles yet (the TV's `<video>` exposes
  `audioTracks` / `textTracks` unevenly; Jellyfin can burn in or serve WebVTT).
- No search, library grids, details page, or LumenTV-style screensaver.
- Tokens are in the app's web storage (no Keystore on TV web runtimes); the packaged app's
  origin is private to it.
- Image and stream URLs carry the token in the query (`<img>` / `<video>` can't send headers).
- CORS: Jellyfin / Emby / Plex servers and plex.tv answer cross-origin requests from the
  packaged app (file:// origin); a reverse proxy in front of a server must pass CORS headers.
