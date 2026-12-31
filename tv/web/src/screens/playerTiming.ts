/**
 * Subtitles → Timing (Android SubtitleTimingPanel / PhoneSubtitleTiming): the small glass control at
 * the bottom of the player — − / + around the offset, Reset — with no scrim: the film plays on and
 * the subtitle, lifted just above it, shows each change at once. Remote: ← / → shift (hold: faster),
 * ↓ Reset, OK done, Back to the track sheet. Mouse / touch: the buttons, held to go faster; a click
 * beside it closes it. Styles: styles/player-timing.css.
 */
import type { Action } from "../platform";
import { clampOffset, HOLD_DELAY_MS, HOLD_EVERY_MS, offsetDirection, offsetLabel, STEP_MS, TimingHold, TIMING_TEXT } from "../subtitleTiming";
import { h, icon } from "../ui/dom";

export const TIMING_GLYPH = {
  clock: '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12L15 14"/></g>',
  minus: '<path d="M5 12H19" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"/>',
  plus: '<path d="M5 12H19M12 5V19" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"/>',
};

export interface TimingHost {
  /** The subtitle's offset (ms, + = later). */
  offset(): number;
  setOffset(ms: number): void;
  /** Why the subtitle on screen can't be shifted (null: it can); undefined: subtitles are off. */
  blocked(): string | null | undefined;
  /** The control opened / closed (the OSD makes room, the subtitles rise above it). */
  showing(on: boolean): void;
}

/** The track sheet's "Timing" row (null: subtitles are off). */
export function timingSheetRow(host: TimingHost): HTMLElement | null {
  const why = host.blocked();
  if (why === undefined) return null;
  return h("div", { class: `sheet-row${why === null ? "" : " off"}`, "data-row": "sub-timing" },
    h("span", { class: "sr-glyph" }, icon(TIMING_GLYPH.clock, "sr-search-glyph")),
    h("span", { class: "sr-label", text: TIMING_TEXT.row }),
    h("span", { class: "sr-tag", text: `  ${why ?? offsetLabel(host.offset())}` }));
}

export interface TimingControl {
  el: HTMLElement;
  /** A remote key: "done" (close everything), "back" (to the track sheet), or handled. */
  action(a: Action, repeat: boolean): "done" | "back" | null;
  /** A click: false = beside the control. */
  click(t: Element): boolean;
  hover(t: Element | null): void;
  destroy(): void;
}

export function timingControl(host: TimingHost): TimingControl {
  const button = (cls: string, g: string, label: string) => h("div", { class: `st-btn ${cls}`, role: "button", "aria-label": label }, icon(g, "st-glyph"));
  const minus = button("minus", TIMING_GLYPH.minus, "Subtitles earlier");
  const plus = button("plus", TIMING_GLYPH.plus, "Subtitles later");
  const num = h("span", { class: "st-num" });
  const dir = h("span", { class: "st-dir" });
  const stepper = h("div", { class: "st-stepper" }, minus, h("div", { class: "st-value" }, num, dir), plus);
  const reset = h("div", { class: "sheet-row st-reset", role: "button" }, h("span", { class: "sr-label", text: TIMING_TEXT.reset }));
  const el = h("div", { class: "timing-panel" }, h("div", { class: "tp-label", text: TIMING_TEXT.title }), stepper, reset);
  let row = 0; // 0 = the stepper, 1 = Reset
  const hold = new TimingHold();
  let litTimer: ReturnType<typeof setTimeout> | undefined;

  function paint(): void {
    const ms = host.offset();
    num.textContent = offsetLabel(ms);
    const d = offsetDirection(ms);
    dir.textContent = d ? `  ${d}` : "";
    el.classList.toggle("zero", ms === 0);
    stepper.classList.toggle("focused", row === 0);
    reset.classList.toggle("focused", row === 1);
  }
  function shift(by: number): void {
    if (!by) return;
    host.setOffset(clampOffset(host.offset() + by));
    minus.classList.toggle("lit", by < 0);
    plus.classList.toggle("lit", by > 0);
    if (litTimer) clearTimeout(litTimer);
    litTimer = setTimeout(() => { minus.classList.remove("lit"); plus.classList.remove("lit"); }, 180);
    paint();
  }

  // ── mouse / touch: a step as the button goes down, more while it is held ─────────────────
  let ticks: ReturnType<typeof setTimeout> | undefined;
  let pressedAt = 0;
  function release(): void { if (ticks) { clearTimeout(ticks); ticks = undefined; } }
  function press(sign: number): void {
    release();
    row = 0;
    pressedAt = Date.now();
    shift(sign * hold.step(false, pressedAt));
    const tick = () => { shift(sign * hold.step(true, Date.now())); ticks = setTimeout(tick, HOLD_EVERY_MS); };
    ticks = setTimeout(tick, HOLD_DELAY_MS);
  }
  const down = (sign: number) => (e: Event) => { if (!(e as MouseEvent).button) press(sign); };
  minus.addEventListener("pointerdown", down(-1));
  plus.addEventListener("pointerdown", down(1));
  for (const b of [minus, plus]) b.addEventListener("pointerleave", release);
  // (the finger / button can come up anywhere)
  const ups = ["pointerup", "pointercancel", "blur"];
  ups.forEach((n) => window.addEventListener(n, release));

  paint();
  host.showing(true);
  return {
    el,
    action(a, repeat) {
      if (a === "back") return "back";
      if (a === "ok") {
        if (repeat) return null;
        if (row === 0) return "done";
        host.setOffset(0);
      } else if ((a === "left" || a === "right") && row === 0) { shift((a === "left" ? -1 : 1) * hold.step(repeat, Date.now())); return null; }
      else if (a === "up") row = 0;
      else if (a === "down") row = 1;
      paint();
      return null;
    },
    click(t) {
      if (minus.contains(t) || plus.contains(t)) {
        // the press already counted when it went down (a click with none before it: one step)
        release();
        if (!pressedAt) shift(plus.contains(t) ? STEP_MS : -STEP_MS);
        pressedAt = 0;
      } else if (reset.contains(t)) { host.setOffset(0); paint(); }
      return el.contains(t);
    },
    hover(t) {
      if (!t || !el.contains(t)) return;
      if (stepper.contains(t)) row = 0; else if (reset.contains(t)) row = 1;
      paint();
    },
    destroy() {
      release();
      if (litTimer) clearTimeout(litTimer);
      ups.forEach((n) => window.removeEventListener(n, release));
      host.showing(false);
    },
  };
}
