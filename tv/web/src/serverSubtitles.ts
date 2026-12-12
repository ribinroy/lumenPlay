/**
 * Subtitles from the title's server (the streams inside the file and the files next to it).
 *
 * A TV browser's <video> never exposes the subtitle tracks inside an MKV / MP4 (`textTracks` is
 * empty on webOS and in desktop Chrome), so the app lists the server's own stream list and:
 *  - text formats the server hands out as a file (Jellyfin / Emby: any text stream, converted to
 *    WebVTT; Plex: external SRT / VTT / ASS files) → fetched and drawn by the app's cue layer;
 *  - the rest (PGS / VobSub / DVB pictures; Plex's text streams inside the file, which Plex has
 *    no reliable text route for) → the server burns them into a conversion (Android does the
 *    same for Plex conversions and for picture formats a TV can't draw).
 * Pure apart from the fetch (injectable): unit-tested.
 */
import type { MediaServerApi } from "./api/server";
import { cappedText, HttpError, request } from "./http";
import type { MediaItem, ServerSubtitle } from "./model";
import { langName } from "./prefs";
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

export type Fetcher = (url: string) => Promise<Response>;

/** Fetch [url] and read its cues (SRT / WebVTT / ASS). Throws when unreachable or empty. */
export async function loadCues(url: string, fetchFn: Fetcher = (u) => request(u, { timeoutMs: 20_000 })): Promise<Cue[]> {
  const res = await fetchFn(url);
  if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  const cues = parseSubtitleText(await cappedText(res, MAX_SUBTITLE_BYTES));
  if (!cues.length) throw new HttpError(0, "No subtitles in the file");
  return cues;
}
