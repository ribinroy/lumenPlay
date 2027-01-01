/**
 * A collection (Plex collection / Jellyfin box set), as on Android (collection/CollectionScreen.kt):
 * Home's language on one row — the ambient glow from the focused poster, the details block
 * following focus (the collection itself until a title is focused) and a left-anchored poster
 * rail of the collection's titles, in release order and merged across servers (every server's
 * version of the collection is asked; GETs only). OK opens a title's Details; Play plays it.
 */
import { kidsGate } from "../kidsState";
import { kidsBlockedScreen } from "./kids";
import { stageW } from "../ui/stage";
import { serverMarks } from "../serverMarks";
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { itemTabName, titleRoute } from "../routes";
import { artUrl } from "../artUrl";
import { loadCollection, sourcesFor } from "../homeLoad";
import { isMobile } from "../mobile/kit";
import { KIND_LABEL, type MediaItem } from "../model";
import type { Action } from "../platform";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, headerTabs } from "../ui/chrome";
import { h, serverGlyph } from "../ui/dom";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { scrolledBy, webPointer } from "../ui/pointer";
import { horizontal, wheelMove } from "../ui/wheel";
import { demoUsers } from "../demoHome";
import { detailsScreen } from "./details";
import { dominantColor } from "./ambientColor";
import { card, cardArt } from "./cards";
import { detailsContent } from "./heroDetails";
import { playItem } from "./playItem";
import { openTab } from "./tabs";

const EDGE = 96;
const GAP = 24;
const PORT_H = 250;

