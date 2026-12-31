/** The app's [TogetherHub]: its servers, the player it opens, notices over whatever screen is up. */
import type { App, Screen } from "../app";
import { JellyfinApi } from "../api/jellyfin";
import { demoPlayable } from "../demo";
import type { MediaItem } from "../model";
import { kidsActive, onKidsChange } from "../kidsState";
import { platform } from "../platform";
import type { JellyfinLikeConfig } from "../store";
import { h } from "../ui/dom";
import { SyncPlayClient } from "./client";
import { DEMO_CFG, DEMO_TITLE, DemoGroupClient } from "./demoGroup";
import { TogetherHub, TOGETHER, type HubHost } from "./hub";
import { guid } from "./protocol";

/** The demo group's title, under the id its queue names it by. */
function demoItem(id: string): MediaItem | null {
  const it = demoPlayable(DEMO_TITLE);
  return it && id === guid(DEMO_TITLE) ? { ...it, id } : null;
}

const hubs = new WeakMap<App, TogetherHub>();
type OpenPlayer = (app: App, item: MediaItem, startMs: number) => Screen;
let playerFor: OpenPlayer | null = null;
/** player.ts says how a player is made (it imports this module, not the other way round). */
export function setPlayerFactory(f: OpenPlayer): void { playerFor = f; }

/** A notice over the screen that is up (the player has its own). */
function say(app: App, text: string): void {
  const top = app.top;
  if (!top) return;
  const old = top.el.querySelector(".wt-notice");
  if (old && old.parentNode) old.parentNode.removeChild(old);
  const el = h("div", { class: "p-notice wt-notice" }, h("span", { text }));
  top.el.appendChild(el);
  void el.offsetWidth;
  el.classList.add("on");
  setTimeout(() => el.classList.remove("on"), 3200);
  setTimeout(() => el.parentNode && el.parentNode.removeChild(el), 3600);
}

/** The app's hub (made on first use). `?demo&together=1`: a group with fictional members is open. */
export function togetherOf(app: App): TogetherHub {
  const had = hubs.get(app);
  if (had) return had;
  const demoOpen = app.demo && /[?&]together\b/.test(typeof location === "undefined" ? "" : location.search);
  const demo = app.demo ? new DemoGroupClient(demoOpen) : null;
  const host: HubHost = {
    identity: app.identity,
    servers: () => demo ? [DEMO_CFG] : (app.apis().filter((a) => a.kind === "jellyfin").map((a) => a.cfg as JellyfinLikeConfig)),
    client: (cfg) => demo ?? new SyncPlayClient(cfg, app.identity),
    item: (cfg, id) => demo ? Promise.resolve(demoItem(id)) : new JellyfinApi(cfg, app.identity).item(id),
    openPlayer: (item, startMs) => { if (playerFor) app.push(playerFor(app, item, startMs)); },
    say: (text) => say(app, text),
    blocked: kidsActive, // (read before the first screen; a setup that can't be read counts as on)
  };
  const hub = new TogetherHub(host);
  hubs.set(app, hub);
  let left = false;
  onKidsChange(() => { left = false; hub.blockChanged(); });
  const follow = () => { const t = app.top; hub.watch(!!t && !!t.offersGroups); };
  app.watch((e) => {
    if (e === "stack") follow();
    else if (e === "hidden") {
      hub.watch(false);
      // a TV app in the background shows nothing: out of the group (a browser tab plays on)
      if (platform !== "browser" && hub.active) { left = true; hub.leave(null, true); }
    } else {
      follow();
      if (left) { left = false; setTimeout(() => say(app, TOGETHER.left), 300); }
    }
  });
  app.onClosing(() => hub.leave(null, true));
  follow();
  return hub;
}
