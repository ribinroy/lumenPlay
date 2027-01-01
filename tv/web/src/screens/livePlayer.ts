/**
 * Watching a channel (Android ui/live/LivePlayerScreen.kt, LivePlayerViewModel.kt,
 * phone/PhoneLivePlayer.kt): the film player's controls with a channel's rules. Nothing resumes, is
 * marked as watched or remembered: a channel is tuned, watched and given back.
 *  - ↑ / ↓ and CH + / CH − change the channel, controls up or not; the banner shows at once, the
 *    tuner follows when the pressing stops. "Last channel" jumps back to the one before.
 *  - OK shows the controls; ← / → walk them; ⏪ / ⏩ go back and forth in what the server kept
 *    since tuning in; "Live" returns to the newest picture.
 *  - Back closes a sheet, then the controls, then the channel.
 *
 * The tuner belongs to [LiveTv]; this says what it wants and plays what opens. Every way out ends
 * in [release]: leaving, the background, the sleep timer, an error, another channel; [closing]
 * when the page itself goes.
 */
import { showPlaying } from "../ui/playPause";
import type { App, PointerAt, Screen } from "../app";
import { audioTrackLabel } from "../audioTracks";
import { BROWSER_BUILD } from "../buildTarget";
import { avplayApi, avplayEngine, html5Engine, type Engine, type EngineEvents } from "../engine";
import { serverTrackLabel } from "../serverSubtitles";
import { LiveTvError, type LiveStream } from "../live/api";
import { airedAt, barTarget, channelLabel, clampSeek, EDGE_MS, isLive, liveBar, nowNext, seekLive, zap, type LiveChannel, type NowNext } from "../live/guide";
import { liveTv, liveTvBlocked } from "../live/store";
import { kidsBlockedScreen } from "./kids";
import { channelLogo, rangeText } from "../live/text";
import { isMobile } from "../mobile/kit";
import { playerTouch, type PlayerTouch } from "../mobile/player";
import { formatClock } from "../model";
import { navChime, setNavChimeQuiet } from "../navSound";
import { platform, type Action } from "../platform";
import { sleepExpired, sleepVolume } from "../policies";
import { clockAt, clockNow, getNum, P } from "../prefs";
import { clear, h, icon } from "../ui/dom";
import { screenRect } from "./player";
import { BarGlide, SeekLanding } from "./barGlide";
import { noticeToast } from "./playerExtras";
import { G, playerStatus, roundIcon } from "./playerOsd";
import { sheetRow } from "./playerPanels";

/** Zapping: a channel is tuned once the pressing stopped this long. */
export const ZAP_MS = 600;
/** The server's sign of life, while a stream is open. */
const SIGN_MS = 10_000;
const NO_PICTURE_MS = 45_000;
/** A stream that breaks off is tuned again by itself, once in this long. */
const RETRY_AGAIN_MS = 60_000;
const CHANNELS_WAIT_MS = 25_000;
const OSD_MS = 4000;
const SLEEP_HOME_MS = 400;
/** A browser tab in the background plays on; paused there this long, its tuner is given back. */
const HIDDEN_PAUSED_MS = 5 * 60_000;
const DEMO_KEPT_MS = 8 * 60_000;
const SLEEP = [0, 30, 60, 90];

const UP = '<path d="M5 15l7-7 7 7" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>';
const DOWN = '<path d="M5 9l7 7 7-7" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>';

type Phase = "tuning" | "playing" | "error";
type Slot = "sleep" | "last" | "chdown" | "chup" | "back" | "play" | "fwd" | "live" | "audio" | "subs" | "fs";
interface Panel { el: HTMLElement; rows: HTMLElement[]; picks: Array<() => void>; row: number }

