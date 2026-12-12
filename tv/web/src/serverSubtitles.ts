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
 * Subtitle search through the server — a port of :core ServerSubtitles.kt. Jellyfin / Emby
 * "RemoteSearch": the server's subtitle provider plugin finds the file and the server keeps it
 * next to the video, as an external subtitle stream every client sees (listed and drawn as
 * above). Plex has no such API: [searchSubtitles] falls back to OpenSubtitles (a file kept on
 * this TV) for Plex titles and whenever the server can't help (no provider / nothing found, an
 * error, 401 / 403).
 *
 *   GET  /Items/{itemId}/RemoteSearch/Subtitles/{language}   (ISO 639-2, "eng")
 *   POST /Items/{itemId}/RemoteSearch/Subtitles/{subtitleId}
 *
 * Pure apart from the fetches (injectable): unit-tested.
 */
import type { MediaServerApi } from "./api/server";
import { cappedText, HttpError, request } from "./http";
import type { MediaItem, ServerSubtitle } from "./model";
import type { OnlineSubtitle } from "./opensubtitles";
import { langName, normalizeLang } from "./prefs";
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

// ── the server's own subtitle search (Jellyfin / Emby RemoteSearch) ─────────────────────────
export type ServerSubtitlesReason = "NO_PROVIDER" | "NO_PERMISSION" | "FAILED";

/** Why the server's search / download can't be used. */
export class ServerSubtitlesError extends Error {
  constructor(message: string, readonly reason: ServerSubtitlesReason) { super(message); }
}

/** [status] of a failed RemoteSearch call → the error to throw. */
export function serverSubtitlesError(status: number, serverName: string): ServerSubtitlesError {
  if (status === 401 || status === 403) return new ServerSubtitlesError(`Your account on ${serverName} isn't allowed to manage subtitles.`, "NO_PERMISSION");
  if (status === 0) return new ServerSubtitlesError(`Couldn't reach ${serverName}.`, "FAILED");
  return new ServerSubtitlesError(`${serverName} couldn't search for subtitles (HTTP ${status}).`, "FAILED");
}

type J = Record<string, unknown>;
const str = (v: unknown): string | undefined => (typeof v === "string" && v.trim() ? v : undefined);

/** RemoteSubtitleInfo[] (Jellyfin 10.8+ and Emby field names) → results (file order). */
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
      fileId: 0,
      languageCode: code,
      language: normalizeLang(code),
      release: name ?? ([provider, str(x.Format)].filter(Boolean).join(" · ") || id),
      fileName: name,
      downloads: Number(x.DownloadCount ?? 0) || 0,
      hearingImpaired: x.HearingImpaired === true || x.IsHearingImpaired === true,
      machineTranslated: x.MachineTranslated === true || x.AiTranslated === true,
      trusted: false,
      foreignPartsOnly: x.Forced === true || x.IsForced === true,
      fps: Number(x.FrameRate) > 0 ? Number(x.FrameRate) : undefined,
      serverId: id,
      provider,
      hashMatch: x.IsHashMatch === true,
    });
  }
  return out;
}

/** Searched-language order, then exact file (hash) matches, human before machine, most downloaded. */
export function rankRemoteSubtitles(found: OnlineSubtitle[], languages: string[]): OnlineSubtitle[] {
  const order = languages.map((l) => normalizeLang(l)).filter((l): l is string => !!l);
  const li = (r: OnlineSubtitle) => { const i = r.language ? order.indexOf(r.language) : -1; return i < 0 ? order.length : i; };
  return found.map((r, i) => ({ r, i })).sort((a, b) =>
    li(a.r) - li(b.r) || Number(!a.r.hashMatch) - Number(!b.r.hashMatch) || Number(a.r.machineTranslated) - Number(b.r.machineTranslated)
    || b.r.downloads - a.r.downloads || a.i - b.i).map((x) => x.r);
}

/** The languages to ask the server for: ISO 639-2 codes, each once. */
export function remoteSearchLanguages(languages: string[]): string[] {
  const out: string[] = [];
  for (const l of languages) { const n = normalizeLang(l) ?? (l.trim() || null); if (n && out.indexOf(n) < 0) out.push(n); }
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

/** Poll [load] until the downloaded stream shows up (the server lists it once its refresh ran). */
export async function awaitNewServerSubtitle(
  before: ServerSubtitle[], language: string | null | undefined, load: () => Promise<ServerSubtitle[]>,
  delaysMs: number[] = [500, 1000, 1500, 2000, 3000, 4000], sleep: (ms: number) => Promise<void> = (ms) => new Promise((r) => setTimeout(r, ms)),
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

/** Where a search ran: [label] "Jellyfin" / "Emby" / "OpenSubtitles". */
export interface SubtitleSearchResult { source: "server" | "opensubtitles"; label: string; results: OnlineSubtitle[]; skipped?: ServerSubtitlesError }

export const OPENSUBTITLES = "OpenSubtitles";

/**
 * "Search online…": the server first when it has a subtitle search ([server] given), else / when
 * it can't help ([ServerSubtitlesError]) OpenSubtitles. Other errors of the server search count
 * as "can't help" too; OpenSubtitles' own errors reach the caller.
 */
export async function searchSubtitles(
  serverLabel: string, server: ((langs: string[]) => Promise<OnlineSubtitle[]>) | null,
  openSubtitles: (langs: string[]) => Promise<OnlineSubtitle[]>, languages: string[],
): Promise<SubtitleSearchResult> {
  let skipped: ServerSubtitlesError | undefined;
  if (server) {
    try {
      return { source: "server", label: serverLabel, results: await server(languages) };
    } catch (e) {
      skipped = e instanceof ServerSubtitlesError ? e : new ServerSubtitlesError(e instanceof Error ? e.message : "failed", "FAILED");
    }
  }
  return { source: "opensubtitles", label: OPENSUBTITLES, results: await openSubtitles(languages), skipped };
}
