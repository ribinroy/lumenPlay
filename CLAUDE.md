# LumenPlay — unified Plex + Jellyfin player for TV

Sibling of **LumenTV** (`../waipu-tv-dashboard`, the Android TV home launcher). LumenPlay is the
*player*: configure a Plex server and a Jellyfin server once, browse one merged library, and
play everything in one player. LumenTV's Continue Watching cards should eventually open titles
in LumenPlay instead of the Plex / Jellyfin apps.

## Status
- **Phase:** scaffolding + design mocks in progress (background agents).

## Product requirements (from the user)
- Looks and feels like LumenTV — snappier, best animations, fully professional.
- Home: **separate carousels** per category — Continue Watching (in progress, both servers),
  Up Next (next episode of followed shows; since 2027-01-01 inside Continue Watching by default,
  `ContinueRow`, Settings → Home switches it back), then Recently Added / Movies / Shows / per-library /
  genre rows. Details row at top follows the focused card.
- Settings: configure **both Plex and Jellyfin**; choose **which Home rows appear and their order**.
- First run (nothing configured): show the Plex + Jellyfin marks and ask to connect; both via a
  **quick-connect style** code flow (Jellyfin Quick Connect; Plex PIN link) with identical UI.

## Decisions (agreed)
- **Name:** LumenPlay · **package (proposed):** `com.ribin.lumenplay`
- **Separate app**, not part of LumenTV — a video player is heavy and crash-prone; the launcher
  stays light. Share code/style with LumenTV, not a process.
- **Android TV first** (Kotlin, Jetpack Compose for TV). On LG (webOS) / Samsung (Tizen) TVs,
  use an Android TV stick for now.
- **Keep shared logic separate from UI from day one** (Plex/Jellyfin clients, auth, library
  merge, progress sync in their own module) so a later web app for webOS/Tizen can reuse it
  (e.g. via Kotlin Multiplatform → JS) without a rewrite.
- **No "Plex"/"Jellyfin" in the app name/branding** (trademarks).
- **Plex is not read-only** (2026-12-04): progress / watched sync goes to Plex like Jellyfin / Emby
  (one Settings → Servers "Sync progress & watched" switch), Mark as watched and Identify act on
  every server that has the title. Tests use MockWebServer / fetch fakes — never the user's servers.

## Planned architecture
- **Core module (UI-free):** Plex client + PIN auth + server discovery; Jellyfin client + Quick
  Connect + LAN discovery; encrypted token storage; merged library model with de-duplication by
  IMDb/TMDb IDs (Plex `Guid` with `includeGuids=1`, Jellyfin `ProviderIds`); progress sync.
- **Player:** AndroidX Media3 / ExoPlayer. Per-item direct-play vs server transcode decision;
  audio/subtitle track selection; HDR + audio passthrough where the device supports it.
- **Progress reporting to the owning server:** Plex `/:/timeline` + scrobble; Jellyfin
  `/Sessions/Playing`, `/Sessions/Playing/Progress`, `/Sessions/Playing/Stopped`.
- **UI:** Compose for TV, LumenTV's dark-glass design language (Manrope, glass focus, ambient colour).

