/**
 * Live TV (Android ui/live/LiveTvScreen.kt, GuideGrid.kt, phone/PhoneLiveTv.kt): what the focus is
 * on at the top, and below it the channels (what's on, what's next) or the guide (channels ×
 * time). The list and the guide are one focus target each and move their own focus (live/guide.ts
 * [moveFocus]); only the rows and hours around the view are in the DOM, and the guide loads in
 * windows as the view moves. CH + / CH − page through the channels, OK watches.
 *
 * TVs and desktop browsers: layers moved by transform. Mobile mode: one native scroller, the
 * ruler and the channel column stick to its edges; a tap in the guide shows the programme first.
 */
import type { App, PointerAt, Screen } from "../app";
import { BROWSER_BUILD } from "../buildTarget";
import { demoUsers } from "../demoHome";
import { favoritesActive } from "../favoritesStore";
import {
  BLOCK_MS, cellAt, cells, channelLabel, guideStart, moveFocus, nowNext, PAGE_MS, progress, STEP_MS, topRow, windows,
  type GuideCell, type GuideFocus, type LiveChannel, type LiveProgram,
} from "../live/guide";
import { liveActive, liveTv, liveTvBlocked } from "../live/store";
import { musicActive } from "../music/store";
import { channelLogo, channelName, dayText, metaText, progressBar, rangeText } from "../live/text";
import { isMobile } from "../mobile/kit";
import { navChime } from "../navSound";
import type { Action } from "../platform";
import { clockAt } from "../prefs";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, topNav } from "../ui/chrome";
import { clear, h } from "../ui/dom";
import { Focus } from "../ui/focus";
import { sideSheet, type Sheet } from "../ui/sheet";
import { EDGE, stageH, stageW } from "../ui/stage";
import { kidsBlockedScreen } from "./kids";
import { livePlayerScreen } from "./livePlayer";
import { openTab } from "./tabs";

export type LiveView = "channels" | "guide";
const VIEWS: Array<[LiveView, string]> = [["channels", "Channels"], ["guide", "Guide"]];

/** The guide's (and the list's) measures: stage px, or CSS px in mobile mode. */
interface Dims { row: number; gap: number; listRow: number; listGap: number; channelW: number; minute: number; ruler: number }
const TV: Dims = { row: 92, gap: 8, listRow: 92, listGap: 8, channelW: 344, minute: 9.8, ruler: 40 };
const PHONE: Dims = { row: 58, gap: 4, listRow: 98, listGap: 8, channelW: 76, minute: 3.4, ruler: 24 };

const BODY_TOP = 356;
const TICK_MS = 15_000;
/** The layers' glide (styles/live.css); rows and hours left behind go after it. */
const GLIDE_MS = 460;

interface RowEls { el: HTMLElement; head: HTMLElement | null; sig: string; cells: Record<string, HTMLElement> }
/** Rows a…b, hours from…to. */
interface Span { a: number; b: number; from: number; to: number }
const around = (v: Span, w: Span): Span => ({ a: Math.min(v.a, w.a), b: Math.max(v.b, w.b), from: Math.min(v.from, w.from), to: Math.max(v.to, w.to) });

