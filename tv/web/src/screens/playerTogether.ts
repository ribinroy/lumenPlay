/**
 * Watch together in the player (Android player/PlayerTogether.kt): while in a group, play, pause,
 * seeks and the next title are requests to the group (src/watchTogether/hub.ts) and the group
 * drives this player; the chip in the controls row shows how many are watching and opens the
 * sheet (start / join / who's here / leave).
 */
import type { App } from "../app";
import type { MediaItem } from "../model";
import { togetherOf } from "../watchTogether/appHub";
import { TOGETHER, type OpenGroup, type PlayerPort } from "../watchTogether/hub";
import { JellyfinApi } from "../api/jellyfin";

export interface TogetherRow { label: string; tag?: string; info?: boolean; pick?: () => void }

export function playerTogether(o: { app: App; item: MediaItem; port: PlayerPort; startAt: () => number; changed: () => void }) {
  const hub = togetherOf(o.app);
  const mayHave = o.item.kind === "jellyfin" && o.item.type !== "other" && o.item.type !== "show";
  let nextItem: MediaItem | null = null;
  let nextFor: string | null = null;
  const off = hub.onChange(() => o.changed());
  void hub.prime().then(() => o.changed());
  const here = (): OpenGroup[] => hub.groups.filter((g) => g.cfg.serverId === o.item.serverId);
  return {
    hub,
    /** The player is built: the group may drive it. */
    attach: () => hub.attach(o.port),
    /** In a group (or getting back into it): the speed stays 1×, nothing skips or prepares by itself. */
    active: () => hub.active,
    /** The chip shows: the title is Jellyfin's and the user may create or join, or a group is on. */
    offered: () => hub.active || (mayHave && (hub.access(o.item.serverId).create || (hub.access(o.item.serverId).join && here().length > 0))),
    chip: () => (hub.link === "starting" ? "Starting…" : hub.link === "reconnecting" ? "Reconnecting…" : hub.active ? `${Math.max(1, hub.people.length)} watching` : "Together"),
    start(): void { void hub.create(o.item, o.startAt); },
    toggle: () => hub.toggle(),
    seek: (ms: number) => hub.seek(ms),
    next: () => hub.next(),
    playItem: (i: MediaItem) => hub.playItem(i),
    leave: (text?: string) => hub.leave(text ?? null),
    /** The queue's next title for the Up Next card ([own] = the one the player found itself). */
    upNext(own: MediaItem | null): MediaItem | null {
      const id = hub.nextId;
      if (!id) return null;
      if (own && own.id.replace(/-/g, "").toLowerCase() === id) return own;
      if (nextFor !== id) {
        nextFor = id;
        nextItem = null;
        const api = o.app.apis().filter((a) => a.kind === "jellyfin" && a.cfg.serverId === o.item.serverId)[0];
        if (api instanceof JellyfinApi) api.item(id).then((i) => { if (nextFor === id) nextItem = i; }, () => undefined);
      }
      return nextItem;
    },
    rows(): TogetherRow[] {
      if (hub.active) {
        const me = hub.people.map((p) => ({ label: p, info: true }) as TogetherRow);
        return me.concat({ label: "Leave the group", pick: () => hub.leave(TOGETHER.left) });
      }
      const rows: TogetherRow[] = [];
      if (mayHave && hub.access(o.item.serverId).create) rows.push({ label: "Start a group", pick: () => { void hub.create(o.item, o.startAt); } });
      return rows.concat(here().map((g) => ({ label: `Join ${g.info.name}`, tag: watchingText(g.info.people.length), pick: () => { void hub.join(g); } })));
    },
    refresh: () => hub.refresh(),
    destroy(): void { off(); hub.detach(o.port); },
  };
}

export const watchingText = (n: number): string => `${n} watching`;
