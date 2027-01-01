/** Settings that change the whole app's look, applied at boot and on every change. */
import { BROWSER_BUILD } from "../buildTarget";
import { configureNavSound } from "../navSound";
import { cardLookOf, getBool, getStr, P, setCardLook, setClockFormat } from "../prefs";
import { setTimeZone } from "../timeZone";
import type { Settings } from "../store";

/** Settings → Display classes on <html> (ambient glow, Details backdrops, header clock) + the clock format and time zone. */
export function applyLook(s: Settings): void {
  configureNavSound(getBool(s, P.NAV_SOUND), getStr(s, P.NAV_VOLUME)); // Settings → Sound, read live
  const c = document.documentElement.classList;
  c.toggle("no-ambient", !getBool(s, P.AMBIENT));
  c.toggle("blur", BROWSER_BUILD && getBool(s, P.BLUR)); // browser: frosted glass (styles/browser.css)
  c.toggle("no-backdrops", !getBool(s, P.BACKDROPS));
  c.toggle("no-clock", !getBool(s, P.SHOW_CLOCK));
  c.toggle("lite", getBool(s, P.LIGHTWEIGHT)); // Lightweight mode: no ambient drift, card reveals or long fades (styles.css)
  setClockFormat(getStr(s, P.CLOCK));
  setTimeZone(getStr(s, P.TIME_ZONE));
  setCardLook(cardLookOf(s)); // Card artwork, Watched badges, Spoilers (read by the cards)
}
