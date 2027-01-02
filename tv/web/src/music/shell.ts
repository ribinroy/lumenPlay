/**
 * What every music page is made of: the chrome, one scroller, the focus engine, and lists that only
 * keep the rows near the view in the page (a library of thousands of albums stays light).
 */
import type { App, Screen } from "../app";
import { BROWSER_BUILD } from "../buildTarget";
import { demoUsers } from "../demoHome";
import { favoritesActive } from "../favoritesStore";
import { liveActive } from "../live/store";
import { isMobile } from "../mobile/kit";
import type { Action } from "../platform";
import { dominantColor } from "../screens/ambientColor";
import { GLOW, tame } from "./contrast";
import { openFromPage, openTab } from "../screens/tabs";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, headerTabs, topNav } from "../ui/chrome";
import { h } from "../ui/dom";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { makeActs, type Acts } from "./acts";
import { artSrc, loadNear } from "./parts";
import { musicActive } from "./store";

export interface Shell extends Acts {
  el: HTMLElement;
  /** The one scrolling box. */
  scroller: HTMLElement;
  focus: Focus;
  ambient: Ambient;
  /** Take the page's colour from [art]. */
  glow(art: string | undefined): void;
  lists: Windowed[];
  screen: Screen;
  alive(): boolean;
}

