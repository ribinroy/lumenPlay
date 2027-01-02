/** Folders: the Music tab's "Folders", and a page for each folder opened from it. Nothing is merged here: this is each server as it is. */
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { isMobile } from "../mobile/kit";
import { formatRoute } from "../routes";
import { kidsBlockedScreen } from "../screens/kids";
import { clear, h } from "../ui/dom";
import type { MenuRow } from "./acts";
import { collect, failWords, MAX_ENTRIES, MAX_SONGS, pathParts, readFolder, rootsOf, type Folder, type Level } from "./folders";
import { longTime, type MusicRef, type Track } from "./model";
import { songRow } from "./page";
import { glyph } from "./parts";
import { makeShell, songGap, Windowed, type Shell } from "./shell";
import { music, musicBlocked } from "./store";

export const thousands = (n: number): string => String(n).replace(/\B(?=(\d{3})+$)/g, ",");
export const folderSources = (app: App) => music(app).sources.filter((s) => s.folders);

/** What was asked for last: reading a large folder takes a while, and something else may play by then. */
let asked = 0;
/** Everything in and under [f]: played, or put into the queue. [level]: what is in it, if it is open already. */
function take(app: App, s: Shell, f: MusicRef, how: "play" | "shuffle" | "next" | "add", level?: Level): void {
  const m = music(app), p = m.player, source = m.source(f), mine = ++asked, before = p.queue.entries;
  if (!source) return;
  const slow = setTimeout(() => s.note("Reading the songs…"), 700);
  void collect(f, (r) => (level && r === f ? Promise.resolve(level) : readFolder(source, r)), MAX_SONGS, how === "shuffle" ? Math.random : undefined).then(({ songs, more }) => {
    clearTimeout(slow);
    const play = how === "play" || how === "shuffle";
    // someone else watches, or other music was started meanwhile
    if (mine !== asked || m.source(f) !== source || (play && p.queue.entries !== before)) return;
    if (!songs.length) { s.note("No songs in this folder"); return; }
    const some = `${thousands(songs.length)} of its songs`;
    if (play) { p.play(songs, how === "shuffle" ? null : 0, how === "shuffle", f); if (more) s.note(how === "shuffle" ? `Plays ${some}` : `Plays the first ${thousands(songs.length)} songs`); return; }
    p.add(songs, how === "next");
    s.note(how === "next" ? (more ? `The first ${some} play next` : "Plays next") : more ? `Added the first ${some} to the queue` : "Added to the queue");
  }, () => { clearTimeout(slow); if (mine === asked) s.note("Couldn't read the songs"); });
}

function folderRow(s: Shell, app: App, f: Folder, row: string, open: () => void): HTMLElement {
  const el = h("div", { class: "mu-song art mu-folder", "data-row": row, role: "button", "aria-label": `Folder ${f.title}` },
    h("div", { class: "mu-n" }), h("div", { class: "mu-song-art" }, glyph("folder")),
    h("div", { class: "mu-song-names" }, h("b", { text: f.title }), f.sub ? h("span", { text: f.sub }) : null),
    h("div", { class: "mu-more", "data-more": "", role: "button", "aria-label": "More" }, glyph("more")), glyph("into", "mu-into"));
  const go = (how: "play" | "shuffle" | "next" | "add") => (): void => take(app, s, f.ref, how);
  s.act(el, { title: f.title, ok: open, play: go("play"), menu: () => [["Open", open], ["Play", go("play")], ["Shuffle", go("shuffle")], ["Play next", go("next")], ["Add to queue", go("add")]] as MenuRow[] });
  return el;
}

/** [level] as a list: its folders, then its songs, which play like an album's from the one chosen. */
function listing(s: Shell, app: App, level: Level, trail: Folder[], from: MusicRef | undefined): Windowed {
  const n = level.folders.length, mobile = (): boolean => BROWSER_BUILD && isMobile();
  return new Windowed(s, `mu-songs${level.songs.length ? "" : " no-songs"}`, (w) => ({ cols: 1, w, h: mobile() ? 56 : 68, gapX: 0, gapY: songGap(mobile()) }), (i, row) => (i < n
    ? folderRow(s, app, level.folders[i], row, () => app.push(folderPage(app, trail.concat(level.folders[i]))))
    : songRow(s, app, level.songs[i - n], { row, n: String(i - n + 1), art: true, album: true, play: () => music(app).player.play(level.songs, i - n, undefined, from) })), "file");
}

const count = (n: number, one: string): string => `${thousands(n)} ${one}${n === 1 ? "" : "s"}`;
function facts(l: Level): string {
  const ms = l.songs.reduce((n, t: Track) => n + t.durationMs, 0), bits: string[] = [];
  if (l.folders.length) bits.push(count(l.folders.length, "folder"));
  if (l.songs.length) bits.push(count(l.songs.length, "song"));
  if (ms) bits.push(longTime(ms));
  if (l.cut) bits.push(`only the first ${thousands(MAX_ENTRIES)} are shown`);
  return bits.join(" · ");
}

