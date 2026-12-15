/**
 * The sign-in flows of first run / Settings → Add a server, without any DOM (Android
 * settings/connect/ConnectFlows.kt): Plex PIN (plex.tv/link) → server pick, Jellyfin Quick
 * Connect on a server found on the network or typed in, Jellyfin user name + password, and Emby
 * (address + user + password; the password is used once, never stored). screens/onboarding.ts
 * renders [SignIn]'s state and calls its actions; every state change calls [onChange].
 */
import type { App } from "./app";
import * as jf from "./api/jellyfin";
import * as plex from "./api/plex";
import { BROWSER_BUILD } from "./buildTarget";
import { scanForServers, type Scan } from "./discover";
import { CLEARTEXT_MESSAGE, CleartextBlocked, cleartextAllowed, normalizeUrl } from "./http";
import { blockedByPage, blockedReason, pageAwareUrl, plexBlocked, reachableFromPage, type Blocked } from "./mixedContent";
import { PollFailures } from "./signInPoll";
import { recentAddress, recentKey, type RecentServer } from "./recentServers";

/** One pane's sign-in state (CodeState). */
export type CodeState =
  | { t: "idle" }
  | { t: "loading" }
  | { t: "code"; code: string; expiresAt: number }
  | { t: "pick"; servers: plex.PlexServerChoice[] }
  | { t: "success"; user: string; detail: string }
  // [blocked] (browser build): the browser's security stopped it — the pane explains instead of [message]
  | { t: "error"; message: string; retry: boolean; blocked?: Blocked | null };

/** A server in the list: found on the network, typed in, or [recent] (one of the last connected to; listed first, forgettable). */
export interface FoundServer { name: string; url: string; address: string; emby: boolean; id?: string; recent?: boolean }
export interface Discovery { searching: boolean; servers: FoundServer[]; selected: string | null }

/**
 * A form's answer (typed address, password, Emby): null = done, else a message — or, in the
 * browser build, the browser blocked the server (the screen shows its explanation).
 */
export type SignInError = string | { blocked: Blocked } | null;

export const PIN_LIFETIME_MS = 15 * 60_000;
export const QC_LIFETIME_MS = 10 * 60_000;
const POLL_MS = 2000;

/** Demo mode: fictional servers and codes (screenshots), nothing on the network. */
const DEMO_JF: FoundServer = { name: "Media Room", url: "http://192.168.0.20:8096", address: "192.168.0.20:8096", emby: false };
/** Demo mode's recent servers (Android JellyfinConnect.DEMO_RECENTS). */
export const DEMO_RECENTS: RecentServer[] = [
  { kind: "jellyfin", url: "https://jellyfin.example.com", name: "Cloud Library", id: "demo-cloud" },
  { kind: "jellyfin", url: "http://192.168.0.31:8096", name: "Grandma's House", id: "demo-grandma" },
];
const DEMO_PLEX_CODE = "N687";
const DEMO_JF_CODE = "427143";

export interface SignInOptions {
  /** What the deployment offers (siteConfig): without Jellyfin / Emby the network isn't searched. */
  offerPlex: boolean;
  offerJf: boolean;
  offerEmby: boolean;
  /** One fixed Jellyfin server (siteConfig.jellyfinUrl): no search, no picker, no typed address. */
  fixedJf: string | null;
}

const sleep = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));
const blocked = (url: string, e: unknown): SignInError => {
  const b = BROWSER_BUILD ? blockedReason(url, e) : null;
  return b ? { blocked: b } : null;
};
const typedUrl = (raw: string): string | null => (BROWSER_BUILD ? pageAwareUrl(raw) : normalizeUrl(raw));
const failure = (e: unknown, fallback: string): string =>
  e instanceof CleartextBlocked ? CLEARTEXT_MESSAGE : e instanceof Error && e.message && !/^HTTP/.test(e.message) ? e.message : fallback;

export class SignIn {
  plex: CodeState = { t: "idle" };
  jf: CodeState = { t: "idle" };
  readonly disc: Discovery = { searching: false, servers: [], selected: null };
  /** The code panes are on screen: the first Jellyfin server found starts its code at once. */
  codesShown = false;

  private alive = true;
  private scan: Scan | null = null;
  private autoStartWanted = false;
  private plexRun = 0;
  private plexToken = "";
  private jfRun = 0;

  constructor(private app: Pick<App, "identity" | "store" | "demo">, private opts: SignInOptions, private onChange: () => void) {}