/** The server's stream for [key] ([LiveChannel.key]). */
export function livePlayerScreen(app: App, key: string, makeEngine?: (ev: EngineEvents) => Engine): Screen {
  if (liveTvBlocked()) return kidsBlockedScreen(app);
  const live = liveTv(app);
  const prefs = app.store.settings();
  const backMs = getNum(prefs, P.SEEK_BACK) * 1000, fwdMs = getNum(prefs, P.SEEK_FORWARD) * 1000;
  const demo = app.demo;
  const me = {};

  // ── state ──
  let channel: LiveChannel | null = null; // what the screen is about: while zapping, the channel being passed
  let row = -1;
  let phase: Phase = "tuning";
  let stream: LiveStream | null = null;
  let tuned: LiveChannel | null = null; // the channel the tuner was last asked for
  let ready = false;
  let retriedAt = -Infinity;
  let gone = false; // out of sight: nothing is tuned until it is back
  let destroyed = false;
  let closed = false; // the page is going: only its return from the back / forward cache tunes again
  let leaving = false;
  let slot: Slot = "play";
  let panel: Panel | null = null;
  let errorRow = 0;
  let muted = false;
  let sleepAt = 0;
  let sleepMin = 0;
  let zapTimer: ReturnType<typeof setTimeout> | undefined;
  let signTimer: ReturnType<typeof setInterval> | undefined;
  let watchdog: ReturnType<typeof setTimeout> | undefined;
  let osdTimer: ReturnType<typeof setTimeout> | undefined;
  let hiddenTimer: ReturnType<typeof setTimeout> | undefined;
  /** A finger holds the bar here (0…1). */
  let drag: number | null = null;
  // demo mode plays nothing: a clock that runs
  let demoFrom = 0, demoBehind = EDGE_MS, demoPaused: number | null = null;

  setNavChimeQuiet(true);

  // ── picture ──
  const events: EngineEvents = {
    onPlaying() { if (stream) { ready = true; status.spinner(false); cover.classList.add("off"); paint(); wake(); } },
    onPause() { if (stream) { paint(); showOsd(); } },
    onTime() { if (stream && ready) status.spinner(false); },
    onEnded() { if (stream) lost("The channel stopped sending."); },
    onError() { if (stream) lost("The stream broke off."); },
    onBuffering(on) { if (stream) status.spinner(on); },
  };
  const av = !demo && !makeEngine && platform === "tizen" ? avplayApi() : null;
  const engine: Engine = makeEngine ? makeEngine(events) : av ? avplayEngine(av, events, () => screenRect()) : html5Engine(events);
  if (av) document.documentElement.classList.add("video-plane");

  // ── controls ──
  const cover = h("div", { class: demo ? "lp-cover demo" : "lp-cover" });
  const logo = h("div", { class: "lp-logo" });
  const name = h("div", { class: "osd-name" });
  const sub = h("div", { class: "osd-sub" });
  const clock = h("span", { class: "osd-clock" });
  const kept = h("i", { class: "lp-kept" }), seen = h("i", { class: "lp-seen" });
  const edge = h("b", { class: "lp-edge" }), knob = h("b", { class: "lp-knob" });
  const edgePos = h("i", { class: "lp-pos" }, edge), knobPos = h("i", { class: "lp-pos" }, knob);
  const bar = h("div", { class: "scrub lp-bar" }, h("div", { class: "lp-track" }, kept, seen), edgePos, knobPos);
  const times = h("span"), next = h("span", { class: "lp-next" });
  const chipLabel = (s: Slot, glyph: string | null, text: string) => {
    const label = h("span", { class: "pc-label", text });
    const tag = h("span", { class: "pc-tag" });
    const c = h("div", { class: "pchip", "data-slot": s }, glyph ? icon(glyph, "pc-glyph") : h("i", { class: "lp-dot" }), label, tag);
    return { el: c, set(t: string, g = "") { if (label.textContent !== t) label.textContent = t; if (tag.textContent !== g) tag.textContent = g; tag.style.display = g ? "" : "none"; } };
  };
  const sleepChip = chipLabel("sleep", G.moon, "Sleep");
  const lastChip = chipLabel("last", G.back, "Last channel");
  const chDown = chipLabel("chdown", DOWN, "CH −"), chUp = chipLabel("chup", UP, "CH +");
  const liveChip = chipLabel("live", null, "Live");
  const audioChip = chipLabel("audio", G.audio, "");
  const subsChip = chipLabel("subs", G.subs, "Off");
  const back = roundIcon(G.back, String(backMs / 1000), false, "back");
  const playBtn = roundIcon(G.pause, null, true, "play");
  const fwd = roundIcon(G.fwd, String(fwdMs / 1000), false, "fwd");
  const fsBtn = BROWSER_BUILD ? h("div", { class: "pchip pc-icon", "data-slot": "fs", role: "button", "aria-label": "Fullscreen" }, icon(G.fsIn, "pc-glyph pc-fs-in"), icon(G.fsOut, "pc-glyph pc-fs-out")) : null;
  const slotEls: Partial<Record<Slot, HTMLElement>> = {
    sleep: sleepChip.el, last: lastChip.el, chdown: chDown.el, chup: chUp.el, back, play: playBtn, fwd, live: liveChip.el, audio: audioChip.el, subs: subsChip.el,
  };
  if (fsBtn) slotEls.fs = fsBtn;
  const controls = h("div", { class: "osd-controls" });
  const osd = h("div", { class: "osd" },
    h("div", { class: "osd-grad-top" }), h("div", { class: "osd-grad-bottom" }),
    h("div", { class: "osd-title lp-head" }, logo, h("div", { class: "lp-names" }, name, sub)),
    h("div", { class: "osd-time" }, clock),
    h("div", { class: "osd-bottom" }, h("div", { class: "osd-panel" }), bar, h("div", { class: "osd-times" }, times, next), controls));
  const status = playerStatus();
  const notice = noticeToast();
  const errTitle = h("div", { class: "pe-title" }), errText = h("div", { class: "pe-text" });
  const errRows = [sheetRow("Try again", null, null), sheetRow("Back", null, null)];
  const errCard = h("div", { class: "p-error lp-error" }, errTitle, errText, ...errRows);
  const overlay = h("div", { class: "lp-overlay" });
  const el = h("div", { class: "screen player live-player" }, engine.el, cover, osd, status.el, notice.el, errCard, overlay);
  if (demo) engine.el.style.display = "none";

  const mobile = (): boolean => BROWSER_BUILD && isMobile();
  let arranged: boolean | null = null;
  /** The controls row for phones (one chip row, transport in the middle) or for TVs / desktops. */
  function arrange(): void {
    const m = mobile();
    if (m === arranged) return;
    arranged = m;
    clear(controls);
    const transport = h("div", { class: "osd-transport" }, back, playBtn, fwd);
    // (a mouse or a finger has no CH keys)
    const ch = BROWSER_BUILD ? [chDown.el, chUp.el] : [];
    if (m) controls.append(h("div", { class: "osd-chips" }, liveChip.el, ...ch, lastChip.el, audioChip.el, subsChip.el, sleepChip.el), transport);
    else controls.append(h("div", { class: "osd-left lp-left" }, sleepChip.el, lastChip.el, ...ch), transport, h("div", { class: "osd-chips osd-chips-r" }, liveChip.el, audioChip.el, subsChip.el, ...(fsBtn ? [fsBtn] : [])));
  }
  arrange();

  const mp: PlayerTouch | null = !BROWSER_BUILD ? null : playerTouch({
    el, osd, scrub: bar, video: engine.el instanceof HTMLVideoElement ? engine.el : null,
    // (the bar is the programme's, not the stream's: a drag is read as a fraction of a million)
    durationMs: () => 1_000_000,
    scrubTo(ms, first) { drag = Math.min(1, ms / 999_000); if (first) glide.seeked(); held = !first; paintBar(); showOsd(); },
    scrubEnd(commit) { const at = drag; drag = null; held = false; glide.seeked(); if (commit && at !== null) seekTo(barTarget(onAir().now, at, endMs(), Date.now())); paint(); showOsd(); },
    fsChanged(on) { if (fsBtn) fsBtn.classList.toggle("fs-on", on); },
  });
  if (fsBtn && (!mp || !mp.pageFullscreen)) { fsBtn.style.display = "none"; delete slotEls.fs; }

  // the bar glides after a seek, as the film player's (barGlide.ts); [held]: a finger drags it
  let held = false;
  let fresh = false;
  let barLen = 1;
  let barNow = { from: 0, position: 0, live: 1 };
  const glide = new BarGlide((ms) => drawBar(ms));
  const landing = new SeekLanding();

  // ── position: 0 = tuned in, end = the newest second the server has ──

  function endMs(): number { return demo ? (demoFrom ? Date.now() - demoFrom : 0) : stream ? engine.liveEndMs() : 0; }
  function positionMs(): number { return demo ? Math.max(0, demoPaused !== null ? demoPaused : endMs() - demoBehind) : stream ? Math.max(0, engine.positionMs()) : 0; }
  function paused(): boolean { return demo ? demoPaused !== null : !!stream && ready && engine.paused(); }
  /** At the live picture (also while nothing plays yet). */
  function atLive(): boolean { return phase !== "playing" || isLive(positionMs(), endMs()); }

  /** What was on at the moment being watched, and what follows it. */
  function onAir(): NowNext {
    const now = Date.now();
    const at = phase === "playing" && channel && tuned && channel.key === tuned.key ? airedAt(positionMs(), endMs(), now) : now;
    return nowNext(live.guide.programs(row), at);
  }

  function seekTo(ms: number): void {
    if (phase !== "playing") return;
    const to = clampSeek(ms, endMs());
    if (!osdShown()) { glide.reset(); paintBar(); fresh = true; } // (it comes up gliding from here)
    glide.seeked();
    landing.start(to);
    if (demo) { if (demoPaused !== null) demoPaused = to; else demoBehind = endMs() - to; } else engine.seek(to);
  }
  function seekBy(d: number): void { seekTo(seekLive(positionMs(), d, endMs())); }
  function togglePlay(): void {
    if (phase !== "playing") return;
    if (demo) { if (demoPaused === null) demoPaused = positionMs(); else { demoBehind = endMs() - demoPaused; demoPaused = null; } }
    else if (engine.paused()) engine.play(); else engine.pause();
  }
  /** "Live": back to the newest picture, playing. */
  function toLive(): void {
    if (phase !== "playing") return;
    if (demo) { glide.seeked(); demoPaused = null; demoBehind = EDGE_MS; return; }
    seekTo(endMs());
    if (engine.paused()) engine.play();
  }

  // ── channels ──

  function show(c: LiveChannel): void {
    channel = c;
    glide.reset();
    row = (live.channels || []).map((x) => x.key).indexOf(c.key);
    live.needAround(row, Date.now());
    clear(logo);
    logo.appendChild(channelLogo(c));
    paint();
  }

  /** [step] channels on (+1 = the next number): shown at once, tuned when the pressing stops. */
  function pass(step: number): void {
    const list = live.channels || [];
    const c = list[zap(row, step, list.length)];
    if (!c || leaving) return;
    show(c);
    if (zapTimer) clearTimeout(zapTimer);
    zapTimer = setTimeout(() => {
      // once around, back on the channel that still plays
      if (tuned && c.key === tuned.key && phase === "playing") { paint(); return; }
      tune(c);
    }, ZAP_MS);
  }

  function last(): LiveChannel | undefined { return live.previous ? (live.channels || []).filter((c) => c.key === live.previous)[0] : undefined; }

  function tune(c: LiveChannel, say?: string): void {
    if (zapTimer) clearTimeout(zapTimer);
    if (liveTvBlocked()) { noChannel(); return; }
    show(c);
    if (gone || destroyed || leaving) return;
    stopPlaying();
    live.watching(c.key);
    tuned = c;
    phase = "tuning";
    errCard.classList.remove("on");
    cover.classList.remove("off");
    status.spinner(true);
    if (say) notice.show(say);
    if (demo) { demoFrom = Date.now() - DEMO_KEPT_MS; demoPaused = null; demoBehind = EDGE_MS; phase = "playing"; status.spinner(false); }
    else live.tune(me, c);
    paint();
    showOsd();
  }

  function onTuner(): void {
    if (gone || destroyed || !tuned) return;
    const s = live.tuner.state;
    if (s.at === "open" && s.want.key === tuned.key && s.stream !== stream) play(s.stream);
    else if (s.at === "failed" && s.want.key === tuned.key) {
      fail(s.error instanceof LiveTvError ? s.error.message : "The server didn't answer. Check that it is running and on this network.");
    }
  }

  function play(s: LiveStream): void {
    const old = stream;
    stream = s;
    ready = false;
    phase = "playing";
    status.spinner(true);
    engine.load(s.url, 0, true); // position 0 of the playlist is the moment of tuning in
    // another track of the same channel: its old conversion is no longer read
    if (old && old.liveStreamId === s.liveStreamId) live.endEncoding(old);
    if (signTimer) clearInterval(signTimer);
    signTimer = setInterval(() => live.progress(s), SIGN_MS);
    if (watchdog) clearTimeout(watchdog);
    watchdog = setTimeout(() => { if (!ready && stream === s) fail("The channel is open, but sends no picture."); }, NO_PICTURE_MS);
    paint();
    showOsd();
  }

  /** The stream broke: tune in again by itself, once; if that doesn't hold either, say so. */
  function lost(why: string): void {
    const c = tuned;
    if (!c) return;
    const now = Date.now();
    if (now - retriedAt < RETRY_AGAIN_MS) { fail(why); return; }
    retriedAt = now;
    tune(c, "Tuning in again…");
  }

  function fail(why: string): void {
    release();
    phase = "error";
    status.spinner(false);
    closePanel();
    errTitle.textContent = channel ? `Can't show ${channel.name}` : "Can't show this channel";
    errText.textContent = why;
    errorRow = 0;
    paintError();
    errCard.classList.add("on");
    el.classList.remove("osd-on");
  }
  function paintError(): void { errRows.forEach((r, i) => r.classList.toggle("focused", i === errorRow)); }
  function retry(): void { retriedAt = -Infinity; if (channel) tune(channel); else start(); }

  function stopPlaying(): void {
    if (signTimer) clearInterval(signTimer);
    if (watchdog) clearTimeout(watchdog);
    const had = stream;
    stream = null;
    ready = false;
    if (had) engine.stop();
  }

  /** Stop and give the tuner back. */
  function release(): void {
    if (zapTimer) clearTimeout(zapTimer);
    stopPlaying();
    tuned = null;
    demoFrom = 0;
    live.release(me);
  }

  function leave(): void { if (!leaving && app.top === screen) { leaving = true; app.pop(); } }

  // ── tracks: the same tuner, a new playlist ──

  function audioNow() { const s = stream; return s ? s.audio.filter((t) => t.id === s.audioId)[0] || s.audio.filter((t) => t.isDefault)[0] || s.audio[0] : undefined; }
  function subNow() { const s = stream; return s && s.subtitleId !== undefined ? s.subtitles.filter((t) => t.id === s.subtitleId)[0] : undefined; }

  function switchTo(audioId: string | undefined, subtitleId: string | undefined): void {
    const s = stream;
    if (!s) return;
    status.spinner(true);
    const session = Array.from({ length: 32 }, () => Math.floor(Math.random() * 16).toString(16)).join("");
    // (another channel meanwhile: that stream was closed with everything on it)
    void live.switchTracks(s, audioId, subtitleId, session).then((n) => { if (stream === s) live.tuner.replace(n); });
  }

  // ── sheets ──

  function openPanel(title: string, left: boolean, items: Array<[string, string | null, boolean, () => void]>): void {
    closePanel();
    const rows = items.map(([l, t, on]) => sheetRow(l, t, on));
    const list = h("div", { class: "lp-list" }, ...rows);
    const box = h("div", { class: `sleep-panel${left ? "" : " lp-right"}` }, h("div", { class: "tp-label", text: title }), list);
    const layer = h("div", { class: "pp-layer" }, h("div", { class: "pp-scrim" }), box);
    overlay.appendChild(layer);
    void layer.offsetWidth;
    layer.classList.add("in");
    panel = { el: layer, rows, picks: items.map((i) => i[3]), row: Math.max(0, items.map((i) => i[2]).indexOf(true)) };
    paintPanel();
    paintSlots();
    showOsd();
  }
  function paintPanel(): void {
    const p = panel;
    if (!p) return;
    p.rows.forEach((r, i) => r.classList.toggle("focused", i === p.row));
    const list = p.rows[p.row].parentElement as HTMLElement, r = p.rows[p.row];
    if (r.offsetTop < list.scrollTop) list.scrollTop = r.offsetTop;
    else if (r.offsetTop + r.offsetHeight > list.scrollTop + list.clientHeight) list.scrollTop = r.offsetTop + r.offsetHeight - list.clientHeight;
  }
  function closePanel(): void {
    const p = panel;
    if (!p) return;
    panel = null;
    p.el.classList.remove("in");
    setTimeout(() => { if (p.el.parentNode) p.el.parentNode.removeChild(p.el); }, 220);
    paintSlots();
    showOsd();
  }
  function pickPanel(i: number): void { const p = panel; if (!p) return; closePanel(); if (p.picks[i]) p.picks[i](); paint(); }

  function openSleep(): void {
    openPanel("SLEEP TIMER", true, SLEEP.map((m): [string, string | null, boolean, () => void] => [m ? `${m} minutes` : "Off", null, m === sleepMin, () => {
      sleepMin = m;
      sleepAt = Date.now() + m * 60_000;
      if (engine.setVolume) engine.setVolume(1);
    }]));
  }
  function openAudio(): void {
    const s = stream, cur = audioNow();
    if (!s) return;
    openPanel("AUDIO", false, s.audio.map((t, i): [string, string | null, boolean, () => void] => {
      const l = audioTrackLabel(t, i);
      return [l.label, l.tag, t === cur, () => { if (t !== cur) switchTo(t.id, s.subtitleId); }];
    }));
  }
  function openSubs(): void {
    const s = stream, cur = subNow();
    if (!s) return;
    const rows: Array<[string, string | null, boolean, () => void]> = [["Off", null, !cur, () => { if (cur) switchTo(s.audioId, undefined); }]];
    openPanel("SUBTITLES", false, rows.concat(s.subtitles.map((t): [string, string | null, boolean, () => void] => {
      const l = serverTrackLabel(t);
      return [l.label, l.tag || null, t === cur, () => { if (t !== cur) switchTo(s.audioId, t.id); }];
    })));
  }

  // ── painting ──

  /** The slots there are now, in the controls' order. */
  function slots(): Slot[] {
    const s = stream;
    const out: Slot[] = ["sleep"];
    if (last()) out.push("last");
    if (BROWSER_BUILD) out.push("chdown", "chup");
    out.push("back", "play", "fwd", "live");
    if (s && s.audio.length > 1) out.push("audio");
    if (s && s.subtitles.length) out.push("subs");
    if (slotEls.fs) out.push("fs");
    return out;
  }
  function paintSlots(): void {
    const have = slots();
    if (have.indexOf(slot) < 0) slot = "play";
    (Object.keys(slotEls) as Slot[]).forEach((k) => {
      const e = slotEls[k]!;
      e.style.display = have.indexOf(k) < 0 ? "none" : "";
      e.classList.toggle("focused", k === slot && !panel);
    });
  }
  function setSlot(s: Slot): void { if (s !== slot) navChime(); slot = s; paintSlots(); }

  function paintBar(): void {
    const on = onAir().now;
    const b = liveBar(on, landing.position(positionMs(), () => demo || engine.ready()), endMs(), Date.now());
    const to = drag !== null ? Math.max(b.from, Math.min(Math.max(b.from, b.live), drag)) : b.position;
    // ms along the bar: the programme's length, without one what the server kept
    barLen = Math.max(1, on ? on.endMs - on.startMs : endMs());
    barNow = b;
    glide.place(to * barLen, on ? on.startMs : 0, false, held);
    edge.classList.toggle("on", atLive());
  }
  function drawBar(ms: number): void {
    const b = barNow;
    const at = Math.max(b.from, Math.min(Math.max(b.from, b.live), ms / barLen));
    const part = (e: HTMLElement, from: number, to: number) => { e.style.transform = `translateX(${(from * 100).toFixed(2)}%) scaleX(${Math.max(0, to - from).toFixed(4)})`; };
    part(kept, b.from, b.live);
    part(seen, b.from, at);
    edgePos.style.transform = `translateX(${(b.live * 100).toFixed(2)}%)`;
    knobPos.style.transform = `translateX(${(at * 100).toFixed(2)}%)`;
  }

  function paint(): void {
    if (BROWSER_BUILD) arrange();
    const nn = onAir();
    const set = (e: HTMLElement, t: string) => { if (e.textContent !== t) e.textContent = t; };
    set(name, nn.now ? nn.now.title : channel ? channel.name : "");
    set(sub, channel ? [channelLabel(channel), nn.now ? nn.now.episodeTitle : null].filter(Boolean).join("  ·  ") : "");
    set(clock, clockNow());
    set(times, nn.now ? rangeText(nn.now) : channel ? "No programme information" : "");
    set(next, nn.next ? `Next  ${clockAt(nn.next.startMs)}  ${nn.next.title}` : "");
    const l = atLive();
    liveChip.set(l ? "Live" : `Live  −${formatClock(Math.max(0, endMs() - positionMs()))}`);
    liveChip.el.classList.toggle("on-air", l);
    showPlaying(playBtn, !paused());
    sleepChip.set(sleepMin ? `${Math.max(1, Math.ceil((sleepAt - Date.now()) / 60_000))} min` : "Sleep");
    sleepChip.el.classList.toggle("accent", sleepMin > 0);
    const a = audioNow(), s = subNow();
    if (a && stream) { const t = audioTrackLabel(a, stream.audio.indexOf(a)); audioChip.set(t.label, t.tag); }
    subsChip.set(s ? serverTrackLabel(s).label : "Off");
    paintSlots();
    paintBar();
  }

  /** Controls up; they go after a while unless something holds them (paused, tuning, a sheet, a finger). */
  function showOsd(): void {
    if (phase === "error" || destroyed) return;
    if (!osdShown() && !fresh) glide.reset(); // it was away: no sliding in
    fresh = false;
    if (!el.classList.contains("osd-on")) { el.classList.add("osd-on"); paint(); }
    wake();
  }
  function wake(): void {
    if (osdTimer) clearTimeout(osdTimer);
    osdTimer = setTimeout(() => { if (phase === "playing" && (ready || demo) && !paused() && !panel && drag === null) hideOsd(); }, OSD_MS);
  }
  function hideOsd(): void { fresh = false; el.classList.remove("osd-on"); slot = "play"; paintSlots(); }
  const osdShown = (): boolean => el.classList.contains("osd-on");

  function activate(s: Slot): void {
    switch (s) {
      case "sleep": openSleep(); break;
      case "last": { const c = last(); if (c) tune(c); break; }
      case "chdown": pass(-1); break;
      case "chup": pass(1); break;
      case "back": seekBy(-backMs); break;
      case "play": togglePlay(); break;
      case "fwd": seekBy(fwdMs); break;
      case "live": toLive(); break;
      case "audio": openAudio(); break;
      case "subs": openSubs(); break;
      case "fs": if (BROWSER_BUILD && mp) mp.toggleFullscreen(); break;
    }
    paint();
    showOsd();
  }

  // ── time ──
  let beat = 0;
  const ticker = setInterval(() => {
    beat++;
    if (destroyed || gone) return;
    if (osdShown() && !el.classList.contains("mp-scrubbing")) { if (beat % 4) paintBar(); else paint(); }
    if (beat % 240 === 0) live.needAround(row, Date.now()); // the guide runs on while watching
    if (sleepMin && !leaving) {
      const left = sleepAt - Date.now();
      if (engine.setVolume) engine.setVolume(sleepVolume(left));
      if (sleepExpired(false, left)) {
        leaving = true;
        release();
        cover.classList.remove("off");
        status.spinner(false);
        el.classList.remove("osd-on");
        setTimeout(() => { if (!destroyed) app.popToRoot(); }, SLEEP_HOME_MS);
      }
    }
  }, 250);

  // ── start ──
  let waiting: ReturnType<typeof setTimeout> | undefined;
  function start(): void {
    phase = "tuning";
    errCard.classList.remove("on");
    status.spinner(true);
    if (waiting) clearTimeout(waiting);
    waiting = setTimeout(() => { if (!channel) noChannel(); }, CHANNELS_WAIT_MS);
    live.refresh();
    onChannels();
  }
  function noChannel(): void { if (waiting) clearTimeout(waiting); fail("This channel isn't available any more."); }
  function onChannels(): void {
    if (channel || destroyed || phase === "error") return;
    if (live.channels === null && !live.failed) return;
    const c = (live.channels || []).filter((x) => x.key === key)[0];
    if (!c) { noChannel(); return; }
    if (waiting) clearTimeout(waiting);
    tune(c);
  }
  const unlisten = live.listen((e) => {
    if (destroyed) return;
    if (e === "tuner") onTuner();
    else if (liveTvBlocked()) noChannel(); // Kids took over (its Home replaces this page): picture and sound end with the tuner
    else if (e === "active") live.refresh();
    else if (e === "channels") { if (channel) { row = (live.channels || []).map((x) => x.key).indexOf(channel.key); live.needAround(row, Date.now()); } else onChannels(); }
    else if (e === "guide" && osdShown()) paint();
  });

  /** The page may be frozen or thrown away without another word (back / forward cache): close with a request that outlives it. */
  const onPageHide = (e: Event): void => { if ((e as PageTransitionEvent).persisted && !destroyed) { screen.closing!(); stopPlaying(); tuned = null; } };
  const onPageShow = (e: Event): void => { if ((e as PageTransitionEvent).persisted) { closed = false; screen.shown!(); } };
  window.addEventListener("pagehide", onPageHide, true);
  window.addEventListener("pageshow", onPageShow, true);
  const onResize = (): void => paint();
  if (BROWSER_BUILD) window.addEventListener("resize", onResize);

  function goBack(): boolean {
    if (panel) { closePanel(); return true; }
    if (phase === "playing" && osdShown()) { hideOsd(); return true; }
    leave();
    return true;
  }
  const slotAt = (t: Element | null): Slot | null => {
    const s = t && t.closest ? t.closest("[data-slot]") : null;
    return s && el.contains(s) ? (s.getAttribute("data-slot") as Slot) : null;
  };
  const rowAt = (rows: HTMLElement[], t: Element | null): number => { const r = t && t.closest ? t.closest(".sheet-row") : null; return r ? rows.indexOf(r as HTMLElement) : -1; };

  const screen: Screen = {
    el,
    // a reload shows the channels: it never tunes by itself
    route: "live",
    playsVideo: true,
    channelKeys: true,
    enter() { if (!channel && !waiting && phase !== "error") start(); },
    action(a: Action, repeat: boolean) {
      if (leaving) return true;
      if (phase === "error") {
        if (a === "up" || a === "down") { errorRow = a === "up" ? 0 : 1; paintError(); }
        else if (a === "ok" && !repeat) { if (errorRow === 0) retry(); else leave(); }
        else if (a === "back" || a === "stop") leave();
        else if (a === "chup" || a === "next") pass(1);
        else if (a === "chdown") pass(-1);
        else if (a === "chlast") activate("last");
        return true;
      }
      const p = panel;
      if (p && (a === "up" || a === "down" || a === "left" || a === "right" || a === "ok")) {
        if (a === "ok") { if (!repeat) pickPanel(p.row); }
        else if (a === "up" || a === "down") { p.row = Math.max(0, Math.min(p.rows.length - 1, p.row + (a === "up" ? -1 : 1))); paintPanel(); }
        return true;
      }
      if (a === "chup" || a === "chdown" || a === "chlast" || a === "next") closePanel();
      switch (a) {
        case "up": case "chup": case "next": pass(1); showOsd(); return true;
        case "down": case "chdown": pass(-1); showOsd(); return true;
        case "chlast": activate("last"); return true;
        case "left": case "right": {
          if (osdShown()) { const r = slots(); setSlot(r[Math.max(0, Math.min(r.length - 1, r.indexOf(slot) + (a === "left" ? -1 : 1)))]); }
          showOsd();
          return true;
        }
        case "ok": if (repeat) return true; if (!osdShown()) { slot = "play"; paintSlots(); showOsd(); } else activate(slot); return true;
        case "playpause": if (!repeat) togglePlay(); break;
        case "play": if (paused()) togglePlay(); break;
        case "pause": if (!paused()) togglePlay(); break;
        case "rw": seekBy(-backMs); break;
        case "ff": seekBy(fwdMs); break;
        case "stop": leave(); return true;
        case "mute": if (!repeat) { muted = !muted; if (engine.el instanceof HTMLVideoElement) engine.el.muted = muted; notice.show(muted ? "Muted" : "Sound on"); } return true;
        case "fullscreen": if (!repeat && BROWSER_BUILD && mp) mp.toggleFullscreen(); return true;
        case "back": return goBack();
        default: return false;
      }
      paint();
      showOsd();
      return true;
    },
    pageBack() { if (panel) closePanel(); else leave(); return true; },
    pointerMove(t: Element | null) {
      if (BROWSER_BUILD && mp && mp.touchRecent()) return; // a touch's emulated hover
      if (phase === "error") { const i = rowAt(errRows, t); if (i >= 0) { errorRow = i; paintError(); } return; }
      if (panel) { const i = rowAt(panel.rows, t); if (i >= 0) { panel.row = i; paintPanel(); } return; }
      const s = slotAt(t);
      if (s && s !== slot) setSlot(s);
      showOsd();
    },
    pointerClick(t: Element, at?: PointerAt) {
      if (leaving) return true;
      if (BROWSER_BUILD && mp && mobile() && phase !== "error" && !panel) {
        const m = mp.hit(t);
        if (m === "exit") { leave(); return true; }
        if (m === "fullscreen") { mp.toggleFullscreen(); showOsd(); return true; }
      }
      if (phase === "error") { const i = rowAt(errRows, t); if (i === 0) retry(); else if (i === 1) leave(); return true; }
      if (panel) { const i = rowAt(panel.rows, t); if (i >= 0) pickPanel(i); else if (t.closest(".pp-scrim")) closePanel(); return true; }
      if (!osdShown()) { showOsd(); return true; }
      const s = slotAt(t);
      if (s) { setSlot(s); activate(s); return true; }
      const r = t.closest(".lp-bar");
      if (r) {
        const b = r.getBoundingClientRect();
        if (!mobile() && at && b.width > 0) seekTo(barTarget(onAir().now, Math.max(0, Math.min(1, (at.clientX - b.left) / b.width)), endMs(), Date.now()));
      } else if (mobile()) { if (!t.closest(".osd-times, .osd-chips")) hideOsd(); return true; }
      else togglePlay();
      paint();
      showOsd();
      return true;
    },
    // Out of sight: a tuner nobody watches is given back. (A desktop browser's tab plays on, for its
    // sound — unless it was left there paused.)
    hidden() {
      if (destroyed || gone) return;
      if (platform === "browser" && !mobile()) {
        if (hiddenTimer) clearTimeout(hiddenTimer);
        hiddenTimer = setTimeout(() => { if (paused()) { gone = true; release(); } }, HIDDEN_PAUSED_MS);
        return;
      }
      gone = true;
      release();
    },
    closing() { gone = true; closed = true; live.closing(); },
    /** Back again: tune in anew, live. */
    shown() {
      if (hiddenTimer) clearTimeout(hiddenTimer);
      if (destroyed || !gone || closed) return;
      gone = false;
      if (phase !== "error" && !leaving && channel) tune(channel);
    },
    destroy() {
      if (destroyed) return;
      release();
      destroyed = true;
      glide.destroy();
      setNavChimeQuiet(false);
      unlisten();
      clearInterval(ticker);
      for (const t of [osdTimer, hiddenTimer, waiting]) if (t) clearTimeout(t);
      window.removeEventListener("pagehide", onPageHide, true);
      window.removeEventListener("pageshow", onPageShow, true);
      if (BROWSER_BUILD) window.removeEventListener("resize", onResize);
      if (BROWSER_BUILD && mp) mp.destroy();
      notice.destroy();
      engine.destroy();
      document.documentElement.classList.remove("video-plane");
    },
  };
  return screen;
}
