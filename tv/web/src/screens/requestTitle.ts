/**
 * A title from the request server, in Details' look (Android ui/requests/RequestTitleScreen.kt):
 * backdrop, title, meta, overview, where a request for it stands, the buttons (Open in library ·
 * Request · Request in 4K · My requests · Cancel request) and the cast. A movie is asked for with
 * one press; a show asks which seasons. [detailsScreen] sends every request title here.
 */
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { artUrl } from "../artUrl";
import { isMobile } from "../mobile/kit";
import { REQUEST_SERVER, type MediaItem, type RequestState } from "../model";
import type { Action } from "../platform";
import { errorOf } from "../requests/client";
import { ownedCopy, requestsHub } from "../requests/hub";
import {
  cancellable, explain, NOT_IN_YOUR_LIBRARY, offers, openSeasons, pick, pickLabel, refId, refOf, requestHint, requestLabel, stateLabel, stateOf,
  type RequestQuotas, type RequestRef, type RequestTitle,
} from "../requests/rules";
import { headerLogo, headerStatus, headerTabs } from "../ui/chrome";
import { clear, h } from "../ui/dom";
import { Focus } from "../ui/focus";
import { scrolledBy } from "../ui/pointer";
import { glassRow, pillButton, sideSheet, type Sheet } from "../ui/sheet";
import { stageH, stageW } from "../ui/stage";
import { horizontal, wheelMove } from "../ui/wheel";
import { demoUsers } from "../demoHome";
import { detailsScreen, meta, titleBlock } from "./details";
import { kidsActive } from "../kidsState";
import { kidsBlockedScreen } from "./kids";
import { requestsScreen } from "./requests";
import { openTab } from "./tabs";

const EDGE = 96;
/** "Press again to cancel" goes back by itself. */
const ARM_MS = 4000;

/** The dot beside a request's state (Android stateColor). */
export const stateTone = (s: RequestState): string =>
  s === "AVAILABLE" || s === "PARTIAL" ? "on" : s === "REQUESTED" || s === "PROCESSING" ? "wait" : s === "NONE" ? "off" : "danger";

/** A page for [ref] before anything about it is known (a link, a reload). */
export function requestPlaceholder(ref: RequestRef): MediaItem {
  const id = refId(ref);
  return { key: `jellyfin:${REQUEST_SERVER}:${id}`, kind: "jellyfin", serverId: REQUEST_SERVER, serverName: "Requests", id, type: ref.tv ? "show" : "movie", title: "", providerIds: {} };
}

