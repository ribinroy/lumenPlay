/**
 * Play on a card (the remote's Play key, a card menu's "Play"): one shared path for Home,
 * Movies / Shows, a collection and Search. A show first resolves its first episode (a GET), so
 * a second press while that is in flight is dropped, and the player opens only if the screen
 * that asked is still on top — otherwise two players could open (Samsung AVPlay is one per app)
 * or a player could open over a screen the user already left.
 */
import type { App, Screen } from "../app";
import type { MediaItem } from "../model";
import { playerScreen } from "./player";

const inFlight = new WeakMap<App, true>();

/** Resolves when the player opened (true) or the press was dropped (false). */
export async function playItem(
  app: App, item: MediaItem, owner: Screen,
  make: (app: App, item: MediaItem) => Screen = playerScreen,
): Promise<boolean> {
  if (inFlight.has(app) || app.top !== owner) return false;
  inFlight.set(app, true);
  try {
    let target: MediaItem | null = item;
    if (item.type === "show" && !app.demo) {
      const api = app.apis().filter((a) => a.kind === item.kind)[0];
      target = api ? await api.firstEpisode(item).catch(() => null) : null;
    }
    if (!target || app.top !== owner) return false;
    app.push(make(app, target));
    return true;
  } finally {
    inFlight.delete(app);
  }
}
