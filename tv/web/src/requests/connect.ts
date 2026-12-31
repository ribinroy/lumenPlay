/**
 * Settings → Servers → Requests: the sheets that connect a Seerr / Jellyseerr / Overseerr server
 * (Android ui/settings/RequestsConnect.kt; same order and texts). What a web app can do differs:
 *  - browser: the server sends no CORS headers, so only one on LumenPlay's own address works (a
 *    reverse proxy, tv/docker's SEERR_URL) — there the browser keeps its session cookie, and people
 *    sign in as themselves. Anything else is explained, never tried;
 *  - LG / Samsung: the packaged app may call the server but can't keep its session cookie
 *    (SameSite), so it takes the API key and the user to request as.
 */
import type { App } from "../app";
import { approveQuickConnect } from "../api/jellyfin";
import { BROWSER_BUILD } from "../buildTarget";
import { fieldsSheet, optionSheet, type Sheet, type SheetField, type SheetOption } from "../ui/sheet";
import { candidates, errorOf, findServer, RequestError, sameOrigin, signInLocal, signInMedia, signInPlex, signInQuickConnect, usersFor } from "./client";
import { requestsHub } from "./hub";
import { type RequestConnection, type RequestServerInfo } from "./rules";

export const REQUESTS_TITLE = "Requests";
export const REQUESTS_ROW_HINT = "Ask for movies and shows you don't have, through Seerr, Jellyseerr or Overseerr.";
export const REQUESTS_SIGNED_OUT = "Signed out";
export const connectedLine = (c: RequestConnection): string => `${c.info.name} as ${c.user.name}` + (c.auth.type === "key" ? " (API key)" : "");

const ADDRESS_HINT = "The Seerr, Jellyseerr or Overseerr you run at home. Requests go to it; it decides what happens next.";
const BROWSER_HINT = "The Seerr, Jellyseerr or Overseerr you run at home. In a browser it has to be reachable on the same address as LumenPlay (a reverse proxy, or SEERR_URL of the Docker image).";
export const OTHER_ORIGIN = "A web page can't talk to this address: request servers don't allow other sites. Put it behind the same address as LumenPlay (see README → Requests), or use LumenPlay on your TV or Android device.";
const TV_BLOCKED = "Couldn't reach the request server. Check the address and that it's on. If both are right, this TV doesn't let apps talk to request servers: use LumenPlay on an Android device.";
const PASSWORD_HINT = "Sent once to the request server and never stored.";
const TV_KEY_NOTE = "This TV's web apps can't keep a request server's user sign-in, so it needs the API key. The key has admin rights there: use one only on a TV you trust.";

/** The self-hosted copy's own request server (config.js `requestsUrl`, tv/docker SEERR_URL), as an absolute address. Pure. */
export function siteRequestServer(raw: unknown, base: string): string {
  if (typeof raw !== "string" || !raw.trim()) return "";
  try { const u = new URL(raw.trim(), base); return /^https?:$/.test(u.protocol) ? (u.origin + u.pathname).replace(/\/+$/, "") : ""; } catch { return ""; }
}

export interface ConnectHost {
  app: App;
  el: HTMLElement;
  /** The open sheet (null once it closed). */
  setSheet(s: Sheet | null): void;
  /** Focus back on the row, redrawn. */
  back(): void;
  openRequests(): void;
}

