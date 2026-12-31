/**
 * Right-side sheets (settings/SettingsSheets.kt): a panel sliding in from the right over a 60 %
 * scrim, focus trapped inside, Back closes. OptionSheet (pick one), AddressSheet (one text
 * field) and FieldsSheet (labelled fields + submit) — the same layouts as on Android, ×2.
 */
import { actionOf, type Action } from "../platform";
import { h } from "./dom";
import { Focus } from "./focus";
import { BROWSER_BUILD } from "../buildTarget";
import { applyFieldHints, fieldHints } from "../mobile/settingsNav";
import { APPROVE_COPY, approveHint, approveMessage, type ApproveResult } from "../quickConnectApproval";

export interface Sheet {
  el: HTMLElement;
  /** Remote action while the sheet is up (always handled: focus is trapped). */
  action(a: Action): boolean;
  /** Close (slides out, then removes itself). */
  close(): void;
}

interface SheetOpts {
  title: string;
  subtitle?: string | null;
  /** Panel width in px (Android dp ×2). */
  width?: number;
  onClose?: () => void;
  /** Focus moved to [f] inside the sheet. */
  onFocus?: (f: HTMLElement) => void;
}

/** The panel + scrim; [build] fills the body. Returns the sheet with its own focus engine. */
export function sideSheet(host: HTMLElement, o: SheetOpts, build: (body: HTMLElement, focus: Focus, close: () => void) => {
  onOk(f: HTMLElement): void;
  typingKeys?: boolean;
}): Sheet {
  const body = h("div", { class: "sheet-body" });
  const panel = h("div", { class: "sheet-panel", style: `width:${o.width ?? 660}px` },
    h("div", { class: "sheet-title", text: o.title }),
    o.subtitle ? h("div", { class: "sheet-sub", text: o.subtitle }) : null,
    body);
  const el = h("div", { class: "sheet-layer" }, h("div", { class: "sheet-scrim" }), panel);
  // long lists scroll inside the sheet: the focused row is kept in view
  const focus = new Focus(panel, (f) => { keepInView(body, f); if (o.onFocus) o.onFocus(f); });
  let closed = false;
  const close = () => {
    if (closed) return;
    closed = true;
    const active = document.activeElement;
    if (active instanceof HTMLInputElement && el.contains(active)) active.blur();
    el.classList.remove("in");
    setTimeout(() => el.parentNode && el.parentNode.removeChild(el), 240);
    o.onClose?.();
  };
  const impl = build(body, focus, close);
  host.appendChild(el);
  // next frame: slide in (transition from the initial offset)
  void el.offsetWidth;
  el.classList.add("in");
  if (!focus.element) focus.first();
  const typing = () => (document.activeElement instanceof HTMLInputElement && el.contains(document.activeElement) ? document.activeElement : null);
  return {
    el,
    action(a) {
      if (closed) return false;
      if (typing()) return true;
      if (a === "back") { close(); return true; }
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok") {
        const f = focus.element;
        if (!f) return true;
        const input = f.querySelector("input");
        if (input) { input.focus(); return true; }
        impl.onOk(f);
      }
      return true;
    },
    close,
  };
}

/** Scroll [body] (overflow hidden, positioned) just enough to show [el]. */
function keepInView(body: HTMLElement, el: HTMLElement): void {
  if (!body.contains(el)) return;
  let top = 0;
  for (let n: HTMLElement | null = el; n && n !== body; n = n.offsetParent as HTMLElement | null) top += n.offsetTop;
  const pad = 16;
  if (top - pad < body.scrollTop) body.scrollTop = Math.max(0, top - pad);
  else if (top + el.offsetHeight + pad > body.scrollTop + body.clientHeight) body.scrollTop = top + el.offsetHeight + pad - body.clientHeight;
}

// ── shared bits ────────────────────────────────────────────────────────────────────────────

const REMOVE = '<svg viewBox="0 0 24 24" class="sheet-remove-glyph"><path d="M6.5 6.5l11 11M17.5 6.5l-11 11" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/></svg>';
const CHECK = '<svg viewBox="0 0 24 24" class="sheet-check-glyph"><path d="M4.5 12.5L9.5 17.5L19.5 6.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/></svg>';

/** GlassRow with a title + summary (RowText). */
export function glassRow(title: string, sub: string | null | undefined, row: string, selected = false): HTMLElement {
  const r = h("div", { class: `glass-row${selected ? " selected" : ""}`, "data-row": row },
    h("div", { class: "row-text" }, h("b", { text: title }), sub ? h("span", { text: sub }) : null));
  if (selected) { const c = h("div", { class: "sheet-check" }); c.innerHTML = CHECK; r.appendChild(c); }
  return r;
}

/** `PillButton` (accent text on glass; focus / primary → white). */
export function pillButton(text: string, row: string, primary = false): HTMLElement {
  return h("div", { class: `pill-btn${primary ? " primary" : ""}`, "data-row": row, text });
}

