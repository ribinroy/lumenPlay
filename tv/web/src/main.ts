/** Boot: scale the 1920×1080 stage to the screen, wire the remote, open Home or first run. */
import { demoKids } from "./demoKids";
import { installKids } from "./screens/kids";
import { startProfiles, whoIsWatchingScreen } from "./screens/whoIsWatching";
import "./styles.css";
import "./styles/browse.css";
import "./styles/settings.css";
import "./styles/longpress.css";
import "./styles/player-extras.css";
import "./styles/player-timing.css";
import "./styles/intro.css";
import "./styles/skip.css";
import "./styles/shelf.css";
import "./styles/homerows.css";
import "./styles/homeskel.css";
import "./styles/person.css";
import "./styles/identify.css";
import "./styles/delete.css";
import "./styles/live.css";
import "./styles/music.css";
import "./styles/update.css";
import "./styles/requests.css";
import "./styles/kids.css";
import "./styles/together.css";
import "./styles/browser.css"; // browser build only (stubbed out of the TV builds)
import { installUpdateCard } from "./ui/updateCard";
import { demoUpdate } from "./demoUpdate";
import { installMobile, mobileFit } from "./mobile/index";
import { installPageFullscreen } from "./pageFullscreen";
import { BASE_STAGE_W, DESKTOP_EDGE, STAGE_H, setStageSize, stageHeightFor, stageWidthFor } from "./ui/stage"; // browser build only (stubbed out of the TV builds)
import { installRouter } from "./router"; // browser build only (stubbed out of the TV builds)
import { BROWSER_BUILD } from "./buildTarget";
import { installPwa } from "./pwa";
import { castTitle, installCast, setCastStateForDemo } from "./cast";
import { installCastMini } from "./ui/castUi";
import { App } from "./app";
import type { ServerKind } from "./model";
import { actionOf, channelAction, platform, playerKeyAction, registerMediaKeys, setDesktopKeys } from "./platform";
import { homeScreen } from "./screens/home";
import { openTab } from "./screens/tabs";
import { cardScale } from "./screens/cards";
import { detailsScreen } from "./screens/details";
import { requestsScreen } from "./screens/requests";
import { requestPlaceholder } from "./screens/requestTitle";
import { parseRef } from "./requests/rules";
import { settingsScreen } from "./screens/settings";
import { applyLook } from "./ui/look";
import { migrateHomeRows } from "./homeRows";
import { getNum, getStr, migratePrefs, P } from "./prefs";
import { pressDown, pressUp } from "./ui/pressDip";
import { welcomeScreen } from "./screens/onboarding";
import { holdOk, isOkKey } from "./ui/hold";
import { holdable, keyRepeat } from "./ui/keyRepeat";
import { installPointer, pointerKey, setWebPointer } from "./ui/pointer";
import { enableHighlightGate, highlightHidden, revealHighlight } from "./ui/focus";
import { installScreensaver } from "./screens/screensaver";
import { playerScreen } from "./screens/player";
import { demoClearFavorites, demoPlayable } from "./demo";
import { followMusic, markUserMove } from "./navSound";
import { introWanted, launchIntro } from "./launchIntro";
import { installThemeMusic } from "./themeMusic";
import { installLiveTv } from "./live/store";
import { syncNavLive, syncNavMusic } from "./ui/chrome";
import { waitForPick } from "./profileScope";
import { installMusic, music } from "./music/store";
import { installMusicBar } from "./music/bar";
import { installMediaSession, musicKey } from "./music/keys";
import { musicScreen, type MusicView } from "./screens/music";
import { nowPlayingScreen } from "./music/nowPlaying";
import { liveScreen } from "./screens/live";
import { livePlayerScreen } from "./screens/livePlayer";

const stage = document.getElementById("stage") as HTMLElement;
const root = document.getElementById("app") as HTMLElement;

