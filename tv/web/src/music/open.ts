/** Opening the music pages and playing what a cover stands for. */
import type { App } from "../app";
import { musicPage } from "./page";
import { credited, type MusicItem, type MusicRef, type Track } from "./model";
import { music } from "./store";

export function openItem(app: App, m: MusicItem): void { app.push(musicPage(app, m.type, m.refs[0], m)); }
export function albumPage(app: App, ref: MusicRef): void { app.push(musicPage(app, "album", ref)); }
export function artistPage(app: App, ref: MusicRef): void { app.push(musicPage(app, "artist", ref)); }

/** The tracks behind [m], from the first of its servers that answers. */
export async function tracksOf(app: App, m: MusicItem): Promise<Track[]> {
  let failure: unknown = null;
  music(app).twins.know(m);
  for (const ref of music(app).ranked(m.refs)) {
    const s = music(app).source(ref);
    if (!s) continue;
    try {
      if (m.type !== "artist") { const t = await s.tracks(m.type, ref); if (t.length) return m.type === "album" ? credited(t, m) : t; continue; }
      const out: Track[] = [];
      for (const a of (await s.artistAlbums(ref)).slice(0, 30)) out.push(...credited(await s.tracks("album", a.refs[0]).catch((): Track[] => []), a));
      if (out.length) return out;
    } catch (e) { failure = e; }
  }
  if (failure) throw failure;
  return [];
}

/** Play [m] from the top, or mixed. Resolves false when there was nothing to play. */
export async function playItem(app: App, m: MusicItem, shuffle = false): Promise<boolean> {
  const list = await tracksOf(app, m).catch((): Track[] => []);
  if (!list.length) return false;
  music(app).player.play(list, shuffle ? null : 0, shuffle, m.type === "playlist" ? m.refs[0] : undefined);
  return true;
}
