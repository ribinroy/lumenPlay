/**
 * Player: the TV's own media pipeline — <video> on LG, AVPlay on Samsung (see engine.ts); the TV
 * decodes HEVC / HDR / Dolby audio natively. Direct play first; if the TV can't open the file,
 * the server's HLS transcode. Resumes, seeks with acceleration while the key repeats, and
 * reports progress to Jellyfin / Emby when Settings allow it (Plex stays read-only).
 *
 * The OSD is Android's (player/PlayerOsd.kt, PlayerOverlays.kt) at 2× the dp canvas: top +
 * bottom gradients, title block, clock · "ends at", and the dark-glass control panel rising
 * from the bottom edge — scrubber, times, audio / subtitle / sleep chips, transport (−10 ·
 * play / pause · +30) and the "Playing from …" tech line. Audio | Subtitles and the sleep
 * timer open Android's picker panels.
 */
import type { App, Screen } from "../app";
import type { JellyfinApi } from "../api/jellyfin";
import type { PlexApi } from "../api/plex";
import { artUrl } from "../demo";
import { avplayApi, avplayEngine, html5Engine, type Engine, type EngineEvents, type Track } from "../engine";
import { formatClock, KIND_LABEL, type MediaItem } from "../model";
import { platform, type Action } from "../platform";
import { conversionCaps, cueCss, formatTime, getBool, getNum, getStr, isLanUrl, P, pickAudio, pickSubtitle, withCaps } from "../prefs";
import { h, serverGlyph } from "../ui/dom";

/** The stage's on-screen rectangle in real pixels (AVPlay draws on the video plane, unscaled). */
function screenRect(): [number, number, number, number] {
  const stage = document.getElementById("stage");
  const r = stage ? stage.getBoundingClientRect() : { left: 0, top: 0, width: window.innerWidth, height: window.innerHeight };
  return [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)];
}

const OSD_MS = 4000;
const REPORT_EVERY_MS = 10_000;

/** Seek step for the n-th repeat of a held key: 10 s, then faster (as on Android). Pure: tested. */
export function seekStep(repeats: number): number {
  if (repeats < 3) return 10_000;
  if (repeats < 8) return 30_000;
  if (repeats < 16) return 60_000;
  return 120_000;
}

type Slot = "scrub" | "audio" | "subs" | "sleep" | "back" | "play" | "fwd";
const ROW: Slot[] = ["audio", "subs", "sleep", "back", "play", "fwd"];

type SleepOption = "off" | "end" | 30 | 60 | 90;
const SLEEP: SleepOption[] = ["off", "end", 30, 60, 90];

// glyphs (PlayerIcons.kt, 24-unit paths)
const G = {
  play: '<path d="M7.5 4.5V19.5L19.5 12Z" fill="currentColor"/>',
  pause: '<rect x="6" y="4.5" width="4" height="15" rx="1.2" fill="currentColor"/><rect x="14" y="4.5" width="4" height="15" rx="1.2" fill="currentColor"/>',
  back: '<path d="M6.34 6.34A8 8 0 1 1 4 12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><path d="M4 4.5V9H8.5" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>',
  fwd: '<path d="M17.66 6.34A8 8 0 1 0 20 12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><path d="M20 4.5V9H15.5" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>',
  audio: '<g stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M4 10v4M8 7v10M12 4v16M16 8v8M20 11v2"/></g>',
  subs: '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><rect x="3" y="5" width="18" height="14" rx="3"/><path d="M7 11h4M13 11h4M7 15h7"/></g>',
  moon: '<path d="M12 4A8.5 8.5 0 1 0 20.4 13.6 7 7 0 0 1 12 4Z" fill="currentColor"/>',
  check: '<path d="M4.5 12.5L9 17L19.5 6.5" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>',
};
function glyph(inner: string, cls: string): SVGSVGElement {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  s.setAttribute("viewBox", "0 0 24 24");
  s.setAttribute("class", cls);
  s.innerHTML = inner;
  return s;
}