export function openRequestsConnect(o: ConnectHost): void {
  const hub = requestsHub(o.app);

  function options(title: string, sub: string, opts: SheetOption[], onPick: (id: string) => void): void {
    o.setSheet(optionSheet(o.el, title, sub, opts, [], onPick, () => { o.setSheet(null); o.back(); }));
  }
  /** [submit] → an error to show, or the next step (run once this sheet has closed; null = done). */
  function fields(title: string, hint: string, list: SheetField[], label: string, submit: (v: string[]) => Promise<(() => void) | null>): void {
    let next: (() => void) | null = null;
    o.setSheet(fieldsSheet(o.el, title, hint, list, label,
      (v) => submit(v).then((n) => { next = n; return null; }, (e) => errorOf(e)),
      () => { o.setSheet(null); o.back(); if (next) next(); }));
  }
  const connect = (c: RequestConnection): null => { hub.connect(c); return null; };

  function address(): void {
    const initial = BROWSER_BUILD ? siteRequestServer((window as unknown as { LUMENPLAY_CONFIG?: { requestsUrl?: unknown } }).LUMENPLAY_CONFIG?.requestsUrl, location.href) : "";
    fields("Connect a request server", BROWSER_BUILD ? BROWSER_HINT : ADDRESS_HINT,
      [{ label: "Address", placeholder: BROWSER_BUILD ? `${location.origin}/lumenplay/seerr` : "192.168.0.20:5055", initial }], "Connect", async ([typed]) => {
        // (never tried: the browser would refuse the answer, and "couldn't reach" would mislead)
        const here = BROWSER_BUILD ? candidates(typed).filter((u) => sameOrigin(u))[0] : typed;
        if (BROWSER_BUILD && typed.trim() && !here) throw plain(OTHER_ORIGIN);
        // (no answer at all: on a TV its web engine may be why — these servers send no CORS headers)
        const info = await findServer(here || "").catch((e) => { throw !BROWSER_BUILD && e instanceof RequestError && e.blocked ? plain(TV_BLOCKED) : e; });
        return () => (BROWSER_BUILD ? ways(info) : apiKey(info));
      });
  }

  function ways(info: RequestServerInfo): void {
    const media = !info.mediaLogin || info.mediaServer === "NONE" ? null : info.mediaServer === "PLEX" ? "Plex" : info.mediaServer === "JELLYFIN" ? "Jellyfin" : "Emby";
    const opts: SheetOption[] = [];
    if (media === "Plex") opts.push({ id: "plex", label: "Continue with your Plex account", sub: "The one LumenPlay is signed in with." });
    if (media === "Jellyfin") opts.push({ id: "quick", label: "Continue with your Jellyfin account", sub: "The one LumenPlay is signed in with." });
    if (media === "Jellyfin" || media === "Emby") opts.push({ id: "media", label: `${media} username and password` });
    if (info.localLogin) opts.push({ id: "local", label: "Email and password", sub: "An account of the request server itself." });
    const secret = (label: string): SheetField[] => [{ label, placeholder: "" }, { label: "Password", placeholder: "", secret: true }];
    options(`Sign in to ${info.name}`, opts.length ? "Requests are made in your name." : "This server has every sign-in LumenPlay can use turned off.", opts, (id) => {
      if (id === "plex") {
        fields("Continue with Plex", `Your Plex sign-in is sent to ${info.url}, which checks it with plex.tv. Continue only if you trust this server.`, [], "Continue", async () => {
          const c = o.app.store.server("plex");
          const token = c && c.kind === "plex" ? c.accountToken : undefined;
          if (!token) throw plain(c ? "Sign in to Plex again in LumenPlay first: this browser no longer has your plex.tv sign-in." : "Connect Plex in LumenPlay first.");
          return connect(await signInPlex(info, token));
        });
      } else if (id === "quick") {
        fields("Continue with Jellyfin", `LumenPlay lets ${info.url} sign in as you through Jellyfin's Quick Connect. Continue only if you trust this server.`, [], "Continue", async () => {
          const c = o.app.store.server("jellyfin");
          if (!c) throw plain("Connect Jellyfin in LumenPlay first.");
          return connect(await signInQuickConnect(info, async (code) => {
            const r = await approveQuickConnect(c.baseUrl, o.app.identity, c.token, code);
            return r.outcome === "approved" ? null : "Your Jellyfin server didn't accept the sign-in. Does the request server use the same one?";
          }));
        });
      } else if (id === "media") fields(`Sign in with ${media}`, PASSWORD_HINT, secret("Username"), "Sign in", async ([u, p]) => connect(await signInMedia(info, u, p)));
      else fields(`Sign in to ${info.name}`, PASSWORD_HINT, secret("Email"), "Sign in", async ([u, p]) => connect(await signInLocal(info, u, p)));
    });
  }

  function apiKey(info: RequestServerInfo): void {
    fields("API key", TV_KEY_NOTE, [{ label: "API key", placeholder: "From the server's settings", secret: true }], "Continue", async ([key]) => {
      const users = await usersFor(info, key);
      return () => options("Who are you?", "Requests are made as this user.", users.map((u) => ({ id: String(u.id), label: u.name })), (id) => {
        const user = users.filter((u) => String(u.id) === id)[0];
        hub.connect({ info, user, auth: { type: "key", key: key.trim() } });
        o.back();
      });
    });
  }

  const c = hub.stored;
  if (!c) { address(); return; }
  const opts: SheetOption[] = hub.connected ? [{ id: "mine", label: "My requests", sub: "What you asked for, and where it stands." }] : []; // (not in Kids)
  if (hub.signedOut) opts.push({ id: "again", label: "Sign in again", sub: c.info.url });
  opts.push({ id: "other", label: "Connect another server" }, { id: "forget", label: "Disconnect", sub: "Your requests stay on the server." });
  options(REQUESTS_TITLE, connectedLine(c), opts, (id) => {
    if (id === "mine") o.openRequests();
    else if (id === "again") { if (BROWSER_BUILD) ways(c.info); else apiKey(c.info); }
    else if (id === "other") address();
    else { hub.disconnect(); o.back(); }
  });
}

/** An error whose text is shown as it is. */
const plain = (text: string): RequestError => new RequestError(0, text);
