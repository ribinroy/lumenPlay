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
  Up Next (next episode of followed shows), then Recently Added / Movies / Shows / per-library /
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

## Planned architecture
- **Core module (UI-free):** Plex client + PIN auth + server discovery; Jellyfin client + Quick
  Connect + LAN discovery; encrypted token storage; merged library model with de-duplication by
  IMDb/TMDb IDs (Plex `Guid` with `includeGuids=1`, Jellyfin `ProviderIds`); progress sync.
- **Player:** AndroidX Media3 / ExoPlayer. Per-item direct-play vs server transcode decision;
  audio/subtitle track selection; HDR + audio passthrough where the device supports it.
- **Progress reporting to the owning server:** Plex `/:/timeline` + scrobble; Jellyfin
  `/Sessions/Playing`, `/Sessions/Playing/Progress`, `/Sessions/Playing/Stopped`.
- **UI:** Compose for TV, LumenTV's dark-glass design language (Manrope, glass focus, ambient colour).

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

## Notes / constraints
- Remote (outside-home) Plex streaming rules may depend on the Plex account type; LAN playback is
  the baseline.
- Target device: waipu.tv stick (Android 11, ~2 GB RAM, 32/64-bit) — keep it light.
- Toolchain & device setup: see `../waipu-tv-dashboard/CLAUDE.md` (JDK 17, Android SDK, adb).
- Git: commit per fix/feature; never push unless asked. Not yet on GitHub (create a private repo
  when ready; releases could follow the LumenTV pattern — private code, public releases repo).
