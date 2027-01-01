/**
 * "Who's watching?" (Android ui/profiles/WhoIsWatching, PhoneWhoIsWatching): everyone in the
 * household and Kids. A Plex user with a PIN is asked for it, a Jellyfin / Emby user new to this
 * device signs in once, and leaving Kids takes its PIN, each on a page of its own; then Home
 * starts anew as that person. profileManager.ts does the switching.
 */
import type { App, Screen } from "../app";
import { ageLabel, KIDS_COPY } from "../kids";
import { kidsActive, kidsConfig } from "../kidsState";
import { KIND_LABEL } from "../model";
import type { Action } from "../platform";
import { favoritesChanged } from "../favoritesStore";
import { profilesOf, type SelectOpts, type SelectResult } from "../profileManager";
import { OWNER, waitForPick } from "../profileScope";
import { needsPin, PROFILE_COPY, usersOf, type Profile } from "../profiles";
import { isSignedOut } from "../serverAuth";
import { configKey, type JellyfinLikeConfig } from "../store";
import { Ambient, avatarUrl, DEFAULT_AMBIENT, headerLogo } from "../ui/chrome";
import { h, serverGlyph } from "../ui/dom";
import { Focus } from "../ui/focus";
import { homeScreen } from "./home";
import { kidsPinScreen, switchKids } from "./kids";
import { profileSignInScreen } from "./profileSignIn";
import { ICONS, svg } from "./settingsIcons";

const LOCK = '<path d="M6.5 9V7a3.5 3.5 0 0 1 7 0v2" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><rect x="4" y="9" width="12" height="9" rx="2" fill="currentColor"/>';
/** The tints of faces without a picture, in turn (Kids has the green). */
const TINTS = [["#3b4f7a", "#1c2540"], ["#4a3f6e", "#262040"], ["#2f5e6e", "#15303a"], ["#6e4a3f", "#3a2219"]];
/** Faces next to each other. */
const PER_ROW = 6;
const KIDS = "kids";