  /** The Jellyfin servers found (Emby ones are kept for the Emby form's address). */
  jfServers(): FoundServer[] { return this.disc.servers.filter((s) => !s.emby); }
  /** The first Emby server found (pre-fills the Emby form). */
  firstEmby(): FoundServer | undefined { return this.disc.servers.filter((s) => s.emby)[0]; }
  /** The Jellyfin server a password sign-in goes to without asking: the fixed or selected one. */
  knownJf(): string | null { return this.opts.fixedJf || this.disc.selected; }

  // ── discovery (Jellyfin / Emby on the LAN) ─────────────────────────────────────────────

  discover(autoStart: boolean): void {
    const { fixedJf } = this.opts;
    if (autoStart) this.autoStartWanted = true;
    if (fixedJf) {
      this.add({ name: "Jellyfin", url: fixedJf, address: fixedJf.replace(/^https?:\/\//, ""), emby: false });
      this.disc.selected = fixedJf;
      if (this.autoStartWanted && this.jf.t === "idle") this.jfStart(fixedJf);
      return;
    }
    if (!this.opts.offerJf && !this.opts.offerEmby) return;
    const disc = this.disc;
    if (disc.searching) return;
    this.seedRecents();
    // the newest recent Jellyfin server is picked (as on Android) until the user picks another;
    // the demo keeps its "Media Room" (Android's demo too)
    if (!disc.selected && !this.app.demo) {
      disc.selected = this.jfServers().filter((x) => x.recent)[0]?.url ?? null;
      if (disc.selected && (this.codesShown || this.autoStartWanted) && this.jf.t === "idle") this.jfStart(disc.selected);
    }
    disc.searching = true;
    const finish = () => {
      disc.searching = false;
      if (!disc.selected) disc.selected = this.jfServers()[0]?.url ?? null;
      if (this.autoStartWanted && disc.selected && this.jf.t === "idle") this.jfStart(disc.selected);
      this.changed();
    };
    if (this.app.demo) { setTimeout(() => { if (!this.alive) return; this.add(DEMO_JF); if (!disc.selected) disc.selected = DEMO_JF.url; finish(); }, 500); return; }
    this.scan = scanForServers((f) => {
      this.add({ name: f.info.name, url: f.url, address: `${f.host}:${f.url.split(":").pop()}`, emby: f.emby, id: f.info.id || undefined });
      // the first Jellyfin server found is picked (and its code started) straight away
      if (!disc.selected && !f.emby) {
        disc.selected = f.url;
        if ((this.codesShown || this.autoStartWanted) && this.jf.t === "idle") this.jfStart(f.url);
      }
      this.changed();
    }, () => { /* no LAN address: type it */ });
    void this.scan.done.then(() => { if (this.alive) finish(); });
  }

  /** Adds [s] unless the list has it already (same address, or the same server id and kind). */
  private add(s: FoundServer): void {
    const dup = this.disc.servers.some((x) => recentKey(x.url) === recentKey(s.url) || (!!s.id && x.id === s.id && x.emby === s.emby));
    if (!dup) this.disc.servers.push(s);
  }

  /** The recent servers go first in the list (newest first), before the network search adds the others. */
  private seedRecents(): void {
    if (this.opts.fixedJf) return;
    const recents = this.app.demo ? DEMO_RECENTS : this.app.store.recentServers();
    const seeded: FoundServer[] = recents
      .filter((r) => (r.kind === "jellyfin" ? this.opts.offerJf : this.opts.offerEmby))
      .map((r) => ({ name: r.name || recentAddress(r.url), url: r.url, address: recentAddress(r.url), emby: r.kind === "emby", id: r.id, recent: true }));
    const rest = this.disc.servers.filter((x) => !x.recent && !seeded.some((r) => recentKey(r.url) === recentKey(x.url) || (!!r.id && r.id === x.id && r.emby === x.emby)));
    this.disc.servers.splice(0, this.disc.servers.length, ...seeded, ...rest);
  }

  /** Takes a recent Jellyfin server off the list (and off storage); a server still answering on the network comes back with the next search. */
  forgetRecent(url: string): void {
    if (!this.app.demo) this.app.store.forgetServer("jellyfin", url);
    const k = recentKey(url);
    const keep = this.disc.servers.filter((s) => !(s.recent && !s.emby && recentKey(s.url) === k));
    this.disc.servers.splice(0, this.disc.servers.length, ...keep);
    if (this.disc.selected && !keep.some((s) => s.url === this.disc.selected)) { this.jfCancel(); this.disc.selected = null; }
    this.changed();
  }

  /** Remembers a server signed in to / typed in and answering (not in demo mode, not the site's fixed server). */
  private remember(kind: "jellyfin" | "emby", url: string, name: string, id: string | undefined): void {
    if (this.app.demo || this.opts.fixedJf) return;
    this.app.store.rememberServer({ kind, url, name, id });
  }

  /** A server picked in the list: its code starts. */
  select(url: string): void {
    this.disc.selected = url;
    this.jfStart(url);
  }

  /** "Get new codes": a fresh code on every pane not signed in (the network searched first if no server is known). */
  newCodes(): void {
    if (this.opts.offerPlex && this.plex.t !== "success") this.plexStart();
    if (this.opts.offerJf && this.jf.t !== "success") { if (this.disc.selected) this.jfStart(this.disc.selected); else this.discover(true); }
  }

  /** Leaving the code panes: the flows not finished stop. */
  cancelUnfinished(): void {
    if (this.plex.t !== "success") this.plexCancel();
    if (this.jf.t !== "success") this.jfCancel();
  }

  destroy(): void {
    this.alive = false;
    this.plexRun++; this.jfRun++;
    if (this.scan) this.scan.cancel();
  }

  private changed(): void { if (this.alive) this.onChange(); }
  private setPlex(s: CodeState): void { this.plex = s; this.changed(); }
  private setJf(s: CodeState): void { this.jf = s; this.changed(); }

  // ── Plex (PlexConnect) ────────────────────────────────────────────────────────────────

  plexStart(): void {
    const run = ++this.plexRun;
    const id = this.app.identity;
    this.plexToken = "";
    this.setPlex({ t: "loading" });
    if (this.app.demo) { setTimeout(() => { if (run === this.plexRun && this.alive) this.setPlex({ t: "code", code: DEMO_PLEX_CODE, expiresAt: Date.now() + PIN_LIFETIME_MS }); }, 400); return; }
    void (async () => {
      for (;;) {
        let pin: plex.Pin;
        try { pin = await plex.createPin(id); } catch {
          if (run === this.plexRun) this.setPlex({ t: "error", message: "Couldn't reach plex.tv — check the connection.", retry: true });
          return;
        }
        if (run !== this.plexRun || !this.alive) return;
        const expiresAt = Date.now() + PIN_LIFETIME_MS;
        this.setPlex({ t: "code", code: pin.code, expiresAt });
        const failures = new PollFailures();
        while (Date.now() < expiresAt) {
          await sleep(POLL_MS);
          if (run !== this.plexRun || !this.alive) return;
          let token: string | null;
          try { token = await plex.pinToken(id, pin.id); failures.ok(); } catch (e) {
            // a blip is ridden out (signInPoll); the PIN gone → a new code; refused / no answer → say so
            const next = failures.failed(e);
            if (next === "expired") break;
            if (next === "fatal") { if (run === this.plexRun) this.setPlex({ t: "error", message: "Couldn't reach plex.tv — check the connection.", retry: true }); return; }
            continue;
          }
          if (token) { this.plexToken = token; await this.plexAfterToken(run); return; }
        }
        // expired: a new code, same screen
      }
    })();
  }

  private async plexAfterToken(run: number): Promise<void> {
    this.setPlex({ t: "loading" });
    let list: plex.PlexServerChoice[];
    try { list = await plex.servers(this.app.identity, this.plexToken); } catch {
      if (run === this.plexRun) this.setPlex({ t: "error", message: "Signed in, but no Plex server answered.", retry: true });
      return;
    }
    if (run !== this.plexRun) return;
    if (!list.length) this.setPlex({ t: "error", message: "Signed in, but no reachable Plex server was found.", retry: true });
    else if (list.length === 1) await this.plexSave(run, list[0]);
    else this.setPlex({ t: "pick", servers: list });
  }

  /** The Plex server picked from the account's list. */
  plexPick(c: plex.PlexServerChoice): Promise<void> { return this.plexSave(this.plexRun, c); }

  private async plexSave(run: number, c: plex.PlexServerChoice): Promise<void> {
    this.setPlex({ t: "loading" });
    // browser build on https: http connections would be blocked — only the others are tried
    const uri = await plex.reachableUri(this.app.identity, BROWSER_BUILD ? { ...c, uris: reachableFromPage(c.uris) } : c);
    if (run !== this.plexRun) return;
    if (!uri) {
      const insecure = c.uris.length > 0 && !c.uris.some(cleartextAllowed); // only public http addresses: never tried
      this.setPlex({ t: "error", message: insecure ? CLEARTEXT_MESSAGE : "Signed in, but no Plex server answered.", retry: true, blocked: BROWSER_BUILD ? plexBlocked(c.uris) : null });
      return;
    }
    const userName = await plex.accountName(this.app.identity, this.plexToken);
    if (run !== this.plexRun) return;
    this.app.store.save({ kind: "plex", baseUrl: uri, token: c.token || this.plexToken, machineId: c.machineId, serverName: c.name, userName, accountToken: this.plexToken });
    this.setPlex({ t: "success", user: userName, detail: c.name });
  }

  plexCancel(): void { this.plexRun++; this.plex = { t: "idle" }; }

  // ── Jellyfin Quick Connect (JellyfinConnect) ──────────────────────────────────────────

  jfStart(url: string | null = this.disc.selected): void {
    if (!url) return;
    const run = ++this.jfRun;
    const id = this.app.identity;
    this.setJf({ t: "loading" });
    if (this.app.demo) { setTimeout(() => { if (run === this.jfRun && this.alive) this.setJf({ t: "code", code: DEMO_JF_CODE, expiresAt: Date.now() + QC_LIFETIME_MS }); }, 500); return; }
    if (BROWSER_BUILD && blockedByPage(url)) { this.setJf({ t: "error", message: "", retry: false, blocked: "http" }); return; }
    void (async () => {
      let info: jf.PublicInfo;
      try { info = await jf.publicInfo(url, id); } catch (e) {
        if (run === this.jfRun) this.setJf({ t: "error", message: "This server isn't answering.", retry: true, blocked: BROWSER_BUILD ? blockedReason(url, e) : null });
        return;
      }
      if (run !== this.jfRun || !this.alive) return;
      if (jf.isEmby(info)) { this.setJf({ t: "error", message: "That's an Emby server — go back and choose Connect Emby.", retry: false }); return; }
      const base = info.url; // where the server answered (a redirect followed): the sign-in token goes only there
      if (!cleartextAllowed(base)) { this.setJf({ t: "error", message: CLEARTEXT_MESSAGE, retry: false }); return; }
      for (;;) {
        let qc: jf.QuickConnect;
        try { qc = await jf.quickConnectInitiate(base, id); } catch (e) {
          if (run !== this.jfRun) return;
          const off = e instanceof Error && /turned off/i.test(e.message);
          this.setJf({ t: "error", message: off ? "Quick Connect is off on this server — turn it on in Dashboard → General." : "Couldn't get a code from the server.", retry: true });
          return;
        }
        if (run !== this.jfRun || !this.alive) return;
        const expiresAt = Date.now() + QC_LIFETIME_MS;
        this.setJf({ t: "code", code: qc.code, expiresAt });
        const failures = new PollFailures();
        while (Date.now() < expiresAt) {
          await sleep(POLL_MS);
          if (run !== this.jfRun || !this.alive) return;
          let approved: boolean;
          try { approved = await jf.quickConnectApproved(base, id, qc.secret); failures.ok(); } catch (e) {
            // a blip is ridden out (signInPoll); the code gone → a new code; refused / no answer → say so
            const next = failures.failed(e);
            if (next === "expired") break;
            if (next === "fatal") { if (run === this.jfRun) this.setJf({ t: "error", message: "Sign-in failed — try again.", retry: true }); return; }
            continue;
          }
          if (!approved) continue;
          this.setJf({ t: "loading" });
          try {
            const s = await jf.authenticateWithQuickConnect(base, id, qc.secret);
            if (run !== this.jfRun) return;
            this.app.store.save({ kind: "jellyfin", baseUrl: base, token: s.token, userId: s.userId, userName: s.userName, serverId: s.serverId || info.id, serverName: info.name });
            this.remember("jellyfin", base, info.name, s.serverId || info.id);
            this.setJf({ t: "success", user: s.userName, detail: `${info.name} · progress syncs` });
          } catch {
            if (run === this.jfRun) this.setJf({ t: "error", message: "Sign-in failed — try again.", retry: true });
          }
          return;
        }
      }
    })();
  }

  jfCancel(): void { this.jfRun++; this.autoStartWanted = false; this.jf = { t: "idle" }; }

  /** A typed address: validated (GET /System/Info/Public), added, selected, code started. */
  async jfAddManual(raw: string): Promise<SignInError> {
    const url = typedUrl(raw);
    if (!url) return "That doesn't look like a server address.";
    if (this.app.demo) { this.add({ name: "Server", url, address: url.replace(/^https?:\/\//, ""), emby: false }); this.disc.selected = url; this.jfStart(url); return null; }
    if (BROWSER_BUILD && blockedByPage(url)) return { blocked: "http" };
    try {
      const info = await jf.publicInfo(url, this.app.identity);
      if (jf.isEmby(info)) return "That's an Emby server — go back and choose Connect Emby.";
      if (!cleartextAllowed(info.url)) return CLEARTEXT_MESSAGE; // the sign-in would send a secret over plain http
      this.add({ name: info.name, url, address: url.replace(/^https?:\/\//, ""), emby: false, id: info.id || undefined });
      this.remember("jellyfin", url, info.name, info.id || undefined); // typed in and answering: offered again next time
      this.disc.selected = url;
      this.jfStart(url);
      return null;
    } catch (e) {
      return blocked(url, e) || `No Jellyfin server answered at ${url}.`;
    }
  }

  /**
   * Jellyfin user name + password instead of the code (used once, never stored). [values] =
   * user, password for the [knownJf] server; else address, user, password.
   */
  async jfPasswordForm(values: string[]): Promise<SignInError> {
    const known = this.knownJf();
    if (known) return this.jfPasswordSignIn(known, values[0].trim(), values[1]);
    const url = typedUrl(values[0]);
    if (!url) return "Enter the server address, e.g. 192.168.0.20:8096.";
    return this.jfPasswordSignIn(url, values[1].trim(), values[2]);
  }

  private async jfPasswordSignIn(url: string, user: string, password: string): Promise<SignInError> {
    if (!user) return "Enter your Jellyfin user name.";
    if (this.app.demo) return "Demo mode: nothing is signed in.";
    if (BROWSER_BUILD && blockedByPage(url)) return { blocked: "http" };
    let info: jf.PublicInfo;
    try { info = await jf.publicInfo(url, this.app.identity); } catch (e) {
      return blocked(url, e) || `No Jellyfin server answered at ${url}.`;
    }
    if (jf.isEmby(info)) return "That's an Emby server — go back and choose Connect Emby.";
    if (!cleartextAllowed(info.url)) return CLEARTEXT_MESSAGE; // the password would cross the internet readable
    try {
      const s = await jf.authenticateByName("jellyfin", info.url, this.app.identity, user, password);
      this.jfRun++; // stop polling the code
      this.app.store.save({ kind: "jellyfin", baseUrl: info.url, token: s.token, userId: s.userId, userName: s.userName, serverId: s.serverId || info.id, serverName: info.name });
      this.remember("jellyfin", info.url, info.name, s.serverId || info.id);
      this.setJf({ t: "success", user: s.userName, detail: `${info.name} · progress syncs` });
      return null;
    } catch (e) { return failure(e, "Jellyfin sign-in failed."); }
  }

  // ── Emby (no code: address + user + password) ─────────────────────────────────────────

  /** [values] = address, user, password. */
  async embyConnect(values: string[]): Promise<SignInError> {
    const url = typedUrl(values[0]);
    if (!url) return "Enter the server address, e.g. 192.168.0.20:8096.";
    if (!values[1].trim()) return "Enter your Emby user name.";
    if (this.app.demo) return "Demo mode: nothing is signed in.";
    if (BROWSER_BUILD && blockedByPage(url)) return { blocked: "http" };
    let info: jf.PublicInfo;
    try { info = await jf.publicInfo(url, this.app.identity); } catch (e) {
      return blocked(url, e) || `No Emby server answered at ${url}.`;
    }
    if (!jf.isEmby(info)) return "That's a Jellyfin server — go back and choose Connect Jellyfin.";
    if (!cleartextAllowed(info.url)) return CLEARTEXT_MESSAGE; // the password would cross the internet readable
    try {
      const s = await jf.authenticateByName("emby", info.url, this.app.identity, values[1].trim(), values[2]);
      this.app.store.save({ kind: "emby", baseUrl: info.url, token: s.token, userId: s.userId, userName: s.userName, serverId: s.serverId || info.id, serverName: info.name });
      if (!this.app.demo) this.app.store.rememberServer({ kind: "emby", url: info.url, name: info.name, id: s.serverId || info.id });
      return null;
    } catch (e) { return failure(e, "Emby sign-in failed."); }
  }
}
