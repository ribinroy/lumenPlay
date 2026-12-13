/**
 * First run, as on Android (onboarding/OnboardingScreen.kt), on the same 960×540 dp layout ×2:
 *
 * - Welcome: poster wall, "Connect your libraries", three option cards (Plex · Jellyfin · Emby).
 *   Focus highlights a card in place — white rim, slightly brighter glass, white "go" chevron;
 *   nothing scales or moves.
 * - Plex or Jellyfin → both code panes side by side: the Plex PIN (plex.tv/link) and the
 *   Jellyfin Quick Connect code on the server found on the network (server chip → pick another
 *   or type an address). Signed in → "Continue to Home".
 * - Emby → the address / user / password sheet (the password is used once, never stored).
 */
import type { App, Screen } from "../app";
import * as jf from "../api/jellyfin";
import * as plex from "../api/plex";
import { scanForServers, type Scan } from "../discover";
import { CLEARTEXT_MESSAGE, CleartextBlocked, cleartextAllowed, normalizeUrl } from "../http";
import type { ServerKind } from "../model";
import type { Action } from "../platform";
import { Ambient, headerLogo, headerStatus } from "../ui/chrome";
import { clear, h, markTile } from "../ui/dom";
import { Focus } from "../ui/focus";
import { addressSheet, fieldsSheet, glassRow, optionSheet, pillButton, type Sheet, type SheetError } from "../ui/sheet";
import { homeScreen } from "./home";
import { BROWSER_BUILD } from "../buildTarget";
import { blockedNote, blockedNoteFor } from "../browserNotes";
import { blockedByPage, blockedReason, pageAwareUrl, plexBlocked, reachableFromPage, type Blocked } from "../mixedContent";
import { isMobile } from "../mobile/kit";
import { siteConfig } from "../siteConfig";
import { PollFailures } from "../signInPoll";

// ── sign-in state (CodeState) ──────────────────────────────────────────────────────────────

type CodeState =
  | { t: "idle" }
  | { t: "loading" }
  | { t: "code"; code: string; expiresAt: number }
  | { t: "pick"; servers: plex.PlexServerChoice[] }
  | { t: "success"; user: string; detail: string }
  // [blocked] (browser build): the browser's security stopped it — the pane explains instead of [message]
  | { t: "error"; message: string; retry: boolean; blocked?: Blocked | null };

interface FoundServer { name: string; url: string; address: string; emby: boolean }
interface Discovery { searching: boolean; servers: FoundServer[]; selected: string | null }

const PIN_LIFETIME_MS = 15 * 60_000;
const QC_LIFETIME_MS = 10 * 60_000;

/** Demo mode: fictional servers and codes (screenshots), nothing on the network. */
const DEMO_JF: FoundServer = { name: "Media Room", url: "http://192.168.0.20:8096", address: "192.168.0.20:8096", emby: false };

/**
 * [fromSettings]: opened from Settings → Add a server (Back returns there). [signIn]: signing in
 * to that server again (it was signed out, serverAuth.ts): its code / form starts at once.
 */
