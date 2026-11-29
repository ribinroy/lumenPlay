/**
 * Settings, as on Android (settings/SettingsScreen.kt, ServersSection.kt, SettingsKit.kt) at 2×
 * the dp canvas: a section nav on the left (accent bar sliding between items) and the section's
 * pane on the right. Sections the TV app has: Servers (a tab per server; the selected server's
 * card: account, server, address, access, progress sync for Jellyfin / Emby, sign out or
 * connect), Display (card size) and About.
 */
import { VERSION, type App, type Screen } from "../app";
import { KIND_LABEL, type ServerKind } from "../model";
import { platform, type Action } from "../platform";
import type { ServerConfig } from "../store";
import { headerLogo } from "../ui/chrome";
import { clear, h, markTile } from "../ui/dom";
import { Focus } from "../ui/focus";
import { optionSheet, pillButton, type Sheet } from "../ui/sheet";
import { welcomeScreen } from "./onboarding";

type Section = "servers" | "display" | "about";
const SECTIONS: Array<[Section, string, string]> = [
  ["servers", "Servers", "Sign in once — both libraries merge into one Home."],
  ["display", "Display", "How Home looks."],
  ["about", "About", "LumenPlay for TVs."],
];
const KINDS: ServerKind[] = ["plex", "jellyfin", "emby"];
const CARD_SIZES: Array<[string, string]> = [["s", "S"], ["m", "M"], ["l", "L"], ["xl", "XL"], ["xxl", "XXL"]];

const ICONS: Record<Section, string> = {
  servers: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><rect x="2" y="2.5" width="12" height="4.5" rx="2"/><rect x="2" y="9" width="12" height="4.5" rx="2"/></g><circle cx="4.5" cy="4.75" r=".8" fill="currentColor"/><circle cx="4.5" cy="11.25" r=".8" fill="currentColor"/>',
  display: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><rect x="1.5" y="2" width="13" height="9" rx="2"/><path d="M5 14h6"/></g>',
  about: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><circle cx="8" cy="8" r="6.5"/><path d="M8 7.3v4.2"/></g><circle cx="8" cy="4.9" r=".9" fill="currentColor"/>',
};