/** [menu]: "tab" = the Music tab; "page" = a page opened from there, under the same menu (on phones Back, search and settings instead); null = only search and settings. */
export function makeShell(app: App, cls: string, menu: "tab" | "page" | null, hooks: { enter?(first: boolean): void; destroy?(): void; down?(): void; start(): HTMLElement | null } ): Shell {
    const ambient = new Ambient(DEFAULT_AMBIENT, (c) => tame(c, GLOW));
  const nav = menu ? topNav("music", favoritesActive(app), liveActive(app), musicActive(app)) : null;
  const tabs = !menu || BROWSER_BUILD && menu === "page" ? headerTabs() : null;
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers(), tabs || undefined);
  const scroller = h("div", { class: "mu-scroll" });
  const el = h("div", { class: `screen mu ${cls}` }, ambient.el, headerLogo(), nav ? nav.el : null, status.el, scroller);
  const kit = makeActs(app, el, scroller);
  const lists: Windowed[] = [];
  let alive = true, entered = false, top = 0, smooth = false;
  let lastBody: HTMLElement | null = null;

  const focus = new Focus(el, (f, pointer) => {
    if (tabs) tabs.note(f);
    if (!scroller.contains(f)) return;
    lastBody = f;
    if (pointer) return;
    reveal(f);
  });
  /** Scroll [f] into view: a rail sideways, the page up and down. */
  function reveal(f: HTMLElement): void {
    const go = (box: HTMLElement, o: ScrollToOptions): void => { if (typeof box.scrollTo === "function") box.scrollTo({ ...o, behavior: smooth ? "smooth" : "auto" }); };
    const rail = f.closest(".mu-rail") as HTMLElement | null;
    if (rail) {
      const x = f.offsetLeft, pad = 100;
      if (x - pad < rail.scrollLeft) go(rail, { left: Math.max(0, x - pad) });
      else if (x + f.offsetWidth + pad > rail.scrollLeft + rail.clientWidth) go(rail, { left: x + f.offsetWidth + pad - rail.clientWidth });
    }
    let y = 0;
    for (let n: HTMLElement | null = f; n && n !== scroller; n = n.offsetParent as HTMLElement | null) y += n.offsetTop;
    const above = scroller.clientHeight * 0.2, below = scroller.clientHeight * 0.3;
    // above the first song or cover (the page's buttons, its chips): all the way up, nothing higher can be chosen
    const first = scroller.querySelector(".mu-song, .mu-tile");
    if (first && f.compareDocumentPosition(first) & Node.DOCUMENT_POSITION_FOLLOWING && !f.contains(first)) y = Math.min(y, above);
    if (y - above < scroller.scrollTop) go(scroller, { top: Math.max(0, y - above) });
    else if (y + f.offsetHeight + below > scroller.scrollTop + scroller.clientHeight) go(scroller, { top: y + f.offsetHeight + below - scroller.clientHeight });
  }
  scroller.addEventListener("scroll", () => { if (!el.isConnected) return; top = scroller.scrollTop; for (const l of lists) l.draw(); loadNear(scroller); }, { passive: true });

  const shell: Shell = Object.assign(Object.create(kit) as Acts, {
    el, scroller, focus, ambient, lists,
    alive: () => alive,
    glow(art: string | undefined) { void dominantColor(`music:${art || ""}`, artSrc(art, 240)).then((c) => { if (alive) ambient.set(c); }); },
    screen: null as unknown as Screen,
  });
  /** A page's header: the whole menu, or on phones the two icons (the window may become one or the other). */
  const header = (): void => {
    if (!BROWSER_BUILD || !nav || !tabs) return;
    const phone = isMobile(), lost = focus.element;
    if (phone === !nav.el.parentNode && phone === !!tabs.el.parentNode) return;
    if (phone) { if (nav.el.parentNode) el.removeChild(nav.el); status.el.insertBefore(tabs.el, status.el.firstChild); }
    else { if (tabs.el.parentNode) tabs.el.parentNode.removeChild(tabs.el); el.insertBefore(nav.el, status.el); }
    if (lost && !el.contains(lost)) body();
  };
  const onResize = (): void => { header(); if (el.isConnected) for (const l of lists) l.layout(); loadNear(scroller); };
  window.addEventListener("resize", onResize);

  const toNav = (): void => { if (nav && nav.el.parentNode) nav.pills.forEach((t, f) => { if (t === "music") focus.set(f); }); else if (tabs) focus.set(tabs.entry()); };
  const body = (): void => { const f = lastBody && scroller.contains(lastBody) ? lastBody : hooks.start(); if (f) focus.set(f); };

  shell.screen = {
    el,
    enter() {
      const first = !entered;
      entered = true;
      header();
      if (!first) { scroller.scrollTop = top; for (const l of lists) l.layout(); }
      hooks.enter?.(first);
      kit.mark();
      loadNear(scroller);
      if (!first && focus.element) focus.set(focus.element);
      smooth = true;
    },
    longPress: (f) => kit.openMenu(f),
    pointerClick(target) {
      return !kit.menu && kit.click(target, (f) => focus.set(f, true));
    },
    action(a: Action, repeat: boolean) {
      if (kit.menu) return kit.menu.action(a);
      const f = focus.element;
      if (!f) { if (a === "back") return false; body(); return true; }
      const pills = nav && nav.pills.has(f) ? nav.pills : tabs && tabs.pills.has(f) ? tabs.pills : null;
      if (pills) {
        if (a === "left" || a === "right") { focus.move(a); return true; }
        if (a === "down") { body(); return true; }
        if (a === "ok") { const t = pills.get(f); if (t === "music" && menu === "tab") body(); else if (t && menu === "page") openFromPage(app, t); else if (t) openTab(app, t); return true; }
        return a !== "back";
      }
      if (a === "up" || a === "down") {
        // in a grid the next row's cover straight above / below, not the one it had last
        const grid = /^(.*~)(\d+)$/.exec(f.getAttribute("data-row") || "");
        if (grid) focus.forget(grid[1] + (Number(grid[2]) + (a === "down" ? 1 : -1)));
        const before = focus.element;
        const moved = focus.move(a);
        // (only Now playing's queue scrolls: the rest of its body is the page too)
        if (a === "up" && (!moved || focus.element && !scroller.contains(focus.element) && !focus.element.closest(".np-body"))) { if (before) lastBody = before; toNav(); }
        else if (!moved && a === "down" && hooks.down) hooks.down();
        return true;
      }
      if (a === "left" || a === "right") { focus.move(a); return true; }
      if (a === "ok") { kit.ok(f, repeat, () => focus.element === f); return true; }
      if (a === "play" || a === "playpause") { const act = kit.get(f); if (act) (act.play || act.ok)(); return true; }
      return false;
    },
    destroy() {
      alive = false;
      holdOk.cancel();
      kit.destroy();
      window.removeEventListener("resize", onResize);
      status.destroy();
      ambient.destroy();
      hooks.destroy?.();
    },
  };
  return shell;
}

