/**
 * Another person signs in to a server that is signed in already (Android WhoIsWatching's Quick
 * Connect step): Jellyfin with a code or a password, Emby with a password. Used once; what comes back
 * is a token. [SignInAs.user]: who it has to be (null: anybody, Settings → Add someone).
 */
import * as jf from "../api/jellyfin";
import type { App, Screen } from "../app";
import { blockedNote } from "../browserNotes";
import { BROWSER_BUILD } from "../buildTarget";
import { demoApproval, demoCode } from "../demoProfiles";
import { blockedReason } from "../mixedContent";
import { KIND_LABEL } from "../model";
import type { Action } from "../platform";
import { PROFILE_COPY, type LikeKind, type ProfileUser } from "../profiles";
import { QC_LIFETIME_MS } from "../signIn";
import { PollFailures } from "../signInPoll";
import type { JellyfinLikeConfig } from "../store";
import { Ambient, DEFAULT_AMBIENT, headerLogo } from "../ui/chrome";
import { h, serverGlyph } from "../ui/dom";
import { Focus } from "../ui/focus";
import { fieldsSheet, type Sheet, type SheetError } from "../ui/sheet";
import { codeTiles, waitingLine } from "./onboarding";

const POLL_MS = 2000;
const sleep = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));

export interface SignInAs {
  cfg: JellyfinLikeConfig;
  user: ProfileUser | null;
  /** Signed in, as the right person. An error to show, or null. */
  onDone(s: jf.SignIn): Promise<string | null>;
  /** Somebody else signed in. */
  onOther?(s: jf.SignIn): void;
  onCancel(): void;
  /** "Continue without …" (none: there is nothing to go on with). */
  onSkip?(): void;
}

/** One code on [cfg]'s server, until it is approved. Throws an Error with the words to show; null: nobody waits any more. */
export async function quickConnect(cfg: JellyfinLikeConfig, id: jf.Identity, onCode: (code: string) => void, alive: () => boolean): Promise<jf.SignIn | null> {
  let qc: jf.QuickConnect;
  try { qc = await jf.quickConnectInitiate(cfg.baseUrl, id); } catch { throw new Error("Quick Connect isn't available on this Jellyfin server."); }
  if (!alive()) return null;
  onCode(qc.code);
  const end = Date.now() + QC_LIFETIME_MS, failures = new PollFailures();
  while (Date.now() < end) {
    await sleep(POLL_MS);
    if (!alive()) return null;
    let approved: boolean;
    try { approved = await jf.quickConnectApproved(cfg.baseUrl, id, qc.secret); failures.ok(); } catch (e) {
      const next = failures.failed(e);
      if (next === "expired") break;
      if (next === "fatal") throw new Error("Jellyfin didn't answer. Try again.");
      continue;
    }
    if (!alive()) return null;
    if (!approved) continue;
    try { return await jf.authenticateWithQuickConnect(cfg.baseUrl, id, qc.secret); } catch { throw new Error("Jellyfin didn't answer. Try again."); }
  }
  throw new Error("The code expired. Try again.");
}

