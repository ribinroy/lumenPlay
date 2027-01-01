/** "Stopped · Undo": for a few seconds after Stop, the queue, the song and its place can come back. */
import { h } from "../ui/dom";
import { Focus } from "../ui/focus";

const UP_MS = 6000;

export interface StoppedNote { el: HTMLElement; readonly up: boolean; readonly held: boolean; show(undo: () => void): void; hide(): void; hold(back: () => void): void; ok(): void }

export function stoppedNote(): StoppedNote {
  const btn = h("div", { class: "mu-undo", "data-row": "undo", role: "button", text: "Undo" });
  const el = h("div", { class: "mu-stopped", role: "status" }, h("span", { text: "Stopped" }), btn);
  const focus = new Focus(el);
  let timer: ReturnType<typeof setTimeout> | undefined, undo: (() => void) | null = null, back: (() => void) | null = null;
  const wait = (ms: number): void => { if (timer) clearTimeout(timer); timer = setTimeout(() => me.hide(), ms); };
  const me: StoppedNote = {
    el,
    get up() { return !!undo; },
    get held() { return !!back; },
    show(fn) { undo = fn; el.classList.add("on"); wait(UP_MS); },
    hide() {
      if (timer) clearTimeout(timer);
      timer = undefined; undo = null;
      el.classList.remove("on");
      btn.classList.remove("focused");
      const b = back;
      back = null;
      if (b) b();
    },
    hold(b) { back = b; focus.set(btn); },
    ok() { const u = undo; me.hide(); if (u) u(); },
  };
  btn.addEventListener("click", () => me.ok());
  el.addEventListener("pointerenter", () => { if (undo && timer) { clearTimeout(timer); timer = undefined; } });
  el.addEventListener("pointerleave", () => { if (undo) wait(2000); });
  return me;
}
