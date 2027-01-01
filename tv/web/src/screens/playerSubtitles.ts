/**
 * The player's subtitles (split out of player.ts): the server's own subtitle streams as picker
 * rows ("srv:<id>", fetched as text and drawn by the app, or burned in by a conversion), the
 * pipeline's tracks, subtitle files earlier versions downloaded to this TV, and the user's pick
 * (remembered per title, restored next time; its language per show, showLanguage.ts; Settings
 * decide otherwise — core TrackPicker).
 * Also the server's subtitle download (Plex, Jellyfin / Emby) and the subtitle index for reports.
 */
import type { App } from "../app";
import type { MediaServerApi } from "../api/server";
import type { Engine, Track } from "../engine";
import type { MediaItem, ServerSubtitle, ServerAudio } from "../model";
import type { PlaybackSession } from "../playback";
import { needsBurn } from "../policies";
import { burnInPolicy, choiceOf, getBool, getLangs, getStr, langName, normalizeLang, P, pickSubtitle, restoreSubtitleOn, subtitleByPickOn, subtitlePickOf } from "../prefs";
import { pickedLanguages, rememberLanguage } from "../showLanguage";
import { rememberChoice, savedChoice, savedFor } from "../savedSubtitles";
import { awaitNewServerSubtitle, loadCues, SERVER_TRACK_PREFIX, serverTrackLabel, subtitleSearchText, textUrl, type OnlineSubtitle } from "../serverSubtitles";
import type { Settings } from "../store";
import { parseCues, srtToVtt, type Cue } from "../subtitleText";
import { initialSubtitleTrack, isImageCodec, type SubtitleMode } from "../trackPicker";
import { findOffset, timingBlocked, withOffset, type OffsetTrack, type SubtitleOffset } from "../subtitleTiming";
import { sameFile } from "../titleFiles";
import type { OsdView } from "./playerOsd";

/** A subtitle file of this TV (an earlier version's download; the demo's). The server's own streams: serverTracks. */
export interface OnlineTrack { id: string; label: string; lang: string; cues: Cue[]; vtt: string; hi: boolean; engineId?: string }

export interface SubtitleHost {
  /** The server's audio streams, from the same answer as its subtitles. */
  gotAudio(streams: ServerAudio[] | undefined): void;
  app: App;
  item: MediaItem;
  api: MediaServerApi | undefined;
  engine: Engine;
  prefs: Settings;
  session: PlaybackSession;
  cues: OsdView["cues"];
  notice: OsdView["notice"];
  /** Where playback is (not a scrub target). */
  realPos(): number;
  /** The chips changed (label, tag). */
  paintChips(): void;
  /** The player is gone (late loads are dropped). */
  gone(): boolean;
}

