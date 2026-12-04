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
  tokens. **The reference is the TV app's own screens** (not the web phone mode): the phone keeps
  the TV's layouts and proportions, scaled for touch by `TvScale` — boxes (buttons, chips) ×1.2,
  type ×1.3, cards from the TV's PosterCard geometry (landscape 114 dp ×1.15, posters 125 dp ×1.3;
  ×1.45 / ×1.6 on tablets). So buttons are the TV's compact 38 dp button (46 dp here) and card
  text the TV's 10.5 / 8.5 sp (13.7 / 11 sp here).
  `ui/phone/PhoneKit.kt` adds the touch versions of the focus-driven TV controls: glass cards
  with the thin white rim and the server's radial glow, the TV button, round glass buttons, press
  feedback (a press dips the element), line glyphs, the bottom sheet, text fields. Glass blurs what
  is behind it on Android 12+ (`Backdrop.kt`).
- **Touch model for TV focus:** a tap *selects* a card (the TV's focus look — white rim, 1.06× —
  and the details block above the rows follows it, with the ambient glow tinted from its art);
  a tap on the selected card, or on the details block, opens Details.

### Why one APK (the earlier `:mobile` module was removed)

The first slice had been a separate `:mobile` app with stock Material 3; it didn't look like
LumenPlay and duplicated the sign-in, Home, resume and player logic. One APK shares every view
model and design component, ships one update channel, and matches the web app, which already does
the same (TV stage on TVs, phone layout on phones). The cost is that the TV APK carries the phone
screens (a few hundred KB of code); nothing in the phone layout runs on a TV.

## What works (slice 1)

- **Sign-in** (first run): the TV Welcome — eyebrow, heading, the three TV connect cards (mark
  tile, white go circle, title + text; stacked upright, side by side in landscape); the code page with the Plex and Jellyfin panes — big code tiles that
  drop in, "Open plex.tv/link", the Jellyfin **server chip** (which server the code is for; tap to
  pick another or type an address), the waiting line with the expiry countdown, and **"Use a
  password"** (pill button → sheet: the same `JellyfinConnect.signInWithPassword` /
  `JellyfinAuth.signIn` as the TV's "Use a password" (#14), for the selected server — or a typed
  address, added first; the password is used once and never stored; a wrong password says "Wrong
  user name or password." and leaves the Quick Connect code running; success stops the polling).
  The TV's button row closes the page: Get new codes (lit), Use a password, Back. Emby: address /
  user / password sheet. Success: the TV's ring + check animation, then Continue.
- **Navigation:** a bottom tab bar on phones and tablets (web phone mode): Home · Movies · Shows
  · search · settings in the TV nav's type, icons and accent dot, on frosted glass. The logo and
  the account chips stay in the top band. Tabs keep their own state (switching saves / restores).
- **Home:** the TV Home — top band (logo · account chips), the details block following the selected card (source + tech chips + "also on", title,
  meta with progress and time left, overview), the ambient glow, and the rows under it as rails
  that snap to cards (TV cards: landscape for Continue Watching / Up Next with the progress line,
  posters with NEW tags and the stacked source marks).
- **Movies / Shows:** the TV's BrowseViewModel (all libraries of the kind merged, server-side sort
  and paging, genres) as a touch grid: title + count, the TV filter pills (All · each library ·
  Sort ▾ · Genre ▾ with option sheets), ≥ 3 poster columns (web grid rule), paging on scroll.
- **Search:** the TV's SearchViewModel with the phone keyboard: a glass search field, recent
  searches, result rows (Movies, Shows, Episodes, People); a person opens their titles.
- **Settings:** the TV's SettingsViewModel / SettingsCatalog: a section list → section pages with
  the TV toggle, value pills opening option sheets (choices, numbers, languages), actions (clear
  caches, resets), the Servers tabs + card (status, account, address, libraries, access, Show in
  LumenPlay, Sign out, Connect → sign-in), and the Home-rows editor (toggles, up / down).
- **Details:** the TV Details — landscape: art on the right fading into the text column; upright:
  art on top. "PLEX also on ◬ Jellyfin", the TV's upper-case title block (sized by length), meta +
  tech chips, overview, progress, the TV buttons (Play / Resume · time left, From start, the
  read-only hint), version chips, episodes as TV cards, cast faces.
- **Player:** the TV's PlayerViewModel (direct play / stream / transcode with fallbacks, resume,
  progress reports to every server — Plex timeline, Jellyfin / Emby sessions — tracks, sleep)
  and video layer, under the TV OSD adapted to touch: title block (source, title, subtitle) with Back, clock · "ends at", the
  dark glass control panel rising from the bottom — chaptered scrubber (drag / tap), times, the
  Audio / Subtitles / Sleep chips, Fit / Fill, the "Playing from … · Direct Play · 4K HEVC" line —
  and −10 / play-pause / +30 in the middle of the picture. Double-tap left / right skips; **pinch
  out / in or the Fit / Fill chip fills the screen or shows the whole picture** (a 16:9 film on a
  ~20:9 phone sits between side bars in Fit). Landscape and immersive while open.
- **Demo mode on phones** (debug builds): `am start -S -n com.ribin.lumenplay/.MainActivity --ez
  demo true [--ez dev_onboarding true]` — the TV's fictional servers and generated artwork, plus
  fictional sign-in codes (no plex.tv, no LAN discovery) and a player preview over the title's
  art (demo mode has no media). Everything in memory; the stored sign-ins are not touched. In demo
  mode the activity also shows over the lock screen (debug builds only), for screenshots.

## Screenshots (demo mode, TV layout vs phone layout)

The TV reference is the TV layout itself on the same phone: `am start -S -n
com.ribin.lumenplay/.MainActivity --ez demo true --es form tv [--ez dev_onboarding true]` (debug
builds; landscape, the 960×540 canvas scaled to the screen). The phone layout: the same without
`--es form tv`. Captured with `adb exec-out screencap -p` on the S22 Ultra; kept out of the repo.

## Not done yet / differences

- Settings actions not on phones yet: OpenSubtitles key / sign-in, Diagnostics, Change Plex
  server, adding a genre row (they say so and point to the TV app). The "Who's watching?" profile
  rows are hidden on phones.
- Collections still open nothing on phones.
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

## Open questions for the user

1. ~~**Plex progress on the phone**~~ — answered 2026-12-04: Plex progress / watched sync is on
   (timeline + scrobble, Settings → Servers "Sync progress & watched"), so Plex and the TV know.
2. **Distribution:** the same APK serves phones; is GitHub Releases enough, or Play Store / F-Droid
   later (needs a privacy policy and the leanback / touchscreen declarations reviewed)?
3. **Minimum Android:** API 28 like the TV build; fine for your phones?