/** [launch]: before Home, when the app starts; Back then goes on as the owner. */
export function whoIsWatchingScreen(app: App, launch = false): Screen {
  const people = profilesOf(app);
  if (launch) waitForPick();
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const sub = h("div", { class: "who-sub", "aria-live": "polite" });
  const grid = h("div", { class: "who-grid" });
  const el = h("div", { class: "screen who" }, ambient.el, headerLogo(), h("div", { class: "who-title", text: PROFILE_COPY.TITLE }), sub, grid);
  const focus = new Focus(el);
  const picks = new Map<HTMLElement, () => void>();
  let busy = false;
  let alive = true;

  const say = (text: string = PROFILE_COPY.CHOOSE, bad = false): void => { sub.textContent = text; sub.classList.toggle("bad", bad); };

  /** The household; before it is known, the signed-in user. */
  function everyone(): Profile[] {
    if (people.list.length) return people.list;
    const own = people.owners();
    const p: Profile = { id: OWNER, name: own.map((c) => c.userName).filter((n) => !!n)[0] || "You" };
    for (const c of own) p[c.kind] = { kind: c.kind, id: c.kind === "plex" ? "" : c.userId, name: c.userName };
    return [p];
  }
  async function picture(p: Profile): Promise<string | null> {
    const own = people.owners();
    if (p.id === OWNER) return own[0] ? (p.plex && p.plex.avatarUrl) || avatarUrl(own[0]) : null;
    if (p.plex && p.plex.avatarUrl) return p.plex.avatarUrl;
    const u = p.jellyfin || p.emby, c = u && own.filter((x) => x.kind === u.kind)[0];
    return u && c && !app.demo ? `${c.baseUrl}/Users/${encodeURIComponent(u.id)}/Images/Primary?maxHeight=192&quality=90` : null;
  }
  function build(): void {
    const had = focus.element ? focus.element.getAttribute("data-who") : null;
    const on = kidsActive(), cfg = kidsConfig(), list = everyone(), active = people.active ? people.active.id : OWNER;
    picks.clear();
    grid.textContent = "";
    const total = list.length + (cfg ? 1 : 0);
    grid.className = `who-grid${total > PER_ROW * 2 ? " many" : total > PER_ROW ? " two" : ""}`;
    let row: HTMLElement | null = null;
    const tile = (id: string, face: HTMLElement, name: string, marks: Array<Node | null>, current: boolean, pick: () => void): void => {
      const i = picks.size;
      if (i % PER_ROW === 0) { row = h("div", { class: "who-row" }); grid.appendChild(row); }
      const t = h("div", { class: `who-tile${current ? " active" : ""}`, "data-row": `who${Math.floor(i / PER_ROW)}`, "data-who": id, role: "button", style: `animation-delay:${60 + 40 * i}ms` },
        face, h("div", { class: "who-name", text: name }), h("div", { class: "who-marks" }, ...marks), h("i", { class: "who-dot" }));
      picks.set(t, pick);
      row!.appendChild(t);
    };
    for (const p of list) {
      const face = h("div", { class: "who-face", text: p.name.charAt(0).toUpperCase(), style: `background:linear-gradient(135deg, ${TINTS[list.indexOf(p) % TINTS.length].join(", ")})` });
      void picture(p).then((url) => {
        if (!url) return;
        const img = new Image();
        img.alt = "";
        img.onload = () => { if (img.naturalWidth) face.appendChild(img); };
        img.src = url;
      });
      const kinds = usersOf(p).map((u) => u.kind), locked = on || needsPin(p);
      tile(p.id, face, p.name, (kinds.map((k) => serverGlyph(k, "who-mark")) as Node[]).concat(locked ? [svg("0 0 20 20", "who-lock", LOCK)] : []), !launch && !on && p.id === active, () => choose(p));
      grid.querySelectorAll(".who-tile")[picks.size - 1].setAttribute("aria-label", `${p.name}, ${kinds.map((k) => KIND_LABEL[k]).join(", ")}${locked ? ", PIN" : ""}`);
    }
    if (cfg) tile(KIDS, h("div", { class: "who-face kids" }, svg("0 0 16 16", "who-kids", ICONS.kids)), KIDS_COPY.NAME, [h("span", { text: ageLabel(cfg.filter.maxAge) })], on, () => {
      if (on && !launch) { app.pop(); return; }
      const error = switchKids(app, true);
      if (error) say(error, true);
    });
    const want = had || (on ? KIDS : active);
    const tiles = Array.from(picks.keys());
    focus.set(tiles.filter((t) => t.getAttribute("data-who") === want)[0] || tiles[0]);
  }

  /** The pages over this one (a PIN, a sign-in) go. */
  function back(): void { while (app.top !== me && app.depth > 1) app.pop(); }
  function choose(p: Profile): void {
    const stale = people.owners().some((c) => isSignedOut(configKey(c)));
    if (!launch && !kidsActive() && !stale && people.active && p.id === people.active.id) { app.pop(); return; }
    if (kidsActive()) { follow(p, {}, { t: "kidsPin" }); return; }
    void pick(p, {});
  }
  async function pick(p: Profile, o: SelectOpts): Promise<void> {
    if (busy) return;
    busy = true;
    say(PROFILE_COPY.switching(p.name));
    follow(p, o, await people.select(p, o));
  }
  function follow(p: Profile, o: SelectOpts, r: SelectResult): void {
    if (!alive || r.t === "gone") return;
    busy = false;
    say();
    const quit = (): void => { people.cancel(); back(); };
    if (r.t === "done") { favoritesChanged(app); app.reset(homeScreen(app)); return; }
    if (r.t === "failed") { back(); say(r.message, true); return; }
    if (r.t === "kidsPin") { app.push(kidsPinScreen(app, { choose: false, onPin: () => { back(); return pick(p, { leaveKids: true }); } })); return; }
    if (r.t === "pin") {
      app.push(kidsPinScreen(app, {
        choose: false, onPin: () => undefined, onCancel: quit,
        ask: {
          title: PROFILE_COPY.pinFor(p.name), sub: PROFILE_COPY.PIN_SUB,
          async check(pin) {
            const next = await people.select(p, { ...o, pin });
            if (next.t === "pin") return PROFILE_COPY.WRONG_PIN;
            if (next.t !== "gone") { back(); follow(p, o, next); }
            return null;
          },
        },
      }));
      return;
    }
    const cfg = people.owners().filter((c): c is JellyfinLikeConfig => c.kind === r.kind)[0];
    const goOn = async (next: Promise<SelectResult>): Promise<void> => { const n = await next; if (n.t === "gone") return; back(); follow(p, o, n); };
    app.push(profileSignInScreen(app, {
      cfg, user: r.user, onCancel: quit, onOther: (s) => people.renew(r.kind, s),
      onDone: async (s) => { await goOn(people.signedIn(r.kind, s)); return null; },
      onSkip: people.canSkip() ? () => void goOn(people.skip(r.kind)) : undefined,
    }));
  }

  build();
  say();
  void people.refresh(true);
  const unlisten = people.listen(() => { if (alive) build(); });
  const me: Screen = {
    el, gates: launch,
    destroy() { alive = false; people.cancel(); unlisten(); ambient.destroy(); },
    action(a: Action, repeat: boolean) {
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok") { const f = focus.element; if (f && !repeat && !busy) picks.get(f)?.(); return true; }
      if (a !== "back") return false;
      if (busy) { people.cancel(); busy = false; say(); return true; }
      if (!launch) return false;
      if (!repeat) choose(everyone()[0]);
      return true;
    },
  };
  return me;
}

/** Once, at boot: who watches first. True = [whoIsWatchingScreen] comes before Home. */
export function startProfiles(app: App, remember: boolean): boolean {
  const people = profilesOf(app);
  people.onGone = () => { favoritesChanged(app); app.reset(kidsActive() ? whoIsWatchingScreen(app, true) : homeScreen(app)); };
  const ask = app.configured && people.start(remember);
  void people.refresh();
  return ask;
}
