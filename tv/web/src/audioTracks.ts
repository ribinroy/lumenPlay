/**
 * The file's audio streams as the server lists them — a port of :core's AudioTrack parsing
 * (PlexStreams / JellyfinStreams.audioTrack), Codecs.audio and TrackPicker.audioLabel, so the
 * player's Audio chip and sheet read as on Android ("English 5.1" + "E-AC3") whatever the TV's
 * or browser's pipeline says about its tracks. Pure: unit-tested (test/audioTracks.test.ts).
 */
import type { ServerAudio } from "./model";
import { langName, normalizeLang } from "./prefs";

/** Codecs.audio: the normalised codec id ("eac3", "dtshd"…). */
export function audioCodecId(raw: string | null | undefined, profile?: string | null): string {
  const c = (raw ?? "").toLowerCase().trim();
  const p = (profile ?? "").toLowerCase();
  if (c === "dca" || c === "dts") return p.indexOf("ma") >= 0 || p.indexOf("hd") >= 0 || p === "x" ? "dtshd" : "dts";
  if (c === "dts-hd") return "dtshd";
  if (c === "mlp") return "truehd";
  if (c === "e-ac-3" || c === "ec-3") return "eac3";
  if (c === "a52" || c === "ac-3") return "ac3";
  if (c === "mp4a") return "aac";
  if (c === "mp3float") return "mp3";
  if (c.indexOf("pcm") === 0 || c === "lpcm") return "pcm";
  return c;
}

/** PlaybackDecider.label for audio codecs: "E-AC3", "TrueHD", "DTS-HD", else upper case. */
export function audioCodecName(codec: string): string {
  const c = audioCodecId(codec);
  return c === "eac3" ? "E-AC3" : c === "dtshd" ? "DTS-HD" : c === "truehd" ? "TrueHD" : c.toUpperCase();
}

/** TrackPicker.audioLabel: "English 5.1" + "E-AC3" (Atmos named after the codec). */
export function audioTrackLabel(t: ServerAudio, ordinal: number): { label: string; tag: string } {
  const known = normalizeLang(t.language);
  const name = t.languageName ? t.languageName.charAt(0).toUpperCase() + t.languageName.slice(1) : undefined;
  const lang = (known ? langName(known) : name ?? t.language) || t.title || `Track ${ordinal + 1}`;
  const n = t.channels ?? 0;
  const ch = n === 0 ? null : n === 1 ? "Mono" : n === 2 ? "Stereo" : n === 6 ? "5.1" : n === 8 ? "7.1" : `${n}ch`;
  const codec = audioCodecName(t.codec);
  return { label: [lang, ch].filter(Boolean).join(" "), tag: t.atmos ? `${codec} Atmos` : codec };
}

/** The track the file plays by itself (a browser that can't switch): its default, else the first. */
export function fileDefaultAudio(tracks: ServerAudio[]): ServerAudio | null {
  return tracks.filter((t) => t.isDefault)[0] ?? tracks[0] ?? null;
}

type J = Record<string, unknown>;
const str = (v: unknown): string | undefined => (typeof v === "string" && v.trim() ? v : undefined);
const flag = (v: unknown): boolean => v === true || v === 1 || v === "1";
const atmosIn = (...x: Array<string | undefined>): boolean => x.some((s) => !!s && /atmos/i.test(s));

/** A Plex Part's audio streams, in file order. */
export function plexAudioStreams(streams: J[]): ServerAudio[] {
  return streams.filter((s) => Number(s.streamType) === 2 && s.id != null).map((s) => ({
    id: String(s.id), codec: audioCodecId(str(s.codec), str(s.profile)), channels: Number(s.channels) || undefined,
    language: str(s.languageCode) ?? str(s.languageTag), languageName: str(s.language), title: str(s.title),
    isDefault: flag(s.default), isSelected: flag(s.selected),
    atmos: atmosIn(str(s.displayTitle), str(s.extendedDisplayTitle), str(s.title)),
  }));
}

/** A Jellyfin / Emby MediaSource's audio streams, in file order. */
export function jellyfinAudioStreams(streams: J[]): ServerAudio[] {
  return streams.filter((s) => s.Type === "Audio" && s.Index != null).map((s) => ({
    id: String(s.Index), codec: audioCodecId(str(s.Codec), str(s.Profile)), channels: Number(s.Channels) || undefined,
    language: str(s.Language), title: str(s.Title), isDefault: flag(s.IsDefault), isSelected: false,
    atmos: atmosIn(str(s.Profile), str(s.DisplayTitle), str(s.Title)),
  }));
}
