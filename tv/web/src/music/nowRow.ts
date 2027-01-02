/**
 * TVs: what plays, at the top of the Music page (For you): one card, and one button: OK opens Now playing. In the
 * cover's own colour, the cover melting into it; large on it the line of the lyrics being sung, the coming one
 * small under it (songs without: their title), below the names and how far it is. While it is on screen it stands
 * in for the mini player (bar.ts asks [NowRow.stand]). When it is there and what it says: nowRowRule.ts.
 * Work is only done when something changes: a line of the lyrics, a second of the song.
 */
import type { App } from "../app";
import { h } from "../ui/dom";
import { cardTone } from "../screens/ambientColor";
import { calm, type Spot } from "./arrive";
import { musicBar, songLine } from "./bar";
import { rgbOf } from "./contrast";
import { lineAt, untilNext, type Lyrics } from "./lyrics";
import { byline, clock } from "./model";
import { artSrc, cover, glyph, setCover } from "./parts";
import { nextAt } from "./queue";
import { rowAsks, rowCount, rowLarge, rowLines, rowMoves, rowOnScreen, rowShows, rowWords, staysStill, type Large } from "./nowRowRule";
import { clipped, rollText } from "./roll";
import type { Shell } from "./shell";
import { music } from "./store";
import { nowPlayingScreen } from "./nowPlaying";
import { lyricsOf } from "./words";

const ART = 480;
const LINE_MS = 500; // music.css .mu-say, and a little
/** So long before a change the lines get their layers. */
const LEAD_MS = 300;
const WAIT_MS = 700;
/** From this height a line is two. */
const TWO = 96;

/** A line of the lyrics on the card; [tall]: of two lines, once measured. */
interface Said { el: HTMLElement; text: string; tall?: boolean }

export interface NowRow {
  el: HTMLElement;
  /** It comes or goes as the song and the view ask for; true = it is on screen, in the mini player's stead. */
  stand(): boolean;
  /** As of the last [stand]. */
  readonly here: boolean;
  /** It has the focus. */
  readonly held: boolean;
  /** Give it the focus. */
  take(): void;
  /** Its cover, for Now playing that comes out of it (arrive.ts). */
  spot(): Spot | null;
  lend(away: boolean): void;
  picture(): Element | null;
  destroy(): void;
}

