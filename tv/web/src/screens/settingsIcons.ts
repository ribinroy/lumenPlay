/** Settings' glyphs: the nav's section icons (SettingsScreen.drawSectionIcon) and the small SVG marks of its rows. */
import type { Section } from "./settings";

/** Minimal stroke icons for the nav (SettingsScreen.drawSectionIcon, 16-unit box). */
export const ICONS: Record<Section, string> = {
  servers: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><rect x="2" y="2.5" width="12" height="4.5" rx="2"/><rect x="2" y="9" width="12" height="4.5" rx="2"/></g><circle cx="4.5" cy="4.75" r=".8" fill="currentColor"/><circle cx="4.5" cy="11.25" r=".8" fill="currentColor"/>',
  home: '<g fill="none" stroke="currentColor" stroke-width="1.4"><rect x="2" y="2" width="12" height="3" rx="1"/><rect x="2" y="6.5" width="12" height="3" rx="1"/><rect x="2" y="11" width="12" height="3" rx="1"/></g>',
  kids: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><circle cx="8" cy="8" r="6.5"/><path d="M5.1 9.4a3.2 3.2 0 0 0 5.8 0"/></g><circle cx="5.8" cy="6.6" r=".9" fill="currentColor"/><circle cx="10.2" cy="6.6" r=".9" fill="currentColor"/>',
  playback: '<rect x="1.5" y="2.5" width="13" height="11" rx="2" fill="none" stroke="currentColor" stroke-width="1.4"/><path d="M6.5 5.5V10.5L10.5 8Z" fill="currentColor"/>',
  audio: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round"><path d="M1.5 6H4.5L8 3V13L4.5 10H1.5Z"/><path d="M11.5 5.5V10.5M14 4V12"/></g>',
  subtitles: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><rect x="1.5" y="2.5" width="13" height="11" rx="2"/><path d="M4 8.5H9M4 11H12"/></g>',
  display: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><rect x="1.5" y="2" width="13" height="9" rx="2"/><path d="M5 14h6"/></g>',
  sound: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round"><path d="M1.5 6h2.5l3-2.5v9l-3-2.5H1.5z"/><path d="M10.5 6a3 3 0 0 1 0 4"/><path d="M12.4 3.9a6 6 0 0 1 0 8.2"/></g>',
  advanced: '<g stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><path d="M2 4H14M2 8H14M2 12H14"/></g><g fill="#0b0f18" stroke="currentColor" stroke-width="1.4"><circle cx="5" cy="4" r="1.9"/><circle cx="10.5" cy="8" r="1.9"/><circle cx="7" cy="12" r="1.9"/></g>',
  about: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><circle cx="8" cy="8" r="6.5"/><path d="M8 7.3v4.2"/></g><circle cx="8" cy="4.9" r=".9" fill="currentColor"/>',
};

/** An inline SVG element with [inner] as its markup. */
export const svg = (viewBox: string, cls: string, inner: string): SVGSVGElement => {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  s.setAttribute("viewBox", viewBox);
  s.setAttribute("class", cls);
  s.innerHTML = inner;
  return s;
};
export const GRIP = '<g fill="currentColor"><circle cx="9" cy="6" r="1.9"/><circle cx="15" cy="6" r="1.9"/><circle cx="9" cy="12" r="1.9"/><circle cx="15" cy="12" r="1.9"/><circle cx="9" cy="18" r="1.9"/><circle cx="15" cy="18" r="1.9"/></g>';
export const UP_DOWN = '<g fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M7 9L12 4L17 9"/><path d="M7 15L12 20L17 15"/></g>';
export const PLUS = '<g stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><path d="M12 5V19M5 12H19"/></g>';
export const CHECK = '<path d="M4.5 12.5L9.5 17.5L19.5 6.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>';
export const CHEV_UP = '<path d="M6 15L12 9L18 15" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>';
export const LOCK = '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M4.5 7V5a3.5 3.5 0 0 1 7 0v2"/><rect x="1.5" y="7" width="13" height="8.5" rx="2.2"/></g>';
