/**
 * The dark band behind the phone header (styles/mobile/base.css `.hdr-logo::before`): there only
 * while the page's content passes under the logo and the avatars (`.screen.m-under`), never at the
 * top of a page (Android ui/phone/PhoneTabs.kt TopBar).
 */

/** What scrolls under the header: the screen itself, or Settings' list / section and Music's page inside it. */
const INNER = ".set-side, .set-pane2, .mu-scroll";

/** The band comes after this much scrolling and goes before that much (px): a page resting in between can't make it flicker. */
const BAND_ON = 8, BAND_OFF = 4;

export function bandShown(was: boolean, y: number): boolean {
  return y > (was ? BAND_OFF : BAND_ON);
}

/** Is [t] a page (not a rail, a sheet's list…)? */
export function scrollsPage(t: EventTarget | null): boolean {
  return t instanceof Element && (t.classList.contains("screen") || t.matches(INNER));
}

/** Shows / hides [screen]'s band for where its page is now; [atOnce]: without the fade (it was opened there, not scrolled). */
export function syncBand(screen: Element | null, atOnce = false): void {
  if (!screen) return;
  let y = screen.scrollTop;
  const inner = screen.querySelectorAll(INNER);
  // phones: Settings' section slides over its list, and only the one in front counts
  const phone = document.documentElement.classList.contains("m-phone");
  const behind = !phone ? "" : screen.classList.contains("m-detail") ? "set-side" : "set-pane2";
  for (let i = 0; i < inner.length; i++) if (!behind || !inner[i].classList.contains(behind)) y = Math.max(y, inner[i].scrollTop);
  const was = screen.classList.contains("m-under");
  if (bandShown(was, y) === was) return;
  screen.classList.toggle("m-band-cut", atOnce);
  screen.classList.toggle("m-under", !was);
}