export function playerSubtitles(host: SubtitleHost) {
  const { app, item, api, engine, prefs, session, cues, notice } = host;
  const realPos = () => host.realPos();
  /** Where the app's own cues are: media time less the subtitle's offset (right at any speed). */
  const cuePos = () => host.realPos() - offsetMs;
  const paintChips = () => host.paintChips();
  const gone = () => host.gone();

  // the subtitle picked for this title last time (off included): restored before Settings decide
  const choiceSource = item.mediaSourceId ?? item.partKey ?? null;
  const savedSub = app.demo ? null : savedChoice(item.key, choiceSource);
  /** The language (or off) picked for this show or movie: for titles without a choice of their own. */
  const keepsLanguage = !app.demo && item.type !== "other";
  const picked = keepsLanguage ? pickedLanguages(item).subtitle : undefined;
  /** The user picked a subtitle in this session (a late restore never overrides it). */
  let userPicked = false;
  /** The track prefs ran (first frames) but the saved track wasn't there yet (server sidecars still loading). */
  let restorePending = false;
  // downloaded subtitles: a <track> on <video>; AVPlay (local files only) and the demo draw the cues themselves
  const drawCues = app.demo || !engine.addSubtitle;
  /** Online tracks of this title; [extSel] = the one the app is drawing (drawCues mode). */
  const online: OnlineTrack[] = [];
  let extSel: string | null = null;
  // ── the server's subtitle streams (serverSubtitles.ts) ────────────────────────────────
  /**
   * <video> never exposes the subtitles inside the file (webOS, browsers): the server's stream
   * list stands in — text the server hands out is fetched and drawn by the app, the rest is
   * burned in. Samsung AVPlay lists the file's own tracks; of the server's streams it gets only
   * the text files next to the video (sidecars, e.g. one the server downloaded), drawn by the app.
   * The demo has none. Every server stream is one row, "srv:<index>" (saved choices, reports);
   * no subtitle is listed twice: where the pipeline does list the file's own text subtitles, those
   * rows stand for the server's embedded text streams.
   */
  const useServerSubs = !app.demo && !!api && engine.name === "html5";
  /** The pipeline lists subtitles of the file itself (not only the app's downloads). */
  const pipelineHasOwn = () => engine.tracks("text").some((t) => !online.some((o) => o.engineId === t.id));
  /**
   * Whether [s] is a row of the picker: sidecar files the app can draw always (AVPlay: only
   * those); on <video> every stream, except embedded text ones the pipeline already lists.
   */
  const listed = (s: ServerSubtitle, pipelineOwn: boolean) => {
    if (app.demo) return false;
    if (s.id === srvSel) return true; // on screen
    if (!useServerSubs && session.method !== "DirectPlay" && api) return true; // AVPlay: a conversion carries none of the file's own
    if (s.external) return useServerSubs || drawable(s);
    return useServerSubs && (!pipelineOwn || isImageCodec(s.codec));
  };
  /** The server's subtitle streams of the playing file (a GET first when the item came from a listing). */
  let serverSubs: ServerSubtitle[] = (item.media && item.media.subtitles) || [];
  let audioLanguage = item.media?.audioLanguage;
  /** The server subtitle the app draws (its id), or null. */
  let srvSel: string | null = null;
  const srvCues: Record<string, Cue[]> = {};

  /** Whether the app can draw [s] itself (the server hands it out as text). */
  const drawable = (s: ServerSubtitle) => !!textUrl(api, item, s);

  /**
   * The subtitle the server must draw (PlaybackDecider.needsBurn): the initial pick from the
   * server's own stream list (the title's saved choice, its show's language, else Settings), when
   * Settings → Burn in or the format asks for it. (The saved ids are the player's: matched by language / flags.)
   */
  function burnTarget(): string | undefined {
    const subs = serverSubs;
    if (!subs.length) return undefined;
    // the same ids and labels as the picker rows (srv:<id>), so a saved choice matches exactly
    const pick = initialSubtitleTrack(subs.map((s) => ({ ...s, id: SERVER_TRACK_PREFIX + s.id, s, title: serverTrackLabel(s).label, name: s.title, isImage: isImageCodec(s.codec) })), audioLanguage,
      getStr(prefs, P.SUB_MODE) as SubtitleMode, getLangs(prefs, P.SUB_LANGUAGES), navigator.language, savedSub, picked);
    if (!pick) return undefined;
    return needsBurn(pick.s, burnInPolicy(prefs), useServerSubs ? drawable(pick.s) : !isImageCodec(pick.s.codec)) ? pick.s.id : undefined;
  }

  /** The server's subtitle streams as picker rows ("srv:<id>"). */
  function serverTracks(): Track[] {
    const burned = session.burnedSubtitle;
    const own = pipelineHasOwn();
    return serverSubs.filter((s) => listed(s, own)).map((s) => {
      const { label, tag } = serverTrackLabel(s);
      const canDraw = drawable(s);
      return {
        id: SERVER_TRACK_PREFIX + s.id, label, name: s.title, tag: tag || undefined, lang: s.language,
        selected: canDraw ? srvSel === s.id : burned === s.id,
        isDefault: !!s.isDefault, isForced: !!s.isForced, isHearingImpaired: !!s.isHearingImpaired, isImage: isImageCodec(s.codec),
      };
    });
  }

  /**
   * Show server subtitle [id]: fetched and drawn by the app, or burned in by a new conversion.
   * False when it couldn't be applied (unknown, or burn-in with conversion off / [auto]): the
   * caller then mustn't remember it as the user's pick.
   */
  function selectServer(id: string, auto: boolean): boolean {
    const s = serverSubs.filter((x) => x.id === id)[0];
    if (!s) return false;
    const url = textUrl(api, item, s);
    if (!url) {
      if (session.burnedSubtitle === id) return true; // already in the picture
      if (auto) return false; // never convert unasked
      if (!getBool(prefs, P.TRANSCODE)) { notice.show("This subtitle needs the server's conversion — it's off in Settings → Playback"); return false; }
      clearOwnSubs();
      session.reopen(realPos(), id);
      paintChips();
      return true;
    }
    clearOwnSubs();
    if (session.burnedSubtitle !== undefined && !auto) session.reopen(realPos(), undefined); // the file again, without the burned one
    srvSel = id;
    const show = (c: Cue[]) => { if (srvSel === id && !gone()) { cues.set(c); cues.paint(cuePos()); paintChips(); } };
    if (srvCues[id]) { show(srvCues[id]); return true; }
    paintChips();
    loadCues(url, undefined, api && api.subtitleHeaders ? api.subtitleHeaders() : undefined).then((c) => { srvCues[id] = c; show(c); }, () => {
      if (srvSel !== id || gone()) return;
      srvSel = null;
      cues.set(null);
      paintChips();
      notice.show("Couldn't load these subtitles from the server");
    });
    return true;
  }

  /** No subtitle of the app's own (pipeline tracks off, drawn cues gone). */
  function clearOwnSubs(): void {
    srvSel = null;
    extSel = null;
    cues.set(null);
    engine.selectTrack("text", null);
  }

  /** The file's own track a conversion had to burn in ([keepForReopen]): the file shows it by itself again. */
  let handed: string | null = null;
  /**
   * The title opens again in another quality: what the server must burn in so that the subtitle
   * shown stays. A conversion drops the file's own tracks: the one on screen goes on as the
   * server's stream, drawn by the app where the server hands it out as text. [toFile]: the file
   * itself opens ([reopened] then goes back to its own track).
   */
  function keepForReopen(toFile: boolean): string | undefined {
    const burned = session.burnedSubtitle;
    if (burned !== undefined) return toFile && handed === burned ? undefined : burned;
    if (toFile || session.method !== "DirectPlay" || drawing()) return undefined;
    const at = subtitleIndex();
    const s = at === undefined || at < 0 ? undefined : serverSubs.filter((x) => x.id === String(at))[0];
    if (!s) return undefined;
    handed = s.id;
    if (!drawable(s)) return s.id;
    selectServer(s.id, true);
    syncOffset();
    return undefined;
  }
  /** First frames after a reopen: the file plays itself again, with the track that was handed over. */
  function reopened(): void {
    if (handed === null || session.method !== "DirectPlay") return;
    const embedded = serverSubs.filter((s) => !s.external);
    const own = engine.tracks("text").filter((t) => !online.some((o) => o.engineId === t.id));
    const at = embedded.findIndex((s) => s.id === handed);
    handed = null;
    if (at < 0 || own.length !== embedded.length) return;
    selectText(own[at].id, true);
    syncOffset();
  }

  /** [loadServerSubs] got the server's list just now (no refresh needed). */
  let freshList = false;

  /** A listing's item has no stream list (Plex): one GET for it, at most a few seconds. */
  function loadServerSubs(): Promise<void> {
    // (Samsung lists the file's own subtitles itself: there the answer is for the audio streams)
    const m0 = item.media;
    if (app.demo || !api || !api.item || (m0 && (m0.subtitles !== undefined || (!useServerSubs && m0.audioStreams !== undefined)))) return Promise.resolve();
    const get = api.item(item.id).then((full) => {
      // the file that plays: each has its own streams
      const file = full && sameFile(full, item);
      const m = file && file.media;
      if (!m) return;
      serverSubs = m.subtitles || [];
      host.gotAudio(m.audioStreams);
      freshList = true;
      if (m.audioLanguage) audioLanguage = m.audioLanguage;
    }, () => undefined);
    return Promise.race([get, new Promise<void>((r) => setTimeout(r, 4000))]);
  }

  // ── subtitle tracks: the pipeline's + downloaded ones ───────────────────────────────────
  const onlineTag = (o: OnlineTrack) => (o.hi ? "SDH · Downloaded" : "Downloaded");

  function textTracks(): Track[] {
    const base = engine.tracks("text");
    // the server's streams first (the file's own), then the pipeline's / downloaded ones
    const own = serverTracks();
    const serverShown = own.some((t) => t.selected);
    if (!drawCues) {
      return own.concat(base.map((t) => {
        const o = online.filter((x) => x.engineId === t.id)[0];
        const u = o ? { ...t, label: o.label, tag: onlineTag(o), lang: o.lang } : t;
        return serverShown ? { ...u, selected: false } : u;
      }));
    }
    return own.concat(base.map((t) => (extSel || serverShown ? { ...t, selected: false } : t)))
      .concat(online.map((o) => ({ id: o.id, label: o.label, tag: onlineTag(o), lang: o.lang, selected: extSel === o.id })));
  }

  /** [auto]: the initial pick (Settings), which never starts a new conversion. False: [id] couldn't be shown. */
  function selectText(id: string | null, auto = false): boolean {
    if (id !== null && id.indexOf(SERVER_TRACK_PREFIX) === 0) return selectServer(id.slice(SERVER_TRACK_PREFIX.length), auto);
    if (srvSel !== null) { srvSel = null; cues.set(null); }
    // leaving a burned-in subtitle: the file again (without it), where it is
    if (session.burnedSubtitle !== undefined && !auto) session.reopen(realPos(), undefined);
    if (drawCues) {
      const o = id ? online.filter((x) => x.id === id)[0] : undefined;
      extSel = o ? o.id : null;
      cues.set(o ? o.cues : null);
      if (o) { engine.selectTrack("text", null); cues.paint(cuePos()); return true; }
    }
    engine.selectTrack("text", id);
    return true;
  }

  /**
   * The same tracks with ids that survive a reopen (saved choices): an app-loaded track by its own
   * id ("os:…" / "srv:…") rather than the <video> pipeline's position.
   */
  function choiceTracks(): Track[] {
    if (drawCues) return textTracks();
    return textTracks().map((t) => { const o = online.filter((x) => x.engineId === t.id)[0]; return o ? { ...t, id: o.id } : t; });
  }
  /** A [choiceTracks] id → the id to select. */
  function selectIdOf(id: string): string | null { const o = online.filter((x) => x.id === id)[0]; return o ? trackIdOf(o) : id; }

  /**
   * The user picked subtitle [id] (a [textTracks] id; null = off): shown, remembered for this
   * title (restored when it opens again) and reported to the server.
   */
  function choose(id: string | null): void {
    // not applied (a subtitle that needs the conversion, which is off): nothing changed, nothing remembered
    if (!selectText(id)) { paintChips(); return; }
    handed = null;
    userPicked = true;
    restorePending = false;
    syncOffset();
    const ids = textTracks().map((t) => t.id);
    const t = id === null ? null : choiceTracks()[ids.indexOf(id)] ?? null;
    remember(t);
    if (keepsLanguage) rememberLanguage(item, { subtitle: subtitlePickOf(t) });
    if (session.started) session.report("progress");
  }

  // ── Timing: each track's own offset (subtitleTiming.ts), kept with the title's choice ──────
  let offsets: SubtitleOffset[] = (savedSub && savedSub.sameSource && savedSub.choice.offsets) || [];
  let offsetMs = 0;
  let saveTimer: ReturnType<typeof setTimeout> | undefined;
  const offsetTrack = (t: Track): OffsetTrack => {
    const c = choiceOf(t, 0);
    return { id: t.id, language: c.language, title: c.title, isForced: c.forced, isHearingImpaired: c.hearingImpaired };
  };
  /** The subtitle on screen and the title's subtitles, as offsets are kept. */
  function offsetTracks(): { sel: OffsetTrack | null; all: OffsetTrack[] } {
    const all = choiceTracks();
    const sel = all.filter((t) => t.selected)[0];
    return { sel: sel ? offsetTrack(sel) : null, all: all.map(offsetTrack) };
  }
  function applyOffset(ms: number): void {
    offsetMs = ms;
    engine.setSubtitleOffset(ms);
    if (drawing()) cues.paint(cuePos());
  }
  /** Another subtitle shows: its own offset. */
  function syncOffset(): void { const { sel, all } = offsetTracks(); applyOffset(findOffset(offsets, sel, all)); }
  /** Subtitles → Timing: [ms] later (negative = earlier), at once; saved shortly after the last change. */
  function setOffset(ms: number): void {
    const { sel, all } = offsetTracks();
    if (!sel) return;
    offsets = withOffset(offsets, sel, ms, all);
    applyOffset(ms);
    if (saveTimer) clearTimeout(saveTimer);
    saveTimer = setTimeout(flushOffset, 600);
  }
  /** Save a change still waiting (the player closes). Shifting a subtitle also makes it the title's choice. */
  function flushOffset(): void {
    if (saveTimer) remember(choiceTracks().filter((t) => t.selected)[0] ?? null);
  }
  /** Remember [t] (null = off) for this title, with every track's offset. */
  function remember(t: Track | null): void {
    if (saveTimer) { clearTimeout(saveTimer); saveTimer = undefined; }
    if (app.demo) return;
    const c = choiceOf(t, Date.now());
    rememberChoice(item.key, choiceSource, offsets.length ? { ...c, offsets } : c);
  }
  /** Why the subtitle on screen can't be shifted (null: it can); undefined: subtitles are off. */
  function timing(): string | null | undefined {
    const sel = choiceTracks().filter((t) => t.selected)[0];
    if (session.burned) return timingBlocked(true, null);
    if (!sel) return undefined;
    return timingBlocked(false, null, drawing() || engine.shiftsSubtitles);
  }
  /** The app draws the cues itself now (a server subtitle / a download in drawCues mode). */
  const drawing = () => !!(extSel || srvSel);

  /** A track just added for the user (a download): chosen — unless the pipeline couldn't take it (never remembered as "off"). */
  function chooseAdded(o: OnlineTrack): void {
    const id = trackIdOf(o);
    if (id !== null) choose(id);
    else selectText(null);
  }

  /** The server's index of the subtitle shown (Jellyfin / Emby reports): -1 = none / a file of this TV; undefined = unknown. */
  function subtitleIndex(): number | undefined {
    if (session.burned) { const b = session.burnedSubtitle; return b !== undefined && !isNaN(Number(b)) ? Number(b) : undefined; }
    const all = choiceTracks();
    const sel = all.filter((t) => t.selected)[0];
    if (!sel) return -1;
    if (sel.id.indexOf("srv:") === 0) return Number(sel.id.slice(4));
    if (sel.id.indexOf("os:") === 0) return -1;
    // a track of the file: its server index when the pipeline lists the same embedded streams
    const embedded = serverSubs.filter((s) => !s.external);
    const own = all.filter((t) => t.id.indexOf("srv:") !== 0 && t.id.indexOf("os:") !== 0);
    const at = own.indexOf(sel);
    return own.length === embedded.length && at >= 0 && !isNaN(Number(embedded[at].id)) ? Number(embedded[at].id) : undefined;
  }

  /** What the user asked for on [list]: this title's saved choice, else its show's language (null: neither is there). */
  const pickedOn = (list: Track[]) => restoreSubtitleOn(list, savedSub) ?? subtitleByPickOn(list, picked);

  /** The saved choice once late tracks arrived (server sidecars): if the user hasn't picked one meanwhile. */
  function retryRestore(): void {
    if (!restorePending || userPicked || session.burned) return;
    const r = pickedOn(choiceTracks());
    if (!r || !("track" in r)) return;
    restorePending = false;
    // not [auto]: a saved subtitle the server must burn in may start that conversion
    if (!r.track.selected) selectText(selectIdOf(r.track.id));
    syncOffset();
    paintChips();
    if (session.started) session.report("progress");
  }

  /** Add a downloaded / saved subtitle as a track of this title (not selected). */
  function addOnline(o: OnlineTrack): OnlineTrack {
    const same = online.filter((x) => x.id === o.id)[0];
    if (same) return same;
    if (!drawCues && engine.addSubtitle) o.engineId = engine.addSubtitle(o.vtt, o.label, o.lang) ?? undefined;
    online.push(o);
    return o;
  }

  /** The track id to select for [o] (the pipeline's id on <video>). */
  const trackIdOf = (o: OnlineTrack) => (drawCues ? o.id : o.engineId ?? null);

  /** Subtitles downloaded for this title before (kept on this TV). */
  function restoreSaved(): void {
    if (app.demo) return;
    for (const s of savedFor(item.key)) {
      addOnline({ id: `os:${s.id}`, label: langName(s.lang), lang: s.lang, cues: drawCues ? parseCues(s.text) : [], vtt: drawCues ? "" : srtToVtt(s.text), hi: s.hi });
    }
  }

  /** The demo's "download" (no server): [text] added to this title and switched to. */
  function demoAdded(r: OnlineSubtitle, text: string): void {
    const lang = r.language ?? normalizeLang(r.languageCode) ?? r.languageCode;
    const o = addOnline({ id: `os:${r.id}`, label: langName(lang), lang, cues: drawCues ? parseCues(text) : [], vtt: drawCues ? "" : srtToVtt(text), hi: r.hearingImpaired });
    chooseAdded(o);
    paintChips();
    notice.show(`Subtitles saved on ${item.serverName || "the server"} — ${o.label}`);
  }

  // ── the server's stream list, fresh (Plex, Jellyfin / Emby; serverSubtitles.ts) ────────────
  const serverName = api ? (api as { cfg?: { serverName?: string } }).cfg?.serverName || null : null;

  /**
   * On open: the server's current stream list (a subtitle downloaded since Home loaded is listed
   * too, as a row of [serverTracks]); a saved choice that only it has is restored then.
   */
  function refreshServerSubs(): void {
    const a = api;
    if (app.demo || !a || !a.subtitleStreams || freshList) return;
    a.subtitleStreams(item).then((subs) => {
      if (gone()) return;
      serverSubs = subs;
      retryRestore();
      paintChips();
    }, () => undefined);
  }

  /** Subtitles → Search online → a server result: the server downloads it, the new stream is listed and selected. */
  function serverDownload(r: OnlineSubtitle): Promise<void> {
    const a = api;
    if (!a || !a.downloadRemoteSubtitle || !a.subtitleStreams) return Promise.reject(new Error("This server can't download subtitles."));
    const before = serverSubs;
    return a.downloadRemoteSubtitle(item, r.id)
      .then(() => awaitNewServerSubtitle(before, r.language ?? r.languageCode, () => a.subtitleStreams!(item)))
      .then((found) => {
        if (!found) throw new Error(subtitleSearchText.notListedYet(serverName ?? "The server"));
        if (gone()) return;
        serverSubs = found.all;
        // one row per server stream: the new one is a [serverTracks] row, fetched and drawn when chosen
        choose(SERVER_TRACK_PREFIX + found.added.id);
        paintChips();
        notice.show(`Subtitles saved on ${serverName ?? "the server"} — ${serverTrackLabel(found.added).label}`);
      });
  }

  /** First frames: the subtitle saved for this title, else its show's language, else the one Settings ask for (core TrackPicker); [audioLang] = the audio picked. */
  function applyPrefs(audioLang: string | null): void {
    const tv = navigator.language;
    const list = choiceTracks();
    // a saved track that isn't listed yet (a stream the server lists only now) is tried again when it comes
    restorePending = !userPicked && (savedSub ? !savedSub.choice.off && restoreSubtitleOn(list, savedSub) === null : !!picked && subtitleByPickOn(list, picked) === null);
    // saved choice > the show's language > Settings ("Show subtitles automatically") > none; [auto]: never a new conversion
    // (a subtitle the server must burn in was decided before opening: burnTarget)
    const sub = userPicked ? null : pickSubtitle(list, audioLang, prefs, tv, savedSub, picked);
    if (userPicked) { /* picked before the first frames: keep it */ }
    else if (session.burned) { if (engine.tracks("text").some((t) => t.selected)) engine.selectTrack("text", null); } // burned in: already in the picture
    else if (sub === null) { if (textTracks().some((t) => t.selected)) selectText(null, true); }
    else if (!sub.selected) selectText(selectIdOf(sub.id), true);
    syncOffset();
  }

  return {
    textTracks, choose, keepForReopen, reopened, demoAdded, serverDownload, subtitleIndex, loadServerSubs, burnTarget, refreshServerSubs, restoreSaved, applyPrefs,
    drawing, cuePos, offset: () => offsetMs, setOffset, flushOffset, timing,
    /** The server subtitle shown now (drawn by the app or burned in), for a Cast hand-over; null = none. */
    serverShown: (): ServerSubtitle | null => {
      const id = srvSel !== null ? srvSel : session.burnedSubtitle;
      return id === undefined || id === null ? null : serverSubs.filter((x) => x.id === id)[0] || null;
    },
  };
}
