/**
 * Browser build: real URLs and a working browser / phone Back (vite.config.ts stubs this module
 * out of the TV builds; main.ts calls it behind BROWSER_BUILD). The app keeps its in-memory screen
 * stack (app.ts); this module mirrors it into the session history:
 *
 * - one history entry per screen on the stack (URL = the screen's route, src/routes.ts), plus one
 *   for an open sheet / menu / player panel on the top screen, so Back closes that first;
 * - app → history: after every stack change (and DOM change: sheets opening and closing) the
 *   history is reconciled with the stack — pushState for new screens, replaceState for a swapped
 *   top (tabs, Up Next, a Settings section), ONE history.go(-n) for screens that left (several
 *   pops, reset()); nothing else runs while that traversal is in flight;
 * - history → app: browser Back (popstate to a lower entry) = the in-app Back, once per entry
 *   left — the screen's own Back runs first (closing a sheet; the player leaves even with its
 *   controls up: Screen.pageBack); if it didn't pop,
 *   the reconcile pushes the entry again, so Back never leaves the site from a pushed screen.
 *   Forward (or a hash typed in the address bar) opens that entry's route on top;
 * - reload / a shared link: the route opens over Home (Details for a title — the player's route
 *   too, it never auto-plays); signed out, it opens once the sign-in reaches Home; a title that
 *   can't be loaded leaves Home as it is. Back on Home leaves the site, as before.
 *
 * Each entry's state carries its depth and the routes below it, so a reload knows which entries
 * the history already holds (they are reused when they match, else rewound).
 */
import { isKidsBlocked, KidsBlockedError } from "./kidsGate";
import { kidsActive } from "./kidsState";
import { kidsBlockedScreen } from "./screens/kids";
import type { App, Screen } from "./app";
import { demoTitle } from "./demo";
import { cardScale } from "./screens/cards";
import { collectionScreen } from "./screens/collection";
import { personScreen } from "./screens/person";
import { detailsScreen } from "./screens/details";
import { requestPlaceholder } from "./screens/requestTitle";
import { requestsScreen } from "./screens/requests";
import { requestsHub } from "./requests/hub";
import { parseRef } from "./requests/rules";
import { musicScreen, type MusicView } from "./screens/music";
import { folderPage } from "./music/folder";
import { musicPage } from "./music/page";
import { nowPlayingScreen } from "./music/nowPlaying";
import { music } from "./music/store";
import { settingsScreen } from "./screens/settings";
import { openTab } from "./screens/tabs";
import type { MediaItem } from "./model";
import { APP_NAME, formatRoute, parseRoute, routeHref, tabTitle, type Route, type TitleRoute } from "./routes";

/** Open overlay layers on a screen (the ".in" ones: a closing layer fades out without it). */
const OPEN_LAYERS = ".sheet-layer.in, .pp-layer.in";
/** Marks an overlay entry's route in the state's route list. */
const OVERLAY = "~";

interface Level {
  /** null = an entry of an earlier page load (reload) or a forward entry, not yet matched. */
  screen: Screen | null;
  route: string;
  overlay: boolean;
}

interface EntryState { lp: 1; d: number; rs: string[] }

export interface RouterDeps {
  history: History;
  location: Location;
  /** Fetch a title by its server id (null = not found / not reachable). Default: the signed-in servers. */
  loadTitle?: (app: App, r: TitleRoute) => Promise<MediaItem | null>;
}

export interface Router {
  /** Resolves once the boot route has opened (or failed) and the history is in step. */
  ready: Promise<void>;
  /** The routes the history holds, bottom up (tests). */
  levels(): string[];
  /** Stop listening (tests). */
  dispose(): void;
}

