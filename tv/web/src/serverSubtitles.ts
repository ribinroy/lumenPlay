/**
 * Subtitles from the title's server: the streams it lists (inside the file and next to it), and
 * its own subtitle search.
 *
 * A TV browser's <video> never exposes the subtitle tracks inside an MKV / MP4 (`textTracks` is
 * empty on webOS and in desktop Chrome), so the app lists the server's own stream list and:
 *  - text formats the server hands out as a file (Jellyfin / Emby: any text stream, converted to
 *    WebVTT; Plex: external SRT / VTT / ASS files) → fetched and drawn by the app's cue layer;
 *  - the rest (PGS / VobSub / DVB pictures; Plex's text streams inside the file, which Plex has
 *    no reliable text route for) → the server burns them into a conversion (Android does the
 *    same for Plex conversions and for picture formats a TV can't draw).
 *
 * Subtitle search through the server that owns the playing version — a port of :core
 * ServerSubtitles.kt. The server finds the file (Jellyfin / Emby: its subtitle provider plugin,
 * e.g. OpenSubtitles; Plex: its built-in on-demand subtitles) and keeps it next to the video, as
 * an external subtitle stream every client sees (listed and drawn as above). The app never talks
 * to a subtitle site itself.
 *
 *   Jellyfin / Emby  GET  /Items/{itemId}/RemoteSearch/Subtitles/{language}   (ISO 639-2, "eng")
 *                    POST /Items/{itemId}/RemoteSearch/Subtitles/{subtitleId}
 *   Plex             GET  /library/metadata/{ratingKey}/subtitles?language=en&hearingImpaired=0&forced=0
 *                    PUT  /library/metadata/{ratingKey}/subtitles?key={result key}
 *
 * Pure apart from the fetches (injectable): unit-tested.
 */
import type { MediaServerApi } from "./api/server";
import { cappedText, HttpError, request } from "./http";
import { KIND_LABEL, type MediaItem, type ServerKind, type ServerSubtitle } from "./model";
import { LANGUAGES, langName, normalizeLang } from "./prefs";
import { parseSubtitleText, type Cue } from "./subtitleText";
import { isImageCodec } from "./trackPicker";

/** Subtitle files can be big (a 3 h film with SDH): more than JSON, still bounded. */
export const MAX_SUBTITLE_BYTES = 4 * 1024 * 1024;

/** Track ids of server subtitles in the player's list (never clash with the pipeline's / downloads'). */
export const SERVER_TRACK_PREFIX = "srv:";

/** The URL the app fetches [s] from as text, or null: the server must burn it in. */
export function textUrl(api: MediaServerApi | undefined, item: MediaItem, s: ServerSubtitle): string | null {
  if (!api || !api.subtitleUrl || isImageCodec(s.codec)) return null;
  return api.subtitleUrl(item, s);
}

const CODEC_LABEL: Record<string, string> = {
  srt: "SRT", subrip: "SRT", ass: "ASS", ssa: "SSA", vtt: "VTT", webvtt: "VTT", mov_text: "TX3G", tx3g: "TX3G", text: "Text",
  pgs: "PGS", pgssub: "PGS", hdmv_pgs_subtitle: "PGS", sup: "PGS", vobsub: "VobSub", dvd_subtitle: "VobSub", dvdsub: "VobSub",
  dvb_subtitle: "DVB", dvbsub: "DVB", dvb_teletext: "Teletext", smi: "SAMI", sami: "SAMI", ttml: "TTML",
};

/** "SRT", "PGS", … (unknown codecs upper-cased). */
export function codecLabel(codec: string): string {
  const c = codec.toLowerCase();
  return CODEC_LABEL[c] ?? c.toUpperCase();
}

/** The picker row of [s]: language (or the server's title), then Forced / SDH / format / where. */
export function serverTrackLabel(s: ServerSubtitle): { label: string; tag: string } {
  const lang = s.language ? langName(s.language) : null;
  const label = lang || s.title || "Unknown";
  const title = lang && s.title && s.title.toLowerCase() !== lang.toLowerCase() && !/^(forced|sdh|default)$/i.test(s.title) ? s.title : null;
  const tag = [title, s.isForced ? "Forced" : null, s.isHearingImpaired ? "SDH" : null, s.codec ? codecLabel(s.codec) : null, s.external ? "External" : null]
    .filter((x): x is string => !!x).join(" · ");
  return { label, tag };
}

