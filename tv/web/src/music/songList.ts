/**
 * The Music tab's "Songs": every song of one server (or Plex library), as long as the server says it is. Only the
 * rows in and around the view exist, and only the pages near it are read; rows still to come hold their place.
 *
 * One list at a time, with a switch, and not both servers merged: each sorts in its own way, so which place a song
 * has in a merged list, and how long that is, is only known once both were read to the end.
 */
import type { App } from "../app";
import { BROWSER_BUILD } from "../buildTarget";
import { LETTERS, startOf } from "../libraryFilters";
import { isMobile } from "../mobile/kit";
import { clear, h } from "../ui/dom";
import type { NamedShelf } from "./feed";
import { thousands } from "./folder";
import { refKey, type Track } from "./model";
import { songRow } from "./page";
import type { SongOrder } from "./queue";
import { Windowed, type Shell } from "./shell";
import { AGAIN_MS, beforeLetter, PAGE, SongPages } from "./songs";
import type { MusicSource } from "./source";
import { music } from "./store";

const ORDERS: Array<[SongOrder, string]> = [["title", "Title"], ["artist", "Artist"], ["album", "Album"], ["added", "Recently added"]];
/** Songs in front of the chosen one that are queued with it, for Previous. */
const BEFORE = 25;
const SETTLED_MS = 350;
/** As last chosen, while the app runs. */
let order: SongOrder = "title";
let chosen = "";

const CARET = '<svg viewBox="0 0 14 14" class="fchip-caret"><path d="M1.68 4.76L7 10.08L12.32 4.76"/></svg>';
function chip(label: string, value: string): HTMLElement {
  const c = h("div", { class: "fchip", "data-row": "songchips", role: "button", "aria-label": `${label}: ${value}` }, h("span", { class: "fchip-label", text: label }), h("b", { text: value }));
  c.insertAdjacentHTML("beforeend", CARET);
  return c;
}

export async function showSongs(app: App, s: Shell, body: HTMLElement, ready: () => boolean, again: () => void): Promise<void> {
  const m = music(app);
  if (!m.active) return;
  const { list: shelves, failed } = await m.feed.shelves();
  const shelf = shelves.filter((x) => refKey(x.ref) === chosen)[0] || await m.feed.best(shelves);
  if (!ready()) return;
  const nothing = (text: string, retry: boolean): void => {
    clear(body);
    const b = retry ? s.act(h("div", { class: "lumen-btn", "data-row": "again", role: "button", text: "Try again" }), { ok: again }) : null;
    body.appendChild(h("div", { class: "mu-empty" }, text, b ? h("div", {}, b) : null));
  };
  if (!shelf) { nothing(failed ? "The server didn't answer." : "No songs yet.", failed); return; }
  open(app, s, body, ready, shelf, shelves, nothing);
}

