/** The Music tab: what was played and added last, then all albums, artists and playlists. */
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { mergeInto, MergedList } from "../music/merge";
import type { Album, Artist, MusicItem, Playlist } from "../music/model";
import { gridBox } from "../music/page";
import { makeShell, Windowed } from "../music/shell";
import type { MusicPage, MusicSource, Section } from "../music/source";
import { music, musicBlocked } from "../music/store";
import { isMobile } from "../mobile/kit";
import { clear, h } from "../ui/dom";
import { kidsBlockedScreen } from "./kids";

export type MusicView = "start" | Section;
const VIEWS: Array<[MusicView, string]> = [["start", "For you"], ["albums", "Albums"], ["artists", "Artists"], ["playlists", "Playlists"]];
const WORD: Record<Section, [string, string]> = { albums: ["album", "albums"], artists: ["artist", "artists"], playlists: ["playlist", "playlists"] };

/** [stayOnNav] (browser, opened from the top nav): the nav pill keeps focus. */
export function musicScreen(app: App, stayOnNav = false, first: MusicView = "start"): Screen {
  if (musicBlocked()) return kidsBlockedScreen(app);
  const m = music(app);
  const mobile = (): boolean => BROWSER_BUILD && isMobile();
  let view = first, gen = 0;
  const chips = VIEWS.map(([v, label]) => h("div", { class: "fchip", "data-row": "chips", "data-view": v, role: "button" }, h("span", { text: label })));
  const count = h("div", { class: "mu-count" });
  const body = h("div", { class: "mu-body" });
  const s = makeShell(app, "mu-tab", true, {
    enter(fresh) { if (fresh) { show(view); if (stayOnNav) { const n = s.el.querySelector('.nav-pill[data-tab="music"]') as HTMLElement; s.focus.set(n); } else s.focus.set(chipOf(view)); } },
    destroy: () => unlisten(),
    start: () => chipOf(view),
  });
  const chipOf = (v: MusicView): HTMLElement => chips[VIEWS.map((x) => x[0]).indexOf(v)];
  s.scroller.appendChild(h("div", { class: "mu-in" }, h("div", { class: "mu-bar-top" }, h("h1", { text: "Music" }), h("div", { class: "mu-chips" }, ...chips), count), body));
  VIEWS.forEach(([v]) => s.act(chipOf(v), { ok: () => { if (v !== view) show(v); } }));
  // a server came or went while the page is open
  const unlisten = m.listen(() => { if (s.alive() && s.el.isConnected) show(view); });

  function show(v: MusicView): void {
    const mine = ++gen;
    view = v;
    s.screen.route = BROWSER_OR_TEST ? (v === "start" ? "music" : `music/${v}`) : undefined;
    if (app.top === s.screen && app.changed) app.changed(app.stackView());
    for (const [x] of VIEWS) chipOf(x).classList.toggle("selected", x === v);
    s.focus.remember("chips", VIEWS.map((x) => x[0]).indexOf(v));
    s.lists.length = 0;
    clear(body);
    count.textContent = "";
    s.scroller.scrollTop = 0;
    const late = setTimeout(() => { if (mine === gen && !body.firstChild) body.appendChild(h("div", { class: "spinner mu-wait" })); }, 400);
    const ready = (): boolean => { clearTimeout(late); if (mine !== gen || !s.alive()) return false; return true; };
    if (v === "start") void home(ready); else grid(v, ready);
    const now = m.player.track;
    if (now) s.glow(now.art);
  }

  /** One short list from every server, merged; a server that fails is left out. */
  function shortList<T extends MusicItem>(read: (x: MusicSource) => Promise<MusicPage<T>>): Promise<T[]> {
    return Promise.all(m.sources.map((x) => read(x).then((p) => p.items, (): T[] => []))).then((parts) => {
      // taken in turns: each server's newest stays near the front
      const turns: T[] = [];
      for (let i = 0; parts.some((p) => i < p.length); i++) for (const p of parts) if (p[i]) turns.push(p[i]);
      return mergeInto<T>([], turns);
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
      played.slice(0, mobile() ? 6 : 6).forEach((a, i) => { const t = s.item(a, `quick~${Math.floor(i / cols)}`, 240); t.classList.add("line"); quick.appendChild(t); });
      body.appendChild(h("h2", { class: "mu-h2", text: "Jump back in" }));
      body.appendChild(quick);
    }
    rail("Recently added", "added", added);
    rail("Your playlists", "lists", lists);
    rail("Artists", "artists", artists);
    if (!m.player.track) s.glow((played[0] || added[0] || lists[0] || {} as Album).art);
    s.mark();
  }
  function rail(title: string, row: string, items: MusicItem[]): void {
    if (!items.length) return;
    const r = h("div", { class: "mu-rail" }, ...items.map((x) => s.item(x, row)));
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

  function grid(v: Section, ready: () => boolean): void {
    const read = (x: MusicSource) => (start: number, size: number): Promise<MusicPage<MusicItem>> =>
      (v === "albums" ? x.albums("title", start, size) : v === "artists" ? x.artists(start, size) : x.playlists(start, size)) as Promise<MusicPage<MusicItem>>;
    const all = new MergedList<MusicItem>(m.sources.map(read));
    const w = new Windowed(s, v, gridBox(mobile, v === "artists"), (i, row) => s.item(all.items[i], row), "g");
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

  return s.screen;
}
