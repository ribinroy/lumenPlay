/** Now playing: the cover, the song, the controls, and what follows beside it (phones: on a sheet). */
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { isMobile } from "../mobile/kit";
import { kidsBlockedScreen } from "../screens/kids";
import { h } from "../ui/dom";
import { sideSheet, type Sheet } from "../ui/sheet";
import { controls, seekLine, volumeLine } from "./bar";
import { clock, type MusicRef } from "./model";
import { albumPage, artistPage } from "./open";
import { cover, equaliser, glyph, setCover } from "./parts";
import { makeShell, Windowed } from "./shell";
import { music, musicBlocked } from "./store";

export function nowPlayingScreen(app: App, queueFirst = false): Screen {
  if (musicBlocked()) return kidsBlockedScreen(app);
  const p = music(app).player;
  const mobile = (): boolean => BROWSER_BUILD && isMobile();
  const art = cover("np-art", p.track ? p.track.art : undefined, 960);
  const title = h("div", { class: "np-title", "data-row": "np-t" }), artist = h("div", { class: "np-artist", "data-row": "np-a" });
  const c = controls(app, "np-c"), seek = seekLine(app, "np-s"), vol = volumeLine(app, "np-v");
  const openQueue = h("div", { class: "mu-btn small np-q", "data-row": "np-v", role: "button", "aria-label": "Queue" }, glyph("queue"));
  const count = h("span", { class: "np-count" });
  const clearAll = h("div", { class: "np-clear", "data-row": "np-clear", role: "button", text: "Clear" });
  const empty = h("div", { class: "mu-empty", text: "Nothing is playing. Pick an album to start." });
  const panel = h("div", { class: "np-queue" }, h("div", { class: "np-queue-head" }, h("b", { text: "Queue" }), count, clearAll));
  const left = h("div", { class: "np-left" }, art, h("div", { class: "np-under" }, h("div", { class: "np-names" }, title, artist), seek.el, c.el, h("div", { class: "np-foot" }, vol.el, openQueue)));

  let sheet: Sheet | null = null;
  const s = makeShell(app, "np", false, {
    enter(first) {
      if (first) {
        sync(); rows();
        const at = queueFirst ? list.at(p.queue.at) : null;
        s.focus.set(at || c.play);
        if (queueFirst && mobile()) queueSheet();
      } else { seek.sync(); rows(); }
      toCurrent();
    },
    destroy: () => unlisten(),
    start: () => c.play,
  });
  // the queue is the one thing that scrolls
  panel.appendChild(s.scroller);
  s.el.appendChild(h("div", { class: "np-body" }, left, panel));
  s.el.appendChild(empty);

  const entryRow = (i: number, row: string): HTMLElement => {
    const t = p.queue.entries[i].track;
    const el = h("div", { class: "mu-song art np-row", "data-row": row, "aria-label": `${t.title}, ${t.artist}` },
      cover("mu-song-art", t.art, 120), equaliser(), h("div", { class: "mu-song-names" }, h("b", { text: t.title }), h("span", { text: t.artist })),
      h("div", { class: "mu-more np-x", "data-play": "", role: "button", "aria-label": "Remove from queue" }, glyph("close")), h("div", { class: "mu-len", text: clock(t.durationMs) }));
    if (i === p.queue.at) el.classList.add("now");
    if (i < p.queue.at) el.classList.add("past");
    const remove = (): void => p.remove(i);
    s.act(el, {
      title: t.title, ok: () => (i === p.queue.at ? p.toggle() : p.jump(i)), play: remove,
      menu: () => [["Play", () => p.jump(i)] as [string, () => void]].concat(i === p.queue.at ? [] : [["Remove from queue", remove]], s.menuFor(t).slice(2)),
    });
    return el;
  };
  const list = new Windowed(s, "mu-songs", (w) => ({ cols: 1, w, h: mobile() ? 56 : 76, gapX: 0, gapY: mobile() ? 2 : 4 }), entryRow, "queue");
  s.scroller.appendChild(list.el);

  let drawn: unknown = null;
  function rows(): void {
    const q = p.queue;
    if (drawn !== q) { drawn = q; list.setCount(q.entries.length); list.reset(); }
    count.textContent = q.entries.length ? `${q.at + 1} of ${q.entries.length}` : "";
  }
  function toCurrent(): void {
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
  function queueSheet(): void {
    sheet = sideSheet(s.el, { title: "Queue", subtitle: count.textContent, onClose: () => { sheet = null; s.focus.set(openQueue); } }, (b, fo, close) => {
      const box = h("div", { class: "sheet-list mu-songs" });
      const from = Math.max(0, p.queue.at - 2);
      // what follows is what matters: the next hundred
      p.queue.entries.slice(from, from + 100).forEach((e, k) => {
        const i = from + k;
        box.appendChild(h("div", { class: `mu-song art np-row${i === p.queue.at ? " now" : ""}${i < p.queue.at ? " past" : ""}`, "data-row": `q${i}`, "data-i": i },
          cover("mu-song-art", e.track.art, 120), equaliser(), h("div", { class: "mu-song-names" }, h("b", { text: e.track.title }), h("span", { text: e.track.artist })), h("div", { class: "mu-len", text: clock(e.track.durationMs) })));
      });
      b.appendChild(box);
      const now = box.querySelector(".now") as HTMLElement | null;
      if (now) fo.set(now);
      return { onOk: (f) => { const i = Number(f.getAttribute("data-i")); close(); if (i === p.queue.at) p.toggle(); else p.jump(i); } };
    });
  }

  const unlisten = p.listen((e) => {
    if (!s.el.isConnected) return;
    if (e === "time") { seek.sync(); return; }
    if (e === "queue") {
      const on = s.scroller.contains(s.focus.element);
      rows();
      if (on) { const f = list.at(Math.max(0, p.queue.at)) || c.play; s.focus.set(f, true); }
    }
    if (e === "track") toCurrent();
    sync();
  });
  s.act(openQueue, { ok: queueSheet });
  s.act(clearAll, { ok: () => { p.stop(); app.pop(); } });
  const go = (open: (a: App, r: MusicRef) => void, which: "albumRef" | "artistRef") => (): void => { const r = p.track && p.track[which]; if (r) open(app, r); };
  s.act(title, { ok: go(albumPage, "albumRef") });
  s.act(artist, { ok: go(artistPage, "artistRef") });

  const base = s.screen.action;
  const inList = (): boolean => s.scroller.contains(s.focus.element);
  s.screen.action = (a, repeat) => {
    if (sheet) return sheet.action(a);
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