/** Between two songs of a list: the focused one stands clear of its neighbours (music.css has it for two columns). */
export const songGap = (mobile: boolean): number => (mobile ? 6 : 12);
export interface Box { cols: number; w: number; h: number; gapX: number; gapY: number }

/** A long list or grid: only the rows in and around the view exist. */
export class Windowed {
  readonly el: HTMLElement;
  private made: Record<number, HTMLElement> = {};
  private box: Box = { cols: 1, w: 0, h: 1, gapX: 0, gapY: 0 };
  private count = 0;
  private keys: Record<number, string | number> = {};
  /** What the [i]-th is: with it, [reset] keeps what is still there and only moves it ([glide]: visibly). */
  key?: (i: number) => string | number;
  /** The view came near the end of what there is. */
  onEnd?: () => void;
  /** The rows from … to (without it) are there now. */
  onDraw?: (from: number, to: number) => void;
  constructor(private shell: Shell, cls: string, private measure: (width: number) => Box, private make: (i: number, row: string) => HTMLElement, private row: string) {
    this.el = h("div", { class: `mu-window ${cls}` });
    shell.lists.push(this);
  }
  setCount(n: number): void { this.count = n; this.layout(); }
  /** What is shown changed: every row is made again, or moved to its new place ([key]). */
  reset(glide = false): void {
    const old = this.made, keys = this.keys, was: Array<[HTMLElement, number]> = [];
    if (!this.key) { for (const k of Object.keys(old)) this.drop(Number(k)); this.layout(); return; }
    const by: Record<string, HTMLElement> = {};
    for (const k of Object.keys(old)) { const e = old[Number(k)]; by[keys[Number(k)]] = e; if (glide) was.push([e, e.getBoundingClientRect().top]); }
    this.made = {};
    this.keys = {};
    for (let i = 0; i < this.count; i++) { const k = this.key(i), e = by[k]; if (e) { this.made[i] = e; this.keys[i] = k; delete by[k]; } }
    for (const k of Object.keys(by)) if (by[k].parentNode) (by[k].parentNode as Node).removeChild(by[k]);
    // document order is the focus order
    let prev: HTMLElement | null = null;
    for (const k of Object.keys(this.made)) { const e = this.made[Number(k)], at: ChildNode | null = prev ? prev.nextSibling : this.el.firstChild; if (at !== e) this.el.insertBefore(e, at); prev = e; }
    this.layout();
    this.each((_, e) => { e.style.transition = "none"; e.style.transform = ""; });
    const scale = this.scale();
    for (const [e, y] of was) if (e.parentNode) { const d = (y - e.getBoundingClientRect().top) / scale; if (Math.abs(d) > 0.5) e.style.transform = `translateY(${d.toFixed(1)}px)`; }
    void this.el.offsetWidth;
    this.each((_, e) => { e.style.transition = ""; e.style.transform = ""; });
  }
  /** Client px per px here (the TV canvas is scaled to the window). */
  scale(): number { const s = this.shell.scroller; return s.offsetHeight ? s.getBoundingClientRect().height / s.offsetHeight || 1 : 1; }
  get pitch(): number { return this.box.h + this.box.gapY; }
  get size(): number { return this.count; }
  each(fn: (i: number, e: HTMLElement) => void): void { for (const k of Object.keys(this.made)) fn(Number(k), this.made[Number(k)]); }
  indexOf(e: Element | null): number { for (const k of Object.keys(this.made)) if (this.made[Number(k)] === e) return Number(k); return -1; }
  /** The [i]-th, made now if need be. */
  at(i: number): HTMLElement | null { if (i < 0 || i >= this.count) return null; return this.made[i] || this.put(i); }

