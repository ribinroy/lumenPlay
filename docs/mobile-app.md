# LumenPlay for phones and tablets

TODO.md item 11. Branch `mobile-app`. Status: **first slice built, not yet run on a device**
(builds and unit tests only).

## Decision: a separate `:mobile` app module

```
:core    UI-free, Android library   clients, sign-in calls, stores, merge, Home rows, resume,
                                    PlaybackDecider, TrackPicker, OpenSubtitles  (unchanged)
:player  Android library (new)      Media3 engine (PlayerEngine) + DeviceCapsProbe + Media3 deps
:app     TV app                     com.ribin.lumenplay — Compose for TV, 960×540 canvas, D-pad
:mobile  phone / tablet app (new)   com.ribin.lumenplay.mobile — Compose Material 3, touch
```

**Why a separate APK and package rather than one APK that switches UI by device type**

- **The TV app stays exactly as it is.** Its UI is built around a fixed 960×540 canvas, D-pad
  focus, `tv-material`, a launcher-style lifecycle (screensaver, LumenTV link provider, in-app
  updater, nav chime). A runtime switch would put `if (phone)` branches into that code or ship
  two UIs in one APK; either way the TV build pays for code it never runs.
- **Weight.** The waipu stick has ~2 GB RAM; it shouldn't carry Material 3 + a phone UI, and the
  phone shouldn't carry `tv-material`, the screensaver and the TV keyboard.
- **Different platform rules.** Phones need portrait + landscape, edge-to-edge, IME handling,
  runtime orientation changes, Play-store-style `touchscreen required`; the TV manifest is
  `landscape`, leanback, `touchscreen not required`. Two manifests are simpler than one that
  satisfies both.
- **Release independently.** The TV app's in-app updater reads this repo's GitHub releases; a
  separate package lets the mobile app ship on its own cadence (and later the Play Store) without
  ever being offered to the stick, and the two can be installed side by side on one device.
- **Cost:** some code exists twice for now (see "Duplicated for now"). That is the price of not
  touching the TV app in this slice; the plan below removes it step by step.

