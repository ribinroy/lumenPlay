/**
 * Home (as on Android): a details hero that follows the focused card, then the merged rails —
 * Continue Watching, Up Next, Recently Added, Movies. OK plays (resuming); a show plays its
 * first unwatched episode. Up from the first rail reaches Settings.
 */
import type { App, Screen } from "../app";
import { demoRows } from "../demo";
import { homeRows, type Row } from "../library";
import { KIND_LABEL, progress, subtitleOf, formatDuration, type MediaItem } from "../model";
import type { Action } from "../platform";
import { clear, h, icon, logoMark, serverMark } from "../ui/dom";
import { Focus } from "../ui/focus";
import { playerScreen } from "./player";
import { settingsScreen } from "./settings";

const LANDSCAPE = new Set(["continue", "upnext"]);
const ROW_TOP = 560; // the focused rail's title sits here (px on the 1920×1080 stage)

export function homeScreen(app: App): Screen {
  const backdropA = h("div", { class: "backdrop" });
  const backdropB = h("div", { class: "backdrop" });
  const heroTitle = h("div", { class: "hero-title" });
  const heroMeta = h("div", { class: "hero-meta" });
  const heroText = h("div", { class: "hero-text" });
  const heroSource = h("div", { class: "hero-source" });
  const rails = h("div", { class: "rails" });
  const clock = h("div", { class: "clock" });
  const settingsBtn = h("div", { class: "chip", "data-row": "top" }, icon('<path d="M12 8.6a3.4 3.4 0 1 0 0 6.8 3.4 3.4 0 0 0 0-6.8zm8.3 4.6-1.6-.9.1-.9-.1-.9 1.6-.9a.6.6 0 0 0 .2-.8l-1.6-2.8a.6.6 0 0 0-.8-.2l-1.6.9a7 7 0 0 0-1.5-.9V3.8a.6.6 0 0 0-.6-.6h-3.2a.6.6 0 0 0-.6.6v1.9a7 7 0 0 0-1.5.9l-1.6-.9a.6.6 0 0 0-.8.2L3.5 8.7a.6.6 0 0 0 .2.8l1.6.9-.1.9.1.9-1.6.9a.6.6 0 0 0-.2.8l1.6 2.8c.2.3.5.4.8.2l1.6-.9c.5.4 1 .7 1.5.9v1.9c0 .3.3.6.6.6h3.2c.3 0 .6-.3.6-.6v-1.9c.5-.2 1-.5 1.5-.9l1.6.9c.3.2.6.1.8-.2l1.6-2.8a.6.6 0 0 0-.2-.8z" fill="currentColor"/>'), h("span", { text: "Settings" }));
  const status = h("div", { class: "home-status" });
  const el = h("div", { class: "screen home" },
    backdropA, backdropB, h("div", { class: "scrim-left" }), h("div", { class: "scrim-bottom" }),
    h("div", { class: "topbar" }, logoMark("logo"), h("div", { class: "spacer" }), settingsBtn, clock),
    h("div", { class: "hero" }, heroSource, heroTitle, heroMeta, heroText),
    rails, status,
  );

  let rows: Row[] = [];
  const items = new Map<HTMLElement, MediaItem>();
  let showingA = true;
  let shownBackdrop = "";
  let heroTimer: ReturnType<typeof setTimeout> | undefined;
  let loading = false;

  const focus = new Focus(el, (f, fromPointer) => onFocus(f, fromPointer));

  function onFocus(f: HTMLElement, fromPointer = false): void {
    const item = items.get(f);
    const rowEl = f.closest(".rail") as HTMLElement | null;
    if (rowEl && fromPointer) pointerScroll(f, rowEl);
    else if (rowEl) {
      // vertical: the focused rail's title sits at ROW_TOP; horizontal: the focused card stays left
      rails.style.transform = `translate3d(0, ${ROW_TOP - rowEl.offsetTop}px, 0)`;
      const track = rowEl.querySelector(".track") as HTMLElement;
      const x = Math.max(0, f.offsetLeft - 96);
      track.style.transform = `translate3d(${-x}px, 0, 0)`;
      el.classList.add("in-rails");
      // rails above the focused one fade out (the hero owns the top of the screen)
      let above = true;
      for (let r = rails.firstElementChild; r; r = r.nextElementSibling) {
        if (r === rowEl) above = false;
        r.classList.toggle("above", above);
      }
    } else if (!fromPointer) {
      const firstRail = rails.firstElementChild as HTMLElement | null;
      rails.style.transform = `translate3d(0, ${ROW_TOP - (firstRail ? firstRail.offsetTop : 0)}px, 0)`;
      el.classList.remove("in-rails");
      for (let r = rails.firstElementChild; r; r = r.nextElementSibling) r.classList.remove("above");
    }
    if (item) {
      // the hero waits a beat so a fast scroll doesn't flash every title
      if (heroTimer) clearTimeout(heroTimer);
      heroTimer = setTimeout(() => hero(item), 120);
    }
  }

  /**
   * Pointer hover: the card stays under the pointer — a rail / row slides only to bring a card
   * that is partly off screen into view (then as the remote would, per axis).
   */
  function pointerScroll(f: HTMLElement, rowEl: HTMLElement): void {
    const box = el.getBoundingClientRect();
    const r = f.getBoundingClientRect();
    if (r.top < box.top || r.bottom > box.bottom) {
      rails.style.transform = `translate3d(0, ${ROW_TOP - rowEl.offsetTop}px, 0)`;
      for (let n = rails.firstElementChild, above = true; n; n = n.nextElementSibling) {
        if (n === rowEl) above = false;
        n.classList.toggle("above", above);
      }
    }
    if (r.left < box.left || r.right > box.right) {
      const track = rowEl.querySelector(".track") as HTMLElement;
      const x = r.left < box.left ? f.offsetLeft - 96 : f.offsetLeft + f.offsetWidth - (1920 - 96);
      track.style.transform = `translate3d(${-Math.max(0, x)}px, 0, 0)`;
    }
    el.classList.add("in-rails");
  }

  function hero(item: MediaItem): void {
    heroTitle.textContent = item.type === "episode" ? item.seriesTitle ?? item.title : item.title;
    const meta = item.type === "episode"
      ? [subtitleOf(item), item.durationMs ? formatDuration(item.durationMs) : null]
      : [item.year, item.durationMs ? formatDuration(item.durationMs) : null, item.rating, item.genres?.slice(0, 2).join(", ")];
    heroMeta.textContent = meta.filter(Boolean).join("  ·  ");
    heroText.textContent = item.overview ?? "";
    clear(heroSource);
    heroSource.appendChild(serverMark(item.kind, "mark small"));
    heroSource.appendChild(h("span", { text: `${KIND_LABEL[item.kind]} · ${item.serverName}` }));
    const bd = item.backdrop ?? item.thumb ?? "";
    if (bd !== shownBackdrop) {
      shownBackdrop = bd;
      const next = showingA ? backdropB : backdropA;
      const prev = showingA ? backdropA : backdropB;
      next.style.backgroundImage = bd ? `url("${bd}")` : "none";
      next.classList.add("shown");
      prev.classList.remove("shown");
      showingA = !showingA;
    }
  }

  function card(item: MediaItem, row: Row): HTMLElement {
    const land = LANDSCAPE.has(row.id);
    const img = land ? item.thumb ?? item.backdrop ?? item.poster : item.poster ?? item.thumb;
    const p = progress(item);
    const c = h("div", { class: `card ${land ? "land" : "port"}`, "data-row": row.id },
      h("div", { class: "art", style: img ? `background-image:url("${img}")` : undefined }),
      h("div", { class: "badge" }, serverMark(item.kind, "mark tiny")),
      p > 0 ? h("div", { class: "bar" }, h("i", { style: `width:${(p * 100).toFixed(1)}%` })) : null,
      land ? h("div", { class: "cap" }, h("b", { text: item.type === "episode" ? item.seriesTitle ?? item.title : item.title }), h("span", { text: subtitleOf(item) })) : null,
    );
    items.set(c, item);
    return c;
  }

  function render(): void {
    items.clear();
    clear(rails);
    for (const row of rows) {
      const track = h("div", { class: "track" });
      for (const it of row.items) track.appendChild(card(it, row));
      rails.appendChild(h("div", { class: LANDSCAPE.has(row.id) ? "rail rail-land" : "rail" }, h("div", { class: "rail-head" }, h("b", { text: row.title }), row.subtitle ? h("span", { text: row.subtitle }) : null), track));
    }
  }

  async function load(keepFocus: boolean): Promise<void> {
    if (loading) return;
    loading = true;
    const before = focus.element ? items.get(focus.element)?.key : undefined;
    if (!rows.length) status.textContent = "Loading your libraries…";
    try {
      rows = app.demo ? demoRows() : await homeRows(app.apis());
    } catch {
      rows = [];
    }
    loading = false;
    status.textContent = rows.length ? "" : "Nothing here yet — your servers didn't answer, or their libraries are empty.";
    render();
    let target: HTMLElement | null = null;
    if (keepFocus && before) items.forEach((it, c) => { if (!target && it.key === before) target = c; });
    if (target) focus.set(target);
    else if (rows.length) focus.first(rows[0].id);
    else focus.first("top");
  }

  async function play(item: MediaItem): Promise<void> {
    let target: MediaItem | null = item;
    if (item.type === "show" && !app.demo) {
      const api = app.apis().find((a) => a.kind === item.kind);
      target = api ? await api.firstEpisode(item).catch(() => null) : null;
    }
    if (target) app.push(playerScreen(app, target));
  }

  const tick = () => { clock.textContent = new Date().toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }); };
  tick();
  const clockTimer = setInterval(tick, 15_000);
  let first = true;

  return {
    el,
    enter() {
      // first show: load; back from the player / settings: refresh resume points, keep focus
      void load(!first);
      first = false;
    },
    action(a: Action) {
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok") {
        const f = focus.element;
        if (f === settingsBtn) { app.push(settingsScreen(app)); return true; }
        const it = f ? items.get(f) : undefined;
        if (it) void play(it);
        return true;
      }
      if (a === "play" || a === "playpause") {
        const it = focus.element ? items.get(focus.element) : undefined;
        if (it) void play(it);
        return true;
      }
      return false;
    },
    destroy() { clearInterval(clockTimer); if (heroTimer) clearTimeout(heroTimer); },
  };
}
