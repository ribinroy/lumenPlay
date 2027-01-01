/**
 * The press dip (Android PosterCard / LumenButton): while OK is held, the focused card shrinks to
 * 0.96 × its focused size and a button to 0.96 — a short tactile beat (styles.css `.pressed`).
 * main.ts calls [pressDown] on OK's key-down and [pressUp] on its key-up; a key-up that never
 * comes (focus left the page) is covered by a time-out.
 */
const PRESSABLE = ".pcard.focused, .lumen-btn.focused, .mu-btn.focused";
const MAX_MS = 600;

let pressed: HTMLElement | null = null;
let timer: ReturnType<typeof setTimeout> | null = null;

/** OK went down: the focused card / button under [root] dips. */
export function pressDown(root: HTMLElement | null): void {
  pressUp();
  const el = root ? (root.querySelector(PRESSABLE) as HTMLElement | null) : null;
  if (!el) return;
  pressed = el;
  el.classList.add("pressed");
  timer = setTimeout(pressUp, MAX_MS);
}

/** OK came up: back to the focused size (a spring). */
export function pressUp(): void {
  if (timer) { clearTimeout(timer); timer = null; }
  if (pressed) pressed.classList.remove("pressed");
  pressed = null;
}
