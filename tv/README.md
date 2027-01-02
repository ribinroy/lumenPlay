# LumenPlay for LG and Samsung TVs

One web app (`web/`) packaged twice: `lg-webos/` (LG webOS `.ipk`) and `samsung-tizen/`
(Samsung Tizen `.wgt`). Both TVs run web apps in their own Chromium-based runtime, so one
codebase covers both. The per-TV differences live in `web/src/platform.ts` (Back key, media
keys, exit) and `web/src/engine.ts` (player: `<video>` on LG, Samsung's native **AVPlay** on
Tizen, whose `<video>` handles MKV / multi-audio files poorly).

```
tv/
├── web/             the app: TypeScript, no framework, Vite → one classic script + CSS (~60 KB)
│   ├── src/api/     Plex (PIN) · Jellyfin / Emby (Quick Connect / password) · progress sync
│   ├── src/library.ts   merged Home rows, de-duplicated by IMDb / TMDb / TVDb ids
│   ├── src/homeLoad.ts  loads the enabled Home rows from every server, a few rows ahead at a time
│   ├── src/signIn.ts    the sign-in flows (Plex PIN, Quick Connect, password, Emby) — no DOM
│   ├── src/screens/     first run · Home · player · Settings
│   ├── src/engine.ts    playback: HTML5 <video> (LG, browsers) / AVPlay (Samsung)
│   └── test/        vitest (parsers, merge, focus, keys, store, prefs, Home rows, updates, idle)
├── lg-webos/        appinfo.json + icons
├── samsung-tizen/   config.xml + icon
└── scripts/package.mjs   stages tv/build/<tv>/, builds the .ipk (scripts/ipk.mjs) / calls the Tizen CLI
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
VITE_TARGET=browser npm run build   # the browser version (Docker image), see below
VITE_TARGET=browser VITE_DEMO=1 npm run build   # the public website (GitHub Pages): with ?demo
```

### The demo is only on the website

`?demo` (fictional servers, titles, art) is in the GitHub Pages build, the dev server and the tests. The LG and
Samsung packages and the Docker image are built without `VITE_DEMO`: no demo code, art or words in
them, and `?demo` in the address does nothing. To preview a build with it, set `VITE_DEMO=1`.

- Demo code and words go in a file whose name starts with `demo` (`src/**/demo*.ts`); nothing else has
  to be listed. Other code calls it behind `app.demo`, or `DEMO_BUILD` (`src/buildTarget.ts`) where
  there is no `app`. Without `VITE_DEMO` both are the constant false, and the build fails, naming the
  file, if a demo module is still reached (`demoOut` in `vite.config.ts`).
- `scripts/check-demo.mjs out|in <file or folder>` looks inside finished packages (.apk, .ipk, .wgt, a
  folder) for words of the demo: CI, the release, the Docker build and `package.mjs` run it. New demo
  data: add one of its words to `MARKERS` there.
- Android: the demo is in `src/debug` of `data`, `video` and `phone`, its empty counterparts in their `src/release`.

