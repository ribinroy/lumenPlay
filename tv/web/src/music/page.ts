/** An album, a playlist or an artist. */
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { isMobile } from "../mobile/kit";
import { formatRoute } from "../routes";
import { kidsBlockedScreen } from "../screens/kids";
import { h } from "../ui/dom";
import { mergeInto } from "./merge";
import { byline, clock, longTime, songs, type Album, type MusicItem, type MusicRef, type Track } from "./model";
import { artistPage, playItem, tracksOf } from "./open";
import { cover, entry, equaliser, glyph, isTrack, setCover, subtitle, toggleIcon } from "./parts";
import { makeShell, songGap, Windowed } from "./shell";
import type { Acts, MenuRow } from "./acts";
import { heart, paintHearts } from "./hearts";
import { music, musicBlocked } from "./store";

const KIND = { album: "Album", artist: "Artist", playlist: "Playlist" };
const TOP_SONGS = 10;

/** One song as a row: number (the play glyph under the pointer, the equaliser while it plays), names, length. */
export function songRow(s: Acts, app: App, t: Track, o: { row: string; n: string; art?: boolean; album?: boolean; artist?: string; rest?: boolean; play(): void }): HTMLElement {
  const p = music(app).player;
  const by = byline(t), showArtist = !!by && by !== o.artist;
  const el = h("div", { class: `mu-song${o.art ? " art" : ""}${o.album ? " wide" : ""}`, "data-row": o.row, "aria-label": by ? `${t.title}, ${by}` : t.title },
    h("div", { class: "mu-n" }, h("span", { text: o.n }), toggleIcon(p.on && isTrack(p.track, t)), equaliser()),
    o.art ? cover("mu-song-art", t.art, 120) : null,
    h("div", { class: "mu-song-names" }, h("b", { text: t.title }), showArtist ? h("span", { text: by }) : null),
    o.album ? h("div", { class: "mu-song-album", text: t.album }) : null,
    heart(app, h("div", { class: "mu-heart", role: "button" }), () => t),
    h("div", { class: "mu-more", "data-more": "", role: "button", "aria-label": "More" }, glyph("more")),
    h("div", { class: "mu-len", text: t.durationMs ? clock(t.durationMs) : "" }));
  const same = (): boolean => el.classList.contains("now");
  const go = (): void => { if (same()) p.toggle(); else o.play(); };
  s.act(el, { title: t.title, ok: go, play: go, heart: () => s.heart(t), menu: () => [[same() && p.on ? "Pause" : "Play", go] as MenuRow].concat(s.menuFor(t)) });
  s.onTrackRow(el, t, o.rest);
  return el;
}

