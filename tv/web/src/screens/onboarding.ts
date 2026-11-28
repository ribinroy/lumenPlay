/**
 * First run (as on Android): Plex / Jellyfin / Emby cards. Plex = a code at plex.tv/link;
 * Jellyfin = server address, then a Quick Connect code approved from any signed-in device;
 * Emby = address + user name + password (used once, never stored). Success → Home.
 */
import type { App, Screen } from "../app";
import * as jf from "../api/jellyfin";
import * as plex from "../api/plex";
import { scanForServers, type Found } from "../discover";
import { normalizeUrl } from "../http";
import { KIND_LABEL, type ServerKind } from "../model";
import { actionOf, type Action } from "../platform";
import { clear, h, logoMark, serverMark } from "../ui/dom";
import { Focus } from "../ui/focus";
import { homeScreen } from "./home";

/** [fromSettings]: opened from Settings → Add a server (Back returns there). */
export function welcomeScreen(app: App, _fromSettings = false): Screen {
  const card = (kind: ServerKind, title: string, text: string) =>
    h("div", { class: `opt opt-${kind}`, "data-row": "cards", "data-kind": kind }, serverMark(kind, "mark big"), h("b", { text: title }), h("span", { text }));
  const el = h("div", { class: "screen welcome" },
    h("div", { class: "topbar" }, logoMark("logo")),
    h("div", { class: "welcome-head" },
      h("div", { class: "eyebrow", text: "WELCOME TO LUMEN PLAY" }),
      h("h1", { text: "Connect your libraries" }),
      h("p", { text: "Sign in to Plex, Jellyfin or Emby — or all three. Everything lands in one Home, with one player." })),
    h("div", { class: "opts" },
      card("plex", "Connect Plex", "Enter a short code at plex.tv/link — no typing on the TV."),
      card("jellyfin", "Connect Jellyfin", "Approve a Quick Connect code from any signed-in device."),
      card("emby", "Connect Emby", "Sign in once with your Emby user — the password isn't kept.")),
    h("div", { class: "welcome-foot", text: "Connect one now and add the others any time in Settings." }),
  );
  const focus = new Focus(el);
  // signed in → a fresh Home (from Settings too: the new server's rows join it)
  const done = () => app.reset(homeScreen(app));
  return {
    el,
    enter() { if (!focus.element) focus.first("cards"); },
    action(a: Action) {
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok") {
        const kind = focus.element?.getAttribute("data-kind") as ServerKind | null;
        if (kind === "plex") app.push(plexScreen(app, done));
        else if (kind === "jellyfin") app.push(jellyfinScreen(app, done));
        else if (kind === "emby") app.push(embyScreen(app, done));
        return true;
      }
      return false;
    },
  };
}

// ── shared bits ─────────────────────────────────────────────────────────────────────────────

function codeTiles(code: string): HTMLElement {
  return h("div", { class: "tiles" }, ...code.split("").map((c) => h("span", { text: c })));
}

function page(kind: ServerKind, title: string, sub: string, body: HTMLElement): HTMLElement {
  return h("div", { class: `screen connect connect-${kind}` },
    h("div", { class: "topbar" }, logoMark("logo")),
    h("div", { class: "connect-card" },
      h("div", { class: "connect-head" }, serverMark(kind, "mark big"), h("div", {}, h("h2", { text: title }), h("p", { text: sub }))),
      body));
}

/** A text field: OK opens the TV keyboard; Enter / Down on the keyboard moves on. */
function field(label: string, placeholder: string, type = "text", value = ""): { wrap: HTMLElement; input: HTMLInputElement } {
  const input = h("input", { type, placeholder, value, autocomplete: "off", autocapitalize: "off", spellcheck: "false" }) as HTMLInputElement;
  const wrap = h("label", { class: "field", "data-row": `f-${label}` }, h("span", { text: label.toUpperCase() }), input);
  return { wrap, input };
}

/** Focus + keyboard handling for pages with text fields and buttons. */
function formScreen(el: HTMLElement, onOk: (f: HTMLElement) => void, cleanup?: () => void, withFocus?: (f: Focus) => void): Screen {
  const focus = new Focus(el);
  withFocus?.(focus);
  const typingIn = () => (document.activeElement instanceof HTMLInputElement ? document.activeElement : null);
  // keys typed into an <input> arrive here first: leave the field on Up / Down / Enter
  el.addEventListener("keydown", (e) => {
    const input = typingIn();
    if (!input) return;
    const a = actionOf(e.keyCode, true);
    if (e.keyCode === 13 || a === "down" || a === "up") {
      e.preventDefault();
      e.stopPropagation();
      input.blur();
      focus.move(a === "up" ? "up" : "down");
    } else if (a === "back") {
      e.preventDefault();
      e.stopPropagation();
      input.blur();
    }
  }, true);
  return {
    el,
    enter() { if (!focus.element) focus.first(); },
    action(a: Action) {
      if (typingIn()) return true;
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok") {
        const f = focus.element;
        if (!f) return true;
        const input = f.querySelector("input");
        if (input) { input.focus(); return true; }
        onOk(f);
        return true;
      }
      return false;
    },
    destroy: cleanup,
  };
}

