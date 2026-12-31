/**
 * The connected request server for the whole app (Android data/RequestsHub.kt): the stored
 * connection, its calls, and "a request was made / cancelled". Without one, [connected] is false
 * and nothing about requests shows outside Settings.
 */
import type { App } from "../app";
import type { MediaItem } from "../model";
import { asTitle, sameTitle, serverOf } from "../titleIdentity";
import { demoSearchSources } from "../demoBrowse";
import { RequestClient, RequestError, type RequestBackend } from "./client";
import { DemoRequests } from "./demo";
import { refId, type MyRequest, type RequestConnection, type RequestQuotas, type RequestRef, type RequestTitle } from "./rules";

export class RequestsHub {
  private backend: RequestBackend | null;
  private listeners: Array<() => void> = [];
  private sending: Record<string, true> = {};
  /** The server refused our sign-in: Settings asks to connect again. */
  signedOut = false;

  constructor(private app: Pick<App, "demo" | "store">) {
    // `?demo&requests=0`: the demo without a request server
    const c = app.demo ? null : decodeConnection(app.store.requestServer());
    this.backend = app.demo ? (/[?&]requests=0\b/.test(location.search) ? null : new DemoRequests()) : c && new RequestClient(c);
  }

  get connection(): RequestConnection | null { return this.backend ? this.backend.connection : null; }
  get connected(): boolean { return !!this.backend; }
  get name(): string { const c = this.connection; return c ? c.info.name : ""; }

  /** Told after a request, a cancel, a (dis)connect. Returns the unsubscribe. */
  onChange(fn: () => void): () => void {
    this.listeners.push(fn);
    return () => { this.listeners = this.listeners.filter((x) => x !== fn); };
  }
  private changed(): void { for (const fn of this.listeners.slice()) fn(); }

  private async ask<T>(call: (b: RequestBackend) => Promise<T>): Promise<T> {
    const b = this.backend;
    if (!b) throw new RequestError(0, "No request server is connected.");
    try {
      const r = await call(b);
      if (b === this.backend) this.signedOut = false;
      return r;
    } catch (e) {
      if (b === this.backend && e instanceof RequestError && e.signedOut) this.signedOut = true;
      throw e;
    }
  }

  search(q: string): Promise<MediaItem[]> { return this.ask((b) => b.search(q)); }
  trending(): Promise<MediaItem[]> { return this.ask((b) => b.trending()); }
  details(ref: RequestRef): Promise<RequestTitle> { return this.ask((b) => b.details(ref)); }
  mine(): Promise<MyRequest[]> { return this.ask((b) => b.mine()); }
  quotas(): Promise<RequestQuotas> { return this.ask((b) => b.quotas()); }

  /** Home's "My requests": one card per title, however many requests it has. */
  async mineRow(): Promise<MediaItem[]> {
    const items = (await this.mine()).map((r) => r.item);
    return items.filter((it, i) => items.findIndex((x) => x.id === it.id) === i);
  }

  /**
   * Ask the server for [t] — it may start a download. False = a request for this title is still
   * on its way (a second press, another screen): nothing is sent.
   */
  async request(t: RequestTitle, seasons: number[], is4k: boolean): Promise<boolean> {
    const id = refId(t.ref);
    if (this.sending[id]) return false;
    this.sending[id] = true;
    try { await this.ask((b) => b.request(t, seasons, is4k)); } finally { delete this.sending[id]; }
    this.changed();
    return true;
  }

  async cancel(id: number): Promise<void> { await this.ask((b) => b.cancel(id)); this.changed(); }

  /** Permissions and the server's switches as they are now (they may have changed since sign-in). */
  async refresh(): Promise<void> {
    const before = this.backend;
    let fresh: RequestConnection;
    try { fresh = await this.ask((b) => b.refreshed()); } catch { return; }
    if (this.app.demo || !before || before !== this.backend || fresh.user.id !== before.connection.user.id) return;
    if (JSON.stringify(fresh) === JSON.stringify(before.connection)) return;
    this.app.store.setRequestServer(JSON.stringify(fresh));
    this.backend = new RequestClient(fresh);
  }

  connect(c: RequestConnection): void {
    if (this.app.demo) return;
    const old = this.backend;
    this.signedOut = false;
    this.app.store.setRequestServer(JSON.stringify(c));
    this.backend = new RequestClient(c);
    // (a session on the same server is the browser's one cookie: signing the old one out would end the new one)
    if (old && old.connection.info.url !== c.info.url) void old.signOut();
    this.changed();
  }

  disconnect(): void {
    const old = this.backend;
    this.signedOut = false;
    this.backend = null;
    if (!this.app.demo) { this.app.store.setRequestServer(null); if (old) void old.signOut(); }
    this.changed();
  }
}

/** A stored connection; null for anything that isn't one. */
export function decodeConnection(raw: string | null): RequestConnection | null {
  try {
    const c = JSON.parse(raw || "null") as RequestConnection | null;
    if (!c || typeof c.info.url !== "string" || typeof c.info.name !== "string" || typeof c.user.id !== "number" || typeof c.user.permissions !== "number") return null;
    if (c.auth.type !== "session" && !(c.auth.type === "key" && typeof c.auth.key === "string")) return null;
    return c;
  } catch { return null; }
}

const hubs: Array<[App, RequestsHub]> = [];
export function requestsHub(app: App): RequestsHub {
  for (const [a, hub] of hubs) if (a === app) return hub;
  const hub = new RequestsHub(app);
  hubs.push([app, hub]);
  return hub;
}

/** The user's own copies of a request title on their servers (its first copy, the others as versions); null = none has it. */
export async function ownedCopy(app: App, item: MediaItem): Promise<MediaItem | null> {
  const sources = app.demo ? demoSearchSources() : app.apis().map((a) => ({ search: (q: string, n: number) => a.search(q, n) }));
  const lists = await Promise.all(sources.map((s) => s.search(item.title, 30).then((r) => (Array.isArray(r) ? r : r.items), () => [] as MediaItem[])));
  const copies: MediaItem[] = [];
  for (const list of lists) for (const x of list) if (x.type === item.type && sameTitle(item, x) && !copies.some((c) => serverOf(c) === serverOf(x))) copies.push(x);
  return copies.length ? asTitle(copies) : null;
}