/**
 * What is in [trail]'s last folder (none: the first level, which is the music libraries or, when there
 * is only one, what is in it), into [body]. [ready]: the page still wants it. Resolves with the first thing in the list.
 */
export async function showFolder(app: App, s: Shell, body: HTMLElement, trail: Folder[], ready: () => boolean, again: () => void): Promise<HTMLElement | null> {
  const m = music(app);
  const button = (text: string, ok: () => void): HTMLElement => s.act(h("div", { class: "lumen-btn", "data-row": "go", role: "button" }, h("span", { text })), { ok });
  const say = (text: string, b?: HTMLElement): HTMLElement | null => { clear(body); body.appendChild(h("div", { class: "mu-empty" }, h("div", { text }), b || null)); return b || null; };
  const reading = (n: number, total: number): void => { if (ready()) say(total > n ? `Reading ${thousands(n)} of ${thousands(total)}…` : `Reading ${thousands(n)}…`); };
  let here = trail[trail.length - 1] as Folder | undefined;
  try {
    let level: Level;
    if (here) { const source = m.source(here.ref); if (!source) throw new Error("gone"); level = await readFolder(source, here.ref, reading); }
    else {
      const all = folderSources(app);
      let failure: unknown = null;
      const roots = rootsOf(await Promise.all(all.map(async (x) => ({ kind: x.kind, name: x.name, libs: await (x.folders as NonNullable<typeof x.folders>).roots().catch((e): null => { failure = e; return null; }) }))));
      if (!roots.length && failure) throw failure;
      if (roots.length === 1) { here = roots[0]; level = await readFolder(m.source(here.ref) || all[0], here.ref, reading); } else level = { folders: roots, songs: [] };
    }
    if (!ready()) return null;
    if (!level.folders.length && !level.songs.length) return say(here ? "This folder is empty." : "No music library here.", trail.length ? button("Go back", () => app.pop()) : undefined);
    clear(body);
    if (here) {
      const ref = here.ref;
      body.appendChild(h("div", { class: "mu-favs mu-folder-top" }, h("div", { class: "mu-favs-text" }, h("span", { text: facts(level) })),
        h("div", { class: "mu-head-go" }, s.start("go", () => m.player.isFrom([ref]), () => take(app, s, ref, "play", level)),
          s.act(h("div", { class: "lumen-btn", "data-row": "go", role: "button" }, glyph("shuffle"), h("span", { text: "Shuffle" })), { ok: () => take(app, s, ref, "shuffle", level) }))));
    }
    const w = listing(s, app, level, trail, here && here.ref);
    body.appendChild(w.el);
    w.setCount(level.folders.length + level.songs.length);
    s.mark();
    return w.at(0);
  } catch (e) {
    return ready() ? say(failWords(e), button("Try again", again)) : null;
  }
}

/** The page of [trail]'s last folder. Back is the one above, as it was left. */
export function folderPage(app: App, trail: Folder[]): Screen {
  if (musicBlocked()) return kidsBlockedScreen(app);
  const here = trail[trail.length - 1], body = h("div", { class: "mu-page-body" });
  const path = h("div", { class: "mu-path" });
  pathParts(trail.map((f) => f.title)).forEach((p, i, all) => {
    if (i) path.appendChild(h("i", { text: "/" }));
    // the mouse's short way up; the remote has Back
    const up = p.depth === undefined ? 0 : trail.length - p.depth;
    path.appendChild(h("span", { class: i === all.length - 1 ? "here" : up ? "up" : "", text: p.title, ...(up ? { onclick: () => { for (let n = 0; n < up && app.depth > 1; n++) app.pop(); } } : {}) }));
  });
  let first: HTMLElement | null = null, gen = 0;
  const s = makeShell(app, "mu-page mu-folders", "page", { enter(fresh) { if (fresh) load(); }, start: () => first });
  s.scroller.appendChild(h("div", { class: "mu-in" }, path, h("h1", { class: `mu-folder-name${here.title.length > 34 ? " long" : ""}`, text: here.title }), body));
  function load(): void {
    const mine = ++gen, late = setTimeout(() => { if (mine === gen && !body.firstChild) body.appendChild(h("div", { class: "spinner mu-wait" })); }, 400);
    clear(body);
    s.lists.length = 0;
    void showFolder(app, s, body, trail, () => mine === gen && s.alive(), load).then((f) => {
      clearTimeout(late);
      if (mine !== gen || !s.alive()) return;
      first = f;
      const now = music(app).player.track;
      s.glow(now ? now.art : undefined);
      if (f && app.top === s.screen && !(s.focus.element && s.el.contains(s.focus.element))) s.focus.set(f);
    });
  }
  s.screen.tabName = here.title;
  if (BROWSER_OR_TEST) s.screen.route = formatRoute({ name: "music-folder", kind: here.ref.kind, trail: trail.map((f) => ({ id: f.ref.id, title: f.title })) });
  return s.screen;
}
