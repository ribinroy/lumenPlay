/** The Music tab: what was played and added last, then all albums, artists, playlists and the folders. */
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { folderSources, showFolder } from "../music/folder";
import { onHearts } from "../music/heartBook";
import { heartSources } from "../music/hearts";
import { byTitle, inTurns, mergeInto, MergedList, mergeSongs } from "../music/merge";
import { longTime, songs as songWord, type Album, type Artist, type MusicItem, type Playlist, type Track } from "../music/model";
import { gridBox, songRow } from "../music/page";
import { entry, glyph, loadNear } from "../music/parts";
import { makeShell, Windowed } from "../music/shell";
import { showSongs } from "../music/songList";
import type { MusicPage, MusicSource, Section } from "../music/source";
import { musicBar } from "../music/bar";
import { nowRow } from "../music/nowRow";
import { music, musicBlocked } from "../music/store";
import { isMobile } from "../mobile/kit";
import { clear, h } from "../ui/dom";
import { kidsBlockedScreen } from "./kids";

export type MusicView = "start" | "favorites" | "songs" | "folders" | Section;
const VIEWS: Array<[MusicView, string]> = [["start", "For you"], ["favorites", "Favorites"], ["albums", "Albums"], ["artists", "Artists"], ["songs", "Songs"], ["playlists", "Playlists"], ["folders", "Folders"]];
const WORD: Record<Section, [string, string]> = { albums: ["album", "albums"], artists: ["artist", "artists"], playlists: ["playlist", "playlists"] };

const MAX_HEARTS = 3000;
/** Favorite songs shown before "Show all", so the albums and artists below are in reach. */
const FEW = 10;