export function settingsScreen(app: App): Screen {
  let section: Section = "servers";
  let tab: ServerKind = (app.demo ? "plex" : app.store.servers()[0]?.kind) ?? "plex";
  let armed: HTMLElement | null = null;
  let sheet: Sheet | null = null;

  const bar = h("i", { class: "set-bar" });
  const nav = h("div", { class: "set-nav" });
  const navItems = new Map<HTMLElement, Section>();
  SECTIONS.forEach(([s, title]) => {
    const icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    icon.setAttribute("viewBox", "0 0 16 16");
    icon.setAttribute("class", "set-nav-icon");
    icon.innerHTML = ICONS[s];
    const item = h("div", { class: "set-nav-item", "data-row": `nav-${s}` }, icon, h("span", { text: title }));
    navItems.set(item, s);
    nav.appendChild(item);
  });
  const paneTitle = h("div", { class: "set-pane-title" });
  const paneSub = h("div", { class: "set-pane-sub" });
  const body = h("div", { class: "set-body" });
  const el = h("div", { class: "screen settings-screen" },
    h("div", { class: "set-bg" }), headerLogo(),
    h("div", { class: "set-side" }, h("div", { class: "set-title", text: "Settings" }), h("div", { class: "set-lead", text: "LumenPlay preferences" }), bar, nav,
      h("div", { class: "set-version", text: `LumenPlay ${VERSION}` })),
    h("div", { class: "set-pane" }, paneTitle, paneSub, body));
  const focus = new Focus(el, (f) => {
    const s = navItems.get(f);
    if (s && s !== section) { section = s; renderPane(); }
    const k = f.getAttribute("data-tab") as ServerKind | null;
    if (k && k !== tab) {
      tab = k;
      renderPane();
      const again = body.querySelector(`[data-tab="${k}"]`) as HTMLElement | null;
      if (again) focus.set(again);
    }
    if (armed && f !== armed) { armed.textContent = "Sign out"; armed = null; }
    paintNav();
  });
  const handlers = new Map<HTMLElement, () => void>();

  const servers = (): ServerConfig[] => (app.demo ? demoServers() : app.store.servers());

  function paintNav(): void {
    const i = SECTIONS.findIndex((s) => s[0] === section);
    navItems.forEach((s, item) => item.classList.toggle("selected", s === section));
    bar.style.transform = `translate3d(0, ${306 + 76 * i + 18}px, 0)`;
  }

  function renderPane(keepRow?: string | null): void {
    handlers.clear();
    clear(body);
    const meta = SECTIONS.filter((s) => s[0] === section)[0];
    paneTitle.textContent = meta[1];
    paneSub.textContent = meta[2];
    if (section === "servers") serversPane();
    else if (section === "display") displayPane();
    else aboutPane();
    if (keepRow) { const again = body.querySelector(`[data-row="${keepRow}"]`) as HTMLElement | null; if (again) focus.set(again); }
  }

  // ── Servers ─────────────────────────────────────────────────────────────────────────────
  function serversPane(): void {
    const tabs = h("div", { class: "srv-tabs" });
    for (const k of KINDS) {
      const cfg = servers().filter((s) => s.kind === k)[0];
      tabs.appendChild(h("div", { class: `srv-tab${k === tab ? " selected" : ""}`, "data-row": "tabs", "data-tab": k },
        markTile(k, 56),
        h("div", { class: "srv-tab-text" },
          h("div", { class: "srv-tab-name" }, h("b", { text: KIND_LABEL[k] }), h("i", { class: `dot${cfg ? " on" : ""}` })),
          h("span", { text: cfg ? cfg.userName || "Connected" : "Not connected" }))));
    }
    body.appendChild(tabs);
    const cfg = servers().filter((s) => s.kind === tab)[0];
    const card = h("div", { class: "srv-card" });
    card.appendChild(h("div", { class: "srv-card-head" }, markTile(tab, 60),
      h("div", { class: "srv-card-titles" }, h("b", { text: KIND_LABEL[tab] }),
        h("span", { text: cfg ? (tab === "plex" ? "plex.tv" : cfg.serverName) : tab === "plex" ? "Sign in with a link code" : tab === "jellyfin" ? "Quick Connect" : "Sign in with your Emby user" })),
      h("div", { class: `status-pill${cfg ? "" : " off"}` }, h("i", {}), h("span", { text: cfg ? "Connected" : "Not connected" }))));
    if (cfg) {
      const initial = (cfg.userName || "?").charAt(0).toUpperCase();
      card.appendChild(h("div", { class: "srv-account" }, h("span", { class: `avatar big avatar-${tab}`, text: initial }),
        h("div", { class: "srv-account-text" }, h("b", { text: cfg.userName || "Signed in" }), h("span", { text: `Signed in · ${tab === "plex" ? "plex.tv" : cfg.serverName}` }))));
      const host = cfg.baseUrl.replace(/^https?:\/\//, "");
      const lan = /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|media\.local)/.test(host);
      card.append(info("Server", cfg.serverName), info("Address", `${host}${lan ? " · LAN" : ""}`));
      if (tab === "plex") {
        card.appendChild(info("Access", null, h("span", { class: "badge-ro" }, lockIcon(), h("span", { text: "Read-only" }))));
      } else {
        const st = app.store.settings();
        const row = h("div", { class: "glass-row set-row", "data-row": "sync" },
          h("div", { class: "row-text" }, h("b", { text: "Sync progress & watched" }), h("span", { text: `Report playback position back to ${KIND_LABEL[tab]}.` })),
          toggle(st.syncProgress));
        handlers.set(row, () => { app.store.setSettings({ ...app.store.settings(), syncProgress: !app.store.settings().syncProgress }); renderPane("sync"); });
        card.appendChild(row);
      }
      card.appendChild(h("div", { class: "srv-note", text: tab === "plex"
        ? "LumenPlay reads this library and its resume points but never writes to it — progress and “watched” stay as Plex has them."
        : `Resume points and “watched” go back to ${KIND_LABEL[tab]} as you watch, when sync is on.` }));
      const out = pillButton("Sign out", "srv-actions");
      handlers.set(out, () => {
        // two presses: the first arms, the second signs out
        if (armed !== out) { armed = out; out.textContent = "Press OK again"; return; }
        armed = null;
        if (app.demo) return;
        app.store.remove(tab);
        if (!app.store.servers().length) { app.reset(welcomeScreen(app)); return; }
        renderPane("tabs");
      });
      card.appendChild(h("div", { class: "srv-actions" }, out));
    } else {
      card.appendChild(h("div", { class: "srv-empty", text: tab === "plex"
        ? "Sign in with a short code at plex.tv/link — no typing on the TV."
        : tab === "jellyfin" ? "Approve a Quick Connect code from any signed-in device." : "Sign in once with your Emby user — the password isn't kept." }));
      const go = pillButton(tab === "emby" ? "Sign in" : "Get a code", "srv-actions", true);
      handlers.set(go, () => app.push(welcomeScreen(app, true)));
      card.appendChild(h("div", { class: "srv-actions" }, go));
    }
    body.appendChild(card);
  }

  // ── Display ─────────────────────────────────────────────────────────────────────────────
  function displayPane(): void {
    const size = app.store.settings().cardSize ?? "l";
    const label = (CARD_SIZES.filter((c) => c[0] === size)[0] ?? ["l", "L"])[1];
    const row = h("div", { class: "glass-row set-row", "data-row": "cards" },
      h("div", { class: "row-text" }, h("b", { text: "Card size" }), h("span", { text: "Posters and thumbnails on Home." })),
      h("div", { class: "value-pill" }, h("span", { text: label }), h("i", { text: "›" })));
    handlers.set(row, () => {
      sheet = optionSheet(el, "Card size", "Posters and thumbnails on Home.", CARD_SIZES.map(([id, l]) => ({ id, label: l })), [size], (id) => {
        app.store.setSettings({ ...app.store.settings(), cardSize: id });
        renderPane("cards");
      }, () => { sheet = null; const r = body.querySelector('[data-row="cards"]') as HTMLElement | null; if (r) focus.set(r); });
    });
    body.appendChild(row);
  }

  // ── About ───────────────────────────────────────────────────────────────────────────────
  function aboutPane(): void {
    const tv = platform === "webos" ? "LG webOS" : platform === "tizen" ? "Samsung Tizen" : "Browser";
    body.appendChild(h("div", { class: "glass-row set-row", "data-row": "about" },
      h("div", { class: "row-text" }, h("b", { text: `LumenPlay ${VERSION}` }), h("span", { text: `${tv} · one Home for Plex, Jellyfin and Emby` }))));
  }

  function info(label: string, value: string | null, node?: HTMLElement): HTMLElement {
    return h("div", { class: "srv-info" }, h("span", { class: "srv-info-label", text: label }), node ?? h("span", { class: "srv-info-value", text: value ?? "" }));
  }

  paintNav();
  renderPane();

  return {
    el,
    enter() { if (!focus.element) focus.first(`nav-${section}`); else renderPane(focus.element.getAttribute("data-row")); },
    action(a: Action) {
      if (sheet) { sheet.action(a); return true; }
      const f = focus.element;
      const onNav = !!f && navItems.has(f);
      if (onNav && (a === "right" || a === "ok")) { const first = body.querySelector("[data-row]") as HTMLElement | null; if (first) focus.set(first); return true; }
      if (onNav && (a === "up" || a === "down")) {
        const i = SECTIONS.findIndex((s) => s[0] === section) + (a === "up" ? -1 : 1);
        const target = Array.from(navItems.keys())[i];
        if (target) focus.set(target);
        return true;
      }
      if (a === "left" || a === "right" || a === "up" || a === "down") { if (!focus.move(a) && a === "left") { const item = Array.from(navItems.keys()).filter((k) => navItems.get(k) === section)[0]; if (item) focus.set(item); } return true; }
      if (a === "ok") { if (f) handlers.get(f)?.(); return true; }
      if (a === "back" && !onNav) { const item = Array.from(navItems.keys()).filter((k) => navItems.get(k) === section)[0]; if (item) { focus.set(item); return true; } }
      return false;
    },
  };
}

function toggle(on: boolean): HTMLElement { return h("span", { class: `toggle${on ? " on" : ""}` }, h("i", {})); }

function lockIcon(): SVGSVGElement {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  s.setAttribute("viewBox", "0 0 16 16");
  s.setAttribute("class", "lock");
  s.innerHTML = '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M4.5 7V5a3.5 3.5 0 0 1 7 0v2"/><rect x="1.5" y="7" width="13" height="8.5" rx="2.2"/></g>';
  return s;
}

function demoServers(): ServerConfig[] {
  return [
    { kind: "plex", baseUrl: "http://media.local:32400", token: "", machineId: "demo-plex", serverName: "Home Server", userName: "Alex" },
    { kind: "jellyfin", baseUrl: "http://media.local:8096", token: "", userId: "", serverId: "demo-jellyfin", serverName: "Media Room", userName: "Alex" },
  ];
}