/** Browser build: the canvas [w]×[h] stage px (#app, `--s-canvas-w` / `-h`, ui/stage.ts); 1920×1080 = the stylesheet's own. */
function setCanvasSize(w: number, h: number, desktop = false): void {
  setStageSize(w, h, desktop ? DESKTOP_EDGE : undefined);
  const css = document.documentElement.style;
  // the page margin and what lines up with it; the Wi-Fi glyph keeps 5 px free inside its box
  for (const [name, px] of [["edge-x", DESKTOP_EDGE], ["side-x", DESKTOP_EDGE], ["side-r", DESKTOP_EDGE], ["bar-x", DESKTOP_EDGE], ["header-side", DESKTOP_EDGE - 5]] as const) {
    if (desktop) css.setProperty(`--s-${name}`, `${px}px`); else css.removeProperty(`--s-${name}`);
  }
  root.style.width = w === BASE_STAGE_W ? "" : `${w}px`;
  root.style.height = h === STAGE_H ? "" : `${h}px`;
  if (w === BASE_STAGE_W) css.removeProperty("--s-canvas-w"); else css.setProperty("--s-canvas-w", `${w}px`);
  if (h === STAGE_H) css.removeProperty("--s-canvas-h"); else css.setProperty("--s-canvas-h", `${h}px`);
}

/** The design is one 1920×1080 canvas (as the Android app's 960×540 DesignCanvas), scaled to fit. */
function fit(): void {
  if (BROWSER_BUILD && mobileFit(stage, root)) { setCanvasSize(BASE_STAGE_W, STAGE_H); return; } // phones / tablets: a responsive layout, no scaling
  // browser: a window wider / narrower than 16:9 widens / heightens the canvas (ui/stage.ts); the TVs: always 1920×1080
  const w = BROWSER_BUILD ? stageWidthFor(window.innerWidth, window.innerHeight) : BASE_STAGE_W;
  const ch = BROWSER_BUILD ? stageHeightFor(window.innerWidth, window.innerHeight) : STAGE_H;
  if (BROWSER_BUILD) setCanvasSize(w, ch, true);
  const s = Math.min(window.innerWidth / w, window.innerHeight / ch);
  root.style.transform = `scale(${s})`;
  if (BROWSER_BUILD) stage.style.setProperty("--lp-s", String(s)); // desktop Back button (styles/browser.css)
  stage.style.width = `${w * s}px`;
  stage.style.height = `${ch * s}px`;
}
fit();
window.addEventListener("resize", fit);
document.documentElement.classList.add(`platform-${platform}`);
// cold-start logo intro over the first screen; installed first, so its key / click swallowing runs first
const reducedMotion = typeof window.matchMedia === "function" && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
if (introWanted(location.search, reducedMotion)) launchIntro({ stage, root });

registerMediaKeys();
// browser: no focus highlight until the user navigates with the keyboard (ui/focus.ts)
if (BROWSER_BUILD) enableHighlightGate();
const app = new App(root);
const params = new URLSearchParams(location.search);
{ // saved Home rows from before the keys matched Android's (homeRows.ts): renamed once
  // + the prefs schema (prefs.ts migratePrefs: an old Subtitles "Always" → Preferred language)
  const s = app.store.settings(), m = migratePrefs(migrateHomeRows(s));
  if (m !== s) app.store.setSettings(m);
}
if (app.demo) demoKids(params);
// several people: who is it? (Settings → Home screen → On launch). Before anything asks the servers: it is theirs then
const ask = startProfiles(app, getStr(app.store.settings(), P.PROFILE_ON_LAUNCH) === "remember") && !(app.demo && params.has("screen"));
if (ask) waitForPick(); // (before music starts: the last queue isn't for whoever holds the remote)
// Live TV: asks the servers whether they offer it; the nav tab follows
installLiveTv(app, syncNavLive);
// Settings → Display → Theme music: a Details page's theme, quietly (src/themeMusic.ts)
const themeMusic = installThemeMusic(app);
// Music: asks the servers whether they have any; the nav tab follows. The bar stays under every page
installMusic(app, themeMusic, syncNavMusic);
followMusic(music(app).player); // no navigation sound over it
installMusicBar(app);
installMediaSession(app);
// "a new version is out", under the header
installUpdateCard(app, app.demo ? demoUpdate(location.search) : null);
if (BROWSER_BUILD) { installMobile(app, stage, root, fit); fit(); installPageFullscreen(); installPwa(); }
// the header logo (top left) is a Home button for the mouse / Magic Remote, as a website's
// logo would be; capture phase so it runs before the pointer's click = OK handling
document.addEventListener("click", (e) => {
  const t = e.target instanceof Element ? e.target : null;
  if (!t || !t.closest(".hdr-logo")) return;
  e.stopPropagation();
  e.preventDefault();
  if (!app.configured || app.gated) return; // first run: there is no Home yet
  if (app.depth === 1 && app.top && app.top.el.classList.contains("home")) return; // already Home
  app.reset(homeScreen(app));
}, true);
// browser: a mouse / trackpad acts as on a web page — hover highlights, click selects, the wheel
// scrolls (ui/pointer.ts); the TV builds keep hover = focus and the wheel = arrow steps
if (BROWSER_BUILD) setWebPointer();
installPointer(app);
installScreensaver(app, root);
applyLook(app.store.settings()); // Settings → Display: ambient, backdrops, clock

