# LumenPlay

**One player for Plex and Jellyfin on Android TV.** Sign in to both servers once, browse one
merged library, and play everything in a single, fast, cinematic player — in the same
dark-glass design language as its sibling launcher, [LumenTV](https://github.com/ribinroy/lumen-TV-releases).

![Home](docs/screenshots/home.jpg)

## Demo

![LumenPlay demo](mock/video/lumenplay-demo.webp)

84-second walkthrough with music: [`mock/video/lumenplay-demo.mp4`](mock/video/lumenplay-demo.mp4).
Every screen is a real capture from an Android TV stick in demo mode (made-up servers and titles).

## Highlights

**One library, two servers**
- Plex (PIN link) and Jellyfin (Quick Connect) sign-in with the same code flow — no typing passwords on a remote.
- Titles that exist on both servers become **one card** with both source marks stacked; the Details
  page offers a **version picker** ("4K HDR · Plex" / "1080p · Jellyfin") with an animated switch and remembers your choice.
- Resume positions follow you across servers; if one copy can't play, LumenPlay **falls back to the other server** and tells you.
- **Show / hide a server** (Settings → Servers): a hidden server stays signed in but nothing from it is loaded or shown.

**Home**
- Separate rows for **Continue Watching**, **Up Next**, Recently Added, Movies, Shows, per-library and genre rows,
  plus opt-in **Collections**, Plex **Watchlist** and Jellyfin **Favourites** — choose and order them in Settings.
- A details block that follows focus, ambient colour from the focused poster, 1.1× focus zoom, skeleton loaders while content arrives.
- **Screensaver** with slow Ken-Burns backdrops from your library.

**Player** (AndroidX Media3)
- Direct play / direct stream / transcode, HDR, audio passthrough, audio & subtitle track picker, subtitle styling.
- **Seek previews** (Plex BIF / Jellyfin trickplay), skip intro/credits, Up Next countdown with the next episode **pre-buffered**.
- Sleep timer, night mode, automatic reconnect after a network hiccup.

**Everything else**
- **Voice search** from the remote's mic key, "Who's watching?" profiles (Plex Home / Jellyfin users), theme music on Details.
- ~60 settings mirroring what Plex and Jellyfin offer, in Lumen's UI; a **Lightweight mode** for low-power devices.
- Works hand in hand with LumenTV: LumenTV picks up the servers you signed in to here, and its Continue Watching cards open straight into LumenPlay.

## Screenshots

_Captured in the debug-only demo mode: every title, poster, server and user below is made up._

| | |
|---|---|
| ![Merged rows](docs/screenshots/home-merged.jpg) Merged rows — stacked Plex + Jellyfin marks | ![Shows](docs/screenshots/shows.jpg) Shows across both servers, filters and sort |
| ![Details](docs/screenshots/details.jpg) Details with episodes and cast | ![Settings](docs/screenshots/settings.jpg) Settings — both servers, signed-in users |
| ![Skeleton](docs/screenshots/skeleton.jpg) Skeleton loaders on first load | ![Screensaver](docs/screenshots/screensaver.jpg) Screensaver |

## Status / known gaps

LumenPlay is young; this is where it stands, honestly:

- **Plex** and **Jellyfin**: sign-in, merged Home, playback, resume and progress sync work, used
  daily. Plex can also be kept strictly read-only (Settings).
- **Emby**: sign-in, browsing and playback are built, and intro / credits skip and seek previews
  are covered by unit tests, but it has **not yet been tested against a real Emby server**.
  Reports welcome.
- **LG webOS / Samsung Tizen app**: in progress (a web app for the TVs' own browsers); not released yet.
- Developed and tuned on one device (a 2 GB Android TV stick). Other devices should work, but
  [tell me](https://github.com/ribinroy/lumenPlay/issues) if something looks or plays wrong.

## Install

### On a TV (no computer, no USB debugging)
1. On the Android TV / Google TV device, install **Downloader** (by AFTVnews) from the Play Store.
2. Allow it to install apps: **Settings → Apps → Security & restrictions** (on some devices
   **Device Preferences → Security**) → **Unknown sources** → turn on **Downloader**.
3. Open Downloader and enter the APK link from the
   [latest release](https://github.com/ribinroy/lumenPlay/releases/latest) (`lumenplay-<version>.apk`).
   Tip: make a short link (e.g. bit.ly) first — much easier to type with a remote.
4. Install, then open LumenPlay.
5. Sign in with the on-screen codes: Plex at **plex.tv/link**, Jellyfin with **Quick Connect**.

**Other ways**
- **Send Files to TV** (Play Store) on your phone and the TV: send the APK over Wi-Fi, open it on the TV.
- **USB stick**: copy the APK, plug it into the TV device and open it with a file manager
  (e.g. File Commander, X-plore).
- **From a computer**: `adb install lumenplay-<version>.apk`.

**Updates** install from inside the app: **Settings → About → Check for updates**.

Requires Android TV 9+ (API 28). Developed and tuned on a 2 GB waipu.tv stick.

## Privacy & security

- **No tracking, analytics, ads or crash reporting.** LumenPlay talks only to your own servers
  and, for specific features: plex.tv (Plex sign-in, watchlist), GitHub (update check),
  OpenSubtitles (only when you search for subtitles), and ipapi.co + Open-Meteo (the
  screensaver's weather; approximate location from your IP).
- Sign-in tokens are encrypted on the device (Android Keystore, AES-GCM), sent only as headers, and never logged.
- Plain HTTP is only allowed to servers on your local network.
- Plex can be used strictly **read-only**: LumenPlay keeps its own resume memory and never writes progress or watched state back.
- The LumenTV link only answers LumenTV builds signed with the pinned release certificate.

## Building

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ANDROID_HOME=~/Library/Android/sdk \
  ./gradlew :core:testDebugUnitTest :app:assembleDebug
```

Kotlin · Jetpack Compose for TV · Media3 · Coil · OkHttp. The `core` module is UI-free (clients,
auth, library merge, resume) so a future web client can reuse it. Releases: see [RELEASING.md](RELEASING.md).

## Credits

Designed and built by **Ribin Roy** — [ribinroy.com](https://ribinroy.com) · [github.com/ribinroy](https://github.com/ribinroy).

Plex, Jellyfin and Emby are trademarks of their respective owners; LumenPlay is an independent client.

## License

LumenPlay is **source-available** under the [PolyForm Noncommercial License 1.0.0](LICENSE).

- **Free for personal, hobby, research, educational and nonprofit use**: use it, read the code,
  change it and share it, for no money.
- **Commercial use needs a paid license**: selling LumenPlay or a modified version, bundling it
  with a product or device, or using it in a business. Contact via [ribinroy.com](https://ribinroy.com)
  for commercial licensing.

**Name and logo:** "LumenPlay" and the LumenPlay logo are not covered by the license. Modified
versions you share must use a different name and logo, and must not suggest they come from or are
endorsed by LumenPlay.