Preview options (demo only): `?demo&screen=welcome` (first run), `?demo&keys=down,right,ok`
(replays remote keys), `?still` (no transitions, for screenshots), `?nointro` (no launch intro;
`?introt=0.8` freezes it at 0.8 s), `?demo&screen=player&title=paper-lanterns`
(the player on a demo title: chapters, previews and a fictional server subtitle search in every language but Thai, which finds nothing). A show
plays an episode with recap / intro / credits markers and a next episode:
`title=northern-static` (its episode in progress, on Up Next), `title=northern-static:s1e2` (that one),
`title=northern-static:s1e2@3022` (from 50:22, the credits: Up Next),
`?demo&rows=continue,collections,watchlist,favourites,lib:jellyfin:demo-jellyfin:jm,genre:Mystery` (a Home row
set, the built-in rows not listed off; nothing is stored).
Live TV: `?demo&screen=live` (channels), `?demo&screen=live&view=guide`, `?demo&screen=liveplayer&channel=2`
(made-up channels and guide; nothing streams), `?demo&rows=on_now` (Home's "On now" row).
Music (`src/music/`, `src/screens/music.ts`): the music libraries of Plex, Jellyfin and Emby in one tab, which
shows once a server has any; never in Kids. One player for the whole app (`player.ts`), its bar under every page,
Now playing at `#/music/playing`. The queue is kept over a reload. Hearts are the server's own favorites: Plex has
none for music, so there the heart is shown disabled. An album on two servers is shown once and its songs carry both
copies (`twins.ts`). Lyrics come from the servers only.

Folders (`src/music/folders.ts` the rules, `folder.ts` the pages; `#/music/folders`, `#/music/folder/…`): the same
music as it lies on each server, nothing merged. Jellyfin / Emby: `Items?ParentId=…` of the music library, not
recursive. An album there is named by its tags and has its subfolders' songs as its own, so names and missing
subfolders come from the paths. Plex: `/library/sections/{id}/folder` (after python-plexapi; only run against fakes).
Up to 5,000 entries of a folder are read, 500 at a time. Play and Shuffle take up to 1,000 songs from a folder and
everything under it. Shared cases: `spec/cases/music-folders.json`.

Theme music (Settings → Display, on by default; demo titles have none, as on Android):
`?demo&theme=<audio url>` turns it on and gives every demo title that theme (Home's focused card
after 1 s, Details after 0.9 s; it waits for a first key / click, as browsers require).

Kids (PIN 1234): `?demo&kids=12` (watching, up to 12), `?demo&kids=12&kidsoff` (set up, not
watching), `&unrated` (titles without a rating too), `&screen=who` ("Who's watching?"),
`&screen=settings&section=kids`.

No build embeds an API key: subtitle search goes through the user's own server
(`src/serverSubtitles.ts`).

## Package and install

**LG (webOS 5+, 2020 TVs on):**
1. `npm i -g @webos-tools/cli` (LG's `ares-*` tools, to install on the TV; the `.ipk` itself is built by
   `tv/scripts/ipk.mjs`, no LG tool needed).
2. On the TV: install **Developer Mode** from the LG Content Store, sign in with an LG developer
   account, turn on Dev Mode + Key Server (the session lasts ~50 h, then renew in the app).
3. `ares-setup-device` (add the TV's IP, passphrase from the Dev Mode app).
4. `cd tv/web && npm run package:webos` → `tv/build/com.ribin.lumenplay_<version>_all.ipk` (built by
   `tv/scripts/ipk.mjs`, the same layout as LG's `ares-package` but without its JS re-minification; the version
   is the latest release tag `vX.Y.Z`, as for the Android app: `vite.config.ts` reads it, and the packaging
   script writes it into `appinfo.json` / `config.xml`; `tv/web/package.json`'s is only the fallback without git)
5. `ares-install -d <tv> tv/build/com.ribin.lumenplay_<version>_all.ipk && ares-launch -d <tv> com.ribin.lumenplay`

**Samsung (Tizen 5+, 2019 TVs on):**
1. Install Tizen Studio + the TV extensions; in the Certificate Manager create a **Samsung**
   certificate profile (author + distributor; the distributor certificate must include the TV's
   DUID) named `LumenPlay` (or set `TIZEN_PROFILE`).
2. On the TV: Apps → type `12345` → Developer mode **On**, enter the Mac's IP, restart the TV.
3. `sdb connect <tv-ip>`
4. `cd tv/web && npm run package:tizen` → `tv/build/tizen/LumenPlay.wgt`
5. `tizen install -n LumenPlay.wgt -t <tv>` and launch it from Apps.

## What works

The screens follow the Android app's layout (its 960×540 dp canvas at exactly 2×, LumenColors,
Manrope, the same copy and focus behaviour). `?demo` carries the Android demo catalogue and its
generated artwork, so web and Android screenshots compare one to one.

- First run: Welcome (poster wall, Plex / Jellyfin / Emby cards that highlight in place), then the
  Plex + Jellyfin code panes side by side — Plex PIN at plex.tv/link, Jellyfin Quick Connect on a
  server found on the network (server chip → found servers or a typed address); Emby: address +
  user + password sheet (password never stored).
- Home: header (logo · top nav · status), details block following the focused card, left-anchored
  carousels (Continue Watching: movies and episodes in progress from all servers, then the next episode of
  each show; Settings → Home → Next episodes in Continue Watching off: those of shows in an Up Next row; Recently Added, Movies, Shows), per-row focus
  memory, 1.1× card zoom with a white rim, source-mark stacks, NEW tags, ambient colour.
  Android's optional rows too: **Collections** (Plex collections + Jellyfin / Emby box sets, same
  name = one card; OK opens the collection), **Watchlist** (plex.tv, read-only; titles in no library
  say "Not in your libraries" and only open), **Favourites** (Jellyfin / Emby), a **row per library**
  and **genre rows** (every movie + show library). Rows load lazily: the first rows paint while later
  ones load, and rows far below the focused one get their artwork when focus nears.
- Details: backdrop, set title, meta + chips, Resume / Play from start, "⋯ More" (Identify…,
  Refresh metadata, Unmatch — see below), version picker (every copy Home knows), episodes row (with the
  **missing and upcoming episodes** Jellyfin / Emby know about, greyed out: "Not on your server" / "Airs 14 Jan"; OK
  shows their overview, nothing plays or counts them; Settings → Display → Show missing episodes;
  `src/missingEpisodes.ts`), cast & crew, **Extras** (behind the scenes, deleted
  scenes, interviews, further trailers: `src/extras.ts`), then **More like this**
  (movies / shows: Plex `/library/metadata/{id}/similar` + Jellyfin / Emby `/Items/{id}/Similar`
  from every server that has the title, merged across servers, loaded after the page, hidden when
  empty; `src/similar.ts`). OK on a card opens it (Back returns to that card); the
  remote's Play key plays at once.
- Requests (`src/requests/`, `screens/requestTitle.ts`, `screens/requests.ts`; Android `core/requests`): a Seerr /
  Jellyseerr / Overseerr server, connected in Settings → Servers. Its titles are media items of a pseudo server
  (`REQUEST_SERVER`), so cards and rows are the usual ones; `detailsScreen` sends them to the request page. The rules
  and texts are shared with Android (spec/cases/requests.json). LG / Samsung sign in with the API key + a user (a
  `file://` app can't keep the SameSite session cookie); browsers with an account, on LumenPlay's own address only (no
  CORS), see the main README → Requests. Demo: `?demo&screen=requests`, `&title=tv:995002` for a title,
  `&requests=0` for none connected. By hand: `python3 mock/video/demo-server/fake_seerr.py --port 5516`.
- Player: the TV's own pipeline — `<video>` on LG, AVPlay on Samsung (the Tizen package loads
  `$WEBAPIS/webapis/webapis.js`; the page turns transparent over AVPlay's video plane) — HEVC /
  HDR / Dolby audio decoded by the TV. Direct play first; if the TV can't open the file, the
  server's HLS transcode. Android's control panel: scrubber, times, audio / subtitle / sleep / speed chips,
  −10 · play / pause · +30, "Playing from …"; Audio | Subtitles picker and the sleep timer. `<video>`
  never exposes the subtitles inside an MKV / MP4, so on LG and in browsers the picker lists the
  server's subtitle streams (src/serverSubtitles.ts): text ones are fetched (Jellyfin / Emby:
  `/Videos/{id}/{source}/Subtitles/{index}/0/Stream.vtt`, any text stream; Plex: external files via
  `/library/streams/{id}`) and drawn by the app; picture formats (PGS / VobSub) and Plex's text
  streams inside the file are burned in by a server conversion (picked mid-film: it reopens there).
  Samsung AVPlay keeps the file's own tracks.
- Playback speed (`src/playbackSpeed.ts`, `src/screens/playerSpeed.ts`): 0.75× – 2×, pitch kept, for
  this title and the show's next episodes, in browsers and the LG package (`playbackRate` +
  `preservesPitch`). LG's app specification says speeds other than 1.0 are not supported, but a
  webOS 6 TV plays them up to 1080p (a ~2 s pause at each change). 4K freezes there, so 4K gets no
  chip, and any video that stands still for 6 s at another speed goes back to 1×. Not on Samsung:
  AVPlay's `setSpeed` takes only whole trick-play factors (2, 4, 8, 16). If a TV's pipeline plays
  on at 1× the player notices after a few seconds and takes the chip away. Trailers and Google
  Cast play at 1×.
