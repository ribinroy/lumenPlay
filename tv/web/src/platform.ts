/**
 * The TV the app runs on, and its remote. LG webOS and Samsung Tizen both run this same web
 * app; the differences are the Back key code, media keys (Tizen must register them), how to
 * exit, and the device name shown to the servers.
 */
export type Platform = "webos" | "tizen" | "browser";

type Win = Window & {
  PalmSystem?: unknown;
  webOS?: { platformBack?: () => void };
  tizen?: {
    tvinputdevice?: { registerKey(name: string): void };
    application?: { getCurrentApplication(): { exit(): void } };
  };
};
const w = window as Win;

export function detectPlatform(ua: string = navigator.userAgent, win: Win = w): Platform {
  if (win.tizen || /Tizen/i.test(ua)) return "tizen";
  if (win.PalmSystem || win.webOS || /Web0S|webOS|NetCast/i.test(ua)) return "webos";
  return "browser";
}

export const platform: Platform = detectPlatform();

export type Action =
  | "left" | "right" | "up" | "down" | "ok" | "back"
  | "play" | "pause" | "playpause" | "stop" | "ff" | "rw" | "next"
  /** Computer keyboard in the browser player only (see [playerKeyAction]). */
  | "mute" | "fullscreen" | "slower" | "faster"
  /** CH + / CH − / last channel: only on Live TV's screens ([channelAction]). */
  | "chup" | "chdown" | "chlast";

/** Key codes: arrows / OK are standard; Back and media keys differ per TV. */
export const KEY = {
  LEFT: 37, UP: 38, RIGHT: 39, DOWN: 40, ENTER: 13,
  BACK_WEBOS: 461, BACK_TIZEN: 10009, ESC: 27, BACKSPACE: 8,
  PLAY: 415, PAUSE: 19, PLAY_PAUSE: 10252, STOP: 413, FF: 417, RW: 412,
  /** Next track: Tizen MediaTrackNext, webOS / HbbTV VK_TRACK_NEXT, a keyboard's media key. */
  NEXT_TIZEN: 10233, NEXT_WEBOS: 425, NEXT_KEYBOARD: 176,
  /** Tizen ChannelUp / ChannelDown / PreviousChannel; LG sends its CH keys as Page Up / Page Down. */
  CH_UP: 427, CH_DOWN: 428, CH_LAST: 10190, PAGE_UP: 33, PAGE_DOWN: 34,
} as const;

/** The remote action for a key event (null = not ours). [typing] = a text field has focus. */
export function actionOf(keyCode: number, typing = false): Action | null {
  switch (keyCode) {
    case KEY.LEFT: return typing ? null : "left";
    case KEY.RIGHT: return typing ? null : "right";
    case KEY.UP: return "up";
    case KEY.DOWN: return "down";
    case KEY.ENTER: return typing ? null : "ok";
    case KEY.BACK_WEBOS: case KEY.BACK_TIZEN: case KEY.ESC: return "back";
    case KEY.BACKSPACE: return typing ? null : "back";
    case KEY.PLAY: return "play";
    case KEY.PAUSE: return "pause";
    case KEY.PLAY_PAUSE: return "playpause";
    case KEY.STOP: return "stop";
    case KEY.FF: return "ff";
    case KEY.RW: return "rw";
    case KEY.NEXT_TIZEN: case KEY.NEXT_WEBOS: case KEY.NEXT_KEYBOARD: return "next";
    default: return null;
  }
}

/** The channel keys, for the screens that take them ([Screen.channelKeys]; Page Up / Down scroll elsewhere). */
export function channelAction(keyCode: number): Action | null {
  switch (keyCode) {
    case KEY.CH_UP: case KEY.PAGE_UP: return "chup";
    case KEY.CH_DOWN: case KEY.PAGE_DOWN: return "chdown";
    case KEY.CH_LAST: return "chlast";
    default: return null;
  }
}

/** Letter keys of a computer keyboard (key codes). */
export const KB = { SPACE: 32, J: 74, K: 75, L: 76, M: 77, F: 70, N: 78, COMMA: 188, PERIOD: 190 } as const;

/**
 * The browser player's keyboard shortcuts (a computer keyboard, YouTube-style), or null when the
 * key is not one. Only while a video plays, never in a text field or with Ctrl / Cmd / Alt (the
 * browser's own shortcuts):
 *   Space / K  play / pause       J / L      back / forward one seek step (hold: glide)
 *   M          mute               F          full screen
 *   Shift+N    next episode       < / >      playback speed down / up (Shift+, / Shift+.)
 * ← / → keep their remote meaning; on a computer they seek too (player.ts, [desktopKeys]).
 */
export function playerKeyAction(keyCode: number, mods: { shift?: boolean; ctrl?: boolean; meta?: boolean; alt?: boolean } = {}): Action | null {
  if (mods.ctrl || mods.meta || mods.alt) return null;
  switch (keyCode) {
    case KB.SPACE: case KB.K: return "playpause";
    case KB.J: return "rw";
    case KB.L: return "ff";
    case KB.M: return "mute";
    case KB.F: return "fullscreen";
    case KB.N: return mods.shift ? "next" : null;
    case KB.COMMA: return mods.shift ? "slower" : null;
    case KB.PERIOD: return mods.shift ? "faster" : null;
    default: return null;
  }
}

/**
 * A computer with a keyboard (the browser build on a desktop, not a phone or a TV): in the player
 * ← / → seek even with the controls up, until ↑ / ↓ move into the controls. Off on TVs, where the
 * arrows walk the controls as on Android.
 */
export let desktopKeys = false;
export function setDesktopKeys(on: boolean): void { desktopKeys = on; }

/** Tizen only delivers media keys the app registered (arrows / Enter / Back come for free). */
export function registerMediaKeys(): void {
  const input = w.tizen?.tvinputdevice;
  if (!input) return;
  for (const k of ["MediaPlay", "MediaPause", "MediaPlayPause", "MediaStop", "MediaFastForward", "MediaRewind", "MediaTrackNext", "MediaTrackPrevious", "ChannelUp", "ChannelDown", "PreviousChannel"]) {
    try { input.registerKey(k); } catch { /* not on this model */ }
  }
}

/** Back on the root screen: leave the app the TV's way. */
export function exitApp(): void {
  try {
    if (platform === "tizen") return w.tizen?.application?.getCurrentApplication().exit();
    if (platform === "webos") { if (w.webOS?.platformBack) return w.webOS.platformBack(); return window.close(); }
  } catch { /* fall through */ }
}

export function deviceName(p: Platform = platform): string {
  return p === "webos" ? "LG TV" : p === "tizen" ? "Samsung TV" : "Browser";
}
