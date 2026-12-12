/**
 * A title's logo (clear logo / title art), shown in place of its name in Home's details block
 * and on Details once it has loaded — port of :core `library/TitleLogo.kt`; the shared cases in
 * `spec/cases/title-logo.json` bind both.
 *
 * - Jellyfin / Emby: the item's own `ImageTags.Logo`. Episodes and seasons show the series'
 *   name, so they take the series' logo: `ParentLogoItemId` + `ParentLogoImageTag` (or `SeriesId`
 *   + `ParentLogoImageTag` when the server leaves the item id out) — never their own.
 * - Plex: the `clearLogo` entry of the Metadata's `Image` array (newer servers). An episode's
 *   entry is the show's logo (episodes have none of their own).
 */

/** How much taller than the title's line the logo may be (it may overflow the line box, centred). */
export const LOGO_HEIGHT_FACTOR = 1.6;
/** Home's details block (Android TitleLogo.HOME_HEIGHT_FACTOR): only a little past the name's box. */
export const LOGO_HOME_HEIGHT_FACTOR = 1.2;

/** The size logos are asked for (px; the 1920×1080 canvas): Home's 1200 px text column, Details' tallest title × 1.6. */
export const LOGO_MAX_W = 1200;
export const LOGO_MAX_H = 200;

/** A server-relative logo image: `/Items/{id}/Images/Logo` + tag, or a Plex library path. */
export interface LogoRef { path: string; tag?: string }

/** Non-blank string, else undefined (numbers stringified) — :core's `JsonObject.str`. */
function str(v: unknown): string | undefined {
  if (typeof v === "number") return String(v);
  return typeof v === "string" && v.trim() ? v : undefined;
}

/** A Jellyfin / Emby BaseItemDto's logo. */
export function jellyfinLogo(o: Record<string, unknown>): LogoRef | null {
  const t = str(o.Type);
  if (t !== "Episode" && t !== "Season") {
    const id = str(o.Id);
    const tag = str(((o.ImageTags ?? {}) as Record<string, unknown>).Logo);
    return id && tag ? { path: `/Items/${id}/Images/Logo`, tag } : null;
  }
  const tag = str(o.ParentLogoImageTag);
  const owner = str(o.ParentLogoItemId) ?? str(o.SeriesId);
  return tag && owner ? { path: `/Items/${owner}/Images/Logo`, tag } : null;
}

/** A Plex Metadata's `Image` clearLogo (`{"type":"clearLogo","url":"/library/metadata/…"}`). */
export function plexLogo(o: Record<string, unknown>): LogoRef | null {
  const images = Array.isArray(o.Image) ? (o.Image as unknown[]) : [];
  for (const im of images) {
    const e = (im ?? {}) as Record<string, unknown>;
    if (str(e.type) === "clearLogo") { const url = str(e.url); return url ? { path: url } : null; }
  }
  return null;
}

/**
 * The copy whose logo a merged title shows: the primary's when it has one, else the first other
 * copy (version order) that has one; null = show the name.
 */
export function pickLogo<T extends { logo?: string }>(versions: T[]): T | null {
  for (const v of versions) if (v.logo) return v;
  return null;
}

/** The logo's drawn size: fitted into maxW × maxH keeping its aspect ([0, 0] when a size is unknown). */
/** Mean luminance below this = a dark logo: a light glow, not a drop shadow (core TitleLogo.DARK_LUMA). */
export const DARK_LUMA = 0.3;

/** Relative luminance (0..1), Rec. 709 weights (core TitleLogo.luma). */
export function luma(r: number, g: number, b: number): number { return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255; }

/** Mean luminance of the visible pixels (alpha ≥ 128) of RGBA [data]; null when none are visible. */
export function meanLuma(data: ArrayLike<number>): number | null {
  let sum = 0;
  let n = 0;
  for (let i = 0; i + 3 < data.length; i += 4) {
    if (data[i + 3] >= 128) { sum += luma(data[i], data[i + 1], data[i + 2]); n++; }
  }
  return n === 0 ? null : sum / n;
}

/** Core TitleLogo.isDark. */
export function isDarkLogo(mean: number | null): boolean { return mean !== null && mean < DARK_LUMA; }

export function fitLogo(imageW: number, imageH: number, maxW: number, maxH: number): [number, number] {
  if (imageW <= 0 || imageH <= 0 || maxW <= 0 || maxH <= 0) return [0, 0];
  const scale = Math.min(maxW / imageW, maxH / imageH);
  return [Math.max(1, Math.round(imageW * scale)), Math.max(1, Math.round(imageH * scale))];
}