export function collectionScreen(app: App, asked: MediaItem, scale = 1): Screen {
  const kids = kidsGate();
  const shown = kids ? kids.title(asked) : asked;
  if (!shown) return kidsBlockedScreen(app);
  const collection: MediaItem = shown;
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const details = h("div", { class: "details" });
  const versions = collection.versions ?? [collection];
  const kinds = versions.map((v) => v.kind).filter((k, i, a) => a.indexOf(k) === i);
  const sub = h("span");
  const head = h("div", { class: "row-head" }, h("b", { text: collection.title }), sub,
    ...(serverMarks() ? kinds : []).map((k) => serverGlyph(k, "col-mark")));
  const cardH = PORT_H * scale;
  const cardW = Math.round(cardH * (2 / 3) * 10) / 10;
  const shownH = Math.round((cardH - 4) * 10) / 10;
  const track = h("div", { class: "track", style: `top:${(60 + cardH * 0.05).toFixed(1)}px;height:${shownH}px` });
  const msg = h("div", { class: "col-msg", text: "Loading the collection…" });
  const row = h("div", { class: "row active" }, head, track, msg);
  // the header's search · settings · servers / clock / Wi-Fi, as on Details (Android: the app-wide header)
  const hdr = headerTabs();
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers(), hdr);
  const el = h("div", { class: "screen home collection-screen" }, ambient.el, headerLogo(), status.el, details, h("div", { class: "col-area" }, row));
  const focus = new Focus(el, (f, fromPointer) => onFocus(f, fromPointer));
  const cards: HTMLElement[] = [];
  let titles: MediaItem[] = [];
  let index = -1;
  let scrollX = 0;
  let alive = true;
  let colorTimer: ReturnType<typeof setTimeout> | undefined;

  setSubtitle(collection.childCount);
  showDetails(collection, 0);

  /** "4 titles · Plex + Jellyfin". */
  function setSubtitle(n: number | undefined): void {
    const count = n ? (n === 1 ? "1 title" : `${n} titles`) : null;
    // one server connected: just "4 titles"
    sub.textContent = [count, serverMarks() ? kinds.map((k) => KIND_LABEL[k]).join(" + ") || null : null].filter(Boolean).join(" · ");
  }

  function showDetails(item: MediaItem, dx: number): void {
    const old = details.lastElementChild as HTMLElement | null;
    if (old) {
      old.style.transform = `translate3d(${-dx * 24}px, 0, 0)`;
      old.classList.add("out");
      setTimeout(() => { if (old.parentNode) old.parentNode.removeChild(old); }, 180);
    }
    const node = detailsContent(item);
    node.style.transform = `translate3d(${dx * 24}px, 0, 0)`;
    node.classList.add("pre");
    details.appendChild(node);
    void node.offsetWidth;
    node.classList.remove("pre");
    node.style.transform = "";
  }

  function onFocus(f: HTMLElement, fromPointer = false): void {
    hdr.note(f);
    const i = cards.indexOf(f);
    if (i < 0 || i === index) return;
    // mobile mode, touch: a tap opens the title at once — the hero keeps the collection (the
    // grid scrolls natively); with a keyboard (html.m-kbd) it follows focus as on the TV
    if (BROWSER_BUILD && isMobile() && !document.documentElement.classList.contains("m-kbd")) { index = i; return; }
    const dx = index < 0 ? 0 : Math.sign(i - index);
    index = i;
    // the focused card rests at the left edge; at the end of the rail the highlight drifts right
    const x = Math.max(0, Math.min(i * (cardW + GAP), content() - stageW()));
    // browser (mouse / trackpad): a hover or click never slides the rail (the card would move
    // out from under the pointer); the wheel scrolls it
    if (x !== scrollX && !(fromPointer && webPointer())) { scrollX = x; track.style.transform = `translate3d(${-x}px, 0, 0)`; }
    showDetails(titles[i], dx);
    if (colorTimer) clearTimeout(colorTimer);
    colorTimer = setTimeout(() => {
      void dominantColor(titles[i].key, artUrl(cardArt(titles[i], false), cardW * 1.1, shownH * 1.1), titles[i], app).then((c) => { if (focus.element === f) ambient.set(c); });
    }, 120);
  }

  /** The rail's width: its cards, the gaps, the edges each side. */
  function content(): number { return EDGE * 2 + cards.length * cardW + GAP * Math.max(0, cards.length - 1); }

  async function load(): Promise<void> {
    const got = await loadCollection(sourcesFor(app), collection).catch(() => null);
    if (!alive) return;
    titles = got ?? [];
    if (!titles.length) { msg.textContent = got === null ? "Couldn't load this collection" : "This collection is empty"; return; }
    msg.parentNode && msg.parentNode.removeChild(msg);
    setSubtitle(titles.length);
    titles.forEach((t, i) => {
      const c = card(t, "collection", false, cardW, shownH, Math.min(i, 6) * 30);
      cards.push(c);
      track.appendChild(c);
    });
    focus.set(cards[0]);
  }

  async function play(item: MediaItem, startMs?: number): Promise<void> { await playItem(app, item, routed, undefined, startMs); }

  void load();

  const routed: Screen = {
    el,
    screensaver: true,
    // browser, wheel / trackpad: the rail scrolls (a plain wheel too: the page has one row)
    wheel(dx: number, dy: number) {
      if (BROWSER_BUILD && isMobile()) return false;
      const x = scrolledBy(scrollX, horizontal(dx, dy) ? dx : dy, content() - stageW());
      if (x !== scrollX) { scrollX = x; wheelMove(track, `translate3d(${-x}px, 0, 0)`); }
      return true;
    },
    longPress: (c: HTMLElement) => { const i = cards.indexOf(c); if (i < 0) return false; app.push(detailsScreen(app, titles[i], scale)); return true; },
    action(a: Action, repeat: boolean) {
      // the header's search · settings: Left / Right between them, Down back to the rail, OK opens
      const f0 = focus.element;
      const tab = f0 ? hdr.pills.get(f0) : undefined;
      if (tab) {
        return hdr.keys(a, focus, tab, () => { if (cards.length) focus.set(cards[Math.max(0, Math.min(index, cards.length - 1))]); }, (t) => openTab(app, t));
      }
      const i = f0 ? cards.indexOf(f0) : -1;
      if (a === "left" || a === "right") {
        const next = cards[i + (a === "left" ? -1 : 1)];
        if (next) focus.set(next);
        return true;
      }
      if (a === "up") { focus.set(hdr.entry()); return true; }
      if (a === "down") return true;
      if (a === "ok") {
        const f = focus.element;
        if (i >= 0 && f) holdOk.press(() => { if (focus.element === f) app.push(detailsScreen(app, titles[i], scale)); }, () => { app.push(detailsScreen(app, titles[i], scale)); }, repeat);
        return true;
      }
      if ((a === "play" || a === "playpause") && i >= 0) { void play(titles[i]); return true; }
      return false;
    },
    destroy() {
      alive = false;
      holdOk.cancel();
      ambient.destroy();
      status.destroy();
      if (colorTimer) clearTimeout(colorTimer);
    },
  };
  if (BROWSER_OR_TEST) { routed.route = titleRoute(collection) ?? undefined; routed.tabName = itemTabName(collection); }
  return routed;
}