/** [stayOnNav] (browser, opened from the top nav): the nav pill keeps focus. */
export function liveScreen(app: App, stayOnNav = false, view: LiveView = "channels"): Screen {
  if (liveTvBlocked()) return kidsBlockedScreen(app);
  const live = liveTv(app);
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const nav = topNav("live", favoritesActive(app), liveActive(app), musicActive(app));
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers());
  const details = h("div", { class: "lt-details" });
  const chipEls: HTMLElement[] = VIEWS.map(([v, label]) => h("div", { class: "fchip", "data-row": "chips", "data-view": v }, h("span", { text: label })));
  const chips = h("div", { class: "lt-chips" }, ...chipEls);
  const hint = h("div", { class: "lt-hint" });

  // the guide's layers: the channel heads move with y, the ruler with x, the cells with both
  const list = h("div", { class: "lt-list" });
  const heads = h("div", { class: "lg-heads" });
  const ruler = h("div", { class: "lg-ruler" });
  const grid = h("div", { class: "lg-cells" });
  const nowLine = h("div", { class: "lg-now" });
  const day = h("div", { class: "lg-day" });
  const headsClip = h("div", { class: "lg-heads-clip" }, heads);
  const rulerClip = h("div", { class: "lg-ruler-clip" }, ruler);
  const cellsClip = h("div", { class: "lg-cells-clip" }, grid, nowLine);
  const size = h("div", { class: "lt-size" }, list, rulerClip, day, headsClip, cellsClip);
  const body = h("div", { class: "lt-body", "data-row": "body" }, size);
  const el = h("div", { class: "screen live" }, ambient.el, headerLogo(), nav.el, status.el, h("div", { class: "lt-title", text: "Live TV" }), details, chips, hint, body);

  // ── state ──
  let nowMs = Date.now();
  /** The guide's left end: x is counted from here. */
  let base = guideStart(nowMs);
  let f: GuideFocus = { row: 0, anchorMs: nowMs, viewMs: base };
  let top = 0;
  let x = 0;
  let y = 0;
  /** The wheel moved the view away from the focus: the next key brings the focus into it. */
  let wheeled = false;
  let alive = true;
  let entered = false;
  let navAuto = true;
  let sheet: Sheet | null = null;
  const rows: Record<number, RowEls> = {};
  const marks: Record<number, HTMLElement> = {};
  /** What is in the DOM: rows a…b, hours from…to; [trim] drops what the last glide left behind. */
  let win: Span = { a: 0, b: -1, from: 0, to: 0 };
  /** The view's own rows and hours now, and those it left less than a glide ago ([left] = when): still on screen. */
  let own: Span | null = null;
  let leaving: Array<{ w: Span; left: number }> = [];
  let trimTimer: ReturnType<typeof setTimeout> | undefined;
  let detailTimer: ReturnType<typeof setTimeout> | undefined;
  let tick: ReturnType<typeof setInterval> | undefined;
  let lastMove = 0;

  const focus = new Focus(el, () => { paintFocus(); });

  const mobile = (): boolean => BROWSER_BUILD && isMobile();
  const dims = (): Dims => (mobile() ? PHONE : TV);
  const pitch = (): number => { const d = dims(); return view === "guide" ? d.row + d.gap : d.listRow + d.listGap; };
  const perMs = (): number => dims().minute / 60_000;
  const channels = (): LiveChannel[] => live.channels || [];
  const maxMs = (): number => Math.max(live.guideEndMs, base + BLOCK_MS);
  const bodyW = (): number => (mobile() ? body.clientWidth || 390 : stageW() - EDGE);
  const bodyH = (): number => (mobile() ? body.clientHeight || 600 : stageH() - BODY_TOP) - (view === "guide" ? dims().ruler : 0);
  const spanMs = (): number => Math.max(STEP_MS, (bodyW() - dims().channelW) / perMs());
  /** Whole rows in view. */
  const visible = (): number => Math.max(1, Math.floor(bodyH() / pitch()));
  const maxY = (): number => Math.max(0, (channels().length - (mobile() ? 0 : visible())) * pitch());
  const maxX = (): number => Math.max(0, (maxMs() - base - spanMs()) * perMs());
  const cellsOf = (row: number, from = base, to = maxMs()): GuideCell[] => cells(live.guide.programs(row), from, to);
  const inBody = (): boolean => focus.element === body;
  /** The last Down was below the last channel. */
  let foot = false;

  // ── the view ──

  /** Move the view: "glide" (keys), "jump" (at once), "wheel" / "native" (the hand moves it). */
  function moveTo(nx: number, ny: number, how: "glide" | "jump" | "wheel" | "native"): void {
    x = nx; y = ny;
    if (mobile()) {
      if (how !== "native") { body.scrollLeft = view === "guide" ? x : 0; body.scrollTop = y; }
    } else {
      body.classList.toggle("free", how === "jump" || how === "wheel");
      const tx = -Math.round(x), ty = -Math.round(y);
      list.style.transform = heads.style.transform = `translate3d(0, ${ty}px, 0)`;
      ruler.style.transform = `translate3d(${tx}px, 0, 0)`;
      grid.style.transform = `translate3d(${tx}px, ${ty}px, 0)`;
    }
    placeNow();
    fill(how === "glide");
    if (view === "guide") {
      const t = dayText(base + x / perMs() + 60_000, nowMs);
      if (day.textContent !== t) day.textContent = t;
    }
  }

  function placeNow(): void {
    const at = (nowMs - base) * perMs();
    nowLine.style.transform = `translate3d(${Math.round(mobile() ? at : at - x)}px, 0, 0)`;
  }

  /** Put the rows and hours around the view into the DOM, load what they need. [keep]: a glide still shows the old ones. */
  function fill(keep: boolean): void {
    const n = channels().length;
    if (!n) return;
    const p = pitch();
    const first = Math.max(0, Math.min(n - 1, Math.floor(y / p)));
    const last = Math.min(n - 1, first + Math.ceil(bodyH() / p));
    const page = Math.max(0, Math.floor(x / perMs() / PAGE_MS));
    const span = spanMs();
    let next = {
      a: Math.max(0, first - 1), b: Math.min(n - 1, last + 1),
      from: base + Math.max(0, page - 1) * PAGE_MS, to: Math.min(base + (page + 2) * PAGE_MS + span, Math.max(maxMs(), base + PAGE_MS)),
    };
    if (trimTimer) { clearTimeout(trimTimer); trimTimer = undefined; }
    if (keep && own) {
      const t = Date.now();
      leaving = leaving.filter((l) => t - l.left < GLIDE_MS);
      leaving.push({ w: own, left: t });
      own = next;
      let wide = around(win, next);
      // a held key never pauses for the trim: a few screenfuls too many go at once, all but what the last
      // glide still shows (each removal restyles the rows that stay, so not one row per key)
      if (wide.b - wide.a > next.b - next.a + 3 * visible() || wide.to - wide.from > next.to - next.from + 4 * PAGE_MS) wide = leaving.reduce((w, l) => around(w, l.w), next);
      if (wide.a !== next.a || wide.b !== next.b || wide.from !== next.from || wide.to !== next.to) trimTimer = setTimeout(() => { trimTimer = undefined; if (alive) fill(false); }, GLIDE_MS);
      next = wide;
    } else { own = next; leaving = []; }
    win = next;
    for (const k of Object.keys(rows)) { const r = Number(k); if (r < win.a || r > win.b) dropRow(r); }
    for (let r = win.a; r <= win.b; r++) paintRow(r);
    if (view === "guide") {
      for (const k of Object.keys(marks)) { const t = Number(k); if (t < win.from || t >= win.to) { ruler.removeChild(marks[t]); delete marks[t]; } }
      for (let t = win.from; t < win.to; t += STEP_MS) if (!marks[t]) {
        marks[t] = h("span", { text: clockAt(t), style: `left:${((t - base) * perMs()).toFixed(1)}px` });
        ruler.appendChild(marks[t]);
      }
      const at = base + x / perMs();
      live.guide.need(windows(first, last, at, Math.min(at + span, maxMs()), n));
    } else live.guide.need(windows(first, last, nowMs, nowMs + PAGE_MS, n));
  }

  function dropRow(r: number): void {
    const e = rows[r];
    if (!e) return;
    if (e.el.parentNode) e.el.parentNode.removeChild(e.el);
    if (e.head && e.head.parentNode) e.head.parentNode.removeChild(e.head);
    delete rows[r];
  }

  function paintRow(r: number): void {
    const c = channels()[r];
    if (!c) return;
    const p = pitch();
    let e = rows[r];
    if (!e) {
      const at = `top:${r * p}px`;
      e = rows[r] = view === "guide"
        ? {
          el: h("div", { class: "lg-row", style: at, "data-r": String(r) }), sig: "", cells: {},
          head: h("div", { class: "lg-head", style: at, "data-r": String(r) }, h("b", { text: c.number || "" }), channelLogo(c), h("span", { text: c.name })),
        }
        : { el: h("div", { class: "lt-row", style: at, "data-r": String(r) }), head: null, sig: "", cells: {} };
      if (e.head) { heads.appendChild(e.head); grid.appendChild(e.el); } else list.appendChild(e.el);
    }
    if (view === "guide") paintCells(e, r); else paintListRow(e, r, c);
    markRow(r);
  }

  function paintListRow(e: RowEls, r: number, c: LiveChannel): void {
    const nn = nowNext(live.guide.programs(r), nowMs);
    const loaded = !!nn.now || live.guide.loaded(r, nowMs);
    const sig = [nn.now ? nn.now.id + nn.now.endMs : loaded ? "-" : "~", nn.next ? nn.next.id + nn.next.startMs : ""].join("|");
    if (sig !== e.sig) {
      e.sig = sig;
      clear(e.el);
      e.el.appendChild(h("b", { class: "ch-num", text: c.number || "" }));
      e.el.appendChild(channelLogo(c));
      e.el.appendChild(channelName(c, mobile()));
      e.el.appendChild(h("div", { class: "ch-on" }, h("div", { class: nn.now ? "ch-t" : "ch-t none", text: nn.now ? nn.now.title : loaded ? "No information" : "…" }),
        nn.now ? h("div", { class: "ch-until" }, progressBar(progress(nn.now, nowMs)), h("span", { text: `until ${clockAt(nn.now.endMs)}` })) : null));
      e.el.appendChild(h("div", { class: "ch-next" }, nn.next ? h("b", { text: clockAt(nn.next.startMs) }) : null, nn.next ? h("span", { text: nn.next.title }) : null));
    } else if (nn.now) {
      const bar = e.el.querySelector(".ch-prog i") as HTMLElement | null;
      if (bar) bar.style.transform = `scaleX(${progress(nn.now, nowMs).toFixed(4)})`;
    }
  }

  function paintCells(e: RowEls, r: number): void {
    const k = perMs(), gap = dims().gap;
    const seen: Record<string, true> = {};
    for (const c of cellsOf(r, win.from, win.to)) {
      const loaded = !!c.program || live.guide.loaded(r, c.startMs);
      const id = [c.startMs, c.endMs, c.program ? c.program.id + c.program.title : loaded ? "-" : "~"].join("|");
      const w = (c.endMs - c.startMs) * k - gap;
      if (w <= 1) continue;
      seen[id] = true;
      let b = e.cells[id];
      if (!b) {
        const p = c.program;
        b = e.cells[id] = h("div", { class: "lg-cell", style: `left:${((c.startMs - base) * k).toFixed(1)}px;width:${w.toFixed(1)}px`, "data-s": String(c.startMs), "data-e": String(c.endMs) },
          h("div", { class: "lg-label" }, p ? h("b", { text: p.title }) : null, h("span", { text: p ? rangeText(p) : loaded ? "No information" : "Loading…" })));
        if (p) b.classList.add("prog");
        e.el.appendChild(b);
      }
      b.classList.toggle("air", !!c.program && nowMs >= c.startMs && nowMs < c.endMs);
      if (!mobile()) keepLabel(b, (c.startMs - base) * k, w);
    }
    for (const id of Object.keys(e.cells)) if (!seen[id]) { if (e.cells[id].parentNode) e.el.removeChild(e.cells[id]); delete e.cells[id]; }
  }

  /** A programme that began before the left edge keeps its label in view (mobile: CSS sticky). */
  function keepLabel(b: HTMLElement, left: number, w: number): void {
    const by = Math.max(0, Math.min(Math.round(x - left), w));
    const label = b.firstChild as HTMLElement;
    const t = by ? `translate3d(${by}px, 0, 0)` : "";
    if (label.style.transform === t && label.style.width) return;
    label.style.transform = t;
    label.style.width = `${Math.max(0, w - by).toFixed(0)}px`;
    label.style.visibility = w - by < 56 ? "hidden" : "";
  }

  /** The focus inside the body: its row (list) or its programme (guide). */
  function markRow(r: number): void {
    const e = rows[r];
    if (!e) return;
    const on = r === f.row;
    if (view === "channels") { e.el.classList.toggle("on", on); return; }
    if (e.head) e.head.classList.toggle("on", on);
    for (const id of Object.keys(e.cells)) {
      const b = e.cells[id];
      b.classList.toggle("on", on && f.anchorMs >= Number(b.getAttribute("data-s")) && f.anchorMs < Number(b.getAttribute("data-e")));
    }
  }
  function markAll(): void { for (const k of Object.keys(rows)) markRow(Number(k)); }

  /** Everything again: another view, another channel list, another size, a new left end. */
  function rebuild(): void {
    for (const k of Object.keys(rows)) dropRow(Number(k));
    for (const k of Object.keys(marks)) { ruler.removeChild(marks[Number(k)]); delete marks[Number(k)]; }
    win = { a: 0, b: -1, from: 0, to: 0 };
    own = null; leaving = [];
    el.classList.toggle("lt-guide", view === "guide");
    const n = channels().length;
    el.classList.toggle("lt-none", !n);
    chipEls.forEach((c, i) => c.classList.toggle("selected", VIEWS[i][0] === view));
    paintHint();
    if (!n) return;
    f = { ...f, row: Math.max(0, Math.min(n - 1, f.row)) };
    if (mobile()) {
      const d = dims();
      size.style.width = view === "guide" ? `${(d.channelW + (maxMs() - base) * perMs()).toFixed(0)}px` : "";
      size.style.height = `${(n * pitch() + (view === "guide" ? d.ruler : 0)).toFixed(0)}px`;
      moveTo(Math.min(x, maxX()), Math.min(y, maxY()), "jump");
    } else {
      size.style.width = size.style.height = "";
      top = topRow(f.row, top, visible(), n);
      moveTo(Math.min((f.viewMs - base) * perMs(), maxX()), top * pitch(), "jump");
    }
    wheeled = false;
    paintDetails();
  }

  /** The skeleton while the channels load, or why there are none. */
  function paintHint(): void {
    clear(hint);
    if (channels().length) return;
    if (live.channels === null && !live.failed) for (let i = 0; i < 5; i++) hint.appendChild(h("i", { class: "sk" }));
    else hint.appendChild(h("span", { text: live.failed ? "Couldn't load the channels. Trying again…" : "Your server has no TV channels." }));
  }

  // ── what the focus is on ──
  let shown = "";
  function focusedProgram(): LiveProgram | null {
    return nowNext(live.guide.programs(f.row), view === "channels" ? nowMs : f.anchorMs).now;
  }
  function paintDetails(): void {
    if (mobile()) return;
    const c = channels()[f.row];
    const p = c ? focusedProgram() : null;
    const key = c ? [c.key, p ? p.id + p.startMs : live.guide.loaded(f.row, view === "channels" ? nowMs : f.anchorMs)].join("|") : "none";
    if (key === shown) return;
    shown = key;
    const old = details.lastElementChild as HTMLElement | null;
    if (old) { old.classList.add("out"); setTimeout(() => { if (old.parentNode) old.parentNode.removeChild(old); }, 180); }
    const node = c
      ? h("div", { class: "lt-det pre" }, h("div", { class: "lt-source", text: channelLabel(c) }), h("div", { class: "lt-name", text: p ? p.title : c.name }),
        h("div", { class: "lt-meta", text: metaText(p, nowMs) }), p && p.overview ? h("div", { class: "lt-text", text: p.overview.replace(/\s*\n\s*/g, " ") }) : null)
      : h("div", { class: "lt-det empty pre" }, h("div", { class: "lt-name", text: "Live TV" }));
    details.appendChild(node);
    void node.offsetWidth;
    node.classList.remove("pre");
  }
  function detailsSoon(): void {
    const now = Date.now(), gliding = now - lastMove < 150;
    lastMove = now;
    if (detailTimer) clearTimeout(detailTimer);
    if (gliding) detailTimer = setTimeout(paintDetails, 90); else paintDetails();
  }

  function paintFocus(): void { if (inBody()) markAll(); }

  // ── moving ──

  function setFocus(next: GuideFocus, how: "glide" | "stay"): void {
    f = next;
    if (how === "glide") {
      const n = channels().length;
      if (mobile()) {
        const p = pitch(), h0 = bodyH();
        const ny = f.row * p < y ? f.row * p : (f.row + 1) * p > y + h0 ? (f.row + 1) * p - h0 : y;
        moveTo(Math.min((f.viewMs - base) * perMs(), maxX()), ny, "jump");
      } else {
        top = topRow(f.row, top, visible(), n);
        moveTo((f.viewMs - base) * perMs(), top * pitch(), "glide");
      }
    }
    markAll();
    detailsSoon();
  }

  /** After the wheel (or a finger): the focus goes on from what is in view. */
  function syncToView(): void {
    if (!wheeled) return;
    wheeled = false;
    const n = channels().length, p = pitch();
    top = Math.max(0, Math.min(Math.max(0, n - visible()), Math.round(y / p)));
    const viewMs = view === "guide" ? base + x / perMs() : f.viewMs;
    const out = f.anchorMs < viewMs || f.anchorMs >= viewMs + spanMs();
    f = { row: Math.max(top, Math.min(Math.min(n, top + visible()) - 1, f.row)), viewMs, anchorMs: view === "guide" && out ? viewMs + 60_000 : f.anchorMs };
  }

  function move(m: "left" | "right" | "up" | "down"): boolean {
    if (view === "channels" && (m === "left" || m === "right")) return true;
    syncToView();
    const next = moveFocus(m, f, (r) => cellsOf(r), channels().length, base, maxMs(), spanMs());
    if (!next) return false;
    setFocus(next, "glide");
    navChime();
    return true;
  }

  function page(by: number): void {
    syncToView();
    const row = Math.max(0, Math.min(channels().length - 1, f.row + by * visible()));
    if (row !== f.row) { setFocus({ ...f, row }, "glide"); navChime(); }
  }

  function setView(v: LiveView): void {
    if (v === view) return;
    view = v;
    // (both views share the focused channel; the guide opens at now)
    f = { ...f, anchorMs: Math.max(nowMs, f.viewMs), viewMs: f.viewMs };
    if (mobile()) { x = 0; y = 0; }
    rebuild();
  }

  function watch(c: LiveChannel | undefined): void {
    if (c && app.top === screen) app.push(livePlayerScreen(app, c.key));
  }

  /** Mobile: a programme in the guide first says what it is. */
  function pick(c: LiveChannel, p: LiveProgram | null): void {
    sheet = sideSheet(el, { title: p ? p.title : c.name, subtitle: channelLabel(c), onClose: () => { sheet = null; focus.set(body); } }, (b, fo, close) => {
      const btn: HTMLElement = h("div", { class: "lumen-btn primary", "data-row": "watch", text: `Watch ${c.name}` });
      b.appendChild(h("div", { class: "lt-meta", text: metaText(p, nowMs) }));
      if (p && p.overview) b.appendChild(h("div", { class: "lt-text", text: p.overview }));
      b.appendChild(btn);
      fo.set(btn);
      return { onOk: () => { close(); watch(c); } };
    });
  }

  const chipOf = (v: LiveView): HTMLElement => chipEls[VIEWS.map((q) => q[0]).indexOf(v)];
  function focusNav(): void { nav.pills.forEach((tab, p) => { if (tab === "live") focus.set(p); }); }
  function focusBody(): void { if (channels().length) { focus.set(body); markAll(); } }

  // ── time and data ──

  function onTick(): void {
    nowMs = Date.now();
    live.refresh();
    if (!el.isConnected) return;
    const b = guideStart(nowMs);
    if (b > base) {
      // the hours behind us leave the guide
      const by = (b - base) * perMs();
      base = b;
      f = { ...f, viewMs: Math.max(base, f.viewMs), anchorMs: Math.max(f.anchorMs, base) };
      if (f.anchorMs < nowMs && f.viewMs === base && !inBody()) f.anchorMs = nowMs;
      x = Math.max(0, x - by);
      rebuild();
      return;
    }
    placeNow();
    fill(false);
    markAll();
    paintDetails();
  }

  let guideTimer: ReturnType<typeof setTimeout> | undefined;
  const unlisten = live.listen((e) => {
    if (!alive) return;
    if (e === "active") live.refresh();
    if (e === "channels") {
      const had = !el.classList.contains("lt-none") && Object.keys(rows).length > 0;
      const at = channels().map((c) => c.key).indexOf(live.current || "");
      if (!had && at >= 0) f = { ...f, row: at };
      rebuild();
      if (channels().length && !had && (navAuto || !focus.element)) focusBody();
      if (!channels().length && inBody()) focusNav();
    }
    // several windows land together: painted once
    if (e === "guide" && !guideTimer) guideTimer = setTimeout(() => {
      guideTimer = undefined;
      if (!alive || !el.isConnected) return;
      fill(!!trimTimer);
      markAll();
      paintDetails();
    }, 30);
  });

  const onResize = (): void => { if (el.isConnected && channels().length) rebuild(); };
  const onScroll = (): void => {
    if (!mobile() || !el.isConnected) return;
    wheeled = true;
    moveTo(view === "guide" ? body.scrollLeft : x, body.scrollTop, "native");
  };
  if (BROWSER_BUILD) {
    window.addEventListener("resize", onResize);
    body.addEventListener("scroll", onScroll, { passive: true });
  }

  /** The row / programme under the pointer. */
  function under(t: Element | null): { row: number; ms: number | null; head: boolean } | null {
    const r = t && t.closest ? t.closest("[data-r]") : null;
    if (!r || !body.contains(r)) return null;
    const c = (t as Element).closest(".lg-cell");
    return { row: Number(r.getAttribute("data-r")), ms: c ? Number(c.getAttribute("data-s")) : null, head: r.classList.contains("lg-head") };
  }

  const screen: Screen = {
    el,
    route: "live",
    screensaver: true,
    channelKeys: true,
    atFoot: () => !inBody() || foot,
    enter() {
      nowMs = Date.now();
      live.refresh();
      if (!tick) tick = setInterval(onTick, TICK_MS);
      if (!entered) {
        entered = true;
        navAuto = !stayOnNav;
        const at = channels().map((c) => c.key).indexOf(live.current || "");
        if (at >= 0) f = { ...f, row: at };
        rebuild();
        paintDetails();
        if (channels().length && navAuto) focusBody(); else focusNav();
        return;
      }
      // back from the player: on the channel watched last
      const at = channels().map((c) => c.key).indexOf(live.current || "");
      if (at >= 0) f = { ...f, row: at };
      if (mobile()) { const sx = x, sy = y; rebuild(); moveTo(Math.min(sx, maxX()), Math.min(sy, maxY()), "jump"); }
      else rebuild();
      onTick();
      if (inBody()) markAll();
    },
    destroy() {
      alive = false;
      unlisten();
      if (tick) clearInterval(tick);
      for (const t of [trimTimer, detailTimer, guideTimer]) if (t) clearTimeout(t);
      if (BROWSER_BUILD) window.removeEventListener("resize", onResize);
    },
    wheel(dx: number, dy: number) {
      if (sheet || mobile()) return false;
      if (!channels().length) return true;
      wheeled = true;
      moveTo(view === "guide" ? Math.max(0, Math.min(maxX(), x + dx)) : x, Math.max(0, Math.min(maxY(), y + dy)), "wheel");
      return true;
    },
    pointerMove(t: Element | null, _at?: PointerAt) {
      if (sheet || mobile()) return;
      const u = under(t);
      if (!u) return;
      const ms = view === "guide" && u.ms !== null ? Math.max(u.ms, base + x / perMs()) : f.anchorMs;
      if (u.row === f.row && ms === f.anchorMs && inBody()) return;
      setFocus({ ...f, row: u.row, anchorMs: ms }, "stay");
      if (!inBody()) focus.set(body, true);
    },
    pointerClick(t: Element) {
      if (sheet) return false;
      const u = under(t);
      if (!u) return body.contains(t); // (between the rows: nothing)
      const c = channels()[u.row];
      if (!c) return true;
      if (!mobile() || view === "channels" || u.head) { setFocus({ ...f, row: u.row }, "stay"); focus.set(body, true); watch(c); return true; }
      const cell = u.ms === null ? null : cellAt(cellsOf(u.row), Math.max(u.ms, base));
      pick(c, cell ? cell.program : null);
      return true;
    },
    action(a: Action, repeat: boolean) {
      if (sheet) return sheet.action(a);
      const cur = focus.element;
      if (cur) navAuto = false;
      if (cur && nav.pills.has(cur)) {
        if (a === "down") { if (channels().length) focus.set(chipOf(view)); return true; }
        if (a === "left" || a === "right") { focus.move(a); return true; }
        if (a === "up") return true;
        if (a === "ok") {
          const tab = nav.pills.get(cur);
          if (tab !== "live") { if (tab) openTab(app, tab); }
          else if (mobile()) { moveTo(x, 0, "jump"); } // the tab again: back to the top
          else focusBody();
          return true;
        }
        return a !== "back";
      }
      const chip = cur ? chipEls.indexOf(cur) : -1;
      if (chip >= 0) {
        if (a === "up") { focusNav(); return true; }
        if (a === "down") { focusBody(); return true; }
        if (a === "left" || a === "right") { const c = chipEls[chip + (a === "left" ? -1 : 1)]; if (c) focus.set(c); return true; }
        if (a === "ok") { setView(VIEWS[chip][0]); return true; }
        return a !== "back";
      }
      if (!inBody()) { if (a !== "back") focusNav(); return a !== "back"; }
      switch (a) {
        // (held at the top: stop there, the chips take a fresh press)
        case "up": if (!move("up") && !repeat) focus.set(chipOf(view)); return true;
        case "down": foot = !move(a); return true;
        case "left": case "right": move(a); return true;
        case "chup": page(-1); return true;
        case "chdown": page(1); return true;
        case "ok": case "play": case "playpause": if (!repeat) watch(channels()[f.row]); return true;
        default: return a !== "back";
      }
    },
  };
  return screen;
}
