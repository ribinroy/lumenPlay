/**
 * "My requests" (Android ui/requests/RequestsScreen.kt): the signed-in user's own requests, newest
 * first, each with its state. OK opens the title, or offers to cancel where the server lets them.
 * Opened from Settings → Servers → Requests and from a request title's page.
 */
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { artUrl } from "../artUrl";
import { isMobile } from "../mobile/kit";
import type { Action } from "../platform";
import { errorOf } from "../requests/client";
import { requestsHub } from "../requests/hub";
import { quotaLine, requestSub, stateLabel, type MyRequest } from "../requests/rules";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, headerTabs } from "../ui/chrome";
import { clear, h } from "../ui/dom";
import { Focus } from "../ui/focus";
import { scrolledBy } from "../ui/pointer";
import { optionSheet, type Sheet } from "../ui/sheet";
import { barRoom, stageH } from "../ui/stage";
import { wheelMove } from "../ui/wheel";
import { cardScale } from "./cards";
import { demoUsers } from "../demoHome";
import { detailsScreen } from "./details";
import { kidsActive } from "../kidsState";
import { kidsBlockedScreen } from "./kids";
import { stateTone } from "./requestTitle";
import { openTab } from "./tabs";

const LIST_TOP = 268;

export function requestsScreen(app: App): Screen {
  if (kidsActive()) return kidsBlockedScreen(app);
  const hub = requestsHub(app);
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const sub = h("div", { class: "req-sub", text: hub.name ? `On ${hub.name}` : "" });
  const empty = h("div", { class: "req-empty" });
  const list = h("div", { class: "req-list" });
  const notice = h("div", { class: "home-notice req-notice" });
  const hdr = headerTabs();
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers(), hdr);
  const el = h("div", { class: "screen requests-screen" }, ambient.el, headerLogo(), status.el,
    h("div", { class: "req-head" }, h("h1", { class: "req-title", text: "My requests" }), sub), empty, h("div", { class: "req-area" }, list), notice);
  const focus = new Focus(el, (f, fromPointer) => { if (rows.has(f)) { focusedId = (rows.get(f) as MyRequest).id; if (!fromPointer) reveal(f); } });
  const rows = new Map<HTMLElement, MyRequest>();
  let focusedId: number | null = null;
  let sheet: Sheet | null = null;
  let alive = true;
  let y = 0;
  let quotas = "";
  let noticeTimer: ReturnType<typeof setTimeout> | undefined;
  const cancelling: Record<number, true> = {};

  /** The list slides just enough to keep the focused row whole. */
  function reveal(f: HTMLElement): void {
    if (BROWSER_BUILD && isMobile()) return;
    const room = stageH() - LIST_TOP - 60 - barRoom(), top = f.offsetTop, bottom = top + f.offsetHeight;
    const ny = bottom - y > room ? bottom - room : top - 8 < y ? Math.max(0, top - 8) : y;
    if (ny !== y) { y = ny; list.style.transform = `translate3d(0, ${-y}px, 0)`; }
  }

  function message(title: string, text: string | null): void {
    clear(empty);
    empty.appendChild(h("b", { text: title }));
    if (text) empty.appendChild(h("span", { text }));
  }

  function show(items: MyRequest[]): void {
    const onHeader = !!focus.element && hdr.pills.has(focus.element);
    rows.clear();
    clear(list);
    clear(empty);
    if (!items.length) message("No requests yet", "Search for a title you don't have and choose Request.");
    let target: HTMLElement | null = null;
    items.forEach((r, i) => {
      const poster = h("div", { class: "req-poster" });
      const src = artUrl(r.item.poster, 68, 102);
      if (src) poster.style.backgroundImage = `url("${src}")`;
      const row = h("div", { class: "glass-row req-row", "data-row": `rq${i}` }, poster,
        h("div", { class: "row-text" }, h("b", { text: r.item.title }), h("span", { text: requestSub(r) })),
        h("div", { class: "req-pill" }, h("i", { class: `req-dot ${stateTone(r.state)}` }), h("span", { text: stateLabel(r.state) ?? "Removed" })));
      rows.set(row, r);
      list.appendChild(row);
      if (!target || r.id === focusedId) target = row;
    });
    if (sheet || onHeader) return;
    if (target) focus.set(target); else focus.set(hdr.entry());
  }

  async function load(): Promise<void> {
    if (!rows.size) message("Loading your requests…", null);
    try {
      const items = await hub.mine();
      if (alive) show(items);
    } catch (e) {
      if (!alive) return;
      if (!rows.size) { message("Couldn't load your requests", errorOf(e)); if (!focus.element) focus.set(hdr.entry()); }
      else say(errorOf(e));
    }
    const q = await hub.quotas().catch(() => null);
    if (!alive) return;
    if (q) quotas = [quotaLine(q.movies, false), quotaLine(q.series, true)].filter(Boolean).join(" · ");
    sub.textContent = [hub.name ? `On ${hub.name}` : "", quotas].filter(Boolean).join(" · ");
  }

  function say(text: string): void {
    notice.textContent = text;
    notice.classList.add("on");
    if (noticeTimer) clearTimeout(noticeTimer);
    noticeTimer = setTimeout(() => notice.classList.remove("on"), 4500);
  }

  const open = (r: MyRequest): void => app.push(detailsScreen(app, r.item, cardScale(app)));

  function pick(f: HTMLElement): void {
    const r = rows.get(f);
    if (!r) return;
    if (!r.cancellable) { open(r); return; }
    sheet = optionSheet(el, r.item.title, requestSub(r), [{ id: "open", label: "Open" }, { id: "cancel", label: "Cancel request", sub: "The server forgets this request." }], [], (id) => {
      if (id === "open") { open(r); return; }
      if (cancelling[r.id]) return;
      cancelling[r.id] = true;
      void hub.cancel(r.id).then(() => "Request cancelled.", (e) => errorOf(e)).then((text) => { delete cancelling[r.id]; if (alive) say(text); });
    }, () => { sheet = null; if (f.isConnected) focus.set(f); });
  }

  const off = hub.onChange(() => { if (alive) void load(); });
  void load();
  void hub.refresh();

  const routed: Screen = {
    el,
    action(a: Action, repeat: boolean) {
      if (sheet) return repeat && a === "ok" ? true : sheet.action(a);
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok") {
        const f = focus.element;
        if (!f || repeat) return true;
        const tab = hdr.pills.get(f);
        if (tab) openTab(app, tab); else pick(f);
        return true;
      }
      return false;
    },
    wheel(_dx: number, dy: number) {
      if (sheet || (BROWSER_BUILD && isMobile())) return false;
      const ny = scrolledBy(y, dy, list.offsetHeight - (stageH() - LIST_TOP - 60 - barRoom()));
      if (ny !== y) { y = ny; wheelMove(list, `translate3d(0, ${-y}px, 0)`); }
      return true;
    },
    destroy() {
      alive = false;
      off();
      ambient.destroy();
      status.destroy();
      if (noticeTimer) clearTimeout(noticeTimer);
    },
  };
  if (BROWSER_OR_TEST) routed.route = "requests";
  return routed;
}