function button(text: string, row: string, primary = false): HTMLElement {
  return h("div", { class: `btn${primary ? " primary" : ""}`, "data-row": row, text });
}

/**
 * "Found on your network": Jellyfin / Emby servers on the TV's LAN (see discover.ts), one button
 * each, added as they answer. The first one found takes focus if the address field is still
 * empty and focused, so OK straight away connects to it.
 */
function serverFinder(wantEmby: boolean, addr: HTMLInputElement, onPick: (f: Found) => void) {
  const label = h("div", { class: "label", text: "LOOKING FOR SERVERS ON YOUR NETWORK…" });
  const row = h("div", { class: "found" });
  const wrap = h("div", { class: "finder" }, label, row);
  const picks = new Map<HTMLElement, Found>();
  let focus: Focus | undefined;
  const scan = scanForServers((f) => {
    if (f.emby !== wantEmby) return;
    const b = h("div", { class: "btn found-btn", "data-row": "found" }, h("span", { text: f.info.name }), h("small", { text: f.host }));
    picks.set(b, f);
    row.appendChild(b);
    label.textContent = "FOUND ON YOUR NETWORK";
    const onAddr = focus?.element?.contains(addr) && document.activeElement !== addr && !addr.value.trim();
    if (picks.size === 1 && onAddr) focus?.set(b);
  }, () => { label.textContent = "TYPE YOUR SERVER'S ADDRESS"; });
  void scan.done.then(() => { if (!picks.size) label.textContent = "NO SERVER FOUND AUTOMATICALLY — TYPE ITS ADDRESS BELOW"; });
  return {
    wrap,
    /** OK on a found server: fill in its address and go. True if [el] was one. */
    pick(el: HTMLElement): boolean {
      const f = picks.get(el);
      if (!f) return false;
      addr.value = `${f.host}:${f.url.split(":").pop()}`;
      onPick(f);
      return true;
    },
    attach(f: Focus) { focus = f; },
    stop() { scan.cancel(); },
  };
}

// ── Plex ────────────────────────────────────────────────────────────────────────────────────

function plexScreen(app: App, done: () => void): Screen {
  const body = h("div", { class: "connect-body" });
  const el = page("plex", "Plex", "Sign in with a link code", body);
  let alive = true;
  let poll: ReturnType<typeof setTimeout> | undefined;
  const choices = new Map<HTMLElement, plex.PlexServerChoice>();
  let accountToken = "";

  const status = (text: string, error = false) => { clear(body); body.appendChild(h("div", { class: error ? "status error" : "status", text })); };

  async function begin(): Promise<void> {
    status("Getting a code…");
    try {
      const pin = await plex.createPin(app.identity);
      if (!alive) return;
      clear(body);
      body.append(h("div", { class: "label", text: "YOUR CODE" }), codeTiles(pin.code),
        h("p", { class: "instr" }, "On your phone or computer go to ", h("b", { class: "accent", text: plex.LINK_URL }), " and enter this code."),
        h("div", { class: "waiting", text: "Waiting for you to approve…" }),
        button("Get a new code", "actions"));
      formRef.enter?.();
      const check = async () => {
        if (!alive) return;
        if (Date.now() > pin.expiresAt) { status("The code expired."); body.appendChild(button("Get a new code", "actions", true)); formRef.enter?.(); return; }
        try {
          const token = await plex.pinToken(app.identity, pin.id);
          if (token) { accountToken = token; await pickServer(); return; }
        } catch { /* keep polling */ }
        poll = setTimeout(check, 2000);
      };
      poll = setTimeout(check, 2000);
    } catch {
      status("plex.tv didn't answer. Check the TV's internet connection.", true);
      body.appendChild(button("Try again", "actions", true));
      formRef.enter?.();
    }
  }

  async function pickServer(): Promise<void> {
    status("Finding your servers…");
    try {
      const list = await plex.servers(app.identity, accountToken);
      if (!alive) return;
      if (list.length === 1) return connect(list[0]);
      if (!list.length) { status("No Plex server on this account.", true); return; }
      clear(body);
      body.appendChild(h("div", { class: "label", text: "CHOOSE YOUR SERVER" }));
      choices.clear();
      list.forEach((c) => { const b = button(c.name, `srv-${c.machineId}`); choices.set(b, c); body.appendChild(b); });
      formRef.enter?.();
    } catch { status("Couldn't list your Plex servers.", true); }
  }

  async function connect(c: plex.PlexServerChoice): Promise<void> {
    status(`Connecting to ${c.name}…`);
    const uri = await plex.reachableUri(app.identity, c);
    if (!alive) return;
    if (!uri) { status(`${c.name} didn't answer on any address.`, true); body.appendChild(button("Try again", "actions", true)); formRef.enter?.(); return; }
    const userName = await plex.accountName(app.identity, accountToken);
    app.store.save({ kind: "plex", baseUrl: uri, token: c.token || accountToken, machineId: c.machineId, serverName: c.name, userName });
    done();
  }

  const formRef = formScreen(el, (f) => {
    const c = choices.get(f);
    if (c) void connect(c); else void begin();
  }, () => { alive = false; if (poll) clearTimeout(poll); });
  void begin();
  return formRef;
}