// browser: a computer keyboard — in the player ← / → seek even with the controls up (platform.ts)
if (BROWSER_BUILD) setDesktopKeys(true);

/** A video is on screen (the player): the browser's keyboard shortcuts apply (platform.ts). */
const inPlayer = () => !!(app.top && app.top.playsVideo);

/** The action of a key event: the remote's, or in the browser player a keyboard shortcut. */
function keyAction(e: KeyboardEvent, typing: boolean) {
  if (BROWSER_BUILD && !typing && inPlayer()) {
    const k = playerKeyAction(e.keyCode, { shift: e.shiftKey, ctrl: e.ctrlKey, meta: e.metaKey, alt: e.altKey });
    if (k) return k;
  }
  return actionOf(e.keyCode, typing) || (!typing && app.top && app.top.channelKeys ? channelAction(e.keyCode) : null);
}

document.addEventListener("keydown", (e) => {
  const typing = document.activeElement instanceof HTMLInputElement;
  if (!typing && !inPlayer() && musicKey(app, e)) { e.preventDefault(); return; }
  const a = keyAction(e, typing);
  // TVs don't always set e.repeat: a keydown with no key-up since is a repeat (ui/keyRepeat.ts);
  // quick separate presses are never repeats (the player seeks one step per press)
  let repeat = keyRepeat.keyDown(e.keyCode, e.repeat);
  if (!a) return;
  if (!holdable(a)) repeat = e.repeat; // Back & co.: only the TV's own repeat flag (no key-up on webOS)
  e.preventDefault();
  if (!pointerKey(a)) return; // arrows hide the pointer; an Enter doubling a click is dropped
  // browser: the first arrow / OK only shows where the focus is (nothing moves, nothing opens)
  // (not in the player: there the arrows seek / show the controls at once)
  if (BROWSER_BUILD && !typing && !inPlayer() && (a === "left" || a === "right" || a === "up" || a === "down" || a === "ok") && highlightHidden() && revealHighlight()) return;
  if (a === "left" || a === "right" || a === "up" || a === "down") markUserMove();
  if (a === "ok") {
    // hold OK = long press (ui/hold.ts): a keydown with no key-up since is a repeat; after a
    // long press the held key is swallowed until it comes up
    const d = holdOk.keyDown();
    if (d === "drop") return;
    if (d === "repeat") repeat = true;
    else if (!typing) pressDown(app.inHand); // the 0.96 press dip (ui/pressDip.ts)
  }
  app.dispatch(a, repeat);
});
document.addEventListener("keyup", (e) => {
  keyRepeat.keyUp(e.keyCode);
  if (isOkKey(e.keyCode)) { holdOk.keyUp(); pressUp(); }
  const a = keyAction(e, document.activeElement instanceof HTMLInputElement);
  if (a) app.dispatchUp(a);
});
window.addEventListener("blur", () => keyRepeat.clear()); // its key-ups go elsewhere

// webOS / Tizen: the app is suspended / resumed by the TV — the player pauses and reports on the
// way out (and Samsung's AVPlay is suspended); Home refreshes when the app comes back
document.addEventListener("visibilitychange", () => {
  if (document.hidden) app.backgrounded(); else app.foregrounded();
});
// pagehide not kept in the back/forward cache = the app / tab is closing (webOS and Tizen close
// a TV app by unloading its page): the player's stop report goes, not just a progress report
window.addEventListener("pagehide", (e) => { if ((e as PageTransitionEvent).persisted) app.backgrounded(); else app.closing(); });

