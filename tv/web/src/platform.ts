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
  | "play" | "pause" | "playpause" | "stop" | "ff" | "rw" | "next";

/** Key codes: arrows / OK are standard; Back and media keys differ per TV. */
export const KEY = {
  LEFT: 37, UP: 38, RIGHT: 39, DOWN: 40, ENTER: 13,
  BACK_WEBOS: 461, BACK_TIZEN: 10009, ESC: 27, BACKSPACE: 8,
  PLAY: 415, PAUSE: 19, PLAY_PAUSE: 10252, STOP: 413, FF: 417, RW: 412,
  /** Next track: Tizen MediaTrackNext, webOS / HbbTV VK_TRACK_NEXT, a keyboard's media key. */
  NEXT_TIZEN: 10233, NEXT_WEBOS: 425, NEXT_KEYBOARD: 176,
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

/** Tizen only delivers media keys the app registered (arrows / Enter / Back come for free). */
export function registerMediaKeys(): void {
  const input = w.tizen?.tvinputdevice;
  if (!input) return;
  for (const k of ["MediaPlay", "MediaPause", "MediaPlayPause", "MediaStop", "MediaFastForward", "MediaRewind", "MediaTrackNext"]) {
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
