/**
 * Delete (admins only) in a right-side sheet (ui/sheet.ts; a bottom sheet on phones) — Android's
 * DeleteSheets / PhoneDelete, same steps and copy:
 *  1. every server's copy is resolved first ("Finding every server's copy…");
 *  2. pick servers: one row per copy ("Plex · 4K HDR10 · MKV · 38.4 GB"), check boxes, NONE
 *     ticked; copies that can't be deleted are greyed with the reason (focus skips them);
 *  3. confirm: the title, the ticked servers, the total size, "This deletes the files from the
 *     server's disk. It can't be undone."; Cancel focused; Delete must be HELD 2 s (remote OK
 *     held, or a touch / mouse held) while its fill grows — let go early and nothing happens;
 *  4. per-server results ("Plex ✓ · Jellyfin ✗" + the reason).
 * [done] runs when the sheet closes with the copies that are gone (empty: nothing deleted).
 */
import type { App } from "../app";
import { filesNote, copyLabel, deleteMessage, deleteName, deleteSummary, deleteTotal, type DeleteCopy, type DeleteResult } from "../deletePlan";
import { deleteCopiesOf, runDelete } from "../mediaDelete";
import { KIND_LABEL, type MediaItem } from "../model";
import { isOkKey } from "./hold";
import { h, serverGlyph } from "./dom";
import { pillButton, sideSheet, type Sheet } from "./sheet";

export const HOLD_MS = 2000;

export const DELETE_TEXT = {
  heading: "Delete",
  finding: "Finding every server's copy…",
  nothing: "None of the servers that have it let you delete it.",
  tick: "Tick at least one server.",
  warning: "This deletes the files from the server's disk. It can't be undone.",
  holdTv: "Hold OK for 2 seconds to delete.",
  holdTouch: "Press and hold for 2 seconds to delete.",
  hold: "Hold to delete",
  holding: "Keep holding…",
  working: "Deleting…",
  ok: "Deleted from the server's disk",
};

const servers = (copies: DeleteCopy[]) => copies.map((c) => KIND_LABEL[c.item.kind]).join(" · ");
/** "From Plex · Jellyfin · 46.0 GB". */
export function confirmFrom(chosen: DeleteCopy[]): string {
  return [`From ${servers(chosen)}`, deleteTotal(chosen.map((c) => c.item))].filter(Boolean).join(" · ");
}

export interface HoldControl { start(): void; stop(): void; readonly holding: boolean; dispose(): void }

/**
 * Hold-to-confirm on [btn]: [start] fills its `.del-fill` over [ms] (a CSS width transition)
 * and runs [onDone] once the hold lasted; [stop] before that drains the fill and nothing
 * happens. Timers are plain setTimeout (testable with fake timers).
 */
export function holdToConfirm(btn: HTMLElement, ms: number, onDone: () => void): HoldControl {
  const fill = btn.querySelector(".del-fill") as HTMLElement | null;
  const label = btn.querySelector(".del-label") as HTMLElement | null;
  let timer: ReturnType<typeof setTimeout> | null = null;
  let startedAt = 0;
  let progress = 0;
  let fired = false;
  const paint = (p: number, durMs: number) => {
    if (!fill) return;
    fill.style.transition = `width ${durMs}ms linear`;
    fill.style.width = `${(p * 100).toFixed(2)}%`;
  };
  const ctl: HoldControl = {
    get holding() { return timer !== null; },
    start() {
      if (fired || timer) return;
      startedAt = Date.now();
      const left = Math.max(1, Math.round((1 - progress) * ms));
      btn.classList.add("holding");
      if (label) label.textContent = DELETE_TEXT.holding;
      paint(1, left);
      timer = setTimeout(() => { timer = null; fired = true; progress = 1; onDone(); }, left);
    },
    stop() {
      if (!timer) return;
      clearTimeout(timer);
      timer = null;
      progress = Math.min(1, progress + (Date.now() - startedAt) / ms);
      btn.classList.remove("holding");
      if (label) label.textContent = DELETE_TEXT.hold;
      // freeze where it got to, then drain
      paint(progress, 0);
      void btn.offsetWidth;
      progress = 0;
      paint(0, 220);
    },
    dispose() { if (timer) clearTimeout(timer); timer = null; },
  };
  return ctl;
}