export function installRouter(app: App, deps: RouterDeps = { history, location }, opts: { deepLink?: boolean } = {}): Router {
  const h = deps.history;
  const loc = deps.location;
  const loadTitle = deps.loadTitle ?? defaultLoadTitle;
  const page = () => loc.pathname + loc.search;

  let levels: Level[] = [];
  /** The depth a history.go() of ours is travelling to (null = none in flight). */
  let going: number | null = null;
  let booted = false;
  let queued = false;
  /** A title link opened while signed out: opened once the sign-in lands on Home. */
  let pending: Route | null = null;

  /** "Who's watching?" before Home: what was asked for opens once somebody is picked. */
  const gated = (): boolean => app.gated;

  const effective = (stack: readonly Screen[], i: number): string => {
    for (let j = i; j >= 0; j--) { const r = stack[j].route; if (r != null) return r; }
    // nothing routed (first run): keep the URL the page opened with (a title link waiting for the sign-in)
    return levels[0] ? levels[0].route : "";
  };

  function wanted(): Level[] {
    const stack = app.stackView();
    const out: Level[] = stack.map((s, i) => ({ screen: s, route: effective(stack, i), overlay: false }));
    const top = stack[stack.length - 1];
    if (top && top.el.querySelector(OPEN_LAYERS)) out.push({ screen: top, route: out[out.length - 1].route, overlay: true });
    return out;
  }

  function matches(have: Level, want: Level): boolean {
    if (have.overlay !== want.overlay) return false;
    if (have.screen) return have.screen === want.screen;
    // an entry from before a reload: the same route (a screen without its own route takes any)
    return want.screen!.route == null || have.route === want.route;
  }

  function stateFor(d: number): EntryState {
    return { lp: 1, d, rs: levels.slice(0, d + 1).map((l) => (l.overlay ? OVERLAY : "") + l.route) };
  }
  function write(d: number, push: boolean): void {
    const url = routeHref(levels[d].route, page());
    if (push) h.pushState(stateFor(d), "", url); else h.replaceState(stateFor(d), "", url);
  }

  /** The tab title follows the top screen (the nearest one with a route: a sign-in pane keeps the one below). */
  function retitle(): void {
    const stack = app.stackView();
    let t = APP_NAME;
    for (let j = stack.length - 1; j >= 0; j--) {
      const s = stack[j];
      if (s.route != null) { t = tabTitle(s.route, s.tabName); break; }
    }
    if (document.title !== t) document.title = t;
  }

  /** Bring the history in step with the stack. */
  function sync(): void {
    queued = false;
    retitle();
    if (!booted || going !== null) return;
    const want = wanted();
    let p = 0;
    while (p < levels.length && p < want.length && matches(levels[p], want[p])) {
      if (!levels[p].screen) {
        levels[p] = want[p];
        if (p === levels.length - 1) write(p, false); // the current entry: stamp it as ours
      }
      p++;
    }
    if (p < levels.length) {
      // entries above the shared part: travel down to the first entry to rewrite (or the last
      // one to keep) in ONE traversal, then take it over
      const cur = levels.length - 1;
      const target = p < want.length ? p : p - 1;
      if (target < cur) {
        going = target;
        h.go(target - cur); // lands in onPop, which syncs again
        return;
      }
      // the current entry shows another screen now (a tab switch, Up Next, reset): rewrite it
      levels[cur] = want[cur];
      write(cur, false);
      p++;
    }
    const top = levels.length - 1;
    if (top >= 0 && levels[top].route !== want[top].route) { levels[top] = want[top]; write(top, false); }
    else if (top >= 0) levels[top] = want[top];
    for (let i = levels.length; i < want.length; i++) { levels.push(want[i]); write(i, true); }
    // a title link opened while signed out: the sign-in has reached Home
    if (pending && app.configured && !gated() && want.length === 1 && want[0].route === "") {
      const r = pending;
      pending = null;
      void open(r);
    }
  }

  function queue(): void {
    if (queued) return;
    queued = true;
    void Promise.resolve().then(sync);
  }

  /** Open [r] on top of the current stack (boot: over Home; forward: over the current screen). */
  async function open(r: Route | null): Promise<void> {
    if (!r) return;
    if (gated()) { pending = r; return; }
    switch (r.name) {
      case "home": if (app.depth > 1) openTab(app, "home"); return;
      case "movies": case "shows": case "live": case "favorites": case "search": openTab(app, r.name); return;
      // in Kids these are the page that says so; Now playing with nothing queued is the tab
      case "music": {
        const playing = r.view === "playing";
        if (playing && !kidsActive()) await musicReady(app); // the queue from before the reload comes with the servers
        if (playing && (kidsActive() || music(app).player.track)) app.push(nowPlayingScreen(app)); else app.push(musicScreen(app, false, playing || !r.view ? "start" : (r.view as MusicView)));
        return;
      }
      case "music-item": {
        const s = app.demo ? null : app.store.servers().filter((c) => c.kind === r.kind)[0];
        const serverId = app.demo ? `demo-${r.kind}` : s ? (s.kind === "plex" ? s.machineId : s.serverId) : null;
        if (!serverId) return;
        await musicReady(app);
        app.push(musicPage(app, r.type, { kind: r.kind, serverId, id: r.id }));
        return;
      }
      case "music-folder": {
        const s = app.demo ? null : app.store.servers().filter((c) => c.kind === r.kind)[0];
        const serverId = app.demo ? `demo-${r.kind}` : s ? (s.kind === "plex" ? s.machineId : s.serverId) : null;
        if (!serverId) return;
        await musicReady(app);
        // those above it too: Back goes up, as when it was opened from there
        const trail = r.trail.map((f) => ({ ref: { kind: r.kind, serverId, id: f.id }, title: f.title }));
        app.push(musicScreen(app, false, "folders"));
        if (!kidsActive()) trail.forEach((_, i) => app.push(folderPage(app, trail.slice(0, i + 1))));
        return;
      }
      case "settings": app.push(settingsScreen(app, r.section)); return;
      // only with a request server connected (else Home stays); in Kids the page says it isn't there
      case "requests": if (kidsActive() || requestsHub(app).connected) app.push(requestsScreen(app)); return;
      case "request": {
        const ref = parseRef(r.id);
        if (ref && (kidsActive() || requestsHub(app).connected)) app.push(detailsScreen(app, requestPlaceholder(ref), cardScale(app)));
        return;
      }
      case "person": {
        // the server's person id + the name; the page finds the rest (and the face) itself
        const s = app.demo ? null : app.store.servers().filter((c) => c.kind === r.kind)[0];
        const serverId = app.demo ? `demo-${r.kind}` : s ? (s.kind === "plex" ? s.machineId : s.serverId) : null;
        if (!serverId) return;
        app.push(personScreen(app, { kind: r.kind, serverId, id: r.id, name: r.person, role: r.role ?? "actor" }, cardScale(app)));
        return;
      }
      default: {
        const from = app.top;
        let item: MediaItem | null = null;
        let blocked = false;
        try { item = await loadTitle(app, r); } catch (e) { item = null; blocked = isKidsBlocked(e); }
        if (blocked && app.top === from) { app.push(kidsBlockedScreen(app)); return; }
        if (!item || app.top !== from) return; // not reachable, or the user moved on meanwhile
        const scale = cardScale(app);
        app.push(item.type === "collection" ? collectionScreen(app, item, scale) : detailsScreen(app, item, scale));
      }
    }
  }

  function onPop(e: PopStateEvent): void {
    const st = e.state as EntryState | null;
    const ours = !!st && st.lp === 1 && typeof st.d === "number";
    if (going !== null) {
      levels.length = Math.min(levels.length, (ours ? st!.d : going) + 1);
      going = null;
      sync();
      return;
    }
    const cur = levels.length - 1;
    if (ours && st!.d < cur) {
      // Back (one or more entries): the in-app Back, once per entry left
      levels.length = st!.d + 1;
      // (a page-level Back: the player leaves even with its controls up, app.ts Screen.pageBack)
      for (let i = 0; i < cur - st!.d; i++) app.pageBack();
      queue();
      return;
    }
    if (ours && st!.d === cur) { queue(); return; }
    // Forward, or a hash typed in the address bar (a new entry without our state)
    const d = ours ? st!.d : cur + 1;
    const route = ours ? (st!.rs[d] ?? "") : formatOrEmpty(loc.hash);
    for (let i = cur + 1; i <= d; i++) {
      const raw = ours ? (st!.rs[i] ?? "") : route;
      levels.push({ screen: null, route: raw.replace(OVERLAY, ""), overlay: raw.charAt(0) === OVERLAY });
    }
    if (route.charAt(0) === OVERLAY) { queue(); return; } // a closed sheet can't come back
    void open(parseRoute(route)).then(queue, queue);
    queue();
  }

  // ── boot: the entries this tab already holds (a reload), then the route in the URL ─────────
  const st0 = h.state as EntryState | null;
  if (st0 && st0.lp === 1 && Array.isArray(st0.rs)) {
    levels = st0.rs.map((raw) => ({ screen: null, route: raw.replace(OVERLAY, ""), overlay: raw.charAt(0) === OVERLAY }));
  } else {
    levels = [{ screen: null, route: formatOrEmpty(loc.hash), overlay: false }];
  }
  const bootRoute = opts.deepLink === false ? null : parseRoute(loc.hash);

  app.changed = queue;
  window.addEventListener("popstate", onPop);
  // sheets / menus / player panels open and close by DOM changes (and their ".in" class)
  const root = app.stackView()[0]?.el.parentElement;
  const observer = root && typeof MutationObserver !== "undefined" ? new MutationObserver(queue) : null;
  if (observer && root) observer.observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ["class"] });

  let opening: Promise<void> = Promise.resolve();
  if (bootRoute && bootRoute.name !== "home") {
    if (!app.configured) { if (bootRoute.name !== "settings") pending = bootRoute; }
    else opening = open(bootRoute);
  }
  // a server that doesn't answer mustn't hold the URLs back for long: Home first, the title later
  const slow = new Promise<void>((r) => setTimeout(r, 8000));
  const ready = Promise.race([opening.catch(() => undefined), slow]).then(() => { booted = true; sync(); });

  return {
    ready,
    levels: () => levels.map((l) => (l.overlay ? OVERLAY : "") + l.route),
    dispose() {
      window.removeEventListener("popstate", onPop);
      if (observer) observer.disconnect();
      if (app.changed === queue) app.changed = undefined;
      document.title = APP_NAME;
    },
  };
}

/** A link opened at start: the servers have yet to say whether they have music (a few seconds at most). */
function musicReady(app: App): Promise<void> {
  const m = music(app);
  if (m.active || kidsActive()) return Promise.resolve();
  return new Promise((done) => {
    const stop = m.listen(() => end());
    const t = setTimeout(() => end(), 5000);
    const end = (): void => { clearTimeout(t); stop(); done(); };
  });
}

/** The route string of a hash ("" for Home and for anything unknown). */
function formatOrEmpty(hash: string): string {
  const r = parseRoute(hash);
  return r ? formatRoute(r) : "";
}

/** A title by its server id: the demo catalogue, else the signed-in server of that kind. */
async function defaultLoadTitle(app: App, r: TitleRoute): Promise<MediaItem | null> {
  if (app.demo) { const t = demoTitle(r.kind, r.id); if (!t && kidsActive()) throw new KidsBlockedError(); return t; }
  const api = app.apis().find((a) => a.kind === r.kind);
  return api ? api.item(r.id) : null;
}
