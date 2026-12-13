/**
 * Browser build only (callers sit behind BROWSER_BUILD / BROWSER_OR_TEST, so the TV packages
 * drop it): a title's YouTube trailers from Jellyfin / Emby `RemoteTrailers`
 * (`[{ "Url": "https://www.youtube.com/watch?v=…", "Name": "…" }]`). Plex has no remote trailer
 * URLs. Pure: unit-tested (test/youtubeTrailer.test.ts). The Android app applies the SAME rule —
 * keep the two identical:
 *
 * Candidates: entries whose Url is a YouTube video — `youtube.com/watch?v=ID` (youtube.com or any
 * subdomain: www, m, …), `youtu.be/ID`, `youtube.com/embed/ID`; http, https or no scheme; the host
 * case-insensitive; ID = exactly 11 chars of `[A-Za-z0-9_-]`. Anything else is ignored.
 *
 * The pick, by Name (case-insensitive; first match wins, ties keep list order):
 *   1. contains "official trailer"; 2. contains "final trailer"; 3. contains "trailer" and not
 *   "teaser"; 4. contains "teaser"; 5. otherwise the first candidate.
 *
 * The list (the trailer view's shelf): the pick first, then every other candidate in list order,
 * de-duplicated by video id (an id already listed is skipped).
 */

export interface YouTubeTrailer { id: string; name: string }

const ID = /^[A-Za-z0-9_-]{11}$/;

/** The video id of a YouTube watch / short / embed URL, or null. */
export function youTubeId(url: string): string | null {
  const m = /^(?:https?:\/\/)?([^/?#]+)([^?#]*)(\?[^#]*)?/i.exec(String(url || "").trim());
  if (!m) return null;
  const host = m[1].toLowerCase().replace(/:\d+$/, "");
  const path = m[2] || "";
  const query = m[3] || "";
  const ok = (v: string | undefined): string | null => (v && ID.test(v) ? v : null);
  if (host === "youtu.be") return ok(path.split("/")[1]);
  if (host !== "youtube.com" && !/\.youtube\.com$/.test(host)) return null;
  if (path === "/watch" || path === "/watch/") {
    const v = query.slice(1).split("&").filter((p) => p.indexOf("v=") === 0)[0];
    return ok(v ? v.slice(2) : undefined);
  }
  const parts = path.split("/");
  return parts[1] === "embed" ? ok(parts[2]) : null;
}

/** The rule's rank of a Name (1 best … 5 = any other). */
function rank(name: string): number {
  const n = name.toLowerCase();
  if (n.indexOf("official trailer") >= 0) return 1;
  if (n.indexOf("final trailer") >= 0) return 2;
  if (n.indexOf("trailer") >= 0 && n.indexOf("teaser") < 0) return 3;
  if (n.indexOf("teaser") >= 0) return 4;
  return 5;
}

/** Every YouTube candidate: the pick first, then the rest in list order, one per video id. */
export function rankYouTubeTrailers(list: ReadonlyArray<{ url: string; name?: string }>): YouTubeTrailer[] {
  const cands: YouTubeTrailer[] = [];
  for (const t of list) {
    const id = youTubeId(t.url);
    if (id) cands.push({ id, name: (t.name || "").trim() });
  }
  if (!cands.length) return [];
  let best = 0;
  for (let i = 1; i < cands.length; i++) if (rank(cands[i].name) < rank(cands[best].name)) best = i;
  const out: YouTubeTrailer[] = [cands[best]];
  const seen: Record<string, true> = { [cands[best].id]: true };
  for (const c of cands) if (!seen[c.id]) { seen[c.id] = true; out.push(c); }
  return out;
}

/** The one trailer to open (the list's first), or null. */
export function pickYouTubeTrailer(list: ReadonlyArray<{ url: string; name?: string }>): string | null {
  const r = rankYouTubeTrailers(list);
  return r.length ? r[0].id : null;
}

/** A Jellyfin / Emby item's `RemoteTrailers` → { url, name } (malformed entries skipped). */
export function jellyfinRemoteTrailers(o: unknown): Array<{ url: string; name?: string }> {
  if (!Array.isArray(o)) return [];
  const out: Array<{ url: string; name?: string }> = [];
  for (const x of o) {
    if (!x || typeof x !== "object") continue;
    const r = x as Record<string, unknown>;
    if (typeof r.Url !== "string") continue;
    out.push({ url: r.Url, name: typeof r.Name === "string" ? r.Name : undefined });
  }
  return out;
}

/** The privacy-enhanced embed URL that autoplays [id]. */
export function youTubeEmbedUrl(id: string): string {
  return `https://www.youtube-nocookie.com/embed/${encodeURIComponent(id)}?autoplay=1&rel=0&modestbranding=1&playsinline=1`;
}

/** A video's thumbnail (320×180). */
export function youTubeThumb(id: string): string {
  return `https://i.ytimg.com/vi/${encodeURIComponent(id)}/mqdefault.jpg`;
}
