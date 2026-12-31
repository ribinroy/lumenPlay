/**
 * One Jellyfin server's SyncPlay: the REST calls and the WebSocket (Android core
 * watch/SyncPlayClient.kt). Both name the same device: the server ties the group to the session
 * (app + device id) that holds the socket.
 *
 * The socket's token: a browser can't put headers on a WebSocket, so it goes in the address as
 * `ApiKey` — the parameter Jellyfin documents for this and every version accepts (the app's image
 * and stream addresses do the same). It passes the cleartext guard first (ws:// counts as
 * http://), and a browser never follows a redirect of a WebSocket. Android sends it as a header.
 * Nothing here logs an address.
 */
import { authHeaders, type Identity } from "../api/jellyfin";
import { guardCleartext, HttpError, json, qs, request } from "../http";
import type { JellyfinLikeConfig } from "../store";
import { groupAccess, isoTime, parseGroup, parseMessage, serverTime, TICKS, type GroupAccess, type GroupInfo, type GroupMessage } from "./protocol";

export interface GroupSocket { close(): void }

export interface SocketEvents {
  /** Connected: the server has tied the socket to this device's session. */
  open(): void;
  message(m: GroupMessage): void;
  /** Gone (refused, dropped, or silent for too long). Said once; not after [GroupSocket.close]. */
  down(): void;
}

/** No sign of life this long after a KeepAlive: the connection is dead. */
const SILENT_MS = 10_000;
const CONNECT_MS = 12_000;

export class SyncPlayClient {
  constructor(readonly cfg: JellyfinLikeConfig, private id: Identity, private makeSocket: (url: string) => WebSocket = (u) => new WebSocket(u)) {}

  private headers(body: boolean): Record<string, string> {
    return { ...authHeaders("jellyfin", this.id, this.cfg.token), ...(body ? { "Content-Type": "application/json" } : {}) };
  }
  private get<T>(path: string, params: Record<string, string | number | undefined> = {}): Promise<T> {
    return json<T>(`${this.cfg.baseUrl}/${path}${qs(params)}`, { headers: this.headers(false), timeoutMs: 10_000 });
  }
  private async post(path: string, body: unknown = {}, keepalive = false): Promise<void> {
    const res = await request(`${this.cfg.baseUrl}/SyncPlay/${path}`, { method: "POST", headers: this.headers(true), body: JSON.stringify(body), timeoutMs: 10_000, keepalive });
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  }

  /** What this user may do (Policy.SyncPlayAccess). */
  async access(): Promise<GroupAccess> { return groupAccess(await this.get<unknown>("Users/Me")); }
  /** The open groups whose titles this user may all watch (the server leaves out the others). */
  async list(): Promise<GroupInfo[]> {
    const o = await this.get<unknown>("SyncPlay/List");
    return (Array.isArray(o) ? o : []).map(parseGroup).filter((g): g is GroupInfo => !!g);
  }
  /** GET /GetUtcTime: when the server got the request and answered it (its clock). */
  async time(): Promise<[number, number]> {
    const o = await this.get<Record<string, unknown>>("GetUtcTime");
    const a = serverTime(o.RequestReceptionTime), b = serverTime(o.ResponseTransmissionTime);
    if (isNaN(a) || isNaN(b)) throw new Error("GetUtcTime: no time");
    return [a, b];
  }
  create(name: string): Promise<void> { return this.post("New", { GroupName: name }); }
  join(groupId: string): Promise<void> { return this.post("Join", { GroupId: groupId }); }
  leave(closing = false): Promise<void> { return this.post("Leave", {}, closing); }
  setQueue(ids: string[], startMs: number): Promise<void> { return this.post("SetNewQueue", { PlayingQueue: ids, PlayingItemPosition: 0, StartPositionTicks: Math.round(startMs) * TICKS }); }
  setItem(playlistItemId: string): Promise<void> { return this.post("SetPlaylistItem", { PlaylistItemId: playlistItemId }); }
  next(playlistItemId: string): Promise<void> { return this.post("NextItem", { PlaylistItemId: playlistItemId }); }
  pause(): Promise<void> { return this.post("Pause"); }
  unpause(): Promise<void> { return this.post("Unpause"); }
  seek(posMs: number): Promise<void> { return this.post("Seek", { PositionTicks: Math.round(posMs) * TICKS }); }
  ping(ms: number): Promise<void> { return this.post("Ping", { Ping: ms }); }
  /** [what] Ready / Buffering, at [serverNow] on the server's clock. */
  report(what: "Ready" | "Buffering", serverNow: number, posMs: number, playing: boolean, playlistItemId: string): Promise<void> {
    return this.post(what, { When: isoTime(serverNow), PositionTicks: Math.round(posMs) * TICKS, IsPlaying: playing, PlaylistItemId: playlistItemId });
  }

  /** The ids of [episodeId] and the episodes after it (at most [limit]); just itself when the server can't say. */
  async episodesFrom(seriesId: string, episodeId: string, limit = 100): Promise<string[]> {
    try {
      const o = await this.get<{ Items?: Array<{ Id?: string }> }>(`Shows/${encodeURIComponent(seriesId)}/Episodes`, { UserId: this.cfg.userId, StartItemId: episodeId, Limit: limit });
      const ids = (o.Items ?? []).map((x) => String(x.Id ?? "")).filter(Boolean);
      return ids[0] === episodeId ? ids : [episodeId];
    } catch { return [episodeId]; }
  }

  connect(ev: SocketEvents): GroupSocket {
    const url = `${this.cfg.baseUrl}/socket${qs({ ApiKey: this.cfg.token, deviceId: this.id.deviceId })}`;
    let ws: WebSocket | null = null;
    let done = false;
    let opened = false;
    let beat: ReturnType<typeof setInterval> | undefined;
    let watchdog: ReturnType<typeof setTimeout> | undefined;
    const end = (tell: boolean) => {
      if (done) return;
      done = true;
      if (beat) clearInterval(beat);
      if (watchdog) clearTimeout(watchdog);
      try { if (ws) ws.close(); } catch { /* */ }
      if (tell) ev.down();
    };
    const alive = () => { if (watchdog) { clearTimeout(watchdog); watchdog = undefined; } };
    try {
      guardCleartext(url, {}); // a token never goes over plain ws:// to a public host
      ws = this.makeSocket(url.replace(/^http/i, "ws"));
    } catch { setTimeout(() => end(true), 0); return { close: () => end(false) }; }
    const sock = ws;
    watchdog = setTimeout(() => end(true), CONNECT_MS);
    sock.onmessage = (e: MessageEvent) => {
      if (done) return;
      alive();
      const m = typeof e.data === "string" ? parseMessage(e.data) : null;
      if (!opened) {
        // the server's first word (ForceKeepAlive) comes once the session holds this socket
        opened = true;
        const every = Math.max(5, m && m.type === "keepAlive" ? m.timeoutSec / 2 : 30) * 1000;
        beat = setInterval(() => {
          if (!watchdog) watchdog = setTimeout(() => end(true), SILENT_MS);
          try { sock.send('{"MessageType":"KeepAlive"}'); } catch { end(true); }
        }, every);
        ev.open();
      }
      if (m && m.type !== "keepAlive") ev.message(m);
    };
    sock.onclose = () => end(true);
    sock.onerror = () => end(true);
    return { close: () => end(false) };
  }
}