- Player extras (as on Android): the scrubber split into chapters (Plex chapters, Jellyfin / Emby
  `Chapters` — Emby's non-"Chapter" markers skipped); a trick-play preview above the knob while
  seeking (or under the Magic Remote pointer) with the time and "Chapter 2 · Name" — Jellyfin
  tile sheets (CSS-cropped), Plex / Emby BIF (index + ranged windows of frames; a server or
  browser without Range: the whole file once, ≤ 8 MB), else chapter images. Subtitles → **Search
  online…** asks the server that owns the playing version (Plex's on-demand subtitles; Jellyfin /
  Emby RemoteSearch, which needs their OpenSubtitles plugin): results in your subtitle languages,
  or in another one picked from the language button in the sheet's header (src/searchLanguages.ts:
  likely languages first; this title only, Settings stay as they are);
  the server downloads the pick and keeps it next to the video, and the new external stream is
  selected ("Subtitles saved on <server>"), drawn by the app (or burned in, like any server
  subtitle). Subtitle files earlier versions downloaded to the TV are still offered.
- Subtitle timing (as on Android): Subtitles → **Timing** shifts the subtitle shown by up to 30 s either
  way in 0.1 s steps (held: faster), in media time; each track keeps its own offset with the title's
  subtitle choice (`src/subtitleTiming.ts`, `src/screens/playerTiming.ts`). Cues the app draws and
  `<video>` text tracks are looked up at the shifted time; AVPlay's own tracks use
  `setSubtitlePosition` (not yet tried on a Samsung TV). A burned-in subtitle can't be shifted: the row
  says so.