export function playerScreen(app: App, item: MediaItem): Screen {
  // ── OSD ───────────────────────────────────────────────────────────────────────────────
  const clock = h("span", { class: "osd-clock" });
  const ends = h("span", { class: "osd-ends" });
  const played = h("i", { class: "scrub-played" });
  const buffered = h("i", { class: "scrub-buffered" });
  const knob = h("b", { class: "scrub-knob" });
  const scrub = h("div", { class: "scrub", "data-slot": "scrub" }, h("div", { class: "scrub-track" }, buffered, played), knob);
  const tPos = h("span", { class: "t-pos" });
  const tLeft = h("span", { class: "t-left" });
  const audioChip = chip(G.audio, "audio");
  const subsChip = chip(G.subs, "subs");
  const sleepChip = chip(G.moon, "sleep");
  // Settings → Playback (skip lengths, direct play / conversion, quality caps) and subtitle look
  const prefs = app.store.settings();
  const SEEK_BACK_S = getNum(prefs, P.SEEK_BACK);
  const SEEK_FWD_S = getNum(prefs, P.SEEK_FORWARD);
  const back = roundIcon(G.back, String(SEEK_BACK_S), false, "back");
  const playBtn = roundIcon(G.pause, null, true, "play");
  const fwd = roundIcon(G.fwd, String(SEEK_FWD_S), false, "fwd");
  const tech = h("div", { class: "osd-tech" });
  const subtitleLine = item.type === "episode"
    ? [item.season != null && item.episode != null ? `S${item.season} · E${item.episode}` : null, item.title].filter(Boolean).join(" · ")
    : [item.year, item.rating].filter(Boolean).join(" · ");
  const osd = h("div", { class: "osd" },
    h("div", { class: "osd-grad-top" }), h("div", { class: "osd-grad-bottom" }),
    h("div", { class: "osd-title" },
      h("div", { class: "osd-src" }, serverGlyph(item.kind, "osd-src-mark"), h("span", { text: KIND_LABEL[item.kind].toUpperCase() })),
      h("div", { class: "osd-name", text: item.type === "episode" ? item.seriesTitle ?? item.title : item.title }),
      subtitleLine ? h("div", { class: "osd-sub", text: subtitleLine }) : null),
    h("div", { class: "osd-time" }, clock, ends),
    h("div", { class: "osd-bottom" },
      h("div", { class: "osd-panel" }),
      scrub,
      h("div", { class: "osd-times" }, tPos, tLeft),
      h("div", { class: "osd-controls" },
        h("div", { class: "osd-chips" }, audioChip.el, subsChip.el, sleepChip.el),
        h("div", { class: "osd-transport" }, back, playBtn, fwd),
        h("div", { class: "osd-right" }, tech))));
  const msg = h("div", { class: "player-msg" });
  const overlay = h("div", { class: "player-overlay" });
  const el = h("div", { class: "screen player" }, osd, msg, overlay);
  const slots: Record<Slot, HTMLElement> = { scrub, audio: audioChip.el, subs: subsChip.el, sleep: sleepChip.el, back, play: playBtn, fwd };
  let slot: Slot = "play";

  // ── playback state ────────────────────────────────────────────────────────────────────
  const api = app.demo ? undefined : app.apis().find((a) => a.kind === item.kind) as PlexApi | JellyfinApi | undefined;
  const playSession = Math.random().toString(36).slice(2);
  const sync = item.kind !== "plex" && app.store.settings().syncProgress && !!api;
  let method: "DirectPlay" | "Transcode" = "DirectPlay";
  let triedHls = false;
  let started = false;
  let lastReport = 0;
  let osdTimer: ReturnType<typeof setTimeout> | undefined;
  let repeats = 0;
  let lastSeekKey = 0;
  /** While seeking: the target (the video catches up when the key is released). */
  let pending: number | null = null;
  let commitTimer: ReturnType<typeof setTimeout> | undefined;
  let sleep: SleepOption = "off";
  let sleepAt = 0;
  // demo: no media — the backdrop stands in and a clock runs
  let demoPos = item.positionMs ?? 0;
  let demoPlaying = true;
  const demoTimer = app.demo ? setInterval(() => { if (demoPlaying) { demoPos += 500; tick(); } }, 500) : undefined;
  const clockTimer = setInterval(() => { if (el.classList.contains("osd-on")) paintClock(); checkSleep(); }, 1000);

  const events: EngineEvents = {
    onPlaying() {
      msg.textContent = "";
      if (av) el.style.backgroundImage = "none"; // the video plane shows through from here
      if (!started) { started = true; report("start"); applyTrackPrefs(); }
      showOsd();
    },
    onPause() { showOsd(true); report("progress"); },
    onTime() { tick(); },
    onEnded() { report("stop"); app.pop(); },
    onError(beforeStart) { if (beforeStart) fallback(); else msg.textContent = "Playback stopped: the stream failed."; },
  };
  const poster = artUrl(item.backdrop ?? item.thumb, 1920, 1080);
  // Samsung: AVPlay (native player); LG / browsers: <video>. The backdrop shows while it opens.
  const av = !app.demo && platform === "tizen" ? avplayApi() : null;
  const engine: Engine = av ? avplayEngine(av, events, () => screenRect()) : html5Engine(events, poster);
  el.insertBefore(engine.el, osd);
  el.appendChild(h("style", { text: cueCss(prefs, ".player .video") }));
  if (av) {
    // AVPlay renders on a plane BEHIND the page: everything above it must be transparent
    document.documentElement.classList.add("video-plane");
  }
  if ((av || app.demo) && poster) el.style.backgroundImage = `url("${poster}")`;

  const durationMs = () => (app.demo ? item.durationMs ?? 0 : engine.durationMs() || item.durationMs || 0);
  const realPos = () => (app.demo ? demoPos : engine.positionMs());
  const positionMs = () => pending ?? realPos();
  const paused = () => (app.demo ? !demoPlaying : engine.paused());

  function tick(): void {
    if (el.classList.contains("osd-on")) paint();
    if (started && Date.now() - lastReport > REPORT_EVERY_MS) report("progress");
    checkSleep();
  }

  function paintClock(): void {
    const fmt = (d: Date) => formatTime(d, getStr(prefs, P.CLOCK)); // Settings → Display → Clock format
    clock.textContent = fmt(new Date());
    const d = durationMs();
    ends.textContent = d > 0 ? `  · ends ${fmt(new Date(Date.now() + Math.max(0, d - realPos())))}` : "";
  }

  function paint(): void {
    const d = durationMs();
    const p = positionMs();
    const f = d > 0 ? Math.min(1, p / d) : 0;
    played.style.width = (f * 100).toFixed(3) + "%";
    knob.style.left = (f * 100).toFixed(3) + "%";
    const b = app.demo ? Math.min(1, f + 0.04) : bufferedFraction();
    buffered.style.width = (b * 100).toFixed(3) + "%";
    tPos.textContent = formatClock(p);
    tLeft.textContent = d > 0 ? "−" + formatClock(Math.max(0, d - p)) : "";
    const isPaused = paused();
    playBtn.classList.toggle("paused", isPaused);
    paintClock();
  }

  function bufferedFraction(): number {
    const v = engine.el as HTMLVideoElement;
    const d = durationMs();
    try { if (v.buffered && v.buffered.length && d > 0) return Math.min(1, (v.buffered.end(v.buffered.length - 1) * 1000) / d); } catch { /* AVPlay */ }
    return 0;
  }

  function paintChips(): void {
    const a = selectedTrack("audio");
    audioChip.set(a ? a.label : item.media?.audioLabel ?? "Audio", a ? a.tag ?? null : item.media?.audioCodec ?? null);
    const t = selectedTrack("text");
    subsChip.set(t ? t.label : "Off", t ? t.tag ?? null : null);
    sleepChip.set(sleep === "off" ? "Sleep" : sleepLabel(), null);
    sleepChip.el.classList.toggle("accent", sleep !== "off");
    // "Playing from Jellyfin · Direct Play · 720p H.264"
    while (tech.firstChild) tech.removeChild(tech.firstChild);
    const m = item.media;
    tech.append(serverGlyph(item.kind, "osd-tech-mark"), h("span", { text: "Playing from " }), h("b", { text: KIND_LABEL[item.kind] }), h("span", { text: "  ·  " }),
      h("b", { class: method === "DirectPlay" ? "m-direct" : "m-transcode", text: method === "DirectPlay" ? "Direct Play" : "Transcode" }),
      ...[[m?.resolution, m?.videoCodec].filter(Boolean).join(" ") || null, m?.hdr ?? null].filter((x): x is string => !!x).map((x) => h("span", { text: ` · ${x}` })));
  }

  function selectedTrack(kind: "audio" | "text"): Track | undefined { return engine.tracks(kind).filter((t) => t.selected)[0]; }

  function setSlot(s: Slot): void {
    slots[slot].classList.remove("focused");
    slot = s;
    slots[slot].classList.add("focused");
  }

  function showOsd(stay = false): void {
    el.classList.add("osd-on");
    if (!panel) slots[slot].classList.add("focused");
    paint();
    paintChips();
    if (osdTimer) clearTimeout(osdTimer);
    if (!stay && !panel) osdTimer = setTimeout(hideOsd, OSD_MS);
  }
  function hideOsd(): void { if (!paused() && !panel && pending === null) { el.classList.remove("osd-on"); setSlot("play"); } }

  function start(url: string): void { engine.load(url, item.positionMs ?? 0); }

  function open(): void {
    if (app.demo) { started = true; showOsd(); return; }
    if (!api) { msg.textContent = "This server is no longer signed in."; return; }
    const direct = api.kind === "plex" ? (api as PlexApi).directUrl(item) : (api as JellyfinApi).directUrl(item);
    if (direct && getBool(prefs, P.DIRECT_PLAY)) start(direct); else fallback();
  }

  function fallback(): void {
    if (triedHls || !api) { msg.textContent = "This TV can't play this file."; return; }
    if (!getBool(prefs, P.TRANSCODE)) { msg.textContent = "This TV can't play this file, and conversion is off in Settings → Playback."; return; }
    triedHls = true;
    method = "Transcode";
    msg.textContent = "";
    const hls = api.kind === "plex" ? (api as PlexApi).hlsUrl(item, playSession) : (api as JellyfinApi).hlsUrl(item, playSession);
    start(withCaps(hls, api.kind, conversionCaps(prefs, isLanUrl(api.cfg.baseUrl))));
  }

  /** First frames: the audio / subtitle tracks Settings ask for (core TrackPicker). */
  function applyTrackPrefs(): void {
    const tv = navigator.language;
    const a = pickAudio(engine.tracks("audio"), prefs, tv);
    if (a && !a.selected) engine.selectTrack("audio", a.id);
    const sub = pickSubtitle(engine.tracks("text"), a ? a.lang ?? null : null, prefs, tv);
    if (sub === null) engine.selectTrack("text", null);
    else if (sub && !sub.selected) engine.selectTrack("text", sub.id);
    paintChips();
  }

  function report(event: "start" | "progress" | "stop"): void {
    if (!sync || !api || api.kind === "plex") return;
    lastReport = Date.now();
    void (api as JellyfinApi).report(event, item, positionMs(), paused(), playSession, method);
  }

  function togglePlay(): void {
    if (app.demo) demoPlaying = !demoPlaying;
    else if (engine.paused()) engine.play();
    else engine.pause();
    showOsd(paused());
  }

  function seekBy(deltaMs: number): void {
    const d = durationMs();
    const target = Math.max(0, Math.min(d > 0 ? d - 1000 : Infinity, realPos() + deltaMs));
    if (app.demo) demoPos = target; else engine.seek(target);
    report("progress");
    showOsd();
  }

  function seek(deltaSign: number, repeat: boolean): void {
    const now = Date.now();
    repeats = repeat || now - lastSeekKey < 450 ? repeats + 1 : 0;
    lastSeekKey = now;
    const d = durationMs();
    pending = Math.max(0, Math.min(d > 0 ? d - 1000 : Infinity, positionMs() + deltaSign * seekStep(repeats)));
    setSlot("scrub");
    showOsd(true);
    if (commitTimer) clearTimeout(commitTimer);
    // one real seek once the key is released (a TV pipeline re-buffers on every seek)
    commitTimer = setTimeout(commit, 500);
  }

  function commit(): void {
    if (pending === null) return;
    if (app.demo) demoPos = pending; else engine.seek(pending);
    pending = null;
    repeats = 0;
    report("progress");
    showOsd();
  }

  // ── sleep timer (SleepTimer.kt) ─────────────────────────────────────────────────────────
  function sleepLabel(): string {
    if (sleep === "end") return "End";
    if (sleep === "off") return "Off";
    return `${Math.max(1, Math.ceil((sleepAt - Date.now()) / 60_000))} min`;
  }
  function checkSleep(): void {
    if (sleep === "off") return;
    const d = durationMs();
    const done = sleep === "end" ? d > 0 && realPos() >= d - 1500 : Date.now() >= sleepAt;
    if (done) { if (!paused()) togglePlay(); sleep = "off"; paintChips(); }
    else if (sleep !== "end" && el.classList.contains("osd-on")) sleepChip.set(sleepLabel(), null);
  }

  // ── picker panels (Audio | Subtitles, Sleep timer) ──────────────────────────────────────
  interface Panel { el: HTMLElement; cols: Array<{ rows: HTMLElement[]; pick: (i: number) => void }>; col: number; row: number }
  let panel: Panel | null = null;

  function sheetRow(label: string, tag: string | null, selected: boolean | null): HTMLElement {
    const r = h("div", { class: "sheet-row" });
    if (selected !== null) r.appendChild(h("span", { class: `sr-check${selected ? " on" : ""}` }, glyph(G.check, "sr-check-glyph")));
    r.appendChild(h("span", { class: "sr-label", text: label }));
    if (tag) r.appendChild(h("span", { class: "sr-tag", text: `  ${tag}` }));
    return r;
  }

  function openTracks(col: 0 | 1): void {
    const audio = engine.tracks("audio");
    const text = engine.tracks("text");
    const audioRows: Array<[string, string | null, boolean]> = audio.length
      ? audio.map((t) => [t.label, t.tag ?? null, t.selected] as [string, string | null, boolean])
      : item.media?.audioLabel ? [[item.media.audioLabel, item.media.audioCodec ?? null, true]] : [];
    const textSel = text.filter((t) => t.selected)[0];
    const subRows: Array<[string, string | null, boolean]> = [["Off", null, !textSel] as [string, string | null, boolean]]
      .concat(text.map((t) => [t.label, t.tag ?? null, t.selected] as [string, string | null, boolean]));
    const column = (title: string, rows: Array<[string, string | null, boolean]>, pick: (i: number) => void) => {
      const els = rows.map((r) => sheetRow(r[0], r[1], r[2]));
      const c = h("div", { class: "tp-col" }, h("div", { class: "tp-label", text: title }), ...(els.length ? els : [h("div", { class: "tp-none", text: "None in this file" })]));
      return { c, rows: els, pick };
    };
    const a = column("AUDIO", audioRows, (i) => { if (audio[i]) engine.selectTrack("audio", audio[i].id); });
    const s = column("SUBTITLES", subRows, (i) => engine.selectTrack("text", i === 0 ? null : text[i - 1].id));
    const box = h("div", { class: "track-panel" }, a.c, h("div", { class: "tp-divider" }), s.c);
    const start = col === 0 && a.rows.length ? 0 : 1;
    openPanel(box, [{ rows: a.rows, pick: a.pick }, { rows: s.rows, pick: s.pick }], start,
      start === 0 ? Math.max(0, audioRows.findIndex((r) => r[2])) : Math.max(0, subRows.findIndex((r) => r[2])));
  }

  function openSleep(): void {
    const labels = SLEEP.map((o) => (o === "off" ? "Off" : o === "end" ? (item.type === "episode" ? "End of this episode" : "End of this movie") : `${o} minutes`));
    const rows = labels.map((l, i) => sheetRow(l, null, SLEEP[i] === sleep));
    const box = h("div", { class: "sleep-panel" }, h("div", { class: "tp-label", text: "SLEEP TIMER" }), ...rows);
    openPanel(box, [{ rows, pick: (i) => { sleep = SLEEP[i]; sleepAt = typeof sleep === "number" ? Date.now() + sleep * 60_000 : 0; } }], 0, Math.max(0, SLEEP.indexOf(sleep)));
  }

  function openPanel(box: HTMLElement, cols: Panel["cols"], col: number, row: number): void {
    const layer = h("div", { class: "pp-layer" }, h("div", { class: "pp-scrim" }), box);
    overlay.appendChild(layer);
    void layer.offsetWidth;
    layer.classList.add("in");
    panel = { el: layer, cols, col, row };
    slots[slot].classList.remove("focused"); // the panel has focus now
    paintPanel();
    if (osdTimer) clearTimeout(osdTimer);
  }
  function paintPanel(): void {
    if (!panel) return;
    panel.cols.forEach((c, ci) => c.rows.forEach((r, ri) => r.classList.toggle("focused", ci === panel!.col && ri === panel!.row)));
  }
  function closePanel(): void {
    if (!panel) return;
    const layer = panel.el;
    layer.classList.remove("in");
    setTimeout(() => layer.parentNode && layer.parentNode.removeChild(layer), 180);
    panel = null;
    showOsd();
  }
  function panelAction(a: Action): void {
    const p = panel!;
    const rows = p.cols[p.col].rows;
    if (a === "up") p.row = Math.max(0, p.row - 1);
    else if (a === "down") p.row = Math.min(rows.length - 1, p.row + 1);
    else if ((a === "left" || a === "right") && p.cols.length > 1) {
      const nc = a === "left" ? 0 : 1;
      if (nc !== p.col && p.cols[nc].rows.length) { p.col = nc; p.row = Math.min(p.row, p.cols[nc].rows.length - 1); }
    } else if (a === "ok") { if (rows.length) p.cols[p.col].pick(p.row); closePanel(); return; }
    else if (a === "back") { closePanel(); return; }
    paintPanel();
  }

  function slotAt(t: Element | null): Slot | null {
    const e = t ? t.closest("[data-slot]") : null;
    const s = e ? (e.getAttribute("data-slot") as Slot) : null;
    return s && slots[s] === e ? s : null;
  }
  function panelHit(t: Element | null): [number, number] | null {
    if (!panel || !t) return null;
    for (let ci = 0; ci < panel.cols.length; ci++) {
      const rows = panel.cols[ci].rows;
      for (let ri = 0; ri < rows.length; ri++) if (rows[ri].contains(t)) return [ci, ri];
    }
    return null;
  }

  function activate(s: Slot): void {
    if (s === "play") togglePlay();
    else if (s === "back") seekBy(-SEEK_BACK_S * 1000);
    else if (s === "fwd") seekBy(SEEK_FWD_S * 1000);
    else if (s === "audio") openTracks(0);
    else if (s === "subs") openTracks(1);
    else if (s === "sleep") openSleep();
  }

  open();
  paintChips();

  return {
    el,
    action(a: Action, repeat: boolean) {
      if (panel) { panelAction(a); return true; }
      const shown = el.classList.contains("osd-on");
      switch (a) {
        case "playpause": if (!repeat) togglePlay(); return true;
        case "play": if (paused()) togglePlay(); return true;
        case "pause": if (!paused()) togglePlay(); return true;
        case "rw": seek(-1, repeat); return true;
        case "ff": seek(1, repeat); return true;
        case "stop": app.pop(); return true;
        case "ok":
          if (!shown) { showOsd(); return true; }
          if (!repeat) activate(slot);
          showOsd(paused());
          return true;
        case "left": case "right":
          // hidden OSD or the scrubber focused: seek; else move along the controls
          if (!shown || slot === "scrub") { seek(a === "left" ? -1 : 1, repeat); return true; }
          setSlot(ROW[Math.max(0, Math.min(ROW.length - 1, ROW.indexOf(slot) + (a === "left" ? -1 : 1)))]);
          showOsd(paused());
          return true;
        case "up":
          if (shown && slot !== "scrub") setSlot("scrub");
          showOsd(paused());
          return true;
        case "down":
          if (shown && slot === "scrub") setSlot("play");
          showOsd(paused());
          return true;
        case "back":
          if (pending !== null) { pending = null; if (commitTimer) clearTimeout(commitTimer); showOsd(); return true; }
          if (shown && !paused()) { el.classList.remove("osd-on"); setSlot("play"); return true; }
          return false;
        default: return false;
      }
    },
    // Magic Remote: the panel's slots (data-slot) and the track picker's rows have their own
    // focus, so hover / click are mapped here; a click on the bare picture plays / pauses.
    pointerMove(t: Element | null) {
      if (panel) { const hit = panelHit(t); if (hit) { panel.col = hit[0]; panel.row = hit[1]; paintPanel(); } return; }
      showOsd();
      const s = slotAt(t);
      if (s && s !== slot) setSlot(s);
    },
    pointerClick(t: Element) {
      if (panel) {
        const hit = panelHit(t);
        if (hit) { panel.col = hit[0]; panel.row = hit[1]; panelAction("ok"); } else if (t.closest(".pp-scrim")) closePanel();
        return true;
      }
      if (!el.classList.contains("osd-on")) { showOsd(); return true; }
      const s = slotAt(t);
      if (s === "scrub") {
        // jump to where the scrubber was clicked
        const r = scrub.getBoundingClientRect();
        const ev = window.event as MouseEvent | undefined;
        if (ev && r.width > 0) seekBy(Math.max(0, Math.min(1, (ev.clientX - r.left) / r.width)) * durationMs() - realPos());
        setSlot("scrub");
      } else if (s) { setSlot(s); activate(s); }
      else togglePlay();
      showOsd(paused());
      return true;
    },
    destroy() {
      if (started) report("stop");
      if (osdTimer) clearTimeout(osdTimer);
      if (commitTimer) clearTimeout(commitTimer);
      if (demoTimer) clearInterval(demoTimer);
      clearInterval(clockTimer);
      engine.destroy(); // release the decoder
      document.documentElement.classList.remove("video-plane");
    },
  };
}

/** Audio / subtitle / sleep chip (`.pc`). */
function chip(icon: string, slot: string): { el: HTMLElement; set(label: string, tag: string | null): void } {
  const label = h("span", { class: "pc-label" });
  const tag = h("span", { class: "pc-tag" });
  const el = h("div", { class: "pchip", "data-slot": slot }, glyph(icon, "pc-glyph"), label, tag);
  return {
    el,
    set(l, t) { label.textContent = l; tag.textContent = t ?? ""; tag.style.display = t ? "" : "none"; },
  };
}

/** Transport button (`.ib` / `.ib.big`); the big one morphs play ↔ pause. */
function roundIcon(icon: string, num: string | null, big: boolean, slot: string): HTMLElement {
  const el = h("div", { class: `ib${big ? " big" : ""}`, "data-slot": slot });
  if (big) { el.appendChild(glyph(G.pause, "ib-glyph ib-pause")); el.appendChild(glyph(G.play, "ib-glyph ib-play")); }
  else { el.appendChild(glyph(icon, "ib-glyph")); if (num) el.appendChild(h("span", { class: "ib-num", text: num })); }
  return el;
}
