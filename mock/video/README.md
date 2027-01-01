# LumenPlay product demo video

`lumenplay-demo.mp4`: 1920×1080, 30 fps, H.264 + AAC, **84 s**, with original synthesized music and
**no voice-over**: the captions carry the message.

A lighter animated preview, `lumenplay-demo.webp` (800 px, 10 fps, no sound, ~12 MB), is embedded in the
repo README.

Every app screen in the video is a **real screencap from the waipu stick**, taken while the app
ran in **DEMO MODE**. That mode swaps in two made-up servers ("Home Server" and "Media Room") with
made-up titles, people and generated artwork. No real library, title, sign-in or address appears.
The film playing in the player ("Paper Lanterns") is also invented: a procedurally generated
night-harbour clip (`demo-server/film.py`).

## Structure: question, then answer

Each section asks a problem first and the demo answers it. A section opens with its **question big
in the centre** of the ambient background (on a downbeat, read for about a second). On beat 3½ the framed app screen **zooms in** to its place while the question glides
down and shrinks into the caption title under it; both land on the next downbeat, together with a
crash in the music. The chapter eyebrow and the **answer** line then fade in under the question,
and the screen **holds still** for the rest of the section (no push-in: every shot is the whole
capture). Inside a section the shots cross-fade (0.22 s), so the UI's focus moves read as motion.
At the end of a section everything fades out in 0.5 s and the next question opens on a clean
background.

## Scenes (timeline.py: 120 BPM, bars of 2.0 s; every scene starts on a bar line)

| Time | Scene | Question / title → answer (caption) | Source |
|---|---|---|---|
| 0–2 | Count-in (stomp, stomp, clap) over faint, drifting app screens | | blurred captures |
| 2–10 | **01 Smooth**: details → the player's glass control panel, focus moving | "Laggy, stuttery TV apps?" → fluid and instant, even on a modest TV stick | capture (TextureView) |
| 10–18 | **02 One app**: merged Home (Continue Watching, Up Next, rows) | "Three servers. Three different apps?" → one client; Continue Watching + Up Next merged | capture |
| 18–22 | Logo drop (impact on the downbeat), LumenPlay wordmark | "One fluid player for Plex, Jellyfin & Emby." | `scenes/logo.html` |
| 22–34 | **03 Sign-in**: first-run cards → Plex link code + Jellyfin Quick Connect → Emby sign-in | "Sign in the easy way" → link codes; Emby signs in once | captures |
| 34–42 | **04 Subtitles**: track sheet → "Search online…" → results → subtitles on screen | "No subtitles?" → find them online | capture |
| 42–48 | **05 Versions**: details with the version picker, then a show's episodes | "Same movie on two servers?" → shown once, pick the version | capture |
| 48–56 | **06 Library**: Movies / Shows grids, then search typed ("glass") | "Hunting through three libraries?" → one grid, one search | capture |
| 56–66 | **07 Control**: Settings → Servers tabs, Home rows toggled | "Do you want to be in control?" → your servers, rows, order | capture |
| 66–74 | **08 Screensaver**: screensaver (clock + weather), then About → Check for updates | "Snoozed?" → artwork, time, weather; updates in one click | capture (place label painted out) |
| 74–84 | End card: the mark, LumenPlay, github.com/ribinroy/lumenPlay, tagline | | text + logo |

Shot changes inside a section sit on the beat grid (0.5 s steps, counted from the screen landing).

## Re-render (no stick needed)

```sh
./make_video.sh                            # full render -> lumenplay-demo.mp4 (~3 min)
./make_video.sh --preview                  # 960x540 check into a temp dir
MUSIC=/path/to/track.wav ./make_video.sh   # your own track instead of music.py
```

`MUSIC` takes any audio file ffmpeg can read (wav, mp3, m4a…). The video is 84 s: a longer track is
cut with a short fade, a shorter one leaves the end silent. Everything is timed to a 120 BPM grid
(2.0 s bars; big moments at 18 s and 74 s; each screen lands one bar after its section starts),
so a 120 BPM track that starts on the downbeat lines up best.

