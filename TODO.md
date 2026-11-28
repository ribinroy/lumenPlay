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

7. **Product demo video (1920×1080, with music).** Needs the user's go-ahead first: the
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

Then: release v0.3.3 (Emby + FLAC chime + the above).