export function welcomeScreen(app: App, fromSettings = false, signIn?: ServerKind): Screen {
  const ambient = new Ambient("#c9891e");
  const pageHost = h("div", { class: "onb-page-host" });
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers());
  const el = h("div", { class: "screen onb" }, ambient.el, pageHost, headerLogo(), status.el);
  let alive = true;
  let page: "welcome" | "codes" = "welcome";
  let sheet: Sheet | null = null;
  let focus = new Focus(el);
  const done = () => app.reset(homeScreen(app));

  // ── what this deployment offers (siteConfig: a self-hosted web build may limit it) ──────
  const site = siteConfig();
  const offers = (k: ServerKind) => site.kinds.indexOf(k) >= 0;
  const offerPlex = offers("plex");
  const offerJf = offers("jellyfin");
  /** Only one way in, and it's a code: no welcome cards, straight to that code. */
  const codesOnly = site.kinds.length === 1 && (offerPlex || offerJf);
  /** One fixed Jellyfin server: no network search, no picker, no typed address. */
  const fixedJf = offerJf ? site.jellyfinUrl : null;

  // ── discovery (Jellyfin / Emby on the LAN) ─────────────────────────────────────────────
  const disc: Discovery = { searching: false, servers: [], selected: null };
  let scan: Scan | null = null;
  let autoStartWanted = false;
  function discover(autoStart: boolean): void {
    if (autoStart) autoStartWanted = true;
    if (fixedJf) {
      add({ name: "Jellyfin", url: fixedJf, address: fixedJf.replace(/^https?:\/\//, ""), emby: false });
      disc.selected = fixedJf;
      if (autoStartWanted && jfState.t === "idle") jfStart(fixedJf);
      return;
    }
    if (!offerJf && !offers("emby")) return;
    if (disc.searching) return;
    disc.searching = true;
    const finish = () => {
      disc.searching = false;
      if (!disc.selected) disc.selected = firstJf()?.url ?? null;
      if (autoStartWanted && disc.selected && jfState.t === "idle") jfStart(disc.selected);
      refresh();
    };
    if (app.demo) { setTimeout(() => { if (!alive) return; add(DEMO_JF); finish(); }, 500); return; }
    scan = scanForServers((f) => {
      add({ name: f.info.name, url: f.url, address: `${f.host}:${f.url.split(":").pop()}`, emby: f.emby });
      // the first Jellyfin server found is picked (and its code started) straight away
      if (!disc.selected && !f.emby) {
        disc.selected = f.url;
        if ((page === "codes" || autoStartWanted) && jfState.t === "idle") jfStart(f.url);
      }
      refresh();
    }, () => { /* no LAN address: type it */ });
    void scan.done.then(() => { if (alive) finish(); });
  }
  function add(s: FoundServer): void { if (!disc.servers.some((x) => x.url === s.url)) disc.servers.push(s); }
  const firstJf = () => disc.servers.filter((s) => !s.emby)[0];
  const jfServers = () => disc.servers.filter((s) => !s.emby);

  // ── Plex flow (PlexConnect) ───────────────────────────────────────────────────────────
  let plexState: CodeState = { t: "idle" };
  let plexRun = 0;
  let plexToken = "";
  const setPlex = (s: CodeState) => { plexState = s; refresh(); };

  function plexStart(): void {
    const run = ++plexRun;
    plexToken = "";
    setPlex({ t: "loading" });
    if (app.demo) { setTimeout(() => { if (run === plexRun && alive) setPlex({ t: "code", code: "N687", expiresAt: Date.now() + PIN_LIFETIME_MS }); }, 400); return; }
    void (async () => {
      for (;;) {
        let pin: plex.Pin;
        try { pin = await plex.createPin(app.identity); } catch {
          if (run === plexRun) setPlex({ t: "error", message: "Couldn't reach plex.tv — check the connection.", retry: true });
          return;
        }
        if (run !== plexRun || !alive) return;
        const expiresAt = Date.now() + PIN_LIFETIME_MS;
        setPlex({ t: "code", code: pin.code, expiresAt });
        const failures = new PollFailures();
        while (Date.now() < expiresAt) {
          await sleep(2000);
          if (run !== plexRun || !alive) return;
          let token: string | null;
          try { token = await plex.pinToken(app.identity, pin.id); failures.ok(); } catch (e) {
            // a blip is ridden out (signInPoll); the PIN gone → a new code; refused / no answer → say so
            const next = failures.failed(e);
            if (next === "expired") break;
            if (next === "fatal") { if (run === plexRun) setPlex({ t: "error", message: "Couldn't reach plex.tv — check the connection.", retry: true }); return; }
            continue;
          }
          if (token) { plexToken = token; await plexAfterToken(run); return; }
        }
        // expired: a new code, same screen
      }
    })();
  }

  async function plexAfterToken(run: number): Promise<void> {
    setPlex({ t: "loading" });
    let list: plex.PlexServerChoice[];
    try { list = await plex.servers(app.identity, plexToken); } catch {
      if (run === plexRun) setPlex({ t: "error", message: "Signed in, but no Plex server answered.", retry: true });
      return;
    }
    if (run !== plexRun) return;
    if (!list.length) setPlex({ t: "error", message: "Signed in, but no reachable Plex server was found.", retry: true });
    else if (list.length === 1) await plexSave(run, list[0]);
    else setPlex({ t: "pick", servers: list });
  }

  async function plexSave(run: number, c: plex.PlexServerChoice): Promise<void> {
    setPlex({ t: "loading" });
    // browser build on https: http connections would be blocked — only the others are tried
    const uri = await plex.reachableUri(app.identity, BROWSER_BUILD ? { ...c, uris: reachableFromPage(c.uris) } : c);
    if (run !== plexRun) return;
    if (!uri) {
      const insecure = c.uris.length > 0 && !c.uris.some(cleartextAllowed); // only public http addresses: never tried
      setPlex({ t: "error", message: insecure ? CLEARTEXT_MESSAGE : "Signed in, but no Plex server answered.", retry: true, blocked: BROWSER_BUILD ? plexBlocked(c.uris) : null });
      return;
    }
    const userName = await plex.accountName(app.identity, plexToken);
    if (run !== plexRun) return;
    app.store.save({ kind: "plex", baseUrl: uri, token: c.token || plexToken, machineId: c.machineId, serverName: c.name, userName, accountToken: plexToken });
    setPlex({ t: "success", user: userName, detail: c.name });
  }

  function plexCancel(): void { plexRun++; plexState = { t: "idle" }; }

  // ── Jellyfin flow (JellyfinConnect) ───────────────────────────────────────────────────
  let jfState: CodeState = { t: "idle" };
  let jfRun = 0;
  const setJf = (s: CodeState) => { jfState = s; refresh(); };

  function jfStart(url: string | null = disc.selected): void {
    if (!url) return;
    const run = ++jfRun;
    setJf({ t: "loading" });
    if (app.demo) { setTimeout(() => { if (run === jfRun && alive) setJf({ t: "code", code: "427143", expiresAt: Date.now() + QC_LIFETIME_MS }); }, 500); return; }
    if (BROWSER_BUILD && blockedByPage(url)) { setJf({ t: "error", message: "", retry: false, blocked: "http" }); return; }
    void (async () => {
      let info: jf.PublicInfo;
      try { info = await jf.publicInfo(url, app.identity); } catch (e) {
        if (run === jfRun) setJf({ t: "error", message: "This server isn't answering.", retry: true, blocked: BROWSER_BUILD ? blockedReason(url, e) : null });
        return;
      }
      if (run !== jfRun || !alive) return;
      if (jf.isEmby(info)) { setJf({ t: "error", message: "That's an Emby server — go back and choose Connect Emby.", retry: false }); return; }
      const base = info.url; // where the server answered (a redirect followed): the sign-in token goes only there
      if (!cleartextAllowed(base)) { setJf({ t: "error", message: CLEARTEXT_MESSAGE, retry: false }); return; }
      for (;;) {
        let qc: jf.QuickConnect;
        try { qc = await jf.quickConnectInitiate(base, app.identity); } catch (e) {
          if (run !== jfRun) return;
          const off = e instanceof Error && /turned off/i.test(e.message);
          setJf({ t: "error", message: off ? "Quick Connect is off on this server — turn it on in Dashboard → General." : "Couldn't get a code from the server.", retry: true });
          return;
        }
        if (run !== jfRun || !alive) return;
        const expiresAt = Date.now() + QC_LIFETIME_MS;
        setJf({ t: "code", code: qc.code, expiresAt });
        const failures = new PollFailures();
        while (Date.now() < expiresAt) {
          await sleep(2000);
          if (run !== jfRun || !alive) return;
          let approved: boolean;
          try { approved = await jf.quickConnectApproved(base, app.identity, qc.secret); failures.ok(); } catch (e) {
            // a blip is ridden out (signInPoll); the code gone → a new code; refused / no answer → say so
            const next = failures.failed(e);
            if (next === "expired") break;
            if (next === "fatal") { if (run === jfRun) setJf({ t: "error", message: "Sign-in failed — try again.", retry: true }); return; }
            continue;
          }
          if (!approved) continue;
          setJf({ t: "loading" });
          try {
            const s = await jf.authenticateWithQuickConnect(base, app.identity, qc.secret);
            if (run !== jfRun) return;
            app.store.save({ kind: "jellyfin", baseUrl: base, token: s.token, userId: s.userId, userName: s.userName, serverId: s.serverId || info.id, serverName: info.name });
            setJf({ t: "success", user: s.userName, detail: `${info.name} · progress syncs` });
          } catch {
            if (run === jfRun) setJf({ t: "error", message: "Sign-in failed — try again.", retry: true });
          }
          return;
        }
      }
    })();
  }

  function jfCancel(): void { jfRun++; autoStartWanted = false; jfState = { t: "idle" }; }

  /** A typed address: validated (GET /System/Info/Public), added, selected, code started. */
  async function jfAddManual(raw: string): Promise<SheetError> {
    const url = BROWSER_BUILD ? pageAwareUrl(raw) : normalizeUrl(raw);
    if (!url) return "That doesn't look like a server address.";
    if (app.demo) { add({ name: "Server", url, address: url.replace(/^https?:\/\//, ""), emby: false }); disc.selected = url; jfStart(url); return null; }
    if (BROWSER_BUILD && blockedByPage(url)) return blockedNote("http");
    try {
      const info = await jf.publicInfo(url, app.identity);
      if (jf.isEmby(info)) return "That's an Emby server — go back and choose Connect Emby.";
      if (!cleartextAllowed(info.url)) return CLEARTEXT_MESSAGE; // the sign-in would send a secret over plain http
      add({ name: info.name, url, address: url.replace(/^https?:\/\//, ""), emby: false });
      disc.selected = url;
      jfStart(url);
      return null;
    } catch (e) {
      return (BROWSER_BUILD && blockedNoteFor(url, e)) || `No Jellyfin server answered at ${url}.`;
    }
  }

  /**
   * Jellyfin user name + password instead of the code (used once, never stored): for the fixed /
   * selected server, or — none known yet — with its address too.
   */
  function openJfPassword(): void {
    const known = fixedJf || disc.selected;
    const hint = "Sign in with your Jellyfin user. The password is used once to get a sign-in token and is never stored.";
    const fields = [
      { label: "User name", placeholder: "user" },
      { label: "Password", placeholder: "password", secret: true },
    ];
    const finish = (e: SheetError) => { if (e == null && codesOnly) setTimeout(done, 0); return e; };
    if (known) {
      openSheet(fieldsSheet(el, "Sign in to Jellyfin", hint, fields, "Sign in",
        async (v) => finish(await jfPasswordSignIn(known, v[0].trim(), v[1])), sheetClosed));
      return;
    }
    openSheet(fieldsSheet(el, "Sign in to Jellyfin", hint,
      [{ label: "Server address", placeholder: "192.168.0.20:8096" }].concat(fields), "Sign in", async (v) => {
        const url = BROWSER_BUILD ? pageAwareUrl(v[0]) : normalizeUrl(v[0]);
        if (!url) return "Enter the server address, e.g. 192.168.0.20:8096.";
        return finish(await jfPasswordSignIn(url, v[1].trim(), v[2]));
      }, sheetClosed));
  }

  async function jfPasswordSignIn(url: string, user: string, password: string): Promise<SheetError> {
    if (!user) return "Enter your Jellyfin user name.";
    if (app.demo) return "Demo mode: nothing is signed in.";
    if (BROWSER_BUILD && blockedByPage(url)) return blockedNote("http");
    let info: jf.PublicInfo;
    try { info = await jf.publicInfo(url, app.identity); } catch (e) {
      return (BROWSER_BUILD && blockedNoteFor(url, e)) || `No Jellyfin server answered at ${url}.`;
    }
    if (jf.isEmby(info)) return "That's an Emby server — go back and choose Connect Emby.";
    if (!cleartextAllowed(info.url)) return CLEARTEXT_MESSAGE; // the password would cross the internet readable
    try {
      const s = await jf.authenticateByName("jellyfin", info.url, app.identity, user, password);
      jfRun++; // stop polling the code
      app.store.save({ kind: "jellyfin", baseUrl: info.url, token: s.token, userId: s.userId, userName: s.userName, serverId: s.serverId || info.id, serverName: info.name });
      setJf({ t: "success", user: s.userName, detail: `${info.name} · progress syncs` });
      return null;
    } catch (e) { return e instanceof CleartextBlocked ? CLEARTEXT_MESSAGE : e instanceof Error && e.message && !/^HTTP/.test(e.message) ? e.message : "Jellyfin sign-in failed."; }
  }

  // ── Emby (no code: address + user + password) ─────────────────────────────────────────
  async function embyConnect(v: string[]): Promise<SheetError> {
    const url = BROWSER_BUILD ? pageAwareUrl(v[0]) : normalizeUrl(v[0]);
    if (!url) return "Enter the server address, e.g. 192.168.0.20:8096.";
    if (!v[1].trim()) return "Enter your Emby user name.";
    if (app.demo) return "Demo mode: nothing is signed in.";
    if (BROWSER_BUILD && blockedByPage(url)) return blockedNote("http");
    let info: jf.PublicInfo;
    try { info = await jf.publicInfo(url, app.identity); } catch (e) {
      return (BROWSER_BUILD && blockedNoteFor(url, e)) || `No Emby server answered at ${url}.`;
    }
    if (!jf.isEmby(info)) return "That's a Jellyfin server — go back and choose Connect Jellyfin.";
    if (!cleartextAllowed(info.url)) return CLEARTEXT_MESSAGE; // the password would cross the internet readable
    try {
      const s = await jf.authenticateByName("emby", info.url, app.identity, v[1].trim(), v[2]);
      app.store.save({ kind: "emby", baseUrl: info.url, token: s.token, userId: s.userId, userName: s.userName, serverId: s.serverId || info.id, serverName: info.name });
      return null;
    } catch (e) { return e instanceof CleartextBlocked ? CLEARTEXT_MESSAGE : e instanceof Error && e.message && !/^HTTP/.test(e.message) ? e.message : "Emby sign-in failed."; }
  }

  // ── pages ─────────────────────────────────────────────────────────────────────────────
  let foundPill: HTMLElement | null = null;
  let panes: { plex: HTMLElement | null; jf: HTMLElement | null; bottom: HTMLElement } | null = null;
  let countdown: ReturnType<typeof setInterval> | undefined;

  function showPage(p: "welcome" | "codes"): void {
    page = p;
    clear(pageHost);
    panes = null;
    foundPill = null;
    const node = p === "welcome" ? welcomePage() : codesPage();
    node.classList.add("onb-page");
    pageHost.appendChild(node);
    ambient.set(p === "codes" ? "#8a6a30" : "#c9891e");
    focus = new Focus(el);
    if (p === "welcome") focus.first("cards");
    else focus.set(el.querySelector(".codes-bottom [data-row]") as HTMLElement | null);
    refresh();
  }

  function welcomePage(): HTMLElement {
    const card = (kind: ServerKind, title: string, text: string) => {
      const c = h("div", { class: `opt opt-${kind}`, "data-row": "cards", "data-kind": kind },
        markTile(kind, 88), h("b", { text: title }), h("span", { class: "opt-text", text }),
        h("div", { class: "opt-go" }, chevron()));
      if (kind === "jellyfin") { foundPill = statusPill(""); foundPill.classList.add("opt-found"); c.appendChild(foundPill); }
      return c;
    };
    return h("div", { class: "welcome" },
      posterWall(),
      h("div", { class: "welcome-head" },
        h("div", { class: "eyebrow", text: "WELCOME TO LUMEN PLAY" }),
        h("h1", { text: "Connect your libraries" }),
        h("p", { text: welcomeLead(site.kinds) })),
      h("div", { class: "opts" },
        offerPlex ? card("plex", "Connect Plex", BROWSER_BUILD && isMobile() ? "Enter a short code at plex.tv/link — no password typed here." : "Enter a short code at\nplex.tv/link — no typing on the TV.") : null,
        offerJf ? card("jellyfin", "Connect Jellyfin", "Approve a Quick Connect code,\nor sign in with your password.") : null,
        offers("emby") ? card("emby", "Connect Emby", "Sign in once with your Emby\nuser — the password isn't kept.") : null),
      site.kinds.length > 1 ? h("div", { class: "welcome-foot" }, "Connect one now and add the others any time in ", h("b", { text: "Settings → Servers" }), ".") : null,
    );
  }

  function codesPage(): HTMLElement {
    const p = offerPlex ? h("div", { class: "pane pane-plex" }) : null;
    const j = offerJf ? h("div", { class: "pane pane-jellyfin" }) : null;
    const bottom = h("div", { class: "codes-bottom" });
    panes = { plex: p, jf: j, bottom };
    return h("div", { class: "codes" },
      h("div", { class: "codes-head" },
        h("h1", { text: "Connect your libraries" }),
        h("p", { text: offerJf
          ? (BROWSER_BUILD && isMobile() ? "Approve with a code, or sign in with your Jellyfin password." : "Use your phone to approve a code, or sign in with your Jellyfin password.")
          : (BROWSER_BUILD && isMobile() ? "Approve with a code — no password is typed here." : "Use your phone to approve — the TV never asks for a password.") })),
      h("div", { class: `panes${p && j ? "" : " single"}` }, p, j),
      bottom);
  }

  /** Redraw what depends on state (found pill, panes, bottom buttons), keeping focus by role. */
  function refresh(): void {
    if (!alive) return;
    if (foundPill) {
      const n = jfServers().length;
      foundPill.lastElementChild!.textContent = n ? `${n} server${n === 1 ? "" : "s"} found` : "";
      foundPill.classList.toggle("shown", n > 0);
    }
    if (!panes) return;
    const had = focus.element;
    const role = had ? had.getAttribute("data-role") : null;
    if (panes.plex) renderPane(panes.plex, "plex", plexState);
    if (panes.jf) renderPane(panes.jf, "jellyfin", jfState);
    const plexDone = offerPlex && plexState.t === "success";
    const jfDone = offerJf && jfState.t === "success";
    const anyDone = plexDone || jfDone;
    const bothDone = (plexDone || !offerPlex) && (jfDone || !offerJf);
    clear(panes.bottom);
    if (anyDone) {
      if (!bothDone) panes.bottom.appendChild(h("div", { class: "codes-later", text: plexDone ? "Jellyfin can finish later." : "Plex can finish later." }));
      panes.bottom.appendChild(lumenButton("Continue to Home", "continue"));
    } else {
      panes.bottom.appendChild(lumenButton(codesOnly ? "Get a new code" : "Get new codes", "newcodes"));
      // Jellyfin also takes its user name + password (every platform)
      if (offerJf && !jfDone) panes.bottom.appendChild(lumenButton("Use a password", "jf-pass"));
      // codes only: there's no welcome page to go back to (from Settings, Back returns there)
      if (!codesOnly || fromSettings) panes.bottom.appendChild(lumenButton("Back", "back"));
    }
    // focus: the same role if it still exists, else the primary button
    const same = role ? (el.querySelector(`[data-role="${role}"]`) as HTMLElement | null) : null;
    const primary = panes.bottom.querySelector("[data-row]") as HTMLElement;
    const lostDone = anyDone && role !== "continue" && !same;
    if (sheet) { if (same) beforeSheet = same; }
    else if (same && !(anyDone && role === "newcodes")) focus.set(same);
    else if (!had || !el.contains(had) || lostDone || (anyDone && !same)) focus.set(primary);
    // the code countdown ticks without re-rendering the pane
    if (countdown) clearInterval(countdown);
    countdown = setInterval(tickExpiry, 1000);
  }

  function tickExpiry(): void {
    const els = el.querySelectorAll<HTMLElement>("[data-expires]");
    for (let i = 0; i < els.length; i++) els[i].textContent = expires(Number(els[i].getAttribute("data-expires")));
  }

  function renderPane(pane: HTMLElement, kind: "plex" | "jellyfin", st: CodeState): void {
    const key = JSON.stringify(st) + (kind === "jellyfin" ? JSON.stringify(disc) : "");
    if (pane.getAttribute("data-key") === key) return;
    pane.setAttribute("data-key", key);
    clear(pane);
    const signed = st.t === "success";
    const head = h("div", { class: "pane-head" }, markTile(kind, 72),
      h("div", { class: "pane-titles" }, h("b", { text: kind === "plex" ? "Plex" : "Jellyfin" }),
        h("span", { text: signed ? "Signed in" : kind === "plex" ? "Sign in with a link code" : "Quick Connect" })));
    if (kind === "jellyfin" && !signed && !fixedJf) head.appendChild(serverChip());
    pane.appendChild(head);
    const body = h("div", { class: "pane-body" });
    pane.appendChild(body);
    const noServer = kind === "jellyfin" && !disc.selected && !disc.searching && st.t === "idle";
    if (noServer) {
      // a website never scans the visitor's network (discover.ts): the browser build asks for the address
      body.append(h("div", { class: "pane-msg", text: BROWSER_BUILD ? "Enter the address of your Jellyfin server." : "No Jellyfin server answered on this network." }), roled(pillButton("Enter address", "jf-addr"), "jf-addr"));
      pane.append(h("div", { class: "pane-rule" }), waitingLine(null, "Waiting for a server…"));
      return;
    }
    const inner = h("div", { class: "pane-state" });
    body.appendChild(inner);
    if (st.t === "code") {
      inner.append(h("div", { class: "code-label", text: "YOUR CODE" }), codeTiles(st.code),
        kind === "plex"
          ? h("p", { class: "instr" }, "On your phone or computer go to ", h("b", { class: "accent", text: plex.LINK_URL }), " and enter this code.")
          : h("p", { class: "instr" }, "On a signed-in device open ", h("b", { text: "Jellyfin → Settings → Quick Connect" }), " and enter this code."));
      // phones: plex.tv/link is one tap away (a new tab; this page keeps polling for the approval)
      if (BROWSER_BUILD && kind === "plex" && isMobile()) inner.appendChild(plexLink());
    } else if (st.t === "success") inner.appendChild(successMark(kind, st.user, st.detail));
    else if (st.t === "pick") {
      inner.appendChild(h("div", { class: "code-label", text: "CHOOSE YOUR SERVER" }));
      st.servers.slice(0, 4).forEach((c, i) => {
        const r = roled(glassRow(c.name, c.uris[0] ? c.uris[0].replace(/^https?:\/\//, "") : null, "plex-pick"), `pick-${i}`);
        r.classList.add("pick-row");
        r.addEventListener("lp-ok", () => void plexSave(plexRun, c));
        inner.appendChild(r);
      });
    } else if (st.t === "error") {
      inner.appendChild(BROWSER_BUILD && st.blocked ? blockedNote(st.blocked) : h("div", { class: "pane-msg error", text: st.message }));
      if (st.retry) {
        const b = roled(pillButton("Try again", `${kind}-retry`), `${kind}-retry`);
        b.addEventListener("lp-ok", () => (kind === "plex" ? plexStart() : jfStart()));
        inner.appendChild(b);
      }
    } else inner.appendChild(waitingLine(null, "Getting a code…", true));
    pane.appendChild(h("div", { class: "pane-rule" }));
    if (st.t === "success") {
      const parts = st.detail.split(" · ");
      pane.appendChild(h("div", { class: "pane-foot ok" }, checkGlyph(), h("span", { class: "grow", text: "Connected" }), h("small", { text: parts[1] ?? "" })));
    } else if (st.t === "code") pane.appendChild(waitingLine(st.expiresAt, "Waiting for you to approve…"));
    else if (st.t === "error") pane.appendChild(waitingLine(null, "Not connected"));
    else pane.appendChild(waitingLine(null, "Waiting for you to approve…"));
  }

  /** Jellyfin server picker chip ("● Living Room NAS 192.168.0.20 ⌄"). */
  function serverChip(): HTMLElement {
    const sel = disc.servers.filter((s) => s.url === disc.selected)[0];
    const chip = roled(h("div", { class: "glass-row server-chip", "data-row": "jf-chip" },
      h("i", { class: `chip-dot${sel ? " on" : ""}` }),
      h("b", { text: sel ? sel.name : disc.searching ? "Searching…" : "Choose server" }),
      sel ? h("small", { text: sel.address.split(":")[0] }) : null,
      h("span", { class: "grow" }),
      chipChevron()), "jf-chip");
    chip.addEventListener("lp-ok", openServers);
    return chip;
  }

  function openServers(): void {
    const opts = jfServers().map((s) => ({ id: s.url, label: s.name, sub: s.address }));
    opts.push({ id: "manual", label: "Enter address manually", sub: "" });
    openSheet(optionSheet(el, "Jellyfin server", "Servers that answered on your network.", opts, disc.selected ? [disc.selected] : [], (id) => {
      if (id === "manual") { setTimeout(openAddress, 0); return; }
      disc.selected = id;
      jfStart(id);
    }, sheetClosed));
  }

  function openAddress(): void {
    openSheet(addressSheet(el, "Jellyfin server address",
      "Type the address of your Jellyfin server, e.g. 192.168.0.20:8096 or https://jellyfin.example.com.", jfAddManual, sheetClosed));
  }

  function openEmby(): void {
    const found = disc.servers.filter((s) => s.emby)[0];
    openSheet(fieldsSheet(el, "Connect Emby", "Sign in with your Emby user. The password is used once to get a sign-in token and is never stored.", [
      { label: "Server address", placeholder: "192.168.0.20:8096", initial: found ? found.address : "" },
      { label: "User name", placeholder: "user" },
      { label: "Password", placeholder: "password", secret: true },
    ], "Connect", async (v) => {
      const e = await embyConnect(v);
      if (e == null) setTimeout(done, 0);
      return e;
    }, sheetClosed));
  }

  // the sheet takes focus: the page's focused element drops its look until the sheet closes
  let beforeSheet: HTMLElement | null = null;
  function openSheet(s: Sheet): void {
    sheet = s; status.dim(true);
    beforeSheet = focus.element;
    if (beforeSheet) beforeSheet.classList.remove("focused");
  }
  function sheetClosed(): void {
    sheet = null; status.dim(false);
    if (beforeSheet && el.contains(beforeSheet)) focus.set(beforeSheet);
    else if (!focus.element) focus.first();
    beforeSheet = null;
  }

  function startCodes(): void {
    showPage("codes");
    newCodes();
  }

  function newCodes(): void {
    if (offerPlex && plexState.t !== "success") plexStart();
    if (offerJf && jfState.t !== "success") { if (disc.selected) jfStart(disc.selected); else discover(true); }
  }

  function backToWelcome(): void {
    if (plexState.t !== "success") plexCancel();
    if (jfState.t !== "success") jfCancel();
    if (codesOnly) { if (fromSettings) app.pop(); return; }
    showPage("welcome");
  }

  discover(false);
  if (codesOnly || signIn === "plex" || signIn === "jellyfin") startCodes();
  else showPage("welcome");
  if (signIn === "emby") setTimeout(() => { if (alive) openEmby(); }, 0);

  return {
    el,
    enter() { if (!focus.element) focus.first(page === "welcome" ? "cards" : undefined); },
    action(a: Action) {
      if (sheet) return sheet.action(a);
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok") {
        const f = focus.element;
        if (!f) return true;
        const kind = f.getAttribute("data-kind");
        if (kind === "plex" || kind === "jellyfin") { startCodes(); return true; }
        if (kind === "emby") { openEmby(); return true; }
        const role = f.getAttribute("data-role");
        if (role === "continue") done();
        else if (role === "newcodes") newCodes();
        else if (role === "back") backToWelcome();
        else if (role === "jf-addr") openAddress();
        else if (role === "jf-pass") openJfPassword();
        else f.dispatchEvent(new Event("lp-ok"));
        return true;
      }
      if (a === "back" && page === "codes") {
        if (codesOnly && !fromSettings) return true; // nowhere to go back to
        backToWelcome();
        return true;
      }
      return false;
    },
    destroy() {
      alive = false;
      plexRun++; jfRun++;
      scan?.cancel();
      status.destroy();
      ambient.destroy();
      if (countdown) clearInterval(countdown);
    },
  };
}

// ── pieces ───────────────────────────────────────────────────────────────────────────────

/** The welcome line for the kinds this deployment offers. */
function welcomeLead(kinds: ServerKind[]): string {
  const names = kinds.map((k) => (k === "plex" ? "Plex" : k === "jellyfin" ? "Jellyfin" : "Emby"));
  if (names.length === 3) return "Sign in to Plex, Jellyfin or Emby — or all three. Everything lands in one Home, with one player.";
  if (names.length === 2) return `Sign in to ${names[0]} or ${names[1]} — or both. Everything lands in one Home, with one player.`;
  return `Sign in to ${names[0]} to see your library here, with one player.`;
}

const sleep = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));

function demoUsers() {
  return [
    { kind: "plex" as const, baseUrl: "", token: "", machineId: "", serverName: "Home Server", userName: "Alex" },
    { kind: "jellyfin" as const, baseUrl: "", token: "", userId: "", serverId: "", serverName: "Media Room", userName: "Alex" },
  ];
}

function roled<T extends HTMLElement>(e: T, role: string): T { e.setAttribute("data-role", role); return e; }

function svgEl(viewBox: string, cls: string, inner: string): SVGSVGElement {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", viewBox);
  svg.setAttribute("class", cls);
  svg.innerHTML = inner;
  return svg;
}
const chevron = () => svgEl("0 0 24 24", "opt-go-glyph", '<path d="M9 5L16 12L9 19" fill="none" stroke="#0a0e16" stroke-width="3.2" stroke-linecap="round" stroke-linejoin="round"/>');
const chipChevron = () => svgEl("0 0 24 24", "chip-chev", '<path d="M6 9L12 15L18 9" fill="none" stroke="#eef1f6" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/>');
const checkGlyph = () => svgEl("0 0 24 24", "foot-check", '<path d="M4.5 12.5L9.5 17.5L19.5 6.5" fill="none" stroke="#63d6a0" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/>');

/** Mobile mode: "Open plex.tv/link ↗" — a real link (new tab), kept away from the click = OK handling. */
function plexLink(): HTMLElement {
  const a = h("a", { class: "pill-btn m-plex-link", href: `https://${plex.LINK_URL}`, target: "_blank", rel: "noopener", text: `Open ${plex.LINK_URL}` });
  a.appendChild(svgEl("0 0 24 24", "m-ext", '<path d="M9 5h10v10M19 5L6 18" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>'));
  // ui/pointer.ts cancels every link's navigation: this one must open
  a.addEventListener("click", (e) => e.stopPropagation());
  return a;
}

/** StatusPill (green dot + text). */
function statusPill(text: string): HTMLElement {
  return h("div", { class: "status-pill" }, h("i", {}), h("span", { text }));
}

/** LumenButton: 38 dp glass pill; focus → white, 1.06× from the left edge. */
function lumenButton(text: string, role: string): HTMLElement {
  return roled(h("div", { class: "lumen-btn", "data-row": "bottom", text }), role);
}

function expires(at: number): string {
  const left = Math.max(0, Math.floor((at - Date.now()) / 1000));
  const s = left % 60;
  return `expires ${Math.floor(left / 60)}:${s < 10 ? "0" : ""}${s}`;
}

/** "◌ Waiting for you to approve…   expires 4:52". */
function waitingLine(expiresAt: number | null, text: string, narrow = false): HTMLElement {
  return h("div", { class: `waiting${narrow ? " narrow" : ""}` }, h("i", { class: "spinner" }), h("span", { class: "grow", text }),
    expiresAt ? h("small", { "data-expires": String(expiresAt), text: expires(expiresAt) }) : null);
}

/** Code tiles (TilesLarge): each character drops in, 35 ms apart; 6 digits get a gap after 3. */
function codeTiles(code: string): HTMLElement {
  const row = h("div", { class: "tiles" });
  code.slice(0, 8).split("").forEach((c, i) => {
    const t = h("span", { text: c, style: `animation-delay:${i * 35}ms` });
    if (code.length === 6 && i === 3) t.classList.add("gap");
    row.appendChild(t);
  });
  return row;
}

/** Success: green ring draws, then the check, then "Signed in as …" rises in. */
function successMark(kind: "plex" | "jellyfin", user: string, detail: string): HTMLElement {
  const ring = svgEl("0 0 148 148", "success-ring",
    '<circle class="sr-fill" cx="74" cy="74" r="72"/><circle class="sr-arc" cx="74" cy="74" r="72"/>' +
    '<path class="sr-check" d="M46.25 77.1L65.4 96.2L103.6 55.5"/>');
  const initial = (user || "?").charAt(0).toUpperCase();
  return h("div", { class: "success" }, ring,
    h("div", { class: "success-text" },
      h("div", { class: "success-who" }, h("span", { class: `avatar avatar-${kind}`, text: initial }), h("b", { text: `Signed in as ${user || "you"}` })),
      h("div", { class: "success-detail", text: detail })));
}

/**
 * Teaser wall (PosterWall): 6×4 poster tiles in the mock art's palettes, masked to fade in from
 * the left, tilted in perspective. Drawn once into a canvas (static); the tilt is a CSS 3-D
 * transform of that one layer.
 */
function posterWall(): HTMLElement {
  const W = 1120, H = 1040;
  const canvas = h("canvas", { class: "wall", width: W, height: H }) as HTMLCanvasElement;
  const g = canvas.getContext("2d");
  if (!g) return canvas;
  const WALL = [
    ["#3a1c0c", "#c46a28", "#f0a04a", "#7a3a14"], ["#dfe7e4", "#3f6d68", "#1d3b38"], ["#0b0d1a", "#3b2238", "#1a1020"],
    ["#1a2340", "#6a4a7a", "#0c0f1c"], ["#0b0614", "#2a1030", "#ff5fa8"], ["#4a5a55", "#9db0a6", "#141c1a"],
    ["#2b0f1a", "#b4472e", "#3a1a14"], ["#1a0d08", "#8c4a22", "#f0b070"], ["#e0a070", "#3a8aa0", "#14485a"],
    ["#c8d0d8", "#8090a0", "#2a343e"], ["#14080a", "#6a1018", "#0c0406"], ["#0a0c14", "#2a3a5a", "#0c0e16"],
  ];
  const tw = 168, th = 252, r = 20;
  let k = 0;
  for (let c = 0; c < 6; c++) for (let row = 0; row < 4; row++) {
    const p = WALL[(k++ * 5 + c) % WALL.length];
    const x = c * 192, y = row * 276 - (c % 2) * 120;
    const grad = g.createLinearGradient(0, y, 0, y + th);
    p.forEach((col, i) => grad.addColorStop(i / (p.length - 1), col));
    g.fillStyle = grad;
    roundRect(g, x, y, tw, th, r);
    g.fill();
  }
  g.globalCompositeOperation = "destination-in";
  const mx = g.createLinearGradient(0, 0, W, 0);
  mx.addColorStop(0, "rgba(0,0,0,0)"); mx.addColorStop(0.35, "rgba(0,0,0,.55)"); mx.addColorStop(0.7, "#000"); mx.addColorStop(1, "#000");
  g.fillStyle = mx; g.fillRect(0, 0, W, H);
  const my = g.createLinearGradient(0, 0, 0, H);
  my.addColorStop(0, "rgba(0,0,0,0)"); my.addColorStop(0.22, "#000"); my.addColorStop(0.7, "#000"); my.addColorStop(1, "rgba(0,0,0,0)");
  g.fillStyle = my; g.fillRect(0, 0, W, H);
  return canvas;
}

function roundRect(g: CanvasRenderingContext2D, x: number, y: number, w: number, hh: number, r: number): void {
  g.beginPath();
  g.moveTo(x + r, y);
  g.arcTo(x + w, y, x + w, y + hh, r);
  g.arcTo(x + w, y + hh, x, y + hh, r);
  g.arcTo(x, y + hh, x, y, r);
  g.arcTo(x, y, x + w, y, r);
  g.closePath();
}