/** [body]: what is under it on the page; [forYou]: that view is open; [chip]: what has the focus when the row goes with it. */
export function nowRow(app: App, s: Shell, body: HTMLElement, forYou: () => boolean, chip: () => HTMLElement): NowRow {
  const p = music(app).player, box = s.scroller;
  const art = cover("mu-now-art", undefined, ART);
  const names = (cls: string) => { const title = h("div", { class: "mu-now-title" }), by = h("div", { class: "mu-now-by" }); return { title, by, el: h("div", { class: cls }, clipped(title), clipped(by)) }; };
  // (the names stand large while there are no words to follow, else small at the foot: they only fade from one to the other)
  const big = names("mu-now-names large"), small = names("mu-now-names");
  const done = h("i"), at = h("span"), all = h("span"), where = h("span", { class: "mu-now-where" });
  const line = songLine(app, (v) => { done.style.transform = `scaleX(${v.toFixed(4)})`; });
  const run = h("div", { class: "mu-now-run" }, h("div", { class: "mu-now-thin" }, done), h("div", { class: "mu-now-time" }, at, glyph("pause", "mu-now-paused"), all));
  const says = h("div", { class: "mu-now-says", "aria-hidden": "true" });
  const card = s.act(h("div", { class: "mu-now-card words", "data-row": "now", "data-do": "open", role: "button" }, art, big.el, says, small.el, run), { ok: () => app.push(nowPlayingScreen(app)), play: () => p.toggle() });
  const head = h("div", { class: "mu-now-head" }, h("h2", { class: "mu-h2", text: "Now playing" }), where);
  // (empty while there is no song: what isn't in the page is no stop either)
  const el = h("div", { class: "mu-now off" });
  let there = false, here = false, stale = false, away = false, named = -1;

  // ── the cover's colour ──
  let toned = "-", tone = "36, 40, 48", shade: HTMLElement | null = null;
  function toneOf(pic: string | undefined): void {
    if (toned === (pic || "")) return;
    const key = toned = pic || "";
    void cardTone(artSrc(pic, ART)).then((hex) => {
      if (toned !== key) return;
      // the new one is under the old one, which fades
      const was = shade;
      tone = rgbOf(hex).join(", ");
      shade = h("i", { class: "mu-now-shade", style: `--tone:${tone}` });
      card.insertBefore(shade, was || art.nextSibling);
      card.style.backgroundColor = hex;
      if (!was) return;
      was.classList.add("off");
      setTimeout(() => { if (was.parentNode) was.parentNode.removeChild(was); }, 700);
    });
  }

  // ── the words ──
  let words: Lyrics | null = null, asked = -1, on = -2, large: Large = "words", known: boolean | null = null;
  let timer: ReturnType<typeof setTimeout> | undefined, late: ReturnType<typeof setTimeout> | undefined;
  /** The lines that stand and move together; another song's, or another place's, fade in over them. */
  let group: HTMLElement | null = null;
  /** The large one, the small one, and the one after that: it waits unseen, so that a change makes and measures nothing. */
  let now: Said | null = null, next: Said | null = null, soon: Said | null = null;
  let gone: HTMLElement[] = [], tidy: ReturnType<typeof setTimeout> | undefined, lead: ReturnType<typeof setTimeout> | undefined;
  const made = (text: string, cls: string): Said => { const el = h("div", { class: `mu-say ${cls}` }, h("span", { text })); (group as HTMLElement).appendChild(el); return { el, text }; };
  const drop = (el: HTMLElement): void => { if (el.parentNode) el.parentNode.removeChild(el); };
  const tall = (l: Said): boolean => (l.tall === undefined ? (l.tall = l.el.offsetHeight > TWO) : l.tall);
  /** What comes small under a line of two: nothing, there is no room. It waits there unseen. */
  const under = (l: Said): string => `mu-say ${tall(l) ? "wait" : "next"}`;
  /** How long until the line changes, if it does. */
  const left = (): number | null => (words && on > -2 && p.state === "playing" ? untilNext(words, p.positionMs) : null);
  /** Each line in a layer of its own, painted before they move; only around a change. */
  const layers = (yes: boolean): void => { if (group) group.classList.toggle("go", yes); };
  /** After a change: first what has left goes, then, in a frame of its own, the line after the next gets ready. */
  function rest(): void {
    if (tidy) clearTimeout(tidy);
    tidy = setTimeout(() => {
      gone.forEach(drop);
      gone = [];
      const ms = left();
      if (ms === null || ms > LEAD_MS) layers(false);
      tidy = setTimeout(() => {
        const l = words && words.lines[on + 1];
        if (!l || !group || !next || soon || calm()) return;
        const text = rowLines(words, l.at)[1];
        if (text) tall(soon = made(text, "soon"));
        tall(next);
      }, 80);
    }, LINE_MS);
  }
  function fade([a, b]: [string, string]): void {
    const was = group;
    if (was) { was.classList.add("off"); setTimeout(() => drop(was), 300); }
    group = now = next = soon = null;
    gone = [];
    if (!a) return;
    says.appendChild(group = h("div", { class: "mu-says" }));
    now = made(a, "now");
    if (b) next = made(b, under(now).slice(7));
    rest();
  }
  function grow([, b]: [string, string]): void {
    if (!now || !next) return;
    const was = now;
    layers(true);
    gone.push(was.el);
    now = next;
    next = soon;
    soon = null;
    if (next && next.text !== b) { drop(next.el); next = null; }
    // (lines too quick to get one ready: made now; measuring it also settles where it comes from)
    if (b && !next) tall(next = made(b, "soon"));
    const cls = under(now);
    was.el.className = "mu-say out";
    now.el.className = "mu-say now";
    if (next) next.el.className = cls;
    rest();
  }
  /** [jumped]: by a seek. */
  function follow(jumped: boolean): void {
    if (timer) clearTimeout(timer);
    if (lead) clearTimeout(lead);
    timer = lead = undefined;
    if (!here || !el.isConnected) return;
    const ms = p.positionMs, i = words && words.timed ? lineAt(words, ms) : -2;
    const how = i < -1 || on < -1 ? (i === on ? "still" : "fade") : rowMoves({ was: on, now: i, jumped });
    on = i;
    if (how === "grow" && !calm()) grow(rowLines(words, ms)); else if (how !== "still") fade(rowLines(words, ms));
    const wait = i > -2 && words && p.state === "playing" ? untilNext(words, ms) : null;
    if (wait === null) return;
    timer = setTimeout(() => follow(false), wait + 15);
    if (!calm()) lead = setTimeout(() => layers(true), Math.max(0, wait - LEAD_MS));
  }
  function settle(waited: boolean): void {
    const to = rowLarge({ timed: known, was: large, waited });
    if (to === large) return;
    large = to;
    card.classList.toggle("words", to === "words");
  }
  function look(): void {
    const e = p.queue.entries[p.queue.at];
    if (!e) return;
    if (asked !== e.id && asked !== -1) { words = known = null; asked = -1; follow(true); }
    if (!rowAsks({ row: here, asked: asked === e.id })) return;
    asked = e.id;
    if (late) clearTimeout(late);
    late = setTimeout(() => { if (asked === e.id) settle(true); }, WAIT_MS);
    const got = (l: Lyrics | null): void => { if (asked !== e.id) return; words = l; known = !!l && l.timed; settle(false); follow(true); };
    void lyricsOf(app, e.track).then(got, () => got(null));
  }

  // ── what it shows ──
  function time(): void {
    const d = p.durationMs, a = clock(Math.min(p.positionMs, d || Infinity)), b = clock(d);
    if (at.textContent !== a) at.textContent = a;
    if (all.textContent !== b) all.textContent = b;
    line.sync();
  }
  /** [roll]: another song's names and cover come in as everywhere. */
  function sync(roll: boolean): void {
    const q = p.queue, e = q.entries[q.at];
    if (!e) return;
    const t = e.track, way = roll && named !== e.id ? p.way : 0, next = nextAt(q, false);
    named = e.id;
    stale = false;
    const sub = p.state === "failed" ? "This song can't be played" : [byline(t), t.album.trim()].filter((x) => x).join(" · ");
    setCover(art, t.art, ART, false, false, way);
    for (const n of [big, small]) { rollText(n.title, t.title, way); rollText(n.by, sub, way); n.el.classList.toggle("solo", !sub); }
    el.classList.toggle("failed", p.state === "failed");
    el.classList.toggle("paused", p.state === "paused");
    where.textContent = rowWords({ at: q.at, count: rowCount({ loaded: q.entries.length, endless: !!q.feed }), next: next === null || next === q.at ? "" : q.entries[next].track.title });
    card.setAttribute("aria-label", `Now playing: ${[t.title, sub, p.state === "paused" ? "paused" : ""].filter((x) => x).join(", ")}`);
    toneOf(t.art);
    time();
  }

  // ── where it is ──
  let top = 0, height = 0, view = 0;
  const seen = (): boolean => there && rowOnScreen({ top, height, scroll: box.scrollTop, view });
  function put(want: boolean): void {
    const f = s.focus.element, was = body.offsetTop, y = box.scrollTop, had = !!f && el.contains(f);
    there = want;
    if (want) { sync(false); el.appendChild(head); el.appendChild(card); } else { el.removeChild(head); el.removeChild(card); }
    el.classList.toggle("off", !want);
    el.classList.toggle("fresh", want && !!body.firstChild);
    const by2 = body.offsetTop - was;
    if (staysStill({ below: !!f && body.contains(f), scrolled: y > 0, seen: !away })) box.scrollTop = y + by2;
    else if (away && f && !had) s.focus.set(f); // (into view)
    else if (by2 && !calm() && typeof body.animate === "function") body.animate([{ transform: `translateY(${-by2}px)` }, { transform: "none" }], { duration: 380, easing: "cubic-bezier(.2, .8, .2, 1)" });
    if (had) s.focus.set(chip());
  }
  const scrolled = (): void => { if (there && el.isConnected && seen() !== here) { const b = musicBar(app); if (b) b.place(); else me.stand(); } };
  box.addEventListener("scroll", scrolled, { passive: true });

  const me: NowRow = {
    el,
    stand() {
      if (!el.isConnected) return false;
      const want = rowShows({ tv: true, forYou: forYou(), song: p.queue.at >= 0 });
      if (want !== there) put(want); else if (there && stale) sync(false);
      if (there) { top = 0; for (let n: HTMLElement | null = el; n && n !== box; n = n.offsetParent as HTMLElement | null) top += n.offsetTop; height = el.offsetHeight; view = box.clientHeight; }
      away = false;
      here = seen();
      if (there) look();
      follow(true);
      return here;
    },
    get here() { return here && el.isConnected; },
    get held() { const f = s.focus.element; return there && !!f && el.contains(f); },
    take() { s.focus.set(card); },
    spot() {
      const r = art.getBoundingClientRect(), k = r.width / 470; // (music.css: 470 x 288, its corners 26)
      if (!me.here || !r.width) return null;
      // (the focus ring, 4 px inside the card's edge, stays in sight)
      return { x: r.left + r.width / 2, y: r.top + r.height / 2, w: r.width, cut: { top: (r.width - r.height) / 2 + 4 * k, side: 4 * k, radius: 22 * k, tone } };
    },
    lend(away) { el.classList.toggle("lent", away); },
    picture: () => art.querySelector(".mu-art.in"),
    destroy() { if (timer) clearTimeout(timer); if (late) clearTimeout(late); if (lead) clearTimeout(lead); if (tidy) clearTimeout(tidy); off(); box.removeEventListener("scroll", scrolled); },
  };
  const off = p.listen((e) => {
    if (e === "volume") return;
    if (app.top !== s.screen) { stale = away = true; return; } // (Now playing may be over it: it is right again before that goes)
    if (!there) return;
    if (e === "time") { if (here) time(); return; }
    if (e === "seek") { follow(true); return; }
    sync(here);
    look();
    follow(false);
  });
  return me;
}
