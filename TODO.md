# LumenPlay — to do (do these together when asked)

Saved 2026-11-28, cleaned 2026-12-01 (done items removed). Order is the suggested order of work.

1. **Test Emby against a real server (throwaway Docker Emby on the Mac).** — *still open (2026-11-28): no Docker on the Mac; running the native Emby Server for macOS was blocked by Claude Code's auto-mode check. Needs the user to allow it or run a server.*
   Run `emby/embyserver` in Docker with a small sample video library, connect it from the app
   (Settings → Servers → Emby → Connect), then check: sign-in, Home rows, Details, Search,
   playback (direct play + transcode), resume, progress / watched sync back to Emby, sign-out.
   Delete the container and volume afterwards. Fix whatever doesn't hold (assumptions: Emby
   accepts Jellyfin-style paths without the `/emby` prefix and the `X-Emby-*` headers).

2. **Investigate the one-off wrong-position seek.** — *likely cause found (review 2026-12-01): after
   background → restore, seeks made while the player is being rebuilt are dropped before the seek log;
   the bar shows the target, playback reopens at the saved position. Fix in progress on
   `fix/android-player` (see item 6); still needs a check on the stick.* Once (after the app was backgrounded and
   restored) a seek back to 55:56 landed at 1:28:10; not reproduced in ~15 holds since. Test
   builds log every seek (`-PDEV_LOGS=true`, tag `LumenPlayer`). Try background → restore →
   seek sequences to reproduce.

3. **Refresh the baseline profile.** `app/src/main/baseline-prof.txt` predates the recent
   Home / player / server changes; regenerate it so cold start stays ~0.5 s.

4. **Short Downloader code for TV installs.** People install on a TV by typing a short number
   into the Downloader app (AFTVnews), not a long GitHub link.
   - First give the APK a **stable URL**: release assets are versioned (`lumenplay-0.3.3.apk`),
     so `releases/latest/download/…` changes every release. Have the release workflow also
     attach a fixed-name copy (`lumenplay.apk`), so
     `https://github.com/ribinroy/lumenPlay/releases/latest/download/lumenplay.apk` always
     points at the newest build. Check the in-app updater isn't confused by two APK assets.
   - The user registers a short code for that URL at aftv.news (their account, so it's theirs).
   - Put the code in the README's Install section (step 3, "enter the APK link") and on the
     release notes.

5. **Let people know (promotion).** Done in the repo: license, Status / known gaps, privacy line,
    issue templates. Before posting: the Downloader code (item 4). The user posts from their own
    accounts; Claude can draft the posts / pitch emails. Stagger over 1–2 weeks, video / WebP in
    the post itself, answer every comment on day one, "works with Plex / Jellyfin / Emby" (never
    "official").
    | Place | Why | Tip |
    |---|---|---|
    | r/jellyfin, r/selfhosted | Core audience: multi-server, Jellyfin + Plex users | Lead with the merged Home and the version picker; post the WebP/video; check self-promotion rules |
    | r/AndroidTV, r/htpc, r/homelab | TV and home-theatre users | Focus on the player: smoothness, HDR, subtitles |
    | r/PleX, r/emby | Big, stricter about third-party apps | Post as "I built a client", not an ad |
    | Jellyfin's client list (jellyfin.org → Clients) | Permanent, high-trust discovery | PR to their website repo once stable (it lists non-FOSS clients too) |
    | awesome-jellyfin (GitHub list) | Steady trickle of the right users | One-line PR |
    | selfh.st weekly newsletter | Thousands of self-hosters | Free submission form |
    | AFTVnews, XDA (Android TV) | Press covering sideloaded TV apps | Short email pitch with the video |
    | Lemmy (selfhosted@, jellyfin@) | Smaller, very engaged | Same post as Reddit |
    | Show HN (Hacker News) | Developers; star spikes | Later, once install is smooth; mention the TV web app and the source-available code |
    | IzzyOnDroid / F-Droid | Open-source Android stores | **Not available** with PolyForm Noncommercial (they need a FOSS license) |

6. **Code review follow-ups (review 2026-12-01).** Nothing gets pushed or released until the user says so.
    - **Merged locally on branch `review-fixes` (not pushed; all Kotlin + web tests pass):**
      `fix/security-ci-build`, `fix/core`, `fix/android-player`, `fix/web-player`, `fix/phone-gaps`,
      `feat/design-tokens`, `feat/settings-parity`.
    - **Running (due 06:10):** `refactor/android-cleanup` (shrink PlayerViewModel, focus helper, row
      stack, tokens in player/phone, phone wording, phone overview overflow); `feat/shared-spec`
      (shared JSON cases for JUnit + vitest, web logic to match Android, web player settings wiring,
      web player CSS tokens).
    - **Needs the stick / a real TV:** seek-after-restore fix (item 2), Jellyfin stopped reports, OSD
      frame timing; web: Tizen AVPlay suspend/restore, keepalive reports on suspend, Plex transcode stop.
    - **Open decisions:** OpenSubtitles on web now keeps only the session token (no password) — may
      ask to "Sign in again" often; Plex libraries cached 5 min (new server libraries appear late).
    - **Step 3 — later:** screenshot comparison in CI (Roborazzi for Compose, Playwright for web,
      same demo data; report-only first, then fail on differences).
    - **Not chosen:** moving the web app off the shared `ribinroy.github.io` origin.

7. **Cast pages (person page).** Selecting an actor / director in Details opens their own page,
   on every device (TV, phone, web TV, web mobile — same look, LumenPlay style).
   - **About them:** photo, name, known-for / role, birth date + place, short biography.
   - **Their films and shows, including ones not on your servers:** first a row/grid
     **"On your servers"** (titles from Plex / Jellyfin / Emby, matched by IMDb/TMDb id, playable,
     with the usual server marks); then a separate section **"More from <name>"** with the rest of
     their filmography (poster, year, role), not playable — opens a small info sheet
     (overview, year, maybe trailer) instead of Details.
   - **Data:** Jellyfin/Emby have person items (`/Persons`, `/Items?PersonIds=`) and Plex has
     actor tags, but only for titles you own — the full filmography + biography needs an online
     source, most likely **TMDb** (free API key, attribution required; ship the key like
     OpenSubtitles: untracked `local.properties` + a CI secret). Cache per person; works without
     the key by showing only "On your servers".
   - Logic in `:core` (+ the web port) with shared JSON test cases like the rest (matching owned
     titles by provider id, ordering: owned first, then by year/popularity).


8. **Identify / re-identify a title on its server (fix a wrong match).** From Details (long-press /
   "More"), let the user pick the right match for a file, like Jellyfin's **Identify** and Plex's
   **Fix Match**: search by title + year (or paste an IMDb/TMDb id), show candidates with poster and
   year, apply it on the server that owns the file, then refresh Home/Details so de-duplication
   picks it up. Example seen 2026-12-01: the same film is "Thuppakki" on one server and
   "Indian Soldier Never On Holiday" on Plex.
   - Jellyfin/Emby: `GET /Items/RemoteSearch/Movie|Series` → `POST /Items/RemoteSearch/Apply/{id}`
     (admin user needed).
   - Plex: `GET /library/metadata/{id}/matches` → `PUT /library/metadata/{id}/match` — **decision
     needed:** LumenPlay keeps Plex read-only today (guard interceptor); this would be the first
     write. Option: allow only this call, behind a confirm.
   - Same flow on every device (TV, phone, web), logic in core + web port with shared spec cases.