Standard **Compose Material 3** (not `tv-material`): touch ripples, text fields, dialogs, chips,
pull-to-refresh and edge-to-edge come for free. The LumenPlay look is kept through the palette
(same colour values as the TV's `LumenColors`), Manrope, rounded art-first cards and dark glass.

## What is shared

**From `:core` (all of it, unchanged):** `ServerStore` (Keystore-encrypted tokens),
`SettingsStore`, `HomeRowsStore`, `PlexAuth` / `JellyfinAuth` / `EmbyAuth`, `PlexClient` /
`JellyfinClient`, `librarySourceFor` + `LibrarySource`, `HomeRepository.loadProgressively`,
`HomeRowsBuilder` merge, `HomeView` + `ResumeBook` (local resume overlay), `PlaybackRepository`
(load, preflight, stream URLs, `JellyfinReporter`), `PlaybackDecider`, `TrackPicker`,
`ResumePolicy`, `TechLines`, `StreamHttp`, `ArtworkUrls`, `Http` (CleartextGuard).

**Moved now — `:player`:** `PlayerEngine` and `DeviceCapsProbe` moved from `:app` into a new
Android library, **same package** (`com.ribin.lumenplay.ui.player.engine`), so the TV app's code
did not change — only `app/build.gradle.kts` now depends on `:player` instead of listing Media3
itself. Both files were already self-contained (only `:core` + Media3), so this was a pure move:
the phone app gets the exact ExoPlayer setup (OkHttp data source on :core's client, byte-capped
buffer, passthrough filter, network retry policy, sidecar subtitles, track mapping).

**Duplicated for now (move later, when the TV app can be touched safely):**

| Mobile copy | TV original | Plan |
|---|---|---|
| `mobile/.../MobileGraph.kt` | `app/.../data/AppGraph.kt` | Extract the non-UI half (identity, clients, `sources()`, playback) into `:player` (or a new `:appcore`) as a small `LumenGraph` both apps extend. |
| `mobile/.../data/ResumeStore.kt` (no profiles) | `app/.../data/ResumeStore.kt` | Move the TV one into the shared module; it only needs `BuildConfig.DEV_LOGS` replaced by `CoreLog`. |
| `mobile/.../signin/SignInFlows.kt`, `Addresses.kt` | `app/.../ui/settings/connect/ConnectFlows.kt` | The flows depend only on the graph; move them to the shared module behind a tiny interface (`identity()`, clients, `serverStore`, `homeCache`). |
| `mobile/.../ui/player/PlayerViewModel.kt` (≈350 lines) | `app/.../ui/player/PlayerViewModel.kt` (≈1100 lines) | Split the TV view model's UI-free core (load → resolve → plan → attempts → fallback → reporting → resume → Up Next pre-buffer → cross-server fallback) into a `PlaybackSession` class in `:player` with a `StateFlow`; both apps' view models become thin. This is the biggest win and the riskiest TV change, so it gets its own branch + TV regression pass on the stick. |
| Manrope fonts, launcher icon | `app/src/main/res` | A tiny `:design` resource library, or keep the copies (≈150 KB). |

Order: do the `PlaybackSession` extraction before Phase 3 (gestures / track picker / Up Next on
the phone), so features land once for both apps.

## What works in the first slice

- **Module + build:** `:mobile:assembleDebug` / `assembleRelease` (R8 rules mirror the TV app;
  release signs with the same opt-in keystore as the TV app, else the debug key).
- **Sign-in** (first run, or "+" on Home): three server tiles → one pane each with the TV's
  shape (code → waiting with countdown → signed in):
  Plex PIN with an **Open plex.tv/link** button (on a phone the approving device is often the
  phone itself; the code stays on screen) and a server picker when the account has several;
  Jellyfin LAN discovery list or typed address → Quick Connect code, or **"Use a password instead"**
  (user name + password via core `AuthenticateByName`, the call Emby uses; saved exactly like Quick
  Connect; the password is never stored). The password sign-in runs beside the code polling and stops
  it only when it succeeds, so a wrong password ("Wrong user name or password.") keeps the code usable;
  Emby address + user + password (password used once, never stored). Plex saved read-only.
- **Home:** the configured rows (`HomeRowsStore`, same defaults as the TV) from
  `HomeRepository.loadProgressively` across all servers, merged by `HomeRowsBuilder`, with local
  resume memory overlaid by `HomeView`: Continue Watching, Up Next, Recently Added, Movies,
  Shows, per-library, genre, collections, watchlist, favourites — whatever is enabled. A hero for
  the first title with Play / Resume; each row a `LazyRow` that snaps to cards (web app's
  `scroll-snap-type: x proximity`); skeleton rows at the real size while a row loads; offline
  notice; pull to refresh; reload when Home resumes after 3 min. Server dots on cards
  (amber / purple / green), progress bars.
- **Details:** backdrop, title, meta, Play / Resume / From the start, "the same title on other
  servers" chips (from Home's merge), overview, cast; shows: season chips + episode rows
  (full-width touch targets); episodes: their season. Tablets / landscape phones: poster beside
  the text.
- **Playback:** `PlayerViewModel` on `:player`'s `PlayerEngine` with `:core`'s decisions:
  version pick (direct play first, then tallest), `TrackPicker` audio + subtitles from Settings,
  `ResumePolicy` (Settings → Resume; "Ask" shows a Resume / Start over dialog),
  `PlaybackDecider.plan` with Plex `decision` preflight; a refused attempt or a player error falls
  through to the next attempt at the current position. **Progress sync:** Jellyfin / Emby get
  `/Sessions/Playing`, `/Progress` (every 10 s and on play/pause) and `/Stopped` (when the server
  is writable and Settings → "report progress" is on, the same rule as the TV); local resume
  memory records the position on pause / every 30 s / exit / end. **Plex is read-only** in
  LumenPlay (as on the TV): no timeline / scrobble writes, resume comes from local memory; a Plex
  transcode session is stopped on exit. Screen: sensor-landscape, immersive (swipe to peek the
  bars), keep-screen-on, Media3's touch controller (play/pause, ±seek, draggable seek bar, track
  button), our top bar (back, title, "Playing from … · Direct Play · 4K HEVC") fading with it.
  Backgrounding pauses, saves and reports.