/** A text field of a sheet (BasicTextField look): OK opens the TV keyboard. */
export function textField(placeholder: string, row: string, secret = false, value = ""): { wrap: HTMLElement; input: HTMLInputElement } {
  const input = h("input", { type: secret ? "password" : "text", placeholder, autocomplete: "off", autocapitalize: "off", spellcheck: "false" }) as HTMLInputElement;
  input.value = value;
  const wrap = h("label", { class: "sheet-field", "data-row": row }, input);
  return { wrap, input };
}

/**
 * Keys typed into a sheet's <input> arrive here first: Enter moves to the next field (the last
 * one submits), Up / Down leave the field, Back closes the keyboard.
 */
export function wireFields(el: HTMLElement, inputs: HTMLInputElement[], focus: Focus, submit: () => void): void {
  el.addEventListener("keydown", (e) => {
    const input = document.activeElement;
    if (!(input instanceof HTMLInputElement)) return;
    const i = inputs.indexOf(input);
    if (i < 0) return;
    const a = actionOf(e.keyCode, true);
    if (e.keyCode === 13) {
      e.preventDefault(); e.stopPropagation();
      if (i < inputs.length - 1) {
        const nextWrap = inputs[i + 1].parentElement as HTMLElement;
        focus.set(nextWrap);
        inputs[i + 1].focus();
      } else { input.blur(); submit(); }
    } else if (a === "down" || a === "up") {
      e.preventDefault(); e.stopPropagation();
      input.blur();
      focus.move(a);
    } else if (a === "back") {
      e.preventDefault(); e.stopPropagation();
      input.blur();
    }
  }, true);
}

// ── sheets ─────────────────────────────────────────────────────────────────────────────────

/**
 * [remove]: a trailing × on the row (mobile mode only — the TV has no second target in a row; it
 * offers a separate list instead): a tap closes the sheet and calls it, never picks the option.
 */
export interface SheetOption { id: string; label: string; sub?: string; remove?: { label: string; run: () => void } }

/** Single-select option list: OK picks and closes. */
/**
 * A list of options, one picked. [onHighlight]: the option focused now (null once the sheet has
 * closed) — e.g. Settings' Card size preview follows it (Android SheetRequest.Options.onHighlight).
 */
export function optionSheet(host: HTMLElement, title: string, subtitle: string | null, options: SheetOption[], selected: string[],
  onPick: (id: string) => void, onClose?: () => void, onHighlight?: (id: string | null) => void): Sheet {
  const ids = new Map<HTMLElement, string>();
  const closed = (): void => { if (onHighlight) onHighlight(null); if (onClose) onClose(); };
  const focused = onHighlight ? (f: HTMLElement) => { const id = ids.get(f); if (id !== undefined) onHighlight(id); } : undefined;
  return sideSheet(host, { title, subtitle, width: 660, onClose: closed, onFocus: focused }, (body, focus, close) => {
    const list = h("div", { class: "sheet-list" });
    let start: HTMLElement | null = null;
    options.forEach((o, i) => {
      // one focus row per option: Up / Down step through the list
      const r = glassRow(o.label, o.sub, `opt${i}`, selected.indexOf(o.id) >= 0);
      ids.set(r, o.id);
      const rm = o.remove;
      if (rm) {
        const b = h("button", { class: "sheet-remove", type: "button", "aria-label": rm.label });
        b.innerHTML = REMOVE;
        // its own listener runs before the document's tap = OK (ui/pointer.ts): no pick
        b.addEventListener("click", (e) => { e.stopPropagation(); close(); rm.run(); });
        r.classList.add("has-remove");
        r.appendChild(b);
      }
      if (!start && selected.indexOf(o.id) >= 0) start = r;
      list.appendChild(r);
    });
    body.appendChild(list);
    if (start) focus.set(start);
    return { onOk(f) { const id = ids.get(f); if (id === undefined) return; close(); onPick(id); } };
  });
}

/** A sheet's submit result: null = done (the sheet closes), else an error line or a block (e.g. the browser's blocked-server note). */
export type SheetError = string | HTMLElement | null;

function showError(err: HTMLElement, e: string | HTMLElement): void {
  if (typeof e === "string") err.textContent = e;
  else { err.textContent = ""; err.appendChild(e); }
}

/**
 * One text field + Cancel / Connect (manual server address), Cancel first as in every confirm;
 * Down from the field lands on Connect. [onSubmit] → error or null.
 */
export function addressSheet(host: HTMLElement, title: string, hint: string, onSubmit: (text: string) => Promise<SheetError>, onClose?: () => void): Sheet {
  return sideSheet(host, { title, subtitle: hint, width: 720, onClose }, (body, focus, close) => {
    const f = textField("192.168.0.20:8096", "f0");
    if (BROWSER_BUILD) applyFieldHints(f.input, fieldHints("Server address", "", false, true)); // phone keyboards
    const cancel = pillButton("Cancel", "actions");
    const go = pillButton("Connect", "actions", true);
    const err = h("div", { class: "sheet-error" });
    body.append(f.wrap, h("div", { class: "sheet-actions" }, cancel, go), err);
    focus.remember("actions", 1);
    let busy = false;
    const submit = () => {
      if (busy) return;
      busy = true; err.textContent = ""; go.textContent = "Checking…";
      void onSubmit(f.input.value).then((e) => {
        busy = false; go.textContent = "Connect";
        if (e == null) close(); else showError(err, e);
      });
    };
    wireFields(body, [f.input], focus, submit);
    focus.set(f.wrap);
    return { onOk(el) { if (el === go) submit(); else if (el === cancel) close(); } };
  });
}

