/** Now playing: the cover, the song, the controls, and the queue beside it (phones: a sheet over it). */
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { isMobile } from "../mobile/kit";
import { kidsBlockedScreen } from "../screens/kids";
import { h } from "../ui/dom";
import { controls, seekLine, volumeLine } from "./bar";
import type { MenuRow } from "./acts";
import { heart } from "./hearts";
import { clock, type MusicRef } from "./model";
import { albumPage, artistPage } from "./open";
import { cover, equaliser, glyph, setCover } from "./parts";
import { afterCurrent, type QueueEntry } from "./queue";
import { reorder } from "./reorder";
import { makeShell, Windowed } from "./shell";
import { music, musicBlocked } from "./store";

export function nowPlayingScreen(app: App, queueFirst = false): Screen {
  if (musicBlocked()) return kidsBlockedScreen(app);
  const p = music(app).player;
  const mobile = (): boolean => BROWSER_BUILD && isMobile();
  const art = cover("np-art", p.track ? p.track.art : undefined, 960);
  const title = h("div", { class: "np-title", "data-row": "np-t" }), artist = h("div", { class: "np-artist", "data-row": "np-a" });
  const c = controls(app, "np-c"), seek = seekLine(app, "np-s"), vol = volumeLine(app, "np-v");
  const love = heart(app, h("div", { class: "mu-btn small np-love", "data-row": "np-v", role: "button" }), () => p.track);
  const openQueue = h("div", { class: "mu-btn small np-q", "data-row": "np-v", role: "button", "aria-label": "Queue" }, glyph("queue"));
  const count = h("span", { class: "np-count" });
  const clearAll = h("div", { class: "np-clear", "data-row": "np-clear", role: "button", text: "Clear" });
  const shut = h("div", { class: "mu-btn small np-shut", "data-row": "np-clear", role: "button", "aria-label": "Close" }, glyph("down"));
  const empty = h("div", { class: "mu-empty", text: "Nothing is playing. Pick an album to start." });
  const panel = h("div", { class: "np-queue" }, h("div", { class: "np-queue-head" }, h("b", { text: "Queue" }), count, clearAll, shut));
  const scrim = h("div", { class: "np-scrim" });
  const left = h("div", { class: "np-left" }, art, h("div", { class: "np-under" }, h("div", { class: "np-names" }, title, artist), seek.el, c.el, h("div", { class: "np-foot" }, love, vol.el, openQueue)));

  const s = makeShell(app, "np", false, {
    enter(first) {
      if (first) {
        sync(); rows();
        const at = queueFirst ? list.at(p.queue.at) : null;
        s.focus.set(at || c.play);
        if (queueFirst && mobile()) sheet(true);
      } else { seek.sync(); rows(); }
      toCurrent();
    },
    destroy: () => unlisten(),
    start: () => c.play,
  });
  // the queue is the one thing that scrolls
  panel.appendChild(s.scroller);
  s.el.appendChild(h("div", { class: "np-body" }, left, scrim, panel));
  s.el.appendChild(empty);

  const entryRow = (n: number, row: string): HTMLElement => {
    // the entry, not its place: that changes while the row stays
    const e = p.queue.entries[n], t = e.track;
    const at = (): number => p.queue.entries.indexOf(e);
    const el = h("div", { class: "mu-song art np-row", "data-row": row, "aria-label": `${t.title}, ${t.artist}` },
      h("div", { class: "np-grip", "data-grip": "", "aria-label": "Move" }, glyph("grip")),
      cover("mu-song-art", t.art, 120), equaliser(), h("div", { class: "mu-song-names" }, h("b", { text: t.title }), h("span", { text: t.artist })),
      heart(app, h("div", { class: "mu-heart", role: "button" }), () => t),
      h("div", { class: "mu-more", "data-more": "", role: "button", "aria-label": "More" }, glyph("more")), h("div", { class: "mu-len", text: clock(t.durationMs) }));
    s.act(el, {
      title: t.title, ok: () => (at() === p.queue.at ? p.toggle() : p.jump(at())), heart: () => s.heart(t),
      menu: () => {
        const i = at(), now = i === p.queue.at;
        const rows: MenuRow[] = [[now && p.on ? "Pause" : "Play", () => (at() === p.queue.at ? p.toggle() : p.jump(at()))]];
        if (p.queue.entries.length > 1) rows.push(["Move", () => { s.focus.set(el); sort.carry(el); }]);
        if (!now && i !== p.queue.at + 1) rows.push(["Play next", () => p.move(at(), afterCurrent(p.queue, at()))]);
        if (!now) rows.push(["Remove from queue", () => p.remove(at())]);
        return rows.concat(s.menuFor(t).slice(2));
      },
    });
    stand(el, e);
    return el;
  };
  /** Played, playing or to come. */
  const stand = (el: HTMLElement, e: QueueEntry): void => {
    const i = p.queue.entries.indexOf(e);
    el.classList.toggle("now", i === p.queue.at);
    el.classList.toggle("past", i < p.queue.at);
  };
  const list = new Windowed(s, "mu-songs", (w) => ({ cols: 1, w, h: mobile() ? 56 : 76, gapX: 0, gapY: mobile() ? 2 : 4 }), entryRow, "queue");
  list.key = (i) => p.queue.entries[i].id;
  const sort = reorder({
    list, scroller: s.scroller, grip: "[data-grip]", moved: (from, to) => p.move(from, to),
    held: (el) => { if (el) s.focus.set(el, true); counted(); },
    show: (i) => { const y = i * list.pitch, v = s.scroller.clientHeight; if (y < s.scroller.scrollTop + list.pitch) s.scroller.scrollTop = y - list.pitch; else if (y + list.pitch * 2 > s.scroller.scrollTop + v) s.scroller.scrollTop = y + list.pitch * 2 - v; },
  });
  s.scroller.appendChild(list.el);

  let drawn: QueueEntry[] | null = null;
  function counted(): void {
    const q = p.queue;
    count.textContent = sort.carrying ? "▲ ▼ move · OK drop · Back cancel" : q.entries.length ? `${q.at + 1} of ${q.entries.length}` : "";
  }
  function rows(): void {
    const q = p.queue;
    if (drawn !== q.entries) {
      if (sort.busy) sort.cancel(); // the queue changed under it
      const was = drawn || [];
      drawn = q.entries;
      list.setCount(q.entries.length);
      list.reset(q.entries.some((e) => was.indexOf(e) >= 0));
    }
    list.each((i, el) => { if (q.entries[i]) stand(el, q.entries[i]); });
    counted();
  }
  function toCurrent(): void {
    if (sort.busy) return;
    const el = p.queue.at >= 0 ? list.at(p.queue.at) : null;
    if (el && s.scroller.clientHeight) s.scroller.scrollTop = Math.max(0, el.offsetTop - s.scroller.clientHeight * 0.15);
  }
  function sync(): void {
    const t = p.track;
    s.el.classList.toggle("none", !t);
    if (t) {
      setCover(art, t.art, 960);
      if (title.textContent !== t.title) title.textContent = t.title;
      artist.textContent = p.state === "failed" ? "This song can't be played" : t.artist;
      s.glow(t.art);
    }
    c.sync(); seek.sync(); vol.sync();
  }
  /** Phones: the queue slides over the page. */
  function sheet(open: boolean): void {
    if (s.el.classList.contains("q-open") === open) return;
    s.el.classList.toggle("q-open", open);
    if (!open) { sort.cancel(); s.focus.set(openQueue, true); return; }
    list.layout();
    toCurrent();
    const now = list.at(p.queue.at);
    if (now) s.focus.set(now, true);
  }

  const unlisten = p.listen((e) => {
    if (!s.el.isConnected) return;
    if (e === "time") { seek.sync(); return; }
    if (e === "queue") {
      const f = s.focus.element, was = f ? list.indexOf(f) : -1;
      rows();
      // the focus stays on its song, wherever that went; a removed one hands it to the next
      if (was >= 0 && f) s.focus.set(list.indexOf(f) >= 0 ? f : list.at(Math.min(was, list.size - 1)) || c.play, true);
    }
    if (e === "track") toCurrent();
    sync();
  });
  s.act(openQueue, { ok: () => sheet(true) });
  s.act(shut, { ok: () => sheet(false) });
  scrim.addEventListener("click", (e) => { e.stopPropagation(); sheet(false); });
  s.act(love, { ok: () => { if (p.track) s.heart(p.track); }, heart: () => { if (p.track) s.heart(p.track); } });
  s.act(clearAll, { ok: () => { p.stop(); app.pop(); } });
  const go = (open: (a: App, r: MusicRef) => void, which: "albumRef" | "artistRef") => (): void => { const r = p.track && p.track[which]; if (r) open(app, r); };
  s.act(title, { ok: go(albumPage, "albumRef") });
  s.act(artist, { ok: go(artistPage, "artistRef") });

  const base = s.screen.action, click = s.screen.pointerClick as (t: Element) => boolean, hold = s.screen.longPress as (f: HTMLElement) => boolean;
  s.screen.pointerClick = (t) => {
    if (sort.carrying) { sort.drop(); return true; }
    return !!t.closest("[data-grip]") || click(t); // the end of a drag is no click
  };
  s.screen.longPress = (f) => sort.busy || hold(f);
  const inList = (): boolean => s.scroller.contains(s.focus.element);
  s.screen.action = (a, repeat) => {
    if (sort.carrying) {
      if (a === "up" || a === "down") sort.step(a === "up" ? -1 : 1);
      else if (a === "ok") { if (!repeat) sort.drop(); } else if (a === "back") sort.cancel();
      return true;
    }
    if (sort.busy) { if (a === "back") sort.cancel(); return true; }
    if (a === "back" && !s.screen.el.querySelector(".osheet-layer.in") && s.el.classList.contains("q-open")) { sheet(false); return true; }
    const f = s.focus.element;
    if (f && !s.el.querySelector(".osheet-layer.in")) {
      if (a === "left" || a === "right") {
        const d = a === "left" ? -1 : 1;
        if (f === seek.slide) { seek.step(d); return true; }
        if (f === vol.slide && !(d < 0 && p.volume === 0)) { vol.step(d); return true; }
        // the queue is beside the controls: across, not below
        if (d < 0 && inList()) { s.focus.set(c.play); return true; }
        if (d > 0 && !inList() && left.contains(f) && !mobile()) { if (!s.focus.move("right")) { const q = list.at(p.queue.at); if (q) s.focus.set(q); } return true; }
      }
      if (a === "down" && left.contains(f) && f.getAttribute("data-row") === "np-v") return true;
      if (a === "up" && inList() && f === list.at(0)) { s.focus.set(clearAll); return true; }
      if (a === "ok" && f === vol.mute) { p.setVolume(p.volume || 0.5, !p.muted && p.volume > 0); return true; }
      if (a === "ok" && c.ok(f)) return true;
    }
    return base(a, repeat);
  };
  s.screen.ownsMusic = true;
  if (BROWSER_OR_TEST) s.screen.route = "music/playing";
  return s.screen;
}
