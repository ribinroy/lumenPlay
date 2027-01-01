/**
 * The Kids profile's screens (Android ui/kids): the PIN pad (also for a Plex Home PIN, whoIsWatching.ts)
 * and "not available in Kids". The PIN pad is a page of its own; as
 * the gate in front of Settings and the sign-in it turns into the page it guards.
 */
import type { App, Screen } from "../app";
import { KIDS_COPY } from "../kids";
import { PIN_LENGTH } from "../kidsPin";
import {
  checkKidsPin, kidsActive, kidsConfig, kidsLocked, kidsWaitMs, lockKidsSettings, openKidsSettings, removeKids, setKidsActive, KIDS_KEY,
} from "../kidsState";
import type { Action } from "../platform";
import { clearHomeCache } from "../homeCache";
import { castKidsStarted } from "../cast";
import { Ambient, DEFAULT_AMBIENT, headerLogo, syncNavKids } from "../ui/chrome";
import { h } from "../ui/dom";
import { Focus } from "../ui/focus";
import { favoritesChanged } from "../favoritesStore";
import { profilesOf } from "../profileManager";
import { homeScreen } from "./home";
import { requestsHub } from "../requests/hub";
import { welcomeScreen } from "./onboarding";

const still = () => document.documentElement.classList.contains("still");

export interface PinOpts {
  /** Set a PIN (typed twice) instead of entering it. */
  choose: boolean;
  onPin(pin: string): void | Promise<void>;
  /** Back / Cancel (unset: the app's own Back). */
  onCancel?(): void;
  /** Checked when the page shows again: already unlocked meanwhile → [onPin]'s way without the PIN. */
  passed?(): boolean;
  /** Another PIN than Kids's: [check] says what is wrong with it (null: taken). */
  ask?: { title: string; sub: string; check(pin: string): Promise<string | null> };
}