export type Fetcher = (url: string, headers?: Record<string, string>) => Promise<Response>;

/** Fetch [url] (with [headers], e.g. the server's token) and read its cues (SRT / WebVTT / ASS). Throws when unreachable or empty. */
export async function loadCues(url: string, fetchFn: Fetcher = (u, h) => request(u, { timeoutMs: 20_000, headers: h }), headers?: Record<string, string>): Promise<Cue[]> {
  const res = await fetchFn(url, headers);
  if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  const cues = parseSubtitleText(await cappedText(res, MAX_SUBTITLE_BYTES));
  if (!cues.length) throw new HttpError(0, "No subtitles in the file");
  return cues;
}

// ── the server's own subtitle search (Jellyfin / Emby RemoteSearch, Plex on-demand subtitles) ──

/** One subtitle a server's search found (core OnlineSubtitle). */
export interface OnlineSubtitle {
  /** The server's id for it: Jellyfin / Emby RemoteSubtitleInfo `Id`, Plex the result's `key`. */
  id: string;
  /** The language code as the server gave it ("eng", "en"). */
  languageCode: string;
  /** ISO 639-2/B ("eng") when known. */
  language: string | null;
  release: string;
  fileName?: string;
  downloads: number;
  hearingImpaired: boolean;
  machineTranslated: boolean;
  foreignPartsOnly: boolean;
  fps?: number;
  /** The server's subtitle provider ("Open Subtitles"). */
  provider?: string;
  /** The server says it matches this exact file (Jellyfin hash match, Plex perfect match). */
  hashMatch?: boolean;
  /** Plex's match score (higher is better); 0 elsewhere. */
  score?: number;
}

/** Stable per result list (OnlineSubtitle.key). */
export function resultKey(r: OnlineSubtitle): string { return `srv:${r.id}`; }

/** 1234 → "1.2k" (compactCount). Pure. */
export function compactCount(n: number): string {
  if (n >= 1e6) return (n / 1e6).toFixed(1).replace(/\.0$/, "") + "M";
  if (n >= 1e3) return (n / 1e3).toFixed(1).replace(/\.0$/, "") + "k";
  return String(n);
}

/** A result's tag line: "Open Subtitles · SDH · 24 fps · 6.1k downloads" (onlineSubtitleTags). Pure. */
export function resultTags(r: OnlineSubtitle): string {
  return [
    r.provider ?? null,
    r.hashMatch ? "Matches this file" : null,
    r.hearingImpaired ? "SDH" : null,
    r.foreignPartsOnly ? "Foreign parts" : null,
    r.machineTranslated ? "AI translated" : null,
    r.fps ? `${r.fps.toFixed(3).replace(/\.?0+$/, "")} fps` : null,
    r.downloads > 0 ? `${compactCount(r.downloads)} downloads` : null,
  ].filter(Boolean).join(" · ");
}

export type ServerSubtitlesReason = "NO_PROVIDER" | "NO_PERMISSION" | "FAILED";

/** Why the server's search / download can't be used. */
export class ServerSubtitlesError extends Error {
  constructor(message: string, readonly reason: ServerSubtitlesReason) { super(message); }
}

/** The sheet's words for what a server's search said (core SubtitleSearchText; spec/cases/subtitle-search.json). */
export const subtitleSearchText = {
  nothingFound(kind: ServerKind, serverName: string, languages: string): string {
    return kind === "plex" ? `Nothing found on ${serverName} in ${languages}.`
      : `Nothing found on ${serverName} in ${languages}. If no title ever finds any, install the OpenSubtitles plugin on the server.`;
  },
  noPermission(kind: ServerKind, serverName: string): string {
    return kind === "plex" ? `Your account on ${serverName} isn't allowed to add subtitles. The server's owner can.`
      : `Your account on ${serverName} isn't allowed to manage subtitles. An administrator can allow it in the server's user settings.`;
  },
  unreachable(serverName: string): string { return `Couldn't reach ${serverName}.`; },
  failed(serverName: string, status: number): string { return `${serverName} couldn't search for subtitles (HTTP ${status}).`; },
  notListedYet(serverName: string): string { return `${serverName} saved the subtitle but doesn't list it yet. Play the title again in a moment.`; },
  /** "English · German". */
  languages(codes: string[]): string { return codes.map(langName).join(" · "); },
};

