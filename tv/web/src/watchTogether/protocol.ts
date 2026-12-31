/**
 * Jellyfin SyncPlay on the wire (Android core watch/SyncProtocol.kt, the same spec/cases/watch-together.json):
 * the WebSocket messages and the times in them. Read from the server's source (10.10.7 and 12.4:
 * Emby.Server.Implementations/SyncPlay, MediaBrowser.Model/SyncPlay) and checked against a 10.10.7
 * server. Pure.
 */
export const TICKS = 10_000;

export type GroupStateName = "Idle" | "Waiting" | "Paused" | "Playing";

export interface GroupInfo {
  id: string;
  name: string;
  state: GroupStateName;
  /** User names, as the server lists them. */
  people: string[];
  /** Server time (epoch ms). */
  updatedAt: number;
}

export interface QueueItem { itemId: string; playlistItemId: string }

export interface GroupQueue {
  reason: string;
  /** Server time (epoch ms) of the queue's last change. */
  updatedAt: number;
  items: QueueItem[];
  index: number;
  startMs: number;
}

export type CommandName = "Unpause" | "Pause" | "Stop" | "Seek";

/** "Do [name] at server time [when], at [posMs]". */
export interface GroupCommand { groupId: string; playlistItemId: string; when: number; posMs: number; name: CommandName; emittedAt: number }

export type GroupError = "gone" | "library" | "denied";

export type GroupMessage =
  | { type: "keepAlive"; timeoutSec: number }
  | { type: "command"; command: GroupCommand }
  | { type: "joined"; info: GroupInfo }
  | { type: "left" }
  | { type: "userJoined"; user: string }
  | { type: "userLeft"; user: string }
  | { type: "state"; state: GroupStateName; reason: string }
  | { type: "queue"; queue: GroupQueue }
  | { type: "error"; error: GroupError };

type J = Record<string, unknown>;
const obj = (v: unknown): J => (v && typeof v === "object" && !Array.isArray(v) ? (v as J) : {});
const str = (v: unknown): string => (typeof v === "string" ? v : "");
/** Guids come with and without dashes; compared without. */
export const guid = (v: unknown): string => str(v).replace(/-/g, "").toLowerCase();

/** "2026-01-02T03:04:05.1234567Z" → epoch ms (.NET sends up to seven decimals); NaN = no time. */
export function serverTime(v: unknown): number {
  const m = /^(\d{4})-(\d\d)-(\d\d)T(\d\d):(\d\d):(\d\d)(?:\.(\d+))?(?:Z|\+00:00)?$/.exec(str(v));
  if (!m) return NaN;
  return Date.UTC(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +m[6]) + Number(`${m[7] || ""}000`.slice(0, 3));
}

/** Epoch ms → what the server reads ("…05.123Z"). */
export const isoTime = (ms: number): string => new Date(Math.round(ms)).toISOString();

const STATES: GroupStateName[] = ["Idle", "Waiting", "Paused", "Playing"];
const stateOf = (v: unknown): GroupStateName => (STATES.indexOf(v as GroupStateName) >= 0 ? (v as GroupStateName) : "Idle");

/** A group as /SyncPlay/List and GroupJoined give it; null = not one. */
export function parseGroup(v: unknown): GroupInfo | null {
  const o = obj(v);
  const id = guid(o.GroupId);
  if (!id) return null;
  return {
    id, name: str(o.GroupName), state: stateOf(o.State),
    people: (Array.isArray(o.Participants) ? o.Participants : []).filter((p) => typeof p === "string" && p) as string[],
    updatedAt: serverTime(o.LastUpdatedAt) || 0,
  };
}

function parseQueue(o: J): GroupQueue {
  const items = (Array.isArray(o.Playlist) ? o.Playlist : []).map((x) => ({ itemId: guid(obj(x).ItemId), playlistItemId: guid(obj(x).PlaylistItemId) }));
  const index = typeof o.PlayingItemIndex === "number" ? o.PlayingItemIndex : -1;
  return {
    reason: str(o.Reason), updatedAt: serverTime(o.LastUpdate) || 0, items,
    index: index >= 0 && index < items.length ? index : -1,
    startMs: Math.max(0, Math.round(Number(o.StartPositionTicks ?? 0) / TICKS)),
  };
}

/** One WebSocket message; null = not about groups (or not understood). Never throws. */
export function parseMessage(text: string): GroupMessage | null {
  let o: J;
  try { o = obj(JSON.parse(text)); } catch { return null; }
  const d = obj(o.Data);
  if (o.MessageType === "ForceKeepAlive") return { type: "keepAlive", timeoutSec: typeof o.Data === "number" && o.Data > 0 ? o.Data : 60 };
  if (o.MessageType === "SyncPlayCommand") {
    const name = str(d.Command) as CommandName;
    const when = serverTime(d.When);
    if (["Unpause", "Pause", "Stop", "Seek"].indexOf(name) < 0 || isNaN(when)) return null;
    return { type: "command", command: { groupId: guid(d.GroupId), playlistItemId: guid(d.PlaylistItemId), when, posMs: Math.max(0, Math.round(Number(d.PositionTicks ?? 0) / TICKS)), name, emittedAt: serverTime(d.EmittedAt) || when } };
  }
  if (o.MessageType !== "SyncPlayGroupUpdate") return null;
  switch (d.Type) {
    case "GroupJoined": { const info = parseGroup(d.Data); return info ? { type: "joined", info } : null; }
    case "GroupLeft": case "NotInGroup": return { type: "left" };
    case "UserJoined": return { type: "userJoined", user: str(d.Data) };
    case "UserLeft": return { type: "userLeft", user: str(d.Data) };
    case "StateUpdate": return { type: "state", state: stateOf(obj(d.Data).State), reason: str(obj(d.Data).Reason) };
    case "PlayQueue": return { type: "queue", queue: parseQueue(obj(d.Data)) };
    case "GroupDoesNotExist": return { type: "error", error: "gone" };
    case "LibraryAccessDenied": return { type: "error", error: "library" };
    // (10.10 and older only)
    case "CreateGroupDenied": case "JoinGroupDenied": case "SyncPlayIsDisabled": return { type: "error", error: "denied" };
    default: return null;
  }
}

/** The user's `Policy.SyncPlayAccess`: what the feature may offer. */
export interface GroupAccess { create: boolean; join: boolean }
export function groupAccess(user: unknown): GroupAccess {
  const v = str(obj(obj(user).Policy).SyncPlayAccess);
  return { create: v === "CreateAndJoinGroups", join: v === "CreateAndJoinGroups" || v === "JoinGroups" };
}
