/**
 * Phones: Now playing's cover as one of a row. A finger turns it away like a record's edge (disc) as its neighbour comes round; past the
 * rule's distance, or with a flick (swipes.ts), the neighbour becomes the cover and its song plays. The pictures
 * only change their roles, so what came in is what stays: nothing rolls, nothing loads again. Not phones: one cover.
 */
import { calm } from "./arrive";
import { finger } from "./finger";
import type { Track } from "./model";
import { cover, setCover } from "./parts";
import type { MusicPlayer } from "./player";
import { atEdge, coverTo, disc, neighbour, pulled } from "./swipes";

const PX = 960;
const GAP = 24;
const SETTLE_MS = 380;
/** Songs skipped past load no neighbours. */
const QUIET_MS = 400;

export interface Deck {
  /** The playing song's cover. */
  readonly cur: HTMLElement;
  /** Another song, or none; [way]: where the change went (setCover). */
  show(t: Track | null, way: number): void;
  /** The queue changed. */
  queue(): void;
  destroy(): void;
}

/** [row]: what the cover lies in, [first] the cover. */
export function coverDeck(p: MusicPlayer, row: HTMLElement, first: HTMLElement, phone: () => boolean): Deck {
  let cur = first;
  const near: Record<1 | -1, HTMLElement | null> = { 1: null, [-1]: null };
  let x = 0, from = 0, width = 0, step = 0, framed = false;
  let raf = 0, quiet: ReturnType<typeof setTimeout> | undefined;
  let song = -1, landing = -1, moving = false;
  const now = (): number => { const e = p.queue.entries[p.queue.at]; return e ? e.id : -1; };

  function drop(d: 1 | -1): void { const e = near[d]; if (e && e.parentNode) e.parentNode.removeChild(e); near[d] = null; }
  /** The neighbours there are, beside the cover. */
  function fill(): void {
    for (const d of [1, -1] as const) {
      const i = phone() ? neighbour(p.queue, d) : null;
      if (i === null) { drop(d); continue; }
      const t = p.queue.entries[i].track;
      let e = near[d];
      if (!e) {
        e = near[d] = cover("np-art np-near", t.art, PX);
        e.setAttribute("aria-hidden", "true");
        row.insertBefore(e, row.firstChild);
      } else setCover(e, t.art, PX);
      e.style.left = `${cur.offsetLeft}px`;
      e.style.top = `${cur.offsetTop}px`;
    }
  }
  function later(): void { if (quiet) clearTimeout(quiet); quiet = phone() ? setTimeout(() => { if (row.isConnected) fill(); }, QUIET_MS) : undefined; }

  function put(e: HTMLElement | null, at: number): void {
    if (!e) return;
    // (on its side the names stand beside the cover: a shorter way)
    const lie = disc(at / step), reach = framed ? step * 0.6 : step;
    e.style.setProperty("--sx", `${Math.round(lie.x * reach * 10) / 10}px`);
    e.style.setProperty("--sy", `${(lie.y * reach).toFixed(1)}px`);
    e.style.setProperty("--sr", `${lie.turn.toFixed(2)}deg`);
    e.style.setProperty("--ss", lie.scale.toFixed(4));
    e.style.opacity = lie.alpha.toFixed(3);
  }
  function draw(): void { put(cur, x); put(near[1], x + step); put(near[-1], x - step); }
  function rest(): void {
    if (raf) cancelAnimationFrame(raf);
    raf = 0; x = 0; moving = false;
    row.classList.remove("np-moving");
    for (const e of [cur, near[1], near[-1]]) if (e) { for (const v of ["--sx", "--sy", "--sr", "--ss"]) e.style.removeProperty(v); e.style.opacity = ""; }
  }
  function settle(): void {
    if (raf) cancelAnimationFrame(raf);
    const x0 = x, t0 = Date.now();
    const frame = (): void => {
      const t = Math.min(1, (Date.now() - t0) / SETTLE_MS);
      x = x0 * Math.pow(1 - t, 3);
      if (t >= 1) { rest(); return; }
      draw();
      raf = requestAnimationFrame(frame);
    };
    raf = requestAnimationFrame(frame);
  }
  /** The neighbour on side [d] is the cover now, where it just is. */
  function turn(d: 1 | -1): void {
    const to = near[d];
    if (!to) return;
    drop(d === 1 ? -1 : 1);
    near[d === 1 ? -1 : 1] = cur;
    near[d] = null;
    to.style.left = to.style.top = "";
    to.classList.remove("np-near");
    to.removeAttribute("aria-hidden");
    cur.classList.add("np-near");
    cur.setAttribute("aria-hidden", "true");
    cur = to;
    x += d * step;
    fill();
    draw();
  }

  /** On their way, a finger may come down in the gap between two covers. */
  const between = (y: number): boolean => { const r = cur.getBoundingClientRect(); return y > r.top && y < r.bottom; };
  const touch = finger(row, {
    down: (e) => phone() && (!!(e.target as Element).closest(".np-art") || moving && between(e.clientY)) && !atEdge(e.clientX, window.innerWidth) && !!p.track,
    begin(way, dx) {
      if (way !== "x") return false;
      fill();
      if (calm()) return true;
      if (raf) cancelAnimationFrame(raf);
      raf = 0;
      width = cur.offsetWidth;
      framed = window.innerWidth > window.innerHeight;
      step = framed ? width : width + Math.max(GAP, (window.innerWidth - width) / 2);
      from = x - dx;
      moving = true;
      cur.classList.remove("mu-swap"); // the finger has it now
      row.classList.add("np-moving");
      return true;
    },
    move(dx) { if (moving) { x = pulled(Math.max(-step, Math.min(step, from + dx)), width, !!near[1], !!near[-1]); draw(); } },
    end(dx, _, speed, __, off) {
      const to = off ? 0 : coverTo(dx, speed, cur.offsetWidth, !!near[1], !!near[-1]), i = to ? neighbour(p.queue, to) : null;
      // (the song changes on its way through [show])
      if (to && i !== null) { landing = p.queue.entries[i].id; p.jump(i, to); landing = -1; }
      if (moving) settle();
    },
  });

  return {
    get cur() { return cur; },
    show(t, way) {
      const id = now(), d = way < 0 ? -1 : 1;
      if (id !== song) {
        song = id;
        if (moving && landing === id && landing >= 0) turn(d); else touch.drop();
        later();
      }
      if (t) setCover(cur, t.art, PX, false, false, way);
    },
    queue() { if (moving || near[1] || near[-1]) fill(); },
    destroy() { if (quiet) clearTimeout(quiet); touch.drop(); rest(); },
  };
}