- **Layout sizes** (`ui/Layout.kt`, unit-tested) follow the web app's phone mode
  (`tv/web/src/mobile/mode.ts`, `styles/mobile/base.css`): phone = short side < 600 dp, else
  tablet; poster 112×168 (phone), 104×156 (phone landscape), 144×216 (tablet); landscape cards
  232×130 / 208×117 / 296×166; gutter 16 / 24 / 28; gaps 12 / 16; landscape phones get a one-line
  hero.

## Not done / unverified

- **Never run.** No emulator or device was used (by rule). Everything is compile- and
  unit-test-verified only. First real check should be: sign-in on each server, Home rows, a
  direct-play movie, an HLS transcode (Plex + Jellyfin), resume, rotation during playback,
  backgrounding.
- Media3's default controller is a stand-in for LumenPlay's own OSD; its track button changes
  Media3's selection directly (our `TrackPicker` choice is only the initial pick).
- Not wired yet: profiles ("Who's watching?"), Home cache (instant cold start), watched-anywhere
  lookups, card long-press menu (long press opens Details for now), Up Next / next episode in the
  player, skip intro / credits, cross-server fallback, reconnect banner, trick-play previews,
  sleep timer, online subtitles, demo mode, crash reports, updater.
- Background playback / picture-in-picture: not supported (pauses on background).
- No CI job builds `:mobile` yet (CI builds `:app` and so `:player`); adding
  `:mobile:assembleDebug :mobile:testDebugUnitTest` to `ci.yml` is a one-line change for the user
  to decide.

## Phased plan (later slices)

1. **Slice 1 — done (this branch):** module, sign-in, Home rows, Details, basic playback with
   progress sync.
2. **Shared playback session (≈2–3 days):** extract `PlaybackSession` (+ `ResumeStore`, connect
   flows, graph core) from the TV app into the shared module, behind the TV's existing behaviour;
   TV regression pass on the stick (playback, Up Next, fallbacks, LumenTV link). Mobile view
   models become thin. Gets Up Next pre-buffer, skip markers, cross-server fallback and reconnect
   on the phone for free.
3. **Player OSD for touch (≈3 days):** own Compose OSD (big centre play/pause, scrubber with
   trick-play previews and chapter under the finger, as the web `mobile/player.ts`), gestures:
   double-tap left/right = −10/+10 s, horizontal drag = seek with preview, vertical drag on the
   right half = volume, left half = brightness (window `screenBrightness`), pinch = zoom/fit;
   audio / subtitle sheet on `TrackPicker` labels; skip intro / Up Next cards; PiP.
4. **Navigation + browse (≈2–3 days):** bottom bar on phones (Home / Movies / Shows / Search /
   Settings), navigation rail on tablets (web: tab bar on phones, top nav on tablets); Movies /
   Shows grids with `LibrarySource.browse` paging, columns from the web's `mobileGrid` rule
   (≥3 columns, cells ≥ 0.9 × poster width); filter chips; collections.
5. **Search (≈1 day):** `core/library/Search` across servers, system keyboard, people rail;
   voice via the system recogniser.
6. **Settings (≈2 days):** servers (sign out, hide, change Plex server), Home rows (enable +
   drag to reorder), playback / audio / subtitles from `SettingsCatalog`, profiles, about.
7. **Card menu + polish (≈1–2 days):** long-press menu (mark watched on Jellyfin / Emby, go to
   show, versions), Home cache + watched-anywhere, ambient colour from artwork, shared-element
   card → Details transition, baseline profile.
8. **Later:** Chromecast (Media3 cast extension; servers must be reachable from the Cast
   device), downloads for offline, Play Store listing (privacy policy, `READ_ONLY` Plex wording),
   release CI for the mobile APK.

## Open questions for the user

1. **Plex progress on the phone:** LumenPlay keeps Plex read-only, so a movie paused on the phone
   resumes on the phone but Plex (and the TV app) won't know. Do you want an opt-in Plex
   timeline / scrobble write for the mobile app (and then the TV too)?
2. **Distribution:** GitHub Releases next to the TV APK (needs a separate asset name so the TV
   updater never picks the phone APK), or Play Store / F-Droid?
3. **Same keystore** for both packages (current setup), or a separate one for the mobile app?
4. ~~Jellyfin user + password~~ — answered: yes, every app offers it next to Quick Connect (done in
   the mobile app; the TV app and the web app still need it).
5. **Minimum Android:** kept at API 28 like the TV app; fine for your phones?