export function requestTitleScreen(app: App, opened: MediaItem, cardScale = 1): Screen {
  if (kidsActive()) return kidsBlockedScreen(app);
  const hub = requestsHub(app);
  const ref = refOf(opened) as RequestRef;
  let item = opened;
  let title: RequestTitle | null = null;
  let quotas: RequestQuotas | null = null;
  /** The user's own copy, when one of their servers has the title after all. */
  let owned: MediaItem | null = null;
  let error: string | null = null;
  /** A request or a cancel is on its way: the buttons do nothing until it is answered. */
  let busy = false;
  let alive = true;
  let sheet: Sheet | null = null;
  let armed: ReturnType<typeof setTimeout> | null = null;
  let noticeTimer: ReturnType<typeof setTimeout> | undefined;
  let shownBackdrop: string | undefined;
  /** The season sheet: focus to its Request button. */
  let toSend: (() => void) | null = null;

  const backdrop = h("div", { class: "det-backdrop" });
  const column = h("div", { class: "det-column" });
  const page = h("div", { class: "det-page" }, column);
  const view = h("div", { class: "det-view" }, page);
  const notice = h("div", { class: "home-notice req-notice" });
  const hdr = headerTabs();
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers(), hdr);
  const el = h("div", { class: "screen details-screen request-screen" }, backdrop, h("div", { class: "det-scrim-left" }), h("div", { class: "det-scrim-bottom" }),
    status.el, view, headerLogo(), notice);
  const focus = new Focus(el, (f) => onFocus(f));
  const handlers = new Map<HTMLElement, () => void>();
  let scrollY = 0;

  function setBackdrop(): void {
    const src = artUrl(item.backdrop ?? item.poster, 1280, 720);
    if (!src || src === shownBackdrop) return;
    shownBackdrop = src;
    const img = new Image();
    img.onload = () => {
      if (!alive) return;
      const layer = h("div", { class: "det-bd" });
      layer.style.backgroundImage = `url("${src}")`;
      clear(backdrop);
      backdrop.appendChild(layer);
      void layer.offsetWidth;
      layer.classList.add("in");
    };
    img.src = src;
  }

  function scrollTo(y: number): void {
    scrollY = y;
    page.classList.toggle("scrolled", y > 0);
    view.classList.toggle("scrolled", y > 0);
  }

  function onFocus(f: HTMLElement): void {
    if (armed && f.getAttribute("data-role") !== "cancel") disarm();
    if (BROWSER_BUILD && isMobile()) return;
    let top = f.offsetTop;
    for (let p = f.offsetParent as HTMLElement | null; p && p !== page; p = p.offsetParent as HTMLElement | null) top += p.offsetTop;
    const row = f.getAttribute("data-row");
    let y = scrollY;
    if (hdr.pills.has(f) || row === "actions") y = 0;
    else if (top + f.offsetHeight - y > stageH() - 48) y = top + f.offsetHeight - stageH() + 48;
    if (y !== scrollY) { scrollTo(y); page.style.transform = `translate3d(0, ${-y}px, 0)`; }
    const track = f.parentElement;
    if (track && track.classList.contains("det-track")) {
      const x = Number(track.getAttribute("data-x") || 0), room = stageW() - EDGE * 2;
      const nx = f.offsetLeft + f.offsetWidth - x > room ? f.offsetLeft + f.offsetWidth - room : f.offsetLeft < x ? f.offsetLeft : x;
      if (nx !== x) { track.setAttribute("data-x", String(nx)); track.style.transform = `translate3d(${-nx}px, 0, 0)`; }
    }
  }

  /** ● Requested  Waiting for the server's admin to approve it. (and the 4K one, if it has its own) */
  function states(t: RequestTitle): HTMLElement {
    const box = h("div", { class: "req-states" });
    ([["", t.state], ["4K: ", t.state4k]] as Array<[string, RequestState]>).forEach(([label, s]) => {
      const text = stateLabel(s);
      if (text) box.appendChild(h("div", { class: "req-state" }, h("i", { class: `req-dot ${stateTone(s)}` }), h("b", { text: label + text }), h("span", { text: explain(s) ?? "" })));
    });
    if (!box.childNodes.length) box.appendChild(h("div", { class: "req-state none", text: NOT_IN_YOUR_LIBRARY }));
    return box;
  }

  function button(label: string, role: string, run: () => void): HTMLElement {
    const b = h("div", { class: "lumen-btn", "data-row": "actions", "data-role": role, role: "button" }, h("span", { text: label }));
    handlers.set(b, run);
    return b;
  }

  /** The one request the user may take back here; with several, "My requests" is the place. */
  function mineToCancel(): number | null {
    const c = hub.connection;
    const own = c && title ? title.requests.filter((r) => cancellable(r, c.user)) : [];
    return own.length === 1 ? own[0].id : null;
  }

  function disarm(): void {
    if (armed) clearTimeout(armed);
    armed = null;
    const b = column.querySelector('[data-role="cancel"] span');
    if (b) b.textContent = "Cancel request";
  }

  /** [to]: the button to focus (default: the one focused before, else the first). */
  function render(to?: string): void {
    const kept = to ?? (focus.element && column.contains(focus.element) ? focus.element.getAttribute("data-role") : null);
    // (the focus may be in the header: a load that lands leaves it there)
    const elsewhere = !!focus.element && !column.contains(focus.element) && el.contains(focus.element);
    handlers.clear();
    clear(column);
    const c = hub.connection;
    const text = h("div", { class: "det-text" });
    text.appendChild(titleBlock(item, [item]));
    text.appendChild(meta(item, []));
    const ov = (item.overview ?? "").trim();
    if (ov) {
      const o = h("div", { class: "det-overview", text: ov });
      if (BROWSER_BUILD && isMobile()) o.addEventListener("click", () => o.classList.toggle("open"));
      text.appendChild(o);
    }
    if (title) text.appendChild(states(title));
    column.appendChild(text);
    const row = h("div", { class: "det-actions" });
    const own = owned, t = title;
    if (own) row.appendChild(button("Open in library", "open", () => app.push(detailsScreen(app, own, cardScale))));
    if (t && c) [false, true].forEach((is4k) => {
      if (offers(t, c, is4k)) row.appendChild(button(requestLabel(t, is4k, busy), is4k ? "request4k" : "request", () => {
        if (busy) return;
        if (t.ref.tv) openSheet(t, is4k); else void act(is4k ? "Requested in 4K. It's in My requests." : "Requested. It's in My requests.", () => hub.request(t, [], is4k));
      }));
    });
    row.appendChild(button("My requests", "mine", () => app.push(requestsScreen(app))));
    const id = mineToCancel();
    if (id !== null) row.appendChild(button("Cancel request", "cancel", () => {
      if (busy) return;
      if (armed) { disarm(); void act("Request cancelled.", () => hub.cancel(id).then(() => true)); return; }
      armed = setTimeout(disarm, ARM_MS);
      const b = column.querySelector('[data-role="cancel"] span');
      if (b) b.textContent = "Press again to cancel";
    }));
    if (error && !t) row.appendChild(button("Try again", "retry", () => { void load(); }));
    column.appendChild(row);
    const hint = !t ? error : c ? requestHint(t, c, quotas) : null;
    if (hint) column.appendChild(h("div", { class: "req-hint", text: hint }));
    if (item.people && item.people.length) column.appendChild(cast(item.people.slice(0, 16)));
    if (elsewhere) return;
    // a button that went away (requested, cancelled) hands the focus to "My requests" — never to
    // "Cancel request": a second press would undo
    const find = (role: string) => column.querySelector(`[data-role="${role}"]`) as HTMLElement | null;
    focus.set((kept ? find(kept) ?? find("mine") : null) ?? (row.firstElementChild as HTMLElement));
  }

  function cast(people: NonNullable<MediaItem["people"]>): HTMLElement {
    const track = h("div", { class: "det-track det-cast-track", "data-x": "0" });
    people.forEach((p, i) => {
      const face = h("div", { class: "face" }, h("span", { text: p.name.charAt(0).toUpperCase() }));
      const src = artUrl(p.photo, 240, 240);
      if (src) { const img = new Image(); img.onload = () => { face.style.backgroundImage = `url("${src}")`; face.classList.add("photo"); }; img.src = src; }
      track.appendChild(h("div", { class: "person", "data-row": "cast", "data-role": `cast${i}` }, face, h("b", { text: p.name }), p.role ? h("small", { text: p.role }) : null));
    });
    return h("div", { class: "det-cast" }, h("div", { class: "det-section", text: "CAST & CREW" }), h("div", { class: "det-track-wrap" }, track));
  }

  /**
   * Which seasons? "All seasons" first, then each with its state; nothing is sent until the button
   * is pressed. A server that only takes whole shows has everything missing ticked.
   */
  function openSheet(t: RequestTitle, is4k: boolean): void {
    const partial = !hub.connection || hub.connection.info.partialRequests;
    const can = openSeasons(t, is4k).map((s) => s.number);
    let picked = partial ? [] as number[] : can.slice();
    let chosen: number[] | null = null;
    sheet = sideSheet(el, {
      title: is4k ? "Request in 4K" : "Request seasons", width: 760,
      subtitle: `${t.item.title}. ` + (partial ? "The server may start downloading them." : "This server takes everything that's missing at once."),
      onClose: () => {
        sheet = null; toSend = null;
        const back = column.querySelector(`[data-role="${is4k ? "request4k" : "request"}"]`) as HTMLElement | null;
        if (back) focus.set(back);
        const go = chosen;
        if (go) void act(is4k ? "Requested in 4K. It's in My requests." : "Requested. It's in My requests.", () => hub.request(t, go, is4k));
      },
    }, (body, f, close) => {
      const cancel = pillButton("Cancel", "actions");
      const send = pillButton("", "actions", true);
      const list = h("div", { class: "sheet-list req-seasons" });
      const rows = new Map<HTMLElement, number | null>();
      const toggles: Array<[number | null, HTMLElement]> = [];
      const add = (n: number | null, label: string, sub: string | null, state: string | null): HTMLElement => {
        const r = glassRow(label, sub, `s${n === null ? "all" : n}`);
        if (state !== null) { r.classList.add("req-shut"); r.appendChild(h("span", { class: "req-season-state", text: state })); }
        else { const g = h("span", { class: `toggle${partial ? "" : " off"}` }, h("i", {})); r.appendChild(g); toggles.push([n, g]); }
        rows.set(r, n);
        list.appendChild(r);
        return r;
      };
      const first = add(null, "All seasons", can.length === t.seasons.length ? null : "All that aren't there or requested yet", null);
      for (const s of t.seasons) {
        add(s.number, s.name, [s.episodes === 1 ? "1 episode" : `${s.episodes} episodes`, s.year ? String(s.year) : ""].filter(Boolean).join(" · "),
          can.indexOf(s.number) >= 0 ? null : stateLabel(stateOf(s, is4k)) ?? "");
      }
      const paint = () => {
        toggles.forEach(([n, g]) => g.classList.toggle("on", n === null ? can.every((x) => picked.indexOf(x) >= 0) : picked.indexOf(n) >= 0));
        send.textContent = pickLabel(picked, can);
        send.classList.toggle("primary", picked.length > 0);
      };
      paint();
      toSend = () => f.set(send);
      body.append(h("div", { class: "sheet-actions" }, cancel, send), list);
      f.remember("actions", 1);
      f.set(first);
      return {
        onOk(target) {
          if (target === cancel) { close(); return; }
          if (target === send) { if (picked.length && !chosen) { chosen = picked.slice().sort((a, b) => a - b); close(); } return; }
          const n = rows.get(target);
          if (n !== undefined && partial) { picked = pick(picked, can, n); paint(); }
        },
      };
    });
  }

  function say(text: string): void {
    notice.textContent = text;
    notice.classList.add("on");
    if (noticeTimer) clearTimeout(noticeTimer);
    noticeTimer = setTimeout(() => notice.classList.remove("on"), 4500);
  }

  /** One press = one call; then what the server says now, before the buttons work again. */
  async function act(done: string, call: () => Promise<boolean>): Promise<void> {
    if (busy) return;
    busy = true;
    render();
    let text: string | null;
    try { text = (await call()) ? done : null; } catch (e) { text = errorOf(e); }
    try { title = await hub.details(ref); item = title.item; } catch { /* the old state stays */ }
    try { quotas = await hub.quotas(); } catch { /* no line */ }
    busy = false;
    if (!alive) return;
    render();
    if (text) say(text);
  }

  let loads = 0;
  async function load(): Promise<void> {
    const mine = ++loads;
    error = null;
    void hub.quotas().then((q) => { if (alive && mine === loads) { quotas = q; if (title && !busy && !sheet) render(); } }, () => undefined);
    try { title = await hub.details(ref); item = title.item; } catch (e) { error = errorOf(e); }
    if (!alive || mine !== loads) return;
    // first landing: the first button, unless the user already moved
    const f = focus.element;
    const untouched = !f || f.getAttribute("data-role") === "mine" || f.getAttribute("data-role") === "retry";
    if (BROWSER_OR_TEST) routed.tabName = item.title;
    setBackdrop();
    if (!sheet && !busy) render(untouched && !settled ? firstRole() : undefined);
    settled = true;
    if (!title) return;
    const own = await ownedCopy(app, title.item).catch(() => null);
    if (!alive || mine !== loads || !own) return;
    owned = own;
    if (!sheet && !busy) render();
  }
  let settled = false;
  const firstRole = (): string => {
    const c = hub.connection;
    return title && c && offers(title, c, false) ? "request" : title && c && offers(title, c, true) ? "request4k" : "mine";
  };

  // requested / cancelled on "My requests"
  const off = hub.onChange(() => { if (alive && !busy && app.top !== routed) stale = true; });
  let stale = false;

  const routed: Screen = {
    el,
    pageKeys: [opened.key],
    enter() {
      if (stale) { stale = false; void load(); }
      if (!focus.element) render();
    },
    action(a: Action, repeat: boolean) {
      if (sheet) {
        // Right from a season = the Request button (Android's list exit)
        if (a === "right" && toSend && el.querySelector(".req-seasons .focused")) { toSend(); return true; }
        return repeat && a === "ok" ? true : sheet.action(a);
      }
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok") {
        const f = focus.element;
        if (!f || repeat) return true;
        const tab = hdr.pills.get(f);
        if (tab) { openTab(app, tab); return true; }
        const run = handlers.get(f);
        if (run) run();
        return true;
      }
      return a === "play" || a === "playpause";
    },
    wheel(dx: number, dy: number, target: Element | null) {
      if (sheet || (BROWSER_BUILD && isMobile())) return false;
      if (horizontal(dx, dy)) {
        const wrap = target ? target.closest(".det-track-wrap") : null;
        const track = wrap ? wrap.firstElementChild as HTMLElement : null;
        const last = track ? track.lastElementChild as HTMLElement | null : null;
        if (!track || !last) return true;
        const x = Number(track.getAttribute("data-x") || 0);
        const nx = scrolledBy(x, dx, last.offsetLeft + last.offsetWidth - (stageW() - EDGE * 2));
        if (nx !== x) { track.setAttribute("data-x", String(nx)); wheelMove(track, `translate3d(${-nx}px, 0, 0)`); }
        return true;
      }
      const y = scrolledBy(scrollY, dy, column.offsetHeight - stageH());
      if (y !== scrollY) { scrollTo(y); wheelMove(page, `translate3d(0, ${-y}px, 0)`); }
      return true;
    },
    destroy() {
      alive = false;
      off();
      status.destroy();
      if (armed) clearTimeout(armed);
      if (noticeTimer) clearTimeout(noticeTimer);
    },
  };
  if (BROWSER_OR_TEST) { routed.route = `request/${ref.tv ? "tv" : "movie"}/${ref.tmdbId}`; routed.tabName = opened.title; }
  setBackdrop();
  render();
  void load();
  return routed;
}