/** Open the sheet for [item] (at its level: movie, show, season or episode). */
export function deleteSheet(app: App, host: HTMLElement, item: MediaItem, done: (deleted: MediaItem[]) => void): Sheet {
  let deleted: MediaItem[] = [];
  let cleanup: (() => void) | null = null;
  const sheet = sideSheet(host, { title: DELETE_TEXT.heading, subtitle: deleteName(item), width: 900, onClose: () => { if (cleanup) cleanup(); done(deleted); } }, (body, focus, close) => {
    const handlers = new Map<HTMLElement, () => void>();
    const on = (el: HTMLElement, fn: () => void) => { handlers.set(el, fn); return el; };
    const reset = () => {
      if (cleanup) { cleanup(); cleanup = null; }
      handlers.clear();
      while (body.firstChild) body.removeChild(body.firstChild);
      body.scrollTop = 0;
    };
    const setSub = (text: string) => { const s = sheet.el.querySelector(".sheet-sub"); if (s) s.textContent = text; };
    const setTitle = (text: string) => { const s = sheet.el.querySelector(".sheet-title"); if (s) s.textContent = text; };
    let copies: DeleteCopy[] = [];
    const ticked: string[] = [];
    const chosen = () => copies.filter((c) => !c.reason && ticked.indexOf(c.item.key) >= 0);

    function busy(text: string): void {
      reset();
      body.appendChild(h("div", { class: "idf-status busy", text }));
    }

    // ── 2. pick servers ──
    function pick(): void {
      reset();
      setTitle(DELETE_TEXT.heading);
      setSub(`Delete “${deleteName(item)}” from which servers?`);
      const list = h("div", { class: "del-list" });
      const note = h("div", { class: "idf-status del-note" });
      let next: HTMLElement | null = null;
      const refresh = () => {
        const c = chosen();
        note.textContent = !copies.some((x) => !x.reason) ? DELETE_TEXT.nothing : c.length ? confirmFrom(c) : DELETE_TEXT.tick;
        if (next) next.classList.toggle("off", !c.length);
      };
      copies.forEach((c, i) => {
        const box = h("span", { class: "del-box" });
        const row = h("div", { class: `del-row${c.reason ? " off" : ""}`, "data-row": `c${i}` }, box,
          h("span", { class: "idf-res-tile" }, serverGlyph(c.item.kind, "idf-res-glyph")),
          h("div", { class: "del-text" }, h("b", { text: copyLabel(c.item) }),
            h("span", { class: c.reason ? "del-why" : "del-sub", text: c.reason ? deleteMessage(c.reason, c.item.kind) : c.item.serverName })));
        if (c.reason) row.setAttribute("data-disabled", "");
        else on(row, () => {
          const k = c.item.key;
          const at = ticked.indexOf(k);
          if (at >= 0) ticked.splice(at, 1); else ticked.push(k);
          row.classList.toggle("ticked", at < 0);
          refresh();
        });
        if (ticked.indexOf(c.item.key) >= 0) row.classList.add("ticked");
        list.appendChild(row);
      });
      const cancel = on(pillButton("Cancel", "act"), close);
      const actions = h("div", { class: "sheet-actions end" }, cancel);
      if (copies.some((x) => !x.reason)) {
        next = on(pillButton("Continue", "act", true), () => { if (chosen().length) confirm(); });
        actions.appendChild(next);
      }
      body.append(list, note, actions);
      refresh();
      const first = list.querySelector(".del-row:not(.off)") as HTMLElement | null;
      focus.set(first ?? cancel);
    }

    // ── 3. confirm with a held Delete ──
    function confirm(): void {
      reset();
      const c = chosen();
      setTitle(`Delete “${deleteName(item)}”?`);
      setSub(confirmFrom(c));
      const list = h("div", { class: "del-chosen" });
      c.forEach((x) => list.appendChild(h("div", { class: "del-chosen-row" },
        h("span", { class: "idf-res-tile" }, serverGlyph(x.item.kind, "idf-res-glyph")), h("span", { text: copyLabel(x.item) }))));
      const warn = h("div", { class: "del-warning", text: DELETE_TEXT.warning });
      const cancel = on(pillButton("Cancel", "act"), close);
      const btn = h("div", { class: "pill-btn del-hold", "data-row": "act" }, h("span", { class: "del-fill" }), h("span", { class: "del-label", text: DELETE_TEXT.hold }));
      const hold = holdToConfirm(btn, HOLD_MS, () => run(c));
      // remote: OK held while the button is focused (raw key events: the sheet only sees presses)
      // (the page under the sheet can go without closing it, e.g. back to Home from elsewhere: then
      // the first key detaches these, so OK on another screen never starts a hold)
      const detach = () => {
        hold.dispose();
        window.removeEventListener("keydown", down, true);
        window.removeEventListener("keyup", up, true);
      };
      const down = (e: KeyboardEvent) => { if (!btn.isConnected) { detach(); return; } if (isOkKey(e.keyCode) && focus.element === btn) hold.start(); };
      const up = (e: KeyboardEvent) => { if (!btn.isConnected) { detach(); return; } if (isOkKey(e.keyCode)) hold.stop(); };
      // touch / mouse: pressed on the button
      const press = (e: Event) => { e.preventDefault(); focus.set(btn); hold.start(); };
      const release = () => hold.stop();
      window.addEventListener("keydown", down, true);
      window.addEventListener("keyup", up, true);
      btn.addEventListener("touchstart", press);
      btn.addEventListener("mousedown", press);
      ["touchend", "touchcancel", "mouseup", "mouseleave"].forEach((t) => btn.addEventListener(t, release));
      cleanup = detach;
      on(btn, () => { /* a press is not a hold: nothing */ });
      const hint = h("div", { class: "sheet-hint del-hint", text: document.documentElement.classList.contains("m") ? DELETE_TEXT.holdTouch : DELETE_TEXT.holdTv });
      const note = filesNote(c.map((x) => x.item), item.versions ?? []);
      if (note) list.appendChild(h("div", { class: "del-files", text: note }));
      body.append(list, warn, h("div", { class: "sheet-actions end" }, cancel, btn), hint);
      focus.set(cancel);
    }

    // ── 4. results ──
    function run(c: DeleteCopy[]): void {
      setTitle(DELETE_TEXT.heading);
      setSub(confirmFrom(c));
      busy(DELETE_TEXT.working);
      void runDelete(app, copies, ticked).then((results) => {
        deleted = results.filter((r) => r.ok).map((r) => r.item);
        if (sheet.el.isConnected) results_(results);
      });
    }
    function results_(results: DeleteResult[]): void {
      reset();
      const all = results.every((r) => r.ok);
      setTitle(all ? "Deleted" : deleted.length ? "Partly deleted" : "Couldn't delete");
      setSub(deleteSummary(results));
      const list = h("div", { class: "idf-results", "data-line": deleteSummary(results) });
      results.forEach((r) => list.appendChild(h("div", { class: `idf-res ${r.ok ? "ok" : "fail"}` },
        h("span", { class: "idf-res-tile" }, serverGlyph(r.kind, "idf-res-glyph")),
        h("b", { text: KIND_LABEL[r.kind] }),
        h("span", { class: "idf-res-mark", text: r.ok ? "✓" : "✗" }),
        h("span", { class: r.ok ? "del-sub" : "idf-res-why", text: r.ok ? DELETE_TEXT.ok : r.message ?? "" }))));
      const ok = on(pillButton("Done", "done", true), close);
      body.append(list, h("div", { class: "sheet-actions end" }, ok));
      focus.set(ok);
    }

    busy(DELETE_TEXT.finding);
    void deleteCopiesOf(app, item).then((c) => { copies = c; if (sheet.el.isConnected) pick(); });
    return { onOk(el) { const fn = handlers.get(el); if (fn) fn(); } };
  });
  sheet.el.classList.add("idf-layer", "del-layer");
  return sheet;
}
