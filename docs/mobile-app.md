# LumenPlay on phones and tablets

TODO.md item 11. Branch `mobile-app`. Status: **first slice built and checked in demo mode on a
phone (Samsung S22 Ultra, Android 14)**; never signed in to real servers on a phone yet.

## Structure: one APK, two layouts

Like VLC and Plex, and like the web app's phone mode: the existing LumenPlay app (`:app`,
`com.ribin.lumenplay`) picks its layout at start-up.

```
:core    UI-free: clients, sign-in calls, stores, merge, Home rows, resume, PlaybackDecider…  (unchanged)
:player  Media3 engine (PlayerEngine) + DeviceCapsProbe + the Media3 libraries  (moved from :app, unchanged)
:app     com.ribin.lumenplay
           ui/…        TV layout: fixed 960×540 canvas, D-pad focus, screensaver, LumenTV link…
           ui/phone/…  phone / tablet layout: touch, portrait + landscape (this slice)
```

- **How the mode is chosen** (`ui/phone/FormFactor.kt`, once per process, in
  `MainActivity.onCreate`): **TV** when `UiModeManager` reports television mode *or* the device
  has no touchscreen (sticks, boxes, projectors); **phone** otherwise (phones and tablets; the
  phone / tablet split is by smallest width: < 600 dp = phone). Debug builds can force it:
  `adb shell am start -n com.ribin.lumenplay/.MainActivity --es form phone|tv`.
- **TV path:** `MainActivity` runs exactly what it ran before (`LumenPlayRoot`, key handling,
  scroll-wheel stepping, screensaver, deep links, profiles). The one structural change: the
  manifest no longer has `android:screenOrientation="landscape"`; MainActivity sets the same
  landscape orientation itself on TV before `super.onCreate`, so phones can rotate.
- **Phone path:** `PhoneRoot` (edge-to-edge, status bar shown, IME resize) with its own small
  navigation graph over the **same routes, view models and logic** as the TV:
  `OnboardingViewModel` / `PlexConnect` / `JellyfinConnect` / `EmbyConnect`, `HomeViewModel`,
  `DetailsViewModel`, `PlayerViewModel` + the video layer (`VideoSurface`). No logic is
  duplicated; only the screens differ.
- **Manifest:** unchanged otherwise — `LAUNCHER` (phones) and `LEANBACK_LAUNCHER` (TV) entries
  were already there, touchscreen / leanback are optional. The in-app updater and releases stay
  as they are: the same APK serves both.
- **Design language:** the phone screens use the TV's design pieces — `LumenColors`, Manrope via
  `LumenType.style`, `ServerMark` / `MarkTile` / `SourceBadges`, `CodeTiles` (drop-in animation),
  `SuccessMark` (ring + check), `Spinner`, `Avatar`, `ProgressBar`, `AmbientGlow` (the TV
  component, scaled to cover the phone screen), `Format` texts, `ArtworkResolver`, the motion
  tokens — at the web app's phone-mode sizes (`tv/web/src/styles/mobile/`, CSS px = dp).
  `ui/phone/PhoneKit.kt` adds the touch versions of the focus-driven TV controls: glass cards
  with the thin white rim and the server's radial glow, pill buttons, round glass buttons, press
  feedback (a press dips the element), line glyphs, the bottom sheet, text fields.

### Why one APK (the earlier `:mobile` module was removed)

The first slice had been a separate `:mobile` app with stock Material 3; it didn't look like
LumenPlay and duplicated the sign-in, Home, resume and player logic. One APK shares every view
model and design component, ships one update channel, and matches the web app, which already does
the same (TV stage on TVs, phone layout on phones). The cost is that the TV APK carries the phone
screens (a few hundred KB of code); nothing in the phone layout runs on a TV.

## What works (slice 1)

- **Sign-in** (first run): Welcome with the three glass connect cards (server marks, the server's
  glow, white go circle); the code page with the Plex and Jellyfin panes — big code tiles that
  drop in, "Open plex.tv/link", the Jellyfin **server chip** (which server the code is for; tap to
  pick another or type an address), the waiting line with the expiry countdown, and **"Use a
  password"** (pill button → sheet: user name + password via core AuthenticateByName, the
  password used once and never stored; a wrong password says "Wrong user name or password." and
  leaves the Quick Connect code running; success stops the polling). Emby: address / user /
  password sheet. Success: the TV's ring + check animation, then Continue.
