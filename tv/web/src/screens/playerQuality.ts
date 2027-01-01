/**
 * The player's quality control (OSD → Quality; Android: PlayerViewModel.setQuality + StreamOpener):
 * the server converts the playing file down to a step of Settings → Quality, from where playback is,
 * with the same audio, subtitle and speed. For this title and the show's next episodes, never the
 * Settings default. The rules are ../playerQuality.ts; the sheet is playerPanels.ts openQuality.
 * If the server can't, what played before plays on, with a message.
 */
import type { MediaServerApi } from "../api/server";
import type { MediaItem } from "../model";
import type { PlaybackSession } from "../playback";
import { fileLines, qualityChip, qualityRefused, qualityRows, qualityState, withPick, type Caps, type QualityRow } from "../playerQuality";
import { capProblems } from "../policies";
import { conversionCaps, getBool, isLanUrl, P } from "../prefs";
import type { Settings } from "../store";
import type { Chip } from "./playerOsd";

export interface QualityHost {
  item: MediaItem; api: MediaServerApi | undefined; demo: boolean; prefs: Settings; chip: Chip;
  /** Picked in the episode before. */
  start: string | null;
  session(): PlaybackSession;
  realPos(): number;
  paused(): boolean;
  pause(): void;
  /** The audio track and the subtitle shown go along ([toFile]: the file itself opens): the subtitle the server must burn in. */
  keepTracks(toFile: boolean): string | undefined;
  /** Another stream opens (the spinner). */
  opening(): void;
  notice(text: string): void;
  changed(): void;
}

export type PlayerQuality = ReturnType<typeof playerQuality>;

export function playerQuality(host: QualityHost) {
  const { item, api, demo, prefs } = host;
  const settings: Caps = api ? conversionCaps(prefs, isLanUrl(api.cfg.baseUrl)) : { maxKbps: null, maxHeight: null };
  const lines = () => fileLines(item.media), kbps = () => item.media?.bitrateKbps;
  let pick = host.start;
  let pausedAt = false;

  const caps = (): Caps => withPick(settings, pick);
  const problems = () => capProblems(item.media, caps());
  /** Trailers and servers that mustn't convert have none; a file below every step neither. */
  const rows = (): QualityRow[] => item.type === "other" || (!demo && (!api || !getBool(prefs, P.TRANSCODE))) ? [] : qualityRows(lines(), kbps(), settings);
  /** The row ticked: a pick carried to a smaller file changes nothing there. */
  const selected = (): number => Math.max(0, rows().findIndex((r) => r.pick === pick));
  const converted = () => (demo ? selected() > 0 : host.session().method === "Transcode");
  const state = () => qualityState(converted(), lines(), kbps(), caps());

  function reopen(refused?: () => void): void {
    const over = problems();
    const toFile = !over.length && getBool(prefs, P.DIRECT_PLAY);
    host.opening();
    host.session().switchQuality(host.realPos(), host.keepTracks(toFile), over, refused);
    host.changed();
  }

  return {
    /** Settings' limits and the pick's. */
    caps, problems, rows, selected, state, converted,
    offered: () => rows().length > 0,
    pick: () => pick,
    choose(i: number): void {
      const r = rows()[i];
      if (!r || i === selected()) return;
      const before = pick, was = state();
      pick = r.pick;
      if (demo) { host.changed(); return; }
      pausedAt = host.paused();
      reopen(() => {
        pick = before;
        host.notice(qualityRefused(r.pick, was));
        reopen();
      });
    },
    /** First frames of a stream: it was paused before the switch. */
    playing(): void { if (pausedAt) { pausedAt = false; host.pause(); } },
    paintChip(): void {
      host.chip.el.style.display = rows().length ? "" : "none";
      host.chip.set(qualityChip(converted(), lines(), caps().maxHeight), null);
      host.chip.el.classList.toggle("accent", converted());
    },
  };
}
