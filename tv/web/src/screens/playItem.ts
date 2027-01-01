/**
 * Play on a card (the remote's Play key, a card menu's "Play"): one shared path for Home,
 * Movies / Shows, a collection and Search. A show first resolves its first episode (a GET), so
 * a second press while that is in flight is dropped, and the player opens only if the screen
 * that asked is still on top — otherwise two players could open (Samsung AVPlay is one per app)
 * or a player could open over a screen the user already left.
 */
import type { App, Screen } from "../app";
import type { MediaItem } from "../model";
import { isInProgress } from "../policies";
import { cardCopy } from "../titleFiles";
import { playerScreen, START_AUTO } from "./player";

const inFlight = new WeakMap<App, true>();

/** Resolves when the player opened (true) or the press was dropped (false). */
export async function playItem(
  app: App, item: MediaItem, owner: Screen,
  make: (app: App, item: MediaItem, startMs: number) => Screen = playerScreen,
  /** Where to start; [START_AUTO] applies Settings → Resume (Ask: the player asks first). */
  startMs: number = START_AUTO,
): Promise<boolean> {
  if (inFlight.has(app) || app.top !== owner) return false;
  inFlight.set(app, true);
  try {
    // (one in progress goes on in the copy it was started in)
    const fresh = item.fileId === undefined && (startMs === 0 || !isInProgress(item));
    const card = fresh ? cardCopy(app, item) : item;
    let target: MediaItem | null = card;
    if (item.type === "show" && !app.demo) {
      // every shown server, an offline one too: if it answers after all, the title plays
      const api = app.allApis().filter((a) => a.kind === item.kind)[0];
      target = api ? await api.firstEpisode(item).catch(() => null) : null;
    }
    if (!target || app.top !== owner) return false;
    app.push(make(app, target, target === card ? startMs : START_AUTO));
    return true;
  } finally {
    inFlight.delete(app);
  }
}