/** The PIN pad: D-pad + OK, digit keys, touch and mouse; four dots, never the digits. */
export function kidsPinScreen(app: App, o: PinOpts): Screen {
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const panel = h("div", { class: "kpin-panel" });
  const el = h("div", { class: "screen kpin" }, ambient.el, headerLogo(), panel);
  const focus = new Focus(el);
  const keys = new Map<HTMLElement, () => void>();
  let pin = "";
  let chosen: string | null = null;
  let error: string | null = null;
  let busy = false;
  let alive = true;
  let forgot = false;
  let shutMs = o.choose || o.ask ? 0 : kidsWaitMs();
  let title: HTMLElement, sub: HTMLElement, dots: HTMLElement, pad: HTMLElement;

  const cancel = () => { if (o.onCancel) o.onCancel(); else app.pop(); };
  const open = () => !busy && shutMs <= 0;

  function build(): void {
    keys.clear();
    panel.textContent = "";
    panel.classList.toggle("wide", forgot);
    const key = (label: string, row: string, cls: string, run: () => void): HTMLElement => {
      const k = h("div", { class: `kpin-key ${cls}`, "data-row": row, role: "button", text: label });
      if (label === "⌫") k.setAttribute("aria-label", "Delete");
      keys.set(k, run);
      return k;
    };
    if (forgot) {
      const no = key("Cancel", "k0", "act", () => { forgot = false; build(); });
      panel.append(h("div", { class: "kpin-title", text: KIDS_COPY.FORGOT_TITLE }), h("div", { class: "kpin-text", text: KIDS_COPY.FORGOT_TEXT }),
        h("div", { class: "kpin-row" }, no, key(KIDS_COPY.FORGOT_ACTION, "k0", "act", () => signOutKids(app))));
      focus.set(no);
      return;
    }
    title = h("div", { class: "kpin-title" });
    sub = h("div", { class: "kpin-sub" });
    dots = h("div", { class: "kpin-dots" });
    for (let i = 0; i < PIN_LENGTH; i++) dots.appendChild(h("i"));
    pad = h("div", { class: "kpin-pad" });
    ["123", "456", "789", "<0x"].forEach((line, r) => {
      const row = h("div", { class: "kpin-row" });
      for (const c of line.split("")) {
        row.appendChild(c === "<" ? key("⌫", `k${r}`, "", back) : c === "x" ? key("Cancel", `k${r}`, "small", cancel) : key(c, `k${r}`, "", () => press(c)));
      }
      pad.appendChild(row);
    });
    panel.append(title, sub, dots, pad);
    if (!o.choose && !o.ask) panel.appendChild(key(KIDS_COPY.FORGOT, "k4", "act forgot", () => { forgot = true; build(); }));
    focus.set(pad.querySelector("[data-row]") as HTMLElement);
    paint();
  }

  function paint(): void {
    if (forgot || !alive) return;
    const broken = !o.choose && !o.ask && !!kidsConfig()?.broken;
    title.textContent = o.ask ? o.ask.title : !o.choose ? KIDS_COPY.ENTER : chosen === null ? KIDS_COPY.CHOOSE : KIDS_COPY.AGAIN;
    sub.textContent = shutMs > 0 ? KIDS_COPY.wait(shutMs) : error ?? (o.ask ? o.ask.sub : !o.choose ? (broken ? KIDS_COPY.BROKEN : " ") : chosen === null ? KIDS_COPY.CHOOSE_SUB : KIDS_COPY.AGAIN_SUB);
    sub.classList.toggle("bad", shutMs > 0 || !!error || broken);
    Array.prototype.forEach.call(dots.children, (d: HTMLElement, i: number) => d.classList.toggle("on", i < pin.length));
    pad.classList.toggle("shut", !open());
  }

  function refuse(text: string | null): void {
    error = text; pin = "";
    if (!still()) { dots.classList.remove("shake"); void dots.offsetWidth; dots.classList.add("shake"); }
    paint();
  }
  function back(): void { if (open()) { pin = pin.slice(0, -1); paint(); } }
  function press(d: string): void {
    if (forgot || !open() || pin.length >= PIN_LENGTH) return;
    error = null;
    pin += d;
    paint();
    if (pin.length === PIN_LENGTH) void submit(pin);
  }
  async function submit(p: string): Promise<void> {
    if (o.choose && chosen === null) { chosen = p; pin = ""; paint(); return; }
    if (o.choose && chosen !== p) { chosen = null; refuse(KIDS_COPY.MISMATCH); return; }
    busy = true;
    paint();
    try {
      if (o.ask) {
        const wrong = await o.ask.check(p);
        if (alive && wrong !== null) { busy = false; refuse(wrong); }
        return;
      }
      if (!o.choose) {
        const r = await checkKidsPin(p);
        if (!alive) return;
        shutMs = r.waitMs;
        if (r.result !== "ok") { busy = false; refuse(r.result === "wrong" ? KIDS_COPY.WRONG : null); return; }
      }
      await o.onPin(p);
    } finally { busy = false; pin = ""; paint(); }
  }

  // the wait runs down on screen (also one left from before a restart)
  const timer = setInterval(() => {
    if (o.choose || o.ask || forgot) return;
    const w = kidsWaitMs();
    if (w === shutMs) return;
    if (w <= 0) error = null;
    shutMs = w;
    paint();
  }, 500);
  /** A keyboard's / remote's digits and Backspace; ahead of the app's own keys. */
  const onKey = (e: KeyboardEvent): void => {
    if (app.top !== me || forgot || e.ctrlKey || e.metaKey || e.altKey) return;
    const c = e.keyCode;
    const d = c >= 48 && c <= 57 ? c - 48 : c >= 96 && c <= 105 ? c - 96 : -1;
    if (d < 0 && c !== 8) return;
    e.preventDefault(); e.stopImmediatePropagation();
    if (e.repeat) return;
    if (d >= 0) press(String(d)); else back();
  };
  window.addEventListener("keydown", onKey, true);

  build();
  const me: Screen = {
    el,
    enter() { if (o.passed && o.passed()) void Promise.resolve().then(() => { if (alive && app.top === me) void o.onPin(""); }); },
    destroy() { alive = false; pin = ""; chosen = null; clearInterval(timer); window.removeEventListener("keydown", onKey, true); ambient.destroy(); },
    action(a: Action, repeat: boolean) {
      if (a === "back") { if (forgot) { forgot = false; build(); } else cancel(); return true; }
      if (a === "ok") { const f = focus.element; if (f && !repeat) keys.get(f)?.(); return true; }
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      return true;
    },
  };
  return me;
}

