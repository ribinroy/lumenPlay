/**
 * The player's audio tracks (Android PlayerViewModel.selectAudio + StreamOpener.applyOrReload):
 * listed from the server's streams, so the chip and the sheet say what Android's do. A pick
 * switches inside the file where the pipeline lists the same tracks (LG, Samsung, Safari); where
 * it can't (Chrome and Firefox expose no audio tracks) the server sends the stream with that
 * track, from where playback is. A pick is the show's (or the movie's) language from then on.
 */
import type { MediaServerApi } from "../api/server";
import { audioTrackLabel, fileDefaultAudio } from "../audioTracks";
import type { Engine, Track } from "../engine";
import type { MediaItem, ServerAudio } from "../model";
import type { PlaybackSession } from "../playback";
import { audioCandidate, getBool, getLangs, P, pickAudio } from "../prefs";
import { audioByPick, audioPick, pickedLanguages, rememberLanguage } from "../showLanguage";
import type { Settings } from "../store";
import { pickAudioTrack } from "../trackPicker";

export interface AudioHost {
  item: MediaItem; api: MediaServerApi | undefined; engine: Engine; prefs: Settings; session: PlaybackSession;
  realPos(): number; notice(text: string): void; paintChips(): void;
  /** False: the demo, a trailer — picks are neither kept nor used. */
  remembers?: boolean;
}

export function playerAudio(host: AudioHost) {
  const { item, engine, prefs, session } = host;
  const keeps = host.remembers !== false;
  /** The language picked for this show or movie before. */
  const picked = keeps ? pickedLanguages(item).audio : undefined;
  let streams: ServerAudio[] = item.media?.audioStreams ?? [];
  /** The track wanted: the show's language or Settings' pick, then the user's (null: not decided). */
  let wanted: string | null = null;

  const byId = (id: string | null | undefined) => streams.filter((s) => s.id === id)[0] ?? null;
  /** The pipeline's tracks when they are the file's, one for one (matched by order, as on Android). */
  function inFile(): Track[] | null {
    if (session.method !== "DirectPlay") return null;
    const p = engine.tracks("audio");
    return p.length > 0 && p.length === streams.length ? p : null;
  }
  /** The stream playing now. */
  function current(): ServerAudio | null {
    const p = inFile();
    if (p) { const i = p.findIndex((t) => t.selected); if (i >= 0) return streams[i]; }
    if (session.method === "DirectPlay") return fileDefaultAudio(streams);
    return byId(session.audioStream) ?? streams.filter((s) => s.isSelected)[0] ?? fileDefaultAudio(streams);
  }
  /** Switch inside the file; false: the pipeline can't. */
  function switchInFile(id: string): boolean {
    const p = inFile();
    const t = p ? p[streams.findIndex((s) => s.id === id)] : undefined;
    if (!t) return false;
    if (!t.selected) engine.selectTrack("audio", t.id);
    return true;
  }
  const firstPick = () => pickAudioTrack(streams, getBool(prefs, P.PLAY_DEFAULT_TRACK), getLangs(prefs, P.AUDIO_LANGUAGES), navigator.language, picked);
  function keep(id: string): void {
    if (!keeps) return;
    const own = engine.tracks("audio").filter((t) => t.id === id)[0];
    const t = streams.length ? byId(id) : own && audioCandidate(own);
    if (t) rememberLanguage(item, { audio: audioPick(t) });
  }

  return {
    /** The item's full answer came (a Plex listing has no streams). */
    setStreams(s: ServerAudio[] | undefined): void { if (s && s.length) streams = s; },
    /** The sheet's rows; the pipeline's own list when the server gave none. */
    tracks(): Track[] {
      if (!streams.length) return engine.tracks("audio");
      const cur = current();
      return streams.map((s, i) => ({ id: s.id, ...audioTrackLabel(s, i), lang: s.language, selected: !!cur && cur.id === s.id }));
    },
    /**
     * Before opening: that track goes with any conversion. A browser that can't switch only
     * converts for it when its language was picked for the show or chosen in Settings (never just
     * for the device's language).
     */
    prepare(): void {
      const pick = firstPick();
      if (!pick) return;
      wanted = pick.id;
      const def = fileDefaultAudio(streams);
      const chosen = !!audioByPick(picked, streams) || (getLangs(prefs, P.AUDIO_LANGUAGES).length > 0 && !getBool(prefs, P.PLAY_DEFAULT_TRACK));
      session.setAudio(pick.id, !engine.switchesAudio && chosen && !!def && def.id !== pick.id);
    },
    /** First frames, and after a reopen: the wanted track inside the file. Returns the playing language. */
    apply(): string | null {
      if (!streams.length) {
        const a = pickAudio(engine.tracks("audio"), prefs, navigator.language, picked);
        if (a && !a.selected) engine.selectTrack("audio", a.id);
        return a ? a.lang ?? null : null;
      }
      if (wanted !== null) switchInFile(wanted);
      return current()?.language ?? null;
    },
    /** The title opens again in another quality: the track playing goes along ([toFile]: into the file itself). */
    keepForReopen(toFile: boolean): void {
      const cur = current();
      if (!cur) return;
      wanted = cur.id;
      const def = fileDefaultAudio(streams);
      session.setAudio(cur.id, toFile && !engine.switchesAudio && !!def && def.id !== cur.id);
    },
    /** The user picked [id]. */
    select(id: string): void {
      if (!streams.length) { engine.selectTrack("audio", id); keep(id); return; }
      const cur = current();
      if (cur && cur.id === id) { keep(id); return; }
      if (switchInFile(id)) { keep(id); wanted = id; session.setAudio(id, false); host.paintChips(); return; }
      const def = fileDefaultAudio(streams);
      const needs = !def || def.id !== id;
      if (needs && !getBool(prefs, P.TRANSCODE)) {
        host.notice("Switching audio here needs the server's conversion — it's off in Settings → Playback");
        return;
      }
      keep(id);
      wanted = id;
      session.setAudio(id, needs); // the file's own track: the file itself again where allowed
      session.reopen(host.realPos(), session.burnedSubtitle);
      host.paintChips();
    },
  };
}