### Modules (each only sees those below it; package names don't follow the modules)
- `:core` UI-free logic → `:player` Media3 engine → `:data` the app without a screen (AppGraph, Edition, music
  service, casting, Watch together, updater, routes, demo mode, BuildConfig's switches) → `:ui` theme and shared components.
- On `:ui`: `:music`; `:titles` (view models, rules, sheets the TV and phone layouts share); `:settings` (+ sign-in, Kids,
  profiles, first run; uses `:music`); `:video` (player screens, Live TV; uses `:titles`); `:phone` (phone screens; uses all four).
- `:app`: activity, manifest, navigation (`ui/nav`, PhoneRoot, MusicApp), the TV screens. What lower code needs of it: `AppHost`.
- What the libraries share is in the root `build.gradle.kts`. A new module also goes into `settings.gradle.kts`, `:app`'s
  dependencies and ci.yml (path filter, lint, caches) + release.yml (lint).

## LumenMusic (phones only)
- The music player as an app of its own (`com.ribin.lumenmusic`): the same code with `-PMUSIC_APP=true`
  (same tasks, output in `app/build/music`). `Edition.kt` is the one place that says which app it is and what
  differs; its own screens are `ui/phone/MusicApp*.kt` (`:app`, `:phone`); `app/src/music` has only manifest, icon and name.
- A new music page goes into `musicPages()` (PhoneRoot.kt): both apps have it then. `MusicNav` (MusicApp.kt) is PhoneNav without
  video: what PhoneNav gives the bars (tabs, mini player, top band) is needed there too. A new setting is not in the
  music app until it is named in `MusicSettingsRules`.
- Its releases are separate (`lumenmusic-v…`, never the latest): see RELEASING.md before touching that.

## Phases
1. **Browse + play:** sign in to both servers, browse libraries, direct-play with resume,
   report progress back so Plex/Jellyfin/LumenTV stay in sync.
2. **Robust playback:** transcode fallback, audio/subtitle track picker (incl. burn-in for
   PGS/ASS when needed), quality selection.
3. **Merged library:** one grid across both servers, duplicate titles shown once with a version
   picker ("4K · Plex" / "1080p · Jellyfin"), unified search + Continue Watching.
4. **(Later)** LumenTV integration (open cards in LumenPlay); optional webOS/Tizen web client.

## Reuse from LumenTV (`../waipu-tv-dashboard/app/src/main/java/com/ribin/lumentv/`)
`PlexAuth.kt`, `JellyfinAuth.kt`, `PlexClient.kt`, `JellyfinClient.kt`, `SecretBox.kt`
(Keystore-encrypted tokens), `SettingsStore.kt`, shared OkHttp hardening in `MediaRepository.kt`
(`CleartextGuard`, timeouts, body caps), Manrope font + design helpers.
Known-good Plex Android deep link (for "open in Plex" fallback):
`plex://server://<machineId>/com.plexapp.plugins.library/library/metadata/<id>?viewOffset=<ms>`.

## On hold
- **Online subtitles** — through the servers since 2026-12-13 (no app key anywhere): Player →
  Subtitles → Search online… asks the server that owns the playing version (Plex on-demand
  subtitles `GET/PUT /library/metadata/{id}/subtitles`; Jellyfin / Emby `RemoteSearch`, needs their
  OpenSubtitles plugin + subtitle-management permission); the server keeps the file, the new
  external stream is selected. The old direct OpenSubtitles client, its Settings sign-in and the
  `OPENSUBTITLES_API_KEY` secret are gone (stored accounts deleted on upgrade; files downloaded
  earlier are still offered). Plex endpoints follow python-plexapi; not yet tried on a real PMS.
- **Open:** once (after the app was backgrounded/restored) a seek back to 55:56 landed at 1:28:10;
  not reproduced since. Test builds log every seek (`-PDEV_LOGS=true`, tag `LumenPlayer`).
- **LG webOS / Samsung Tizen app** — first version on branch `tv-web` (2026-11-28): `tv/web` (one
  TypeScript web app, no framework) + `tv/lg-webos` + `tv/samsung-tizen` manifests; see
  `tv/README.md`. Chosen route: TypeScript port of the needed core slice (not KMP). Not yet run on a
  real TV (needs LG Dev Mode / Samsung certificate setup). Waiting on: which TV models/years the user has.
  - Reuse: most of `:core` (≈9.3k lines) is platform-neutral (clients, parsers, merge,
    HomeRowsBuilder, resume, PlaybackDecider, TrackPicker, ServerSubtitles). Android-only code is
    confined to `core.platform` (DataStore `KeyValueStore`, Keystore `Secrets`, `AndroidStores`);
    `PlatformNeutralTest` fails on android.*/androidx.* anywhere else. OkHttp in 25 files → Ktor.
  - Routes: (1) KMP `:core` → Kotlin/JS + a separate web UI (planned route; refactor risk to the
    Android app; Compose for Web isn't an option on older TV browsers), or (2) TypeScript rewrite of
    core (faster start, logic maintained twice).
  - Platform differences: no ExoPlayer → HTML5 `<video>` / Tizen AVPlay / webOS media pipeline
    (TV decodes HEVC/HDR/DV/E-AC3 natively; MKV + audio-track switching vary by model/year);
    subtitles rendered by the app; cross-origin access to Plex/Jellyfin (OK); remote key codes differ (Tizen must register media keys); weaker browsers →
    lighter animations; tokens in browser storage (no Keystore).
  - Sideloading: LG Developer Mode (session renew ~50 h, or root); Samsung Tizen Studio +
    per-TV certificate. Store release = review.
  - Suggested first step: 1–2 day throwaway spike on the real TV — Jellyfin sign-in, Continue
    Watching, play a real MKV (HEVC/HDR, several audio tracks) — before picking a route.
  - Remaining steps to KMP `:core` (after the AGP 9 upgrade, PR #71): (1) apply the Kotlin
    Multiplatform plugin (androidTarget + js), `core.platform` → `androidMain`, the rest → `commonMain`;
    (2) OkHttp → Ktor (Transport.kt `exchange`/`await` first, then the HttpUrl/Request builders);
    (3) java.* (UUID, Locale, IOException, AtomicBoolean, ConcurrentHashMap, java.time) → kotlin /
    kotlinx equivalents or expect/actual; (4) kotlinx-serialization stays; (5) js actuals for
    `KeyValueStore` (localStorage) and `Secrets` (Web Crypto, or plaintext + warning).

## Testing on the waipu stick (adb 192.168.0.64:5555)
- Installed app is a release build: build `:app:assembleRelease -PVERSION_NAME=… -PVERSION_CODE=…`
  (local keystore in `app/keystore/`) and `adb install -r` — a debug build can't replace it.
- Local debug builds are signed with the release key too: **never share debug APKs** (see
  RELEASING.md). A Plex test server from the untracked `dev.properties` is not compiled in:
  `scripts/push-dev-seed.sh [serial]` pushes it to a debug install (read once, then deleted).
- Test extras (`demo`, `dev_onboarding`, `dev_profiles_demo`, `form`) only work via the
  shell-only alias: `adb shell am start -n com.ribin.lumenplay/.DevLaunch --ez … true`.
- `-PDEV_LOGS=true` = player logs in a release build; `-PTEXTURE_VIDEO=true` = video in a
  TextureView so `screencap` captures video + OSD (normal SurfaceView screenshots are blank white).
- Read the OSD without screenshots: `uiautomator dump` (Compose text is in the tree).
- Real held keys: a monkey script (`DispatchKey(0,0,0,<code>,<repeat>,0,-1,0)` every 50 ms, then
  action 1) via `monkey -f`; `input keyevent` is ~1 s per call and `sendevent` is not permitted.
- Smoothness: `dumpsys gfxinfo com.ribin.lumenplay reset` → hold → `dumpsys gfxinfo …`
  (screenrecord tops out ~7 fps on this stick — not a measure of the app).
- Profiling: `-PPROFILEABLE=true` (profileable + Compose composition tracing). Record with a
  text config piped to `adb shell perfetto --txt -c - -o /data/misc/perfetto-traces/x.pftrace`
  (this Android 11 perfetto has no `-a`; use `atrace_apps` + a `track_event` source), enable
  Compose sections with `am broadcast -a androidx.tracing.perfetto.action.ENABLE_TRACING
  com.ribin.lumenplay/androidx.tracing.perfetto.TracingReceiver`, query with the `perfetto`
  Python package. The display runs at **50 Hz** — the frame budget is 20 ms, not 16.7 (gfxinfo's
  "janky" % overstates); judge smoothness by RenderThread `queueBuffer` intervals.
- The stick's HDMI output is 4K (`4k2k-50hz`, 10-bit, "Always HDR"); Android reports only the
  1080p UI layer.
- **Refreshing the baseline profile** (emulator only, e.g. AVD `lumen_tv`; no Gradle plugin /
  macrobenchmark needed): own code is covered by wildcard rules, so refresh only when libraries
  or journeys change. (1) `:app:assembleDebug` (unminified, has demo mode), strip its bundled
  profile (`zip -d app-debug.apk 'assets/dexopt/*'`, zipalign, `apksigner` with the debug key),
  install fresh; (2) `scripts/baseline-profile-journeys.sh <emulator-serial> dump.txt`
  (`cmd package dump-profiles` works on non-debuggable apps on user images, no root);
  (3) `scripts/profdump-to-hrf.py dump.txt > rules.txt`; (4) build release once, then
  `scripts/merge-baseline-profile.py rules.txt app/build/intermediates/merged_art_profile/release/mergeReleaseArtProfile/baseline-prof.txt`
  and replace section 2 of `app/src/main/baseline-prof.txt` with its output. Check: release
  APK has `assets/dexopt/baseline.prof`; install, `am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE
  com.ribin.lumenplay/androidx.profileinstaller.ProfileInstallReceiver` (result=1),
  `cmd package compile -m speed-profile -f com.ribin.lumenplay`, then `am start -W` cold starts.
  Emulator timings swing 2–3× when the host is busy (other emulators / Gradle) — interleave runs.

## Notes / constraints
- Remote (outside-home) Plex streaming rules may depend on the Plex account type; LAN playback is
  the baseline.
- Target device: waipu.tv stick (Android 11, ~2 GB RAM, 32/64-bit) — keep it light.
- Toolchain & device setup: see `../waipu-tv-dashboard/CLAUDE.md` (JDK 17, Android SDK, adb).
- Pull requests for a new feature: once it was tried locally and looks right, attach that screenshot to the PR
  description and say briefly what changed. Demo mode only (the repo is public); images go on the `pr-media`
  branch, linked from the description, never into `main`.
- Git: commit per fix/feature; never push unless asked. Repo: **public** `ribinroy/lumenPlay`
  (code + GitHub Releases; the in-app updater reads its latest release). Never commit secrets —
  see RELEASING.md.
