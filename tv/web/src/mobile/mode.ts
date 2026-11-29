/**
 * Mobile mode (browser build only): when the page leaves the scaled 1920×1080 TV stage for a
 * real responsive layout. Pure (unit-tested); src/mobile/index.ts feeds it the live viewport.
 *
 * - `?mobile=1` / `?mobile=0` force it on / off (screenshots, testing on a desktop);
 * - a touch-first device (primary pointer coarse) whose short side is under 1050 px: phones,
 *   tablets up to the 12.9" iPad Pro;
 * - any window narrower than 760 px (a desktop window dragged narrow): the TV stage would be
 *   unreadably small there.
 * Everything else (desktop, laptop, TV-sized windows) keeps today's TV stage.
 */
export interface Viewport {
  /** location.search */
  search: string;
  width: number;
  height: number;
  /** matchMedia("(pointer: coarse)") */
  coarse: boolean;
}

/** The short side under which a touch device gets the mobile layout (px). */
export const TOUCH_MAX_SHORT = 1050;
/** Any window narrower than this gets the mobile layout (px). */
export const NARROW_MAX = 760;
/** Phone vs tablet: the short side (px). Phones get the bottom tab bar. */
export const PHONE_MAX_SHORT = 600;

/** The `?mobile=` override: true / false, null = none. */
export function mobileOverride(search: string): boolean | null {
  const m = /[?&]mobile(?:=([^&]*))?(?:&|$)/.exec(search);
  if (!m) return null;
  const v = (m[1] ?? "1").toLowerCase();
  return !(v === "0" || v === "false" || v === "off" || v === "no");
}

export function mobileWanted(v: Viewport): boolean {
  const o = mobileOverride(v.search);
  if (o !== null) return o;
  if (v.coarse && Math.min(v.width, v.height) < TOUCH_MAX_SHORT) return true;
  return v.width < NARROW_MAX;
}

export type FormFactor = "phone" | "tablet";
export type Orientation = "portrait" | "landscape";

export function formFactor(width: number, height: number): FormFactor {
  return Math.min(width, height) < PHONE_MAX_SHORT ? "phone" : "tablet";
}

export function orientation(width: number, height: number): Orientation {
  return width > height ? "landscape" : "portrait";
}

/**
 * The classes mobile mode puts on <html> (none when off): `m` + `m-phone` / `m-tablet` +
 * `m-portrait` / `m-landscape`. Mobile CSS (src/styles/mobile/*.css) keys off these.
 */
export function modeClasses(v: Viewport): string[] {
  if (!mobileWanted(v)) return [];
  return ["m", `m-${formFactor(v.width, v.height)}`, `m-${orientation(v.width, v.height)}`];
}

/** Every class [modeClasses] can set (to clear them on a change). */
export const ALL_MODE_CLASSES = ["m", "m-phone", "m-tablet", "m-portrait", "m-landscape"];
