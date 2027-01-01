/**
 * TVs: what plays, at the top of the Music page (For you): the cover with the names and how far it is (OK opens Now
 * playing), previous / play / next under it, and beside it the line of the lyrics being sung. While it is on screen
 * it stands in for the mini player (bar.ts asks [NowRow.stand]). When it is there and what it says: nowRowRule.ts.
 * Work is only done when something changes: a line of the lyrics, a second of the song.
 */
import type { App } from "../app";
import { h } from "../ui/dom";
import { showPlaying } from "../ui/playPause";
import { calm, type Spot } from "./arrive";
import { musicBar, songLine } from "./bar";
import { lineAt, untilNext, type Lyrics } from "./lyrics";
import { byline, clock } from "./model";
import { cover, setCover, setGlyph, toggleIcon, type Glyph } from "./parts";
import { nextAt } from "./queue";
import { rowAsks, rowCount, rowLine, rowOnScreen, rowShows, rowWords, staysStill } from "./nowRowRule";
import { clipped, rollText } from "./roll";
import type { Shell } from "./shell";
import { music } from "./store";
import { coverTint } from "./tint";
import { nowPlayingScreen } from "./nowPlaying";
import { lyricsOf } from "./words";

const ART = 240;
const LINE_MS = 400; // music.css mu-say-out

export interface NowRow {
  el: HTMLElement;
  /** It comes or goes as the song and the view ask for; true = it is on screen, in the mini player's stead. */
  stand(): boolean;
  /** As of the last [stand]. */
  readonly here: boolean;
  /** It has the focus. */
  readonly held: boolean;
  /** Give it the focus: its first stop, or play. */
  take(play?: boolean): void;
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
  const title = h("div", { class: "mu-now-title" }), by = h("div", { class: "mu-now-by" });
  const done = h("i"), at = h("span"), all = h("span"), where = h("span", { class: "mu-now-where" });
  const line = songLine(app, (v) => { done.style.transform = `scaleX(${v.toFixed(4)})`; });
  const text = h("div", { class: "mu-now-text" }, clipped(title), clipped(by), h("div", { class: "mu-now-run" }, h("div", { class: "mu-now-thin" }, done), h("div", { class: "mu-now-time" }, at, " / ", all)));
  const says = h("div", { class: "mu-now-says", "aria-hidden": "true" });
  const info = s.act(h("div", { class: "mu-now-info", "data-row": "now", "data-do": "open", role: "button" }, art, text, says), { ok: () => app.push(nowPlayingScreen(app)), play: () => p.toggle() });
  const btn = (name: string, g: Glyph, label: string, ok: () => void, cls = ""): HTMLElement => {
    const b = h("div", { class: `mu-btn ${cls}`.trim(), "data-row": "now-k", "data-into": "1", "data-do": name, role: "button", "aria-label": label });
    if (name === "toggle") b.appendChild(toggleIcon(p.on)); else setGlyph(b, g);
    return s.act(b, { ok, play: () => p.toggle() });
  };
  const play = btn("toggle", "play", "Play", () => p.toggle(), "main");
  const card = h("div", { class: "mu-now-card" }, info, h("div", { class: "mu-now-keys" }, btn("prev", "prev", "Previous", () => p.prev()), play, btn("next", "next", "Next", () => p.next())));
  const head = h("div", { class: "mu-now-head" }, h("h2", { class: "mu-h2", text: "Now playing" }), where);
  // (empty while there is no song: what isn't in the page is no stop either)
  const el = h("div", { class: "mu-now off" });
  const tint = coverTint(card);
  let there = false, here = false, stale = false, away = false, named = -1;
  // (into the buttons it is always play first)
  s.focus.remember("now-k", 1);

  // ── the line being sung ──
  let words: Lyrics | null = null, asked = -1, on = -1, said: HTMLElement | null = null;
  let timer: ReturnType<typeof setTimeout> | undefined;
  function say(t: string, glide: boolean): void {
    const was = said;
    said = t ? h("div", { class: `mu-say${glide ? " in" : ""}` }, h("span", { text: t })) : null;
    if (said) says.appendChild(said);
    if (!was) return;
    const gone = (): void => { if (was.parentNode) was.parentNode.removeChild(was); };
    if (!glide) { gone(); return; }
    was.className = "mu-say out";
    setTimeout(gone, LINE_MS);
  }
  function follow(glide: boolean): void {
    if (timer) clearTimeout(timer);
    timer = undefined;
    if (!here || !el.isConnected) return;
    const ms = p.positionMs, i = words ? lineAt(words, ms) : -1;
    if (i !== on) { on = i; say(rowLine(words, ms), glide); }
    const wait = words && p.state === "playing" ? untilNext(words, ms) : null;
    if (wait !== null) timer = setTimeout(() => follow(true), wait + 15);
  }
  function look(): void {
    const e = p.queue.entries[p.queue.at];
    if (!e) return;
    if (asked !== e.id && asked !== -1) { words = null; asked = -1; on = -1; say("", here); }
    if (!rowAsks({ row: here, asked: asked === e.id })) return;
    asked = e.id;
    const got = (l: Lyrics | null): void => { if (asked !== e.id) return; words = l; follow(true); };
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
    const under = p.state === "failed" ? "This song can't be played" : [byline(t), t.album.trim()].filter((x) => x).join(" · ");
    setCover(art, t.art, ART, false, false, way);
    rollText(title, t.title, way);
    rollText(by, under, way);
    text.classList.toggle("solo", !under);
    el.classList.toggle("failed", p.state === "failed");
    where.textContent = rowWords({ at: q.at, count: rowCount({ loaded: q.entries.length, endless: !!q.feed }), next: next === null || next === q.at ? "" : q.entries[next].track.title });
    info.setAttribute("aria-label", `Now playing: ${[t.title, under].filter((x) => x).join(", ")}`);
    showPlaying(play.firstChild as HTMLElement, p.on);
    play.setAttribute("aria-label", p.on ? "Pause" : "Play");
    play.classList.toggle("busy", p.state === "loading");
    tint(t.art);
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
      follow(false);
      return here;
    },
    get here() { return here && el.isConnected; },
    get held() { const f = s.focus.element; return there && !!f && el.contains(f); },
    take(key = false) { s.focus.set(key ? play : info); },
    spot() { const r = art.getBoundingClientRect(); return me.here && r.width ? { x: r.left + r.width / 2, y: r.top + r.height / 2, w: r.width } : null; },
    lend(away) { el.classList.toggle("lent", away); },
    picture: () => art.querySelector(".mu-art.in"),
    destroy() { if (timer) clearTimeout(timer); off(); box.removeEventListener("scroll", scrolled); },
  };
  const off = p.listen((e) => {
    if (e === "volume") return;
    if (app.top !== s.screen) { stale = away = true; return; } // (Now playing may be over it: it is right again before that goes)
    if (!there) return;
    if (e === "time") { if (here) time(); return; }
    if (e === "seek") { follow(true); return; }
    sync(here);
    look();
    follow(true);
  });
  return me;
}
