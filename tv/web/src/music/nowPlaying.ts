/** Now playing: the cover, the song, the controls, and the queue beside it (phones: a sheet over it). */
import { clipped, rollText } from "./roll";
import { showPlaying } from "../ui/playPause";
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { isMobile } from "../mobile/kit";
import { kidsBlockedScreen } from "../screens/kids";
import { h } from "../ui/dom";
import { controls, musicBar, seekLine, tip } from "./bar";
import { arrival, type Hand } from "./arrive";
import { coverDeck } from "./deck";
import type { MenuRow } from "./acts";
import type { Lyrics } from "./lyrics";
import { heart } from "./hearts";
import { byline, clock, type MusicRef } from "./model";
import { albumPage, artistPage } from "./open";
import { cover, equaliser, glyph, toggleIcon } from "./parts";
import { afterCurrent, type QueueEntry } from "./queue";
import { reorder } from "./reorder";
import { makeShell, Windowed } from "./shell";
import { muteButton, volumeButton } from "./volume";
import { lyricsOf, words } from "./words";
import { music, musicBlocked } from "./store";

type Side = "queue" | "lyrics";
/** What was last chosen to stand beside the cover. */
const SIDE_KEY = "lumenplay.music.side.v1";

/** [hand]: a finger pulls it up from the bar (phones). */
export function nowPlayingScreen(app: App, hand?: Hand): Screen {
  if (musicBlocked()) return kidsBlockedScreen(app);
  const p = music(app).player;
  const bar = musicBar(app);
  const mobile = (): boolean => BROWSER_OR_TEST && isMobile();
  const art = cover("np-art", p.track ? p.track.art : undefined, 960);
  const title = h("div", { class: "np-title", "data-row": "np-t" }), artist = h("div", { class: "np-artist", "data-row": "np-a" });
  const c = controls(app, "np-c"), seek = seekLine(app, "np-s");
  const vol = BROWSER_OR_TEST ? volumeButton(app, "np-c") : null, mute = BROWSER_BUILD ? null : muteButton(app, "np-c");
  const love = heart(app, h("div", { class: "mu-btn small np-love", "data-row": "np-c", role: "button" }), () => p.track);
  const openQueue = h("div", { class: "mu-btn small np-q", "data-row": "np-c", role: "button", "aria-label": "Queue" }, glyph("queue"));
  const end = h("div", { class: "mu-btn small np-stop", "data-row": "np-c", role: "button", "aria-label": "Stop" }, glyph("stop"));
  tip(end);
  const openWords = h("div", { class: "mu-btn small np-w off", "data-row": "np-t", role: "button", "aria-label": "Lyrics" }, glyph("words"));
  const tabs = (["queue", "lyrics"] as Side[]).map((v) => h("div", { class: "np-tab", role: "button", text: v === "queue" ? "Queue" : "Lyrics" }));
  const count = h("span", { class: "np-count" });
  const clearAll = h("div", { class: "np-clear", "data-row": "np-clear", role: "button", text: "Clear" });
  const shut = h("div", { class: "mu-btn small np-shut", "data-row": "np-clear", role: "button", "aria-label": "Close" }, glyph("down"));
  const empty = h("div", { class: "mu-empty", text: "Nothing is playing. Pick an album to start." });
  const panel = h("div", { class: "np-queue" }, h("div", { class: "np-queue-head" }, tabs[0], tabs[1], count, clearAll, shut));
  const scrim = h("div", { class: "np-scrim" });
  const under = h("div", { class: "np-under" }, h("div", { class: "np-names" }, clipped(title), openWords, clipped(artist)), seek.el, c.el);
  const left = h("div", { class: "np-left" }, art, under);
  const deck = coverDeck(p, left, art, mobile);
  // one row, play in its middle: the heart at one end (its place stays when there is none), the volume at the other
  // (on TVs only mute). Stop stands apart, to the right of it.
  c.el.insertBefore(love, c.el.firstChild);
  if (mute) c.el.appendChild(mute.btn);
  if (vol) c.el.appendChild(vol.el);
  c.el.appendChild(end);
  c.el.appendChild(openQueue);
  // phones: two lines. Over the seek line the heart and the queue, shuffle and repeat; under it only previous, play, next
  const above = BROWSER_OR_TEST ? h("div", { class: "np-above" }) : null;
  const shuffle = c.el.querySelector('[data-do="shuffle"]') as HTMLElement, repeat = c.el.querySelector('[data-do="repeat"]') as HTMLElement;
  const lines = (two: boolean): void => {
    if (!above || two === !!above.parentNode) return;
    if (two) { for (const b of [love, openQueue, shuffle, repeat]) above.appendChild(b); under.insertBefore(above, seek.el); } else {
      under.removeChild(above);
      c.el.insertBefore(shuffle, c.el.firstChild);
      c.el.insertBefore(love, shuffle);
      c.el.insertBefore(repeat, c.el.querySelector('[data-do="next"]')!.nextSibling);
      c.el.appendChild(openQueue);
    }
    for (const b of [love, openQueue, shuffle, repeat]) b.setAttribute("data-row", two ? "np-u" : "np-c");
  };
  /** What isn't to be seen here is no stop for the arrows either. */
  const fit = (): void => { const m = mobile(); lines(m); if (mute) mute.btn.toggleAttribute("data-disabled", m); end.toggleAttribute("data-disabled", m); openQueue.toggleAttribute("data-disabled", !m); if (vol) vol.btn.toggleAttribute("data-disabled", m); };

  const s = makeShell(app, "np", false, {
    enter(first) {
      fit();
      if (first) {
        sync(); rows(); look();
        s.focus.set(c.play);
      } else { named = -1; sync(); rows(); look(); }
      toCurrent();
    },
    destroy: () => { unlisten(); deck.destroy(); if (BROWSER_OR_TEST) window.removeEventListener("resize", fit); text.stop(); if (vol) vol.close(); },
    start: () => c.play,
  });
  // the queue or the lyrics, whichever is chosen; the other isn't in the page
  const text = words(app, (el, at) => { s.act(el, { ok: () => { p.seek(at); if (at === 0) text.sync(); } }); });
  panel.appendChild(s.scroller);
  let side: Side = "queue", asked: unknown = null, has = false, waiting = false;
  const wish = (): Side => { try { return window.localStorage.getItem(SIDE_KEY) === "lyrics" ? "lyrics" : "queue"; } catch { return "queue"; } };
  const choose = (v: Side): void => { try { window.localStorage.setItem(SIDE_KEY, v); } catch { /* for now only */ } };
  /** Show what is wished for, as far as the song has it. */
  function place(force?: Side): void {
    const v: Side = (has || waiting) && (force || wish()) === "lyrics" ? "lyrics" : "queue";
    panel.classList.toggle("has-words", has);
    openWords.classList.toggle("off", !has);
    tabs.forEach((t, i) => { t.classList.toggle("sel", (i === 1) === (v === "lyrics")); if (has) t.setAttribute("data-row", "np-clear"); else t.removeAttribute("data-row"); });
    if (v === side) return;
    const inside = panel.contains(s.focus.element);
    side = v;
    panel.classList.toggle("words-on", v === "lyrics");
    panel.replaceChild(v === "lyrics" ? text.el : s.scroller, v === "lyrics" ? s.scroller : text.el);
    if (v === "lyrics") text.sync(); else { list.layout(); rows(); toCurrent(); }
    if (inside && !panel.contains(s.focus.element)) s.focus.set(has ? tabs[v === "lyrics" ? 1 : 0] : c.play, true);
  }
  /** The playing song's words: asked for when this page is open, after the song itself. */
  function look(): void {
    const t = p.track;
    if (asked === t) { text.sync(); return; }
    asked = t;
    has = false;
    text.show(null);
    waiting = !!t;
    place();
    if (!t) return;
    const got = (l: Lyrics | null): void => {
      if (asked !== t || !s.alive()) return;
      has = !!l; waiting = false;
      place();
      text.show(l);
    };
    void lyricsOf(app, t).then(got, () => got(null));
  }
  s.el.appendChild(h("div", { class: "np-body" }, left, scrim, panel));
  s.el.appendChild(empty);

  const entryRow = (n: number, row: string): HTMLElement => {
    // the entry, not its place: that changes while the row stays
    const e = p.queue.entries[n], t = e.track, by = byline(t);
    const at = (): number => p.queue.entries.indexOf(e);
    const el = h("div", { class: "mu-song art np-row", "data-row": row, "aria-label": by ? `${t.title}, ${by}` : t.title },
      h("div", { class: "np-grip", "data-grip": "", "aria-label": "Move" }, glyph("grip")),
      cover("mu-song-art", t.art, 120), equaliser(), toggleIcon(p.on && e === p.queue.entries[p.queue.at]), h("div", { class: "mu-song-names" }, h("b", { text: t.title }), by ? h("span", { text: by }) : null),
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
    music(app).twins.want(t);
    return el;
  };
  /** Played, playing or to come. */
  const stand = (el: HTMLElement, e: QueueEntry): void => {
    const i = p.queue.entries.indexOf(e);
    el.classList.toggle("now", i === p.queue.at);
    showPlaying(el.querySelector(".pp") as HTMLElement, i === p.queue.at && p.on);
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
    count.textContent = sort.carrying ? "▲ ▼ move · OK drop · Back cancel" : q.feed ? (q.feed.mix ? "Shuffling all songs" : "All songs") : q.entries.length ? `${q.at + 1} of ${q.entries.length}` : "";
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
  let named = -1;
  function sync(): void {
    const t = p.track, e = p.queue.entries[p.queue.at], way = e && named >= 0 && named !== e.id ? p.way : 0;
    named = e ? e.id : -1;
    s.el.classList.toggle("none", !t);
    if (t) {
      deck.show(t, way);
      rollText(title, t.title, way);
      const by = p.state === "failed" ? "This song can't be played" : byline(t);
      rollText(artist, by, way);
      // nobody is named: what is under the names moves up over their line, which is no stop then
      under.classList.toggle("solo", !by);
      artist.toggleAttribute("data-disabled", !by);
      if (!by && s.focus.element === artist) s.focus.set(title);
      s.glow(t.art);
    } else deck.show(null, 0);
    c.sync(); seek.sync(); if (vol) vol.sync(); if (mute) mute.sync();
  }
  /** Phones: the queue or the lyrics slide over the page. */
  function sheet(open: boolean, v: Side = side): void {
    if (open) place(v);
    if (s.el.classList.contains("q-open") === open) return;
    s.el.classList.toggle("q-open", open);
    if (!open) { sort.cancel(); s.focus.set(side === "lyrics" ? openWords : openQueue, true); return; }
    const f = side === "lyrics" ? text.entry() : (list.layout(), toCurrent(), list.at(p.queue.at));
    text.sync();
    if (f) s.focus.set(f, true);
  }

  const unlisten = p.listen((e) => {
    if (!s.el.isConnected || bar && bar.stopping) return;
    if (e === "time") { seek.sync(); return; }
    if (e === "seek" || e === "state") text.sync();
    if (e === "state") list.each((i, el) => { if (p.queue.entries[i]) stand(el, p.queue.entries[i]); });
    if (e === "queue") {
      deck.queue();
      const f = s.focus.element, was = f ? list.indexOf(f) : -1;
      rows();
      // the focus stays on its song, wherever that went; a removed one hands it to the next
      if (was >= 0 && f) s.focus.set(list.indexOf(f) >= 0 ? f : list.at(Math.min(was, list.size - 1)) || c.play, true);
    }
    if (e === "track") { toCurrent(); look(); if (s.focus.element === love && love.classList.contains("off")) s.focus.set(c.play, true); }
    sync();
  });
  s.act(openQueue, { ok: () => { choose("queue"); sheet(true, "queue"); } });
  s.act(openWords, { ok: () => { choose("lyrics"); sheet(true, "lyrics"); } });
  tabs.forEach((t, i) => s.act(t, { ok: () => { const v: Side = i ? "lyrics" : "queue"; choose(v); place(v); s.focus.set(t, true); } }));
  s.act(shut, { ok: () => sheet(false) });
  scrim.addEventListener("click", (e) => { e.stopPropagation(); sheet(false); });
  s.act(love, { ok: () => { if (p.track) s.heart(p.track); }, heart: () => { if (p.track) s.heart(p.track); } });
  if (vol) s.act(vol.btn, { ok: vol.toggle });
  if (mute) s.act(mute.btn, { ok: mute.toggle });
  const stop = (): void => { if (bar) bar.stop(); else { p.stop(); app.pop(); } };
  s.act(clearAll, { ok: stop });
  s.act(end, { ok: stop });
  const go = (open: (a: App, r: MusicRef) => void, which: "albumRef" | "artistRef") => (): void => { const r = p.track && p.track[which]; if (r) open(app, r); };
  s.act(title, { ok: go(albumPage, "albumRef") });
  s.act(artist, { ok: go(artistPage, "artistRef") });

  const base = s.screen.action, click = s.screen.pointerClick as (t: Element) => boolean, hold = s.screen.longPress as (f: HTMLElement) => boolean;
  s.screen.pointerClick = (t) => {
    fit();
    if (sort.carrying) { sort.drop(); return true; }
    return !!t.closest("[data-grip]") || click(t); // the end of a drag is no click
  };
  s.screen.longPress = (f) => sort.busy || hold(f);
  const inList = (): boolean => s.scroller.contains(s.focus.element) || text.el.contains(s.focus.element);
  s.screen.action = (a, repeat) => {
    fit();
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
        // the queue is beside the controls: across, not below
        if (d < 0 && inList()) { s.focus.set(c.play); return true; }
        if (d > 0 && !inList() && left.contains(f) && !mobile()) { if (!s.focus.move("right")) { const q = side === "lyrics" ? text.entry() : list.at(p.queue.at); if (q) s.focus.set(q); } return true; }
      }
      if (a === "down" && left.contains(f) && f.getAttribute("data-row") === "np-c") return true;
      const head = has ? tabs[side === "lyrics" ? 1 : 0] : clearAll;
      if (side === "lyrics" && (a === "up" || a === "down")) {
        if (f === text.el) { if (!text.scroll(a === "up" ? -1 : 1) && a === "up") s.focus.set(head); return true; }
        if (inList()) { const to = (a === "up" ? f.previousSibling : f.nextSibling) as HTMLElement | null; if (to) { s.focus.set(to); text.reveal(to); } else if (a === "up") s.focus.set(head); return true; }
        if (a === "down" && f.getAttribute("data-row") === "np-clear") { const to = text.entry(); if (to) s.focus.set(to); return true; }
      }
      if (a === "up" && inList() && f === list.at(0)) { s.focus.set(head); return true; }
      if (a === "ok" && c.ok(f)) return true;
    }
    return base(a, repeat);
  };
  s.screen.ownsMusic = true;
  if (bar) {
    // the bar's small picture is there at once, until the large one is
    const small = bar.el.querySelector(".mu-bar-art .mu-art.in");
    if (small && bar.shown) { const seed = small.cloneNode(true) as HTMLElement; seed.className = "mu-art np-seed in"; seed.removeAttribute("style"); art.insertBefore(seed, art.firstChild); }
    s.screen.over = arrival({ el: s.el, get art() { return deck.cur; }, spot: bar.spot, lend: (away) => bar.lend(s, away), phone: mobile }, bar.shown, hand);
  }
  if (BROWSER_OR_TEST) window.addEventListener("resize", fit); // (a window may grow out of the phone's layout)
  if (BROWSER_OR_TEST) s.screen.route = "music/playing";
  return s.screen;
}