/** [status] of a failed search / download call → the error to throw. */
export function serverSubtitlesError(status: number, serverName: string, kind: ServerKind = "jellyfin"): ServerSubtitlesError {
  if (status === 401 || status === 403) return new ServerSubtitlesError(subtitleSearchText.noPermission(kind, serverName), "NO_PERMISSION");
  if (status === 0) return new ServerSubtitlesError(subtitleSearchText.unreachable(serverName), "FAILED");
  return new ServerSubtitlesError(subtitleSearchText.failed(serverName, status), "FAILED");
}

/** Nothing found in [languages] (every language answered, none had results). */
export function nothingFoundError(kind: ServerKind, serverName: string, languages: string[]): ServerSubtitlesError {
  return new ServerSubtitlesError(subtitleSearchText.nothingFound(kind, serverName, subtitleSearchText.languages(languages)), "NO_PROVIDER");
}

type J = Record<string, unknown>;
const str = (v: unknown): string | undefined => (typeof v === "string" && v.trim() ? v : undefined);
/** Plex / Jellyfin flags: true, 1 or "1". */
const flag = (v: unknown): boolean => v === true || v === 1 || v === "1";

/** RemoteSubtitleInfo[] (Jellyfin 10.8+ and Emby field names) → results (answer order). */
export function parseRemoteSubtitles(o: unknown): OnlineSubtitle[] {
  if (!Array.isArray(o)) return [];
  const out: OnlineSubtitle[] = [];
  for (const x of o as J[]) {
    if (!x || typeof x !== "object") continue;
    const id = str(x.Id);
    if (!id) continue;
    const code = str(x.ThreeLetterISOLanguageName) ?? str(x.Language) ?? "";
    const name = str(x.Name);
    const provider = str(x.ProviderName);
    out.push({
      id,
      languageCode: code,
      language: normalizeLang(code),
      release: name ?? ([provider, str(x.Format)].filter(Boolean).join(" · ") || id),
      fileName: name,
      downloads: Number(x.DownloadCount ?? 0) || 0,
      hearingImpaired: flag(x.HearingImpaired) || flag(x.IsHearingImpaired),
      machineTranslated: flag(x.MachineTranslated) || flag(x.AiTranslated),
      foreignPartsOnly: flag(x.Forced) || flag(x.IsForced),
      fps: Number(x.FrameRate) > 0 ? Number(x.FrameRate) : undefined,
      provider,
      hashMatch: flag(x.IsHashMatch),
    });
  }
  return out;
}

/** Plex `MediaContainer.Stream[]` of `/library/metadata/{id}/subtitles` → results (answer order). */
export function parsePlexSubtitleSearch(o: unknown): OnlineSubtitle[] {
  const mc = o && typeof o === "object" ? (o as J).MediaContainer as J | undefined : undefined;
  const streams = mc && Array.isArray(mc.Stream) ? mc.Stream as J[] : [];
  const out: OnlineSubtitle[] = [];
  for (const x of streams) {
    if (!x || typeof x !== "object") continue;
    const key = str(x.key);
    if (!key) continue;
    const code = str(x.languageCode) ?? str(x.language) ?? "";
    const provider = str(x.providerTitle);
    const format = (str(x.format) ?? str(x.codec))?.toUpperCase();
    out.push({
      id: key,
      languageCode: code,
      language: normalizeLang(code) ?? normalizeLang(str(x.language)),
      release: str(x.title) ?? str(x.displayTitle) ?? ([provider, format].filter(Boolean).join(" · ") || key),
      downloads: 0,
      hearingImpaired: flag(x.hearingImpaired),
      machineTranslated: false,
      foreignPartsOnly: flag(x.forced),
      provider,
      hashMatch: flag(x.perfectMatch),
      score: Number(x.score ?? 0) || 0,
    });
  }
  return out;
}