export function musicPage(app: App, type: MusicItem["type"], ref: MusicRef, known?: MusicItem): Screen {
  if (musicBlocked()) return kidsBlockedScreen(app);
  const m = music(app), p = m.player;
  let item: MusicItem | null = known || null;
  const mobile = (): boolean => BROWSER_BUILD && isMobile();
  const art = cover("mu-head-art", known && known.art, 480, type === "artist");
  const title = h("h1", { text: known ? known.title : "" }), facts = h("div", { class: "mu-facts" });
  const mix = h("div", { class: "lumen-btn", "data-row": "go", role: "button" }, glyph("shuffle"), h("span", { text: "Shuffle" }));
  const love = heart(app, h("div", { class: "lumen-btn mu-love", "data-row": "go", role: "button" }), () => item, true);
  const head = h("div", { class: `mu-head ${type}` }, art, h("div", { class: "mu-head-text" }, h("div", { class: "mu-kind", text: KIND[type] }), title, facts, h("div", { class: "mu-head-go" }, mix, love)));
  const body = h("div", { class: "mu-page-body" });
  let tracks: Track[] = [];
  const s = makeShell(app, "mu-page", "page", {
    enter(first) { if (first) { show(); void load(); s.focus.set(play); } },
    start: () => play,
  });
  s.scroller.appendChild(h("div", { class: "mu-in" }, head, body));

  const from = (): MusicRef | undefined => (type === "playlist" ? ref : undefined);
  const start = (shuffle: boolean): void => {
    if (type !== "artist" && tracks.length) { p.play(tracks, shuffle ? null : 0, shuffle, from()); return; }
    if (item) void playItem(app, item, shuffle).then((ok) => { if (!ok && s.alive()) s.note("Nothing to play here"); });
  };
  const play = s.start("go", () => p.isFrom(item ? item.refs : [ref]), () => start(false));
  (mix.parentNode as Element).insertBefore(play, mix);
  s.act(mix, { ok: () => start(true) });
  s.act(love, { ok: () => { if (item) s.heart(item); }, heart: () => { if (item) s.heart(item); } });

  /** The artist's name in an album's header leads to them. */
  function show(): void {
    if (!item) return;
    title.textContent = item.title;
    title.classList.toggle("long", item.title.length > 22);
    setCover(art, item.art, 480, type === "artist");
    paintHearts(head);
    s.glow(item.art);
    s.screen.tabName = item.title;
    while (facts.firstChild) facts.removeChild(facts.firstChild);
    const bits: Array<HTMLElement | string> = [];
    if (item.type === "album") {
      const by = h("span", { class: "mu-by", text: byline(item) });
      if (item.artistRef) { by.setAttribute("data-row", "by"); s.act(by, { ok: () => artistPage(app, (item as Album).artistRef as MusicRef) }); }
      if (byline(item)) bits.push(by);
      if (item.year) bits.push(String(item.year));
    }
    if (tracks.length && type !== "artist") { bits.push(songs(tracks.length)); const ms = tracks.reduce((n, t) => n + t.durationMs, 0); if (ms) bits.push(longTime(ms)); }
    bits.forEach((b, i) => { if (i) facts.appendChild(h("i", { text: "·" })); facts.appendChild(typeof b === "string" ? h("span", { text: b }) : b); });
  }

  async function load(): Promise<void> {
    const wait = setTimeout(() => { if (s.alive() && !body.firstChild) body.appendChild(h("div", { class: "spinner mu-wait" })); }, 400);
    try {
      if (!item) { const src = m.source(ref); item = src ? await src.find(type, ref) : null; }
      if (!item) throw new Error("gone");
      if (!s.alive()) return;
      show();
      // opened by a link, or from a song: its copy on the other server, for the heart
      const it = item;
      if (it.type !== "playlist") void m.twins.elsewhere(it).then((more) => {
        const add = more.filter((r) => !it.refs.some((o) => o.kind === r.kind && o.serverId === r.serverId));
        if (!add.length) return;
        it.refs = it.refs.concat(add);
        m.twins.know(it);
        if (s.alive()) { paintHearts(head); s.mark(); }
      }, () => undefined);
      if (type === "artist") await artist(item); else { tracks = await tracksOf(app, item); if (s.alive()) list(); }
    } catch {
      if (s.alive()) { while (body.firstChild) body.removeChild(body.firstChild); body.appendChild(h("div", { class: "mu-empty", text: item ? "The server didn't answer. Go back and try again." : "This isn't on your servers any more." })); }
    } finally { clearTimeout(wait); }
  }

  function list(): void {
    while (body.firstChild) body.removeChild(body.firstChild);
    show();
    if (!tracks.length) { body.appendChild(h("div", { class: "mu-empty", text: "No songs here yet." })); return; }
    // several discs: a small heading in front of each
    const discs = type === "album" && tracks.some((t) => (t.disc || 1) !== (tracks[0].disc || 1));
    const rows: Array<number | string> = [];
    tracks.forEach((t, i) => { if (discs && (!i || t.disc !== tracks[i - 1].disc)) rows.push(`Disc ${t.disc || 1}`); rows.push(i); });
    const by = item && item.type === "album" ? item.artist : undefined;
    const w = new Windowed(s, "mu-songs", (width) => ({ cols: 1, w: width, h: mobile() ? 56 : 68, gapX: 0, gapY: songGap(mobile()) }), (k, row) => {
      const i = rows[k];
      if (typeof i === "string") return h("div", { class: "mu-disc", text: i });
      const t = tracks[i];
      return songRow(s, app, t, { row, n: String(type === "playlist" ? i + 1 : t.index || i + 1), art: type === "playlist", album: type === "playlist", artist: by, play: () => p.play(tracks, i, undefined, from()) });
    }, "song");
    body.appendChild(w.el);
    w.setCount(rows.length);
  }

  async function artist(a: MusicItem): Promise<void> {
    const got = await Promise.all(a.refs.map((r) => {
      const src = m.source(r);
      return src ? Promise.all([src.artistAlbums(r), src.artistTracks(r, TOP_SONGS).catch((): Track[] => [])]) : Promise.resolve([[], []] as [Album[], Track[]]);
    }));
    if (!s.alive()) return;
    const albums = mergeInto<Album>([], ([] as Album[]).concat(...got.map((g) => g[0])));
    const top = (got.filter((g) => g[1].length)[0] || [[], [] as Track[]])[1];
    facts.textContent = albums.length === 1 ? "1 album" : `${albums.length} albums`;
    while (body.firstChild) body.removeChild(body.firstChild);
    if (top.length) {
      body.appendChild(h("h2", { class: "mu-h2", text: "Top songs" }));
      const box = h("div", { class: "mu-songs two" });
      top.forEach((t, i) => box.appendChild(songRow(s, app, t, { row: `top~${Math.floor(i / (mobile() ? 1 : 2))}`, n: String(i + 1), art: true, artist: a.title, play: () => p.play(top, i) })));
      body.appendChild(box);
    }
    if (albums.length) {
      body.appendChild(h("h2", { class: "mu-h2", text: "Albums" }));
      const grid = new Windowed(s, "", gridBox(mobile), (i, row) => {
        const t = s.item(albums[i], row, { delay: entry(i) });
        const sub = t.querySelector(".mu-sub") as HTMLElement;
        sub.textContent = albums[i].year ? String(albums[i].year) : subtitle(albums[i]);
        return t;
      }, "alb");
      body.appendChild(grid.el);
      grid.setCount(albums.length);
    }
    if (!top.length && !albums.length) body.appendChild(h("div", { class: "mu-empty", text: "No albums here yet." }));
    s.mark();
  }

  if (BROWSER_OR_TEST) s.screen.route = formatRoute({ name: "music-item", type, kind: ref.kind, id: ref.id });
  return s.screen;
}

/** Covers in a grid: as many as fit, filling the width. */
export const gridBox = (mobile: () => boolean, round = false) => (width: number): { cols: number; w: number; h: number; gapX: number; gapY: number } => {
  const gap = mobile() ? 14 : 30, min = mobile() ? (round ? 98 : 142) : 212, text = (mobile() ? 46 : 66) - (round ? (mobile() ? 16 : 24) : 0);
  const cols = Math.max(2, Math.floor((width + gap) / (min + gap)));
  const w = Math.floor((width - gap * (cols - 1)) / cols);
  return { cols, w, h: w + text, gapX: gap, gapY: mobile() ? 16 : 26 };
};