- Skip intro / credits / recap and Up Next (as on Android): markers from Plex
  (`includeMarkers=1`), Jellyfin `/MediaSegments/{id}` (10.10+) and Emby's chapter `MarkerType`s.
  The "Skip intro" pill shows for the first 15 s of its marker (the whole marker with the OSD,
  above the control panel); OK skips to its end. Settings → Playback → Episodes: Skip intro /
  credits / recap & preview (show button · skip automatically, with a notice · off), Play next
  episode automatically, Next episode countdown. Up Next appears at the end credits (else
  countdown + 20 s before the end): still, title, "Playing in 8 s"; it then plays the next
  episode at its resume point (or from the start); Back cancels it. Next episode: Jellyfin /
  Emby `Shows/{id}/Episodes?StartItemId=…`, Plex the season's / show's children (GETs). Movies
  have none.
- Progress / watched sync to Plex (`/:/timeline`, scrobble at 90 %), Jellyfin and Emby (Settings
  toggle, default on; failed reports are logged, never shown), and Mark as watched / unwatched on
  every server that has the title.
- Settings (Android's sections, values in web storage): Servers (a tab per server: account,
  address, libraries, access badge, Show in LumenPlay, change server / sign out, Jellyfin's "Sign in a
  device" — approve another device's Quick Connect code; sync toggle),
  Home screen (switch rows on / off, hold OK to pick a row up and move it with ▲▼, Add row with the
  libraries and genres, live mini preview; Home follows it; Next episodes in Continue Watching, Up Next look-back, Include rewatches,
  Hide watched, Watched on any server counts as watched), Playback (direct play, conversion + its quality caps, skip
  lengths), Audio / Subtitles (preferred languages, subtitle mode and look on `<video>` text
  tracks), Display (ambient, backdrops, card size, clock + format, screensaver), Advanced (resets,
  diagnostics), About (Check for updates reads the latest GitHub release for a newer `.ipk` /
  `.wgt` — TV apps can't install themselves; credit with a QR code).
- "Who's watching?": everyone in Plex Home and the other Jellyfin / Emby users, one tile per person
  (`src/profileManager.ts`). Anything one person chose or did is stored under `profileKey(base)`
  (`src/profileScope.ts`): use it for new keys. Anything kept in
  memory per user is dropped in `Profiles.handOver` or on `onServersChanged`, and a write takes its APIs before
  it waits for anything. Demo: `?demo&people` (Mia's PIN is 1234).
- Kids profile (Settings → Kids; the face in the nav opens "Who's watching?"): every server API is
  wrapped in one place (`App.apiOf` → `src/kidsGate.ts`), an API method without a rule answers with
  a failure, and Details, collections, the player and casting check once more. The PIN is kept as a
  salted PBKDF2 hash; over plain http (no Web Crypto) it is computed in JS with fewer rounds.
  Requests are off in Kids at one place too (`RequestsHub`; Android `data/RequestsHub.kt`): it answers
  as if no server were connected and refuses every call; only Settings reads the saved connection.
  Clearing the browser's or TV app's storage removes Kids (and the sign-ins). Live TV doesn't exist in Kids
  (`liveTvBlocked` in `src/live/store.ts`): no tab, page, row or URL, and a channel that is on stops and gives
  its tuner back.
- Screensaver after the chosen idle time on Home: backdrops from the shown servers' Home rows,
  cross-fading every 12 s (no Ken Burns drift on TVs), title + year · genre, clock, weather from
  the network's location (ipapi.co + Open-Meteo, keyless, as on Android). Any key (swallowed),
  wheel or pointer move wakes it. `?demo&ss=5` starts it after 5 s.

- Movies / Shows: one poster grid over every library of the kind on every server (or one
  library chip), de-duplicated across servers, paged server-side and merged in sort order;
  Sort (Recently added · A–Z · Year · Rating · Last played) and Genre picker sheets; the details
  block follows the focused poster. Only the rows around the focused one are in the DOM.
- Search: the 6 × 6 on-screen keyboard (+ space · ⌫ · clear · the TV's own keyboard — no voice
  key, the TV web runtimes have no speech recogniser), recent searches, results across servers
  (Movies / Shows / Episodes / People); a person lists their titles. Number keys type too.
- Card long-press menu (Android's CardMenu): hold OK ≥ 450 ms (key-down / key-up timing, the
  TV's auto-repeat ignored) or a Magic Remote long click on a card — Home rails, Movies / Shows
  grids, Search results, Details' episode cards. Resume / Play · Play from start · Details ·
  Mark as watched / unwatched on Jellyfin / Emby (`POST` / `DELETE /Users/{uid}/PlayedItems/{id}`,
  then the rows refresh); Plex cards have no watched entry yet; Identify… · Refresh metadata ·
  Unmatch where allowed (an episode card acts on its show). A short press still opens Details (on
  key-up, as on Android). `?demo` changes the demo data only.
- Delete… (src/deletePlan.ts, src/api/deleteMedia.ts, src/mediaDelete.ts, src/ui/deleteSheet.ts —
  Android's core `delete/`, the same `spec/cases/delete.json`): admins only, per server; a sheet
  listing every server's copy (none ticked, non-deletable ones greyed with the reason), a confirm
  whose Delete must be held 2 s (remote OK, touch or mouse), per-server results. Deleted copies
  leave Home / grids / Search / Details at once. `?demo` fakes it (nothing is sent).
- Watch together (src/watchTogether — Android's core `watch/`, the same `spec/cases/watch-together.json`):
  Jellyfin SyncPlay, in one group with Jellyfin's own clients. Pure parts: messages (`protocol.ts`), server
  clock (`timeSync.ts`), drift (`drift.ts`: up to 50 ms is left alone, up to 600 ms by an 8 % speed change, more
  by a seek; Android with audio passthrough, Samsung and LG can't change speed that way and seek from 400 ms; the TVs' seeks land on the keyframe
  before the asked position, so they jump ahead of the group and hold the picture until it gets there) and the group's state
  (`session.ts`). `hub.ts` owns the group: connection, rejoining after a drop, leaving with the player / app.
  Offered only where the user's `SyncPlayAccess` allows (join-only: only with a group open). Plex has no public
  API for its Watch Together and Emby has nothing compatible, so neither is offered.
  - In a group the user's speed is 1× and its chip dimmed (`screens/playerSpeed.ts` `inGroup`); the group's own
    corrections go through `trim` and never show there. Auto-skip becomes the button. Subtitle timing stays local.
  - A speed change that itself throws the position back (some Android devices) is learnt and made up for; one
    that doesn't help twice rests for five minutes.
  - Kids: the hub asks `blocked()` before every step, so while Kids is on nothing is offered, asked for, joined or
    kept; switching to Kids leaves the group, leaving Kids doesn't go back in.
  - A browser WebSocket can't send headers, so web, LG and Samsung pass the token as `/socket?ApiKey=…`, as
    Jellyfin's own web client does: **a reverse proxy that logs full addresses logs it**. The app never logs it.
    Android sends it in the `Authorization` header.
  - `?demo` shows a made-up group; `?demo&together=1` has it open at start (Android: `--ez demo_together true`).
- Live TV (`src/live/*`, `src/screens/live.ts`, `livePlayer.ts` — Android's core `livetv/`, the same
  `spec/cases/live-guide.json` and `live-tuner.json`): only when a Jellyfin / Emby server gives this user Live TV
  and has channels. The guide is read in windows of a few channels × hours, only the rows and cells near the
  screen are in the DOM. A channel always plays as the server's HLS (opened by `PlaybackInfo` with
  `AutoOpenLiveStream`); `LiveTuner` holds at most one stream and closes each exactly once — Back, Home, channel
  change, error, sleep timer, background, page closed (`LiveStreams/Close` with keepalive). Session reports
  always say "paused": then the server itself ends the stream about a minute after an app was killed. CH keys:
  Samsung ChannelUp / ChannelDown / PreviousChannel, LG Page Up / Page Down.
- Identify / Fix Match (src/api/match.ts, plexMatch.ts, jellyfinMatch.ts, src/matchPlan.ts,
  src/identify.ts, src/ui/identifySheet.ts — Android's MatchPlanner, the same
  `spec/cases/identify.json`): a sheet with the search field ("Title (Year)", or a pasted IMDb /
  TMDb / TVDb id or link) and the candidates (poster, year · source · id, overview) from the lead
  server (Jellyfin / Emby when there is one: its results carry ids); confirm → the action runs on
  **every server that has the title** — the chosen result on its own server, the others look it up
  by its ids — with one result row per server ("Plex ✓ · Jellyfin ✗ · Your Jellyfin user isn't an
  administrator."). Then the Movies / Shows / Search caches are dropped and Home / Details load
  again, so the copies merge. Shown only where the user may: Jellyfin / Emby administrators
  (`Policy.IsAdministrator`), the Plex owner (`GET /:/prefs`), asked once per session. Plex:
  `GET …/matches` · `PUT …/match|refresh|unmatch`; Jellyfin / Emby: `POST /Items/RemoteSearch/
  Movie|Series` · `…/Apply/{id}` · `/Items/{id}/Refresh` · unmatch = `POST /Items/{id}` with empty
  ProviderIds. Not yet tried against real servers; Plex's PUTs from a browser origin (CORS) are
  unverified.

## Browser version

The same app runs in a desktop browser at **https://ribinroy.github.io/lumenPlay/**, deployed
by `.github/workflows/pages.yml` on every push to `main` that touches `tv/web` (setup and
release notes: RELEASING.md → "Browser version"). Open it, connect your own server, play.

- **What works:** everything above — first run (Plex PIN, Jellyfin Quick Connect, Emby
  password), Home, Movies / Shows, Search, Details, Settings, the screensaver and the player.
  Keyboard (arrows, Enter, Esc / Backspace) and mouse both drive it. In the player, YouTube-style
  keys too (`platform.ts` `playerKeyAction`): Space / K play / pause, ← / → or J / L seek (hold
  to glide; ← / → seek even with the controls up until ↑ / ↓ move into them), M mute, F full
  screen, Shift+N next episode, < / > (Shift+, / Shift+.) slower / faster. Ignored with Ctrl / Cmd / Alt (the browser's own shortcuts).
  Android takes Space / K, J / L, Shift+N and < / > from a hardware keyboard as well. Files the browser can't
  open fall back to the server's HLS transcode; browsers without built-in HLS (Firefox, older
  Chrome) play it through **hls.js**, loaded only then. Safari and newer Chrome play HLS
  natively; codecs follow the browser (Jellyfin is asked for HEVC / Dolby audio only where MSE
  decodes them).
- **The server must be reachable over https.** The page is https, and browsers block secure
  pages from talking to `http://` servers (mixed content); newer Chrome also asks before a
  website may reach addresses on your network. The sign-in screens say so when it happens. Ways
  out: put the server behind a reverse proxy with a certificate (Caddy, Nginx Proxy Manager,
  Tailscale Serve…), use the TV / Android apps, or self-host `dist/` over http on the same
  network. Plex usually just works: its `*.plex.direct` connections are https (http ones are
  skipped). There is no network scan in the browser: type the server address.
- **Subtitle search goes through your server** (Plex; Jellyfin / Emby with their OpenSubtitles
  plugin): nothing to set up in the app, no key in the page.
- **Tokens stay in your browser** (localStorage of the Pages origin; the plex.tv account token in
  sessionStorage only, gone with the tab); there is no backend, and requests go straight from the
  browser to your servers and plex.tv. The Pages origin is shared with other pages, so the page
  carries a Content-Security-Policy (`vite.config.ts` `BROWSER_CSP`): no script but the app's own
  and YouTube's player API.
- **Desktop: the TV layout scaled to the window** (the 1920×1080 stage, letterboxed): best on a
  16:9 window or full screen (F11).
- **Phones and tablets get a mobile layout** (work in progress, see below): a real responsive
  page instead of the scaled stage, kicking in on touch devices whose short side is under
  1050 px, and on any window narrower than 760 px (src/mobile/mode.ts). Force it with
  **`?mobile=1`** (or off with `?mobile=0`), e.g. `?demo&nointro&mobile=1`. Phones get a bottom
  tab bar, tablets compact top tabs; pages scroll vertically, rows scroll sideways with native
  momentum; tap = select, long press = the card menu (as hold OK); a Back button appears top
  left wherever the TV relies on the Back key (pushed screens, sheets, menus), and tapping a
  sheet's backdrop closes it. Safe areas (notches, home indicator) are respected; the
  screensaver is off. Keyboards still work (the TV focus look returns while one is used).
  Done so far: the foundation, Home, the card menu and the shared sheets / pickers. The other
  screens still show their TV layout inside the mobile frame (next steps).
- **It can be installed** (a PWA: `browser/manifest.json`, `browser/sw.js`, `src/pwa.ts`): Chrome / Edge offer it in
  the address bar, Android in the menu ("Install app"), iPhone / iPad under Share → Add to Home Screen. It then has its own
  window and icon, and opens without a connection (the app itself; titles still come from your servers). Online
  the network always comes first, so a new version shows at once. Only the app's own files are kept, never an
  answer of a server. Browsers allow it on https (or localhost) only: a home server on plain http works as before,
  without it. On an iPhone the installed app has its own storage: sign in once more there.
- **Real URLs and the browser's Back** (src/router.ts, src/routes.ts): every screen has a hash
  route — Home is the bare page, `#/movies`, `#/shows`, `#/search`, `#/settings/<section>`,
  Details `#/movie|show|episode|season/<plex|jellyfin|emby>/<itemId>`, `#/collection/<kind>/<id>`, `#/request/<movie|tv>/<tmdbId>`, `#/requests`,
  the player `#/play/<kind>/<id>` (opening that URL shows Details, it never plays). One history
  entry per screen on the stack, plus one while a sheet / menu / player panel is open, so browser
  and phone Back do exactly what the in-app Back does (close the sheet, then the screen); Back on
  Home leaves the site. Links and reloads open the screen over Home (in-app Back goes Home); signed
  out, after the sign-in; a title the servers don't return leaves Home as it is. Hash routes need
  no rewrite rules (GitHub Pages, `/lumenplay/` behind nginx). The TV packages don't contain it.
- **No focus highlight until you use the keyboard.** On a TV the remote needs a highlighted
  card from the start; in the browser nothing looks selected after a page / screen change until
  the first arrow / Enter key, which only reveals where the focus is (the next key moves). A
  mouse hover highlights what it's over, as before; touch never shows it. The details block and
  ambient colour follow the first card meanwhile. TV packages are unchanged.

Build-time switch: `VITE_TARGET=browser` (src/buildTarget.ts). The browser build is ES modules
(hls.js in its own chunk) with a title, description and favicon; the webOS / Tizen builds stay
one classic script, and browser-only code (`src/hls.ts`, `styles/browser.css`, `src/mobile/`,
`styles/mobile/`, the notes) is left out of them.

Mobile screenshots (real phone / tablet emulation via the DevTools protocol; headless Chrome's
`--window-size` can't go below ~500 px and doesn't emulate touch): build with
`VITE_TARGET=browser`, serve `dist/` on port 8765 (`npx vite preview --port 8765`), then
`node tv/scripts/mobile-shots.mjs <outDir>` (Home at 390×844, 844×390, 412×915, 820×1180,
1180×820), or pass shots like `name=390x844@demo&nointro&still[#js to run first]`.

## Known gaps (next steps)

- The ambient glow's blobs rest mid-drift on TVs (Android's Lightweight mode): animating them
  re-rastered the glow every frame (20 fps on webOS 6).
- MKV and audio-track support vary by TV model/year; the HLS fallback covers files the TV can't
  open. Track switching works only where the TV's pipeline exposes tracks.
- Tokens are in the app's web storage (no Keystore on TV web runtimes); the packaged app's
  origin is private to it.
- Live TV: not yet run on a real TV, nor against Emby. A Jellyfin M3U source doesn't list its audio and
  subtitle tracks, so nothing can be picked there. A channel opened in the very seconds the app is killed
  can stay tuned on the server.
- Image and stream URLs carry the token in the query (`<img>` / `<video>` can't send headers).
- CORS: Jellyfin / Emby / Plex servers and plex.tv answer cross-origin requests from the
  packaged app (file:// origin); a reverse proxy in front of a server must pass CORS headers.

## Home server (Docker / Portainer)

The browser build as a small nginx image, published by the release workflow on every `vX.Y.Z`
tag: `ghcr.io/ribinroy/lumenplay-web:<version>` and `:latest` (amd64 + arm64). `docker run` /
compose commands, the settings table and the image's help text (`docker run --rm
ghcr.io/ribinroy/lumenplay-web help`, from `tv/docker/help.txt`) are in the main
[README → Docker](../README.md#docker).

- Portainer: Stacks → Add stack → paste `tv/docker/docker-compose.yml` → Deploy. Open
  `http://<server-ip>:8095`. New release: open the stack → **Pull and redeploy**.
- Served over plain http on your own network, the app can reach `http://` Plex / Jellyfin / Emby
  addresses (no mixed-content block, unlike an https site).
- Subtitle search goes through your servers (Jellyfin / Emby: with their OpenSubtitles plugin).
- Limit the sign-ins (compose `environment:`, read at every container start — no rebuild):
  `LUMENPLAY_SERVERS` = any of `plex,jellyfin,emby` (empty = all three); `JELLYFIN_URL` = one
  fixed Jellyfin server (no picker or typed address). With `LUMENPLAY_SERVERS: jellyfin` and a
  `JELLYFIN_URL`, the app opens straight on the Quick Connect code; "Use a password" (offered on every
  platform) next to it
  signs in with the Jellyfin user name + password instead (used once, never stored). Servers already signed in in
  a browser keep working; Settings → Servers only offers the allowed kinds.
- The first published image is private on GHCR: make it public once (GitHub → your profile →
  Packages → lumenplay-web → Package settings → Change visibility), or add GHCR credentials in
  Portainer.
- The app is served under `/lumenplay/` (`http://<server-ip>:8095/` redirects there).

### Same domain as Jellyfin (Cloudflare tunnel)

Browsers opening `https://abc.com` get LumenPlay; Jellyfin apps keep using `https://abc.com` as
before (they call `/System`, `/Users`, `/Items`, `/Videos`, `/socket`… and `/web/` — all still
Jellyfin). Jellyfin's own web UI and Dashboard stay at `https://abc.com/web/`.

- Compose: `LUMENPLAY_SERVERS: jellyfin`, `JELLYFIN_URL: https://abc.com` (same origin: no CORS,
  no mixed content).
- Tunnel routes for `abc.com`, in this order (first match wins; `path` is a regex):
  1. `^/$` → `http://<lumenplay-host>:8095`
  2. `^/lumenplay(/.*)?$` → `http://<lumenplay-host>:8095`
  3. (existing, no path) → Jellyfin, unchanged
- Undo: delete routes 1 and 2.

- Build it yourself instead: `cd tv/docker && docker compose build` after swapping `image:` for
  the `build:` line in the compose file.