// ── Jellyfin ────────────────────────────────────────────────────────────────────────────────

function jellyfinScreen(app: App, done: () => void): Screen {
  const body = h("div", { class: "connect-body" });
  const el = page("jellyfin", "Jellyfin", "Quick Connect", body);
  const addr = field("Server address", "192.168.0.20:8096");
  const go = button("Get a code", "actions", true);
  const err = h("div", { class: "status error" });
  const finder = serverFinder(false, addr.input, () => void start());
  body.append(finder.wrap, addr.wrap, go, err);
  let alive = true;
  let poll: ReturnType<typeof setTimeout> | undefined;

  async function start(): Promise<void> {
    err.textContent = "";
    const url = normalizeUrl(addr.input.value);
    if (!url) { err.textContent = "Type the server address, e.g. 192.168.0.20:8096."; return; }
    go.textContent = "Checking…";
    try {
      const info = await jf.publicInfo(url, app.identity);
      if (jf.isEmby(info)) throw new Error("That's an Emby server — go back and choose Connect Emby.");
      const qc = await jf.quickConnectInitiate(url, app.identity);
      if (!alive) return;
      clear(body);
      body.append(h("div", { class: "label", text: `YOUR CODE · ${info.name}` }), codeTiles(qc.code),
        h("p", { class: "instr" }, "On a signed-in device open ", h("b", { text: "Jellyfin → Settings → Quick Connect" }), " and enter this code."),
        h("div", { class: "waiting", text: "Waiting for you to approve…" }));
      const check = async () => {
        if (!alive) return;
        try {
          if (await jf.quickConnectApproved(url, app.identity, qc.secret)) {
            const s = await jf.authenticateWithQuickConnect(url, app.identity, qc.secret);
            app.store.save({ kind: "jellyfin", baseUrl: url, token: s.token, userId: s.userId, userName: s.userName, serverId: s.serverId || info.id, serverName: info.name });
            done();
            return;
          }
        } catch { /* keep polling */ }
        poll = setTimeout(check, 2000);
      };
      poll = setTimeout(check, 2000);
    } catch (e) {
      go.textContent = "Get a code";
      err.textContent = e instanceof Error && e.message && !/^HTTP|timeout|fetch/i.test(e.message) ? e.message : `No Jellyfin server answered at ${url}.`;
    }
  }

  return formScreen(el, (f) => { if (finder.pick(f)) return; if (f === go) void start(); },
    () => { alive = false; finder.stop(); if (poll) clearTimeout(poll); }, (f) => finder.attach(f));
}

// ── Emby ────────────────────────────────────────────────────────────────────────────────────

function embyScreen(app: App, done: () => void): Screen {
  const body = h("div", { class: "connect-body" });
  const el = page("emby", "Emby", "Sign in with your Emby user", body);
  const addr = field("Server address", "192.168.0.20:8096");
  const user = field("User name", "user");
  const pass = field("Password", "password", "password");
  const go = button("Connect", "actions", true);
  const err = h("div", { class: "status error" });
  let form: Focus | undefined;
  // a found server fills in the address; the user name comes next
  const finder = serverFinder(true, addr.input, () => { const u = el.querySelector<HTMLElement>(`[data-row="f-User name"]`); if (u && form) form.set(u); });
  body.append(finder.wrap, addr.wrap, user.wrap, pass.wrap, go, err,
    h("p", { class: "hint", text: "The password is used once to get a sign-in token and is never stored." }));

  async function connect(): Promise<void> {
    err.textContent = "";
    const url = normalizeUrl(addr.input.value);
    if (!url) { err.textContent = "Type the server address, e.g. 192.168.0.20:8096."; return; }
    if (!user.input.value.trim()) { err.textContent = "Type your Emby user name."; return; }
    go.textContent = "Checking…";
    try {
      const info = await jf.publicInfo(url, app.identity).catch(() => { throw new Error(`No Emby server answered at ${url}.`); });
      if (!jf.isEmby(info)) throw new Error(`That's a ${KIND_LABEL.jellyfin} server — go back and choose Connect Jellyfin.`);
      const s = await jf.authenticateByName(url, app.identity, user.input.value.trim(), pass.input.value);
      pass.input.value = "";
      app.store.save({ kind: "emby", baseUrl: url, token: s.token, userId: s.userId, userName: s.userName, serverId: s.serverId || info.id, serverName: info.name });
      done();
    } catch (e) {
      go.textContent = "Connect";
      err.textContent = e instanceof Error ? e.message : "Emby sign-in failed.";
    }
  }

  return formScreen(el, (f) => { if (finder.pick(f)) return; if (f === go) void connect(); }, () => finder.stop(), (f) => { form = f; finder.attach(f); });
}