Needs python3 with numpy + Pillow, ffmpeg (no drawtext needed: all text is rendered to PNG by
headless Chrome), Google Chrome. The steps:

1. `render_assets.sh OUT`: headless Chrome renders every text layer of `scenes/text.html`
   (`text.html?list` names them; Manrope, transparent PNG) and `scenes/logo.html?t=…`
   (41 logo frames, 1.35 s at 30 fps).
2. `music.py OUT.wav`: the music (see below). Skipped when `MUSIC` is set.
3. `compose.py CAPTURES ASSETS AUDIO OUT.mp4`: numpy/Pillow compositor. It draws an ambient glow
   background per chapter, the title-led transitions, the framed TV picture (rounded corners, rim,
   soft shadow), cross-fades and captions, and pipes raw frames to ffmpeg (x264 CRF 17). The audio
   is AAC-encoded first with a 2.5 s fade at the end, decoded and re-encoded at a corrected
   volume until its decoded peak sits at about −1 dBFS (AAC overshoots a −1 dBFS master by 1–3 dB).
   `--still T` writes one frame as a PNG, for checking a moment:
   `python3 compose.py captures ASSETS AUDIO.wav out.png --still 15.6`.

To change copy, edit `QA` (questions, answers, chapters) and `ASSETS` in `scenes/text.html`. To
change timing, edit the section bars in `timeline.py` (music and picture both follow it), the
shots in `SCENES` in `compose.py`.

## Music

`music.py` writes an original track, synthesized from scratch with numpy: no samples, no downloaded
or licensed audio (a few seconds to render). It is a **pop-punk arena anthem** at **120 BPM**, in
**C minor** resolving to **E-flat major** at the end card, on the same grid as the picture
(`timeline.py`). Written in the spirit of a stomping stadium anthem; melody, chords and structure
are its own.

- big drums: a heavy kick, a huge snare sent to its own 1.6 s "arena" room reverb, gang claps
  (five clappers a few ms apart), floor stomps, toms for the fills
- synthesized distorted power-chord guitars (root, fifth, octave through a pick envelope and an
  amp-style drive, then a cabinet filter), double-tracked left / right: **palm-muted 8ths** in the
  verses, **open ringing chords** (re-struck on the "and" of 2) in the choruses
- a punchy, driven picked bass on the roots (octave pops in the choruses)
- a soaring, saturated lead hook (original: C–E♭–F–E♭–C … D–C–B♭ / C–E♭–G–F–E♭ … G–F–E♭–E♭) with a
  dotted-8th ping-pong delay, octave-doubled at the peak
- **"whoa-oh" gang chant**: eight detuned saw voices per syllable (unison + an octave below, loose
  entries) through moving vowel formants (u → o → a for "whoa", o for "oh"); no words
- chords: verse Cm – A♭ – E♭ – B♭ (palm-muted), chorus A♭ – B♭ – Cm – E♭ (open); section
  turnarounds on Fm – B♭
- **synced to the edit**: on every title-led section the title lands on a downbeat with a full
  open-chord hit, kick and crash; the band chokes on beat 3½ under a snare-and-toms fill and a
  whoosh (the zoom-in); a crash and a low boom land with the screen on the next downbeat (bigger on
  the chorus landings)
- snare build, riser, reverse crash and impact into the logo drop (18 s) and the end card (74 s);
  glue compression, a soft clip and peaks normalised to −1 dBFS

| Time | Bars | Music |
|---|---|---|
| 0–2 | 0 | count-in: stomp, stomp, gang clap, stomp; a "whoa" swell; one muted chug |
| 2–10 | 1–4 | **Smooth**: verse, palm-muted 8ths, driving kick / snare |
| 10–18 | 5–8 | **One app**: chorus, open chords, four-on-the-floor, the whoa-oh chant answers the question; snare build |
| 18–22 | 9–10 | **logo drop**: impact, half-time stomp, the hook on the lead, whoa-oh |
| 22–34 | 11–16 | **Sign-in**: verse |
| 34–42 | 17–20 | **Subtitles**: chorus, the hook from the landing, then a whoa-oh |
| 42–48 | 21–23 | **Versions**: verse |
| 48–56 | 24–27 | **Library**: chorus, the hook's second phrase, then a whoa-oh |
| 56–66 | 28–32 | **Control**: peak chorus, the full hook in octaves |
| 66–74 | 33–36 | **Screensaver**: half-time stomp, whoa-oh, final hook phrase, snare build, half-beat drop |
| 74–84 | 37–41 | end card: impact, a ringing E-flat chord, the hook's last note, a long "whoa-oh"; fades out |