export interface SheetField { label: string; placeholder: string; initial?: string; secret?: boolean }

/** Labelled fields + Cancel / [submitLabel] (Emby sign-in). [onSubmit] → error or null. */
export function fieldsSheet(host: HTMLElement, title: string, hint: string, fields: SheetField[], submitLabel: string,
  onSubmit: (values: string[]) => Promise<SheetError>, onClose?: () => void): Sheet {
  return sideSheet(host, { title, subtitle: null, width: 760, onClose }, (body, focus, close) => {
    const err = h("div", { class: "sheet-error top" });
    body.appendChild(err);
    const inputs: HTMLInputElement[] = [];
    fields.forEach((fd, i) => {
      body.appendChild(h("div", { class: `sheet-label${i === 0 ? " first" : ""}`, text: fd.label.toUpperCase() }));
      const f = textField(fd.placeholder, `f${i}`, !!fd.secret, fd.initial ?? "");
      // phone keyboards: URL / user / password keyboards and autofill, Next → Go
      if (BROWSER_BUILD) applyFieldHints(f.input, fieldHints(fd.label, fd.placeholder, !!fd.secret, i === fields.length - 1, title.toLowerCase().replace(/[^a-z]+/g, "-")));
      inputs.push(f.input);
      body.appendChild(f.wrap);
    });
    const cancel = pillButton("Cancel", "actions");
    const go = pillButton(submitLabel, "actions", true);
    body.append(h("div", { class: "sheet-actions end" }, cancel, go), h("div", { class: "sheet-hint", text: hint }));
    let busy = false;
    const submit = () => {
      if (busy) return;
      busy = true; err.textContent = ""; go.textContent = "Checking…";
      void onSubmit(inputs.map((i) => i.value)).then((e) => {
        busy = false; go.textContent = submitLabel;
        if (e == null) close(); else showError(err, e);
      });
    };
    wireFields(body, inputs, focus, submit);
    focus.set(inputs.length ? inputs[0].parentElement as HTMLElement : go); // no fields = a confirm
    return { onOk(el) { if (el === go) submit(); else if (el === cancel) close(); } };
  });
}

/**
 * "Sign in another device" (Settings → Servers → Jellyfin → Sign in a device; Android
 * QuickConnectApproveSheet): the Quick Connect code another device shows, Cancel · Approve (Down
 * from the field lands on Approve), the error under the buttons; once approved "Device signed in"
 * with Done focused. [user] = who the device signs in as.
 */
export function quickConnectApproveSheet(host: HTMLElement, user: string | null, approve: (code: string) => Promise<ApproveResult>, onClose?: () => void): Sheet {
  return sideSheet(host, { title: APPROVE_COPY.title, subtitle: approveHint(user), width: 720, onClose }, (body, focus, close) => {
    const f = textField(APPROVE_COPY.placeholder, "f0");
    f.wrap.classList.add("qc-code");
    // digits keyboard where the TV / phone has one (Jellyfin codes are 6 digits)
    applyFieldHints(f.input, { type: "text", inputmode: "numeric", autocomplete: "off", enterkeyhint: "go" });
    const cancel = pillButton("Cancel", "actions");
    const go = pillButton(APPROVE_COPY.submit, "actions", true);
    const err = h("div", { class: "sheet-error" });
    body.append(h("div", { class: "sheet-label first", text: APPROVE_COPY.field.toUpperCase() }), f.wrap, h("div", { class: "sheet-actions" }, cancel, go), err);
    focus.remember("actions", 1);
    let busy = false;
    let done: HTMLElement | null = null;
    const showDone = () => {
      const sub = body.parentElement?.querySelector(".sheet-sub");
      if (sub) sub.parentElement?.removeChild(sub);
      body.textContent = "";
      const mark = h("div", { class: "qc-done-mark" });
      mark.innerHTML = '<svg viewBox="0 0 24 24"><path d="M4.5 12.5L9.5 17.5L19.5 6.5" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/></svg>';
      done = pillButton("Done", "done", true);
      body.append(h("div", { class: "qc-done" }, mark, h("b", { text: APPROVE_COPY.doneTitle }), h("span", { text: APPROVE_COPY.doneText })),
        h("div", { class: "sheet-actions" }, done));
      focus.set(done);
    };
    const submit = () => {
      if (busy) return;
      busy = true; err.textContent = ""; go.textContent = APPROVE_COPY.busy;
      void approve(f.input.value).then((r) => {
        busy = false; go.textContent = APPROVE_COPY.submit;
        if (r.outcome === "approved") showDone();
        else showError(err, approveMessage(r.outcome, r.status) ?? "");
      });
    };
    wireFields(body, [f.input], focus, submit);
    focus.set(f.wrap);
    return { onOk(el) { if (el === done) close(); else if (el === go) submit(); else if (el === cancel) close(); } };
  });
}