/** [stayOnNav] (browser, opened from the top nav): the nav pill keeps focus. */
export function musicScreen(app: App, stayOnNav = false, first: MusicView = "start"): Screen {
  if (musicBlocked()) return kidsBlockedScreen(app);
  const m = music(app);
  const mobile = (): boolean => BROWSER_BUILD && isMobile();
  let view = first, gen = 0;
  const chips = VIEWS.map(([v, label]) => h("div", { class: "fchip", "data-row": "chips", "data-view": v, role: "button" }, h("span", { text: label })));
  const count = h("div", { class: "mu-count" });
  const mix = h("div", { class: "fchip mu-mix", "data-row": "chips", role: "button" }, glyph("shuffle"), h("span", { text: "Shuffle all" }));
  const body = h("div", { class: "mu-body" });
  const s = makeShell(app, "mu-tab", "tab", {
    enter(fresh) { if (fresh) { show(view); if (stayOnNav) { const n = s.el.querySelector('.nav-pill[data-tab="music"]') as HTMLElement; s.focus.set(n); } else s.focus.set(chipOf(view)); } else if (view === "favorites" && stale) show(view, true); },
    destroy: () => { unlisten(); offHearts(); if (row) row.destroy(); },
    start: () => chipOf(view),
  });
  const chipOf = (v: MusicView): HTMLElement => chips[VIEWS.map((x) => x[0]).indexOf(v)];
  s.scroller.appendChild(h("div", { class: "mu-in" }, h("div", { class: "mu-bar-top" }, h("h1", { text: "Music" }), mix, h("div", { class: "mu-chips" }, ...chips), count), body));
  const row = BROWSER_BUILD ? null : nowRow(app, s, body, () => view === "start", () => chipOf("start"));
  if (row) { s.screen.nowRow = row; (body.parentElement as HTMLElement).insertBefore(row.el, body); }
  VIEWS.forEach(([v]) => s.act(chipOf(v), { ok: () => { if (v !== view) show(v); } }));
  let mixing = false;
  s.act(mix, { ok: () => {
    if (mixing) return;
    mixing = true;
    mix.classList.add("busy");
    void m.feed.shuffleAll().then((r) => { mixing = false; mix.classList.remove("busy"); if (r === "none" || r === "failed") s.note(r === "none" ? "No songs found" : "The server didn't answer. Try again"); });
  } });
  // a server came or went while the page is open
  const unlisten = m.listen(() => { if (s.alive() && s.el.isConnected) show(view); });

  // a heart given or taken on another page: the favorites are read again on the way back
  let stale = false;
  const offHearts = onHearts(() => { if (!s.el.isConnected) stale = true; });

  function show(v: MusicView, back = false): void {
    const hearts = heartSources(app).length > 0;
    const files = folderSources(app).length > 0;
    chipOf("favorites").classList.toggle("off", !hearts);
    chipOf("folders").classList.toggle("off", !files);
    if ((v === "favorites" && !hearts || v === "folders" && !files) && m.active) v = "start"; // (not active: the servers have yet to answer a link opened at start)
    const mine = ++gen;
    stale = false;
    view = v;
    s.screen.route = BROWSER_OR_TEST ? (v === "start" ? "music" : `music/${v}`) : undefined;
    if (app.top === s.screen && app.changed) app.changed(app.stackView());
    for (const [x] of VIEWS) chipOf(x).classList.toggle("selected", x === v);
    const strip = chips[0].parentElement as HTMLElement, c = chipOf(v); // (phones: the chips scroll)
    if (strip.scrollWidth > strip.clientWidth) strip.scrollLeft = c.offsetLeft - (strip.clientWidth - c.offsetWidth) / 2;
    s.focus.remember("chips", VIEWS.map((x) => x[0]).indexOf(v) + 1); // (the first is Shuffle all)
    s.lists.length = 0;
    clear(body);
    count.textContent = "";
    s.scroller.scrollTop = 0;
    if (row) { const b = musicBar(app); if (b) b.place(); else row.stand(); }
    if (back) s.focus.set(chipOf(v), true);
    const late = setTimeout(() => { if (mine === gen && !body.firstChild) body.appendChild(h("div", { class: "spinner mu-wait" })); }, 400);
    const ready = (): boolean => { clearTimeout(late); if (mine !== gen || !s.alive()) return false; return true; };
    if (v === "start") void home(ready); else if (v === "favorites") void favorites(ready); else if (v === "folders") folders(ready); else if (v === "songs") void showSongs(app, s, body, ready, () => show("songs", true)); else grid(v, ready);
    const now = m.player.track;
    if (now) s.glow(now.art);
  }

  /** One short list from every server, merged; a server that fails is left out. */
  function shortList<T extends MusicItem>(read: (x: MusicSource) => Promise<MusicPage<T>>): Promise<T[]> {
    return Promise.all(m.sources.map((x) => read(x).then((p) => p.items, (): T[] => []))).then((parts) => {
      return mergeInto<T>([], inTurns(parts));
    });
  }

  async function home(ready: () => boolean): Promise<void> {
    const [played, added, artists, lists] = await Promise.all([
      shortList<Album>((x) => x.albums("played", 0, 12)), shortList<Album>((x) => x.albums("added", 0, 20)),
      shortList<Artist>((x) => x.artists(0, 20)), shortList<Playlist>((x) => x.playlists(0, 20)),
    ]);
    if (!ready()) return;
    clear(body);
    if (!played.length && !added.length && !artists.length && !lists.length) { body.appendChild(h("div", { class: "mu-empty", text: "No music found. Is the server on?" })); return; }
    if (played.length) {
      const quick = h("div", { class: "mu-quick" }), cols = mobile() ? 2 : 3;
      played.slice(0, mobile() ? 6 : 6).forEach((a, i) => { const t = s.item(a, `quick~${Math.floor(i / cols)}`, { delay: entry(i) }); t.classList.add("line"); quick.appendChild(t); });
      body.appendChild(h("h2", { class: "mu-h2", text: "Jump back in" }));
      body.appendChild(quick);
    }
    rail("Recently added", "added", added);
    rail("Your playlists", "lists", lists);
    rail("Artists", "artists", artists);
    if (!m.player.track) s.glow((played[0] || added[0] || lists[0] || {} as Album).art);
    s.mark();
    loadNear(body);
  }
  function rail(title: string, row: string, items: MusicItem[]): void {
    if (!items.length) return;
    const r = h("div", { class: "mu-rail" }, ...items.map((x, i) => s.item(x, row, { delay: entry(i), wait: true })));
    r.addEventListener("scroll", () => loadNear(r), { passive: true });
    const step = (d: number) => (e: Event): void => { e.stopPropagation(); r.scrollBy({ left: d * r.clientWidth * 0.8, behavior: "smooth" }); };
    const box = h("div", { class: "mu-rail-box" }, r);
    if (BROWSER_BUILD) {
      const arrow = (cls: string, d: number, path: string): HTMLElement => { const a = h("div", { class: `mu-arrow ${cls}`, onclick: step(d) }); a.innerHTML = `<svg viewBox="0 0 24 24"><path d="${path}"/></svg>`; return a; };
      const prev = arrow("prev", -1, "M14.5 5.5 8 12l6.5 6.5"), next = arrow("next", 1, "M9.5 5.5 16 12l-6.5 6.5");
      const ends = (): void => { prev.classList.toggle("off", r.scrollLeft < 8); next.classList.toggle("off", r.scrollLeft + r.clientWidth > r.scrollWidth - 8); };
      r.addEventListener("scroll", ends, { passive: true });
      box.appendChild(prev); box.appendChild(next);
      setTimeout(ends, 0);
    }
    body.appendChild(h("h2", { class: "mu-h2", text: title }));
    body.appendChild(box);
  }

  /** Every favorite of a kind, A–Z; a server that fails is left out. */
  let failed = false;
  async function hearted<T extends Album | Artist | Track>(type: T["type"]): Promise<T[]> {
    const parts = await Promise.all(heartSources(app).map(async (x) => {
      const out: T[] = [];
      try { for (let at: number | null = 0; at !== null && at < MAX_HEARTS;) { const p: MusicPage<Album | Artist | Track> = await x.favorites(type, at, 300); out.push(...(p.items as T[])); at = p.next; } } catch { failed = true; }
      return out;
    }));
    return inTurns(parts).sort(byTitle);
  }
  async function favorites(ready: () => boolean): Promise<void> {
    if (!m.active) return;
    failed = false;
    const [t, al, ar] = await Promise.all([hearted<Track>("track"), hearted<Album>("album"), hearted<Artist>("artist")]);
    if (!ready()) return;
    const songs = mergeSongs([], t), albums = mergeInto<Album>([], al), artists = mergeInto<Artist>([], ar);
    clear(body);
    if (!songs.length && !albums.length && !artists.length) { body.appendChild(h("div", { class: "mu-empty", text: failed ? "The server didn't answer." : "No favorites yet. Give a song, an album or an artist a heart." })); return; }
    if (songs.length) {
      const ms = songs.reduce((n, x) => n + x.durationMs, 0);
      body.appendChild(h("div", { class: "mu-favs" }, h("div", { class: "mu-favs-text" }, h("h2", { class: "mu-h2", text: "Songs" }), h("span", { text: `${songWord(songs.length)}${ms ? ` · ${longTime(ms)}` : ""}` })),
        h("div", { class: "mu-head-go" }, s.start("favgo", () => m.player.queue.from === "favorites", () => m.player.play(songs, 0, false, "favorites")), s.act(h("div", { class: "lumen-btn", "data-row": "favgo", role: "button" }, glyph("shuffle"), h("span", { text: "Shuffle" })), { ok: () => m.player.play(songs, null, true, "favorites") }))));
      const list = new Windowed(s, "mu-songs", (w) => {
        const cols = mobile() && w < 700 ? 1 : 2, gap = 28;
        return { cols, w: Math.floor((w - gap * (cols - 1)) / cols), h: mobile() ? 56 : 68, gapX: gap, gapY: mobile() ? 2 : 4 };
      }, (i, row) => songRow(s, app, songs[i], { row, n: String(i + 1), art: true, play: () => m.player.play(songs, i, undefined, "favorites") }), "fav");
      const short = songs.length > FEW + 2;
      body.appendChild(list.el);
      list.setCount(short ? FEW : songs.length);
      if (short) {
        const all = h("div", { class: "fchip mu-all", "data-row": "favall", role: "button" }, h("span", { text: `Show all ${songs.length}` }));
        s.act(all, { ok: () => { list.setCount(songs.length); const f = list.at(FEW); body.removeChild(all); if (f) s.focus.set(f, true); } });
        body.appendChild(all);
      }
    }
    rail("Albums", "favalb", albums);
    rail("Artists", "favart", artists);
    if (!m.player.track) s.glow((songs[0] || albums[0] || artists[0]).art);
    s.mark();
    loadNear(body);
  }

  function folders(ready: () => boolean): void {
    if (!m.active) return;
    void showFolder(app, s, body, [], ready, () => show("folders", true));
  }

  function grid(v: Section, ready: () => boolean): void {
    const read = (x: MusicSource) => (start: number, size: number): Promise<MusicPage<MusicItem>> =>
      (v === "albums" ? x.albums("title", start, size) : v === "artists" ? x.artists(start, size) : x.playlists(start, size)) as Promise<MusicPage<MusicItem>>;
    const all = new MergedList<MusicItem>(m.sources.map(read));
    const w = new Windowed(s, v, gridBox(mobile, v === "artists"), (i, row) => s.item(all.items[i], row, { delay: entry(i) }), "g");
    let reading = false;
    const more = (): void => {
      if (reading || all.done) return;
      reading = true;
      void all.more().then(() => {
        reading = false;
        if (!ready()) return;
        if (!w.el.parentNode) { clear(body); body.appendChild(w.el); }
        const n = all.items.length;
        if (!n && !all.done) { more(); return; }
        if (!n) { clear(body); body.appendChild(h("div", { class: "mu-empty", text: all.failed ? "The server didn't answer." : `No ${WORD[v][1]} yet.` })); return; }
        // the exact number once everything is read: two servers' copies count once
        count.textContent = all.done ? `${n} ${WORD[v][n === 1 ? 0 : 1]}` : `About ${Math.max(n, all.total)} ${WORD[v][1]}`;
        w.setCount(n);
      });
    };
    w.onEnd = more;
    more();
  }

  s.screen.tabPage = true;
  return s.screen;
}