function open(app: App, s: Shell, body: HTMLElement, ready: () => boolean, shelf: NamedShelf, shelves: NamedShelf[], nothing: (text: string, retry: boolean) => void): void {
  const m = music(app), lib = shelf.source.library as NonNullable<MusicSource["library"]>, by = order;
  const mobile = (): boolean => BROWSER_BUILD && isMobile();
  const redo = (): void => { s.lists.length = 0; open(app, s, body, ready, shelf, shelves, nothing); };
  let shown = false;
  const live = (): boolean => ready() && !list.el.hasAttribute("data-old");

  const pages = new SongPages<Track>((p) => {
    lib.songs(shelf.ref, by, p * PAGE, PAGE).then((a) => { if (!live()) return; pages.got(p, a.items, a.total); arrived(p); }, () => {
      if (!live()) return;
      pages.lost(p);
      if (pages.down) { nothing("The server didn't answer.", true); return; }
      setTimeout(() => { if (live() && pages.waits) look(); }, AGAIN_MS + 50);
    });
  });
  const play = (i: number): void => {
    const now = pages.at(i);
    if (!now) return;
    let a = i, b = i + 1;
    while (a > 0 && i - a < BEFORE && pages.at(a - 1)) a--;
    while (b - i < BEFORE && pages.at(b)) b++;
    const l: Track[] = [];
    for (let k = a; k < b; k++) l.push(pages.at(k) as Track);
    m.feed.playList(shelf.ref, by, l, i - a, a);
  };
  const ghosts: Record<number, true> = {};
  const list = new Windowed(s, "mu-songs mu-all-songs", (w) => ({ cols: 1, w, h: mobile() ? 56 : 68, gapX: 0, gapY: mobile() ? 2 : 4 }), (i, row) => {
    const t = pages.at(i);
    if (t) { delete ghosts[i]; return songRow(s, app, t, { row, n: thousands(i + 1), art: true, album: true, rest: true, play: () => play(i) }); }
    ghosts[i] = true;
    return h("div", { class: "mu-song art wide mu-ghost", "data-row": row, "aria-label": "Loading" }, h("div", { class: "mu-n" }, h("span", { text: thousands(i + 1) })), h("div", { class: "mu-song-art" }), h("div", { class: "mu-song-names" }, h("b"), h("span")), h("div", { class: "mu-song-album" }));
  }, "song");

  const facts = h("h2", { class: "mu-h2" });
  const sort = chip("Sort", ORDERS.filter((o) => o[0] === by)[0][1]), from = chip("From", "A–Z"), where = chip("From", shelf.label);
  (where.firstChild as HTMLElement).textContent = shelf.ref.kind === "plex" && shelf.title ? "Library" : "Server";
  [["sort", sort], ["from", from], ["where", where]].forEach(([k, c]) => (c as HTMLElement).setAttribute("data-chip", k as string));
  const names = ORDERS.map((o) => o[1]);
  s.act(sort, { ok: () => s.ask("Sort", names, ORDERS.map((o) => o[0]).indexOf(by), (i) => { if (ORDERS[i][0] !== by) { order = ORDERS[i][0]; old(); redo(); } }) });
  s.act(from, { ok: () => s.ask("Jump to", ["Start"].concat(LETTERS), 0, (i) => { void jump(i ? LETTERS[i - 1] : ""); }) });
  s.act(where, { ok: () => s.ask("Songs from", shelves.map((x) => x.label), shelves.indexOf(shelf), (i) => { if (shelves[i] !== shelf) { chosen = refKey(shelves[i].ref); old(); shelf = shelves[i]; redo(); } }) });
  const old = (): void => { list.el.setAttribute("data-old", ""); };
  const head = h("div", { class: "mu-songs-head" }, facts, h("div", { class: "mu-songs-chips" }, sort, by === "title" ? from : null, shelves.length > 1 ? where : null));

  /** Where a letter starts is looked up in the server's own order; the list stays whole. */
  let jumps = 0;
  async function jump(letter: string): Promise<void> {
    const mine = ++jumps;
    from.classList.add("busy");
    try {
      const how = letter ? await lib.sorts() : "bare";
      const at = letter ? await startOf((a, n) => lib.songs(shelf.ref, "title", a, n), (t: Track) => beforeLetter(t.title, letter, how)) : 0;
      if (!live() || mine !== jumps) return;
      (from.querySelector("b") as HTMLElement).textContent = letter || "A–Z";
      const i = Math.min(at, list.size - 1);
      list.jump(i, mobile() ? 8 : 40);
      const e = list.at(i);
      if (e) s.focus.set(e, true);
      look();
    } catch { if (live() && mine === jumps) s.note("The server didn't answer"); }
    if (mine === jumps) from.classList.remove("busy");
  }

  let settled: ReturnType<typeof setTimeout> | undefined;
  function look(): void {
    if (!live()) return;
    const [a, b] = list.size ? list.view() : [0, 1];
    pages.want(a, Math.max(a + 1, b));
    if (settled) clearTimeout(settled);
    // the other servers' copies only where the list came to rest
    settled = setTimeout(() => { if (!live() || !s.el.isConnected) return; const [x, y] = list.view(); for (let i = x; i < y; i++) { const t = pages.at(i); if (t) m.twins.want(t); } }, SETTLED_MS);
  }
  list.onDraw = look;
  function arrived(p: number): void {
    const n = pages.total || 0;
    if (!n) { nothing("No songs yet.", false); return; }
    facts.textContent = `${thousands(n)} ${n === 1 ? "song" : "songs"}`;
    if (!shown) {
      shown = true;
      // another order or server was chosen: the chip it was chosen with keeps the focus
      const f = s.focus.element, key = f && body.contains(f) && f.getAttribute("data-chip");
      clear(body);
      body.appendChild(head);
      body.appendChild(list.el);
      if (key) { s.scroller.scrollTop = 0; s.focus.set((head.querySelector(`[data-chip="${key}"]`) || sort) as HTMLElement, true); }
    }
    if (list.size !== n) list.setCount(n);
    for (const k of Object.keys(ghosts)) { const i = Number(k); if (Math.floor(i / PAGE) === p) { if (pages.at(i)) list.again(i); delete ghosts[i]; } }
    s.mark();
    if (!m.player.track) { const t = pages.at(0); if (t) s.glow(t.art); }
  }
  pages.want(0, 1);
}