/** "Forgot PIN?": Kids goes, and every server's sign-in with it. */
function signOutKids(app: App): void {
  const hub = requestsHub(app);
  hub.disconnect();
  profilesOf(app).forgetEveryone();
  if (!app.demo) for (const c of app.store.ownerServers()) app.store.remove(c.kind);
  hub.personChanged(); // the owner's, if it was somebody else's
  hub.disconnect();
  clearHomeCache();
  removeKids();
  app.reset(welcomeScreen(app));
}

/** Settings / the sign-in while Kids is watching: the PIN first, then the page [make] builds; null = no gate. */
export function kidsGateFor(app: App, make: () => Screen): Screen | null {
  if (!kidsLocked()) return null;
  const s = kidsPinScreen(app, { choose: false, passed: () => !kidsLocked(), onPin: () => { openKidsSettings(); if (app.depth > 1) app.replaceTop(make()); else app.reset(make()); },
    onCancel: () => { if (app.depth > 1) app.pop(); else app.reset(homeScreen(app)); } });
  s.kidsGuarded = true;
  return s;
}

/** Settings: Kids turned off (its PIN was given). */
export function turnOffKids(app: App): void {
  const was = kidsActive();
  removeKids();
  if (!was) return;
  clearHomeCache();
  favoritesChanged(app);
  app.reset(homeScreen(app));
}

/** Kids starts / ends being who's watching: every page goes, Home loads anew. An error, or null. */
export function switchKids(app: App, on: boolean): string | null {
  const error = on ? profilesOf(app).toKids() : null;
  if (error) return error;
  setKidsActive(on);
  clearHomeCache();
  castKidsStarted();
  favoritesChanged(app);
  app.reset(homeScreen(app));
  return null;
}

/** The final guard where a title opens: a page saying it isn't available. */
export function kidsBlockedScreen(app: App): Screen {
  const back = h("div", { class: "kpin-key act", "data-row": "k0", role: "button", text: "Back" });
  const el = h("div", { class: "screen kpin" }, new Ambient(DEFAULT_AMBIENT).el, headerLogo(),
    h("div", { class: "kpin-panel wide" }, h("div", { class: "kpin-title", text: KIDS_COPY.BLOCKED }), h("div", { class: "kpin-row" }, back)));
  const focus = new Focus(el);
  focus.set(back);
  return { el, action(a) { if (a === "ok") { app.pop(); return true; } return a !== "back"; } };
}

/**
 * Once, at boot (main.ts): the PIN given for Settings ends when Settings (and the sign-in) is
 * left or the app goes to the background — an open Settings page closes then while Kids is
 * watching; a filter changed there rebuilds the pages under it. Another tab changing Kids
 * reloads this one.
 */
export function installKids(app: App): void {
  const guarded = () => app.stackView().some((s) => s.kidsGuarded === true);
  const lock = (): void => { if (lockKidsSettings()) app.reset(homeScreen(app)); };
  app.watch((e) => {
    if (e === "stack") for (const s of app.stackView()) syncNavKids(s.el);
    if (e === "stack") { if (!guarded()) lock(); return; }
    if (e !== "hidden") return;
    if (kidsActive()) while (app.depth > 1 && guarded()) app.pop();
    lock();
  });
  if (!app.demo) window.addEventListener("storage", (e) => { if (e.key === KIDS_KEY || e.key === null) location.reload(); });
}
