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

3. **Refresh the baseline profile.** *Done 2026-12-04 (branch `perf/baseline-profile`):* own
   code stays on wildcard rules (they already cover the 2026-12-01 refactors); added ~9k rules
   for library code the main journeys run that the libraries' own profiles miss (coroutines,
   DataStore, OkHttp, Navigation, Coil, …), captured on the `lumen_tv` emulator in demo mode —
   procedure in CLAUDE.md, scripts in `scripts/`. Emulator cold start (no servers, onboarding,
   30 interleaved runs on a busy host): median 709 → 590 ms, noisy. Still to do: confirm cold
   start + first Home moves on the stick; journeys don't cover real decoding (demo can't stream).

4. **Short Downloader code for TV installs.** People install on a TV by typing a short number
   into the Downloader app (AFTVnews), not a long GitHub link.
   - ~~Stable URL~~ **done** (branch `feat/fixed-apk-link`): every release also attaches a
     fixed-name `lumenplay.apk`, so
     `https://github.com/ribinroy/lumenPlay/releases/latest/download/lumenplay.apk` always
     points at the newest build (live from the next tag on). The in-app updater prefers the
     versioned asset; the web updater only looks at .ipk / .wgt. README step 3 uses the link.
   - **Open:** the user registers a short code for that URL at aftv.news (their account, so
     it's theirs).
   - **Open:** put the code in the README's Install section (step 3 has a TODO placeholder) and
     on the release notes.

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

6. **Code review follow-ups (review 2026-12-01).** — *steps 1 + 2 done: merged as PR #22
   (`1957170`), tagged v0.3.11. Stick-tested 2026-12-01 (Home, Details, Search, Settings,
   background/restore, smoothness same as 0.3.9, playback + seek + restore on a Plex title).*
   Still open:
   - **Step 3 — screenshot comparison in CI** (Roborazzi for Compose, Playwright for web, same demo
     data; report-only first, then fail on differences). Not started.
   - **Needs a real device:** Jellyfin "stopped" reports and frame timing on the stick; web on a
     real LG / Samsung TV: Tizen AVPlay suspend/restore, keepalive reports on suspend, Plex
     transcode stop, scrub-knob position.
   - **Decisions:** web OpenSubtitles keeps only the session token (may ask "Sign in again" often;
     alternative: keep the password encrypted); Plex libraries cached 5 min (new libraries appear late).
   - **Small leftovers:** web Prefer HEVC on Plex; web theme music (needs theme-song endpoints);
     `preferredSource` / connection policy are stored but unused on Android (and so not wired on
     web); one-off colours in Settings (left while Settings → Servers is being reworked) and the ones
     with no equal token (screensaver / components); 31 old lint *warnings* still in
     `app/lint-baseline.xml` (ModifierParameter in Settings / player OSD, manifest, banner vector…);
     web phone Home overview: CSS made to wrap inside the gutter, but not yet checked in a browser
     (headless Chrome wouldn't start in the agent session) — check at 390×844 with `?demo`.
     *Done 2026-12-04 (branch `fix/review-leftovers`):* unit tests for `StreamOpener` (via a
     `StreamEngine` interface) and `PlaybackTimeline`; `ThemeSongs.resolve` suspends on the shared
     transport; phone Home chips row gives way on 360 dp ("also on" ellipsizes first); the 13 lint
     errors fixed (baseline regenerated, warnings only); one-off colours equal to a token replaced
     in screensaver / components.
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


8. **Identify / re-identify a title on its server (fix a wrong match).** — *clarified with the user
   2026-12-04.* Example: the same film is "Thuppakki" on Jellyfin and "Indian Soldier Never On
   Holiday" on Plex.
   - **Plex is no longer read-only.** Decision: drop the read-only rule for Plex entirely (not just
     for Fix Match). Remove/relax `PlexReadOnlyGuard` (core + web), the "Plex is read-only" texts in
     Details and Settings → Servers, and the README/CLAUDE.md wording. Follow-up to decide
     separately: turn on Plex progress / watched sync (`/:/timeline`, scrobble), which this unlocks.
     *Done 2026-12-04 (branch `feat/plex-progress-sync`, Android + web):* `/:/timeline` reports
     (playing / buffering / paused / stopped) through the same ProgressReporter queue as Jellyfin, a
     scrobble at a stop past 90 %, card-menu Mark as watched / unwatched (`/:/scrobble`,
     `/:/unscrobble`) on every server that has the title, one "Sync progress & watched" setting;
     shared cases in `spec/cases/progress-sync.json`. Still to check against the real Plex server.
   - **Where:** a "⋯ More" menu on Details, and the card long-press menu (Home, Browse, Search).
     Same on TV, phone, web TV and web mobile.
   - **Actions:**
     - **Identify…** for movies and whole shows (seasons/episodes follow): search by title + year,
       or paste an IMDb/TMDb id; candidates with poster, year and overview; apply.
     - **Refresh metadata** (re-download art/overview without changing the match).
     - **Unmatch** (clear the match).
   - **Both servers:** when the title exists on more than one server, apply the action on **every**
     server that has it, in one go (same IMDb/TMDb ids), then refresh Home/Details so the copies
     merge. Show per-server results ("Plex ✓ · Jellyfin ✓"), and a clear error if one fails (e.g.
     the Jellyfin user isn't an admin).
   - **Server APIs:**
     - Jellyfin/Emby: `GET /Items/RemoteSearch/Movie|Series` → `POST /Items/RemoteSearch/Apply/{id}`;
       refresh `POST /Items/{id}/Refresh`; unmatch = clear ProviderIds via `POST /Items/{id}`. Admin
       user needed — hide the actions when the user isn't one.
     - Plex: `GET /library/metadata/{id}/matches` → `PUT /library/metadata/{id}/match?guid=&name=&year=`;
       refresh `PUT /library/metadata/{id}/refresh`; unmatch `PUT /library/metadata/{id}/unmatch`.
       Owner/admin token needed.
   - Logic in core + the web port with shared spec cases (candidate parsing, cross-server apply
     plan); unit tests with MockWebServer / vitest fakes.
   - **Delete… (admins only)** — branch `feat/delete-media` (2026-12-04): next to Identify in the
     card menu (`CardMenuRules`, so the phone menu gets it too) and Details' More (Delete show… /
     Delete Season N… / Delete episode…). Jellyfin / Emby: `Policy.IsAdministrator` +
     ``EnableContentDeletion` or the item's library in `EnableContentDeletionFromFolders`
     (ancestors); Plex: owner token (`/:/prefs`) + `allowMediaDeletion`. Pick-servers sheet (every
     copy resolved first, none ticked, non-deletable copies greyed with the reason) → confirm
     (title, servers, total size, "can't be undone", Cancel focused, Delete held 2 s) →
     per-server results; deleted copies leave Home / Browse / Search / Details at once.
     `DELETE /Items/{id}`, `DELETE /library/metadata/{ratingKey}`. core `delete/` + web
     `deletePlan.ts` / `mediaDelete.ts`, `spec/cases/delete.json`. Never tried against a real
     server (demo + mock servers only).

9. **(On hold) iOS / iPadOS / Apple TV app.** Possible (Mac + Xcode here; Apple Developer account
   $99/yr for TestFlight / App Store; Plex/Jellyfin clients are allowed there — Infuse, Swiftfin).
   Routes (discussed 2026-12-01):
   - **iPhone / iPad — wrap the web app** (`tv/web` phone layout in a Capacitor-style native shell,
     AVPlayer for video): ~1–2 weeks to TestFlight, identical look for free. No Apple TV (tvOS has no
     web view); MKV / ASS / PGS need the server transcode; add native touches (native player) to pass
     App Store "not just a website" review.
   - **Apple TV (and iOS) — Kotlin Multiplatform `:core` + Compose Multiplatform UI**: ~4–8 weeks;
     move `:core` off Android-only libs (OkHttp in ~15 files → Ktor, DataStore, Keystore SecretBox);
     Compose on tvOS is still immature. Same KMP route as the webOS/Tizen idea in CLAUDE.md.
   - **Native SwiftUI**: 2–3 months and a third UI to keep identical — not recommended.
   - Player notes: AVPlayer = HLS, HEVC, HDR10, Dolby Vision; no MKV direct play or ASS/PGS
     (VLCKit / mpv add size + licence care).
   - Suggested when resumed: web wrap for iPhone/iPad first; KMP only if Apple TV is wanted.

10. **Phone app parity (Android phone layout `ui/phone` vs the TV layout).** User (2026-12-06): "I
    don't see as many options as in the TV app in the mobile app, there's even no update option."
    Audit 2026-12-06 (branch `feat/phone-parity`). Rule: the phone copies the TV look and reuses the
    TV view models / SettingsCatalog — no forked logic.
    - Settings
      - [x] Every SettingsCatalog section and preference row (already catalogue-driven).
      - [ ] About: only "LumenPlay x.y" — missing **Check for updates** (in-app updater), device,
            open-source licences, trademarks, privacy, **Diagnostics → crash reports**, maker credit.
      - [ ] Advanced → Diagnostics: "Not on phones yet" (TV: device / decoders / display / servers sheet).
      - [ ] Subtitles → OpenSubtitles API key / sign-in / remove: "Not on phones yet" (needs a text-field sheet).
      - [ ] Reset all settings / Reset Home rows / Remove account run on one tap (TV: press again to confirm).
      - [ ] Rows that do nothing on phones are shown: Sound (no navigation chime on touch),
            Screensaver (none on phones), Clock / Clock format (no clock in the phone top bar),
            Card size (phone cards are sized from the screen width), Match resolution (only the
            TV player switches modes). Display rows the phone ignored: Watched badges, Blur
            unwatched episode images, Hide unwatched summaries, Theme music, Backdrops.
    - Details
      - [ ] Trailer button (TV: Trailer pill when the server has one).
      - [ ] Theme music, "Watched on …" line, spoiler-hidden summaries, Backdrops off.
      - [ ] Episode long-press card menu (Resume / Play from start / Mark watched / Delete).
      - [x] Version picker, seasons' episode row, cast, More (Identify / Refresh / Unmatch / Delete).
      - Collection link: the TV has none either (collections open from cards).
    - Player
      - [ ] Skip intro / credits button (TV SkipButton).
      - [ ] Up Next card (countdown, Play now / dismiss).
      - [ ] Subtitles → Search online (OpenSubtitles results + download).
      - [ ] Seek previews (trickplay / chapter thumbnails over the scrubber).
      - [ ] Playback info overlay (Settings → Playback info), notices / "Reconnecting…" pill.
      - [ ] Sleep timer expiry → leave the player (TV goes Home).
      - [x] Audio / subtitle track pickers, sleep timer, chapters, resume prompt, zoom.
    - Elsewhere
      - [x] Home rows (shared HomeViewModel + the phone row editor), search (incl. people),
            browse (sort / genre / watched filters), collections, onboarding (Quick Connect / PIN /
            password / address), Who's watching, card menu (watched, Fix Match, Delete).
      - Screensaver: skipped on phones on purpose — phones sleep on their own and there is no
        idle Home on a lock-screened device. Voice search: the phone keyboard's own mic covers it.