// screenshots: `?still` turns transitions off so a capture shows the settled state
if (params.has("still")) document.documentElement.classList.add("still");
installKids(app);
app.reset(!app.configured || params.get("screen") === "welcome" ? welcomeScreen(app) : ask ? whoIsWatchingScreen(app, true) : homeScreen(app));
// demo previews: `?demo&screen=settings&section=home` opens Settings at a section (`&tab=jellyfin`: Servers on that tab)
if (app.demo && params.get("screen") === "settings") app.push(settingsScreen(app, params.get("section") ?? undefined, (params.get("tab") as ServerKind | null) ?? undefined));
// `?demo&screen=requests` opens My requests, `&title=tv:995002` a title of the demo's request server
if (app.demo && params.get("screen") === "requests") {
  const ref = parseRef(params.get("title") ?? "");
  app.push(ref ? detailsScreen(app, requestPlaceholder(ref), cardScale(app)) : requestsScreen(app));
}
// `?demo&kids=12&screen=who` opens "Who's watching?"
if (app.demo && params.get("screen") === "who") openTab(app, "profiles");
// `?demo&screen=favorites` opens the Favorites grid (the demo favorites; `&nofav`: none, the empty grid)
if (app.demo && params.has("nofav")) demoClearFavorites();
if (app.demo && params.get("screen") === "favorites") openTab(app, "favorites");
// `?demo&screen=live` opens Live TV (`&view=guide`: the guide); `?demo&screen=liveplayer&channel=2` a channel
if (app.demo && params.get("screen") === "live") {
  app.push(liveScreen(app, false, params.get("view") === "guide" ? "guide" : "channels"));
}
// `?demo&screen=music` opens Music (`&view=albums`), `screen=playing` Now playing on a demo album
if (app.demo && params.get("screen") === "music") app.push(musicScreen(app, false, (params.get("view") as MusicView | null) || "start"));
if (app.demo && params.get("screen") === "playing") app.push(nowPlayingScreen(app));
if (app.demo && params.get("screen") === "liveplayer") app.push(livePlayerScreen(app, `jellyfin:demo-jellyfin:live-${params.get("channel") || "2"}`));
// `?demo&screen=player&title=paper-lanterns` opens the player on a demo title (fictional media)
if (app.demo && params.get("screen") === "player") {
  const item = demoPlayable(params.get("title") ?? "paper-lanterns");
  if (item) app.push(playerScreen(app, item));
}

// browser build, Chrome: Google Cast (src/cast.ts — the sender loads only where Chrome has one) and
// its "Casting to …" bar; the demo fakes it: `?demo&cast=devices` (a device found) / `cast=playing`
if (BROWSER_BUILD) {
  const pb = app.store.settings();
  installCastMini(document.body, getNum(pb, P.SEEK_BACK), getNum(pb, P.SEEK_FORWARD));
  const fake = app.demo ? params.get("cast") : null;
  if (fake) {
    setCastStateForDemo({ visible: true });
    const t = fake === "playing" ? demoPlayable(params.get("castTitle") ?? "fable-and-fern") : null;
    if (t) { setCastStateForDemo({ connectedTo: "Living Room TV" }); void castTitle({ ...t, durationMs: t.durationMs || 1_680_000 }, Math.round((t.durationMs || 1_680_000) * 0.42), undefined, false); }
  } else void installCast();
}

// browser build: URLs per screen + browser / phone Back (src/router.ts); a `#/…` link opens its
// screen over Home (the preview params above win over it)
if (BROWSER_BUILD) installRouter(app, undefined, { deepLink: !params.has("screen") });

// demo previews (screenshots, no TV at hand): `?demo&keys=down,right,ok` replays remote keys
if (app.demo && params.get("keys")) {
  const keys = (params.get("keys") ?? "").split(",").filter(Boolean) as Parameters<App["dispatch"]>[0][];
  // replayed keys count as keyboard use: the focus highlight shows (browser build, ui/focus.ts)
  // "hold" = OK held past the long press (the card menu)
  keys.forEach((k, i) => setTimeout(() => {
    if (BROWSER_BUILD) revealHighlight();
    if ((k as string) !== "hold") { app.dispatch(k, false); return; }
    holdOk.keyDown();
    app.dispatch("ok", false);
    setTimeout(() => holdOk.keyUp(), 600);
  }, 400 + i * 250));
}
