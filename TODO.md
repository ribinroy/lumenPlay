# LumenPlay — to do (do these together when asked)

Saved 2026-11-28. Order is the suggested order of work.

1. **Test Emby against a real server (throwaway Docker Emby on the Mac).** — *still open (2026-11-28): no Docker on the Mac; running the native Emby Server for macOS was blocked by Claude Code's auto-mode check. Needs the user to allow it or run a server.*
   Run `emby/embyserver` in Docker with a small sample video library, connect it from the app
   (Settings → Servers → Emby → Connect), then check: sign-in, Home rows, Details, Search,
   playback (direct play + transcode), resume, progress / watched sync back to Emby, sign-out.
   Delete the container and volume afterwards. Fix whatever doesn't hold (assumptions: Emby
   accepts Jellyfin-style paths without the `/emby` prefix and the `X-Emby-*` headers).

2. ~~**Keyboard covers the sheet buttons.**~~ — *done (PR #1): errors under the title, right-aligned buttons, hint below; checked on the stick.* In text-entry sheets (Emby Connect, OpenSubtitles
   key / sign-in) the TV keyboard hides the Connect / Save button. Make the sheet scroll so
   the focused field and the action button stay above the keyboard (IME insets).

3. ~~**Emby on the first-run (onboarding) screen.**~~ — *done (PR #1).* Today Emby can only be added from
   Settings → Servers; onboarding shows only Plex + Jellyfin.

4. ~~**Emby intro / credits skip and seek previews.**~~ — *done (PR #1), unit-tested only (needs a real Emby server to confirm).* Both come from Jellyfin-only features
   (media segments, trickplay). Wire Emby's own equivalents (chapter intro markers; Emby
   thumbnail / BIF images) so Emby titles get skip buttons and scrub previews.

5. **Investigate the one-off wrong-position seek.** Once (after the app was backgrounded and
   restored) a seek back to 55:56 landed at 1:28:10; not reproduced in ~15 holds since. Test
   builds log every seek (`-PDEV_LOGS=true`, tag `LumenPlayer`). Try background → restore →
   seek sequences to reproduce.

6. **Refresh the baseline profile.** `app/src/main/baseline-prof.txt` predates the recent
   Home / player / server changes; regenerate it so cold start stays ~0.5 s.

7. ~~**Product demo video (1920×1080, with music).**~~ — *done (2026-11-29): `mock/video/lumenplay-demo.mp4` (84 s, music only) + `lumenplay-demo.webp` in the README.* Needs the user's go-ahead first: the
   background agent was blocked by Claude Code's auto-mode check (unattended installs on the
   stick). Options: approve the background agent, do it in the foreground step by step, or build
   it from `mock/` designs without the stick. Plan: read
   https://github.com/zhuyansen/awesome-claude-video-skills and pick the toolchain (node, ffmpeg,
   headless Chrome are installed); record the real app on the stick in DEMO MODE (fictional
   servers/titles, stored sign-ins untouched) with a `-PTEXTURE_VIDEO=true` build so the player
   captures; story: open with "Need a fresh new UI for your apps?" + a tagline about the app being
   built and run by an agent in the background → setup (onboarding, Plex PIN, Jellyfin Quick
   Connect, Emby card) → features (merged Home, Details, Search, browse, player panel +
   hold-to-seek + online subtitles, Settings, screensaver, updater, LumenTV integration) → end card
   with the chosen icon + github.com/ribinroy/lumenPlay. Original synthesized music (no licensing).
   Restore the stick afterwards (normal build, signed in, on Home). Output in `mock/video/`
   (MP4 + project + README). No Artifacts, no commit.

8. **Release the TV web app as a browser app too ("LumenPlay Web").** — *after the `tv-web` work
   is merged (don't build it in parallel on the same files).* Same code as `tv/web`. Plan, option C:
   - **Hosting:** GitHub Pages (https, a "try it" link; works with Plex's https `plex.direct`
     addresses and https Jellyfin/Emby) **and** a self-hosted package (static zip + small Docker
     image, attached to each GitHub release next to the LG `.ipk`) for LAN http servers —
     https pages can't call http servers (mixed content).
   - **Browser work (~1–2 days):** mouse / touch / hover + scrolling rows; responsive layout
     (desktop page, later phone / tablet); hls.js for the server transcode in Chrome / Firefox;
     verify CORS against Plex / Jellyfin / Emby; tokens in browser storage.
   - Start with mouse support + hls.js + the Pages deploy (fastest shareable link).
   - Name: "LumenPlay Web" (no Plex / Jellyfin in the name).

9. **Short Downloader code for TV installs.** People install on a TV by typing a short number
   into the Downloader app (AFTVnews), not a long GitHub link.
   - First give the APK a **stable URL**: release assets are versioned (`lumenplay-0.3.3.apk`),
     so `releases/latest/download/…` changes every release. Have the release workflow also
     attach a fixed-name copy (`lumenplay.apk`), so
     `https://github.com/ribinroy/lumenPlay/releases/latest/download/lumenplay.apk` always
     points at the newest build. Check the in-app updater isn't confused by two APK assets.
   - The user registers a short code for that URL at aftv.news (their account, so it's theirs).
   - Put the code in the README's Install section (step 3, "enter the APK link") and on the
     release notes.

10. **Let people know (promotion).** Done in the repo: license, Status / known gaps, privacy line,
    issue templates. Before posting: the Downloader code (item 9). The user posts from their own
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

11. **(Later idea) Mobile app — phones / tablets.** Today the Android app is TV-only in practice:
    it installs on phones (leanback / touchscreen not required) but draws a fixed 960×540 landscape
    TV canvas, is built for D-pad focus and has never been tested on a phone. A real mobile app =
    a **separate UI** on the same `:core` (servers, sign-in, merged library, resume, playback
    decisions) and the same Media3 player: portrait + landscape layouts, touch navigation
    (swipeable rows, touch-sized targets), gesture seek / volume / brightness in the player,
    phone-sized cards, maybe Chromecast. The TV app stays as it is. Rough size: 1–3 weeks.
    **Started on branch `mobile-app`:** one APK with two layouts (like the web app): TV layout on
    televisions / touchless boxes, a phone / tablet layout (`ui/phone`) elsewhere, on the same view
    models and design components; the Media3 engine moved to a shared `:player` module. First slice:
    sign-in (incl. Jellyfin user + password), Home, Details, player chrome, demo mode on phones —
    checked on a phone in demo mode. Structure, plan and open questions: `docs/mobile-app.md`.

Then: release v0.3.3 (Emby + FLAC chime + the above).