The track is mixed for a music-only video: the lead hook enters as each chorus screen lands
(about 2 dB under the guitars, about level with them at the peak) and the chant fills the bars
between.

`music.py OUT.wav --stems` prints each stem's level per section, for rebalancing.

## How the captures were made (to re-shoot)

The captures are in `captures/` (privacy-cleaned JPEGs). To shoot new ones:

1. **Build**: copy the untracked `local.properties` and `app/keystore/` into the checkout, then
   apply `demo-server/demo-capture.patch` (local only, **never commit it**). Build a debug build
   (the demo is in debug builds only) with the release key and the installed version code, so it
   upgrades the installed release in place and keeps its data:
   `./gradlew :app:assembleDebug -PVERSION_NAME=0.3.3-dev -PVERSION_CODE=303 -PTEXTURE_VIDEO=true`
   (with JAVA_HOME = JDK 17), then `adb install -r`.
   The patch:
   - points demo-mode *Jellyfin playback* and the online subtitle search at the Mac
     (`DemoMode.PLAYER_BASE`, set to the Mac's LAN IP). Demo mode has no playable media of its own.
2. **Fake server**: `python3 demo-server/film.py FILM_DIR` renders the fictional film, a
   3-minute seamless loop repeated to 1 h 48 m, plus Jellyfin-style trick-play tile sheets.
   Then run `python3 demo-server/fake_jellyfin.py FILM_DIR`. It answers the few Jellyfin
   endpoints the player uses (item, segments, stream with Range, trick-play, subtitles,
   session reports) and a fake RemoteSearch subtitle search/download (as Jellyfin's
   OpenSubtitles plugin answers). Everything it serves is invented.
3. **Launch**: `adb shell am start -S -n com.ribin.lumenplay/.DevLaunch --ez demo true
   [--ei demo_screensaver_s 8] [--ez dev_onboarding true]`. Drive the app with
   `input keyevent`, and use a `monkey -f` script of `DispatchKey` repeats for the held
   right/left key. Capture with `adb exec-out screencap -p`.
4. **Clean**: `python3 prep_caps.py RAW CLEAN mock/assets` fixes two privacy leaks:
   - On the code page, Jellyfin LAN discovery found the *real* server, so its name and IP were
     repainted as "Media Room · media.local".
   - On the screensaver, the weather's place label (from network geolocation) was painted out.
   The Plex / Jellyfin codes on that page were real short-lived codes. They were cancelled at
   once (Back) and expired long ago.
5. **Restore the stick**: revert the patch, build `:app:assembleRelease -PVERSION_NAME=0.3.3-dev
   -PVERSION_CODE=303`, `adb install -r`, open the app (Home), then press Home.

Server marks appear only as the app itself shows them. The captions use "Plex", "Jellyfin" and
"Emby" only to say which servers LumenPlay works with.

## Files

| File | What |
|---|---|
| `lumenplay-demo.mp4` | the video |
| `lumenplay-demo.webp` | animated preview for the repo README (800 px, 10 fps, silent) |
| `make_video.sh` | one-shot re-render (`MUSIC=…`, `--preview`) |
| `timeline.py` | the shared 120 BPM grid: section bars, intro / zoom timing |
| `compose.py` | scenes + compositor |
| `music.py` | music generator |
| `render_assets.sh`, `scenes/text.html`, `scenes/logo.html` | text layers + logo frames |
| `prep_caps.py` | privacy clean-up of raw captures |
| `captures/` | the stick captures used (cleaned) |
| `demo-server/film.py`, `demo-server/fake_jellyfin.py` | the fictional film + fake Jellyfin server (with a subtitle search) |
| `demo-server/demo-capture.patch` | local-only demo-build patch used for the captures (do not commit) |
