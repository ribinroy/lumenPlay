/**
 * The Kids profile's screens (Android ui/kids + WhoIsWatching): the PIN pad, "Who's watching?"
 * (the signed-in user + Kids) and "not available in Kids". The PIN pad is a page of its own; as
 * the gate in front of Settings and the sign-in it turns into the page it guards.
 */
import type { App, Screen } from "../app";
import { ageLabel, KIDS_COPY, KIDS_AGES } from "../kids";
import { PIN_LENGTH } from "../kidsPin";
import {
  checkKidsPin, kidsActive, kidsConfig, kidsLocked, kidsWaitMs, lockKidsSettings, openKidsSettings, removeKids, setKidsActive, useKids, memoryKids, KIDS_KEY,
} from "../kidsState";
import type { Action } from "../platform";
import { KIND_LABEL, type ServerKind } from "../model";
import { demoUsers } from "../demoHome";
import { clearHomeCache } from "../homeCache";
import { castKidsStarted } from "../cast";
import { Ambient, avatarUrl, DEFAULT_AMBIENT, headerLogo, syncNavKids } from "../ui/chrome";
import { h, serverGlyph } from "../ui/dom";
import { Focus } from "../ui/focus";
import { favoritesChanged } from "../favoritesStore";
import { ICONS, svg } from "./settingsIcons";
import { homeScreen } from "./home";
import { requestsHub } from "../requests/hub";
import { welcomeScreen } from "./onboarding";

const LOCK = '<path d="M6.5 9V7a3.5 3.5 0 0 1 7 0v2" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><rect x="4" y="9" width="12" height="9" rx="2" fill="currentColor"/>';

const still = () => document.documentElement.classList.contains("still");

export interface PinOpts {
  /** Set a PIN (typed twice) instead of entering it. */
  choose: boolean;
  onPin(pin: string): void | Promise<void>;
  /** Back / Cancel (unset: the app's own Back). */
  onCancel?(): void;
  /** Checked when the page shows again: already unlocked meanwhile → [onPin]'s way without the PIN. */
  passed?(): boolean;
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
  let shutMs = o.choose ? 0 : kidsWaitMs();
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
    if (!o.choose) panel.appendChild(key(KIDS_COPY.FORGOT, "k4", "act forgot", () => { forgot = true; build(); }));
    focus.set(pad.querySelector("[data-row]") as HTMLElement);
    paint();
  }

  function paint(): void {
    if (forgot || !alive) return;
    const broken = !o.choose && !!kidsConfig()?.broken;
    title.textContent = !o.choose ? KIDS_COPY.ENTER : chosen === null ? KIDS_COPY.CHOOSE : KIDS_COPY.AGAIN;
    sub.textContent = shutMs > 0 ? KIDS_COPY.wait(shutMs) : error ?? (!o.choose ? (broken ? KIDS_COPY.BROKEN : " ") : chosen === null ? KIDS_COPY.CHOOSE_SUB : KIDS_COPY.AGAIN_SUB);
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
    if (o.choose || forgot) return;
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
  if (!app.demo) for (const c of app.store.servers()) app.store.remove(c.kind);
  requestsHub(app).disconnect();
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

/** Kids starts / ends being who's watching: every page goes, Home loads anew. */
export function switchKids(app: App, on: boolean): void {
  setKidsActive(on);
  clearHomeCache();
  castKidsStarted();
  favoritesChanged(app);
  app.reset(homeScreen(app));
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

/** "Who's watching?": the signed-in user and Kids. Leaving Kids asks for its PIN. */
export function whoIsWatchingScreen(app: App): Screen {
  const users = app.demo ? demoUsers() : app.store.servers();
  const on = kidsActive();
  const cfg = kidsConfig();
  const name = users.map((u) => u.userName).filter((n) => !!n)[0] || "You";
  const face = h("div", { class: "who-face", text: name.charAt(0).toUpperCase() });
  if (users[0]) void avatarUrl(users[0]).then((url) => {
    if (!url) return;
    const img = new Image();
    img.alt = "";
    img.onload = () => { if (img.naturalWidth) face.appendChild(img); };
    img.src = url;
  });
  const tile = (f: HTMLElement, label: string, marks: Array<Node | null>, active: boolean): HTMLElement =>
    h("div", { class: `who-tile${active ? " active" : ""}`, "data-row": "who", role: "button" }, f, h("div", { class: "who-name", text: label }),
      h("div", { class: "who-marks" }, ...marks), h("i", { class: "who-dot" }));
  const kinds = users.map((u) => u.kind as ServerKind);
  const own = tile(face, name, (kinds.map((k) => serverGlyph(k, "who-mark")) as Node[]).concat(on ? [svg("0 0 20 20", "who-lock", LOCK)] : []), !on);
  own.setAttribute("aria-label", `${name}, ${kinds.map((k) => KIND_LABEL[k]).join(", ")}`);
  const kids = tile(h("div", { class: "who-face kids" }, svg("0 0 16 16", "who-kids", ICONS.kids)), KIDS_COPY.NAME,
    [h("span", { text: cfg ? ageLabel(cfg.filter.maxAge) : "" })], on);
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const el = h("div", { class: "screen who" }, ambient.el, headerLogo(), h("div", { class: "who-title", text: "Who's watching?" }),
    h("div", { class: "who-sub", text: "Choose a profile" }), h("div", { class: "who-row" }, own, kids));
  const focus = new Focus(el);
  focus.set(on ? kids : own);
  return {
    el,
    destroy() { ambient.destroy(); },
    action(a: Action, repeat: boolean) {
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a !== "ok") return false;
      if (repeat) return true;
      const toKids = focus.element === kids;
      if (toKids === on) app.pop();
      else if (toKids) switchKids(app, true);
      else app.push(kidsPinScreen(app, { choose: false, onPin: () => switchKids(app, false) }));
      return true;
    },
  };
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

/** The demo's PIN, 1234 (few rounds: nothing to protect). */
const DEMO_PIN = "pbkdf2-sha256$1000$000102030405060708090a0b0c0d0e0f$2240ea2a22754a3c4610356ef8e4d7acf25af2ac3d2d11866de97a8b7812c52c";

/** `?demo&kids=12`: the demo in Kids up to 12 (PIN 1234); `&kidsoff`: set up, not started; `&unrated`: unrated titles shown. */
export function demoKids(params: URLSearchParams): void {
  const kv = memoryKids();
  const age = Number(params.get("kids"));
  if (params.get("kids") && KIDS_AGES.indexOf(age) >= 0) {
    kv.setItem(KIDS_KEY, JSON.stringify({ maxAge: age, showUnrated: params.has("unrated"), pin: DEMO_PIN, active: !params.has("kidsoff") }));
  }
  useKids(kv);
}
