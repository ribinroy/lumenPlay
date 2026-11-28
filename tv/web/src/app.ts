/** App shell: shared context + a screen stack (Back pops; Back on the root exits the app). */
import type { Identity } from "./api/jellyfin";
import { apiFor, type Api } from "./library";
import { deviceName, exitApp, type Action } from "./platform";
import { Store } from "./store";
import { clear } from "./ui/dom";

export const VERSION = "0.1.0";

export interface Screen {
  el: HTMLElement;
  /** Handle a remote action; false = not handled (Back then pops the screen). */
  action(a: Action, repeat: boolean): boolean;
  /** Shown (again): e.g. Home refreshes resume points after the player. */
  enter?(): void;
  /** Removed for good. */
  destroy?(): void;
}

export class App {
  readonly store = new Store();
  readonly identity: Identity;
  /** `?demo`: fictional servers and titles (browser preview, screenshots); nothing is stored. */
  readonly demo: boolean;
  private stack: Screen[] = [];

  constructor(private root: HTMLElement, search: string = location.search) {
    this.demo = /[?&]demo\b/.test(search);
    this.identity = { product: "LumenPlay", version: VERSION, deviceName: deviceName(), deviceId: this.store.deviceId() };
  }

  apis(): Api[] { return this.store.servers().map((c) => apiFor(c, this.identity)); }

  get configured(): boolean { return this.demo || this.store.servers().length > 0; }

  get top(): Screen | undefined { return this.stack[this.stack.length - 1]; }

  push(s: Screen): void {
    this.stack.push(s);
    this.show();
  }

  /** Replace the whole stack (e.g. onboarding → Home). */
  reset(s: Screen): void {
    for (const old of this.stack) old.destroy?.();
    this.stack = [s];
    this.show();
  }

  pop(): void {
    if (this.stack.length <= 1) { exitApp(); return; }
    this.stack.pop()?.destroy?.();
    this.show();
  }

  private show(): void {
    const s = this.top;
    if (!s) return;
    clear(this.root);
    this.root.appendChild(s.el);
    s.enter?.();
  }

  dispatch(a: Action, repeat: boolean): void {
    const s = this.top;
    if (!s) return;
    if (s.action(a, repeat)) return;
    if (a === "back" && !repeat) this.pop();
  }
}