export function profileSignInScreen(app: App, o: SignInAs): Screen {
  const kind = o.cfg.kind as LikeKind, label = KIND_LABEL[kind], who = o.user ? o.user.name : null;
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const body = h("div", { class: "psi-body" });
  const row = h("div", { class: "kpin-row psi-row" });
  const el = h("div", { class: "screen kpin psi" }, ambient.el, headerLogo(), h("div", { class: "kpin-panel wide" },
    h("div", { class: "kpin-title psi-title" }, serverGlyph(kind, "psi-mark"), h("span", { text: who ? `Sign in as ${who} on ${label}` : `Sign in to ${label}` })), body, row));
  const focus = new Focus(el);
  const keys = new Map<HTMLElement, () => void>();
  let sheet: Sheet | null = null;
  let alive = true;
  let run = 0;

  function paint(code: string | null, error: string | null): void {
    body.textContent = "";
    const as = who ? `signed in as ${who}` : "signed in as the person to add";
    body.appendChild(h("div", { class: "kpin-text", text: kind === "emby" ? "Sign in once with the password. It is used to get a sign-in token and is never stored."
      : `Open Jellyfin (Settings → Quick Connect) or LumenPlay (Settings → Servers → Sign in a device) ${as} and enter this code.` }));
    if (kind === "jellyfin") {
      body.appendChild(h("div", { class: "psi-code" }, code ? codeTiles(code) : null));
      body.appendChild(error ? h("div", { class: "kpin-sub bad", text: error }) : waitingLine(null, code ? "Waiting for approval…" : "Getting a code…", true));
    } else if (error) body.appendChild(h("div", { class: "kpin-sub bad", text: error }));
    const had = focus.element ? focus.element.getAttribute("data-role") : null;
    row.textContent = "";
    keys.clear();
    const key = (role: string, text: string, act: () => void): HTMLElement => { const k = h("div", { class: "kpin-key act", "data-row": "k0", "data-role": role, role: "button", text }); keys.set(k, act); row.appendChild(k); return k; };
    const no = key("cancel", "Cancel", o.onCancel);
    if (o.onSkip) key("skip", `Continue without ${label}`, o.onSkip);
    key("password", kind === "emby" ? "Enter password" : "Use a password", password);
    if (error && kind === "jellyfin") key("again", "Try again", () => void start());
    if (!sheet) focus.set((had ? row.querySelector(`[data-role="${had}"]`) as HTMLElement | null : null) || (error || kind === "emby" ? row.lastChild as HTMLElement : no));
  }

  /** The right person? Then [SignInAs.onDone]. An error, or null. */
  async function take(s: jf.SignIn, viaCode: boolean): Promise<string | null> {
    if (o.user && s.userId !== o.user.id && o.onOther) o.onOther(s);
    if (o.user && s.userId !== o.user.id) return (viaCode ? PROFILE_COPY.otherApproved : PROFILE_COPY.otherUser)(s.userName, o.user.name);
    return o.onDone(s);
  }

  async function start(): Promise<void> {
    const mine = ++run, on = () => alive && run === mine;
    paint(null, null);
    try {
      let s: jf.SignIn | null;
      if (app.demo) { paint(await demoCode(), null); s = await demoApproval(o.user); } else s = await quickConnect(o.cfg, app.identity, (c) => { if (on()) paint(c, null); }, on);
      if (!s || !on()) return;
      const error = await take(s, true);
      if (error && on()) paint(null, error);
    } catch (e) { if (on()) paint(null, e instanceof Error ? e.message : String(e)); }
  }

  function password(): void {
    const before = focus.element;
    const fields = [{ label: "Password", placeholder: "password", secret: true }];
    sheet = fieldsSheet(el, who ? `Sign in as ${who}` : `Sign in to ${label}`, "The password is used once to get a sign-in token and is never stored.",
      who ? fields : [{ label: "User name", placeholder: "user" } as typeof fields[0]].concat(fields), "Sign in", async (v): Promise<SheetError> => {
        const user = (who || v[0]).trim();
        if (!user) return `Enter the ${label} user name.`;
        if (app.demo) return "Demo mode: nothing is signed in.";
        let s: jf.SignIn;
        try { s = await jf.authenticateByName(kind, o.cfg.baseUrl, app.identity, user, v[v.length - 1]); } catch (e) {
          const b = BROWSER_BUILD ? blockedReason(o.cfg.baseUrl, e) : null;
          return b ? blockedNote(b) : e instanceof Error && e.message && !/^HTTP/.test(e.message) ? e.message : `${label} sign-in failed.`;
        }
        if (!alive) return null;
        return take(s, false);
      }, () => { sheet = null; if (alive) focus.set(before && el.contains(before) ? before : row.lastChild as HTMLElement); });
  }

  if (kind === "jellyfin") void start(); else { paint(null, null); setTimeout(() => { if (alive) password(); }, 0); }
  return {
    el,
    destroy() { alive = false; ambient.destroy(); },
    action(a: Action, repeat: boolean) {
      if (sheet) return sheet.action(a);
      if (a === "back") { o.onCancel(); return true; }
      if (a === "ok") { const f = focus.element; if (f && !repeat) keys.get(f)?.(); return true; }
      if (a === "left" || a === "right" || a === "up" || a === "down") focus.move(a);
      return true;
    },
  };
}
