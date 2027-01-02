# LumenPlay

**One player for Plex, Jellyfin and Emby.** Sign in to your servers once, browse one merged
library, and play everything in a single, fast, cinematic player — on **Android TV**, **LG** and
**Samsung** TVs, and in your **browser**. Same dark-glass design language as its sibling
launcher, [LumenTV](https://github.com/ribinroy/lumen-TV-releases).

**▶ Try it in your browser: [ribinroy.github.io/lumenPlay](https://ribinroy.github.io/lumenPlay/)**
— connect your own server, or open the **[demo](https://ribinroy.github.io/lumenPlay/?demo)**
(made-up titles, nothing to sign in to). Arrow keys + Enter, or the mouse.

![Home](docs/screenshots/home.jpg)

## Demo

![LumenPlay demo](mock/video/lumenplay-demo.webp)

84-second walkthrough with music: [`mock/video/lumenplay-demo.mp4`](mock/video/lumenplay-demo.mp4).
Every screen is a real capture from an Android TV stick in demo mode (made-up servers and titles).
Or click through it yourself: **[live demo in the browser](https://ribinroy.github.io/lumenPlay/?demo)**.

## Platforms

| Where | What | Get it |
|---|---|---|
| **Android TV / Google TV** | The main app (Kotlin, Compose for TV, Media3) | APK from [Releases](https://github.com/ribinroy/lumenPlay/releases/latest) — see [Install](#install) |
| **Android phones, music only** | LumenMusic: the music player of the same code as an app of its own, next to LumenPlay or without it | `lumenmusic-<version>.apk` from [its releases](https://github.com/ribinroy/lumenPlay/releases?q=LumenMusic&expanded=true) |
| **LG webOS** (2020 TVs on) | The TV web app, packaged as an `.ipk`; uses the TV's own video pipeline | `lumenplay-<version>-lg-webos.ipk` from [Releases](https://github.com/ribinroy/lumenPlay/releases/latest), installed in Developer Mode — see [Install](#lg--samsung-tvs-browser-home-server) |
| **Samsung Tizen** (2019 TVs on) | The same web app as a `.wgt`; plays through Samsung's AVPlay | Sideload with a Samsung certificate — [tv/README.md](tv/README.md#package-and-install) |
| **Browser** | The same web app on GitHub Pages | [ribinroy.github.io/lumenPlay](https://ribinroy.github.io/lumenPlay/) (servers need https) |
| **Home server** (Docker / Portainer) | The browser version as a small nginx image, served over http on your network | [Docker](#docker) |

LG, Samsung, the browser and the Docker image are one TypeScript web app in [`tv/web`](tv/web)
(~60 KB, no framework); the Android app is native. See [tv/README.md](tv/README.md) for what the
web app does and its known gaps.

## Highlights

**One library, every server**
- Plex (PIN link) and Jellyfin (Quick Connect) sign-in with the same code flow — no typing passwords on a remote; Emby with a one-time sign-in (the password is never stored).
- Titles that exist on both servers become **one card** with both source marks stacked; the Details
  page offers a **version picker** ("4K HDR · Plex" / "1080p · Jellyfin") with an animated switch and remembers your choice.
- Resume positions follow you across servers; if one copy can't play, LumenPlay **falls back to the other server** and tells you.
- **Show / hide a server** (Settings → Servers): a hidden server stays signed in but nothing from it is loaded or shown.
- **Sign in another device** (Settings → Servers → Jellyfin → Sign in a device): type the Quick Connect code another
  device shows (Jellyfin web, a TV app, another LumenPlay) and it signs in as your Jellyfin user — no password typed there.
- Hold OK on any card for a menu: play from start, details, **mark as watched / unwatched** (Jellyfin / Emby).

**Home**
- **Continue Watching**: every movie and episode in progress, then the next episode of the shows you follow (or a
  separate **Up Next** row: Settings → Home → Next episodes in Continue Watching). Then Recently Added, Movies, Shows, per-library and genre rows,
  plus opt-in **Collections**, Plex **Watchlist** and Jellyfin **Favourites** — choose and order them in Settings.
- **Missing and upcoming episodes** on a show's page (Jellyfin / Emby): greyed out among the real ones, "Not on your server"
  or "Airs 14 Jan"; never played, counted or marked. Settings → Display → Show missing episodes.
- A details block that follows focus, ambient colour from the focused poster, 1.1× focus zoom, skeleton loaders while content arrives.
- **Screensaver** with slow Ken-Burns backdrops from your library.

**Requests** (optional, with your own Seerr, Jellyseerr or Overseerr)
- Search shows titles you don't have in a **"Not in your library"** row; their page has the cast, where a request
  stands, and **Request**: a movie in one press, a show by season, in 4K where the server and your account allow it.
- **My requests** lists what you asked for, with its state, and cancels what is still waiting. Optional Home rows: Trending, My requests.
- Connect it in Settings → Servers → Requests, with your Plex or Jellyfin account, an account of the server, or its API key
  ([what works where](#requests)). Without one, nothing about requests is shown.

**Player** (AndroidX Media3)
- Direct play / direct stream / transcode, HDR, audio passthrough, audio & subtitle track picker, subtitle styling.
- **Seek previews** (Plex / Emby BIF, Jellyfin trickplay), skip intro / credits / recap, Up Next countdown with the next episode **pre-buffered**.
- Playback speed from 0.75× to 2× with the pitch kept; it stays for the next episode of the show.
- **“Still watching?”**: after 3 episodes in a row that nobody touched, the player pauses and asks (Settings → Playback: off / 2 / 3 / 4).
- Sleep timer, night mode, automatic reconnect after a network hiccup.
- **Language per show**: pick an audio or subtitle language (or subtitles off) in one episode and
  the show's other episodes use it too; a movie keeps its own. Per profile, on this device.
- **Subtitle timing**: shift a subtitle that doesn't line up, earlier or later in 0.1 s steps (Player →
  Subtitles → Timing); remembered per title and per subtitle track.
- **Online subtitles**: search from the player and add them without leaving it — your own server
  finds and keeps them (Plex's on-demand subtitles; Jellyfin / Emby with their OpenSubtitles plugin).
  Nothing in your language? Pick another one on the search sheet, just for this title.
- **Watch together** (Jellyfin): start a group from Details or the player, or join one from the Home banner;
  play, pause, seek and the next episode act for everyone. Uses Jellyfin's SyncPlay, so Jellyfin's own apps can be
  in the same group. A title on both servers plays from its Jellyfin copy. Not for Plex (its Watch Together has no
  public API) or Emby (nothing compatible). Your Jellyfin user needs SyncPlay access (Dashboard → Users).
  Everyone in a group plays at 1×. Not in the Kids profile: someone else picks what a group watches.

**Live TV** (Jellyfin / Emby with a tuner or IPTV source; the tab only shows when your server offers it to you)
- A **channel list** (logo, number, what's on with its progress, what's next; the server's favourites first) and a
  **guide** by channel and time. Optional **On now** row on Home (Settings → Home screen, off by default).
- Channel up / down with the arrows or the remote's CH keys, last channel, pause and rewind within what the server has
  kept since you tuned in, **Live** to catch up, sleep timer. Nothing is marked as watched, and the tuner is given back as
  soon as you leave, change channel or put the app in the background.
- Plex Live TV isn't supported: Plex documents no way to give a tuner back.

**Music** (the music libraries of Plex, Jellyfin and Emby as one)
- For you, albums, artists, songs, playlists and **folders** as they lie on the server; an album on two servers is shown once.
- Now playing with the queue, shuffle, repeat and **lyrics**; on a phone, swipe the cover for the next song. A mini player stays on every music page.
- Hearts are the server's own favorites (Jellyfin / Emby; Plex has none for music).
- On Android phones also as an app of its own: [LumenMusic](#lumenmusic).

**Everything else**
- **Voice search** from the remote's mic key, "Who's watching?" profiles (Plex Home / Jellyfin users), theme music on Details.
- **Kids profile**: Settings → Kids adds "Kids" to "Who's watching?". It shows only titles up to the
  age rating you choose (titles without a rating stay hidden unless you allow them), and leaving it
  needs a 4-digit PIN. There is no Live TV in Kids: a channel changes programme while it plays, and guides
  often have no ratings. Requests are off in Kids too. It is a filter inside LumenPlay, not a lock on your
  server or on other apps.
- ~60 settings mirroring what Plex and Jellyfin offer, in Lumen's UI; a **Lightweight mode** for low-power devices.
- Works hand in hand with LumenTV: LumenTV picks up the servers you signed in to here, and its Continue Watching cards open straight into LumenPlay.

## Screenshots

_Captured in demo mode, in the browser version (skeleton and screensaver: Android TV). Every title, poster, album,
server and user below is made up._

| | |
|---|---|
| ![Merged rows](docs/screenshots/home-merged.jpg) Merged rows — stacked Plex + Jellyfin marks | ![Shows](docs/screenshots/shows.jpg) Shows across both servers, filters and sort |
| ![Details](docs/screenshots/details.jpg) Details with cast and extras | ![Settings](docs/screenshots/settings.jpg) Settings — Plex, Jellyfin and Emby |
| ![Skeleton](docs/screenshots/skeleton.jpg) Skeleton loaders on first load | ![Screensaver](docs/screenshots/screensaver.jpg) Screensaver |
| ![Music](docs/screenshots/music.jpg) Music from every server | ![Now playing](docs/screenshots/music-playing.jpg) Now playing with the queue |

## LumenMusic

**The music player on its own, for Android phones.** The same code as LumenPlay's Music, without the video: install it
next to LumenPlay or instead of it.

| | | |
|---|---|---|
| ![For you](docs/screenshots/phone-music.jpg) For you, with the mini player | ![Albums](docs/screenshots/phone-albums.jpg) Albums from every server | ![Now playing](docs/screenshots/phone-playing.jpg) Now playing |

_The same pages in LumenPlay's browser version on a phone. LumenMusic has its own, shorter tab bar: Music, Favorites, Search, Settings._

- Sign in to Plex, Jellyfin or Emby, or all three: their music becomes one library.
- Plays on with the screen off; controls in the notification, on the lock screen and on headphones.
- Tells the server what you play, so play counts and "Jump back in" stay right everywhere (can be turned off).
- A song on two servers: you choose which one plays it.
- Its own sign-in, settings and updates. No Kids profile and no age filter.

Get it: [LumenMusic releases](https://github.com/ribinroy/lumenPlay/releases?q=LumenMusic&expanded=true), then see [Install](#install).

## Status / known gaps

LumenPlay is young; this is where it stands, honestly:

- **Plex** and **Jellyfin**: sign-in, merged Home, playback and resume work, used daily.
  Progress and watched state sync back to every server (Plex timeline / scrobble, Jellyfin / Emby
  playback reports) while Settings → Servers "Sync progress & watched" is on (default).
- **Emby**: sign-in, browsing and playback are built, and intro / credits skip and seek previews
  are covered by unit tests, but it has **not yet been tested against a real Emby server**.
  Reports welcome.
- **LG webOS app**: runs on a real webOS 6 TV; the `.ipk` is attached to every release, installed
  with Developer Mode. Not in LG's store.
- **Samsung Tizen app**: built (Samsung's AVPlay player), **not yet tested on a real Samsung TV**.
- **Browser version**: live on GitHub Pages; your server must be reachable over **https**
  (browsers block https pages from calling `http://` servers). Plex usually just works.
- On the TV / browser app, MKV / audio-track support depends on the TV model; files a TV can't
  open fall back to the server's transcode.
- Developed and tuned on one device (a 2 GB Android TV stick). Other devices should work, but
  [tell me](https://github.com/ribinroy/lumenPlay/issues) if something looks or plays wrong.

## Install

### On a TV (no computer, no USB debugging)
1. On the Android TV / Google TV device, install **Downloader** (by AFTVnews) from the Play Store.
2. Allow it to install apps: **Settings → Apps → Security & restrictions** (on some devices
   **Device Preferences → Security**) → **Unknown sources** → turn on **Downloader**.
3. Open Downloader and enter this link — it always serves the newest release:
   `https://github.com/ribinroy/lumenPlay/releases/latest/download/lumenplay.apk`
   <!-- TODO: register a Downloader short code for the link above at aftv.news and put it here -->
   Or type the Downloader code **TODO** (short code — coming soon).
4. Install, then open LumenPlay.
5. Sign in with the on-screen codes: Plex at **plex.tv/link**, Jellyfin with **Quick Connect**.

**Other ways**
- **Send Files to TV** (Play Store) on your phone and the TV: send the APK over Wi-Fi, open it on the TV.
- **USB stick**: copy the APK, plug it into the TV device and open it with a file manager
  (e.g. File Commander, X-plore).
- **From a computer**: `adb install lumenplay.apk` (same link as above).

**Updates** install from inside the app: **Settings → About → Check for updates**.

**LumenMusic** (phones): open [its releases](https://github.com/ribinroy/lumenPlay/releases?q=LumenMusic&expanded=true) on the phone, take the newest
`lumenmusic-<version>.apk`, allow the browser to install apps and open the file. It has its own
sign-in and settings, and updates itself the same way. It plays music libraries; it has no Kids profile and
no age filter, so leave it off a child's phone.

**Check a download** (optional): every release APK and `.ipk` has a signed build-provenance
attestation, so `gh attestation verify lumenplay.apk -R ribinroy/lumenPlay` (GitHub CLI) confirms
it was built by this repo's release workflow. See [RELEASING.md](RELEASING.md#verifying-a-download).

### LG / Samsung TVs, browser, home server
- **LG**: download `lumenplay-<version>-lg-webos.ipk` from the
  [latest release](https://github.com/ribinroy/lumenPlay/releases/latest), then install it with
  LG's Developer Mode: turn on the **Developer Mode** app on the TV (free LG developer account),
  `npm i -g @webos-tools/cli`, `ares-setup-device` (the TV's IP + passphrase), then
  `ares-install -d <tv> lumenplay-<version>-lg-webos.ipk`. Details in [tv/README.md](tv/README.md#package-and-install).
- **Samsung**: build and sideload from [`tv/`](tv/README.md#package-and-install) (needs a Samsung
  certificate for your TV); step-by-step there.
- **Browser**: just open [ribinroy.github.io/lumenPlay](https://ribinroy.github.io/lumenPlay/).
  Keyboard in the player: **Space** / **K** play / pause, **← / →** or **J / L** back / forward
  (hold to glide), **M** mute, **F** full screen, **Shift+N** next episode,
  **<** / **>** slower / faster, **Esc** back.
  ↑ / ↓ move into the controls; there ← / → walk them.
- **Home server**: `docker run -d -p 8095:80 ghcr.io/ribinroy/lumenplay-web:latest` (or the
  compose file in Portainer) → open `http://<server-ip>:8095`; works with `http://` servers on
  your network. Settings and help text: [Docker](#docker).

Requires Android TV 9+ (API 28). Developed and tuned on a 2 GB waipu.tv stick.

## Docker

The browser version as a small nginx image, for a home server: every device on your network
opens it in a browser. Published with every release as `ghcr.io/ribinroy/lumenplay-web`
(`:latest` and `:X.Y.Z`, amd64 + arm64).

**Run it**

```sh
docker run -d --name lumenplay-web -p 8095:80 --restart unless-stopped \
  ghcr.io/ribinroy/lumenplay-web:latest
```

Then open `http://<server-ip>:8095`.

**Compose / Portainer:** use [`tv/docker/docker-compose.yml`](tv/docker/docker-compose.yml):
`docker compose up -d` next to it, or in Portainer: Stacks → Add stack → paste it → Deploy.

**Settings** (environment variables, read at every start; no rebuild):

| Variable | What it does |
|---|---|
| `LUMENPLAY_SERVERS` | Which sign-ins to offer: any of `plex,jellyfin,emby`, comma separated. Empty = all three. |
| `JELLYFIN_URL` | One fixed Jellyfin server, e.g. `http://192.168.0.20:8096`: no server picker and no typed address. With `LUMENPLAY_SERVERS=jellyfin` the app opens straight on the Quick Connect code. |

```sh
docker run -d --name lumenplay-web -p 8095:80 --restart unless-stopped \
  -e LUMENPLAY_SERVERS=jellyfin -e JELLYFIN_URL=http://192.168.0.20:8096 \
  ghcr.io/ribinroy/lumenplay-web:latest
```

**Update:** `docker pull ghcr.io/ribinroy/lumenplay-web:latest`, then recreate the container
(compose: `docker compose pull && docker compose up -d`; Portainer: open the stack → **Pull and
redeploy**).

**Build it yourself:** from a checkout, `docker build -f tv/docker/Dockerfile -t lumenplay-web .`
(or swap `image:` for the `build:` line in the compose file and run `docker compose build`).

**Help text:** the image explains itself. `docker run --rm ghcr.io/ribinroy/lumenplay-web help`
prints:

```text
LumenPlay web — the LumenPlay TV app's browser version, served by nginx on your home network.

Run
  docker run -d --name lumenplay-web -p 8095:80 --restart unless-stopped \
    ghcr.io/ribinroy/lumenplay-web:latest
  then open http://<server-ip>:8095 (it redirects to /lumenplay/).

  Compose / Portainer: use tv/docker/docker-compose.yml from the repo
  (Portainer: Stacks → Add stack → paste it → Deploy).

Settings (environment variables, read at every start; no rebuild)
  LUMENPLAY_SERVERS  which sign-ins to offer: any of plex,jellyfin,emby
                     (comma separated; empty = all three)
  JELLYFIN_URL       one fixed Jellyfin server, e.g. http://192.168.0.20:8096: no server picker
                     and no typed address. With LUMENPLAY_SERVERS=jellyfin the app opens straight
                     on the Quick Connect code (empty = people choose a server)
  SEERR_URL          your Seerr / Jellyseerr / Overseerr, e.g. http://192.168.0.20:5055, for
                     Requests in a browser: reached through this site at /lumenplay/seerr, because
                     it allows no other site (empty = off; use an IP address)
  example: docker run -d -p 8095:80 -e LUMENPLAY_SERVERS=jellyfin \
             -e JELLYFIN_URL=http://192.168.0.20:8096 ghcr.io/ribinroy/lumenplay-web:latest

Ports
  80 inside the container. Map any free port on the host, e.g. -p 8095:80.

Good to know
  - Static files only (plus the way to SEERR_URL, if set): each browser talks to your Plex /
    Jellyfin / Emby directly, and sign-ins stay in that browser's storage. Nothing is stored in the container (no volume needed).
  - Served over plain http on your own network, it can reach http:// servers (an https site
    can't, because browsers block mixed content).
  - Subtitle search (Player → Subtitles → Search online…) goes through your Plex / Jellyfin / Emby
    server; Jellyfin and Emby need their OpenSubtitles plugin for it. It searches your preferred
    subtitle languages; the language button on the search sheet tries another one for that title.
  - Update: docker pull ghcr.io/ribinroy/lumenplay-web:latest, then recreate the container
    (compose: docker compose pull && docker compose up -d; Portainer: Pull and redeploy).
  - Tags: :latest and :X.Y.Z for every release (amd64 + arm64).

Commands
  docker run --rm ghcr.io/ribinroy/lumenplay-web help    this text
  docker logs lumenplay-web                              the settings in effect at start

More: https://github.com/ribinroy/lumenPlay#docker
```

At every start the container also logs the settings in effect and where to open it
(`docker logs lumenplay-web`). Sharing a domain with Jellyfin behind a Cloudflare tunnel or a
reverse proxy: see [tv/README.md → Same domain as Jellyfin](tv/README.md#same-domain-as-jellyfin-cloudflare-tunnel).

## Requests

LumenPlay sends requests to a [Seerr](https://github.com/seerr-team/seerr), Jellyseerr or Overseerr you run at
home; that server decides what happens next (approval, quotas, downloads). Connect it in Settings → Servers → Requests.

| | Sign in with | Address |
|---|---|---|
| Android TV, phones, tablets | your Plex or Jellyfin account, username / email and password, or the API key | the server's own, e.g. `192.168.0.20:5055` |
| LG / Samsung TV | the API key, then the user to request as | the server's own |
| Browser | your Plex or Jellyfin account, username / email and password | **the same address as LumenPlay** (below) |

- **The API key has admin rights**: whoever has the TV's app data could manage the request server, and requests skip
  approval if you pick an admin as the user. Use an account wherever you can. LG and Samsung TVs can only use the key,
  because their web apps can't keep the server's session cookie; some models may not let an app talk to the server at all
  (LumenPlay says so when it can't connect).
- **In a browser** the request server has to share LumenPlay's address: these servers send no CORS headers, so a
  browser won't let another site use them. The Docker image does it with `SEERR_URL`; behind your own reverse proxy,
  forward `/lumenplay/seerr/api/v1/` to `http://<seerr>:5055/api/v1/` and enter `https://<your-address>/lumenplay/seerr`.
  The public copy on GitHub Pages can't use requests. Whoever can open LumenPlay there can then also reach that
  server's API (it still asks for a sign-in): keep it in mind if the address is open to the internet.
- **Kids** has no requests: no search row, Home rows or request pages, and nothing is sent. The connection stays in Settings
  (behind the PIN) and works again when you leave Kids.
- With "CSRF protection" on, the server refuses requests from other apps, LumenPlay's too.
- Not tested yet against a real server: built from Seerr's API description and source (v3.5.2) and checked with a fake one.

## Privacy & security

- **No tracking, analytics, ads or crash reporting.** LumenPlay talks only to your own servers
  (posters of titles you can request come from TMDB's image server, as in Seerr)
  and, for specific features: plex.tv (Plex sign-in, watchlist), GitHub (update check), and
  ipapi.co + Open-Meteo (the screensaver's weather; approximate location from your IP).
  Subtitle search is done by your own server.
- Sign-in tokens are encrypted on the device (Android Keystore, AES-GCM), sent only as headers, and never logged.
- Plain HTTP is only allowed to servers on your local network.
- LumenPlay writes to your servers only to keep them in sync — playback progress and watched state (Settings → Servers "Sync progress & watched"; off = nothing is reported, LumenPlay keeps its own resume memory) and "Mark as watched / unwatched" from a card — and changes a server's library only when you ask it to: Identify / Refresh metadata / Unmatch.
- The LumenTV link only answers LumenTV builds signed with the pinned release certificate.

## Building

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ANDROID_HOME=~/Library/Android/sdk \
  ./gradlew testDebugUnitTest :app:assembleDebug
```

`-PMUSIC_APP=true` makes the same tasks build LumenMusic instead (output in `app/build/music`).

Kotlin · Jetpack Compose for TV · Media3 · Coil · OkHttp. The `core` module is UI-free (clients,
auth, library merge, resume); `player` is the Media3 engine. On top: `data` (what the app does without a
screen), `ui` (theme and shared components), `music`, `titles` (shared by both layouts), `settings`,
`video`, `phone`, and `app` (the TV screens and the navigation).

The TV / browser web app:

```bash
cd tv/web && npm install
npm run dev     # http://localhost:5173/?demo
npm test
npm run build   # LG / Samsung build; VITE_TARGET=browser npm run build for the browser version
```

Releases: see [RELEASING.md](RELEASING.md).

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