- **Home:** logo + account avatars over the ambient glow (tinted from the featured title's art),
  the hero (source + tech chips, title, meta with progress and time left, overview, Resume /
  Details), then every configured row as a swipeable rail that snaps to cards; landscape cards for
  Continue Watching / Up Next with the progress bar on the card edge, posters with NEW tags and
  source marks; skeleton rows while loading; refresh when Home comes back after a minute.
- **Details:** backdrop fading into the page, "PLEX also on ◬ Jellyfin", big title, meta, tech
  chips, overview, progress, full-width Resume (white) / Play from start (glass), version cards,
  cast & crew, a show's episodes.
- **Player:** the TV's PlayerViewModel (direct play / stream / transcode with fallbacks, resume,
  Jellyfin / Emby progress reports, Plex read-only, tracks, sleep) and video layer, under a touch
  chrome in the web phone mode's style: back + source + title, −10 / play-pause / +30, the chapter
  scrubber (drag to scrub, one seek on release; tap to jump), double-tap left / right to skip,
  Audio / Subtitles / Sleep pills opening sheets, Resume / Start over sheet. Landscape and
  immersive while open; tap toggles the chrome, which hides after 3.5 s of playback.
- **Demo mode on phones** (debug builds): `am start -S -n com.ribin.lumenplay/.MainActivity --ez
  demo true [--ez dev_onboarding true]` — the TV's fictional servers and generated artwork, plus
  fictional sign-in codes (no plex.tv, no LAN discovery) and a player preview over the title's
  art (demo mode has no media). Everything in memory; the stored sign-ins are not touched. In demo
  mode the activity also shows over the lock screen (debug builds only), for screenshots.

## Screenshots (demo mode, web target vs native)

Captured at 412×915 CSS px (web, DPR 3) and on the S22 Ultra (720×1544, 411×882 dp) — kept out of
the repo; regenerate with the commands above (`adb exec-out screencap -p`) and, for the web, a
headless Chrome at the same viewport with `?demo`. Welcome, code panes, Jellyfin password sheet,
Emby sheet, Home, Details and the player chrome read as the same product.

## Not done yet / differences

- **Bottom tab bar** (Home / Movies / Shows / Search / Settings on phones, top nav on tablets) —
  the web has it; it comes with the browse / search / settings screens below.
- Collections open nothing yet (the TV's CollectionScreen has no phone version).
- No "Who's watching?" picker on phones (the owner's profile is used); no Home cache read on
  phones yet (Home loads from the servers on start; the TV's HomeCache is shared code and can be
  wired in).
- Player: no trick-play previews over the scrubber, no skip-intro / Up Next cards, no online
  subtitle search, no brightness / volume gestures, no PiP; the subtitle position isn't lifted
  above the chrome.
- In demo mode, Details for the demo Continue Watching title shows "Play" where the web shows
  "Resume · 57m of 2h 4m" (the TV's DetailsViewModel picks the version without the demo resume
  point); not a phone-layout issue.
- No Compose screenshot tests (Roborazzi / Paparazzi) yet: the slice was checked with device
  screenshots in demo mode. Adding Roborazzi to `:app` tests is the next step for regressions.

## Phased plan

1. **Slice 1 — this branch:** mode detection, sign-in (incl. Jellyfin password), Home, Details,
   player chrome, demo mode on phones.
2. **Navigation + browse (≈2–3 days):** bottom tab bar on phones, navigation rail / top nav on
   tablets (web: tab bar on phones, top nav on tablets); Movies / Shows grids on the TV's
   `BrowseViewModel` (paging, filters) with the web's grid rule (≥ 3 columns, cells ≥ 0.9 × poster
   width); collections.
3. **Search (≈1 day):** the TV's `SearchViewModel` with the system keyboard, people rail.
4. **Settings (≈2 days):** the TV's `SettingsViewModel` / `SettingsCatalog` as touch lists:
   servers (sign out, hide, change Plex server), Home rows (toggle + drag to reorder), playback /
   audio / subtitles, profiles ("Who's watching?"), about + updater.
5. **Player, part 2 (≈2–3 days):** trick-play previews and chapter titles under the finger,
   skip intro / Up Next cards, brightness (left) / volume (right) vertical drags, pinch to fill,
   online subtitles sheet, PiP.
6. **Polish (≈1–2 days):** card long-press menu (mark watched, go to show, versions), Home cache,
   shared-element card → Details, Roborazzi screenshot tests of every phone screen, baseline
   profile for the phone screens.
7. **Later:** Chromecast; downloads.
8. **TV app:** add the "Use a password" option to the TV's Jellyfin pane too (the flow is
   already in `JellyfinConnect.signInWithPassword`).

## Open questions for the user

1. **Plex progress on the phone:** LumenPlay keeps Plex read-only, so a movie paused on the phone
   resumes on the phone but Plex (and the TV) won't know. Opt-in Plex timeline / scrobble writes?
2. **Distribution:** the same APK serves phones; is GitHub Releases enough, or Play Store / F-Droid
   later (needs a privacy policy and the leanback / touchscreen declarations reviewed)?
3. **Minimum Android:** API 28 like the TV build; fine for your phones?