  layout(): void {
    const width = this.el.clientWidth;
    if (!width) return;
    this.box = this.measure(width);
    const rows = Math.ceil(this.count / this.box.cols);
    this.el.style.height = `${Math.max(0, rows * (this.box.h + this.box.gapY) - this.box.gapY)}px`;
    for (const k of Object.keys(this.made)) { const i = Number(k); if (i >= this.count) this.drop(i); else this.place(i); }
    this.draw();
  }
  draw(): void {
    if (!this.el.clientWidth) return;
    const s = this.shell.scroller;
    let y = 0;
    for (let n: HTMLElement | null = this.el; n && n !== s; n = n.offsetParent as HTMLElement | null) y += n.offsetTop;
    const view = s.clientHeight || 1080, pitch = this.box.h + this.box.gapY;
    const a = Math.max(0, Math.floor((s.scrollTop - y - view * 0.8) / pitch)) * this.box.cols;
    const b = Math.min(this.count, (Math.ceil((s.scrollTop - y + view * 1.8) / pitch) + 1) * this.box.cols);
    let fresh = false;
    for (let i = a; i < b; i++) if (!this.made[i]) { this.put(i); fresh = true; }
    const held = this.shell.focus.element;
    for (const k of Object.keys(this.made)) { const i = Number(k); if ((i < a || i >= b) && this.made[i] !== held) this.drop(i); }
    if (fresh) this.shell.mark();
    if (this.onDraw) this.onDraw(a, b);
    if (this.onEnd && b >= this.count - this.box.cols * 2) this.onEnd();
  }
  /** The [i]-th became something else: made again in its place, with the focus if it had it. */
  again(i: number): void {
    const old = this.made[i];
    if (!old) return;
    const held = this.shell.focus.element === old;
    delete this.made[i];
    const e = this.put(i);
    if (held) this.shell.focus.set(e, true);
    if (old.parentNode) old.parentNode.removeChild(old);
  }
  /** The first and the last one (without it) in view. */
  view(): [number, number] {
    const s = this.shell.scroller, pitch = this.pitch;
    let y = 0;
    for (let n: HTMLElement | null = this.el; n && n !== s; n = n.offsetParent as HTMLElement | null) y += n.offsetTop;
    return [Math.max(0, Math.floor((s.scrollTop - y) / pitch)) * this.box.cols, Math.min(this.count, Math.ceil((s.scrollTop - y + (s.clientHeight || 1080)) / pitch) * this.box.cols)];
  }
  /** Scroll so that the [i]-th is the first in view, [above] px below the top. */
  jump(i: number, above: number): void {
    let y = 0;
    for (let n: HTMLElement | null = this.el; n && n !== this.shell.scroller; n = n.offsetParent as HTMLElement | null) y += n.offsetTop;
    this.shell.scroller.scrollTop = i ? y + Math.floor(i / this.box.cols) * this.pitch - above : 0;
    this.draw();
  }
  private put(i: number): HTMLElement {
    const r = `${this.row}~${Math.floor(i / this.box.cols)}`;
    const e = this.make(i, r);
    this.made[i] = e;
    if (this.key) this.keys[i] = this.key(i);
    this.place(i);
    // document order is the focus order: in front of the next one there is
    let after: HTMLElement | null = null, best = Infinity;
    for (const k of Object.keys(this.made)) { const j = Number(k); if (j > i && j < best) { best = j; after = this.made[j]; } }
    this.el.insertBefore(e, after);
    return e;
  }
  private place(i: number): void {
    const { cols, w, h: hh, gapX, gapY } = this.box, e = this.made[i];
    const r = Math.floor(i / cols);
    if (e.hasAttribute("data-row")) e.setAttribute("data-row", `${this.row}~${r}`);
    e.style.width = `${w}px`;
    e.style.height = `${hh}px`;
    e.style.left = `${(i % cols) * (w + gapX)}px`;
    e.style.top = `${r * (hh + gapY)}px`;
  }
  private drop(i: number): void { const e = this.made[i]; delete this.made[i]; delete this.keys[i]; if (e && e.parentNode) e.parentNode.removeChild(e); }
}
