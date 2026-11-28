/** Settings: signed-in servers (sign out / add), progress sync, about. */
import { VERSION, type App, type Screen } from "../app";
import { KIND_LABEL } from "../model";
import { platform, type Action } from "../platform";
import { clear, h, serverMark } from "../ui/dom";
import { Focus } from "../ui/focus";
import { welcomeScreen } from "./onboarding";

export function settingsScreen(app: App): Screen {
  const list = h("div", { class: "settings-list" });
  const el = h("div", { class: "screen settings" },
    h("div", { class: "page-head" }, h("h1", { text: "Settings" }), h("p", { text: "Servers, sync and about" })),
    list,
  );
  const focus = new Focus(el);
  const handlers = new Map<HTMLElement, () => void>();
  let armed: HTMLElement | null = null;

  function row(rowName: string, title: string, sub: string, value: string, onOk: () => void, lead?: HTMLElement): HTMLElement {
    const r = h("div", { class: "srow", "data-row": rowName }, lead ?? null, h("div", { class: "srow-text" }, h("b", { text: title }), h("span", { text: sub })), h("div", { class: "pill", text: value }));
    handlers.set(r, onOk);
    return r;
  }

  function render(): void {
    clear(list);
    handlers.clear();
    list.appendChild(h("div", { class: "section", text: "SERVERS" }));
    for (const s of app.store.servers()) {
      const r = row(`srv-${s.kind}`, `${KIND_LABEL[s.kind]} · ${s.serverName}`, `${s.userName} · ${s.baseUrl}`, "Sign out", () => {
        // two presses: the first arms, the second signs out
        if (armed !== r) { armed = r; (r.querySelector(".pill") as HTMLElement).textContent = "Press OK again"; return; }
        app.store.remove(s.kind);
        armed = null;
        if (!app.store.servers().length) { app.reset(welcomeScreen(app)); return; }
        render();
        focus.first();
      }, serverMark(s.kind, "mark"));
      list.appendChild(r);
    }
    list.appendChild(row("add", "Add a server", "Plex, Jellyfin or Emby — all join the same Home", "Add", () => app.push(welcomeScreen(app, true))));
    list.appendChild(h("div", { class: "section", text: "SYNC" }));
    const st = app.store.settings();
    list.appendChild(row("sync", "Jellyfin & Emby: sync progress & watched", "Report playback position back to the server. Plex is always read-only.", st.syncProgress ? "On" : "Off", () => {
      app.store.setSettings({ ...st, syncProgress: !st.syncProgress });
      render();
      focus.first("sync");
    }));
    list.appendChild(h("div", { class: "section", text: "ABOUT" }));
    list.appendChild(row("about", `LumenPlay ${VERSION}`, `${platform === "webos" ? "LG webOS" : platform === "tizen" ? "Samsung Tizen" : "Browser"} · one home for Plex, Jellyfin and Emby`, "", () => undefined));
  }

  render();
  return {
    el,
    enter() { render(); focus.first(); },
    action(a: Action) {
      if (a === "up" || a === "down" || a === "left" || a === "right") {
        focus.move(a);
        if (armed && focus.element !== armed) { (armed.querySelector(".pill") as HTMLElement).textContent = "Sign out"; armed = null; }
        return true;
      }
      if (a === "ok") { const f = focus.element; if (f) handlers.get(f)?.(); return true; }
      return false;
    },
  };
}
