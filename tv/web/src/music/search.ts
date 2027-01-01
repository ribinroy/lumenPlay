/** Music for the Search page: every server with music asked at once, apart from the films, and kept for going back and forth. */
import type { App } from "../app";
import { onLibraryChanged, onServersChanged, serversEpoch } from "../libraryEvents";
import { inTurns, mergeInto, mergeSongs, plainName } from "./merge";
import type { Album, Artist, Playlist, Track } from "./model";
import type { MusicHits } from "./source";
import { music } from "./store";

const EACH = 20;
const KEEP = 24;
let kept: Array<[string, MusicHits]> = [];
onLibraryChanged(() => { kept = []; });
onServersChanged(() => { kept = []; });

/** What is known for [text]; undefined = not asked (or not answered) yet. Nothing where there is no music, as in Kids. */
export function musicFound(app: App, text: string): MusicHits | undefined {
  if (!music(app).active) return undefined;
  const k = plainName(text);
  return kept.filter((x) => x[0] === k)[0]?.[1];
}

/** Ask for [text]. A server that fails is left out. Without music, and in Kids, no server is asked. */
export async function searchMusic(app: App, text: string): Promise<MusicHits | undefined> {
  const from = music(app).sources, k = plainName(text);
  if (!from.length) return undefined;
  const known = musicFound(app, text);
  if (known) return known;
  let failed = false;
  const asked = serversEpoch();
  const parts = await Promise.all(from.map((s) => s.search(text, EACH).catch((): MusicHits => { failed = true; return { artists: [], albums: [], songs: [], playlists: [] }; })));
  const hits: MusicHits = {
    artists: mergeInto<Artist>([], inTurns(parts.map((p) => p.artists))), albums: mergeInto<Album>([], inTurns(parts.map((p) => p.albums))),
    songs: mergeSongs([], inTurns(parts.map((p) => p.songs))) as Track[], playlists: inTurns<Playlist>(parts.map((p) => p.playlists)),
  };
  if (asked !== serversEpoch()) return hits; // another user's by now: not kept
  kept = kept.filter((x) => x[0] !== k).concat([[k, hits]]).slice(-KEEP);
  // asked again next time, but shown now
  if (failed) setTimeout(() => { kept = kept.filter((x) => x[1] !== hits); }, 30_000);
  return hits;
}
