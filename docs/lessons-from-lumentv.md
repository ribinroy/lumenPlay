# Lessons from LumenTV

Hard-won, verified on the waipu stick while building LumenTV. LumenPlay should look and feel like
LumenTV, so these apply here too.

## Layout & scaling
- Design on a fixed **960×540 dp canvas** scaled to the screen (stick is density 320 → ×2;
  treating 1920 px as dp gave wrong proportions).
- Text over bright art (clock, weather, titles): **soft drop shadow**, not boxed scrims. Card titles:
  full-height gradient scrim (transparent top → dark bottom), never a fixed band — its edge read as
  a "cut-off" seam.
- Pin the details/hero block at a **fixed offset below the header**; hero title `maxLines = 1`, so a
  long title can never push into the logo/clock.
- Overlays inside lazy rows: `matchParentSize()`, never `fillMaxHeight()` (it inflated the row to full
  screen height and broke the layout).

## Carousels & focus
- Focused card **anchored left**: `LaunchedEffect(focusedIndex) { animateScrollToItem(focusedIndex) }`.
  Cards left of focus slide off under a **left-edge gradient fade** (opaque over the previous card's
  edge, clear by the zoomed card's edge). The highlight only drifts right at the end of the list.
- Never compute "columns" from a fixed card width — cards vary (portrait/landscape) and that broke
  navigation entirely. No manual paging math.
- Focus look: **1.1× zoom** (spring dampingRatio ≈ 0.7, stiffness ≈ 1100), **crisp 1.5 dp white rim**,
  **no whitish/frosted overlay** (hurts readability), **no external glow halo** (gets clipped).
  Inset the row start so the zoomed card never hits the fade.
- Card width follows the **artwork aspect ratio** at a fixed height.
- Posters **fade + gently zoom in** on load (1.08 → 1.0, ~450 ms), never pop in.
- Source badge: tiny (~13 dp), **top-right**, **hidden on the focused card**.
- Ambient background = focused poster's dominant colour, slow cross-fade; blobs visibly drift
  (≈17–29 s cycles).
- Long-press OK: **manual key timing (≥ 450 ms)** — `combinedClickable` long-press is hijacked by the
  system on this device.

## Sound
- Nav chime (LumenTV's 1.0 s "beam" sound) only on **user** D-pad moves (gate on the last user key
  within ~400 ms) — never on launch, intro, data load or resume — and **before** the scroll
  animation. SoundPool with 4 streams so tails overlap. On/off + volume in Settings.

## Performance on the 2 GB stick
- **Never trade visuals for speed.** The UI must look and animate exactly like LumenTV (glass,
  ambient glow, shadows, focus zoom/rim, every transition). Get speed from how it's built — e.g.
  LumenTV's radial-gradient glows instead of real blur — never by removing or toning down effects.
- No per-frame allocations in always-running Canvas code.
- Polling/refresh only while **RESUMED**; refresh on resume.
- One shared OkHttp client (Coil uses it too); Palette on a **48×48 sample off the main thread**;
  `remember` Flows; avoid duplicate initial loads.
- Debug build **non-debuggable** (lets ART AOT-compile → seconds faster cold start); profileinstaller;
  R8 + shrinkResources for release.
- If animations "don't animate", check `settings get global animator_duration_scale` (a device
  setting; the projector shipped with 0).

## Measuring + fixing jank on the stick (LumenPlay, verified)
- The stick outputs **50 Hz** (20 ms budget), CPU is 4× Cortex-A35, GPU Mali-G31.
- Home's ambient drift renders every vsync, so after one slow frame Android 11's buffer queue
  stays "stuffed": gfxinfo then reports ~21–26 ms for *every* frame (and "High input latency"
  on injected keys) although a frame is presented on every vsync. Judge smoothness by
  **missed vsyncs** in `dumpsys SurfaceFlinger --latency '<layer>'` (sample repeatedly during a
  monkey run); use gfxinfo stage times to find the cost. On screens that idle between
  moves (Details), SF gaps are idle time — use gfxinfo there.
- AOT-compile before measuring (`cmd package compile -m speed -f <pkg>`); JIT warm-up of app
  code dominated first-run drops. The app ships baseline-profile rules for all its code.
- Biggest wins, all pixel-identical: text layout off the main thread (TextMeasurer → draw the
  layouts); cache resting cards / static stages as one Offscreen layer (draw directly while
  zooming so 1.1× stays crisp); group alpha via a DstIn band inside an already-offscreen layer
  instead of a saveLayer per card; read animated values only in draw/graphicsLayer.
- Compose 1.7 on TV pivots scroll-on-focus to 30 % of the container: give pages an
  "only if needed" BringIntoViewSpec.

## Security (from the LumenTV audit)
- Tokens encrypted at rest (Keystore AES-GCM), `allowBackup=false` + data extraction rules.
- Tokens never in URLs or logs — send them as headers (incl. Coil image requests).
- Plain http only to private/LAN hosts; 15 s call timeout; 2 MB JSON body cap.
- Jellyfin UDP discovery: reply address must match the sender; the user picks if several answer.
- Intents built from other apps' data: strip selector/grants, resolve and pin to the owner.
- Debug logging only when `BuildConfig.DEBUG`.

## Plex / Jellyfin specifics
- Plex Android app deep link that works (verified):
  `plex://server://<machineId>/com.plexapp.plugins.library/library/metadata/<id>?viewOffset=<ms>`
  — the `app.plex.tv/desktop` web link is not handled (it just opens Plex home).
- Plex sign-in = PIN link (`plex.tv/link`); Jellyfin = Quick Connect. Same UI pattern.
- Android TV Watch Next is empty on this stick (Plex/YouTube don't publish there).

## Release / build
- CI derives versionCode from the tag (`vX.Y.Z` → X·10000 + Y·100 + Z); malformed tags fail.
- Local debug builds signed with the release key when `app/keystore/signing.properties` exists, so
  `adb install -r` upgrades a release install in place.
- CI: pin actions to commit SHAs, `permissions: contents: read`;
  `android-actions/setup-android` needs `packages: platform-tools` (its default list includes the
  removed `tools` package and fails).

## User constraints for LumenPlay
- **Plex was read-only** for this user until 2026-12-04; that rule is dropped (Identify / Fix
  Match writes to Plex), and Plex progress / watched sync (timeline, scrobble) is on like
  Jellyfin's — the user chose it the same day. Settings → Servers "Sync progress & watched" turns
  it off for every server.
- **Show who is signed in** per server (avatar + name) in Settings and subtly on Home.
- Test Plex server: `http://192.168.0.135:32400` (LAN). The token is the user's — header only,
  never in git, source, tests or logs.

## On-device testing (waipu stick 192.168.0.64:5555 only — never the projector)
- `export ANDROID_SERIAL=192.168.0.64:5555`.
- **Check the foreground app before EVERY key/text batch** (`dumpsys activity activities |
  grep mResumedActivity` must be `com.ribin.lumenplay`) and abort otherwise. Unchecked key batches
  once leaked into LumenTV's Settings and changed the stick's sleep timer. Never change device
  settings over adb (`settings put` etc.).
- Cold start after install takes ~8–10 s — wait before screenshots
  (`adb exec-out screencap -p > f.png`).
- Video player screens are FLAG_SECURE (blank screenshots): verify with `uiautomator dump`
  (on-screen text) and `dumpsys media_session` (state/position).
- Check the user's server resume positions before and after any playback test.
- LG Magic Remote over HDMI-CEC arrives as plain D-pad keys (`source=HDMI`).
- macOS: no `timeout` (use `perl -e 'alarm N; exec @ARGV' …`); zsh errors on unmatched globs;
  `apksigner` needs `JAVA_HOME=/opt/homebrew/opt/openjdk@17`.
