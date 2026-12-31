/**
 * Chapters for the scrubber (core/playback: PlexPlayback.chapters, JellyfinPlayback.chapters,
 * normalizeChapters; ui/player/PlayerOsd.kt segments + chapterLabel). Pure: unit-tested.
 */
export interface Chapter { title?: string; startMs: number; endMs: number; /** Server image path / URL (chapter-image previews). */ thumb?: string }

/** Fill missing ends (next start, else the duration) and drop degenerate chapters; one chapter = no segmentation. */
export function normalizeChapters(raw: Chapter[], durationMs?: number): Chapter[] {
  if (raw.length < 2) return [];
  const out = raw.map((c, i) => {
    const next = i + 1 < raw.length ? raw[i + 1].startMs : undefined;
    const end = c.endMs > c.startMs ? c.endMs : next !== undefined ? next : durationMs !== undefined ? durationMs : c.startMs;
    return { ...c, endMs: end };
  }).filter((c) => c.endMs > c.startMs);
  return out.length < 2 ? [] : out;
}

/** A finite number from a JSON number or numeric string (servers send both), else undefined. */
export const num = (v: unknown): number | undefined => (typeof v === "number" && isFinite(v) ? v : typeof v === "string" && v.trim() !== "" && isFinite(Number(v)) ? Number(v) : undefined);

/** Plex `/library/metadata/{id}?includeChapters=1` → Metadata[0].Chapter[] (tag, startTimeOffset, endTimeOffset, thumb). */
export function plexChapters(meta: Record<string, unknown>, durationMs?: number): Chapter[] {
  const arr = Array.isArray(meta.Chapter) ? (meta.Chapter as Record<string, unknown>[]) : [];
  const raw: Chapter[] = [];
  for (const c of arr) {
    const start = num(c.startTimeOffset);
    if (start === undefined) continue;
    raw.push({ title: typeof c.tag === "string" ? c.tag : undefined, startMs: start, endMs: num(c.endTimeOffset) ?? -1, thumb: typeof c.thumb === "string" ? c.thumb : undefined });
  }
  return normalizeChapters(raw.sort((a, b) => a.startMs - b.startMs), durationMs);
}

/**
 * Jellyfin / Emby item `Chapters` (Name, StartPositionTicks, ImageTag). Emby's skip markers ride
 * in the same list with a `MarkerType` other than "Chapter": they are not chapters.
 */
export function jellyfinChapters(item: Record<string, unknown>, durationMs?: number): Chapter[] {
  const id = typeof item.Id === "string" ? item.Id : undefined;
  const arr = Array.isArray(item.Chapters) ? (item.Chapters as Record<string, unknown>[]) : [];
  const raw: Chapter[] = [];
  arr.forEach((c, i) => {
    if (typeof c.MarkerType === "string" && c.MarkerType !== "Chapter") return;
    const ticks = num(c.StartPositionTicks);
    if (ticks === undefined) return;
    raw.push({
      title: typeof c.Name === "string" ? c.Name : undefined,
      startMs: Math.floor(ticks / 10_000),
      endMs: -1,
      thumb: id && typeof c.ImageTag === "string" ? `/Items/${id}/Images/Chapter/${i}` : undefined,
    });
  });
  return normalizeChapters(raw.sort((a, b) => a.startMs - b.startMs), durationMs);
}

/**
 * Scrubber segments as [from, to] fractions of the duration (one full segment without chapters).
 * They always cover the whole bar: chapters only say where it is cut, so a first chapter that
 * starts late (or a hole between two) never leaves a part of the film without a bar.
 */
export function segments(chapters: Chapter[], durationMs: number): Array<[number, number]> {
  const d = Math.max(1, durationMs);
  if (chapters.length < 2) return [[0, 1]];
  const cuts = chapters.map((c) => c.startMs / d).filter((x) => x > 0 && x < 1).sort((a, b) => a - b);
  const edges = [0, ...cuts.filter((x, i) => x !== cuts[i - 1]), 1];
  return edges.slice(1).map((to, i) => [edges[i], to] as [number, number]);
}

/** "Chapter 2 · Paper and Flame" ("Chapter 3" when the name is just "Chapter 3"); null without chapters. */
export function chapterLabel(chapters: Chapter[], posMs: number): string | null {
  if (chapters.length < 2) return null;
  let i = -1;
  for (let k = 0; k < chapters.length; k++) if (chapters[k].startMs <= posMs) i = k;
  if (i < 0) return null;
  const name = (chapters[i].title ?? "").trim();
  return name && !/^chapter\s*\d+$/i.test(name) ? `Chapter ${i + 1} · ${name}` : `Chapter ${i + 1}`;
}