/** Searched-language order, then exact file matches, human before machine, most downloaded, best scored. */
export function rankRemoteSubtitles(found: OnlineSubtitle[], languages: string[]): OnlineSubtitle[] {
  const order = languages.map((l) => normalizeLang(l)).filter((l): l is string => !!l);
  const li = (r: OnlineSubtitle) => { const i = r.language ? order.indexOf(r.language) : -1; return i < 0 ? order.length : i; };
  return found.map((r, i) => ({ r, i })).sort((a, b) =>
    li(a.r) - li(b.r) || Number(!a.r.hashMatch) - Number(!b.r.hashMatch) || Number(a.r.machineTranslated) - Number(b.r.machineTranslated)
    || b.r.downloads - a.r.downloads || (b.r.score ?? 0) - (a.r.score ?? 0) || a.i - b.i).map((x) => x.r);
}

/** Each result once (by id), first seen kept. */
export function distinctResults(found: OnlineSubtitle[]): OnlineSubtitle[] {
  const seen: Record<string, boolean> = {};
  return found.filter((r) => (seen[r.id] ? false : (seen[r.id] = true)));
}

/** The languages to ask Jellyfin / Emby for: ISO 639-2 codes, each once. */
export function remoteSearchLanguages(languages: string[]): string[] {
  const out: string[] = [];
  for (const l of languages) { const n = normalizeLang(l) ?? (l.trim() || null); if (n && out.indexOf(n) < 0) out.push(n); }
  return out;
}

/** The languages to ask Plex for: ISO 639-1 codes ("en") where known, each once. */
export function plexSearchLanguages(languages: string[]): string[] {
  const out: string[] = [];
  for (const l of languages) {
    const n = normalizeLang(l);
    const known = LANGUAGES.filter((x) => x[0] === n)[0];
    const c = known ? known[2] : (l.trim() || null);
    if (c && out.indexOf(c) < 0) out.push(c);
  }
  return out;
}

/**
 * The stream a server download added: an external stream of [after] that wasn't in [before]
 * (matched on language + codec + title, as indexes may shift when a sidecar appears), the one in
 * [language] first. Null while the server hasn't listed it yet.
 */
export function newServerSubtitle(before: ServerSubtitle[], after: ServerSubtitle[], language: string | null | undefined): ServerSubtitle | null {
  const remaining = before.filter((s) => s.external);
  const fresh = after.filter((s) => s.external).filter((t) => {
    const i = remaining.findIndex((s) => (s.language ?? null) === (t.language ?? null) && s.codec === t.codec && (s.title ?? null) === (t.title ?? null));
    if (i >= 0) { remaining.splice(i, 1); return false; }
    return true;
  });
  const lang = normalizeLang(language);
  return fresh.filter((s) => lang !== null && normalizeLang(s.language) === lang)[0] ?? fresh[0] ?? null;
}

/** Poll [load] until the downloaded stream shows up (the server lists it once its refresh ran; Plex downloads in the background). */
export async function awaitNewServerSubtitle(
  before: ServerSubtitle[], language: string | null | undefined, load: () => Promise<ServerSubtitle[]>,
  delaysMs: number[] = [500, 1000, 1500, 2000, 3000, 4000, 5000], sleep: (ms: number) => Promise<void> = (ms) => new Promise((r) => setTimeout(r, ms)),
): Promise<{ added: ServerSubtitle; all: ServerSubtitle[] } | null> {
  for (const d of [0].concat(delaysMs)) {
    if (d > 0) await sleep(d);
    let after: ServerSubtitle[];
    try { after = await load(); } catch { continue; }
    const added = newServerSubtitle(before, after, language);
    if (added) return { added, all: after };
  }
  return null;
}

/** Who "Search online…" asks for a version of [kind]: its own server ("Plex", "Jellyfin", "Emby"). */
export function searchVia(kind: ServerKind): string { return KIND_LABEL[kind]; }

/** One search: [results] from the server named [label]. */
export interface SubtitleSearchResult { label: string; results: OnlineSubtitle[] }

/**
 * "Search online…" for the version that is playing: always its own server (the one that owns that
 * version), never another server with the same title — the subtitle is kept next to that
 * version's file. Errors (ServerSubtitlesError) reach the caller.
 */
export async function searchSubtitles(
  kind: ServerKind, server: (langs: string[]) => Promise<OnlineSubtitle[]>, languages: string[],
): Promise<SubtitleSearchResult> {
  return { label: searchVia(kind), results: await server(languages) };
}
