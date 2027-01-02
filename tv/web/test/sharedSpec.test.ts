/**
 * The behaviour contract shared with Android: every `spec/cases/<topic>.json` (replayed against
 * :core by core SharedSpecCasesTest — Android is the reference) replayed against the web port.
 * A case failing here is a web bug; a case failing on Android is a wrong case.
 */
import { CITIES, cityZones, daysAhead, knownZone, offsetText, placeLabel, searchZones, wallDate, zoneDetail, zoneOffset, zoneValue } from "../src/timeZone";
import { TIME_ZONE_PLACES } from "../src/timeZonePlaces";
import { checkDue, noticeShows, okCounts, takesFocus } from "../src/updateNotice";
import { clampOffset, findOffset, HOLD_DELAY_MS, HOLD_EVERY_MS, holdStepMs, MAX_OFFSET_MS, offsetDirection, offsetLabel, STEP_MS as TIMING_STEP_MS, timingBlocked, TIMING_TEXT, TimingHold, withOffset, type SubtitleOffset } from "../src/subtitleTiming";
import { addRecent, decodeRecent, RECENT_COPY, removeRecent } from "../src/recentServers";
import { searchLanguages } from "../src/searchLanguages";
import {
  distinctResults, parsePlexSubtitleSearch, parseRemoteSubtitles, plexSearchLanguages, rankRemoteSubtitles, remoteSearchLanguages, searchVia,
  subtitleSearchText, type OnlineSubtitle,
} from "../src/serverSubtitles";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it, vi } from "vitest";
import { jellyfinSongId, plexThemePath, themeKey } from "../src/api/themeSongs";
import { metNoCode, parseCurrent, parseGeojs, parseIpwho, parseLocation, parseMetNo, parsePlaces, parseWttr, placeRow, samePlace, WEATHER_LOCATION, weatherLocationValue, weatherSearchStatus, wttrCode, type Place, type WeatherNow } from "../src/weather";
import { CACHE_SIZE, END_FADE_MS, END_POLL_MS, FADE_IN_MS, FADE_OUT_MS, FADE_PLAYBACK_MS, HOME_DWELL_MS, HOME_VOLUME, LEAVE_GRACE_MS, SETTLE_MS, STEP_MS, TARGET_VOLUME, ThemeMusic } from "../src/themeMusic";
import { dedupe, mergeByRelease, mergeContinue, mergeInOrder, mergeRecent, mergeUpNext, ROW_LIMIT } from "../src/library";
import { rowSubtitle, type MediaInfo, type MediaItem, type MediaType, type ServerKind } from "../src/model";
import { expandFiles, fileChoice, fileLabels, fileName, nextFiles, pairEpisodes, pickFile, preferredEntry, shownEpisode, startedEntry, sameCut, seriesChoice, seriesChoiceKey, withinCap } from "../src/playableFiles";
import { finished, plexState, resumable, seekStepMs, seekSpeed, sleepEndLeft, sleepExpired, sleepVolume, startDecision, stopState, tapStepMs, TapStreak, versionScore } from "../src/policies";
import { GLIDE_MS, JUMP_MS, SeekGlide, WINDOW_MS } from "../src/seekGlide";
import type { ResumeMode } from "../src/prefs";
import { STILL_CLOSE_MS, stillWatchingNext } from "../src/stillWatching";
import { carrySpeed, mediaMs, SPEEDS, speedLabel, speedRowLabel, speedStep, wallMs } from "../src/playbackSpeed";
import { qualityChip, qualityRefused, qualityRows, qualityState } from "../src/playerQuality";
import { buttonVisible, upNextAt } from "../src/skip";
import { externalIds, jellyfinProviderIds, plexGuidIds } from "../src/providerIds";
import { collectionNameKey, idsMatch, mergeTitles, nameKey, normalizeTitle, sameEpisodes, sameName, sameOnServer, sameShows, sameTitle, sameWithinServer, titleYearKey } from "../src/titleIdentity";
import { fitLogo, jellyfinLogo, pickLogo, plexLogo } from "../src/titleLogo";
import { audioPick, languageKey, subtitlePick } from "../src/showLanguage";
import { initialSubtitleTrack, isImageCodec, pickAudioTrack, pickSubtitleTrack, type SubtitleMode } from "../src/trackPicker";
import { parseMatchQuery, prefillQuery, type MatchCandidate } from "../src/api/match";
import { parsePlexMatches } from "../src/api/plexMatch";
import { parseRemoteSearch } from "../src/api/jellyfinMatch";
import { matchLead, matchSummary, matchTargets, pickCandidate, planMatch, type PlanStep } from "../src/matchPlan";
import { serverMarksVisible } from "../src/serverMarks";
import { castDecision } from "../src/castPlan";
import { BATCH, ScreensaverDeck, slideOf } from "../src/screensaverDeck";
import { scoreText, timeLeftText } from "../src/titleMeta";
import { CHECK_TIMEOUT_MS, failed, HOME_CALL_TIMEOUT_MS, isServerOffline, offlineKinds, onlineItems, PROBE_EVERY_MS, PROBE_TIMEOUT_MS, reachable, resetOffline } from "../src/serverOffline";
import { HttpError, isPrivateHost, NetworkError } from "../src/http";
import { classify, forceSignedOut, isSignedOut, observe, RECHECK_EVERY_MS, RECHECK_TIMEOUT_MS, resetAuth, signedIn } from "../src/serverAuth";
import { shelfNextSeasonNeed, shelfOrder, shelfSeasonLabels, shelfSeasonStart, SHELF_MAX_CARDS } from "../src/episodeShelf";
import { airOf, episodeCells, selectMissing, withMissingSeasons, type MissingEpisode } from "../src/missingEpisodes";
import { initialTab, playTarget, seasonLabel, seasonTabs, showTabs } from "../src/seasonTabs";
import { buildSimilar, SIMILAR_LIMIT } from "../src/similar";
import { buildProfiles, needsPin } from "../src/profiles";
import { profileKey } from "../src/profileScope";
import { buildExtras, EXTRAS_LIMIT, EXTRA_KINDS, extraLabel, extraLength, extraLine, extraTitle, jellyfinExtraKind, plexExtraKind, type Extra } from "../src/extras";
import { FavoritesBook, failureMessage, plexRatingKey, targets } from "../src/favorites";
import { mergeNextEpisodes } from "../src/homeRows";
import { AHEAD, IDLE_MS, loadDone, nextRow, TV_VISIBLE, type WindowRow } from "../src/homeLoadWindow";
import { APPROVE_COPY, approveHint, approveMessage, classifyApprove, normalizeApproveCode, type ApproveOutcome } from "../src/quickConnectApproval";
import { filesNote, copyLabel, deleteAccess, deleteMessage, deleteName, deleteReason, deleteSummary, deleteTotal, jellyfinDeleteAccess, mayOfferDelete, planDelete, plexAllowsDeletion, withoutDeleted, type DeleteAccess, type DeleteCopy } from "../src/deletePlan";
import { filterChipValue, filterEmptyText, filterNote, filterSections, filterWords, jellyfinFilterParams, letterStart, matchesFilters, pickFilter, plexFilterParams, ratingsFor } from "../src/libraryFilters";
import { countLabel, LibraryPager, listStream } from "../src/browse";

/* eslint-disable @typescript-eslint/no-explicit-any */
type J = any;

const DIR = join(process.cwd(), "..", "..", "spec", "cases");
const load = (topic: string): J => JSON.parse(readFileSync(join(DIR, `${topic}.json`), "utf8"));
const TOPICS = ["cast-stream", "cleartext-hosts", "delete", "episode-shelf", "extras", "favorites", "home-load-window", "home-rows", "kids", "library-filters", "live-guide", "live-tuner", "mini-player", "missing-episodes", "music-contrast", "music-failures", "music-folders", "music-lyrics", "music-merge", "music-queue", "music-saved", "music-songs", "nav-sound", "now-row", "phone-swipes", "playable-files", "playback-speed", "player-quality", "profiles", "progress-sync", "provider-ids", "quick-connect-approve", "recent-servers", "requests", "resume", "screensaver", "season-tabs", "seek-glide", "seek-ramp", "server-auth", "server-marks", "server-offline", "show-language", "similar", "sleep-timer", "still-watching", "subtitle-search", "subtitle-timing", "tap-seek", "theme-music", "time-zone", "title-identity", "title-logo", "title-meta", "title-normalisation", "tracks", "update-notice", "version-ranking", "watch-together", "weather"];
/**
 * Topics whose cases may not have landed yet (Android writes them first): replayed once the file
 * is there. `LP_SPEC_<TOPIC>=<path>` replays a copy from elsewhere meanwhile (e.g. one taken from
 * the Android branch with `git show <branch>:spec/cases/identify.json`).
 */
const PENDING = ["identify"];
const pendingFile = (topic: string): string => process.env[`LP_SPEC_${topic.toUpperCase()}`] || join(DIR, `${topic}.json`);
const has = (topic: string): boolean => existsSync(pendingFile(topic));

/** A case item → the web model (key "<kind>:<serverId>:<ref>"; id = ref). */
function item(o: J): MediaItem {
  const [kind, serverId] = String(o.server).split(":") as [ServerKind, string];
  const it: MediaItem = {
    key: `${kind}:${serverId}:${o.ref}`, kind, serverId, serverName: serverId, id: o.ref,
    type: (o.type ?? "movie") as MediaType, title: o.title ?? "", providerIds: { ...(o.ids ?? {}) },
  };
  if (o.year != null) it.year = o.year;
  if (o.resumeMs != null) it.positionMs = o.resumeMs;
  if (o.played) it.played = true;
  if (o.lastPlayedAt != null) it.lastPlayedAt = o.lastPlayedAt;
  if (o.addedAt != null) it.addedAt = o.addedAt;
  if (o.releaseDate != null) it.releaseDate = o.releaseDate;
  if (o.seriesTitle != null) it.seriesTitle = o.seriesTitle;
  if (o.season != null) it.season = o.season;
  if (o.episode != null) it.episode = o.episode;
  if (o.episodeEnd != null) it.episodeEnd = o.episodeEnd;
  if (o.durationMs != null) it.durationMs = o.durationMs;
  if (o.seriesRef != null) it.seriesId = o.seriesRef;
  if (o.seasonRef != null) it.seasonId = o.seasonRef;
  if (o.version != null) it.media = { ...o.version };
  if (o.plexGuid != null) it.plexGuid = o.plexGuid;
  if (o.sortTitle != null) it.sortTitle = o.sortTitle;
  if (o.unwatched != null) it.unwatched = o.unwatched;
  if (o.started) it.started = true;
  if (o.rating != null) it.rating = o.rating;
  return it;
}
const items = (a: J[]): MediaItem[] => a.map(item);
const perServer = (a: J[][]): MediaItem[][] => a.map(items);
/** Cards as [primary, other versions…] by ref. */
const groups = (cards: MediaItem[]): string[][] => cards.map((c) => (c.versions ?? [c]).map((v) => v.id));
const limitOf = (k: J): number => k.limit ?? ROW_LIMIT;
/** An upNext case (home-rows, title-normalisation) replayed: perServer, optional inProgressPerServer. */
const upNextOf = (k: J): MediaItem[] => mergeUpNext(perServer(k.perServer), perServer(k.inProgressPerServer ?? []), limitOf(k));

/** [slides] slides with every ask answered by a random pick: each library's titles against an equal share, the smallest gap. Seeded. */
function drawMany(libraries: J, slides: number, overlap: boolean): { share: Record<string, number>; minGap: number; distinct: number; titles: number } {
  let seed = 7;
  const random = (): number => { seed = (seed * 48271) % 2147483647; return seed / 2147483647; };
  const deck = new ScreensaverDeck(random);
  const keys = Object.keys(libraries);
  deck.libraries(keys);
  const lasts: Record<string, number> = {}, counts: Record<string, number> = {};
  const refOf = (key: string, n: number): string => (overlap ? String((libraries[key].from ?? 0) + n) : `${key}-${n}`);
  let minGap = Infinity;
  for (let i = 0; i < slides; i++) {
    for (const key of deck.needs()) {
      const total = libraries[key].total, all = Array.from({ length: total }, (_, n) => n);
      for (let a = 0; a < Math.min(BATCH, total); a++) { const b = a + Math.floor(random() * (total - a)); const t = all[a]; all[a] = all[b]; all[b] = t; }
      const batch = all.slice(0, BATCH).map((n) => ({ ...item({ ref: refOf(key, n), server: keys.indexOf(key) ? "jellyfin:j" : "plex:p", title: `T ${refOf(key, n)}`, year: 2000, ids: overlap ? { imdb: `tt${refOf(key, n)}` } : {} }), backdrop: "b" }));
      deck.add(key, batch, batch.length, total);
    }
    const id = deck.next()!.item.id;
    if (lasts[id] !== undefined) minGap = Math.min(minGap, i - lasts[id] - 1);
    lasts[id] = i;
    counts[id] = (counts[id] ?? 0) + 1;
  }
  const refs = (k: string): string[] => Array.from({ length: libraries[k].total }, (_, n) => refOf(k, n));
  const titles = new Set(([] as string[]).concat(...keys.map(refs))).size;
  const share: Record<string, number> = {};
  for (const k of keys) share[k] = (refs(k).reduce((n, r) => n + (counts[r] ?? 0), 0) / libraries[k].total) / (slides / titles);
  return { share, minGap, distinct: Object.keys(lasts).length, titles };
}

describe("shared spec cases (spec/cases, Android is the reference)", () => {
  it("every topic has a runner", () => {
    expect(readdirSync(DIR).filter((f) => f.endsWith(".json")).map((f) => f.replace(/\.json$/, "")).filter((t) => PENDING.indexOf(t) < 0).sort()).toEqual(TOPICS);
  });

  describe("library-filters", () => {
    const c = load("library-filters");
    for (const k of c.matches) it(`matches: ${k.name}`, () => { expect(matchesFilters(k.filters, item({ ref: "x", server: "plex:p", title: "T", ...k.item }))).toBe(k.matches); });
    for (const k of c.merged) it(`merged: ${k.name}`, async () => {
      const streams = k.streams.map((s: J[], i: number) => listStream(`s${i}`, items(s).filter((x) => matchesFilters(k.filters, x))));
      const pager = new LibraryPager(streams, () => 0, 60, 1000, () => Promise.resolve(items(k.watched)));
      expect(groups(await pager.loadMore())).toEqual(k.expect);
    });
    it("params", () => {
      for (const k of c.params) {
        expect(plexFilterParams(k.filters, k.shows)).toEqual(k.plex);
        expect(jellyfinFilterParams(k.filters, k.shows, false)).toEqual(k.jellyfin);
        expect(jellyfinFilterParams(k.filters, k.shows, true)).toEqual(k.emby);
      }
    });
    it("ratings", () => { for (const k of c.ratings) expect(ratingsFor({ maxAge: k.maxAge }, k.labels)).toEqual(k.expect); });
    it("notes", () => { for (const k of c.notes) expect(filterNote(k.filters, k.shows, k.servers)).toBe(k.expect); });
    it("texts", () => {
      for (const k of c.texts) {
        expect(filterChipValue(k.filters)).toBe(k.chip);
        expect(countLabel(k.count, k.exhausted, k.genre, k.noun, filterWords(k.filters).concat(k.letter ? [`from ${k.letter}`] : []))).toBe(k.label);
        expect(filterEmptyText(k.noun, k.genre, k.filters, k.letter)).toBe(k.empty);
      }
    });
    const lean = (f: J): J => JSON.parse(JSON.stringify(f, (_, v) => (v === false ? undefined : v)));
    for (const k of c.picks) it(`pick: ${k.name}`, () => { expect(lean(pickFilter(k.from, k.id))).toEqual(k.expect); });
    it("sections", () => {
      for (const k of c.sections) {
        const s = filterSections(k.filters, k.thisYear);
        const labels = (i: number) => s[i].options.map((o) => o.label);
        expect(s.map((x) => x.title)).toEqual(k.titles);
        expect(labels(2)).toEqual(k.year);
        if (k.years) expect(labels(3)).toEqual(k.years);
      }
    });
    for (const k of c.letters) it(`letter: ${k.name}`, async () => {
      const titles: string[] = k.titles ?? Array.from({ length: k.generate }, (_, n) => String.fromCharCode(65 + Math.floor((n * 26) / k.generate)) + n);
      const all = titles.map((title, n) => item({ ref: `${n}`, server: "plex:p", title }));
      let calls = 0;
      expect(await letterStart(k.letter, (start, size) => { calls++; return Promise.resolve({ items: all.slice(start, start + size), total: all.length }); })).toBe(k.start);
      expect(calls).toBeLessThan(20);
    });
  });

  describe("screensaver", () => {
    const c = load("screensaver");
    const backdropped = (o: J): MediaItem => ({ ...item(o), backdrop: o.art === false ? undefined : `b:${o.ref}` });
    for (const k of c.deck) it(`deck: ${k.name}`, () => {
      let n = 0;
      const deck = new ScreensaverDeck(() => k.random[n++ % k.random.length]);
      k.steps.forEach((s: J, i: number) => {
        const at = `step ${i + 1}`;
        if (s.libraries) deck.libraries(s.libraries);
        else if (s.add) deck.add(s.add, s.items.map(backdropped), s.scanned ?? s.items.length, s.total ?? s.items.length);
        else if (s.failed) deck.failed(s.failed);
        else if (s.refresh) deck.refresh();
        else if (s.shown) deck.noteShown(slideOf(backdropped(s.shown))!);
        else if (s.needs) expect([at, deck.needs()]).toEqual([at, s.needs]);
        else expect([at, deck.next()?.item.id ?? null]).toEqual([at, s.next]);
      });
    });
    for (const k of c.draws) it(`draws: ${k.name}`, () => {
      const r = drawMany(k.libraries, k.slides, !!k.overlap);
      for (const lib of Object.keys(k.libraries)) expect(Math.abs(r.share[lib] - 1), `${lib}: ${r.share[lib]} of an equal share`).toBeLessThan(k.tolerance);
      expect(r.minGap).toBeGreaterThanOrEqual(k.minGap);
      expect(r.distinct).toBe(r.titles);
    });
  });

  describe("title-identity", () => {
    const c = load("title-identity");
    for (const k of c.same) it(`same: ${k.name}`, () => {
      const a = item(k.a), b = item(k.b);
      expect([sameTitle(a, b), sameTitle(b, a)]).toEqual([k.expect, k.expect]);
    });
    for (const k of c.group) {
      it(`group (Home / Search): ${k.name}`, () => {
        expect(groups(mergeTitles(items(k.items)))).toEqual(k.expect);
        expect(groups(dedupe(items(k.items)))).toEqual(k.expect);
      });
      it(`group (Browse pager): ${k.name}`, async () => {
        const pager = new LibraryPager([listStream("all", items(k.items))], () => 0);
        expect(groups(await pager.loadMore(100))).toEqual(k.expect);
      });
    }
    const both = (section: string, f: (a: MediaItem, b: MediaItem) => boolean) => {
      for (const k of c[section]) it(`${section}: ${k.name}`, () => {
        const a = item(k.a), b = item(k.b);
        expect([f(a, b), f(b, a)]).toEqual([k.expect, k.expect]);
      });
    };
    both("idsMatch", idsMatch);
    both("sameWithinServer", sameWithinServer);
    both("sameOnServer", sameOnServer);
    for (const k of c.sameName) it(`sameName: ${k.name}`, () => expect([sameName(k.a, k.b), sameName(k.b, k.a)]).toEqual([k.expect, k.expect]));
    for (const k of c.nameKey) it(`nameKey: ${k.input}`, () => expect(nameKey(k.input)).toBe(k.expect));
    for (const k of c.collectionNameKey) it(`collectionNameKey: ${k.input}`, () => expect(collectionNameKey(k.input)).toBe(k.expect));
    const refs = (l: MediaItem[]) => l.map((x) => x.id);
    for (const k of c.sameShows) it(`sameShows: ${k.name}`, () => expect(refs(sameShows(items(k.candidates), k.series ? item(k.series) : null))).toEqual(k.expect));
    for (const k of c.sameEpisodes) it(`sameEpisodes: ${k.name}`, () => expect(refs(sameEpisodes(items(k.found), item(k.episode)))).toEqual(k.expect));
  });

  describe("title-normalisation", () => {
    const c = load("title-normalisation");
    for (const k of c.normalize) it(`normalize ${JSON.stringify(k.input)}`, () => expect(normalizeTitle(k.input)).toBe(k.expect));
    for (const k of c.titleYearKey) it(`titleYearKey ${k.item.title}`, () => expect(titleYearKey(item(k.item))).toBe(k.expect));
    for (const k of c.upNext) it(`upNext: ${k.name}`, () => expect(groups(upNextOf(k))).toEqual(k.expect));
  });

  describe("theme-music", () => {
    const c = load("theme-music");
    it("constants", () => expect({ TARGET_VOLUME, HOME_VOLUME, SETTLE_MS, HOME_DWELL_MS, FADE_IN_MS, FADE_OUT_MS, FADE_PLAYBACK_MS, END_FADE_MS, END_POLL_MS, LEAVE_GRACE_MS, STEP_MS, CACHE_SIZE }).toEqual(c.constants));
    for (const k of c.key) it(`key: ${k.name}`, () => expect(themeKey(item(k.item))).toBe(k.expect));
    for (const k of c.plexThemePath) it(`plexThemePath: ${k.name}`, () => expect(plexThemePath(k.input)).toBe(k.expect));
    for (const k of c.jellyfinSongId) it(`jellyfinSongId: ${k.name}`, () => expect(jellyfinSongId(k.input)).toBe(k.expect));
    for (const sc of c.scenarios) it(`scenario: ${sc.name}`, async () => {
      vi.useFakeTimers();
      try {
        const started: string[] = [];
        let startedAt = 0;
        const audio = {
          volume: 1, loop: true, preload: "", attrs: {} as Record<string, string>,
          // the song's length (sc.lengthMs, else unknown) and position, on the fake clock
          get duration(): number { return sc.lengthMs != null ? sc.lengthMs / 1000 : NaN; },
          get currentTime(): number { return (Date.now() - startedAt) / 1000; },
          set src(v: string) { this.attrs.src = v; }, get src(): string { return this.attrs.src ?? ""; },
          getAttribute(k: string): string | null { return k in this.attrs ? this.attrs[k] : null; },
          removeAttribute(k: string): void { delete this.attrs[k]; },
          play(): Promise<void> { started.push(this.attrs.src); startedAt = Date.now(); return Promise.resolve(); },
          pause(): void { /* */ }, load(): void { /* */ }, addEventListener(): void { /* */ },
        };
        let lookups = 0;
        const m = new ThemeMusic({
          resolve: (i: MediaItem) => { lookups++; return Promise.resolve(sc.themes[i.id] ?? null); },
          audio: () => audio as unknown as HTMLAudioElement,
        });
        m.gesture(); // the browser's autoplay rule: a key came first (as on a TV)
        const items: Record<string, MediaItem> = {};
        for (const n of Object.keys(sc.items)) items[n] = item({ ...sc.items[n], server: "plex:p" });
        for (const [n, st] of (sc.steps as J[]).entries()) {
          if (st.want) m.want(items[st.want], st.delayMs ?? SETTLE_MS, st.volume ?? TARGET_VOLUME);
          if (st.leave) m.leave(items[st.leave]);
          if ("stopForPlayback" in st) m.stopForPlayback(!!st.stopForPlayback);
          if (st.unblock) m.unblock();
          if (st.wait) await vi.advanceTimersByTimeAsync(st.wait);
          const e = st.expect;
          if (!e) continue;
          const at = `step ${n}`;
          const s = m.state;
          if (e.started) expect(started, at).toEqual(e.started);
          if (e.playing != null) expect(s.playing, at).toBe(e.playing);
          if (e.lookups != null) expect(lookups, at).toBe(e.lookups);
          if (s.playing) {
            if (e.volume != null) expect(Math.abs(s.volume - e.volume), at).toBeLessThan(1e-3);
            if (e.volumeBelow != null) expect(s.volume, at).toBeLessThan(e.volumeBelow);
            if (e.volumeAbove != null) expect(s.volume, at).toBeGreaterThan(e.volumeAbove);
          }
        }
      } finally { vi.useRealTimers(); }
    });
  });

  describe("weather", () => {
    const c = load("weather");
    // the spec's place shape: every key present, missing text = null
    const place = (p: Place | null) => (p ? { lat: p.lat, lon: p.lon, city: p.city ?? null, country: p.country ?? null, countryCode: p.countryCode ?? null } : null);
    const now = (w: WeatherNow | null) => (w ? { sky: w.sky, temp: w.temp, isDay: w.isDay, condition: w.condition } : null);
    for (const k of c.location) it(`location: ${k.name}`, () => {
      const parse = k.provider === "ipapi" ? parseLocation : k.provider === "ipwho" ? parseIpwho : parseGeojs;
      expect(place(parse(k.input))).toEqual(k.expect);
    });
    for (const k of c.places) it(`places: ${k.name}`, () => expect(parsePlaces(k.input).map(place)).toEqual(k.expect));
    for (const k of c.current) it(`current: ${k.name}`, () => {
      const parse = k.provider === "open-meteo" ? parseCurrent : k.provider === "met-no" ? parseMetNo : parseWttr;
      expect(now(parse(k.input, !!k.fahrenheit))).toEqual(k.expect);
    });
    for (const [sym, code] of c.metNoCode) it(`metNoCode ${sym}`, () => expect(metNoCode(sym)).toBe(code));
    for (const [wwo, code] of c.wttrCode) it(`wttrCode ${wwo}`, () => expect(wttrCode(wwo)).toBe(code));
    // Settings → Weather location (core WeatherLocationCopy)
    const ui = c.locationUi;
    const placeOf = (o: J): Place | null => (o ? { lat: o.lat, lon: o.lon, city: o.city ?? undefined, country: o.country ?? undefined, countryCode: o.countryCode ?? undefined } : null);
    it("locationUi: texts", () => expect(WEATHER_LOCATION).toEqual(ui.texts));
    for (const k of ui.value) it(`locationUi value: ${k.name}`, () => expect(weatherLocationValue(placeOf(k.saved))).toBe(k.expect));
    for (const k of ui.status) it(`locationUi status: ${k.name}`, () => expect(weatherSearchStatus(k.query, k.results)).toBe(k.expect));
    for (const k of ui.row) it(`locationUi row: ${k.name}`, () => expect(placeRow(placeOf(k.place) as Place)).toEqual(k.expect));
    for (const k of ui.same) it(`locationUi same: ${k.name}`, () => expect(samePlace(placeOf(k.a), placeOf(k.b))).toBe(k.expect));
  });

  describe("title-logo", () => {
    const c = load("title-logo");
    for (const k of c.jellyfin) it(`jellyfin: ${k.name}`, () => expect(jellyfinLogo(k.input)).toEqual(k.expect));
    for (const k of c.plex) it(`plex: ${k.name}`, () => expect(plexLogo(k.input)).toEqual(k.expect));
    for (const k of c.pick) it(`pick: ${k.name}`, () => {
      const versions = (k.versions as J[]).map((v, i) => ({ logo: v.hasLogo ? `/logo/${i}` : undefined }));
      const picked = pickLogo(versions);
      expect(picked === null ? null : versions.indexOf(picked)).toBe(k.expect);
    });
    for (const k of c.fit) it(`fit: ${k.name}`, () => expect(fitLogo(k.image[0], k.image[1], k.box[0], k.box[1])).toEqual(k.expect));
  });

  describe("provider-ids", () => {
    const c = load("provider-ids");
    for (const k of c.of) it(`of: ${k.name}`, () => expect(externalIds(k.input.imdb, k.input.tmdb, k.input.tvdb)).toEqual(k.expect));
    for (const k of c.plexGuids) it(`plex: ${k.name}`, () => expect(plexGuidIds(k.input)).toEqual(k.expect));
    for (const k of c.jellyfin) it(`jellyfin: ${k.name}`, () => expect(jellyfinProviderIds(k.input)).toEqual(k.expect));
  });

  describe("resume", () => {
    const c = load("resume");
    for (const k of c.resumable) it(`resumable ${k.savedMs} of ${k.durationMs}`, () => expect(resumable(k.savedMs, k.durationMs)).toBe(k.expect));
    for (const k of c.start) it(`start: ${k.name}`, () => expect(startDecision(k.requestedMs, k.savedMs, k.durationMs, k.mode as ResumeMode)).toEqual(k.expect));
    for (const k of c.record) it(`record ${k.positionMs} of ${k.durationMs}${k.ended ? " (ended)" : ""}`, () => expect(stopState(k.positionMs, k.durationMs, k.ended)).toEqual(k.expect));
  });

  describe("quick-connect-approve", () => {
    const c = load("quick-connect-approve");
    for (const k of c.normalize) it(`normalize: ${k.name}`, () => expect(normalizeApproveCode(k.raw)).toBe(k.expect));
    for (const k of c.classify) it(`classify: ${k.name}`, () => expect(classifyApprove(k.status, k.body ?? "", k.enabled ?? null)).toBe(k.expect));
    for (const k of c.messages) it(`messages: ${k.outcome}`, () => expect(approveMessage(k.outcome as ApproveOutcome, k.status ?? null)).toBe(k.expect));
    for (const k of c.hint) it(`hint: ${k.name}`, () => expect(approveHint(k.user)).toBe(k.expect));
    it("copy", () => expect({ ...APPROVE_COPY }).toEqual(c.copy));
  });

  describe("recent-servers", () => {
    const c = load("recent-servers");
    for (const k of c.add) it(`add: ${k.name}`, () => expect(addRecent(k.start, k.server)).toEqual(k.expect));
    for (const k of c.remove) it(`remove: ${k.name}`, () => expect(removeRecent(k.start, k.kind, k.url)).toEqual(k.expect));
    for (const k of c.decode) it(`decode: ${k.name}`, () => expect(decodeRecent(k.text)).toEqual(k.expect));
    it("copy", () => expect({ ...RECENT_COPY }).toEqual(c.copy));
  });

  describe("cast-stream", () => {
    const c = load("cast-stream");
    for (const k of c.decide) it(`decide: ${k.name}`, () => expect(castDecision({
      server: k.server, container: k.container, video: k.video, width: k.width, height: k.height, tenBit: !!k.tenBit, hdr: !!k.hdr, audio: k.audio, subtitle: k.subtitle,
    })).toEqual(k.expect));
  });

  describe("progress-sync", () => {
    const c = load("progress-sync");
    for (const k of c.plexState) it(`plexState ${k.event} paused=${k.paused} buffering=${k.buffering}`, () => expect(plexState(k.event, k.paused, k.buffering)).toBe(k.expect));
    for (const k of c.finished) it(`finished ${k.positionMs} of ${k.durationMs}`, () => expect(finished(k.positionMs, k.durationMs)).toBe(k.expect));
  });

  describe("tracks", () => {
    const c = load("tracks");
    for (const k of c.audio) it(`audio: ${k.name}`, () => {
      const picked = pickAudioTrack(k.tracks as J[], k.prefs.playDefaultTrack, k.prefs.languages, k.deviceLanguage);
      expect(picked === null ? null : k.tracks.indexOf(picked)).toBe(k.expect);
    });
    for (const k of c.subtitle) it(`subtitle: ${k.name}`, () => {
      const tracks = (k.tracks as J[]).map((t) => ({ ...t, isImage: isImageCodec(t.codec) }));
      const picked = pickSubtitleTrack(tracks, k.audioLanguage, k.prefs.mode as SubtitleMode, k.prefs.languages, k.deviceLanguage);
      expect(picked === null ? null : tracks.indexOf(picked)).toBe(k.expect);
    });
    // the subtitle a title opens with: the saved per-title choice > the mode > none
    for (const k of c.initial) it(`initial: ${k.name}`, () => {
      const tracks = (k.tracks as J[]).map((t, i) => ({ ...t, id: String(i), isImage: isImageCodec(t.codec) }));
      const picked = initialSubtitleTrack(tracks, k.audioLanguage, k.prefs.mode as SubtitleMode, k.prefs.languages, k.deviceLanguage, k.saved);
      expect(picked === null ? null : tracks.indexOf(picked)).toBe(k.expect);
    });
  });

  describe("show-language", () => {
    const c = load("show-language");
    for (const k of c.key) it(`key: ${k.name}`, () => { expect(languageKey(item(k.item))).toBe(k.expect); });
    for (const k of c.remember) it(`remember: ${k.name}`, () => {
      expect(JSON.parse(JSON.stringify(k.kind === "audio" ? audioPick(k.track) : subtitlePick(k.track)))).toEqual(k.expect);
    });
    for (const k of c.audio) it(`audio: ${k.name}`, () => {
      const t = pickAudioTrack(k.tracks as J[], k.playDefaultTrack, k.languages, k.deviceLanguage, k.pick);
      expect(t === null ? null : k.tracks.indexOf(t)).toBe(k.expect);
    });
    for (const k of c.subtitle) it(`subtitle: ${k.name}`, () => {
      const tracks = (k.tracks as J[]).map((t, i) => ({ ...t, id: String(i), isImage: isImageCodec(t.codec) }));
      const t = initialSubtitleTrack(tracks, k.audioLanguage, k.mode as SubtitleMode, k.languages, k.deviceLanguage, k.saved, k.pick);
      expect(t === null ? null : tracks.indexOf(t)).toBe(k.expect);
    });
  });

  describe("playable-files", () => {
    const c = load("playable-files");
    const entry = (o: J): MediaItem => {
      const files = (o.files as J[] | undefined)?.map((m) => ({ mediaSourceId: m.id, media: m as MediaInfo }));
      return { ...item(o), media: files?.[0]?.media, files: files && files.length > 1 ? files : undefined };
    };
    const entries = (k: J) => expandFiles((k.items as J[]).map(entry));
    const refs = (l: MediaItem[]) => l.map((e) => e.id + (e.fileId !== undefined ? `#${e.fileId}` : ""));
    for (const k of c.expand) it(`expand: ${k.name}`, () => {
      expect(refs(entries(k))).toEqual(k.expect);
      expect(refs(expandFiles(entries(k)))).toEqual(k.expect);
    });
    for (const k of c.labels) it(`labels: ${k.name}`, () => expect(fileLabels(entries(k)).map((l) => [l.title, l.sub])).toEqual(k.expect));
    for (const k of c.names) it(`names: ${k.file.name}`, () => {
      const e = { ...item({ ref: "r", server: "jellyfin:j", title: k.title, seriesTitle: k.series, type: k.series ? "episode" : "movie" }), media: k.file as MediaInfo };
      expect(fileName(e)).toBe(k.expect);
    });
    for (const k of c.pick) it(`pick: ${k.name}`, () => {
      const caps = { maxKbps: k.caps?.maxKbps ?? null, maxHeight: k.caps?.maxHeight ?? null };
      expect(pickFile(entries(k), k.own, k.series, (e) => withinCap(e.media, caps),
        (e) => preferredEntry(e, k.prefer ?? "best", (k.offline ?? []).indexOf(`${e.kind}:${e.serverId}`) < 0))).toBe(k.expect);
    });
    for (const k of c.shown) it(`shown: ${k.name}`, () => {
      const e = shownEpisode(items(k.group));
      expect({ ref: e.id, played: !!e.played, resumeMs: e.positionMs ?? 0 }).toEqual(k.expect);
    });
    for (const k of c.choice) it(`choice: ${k.name}`, () => {
      const e = entries(k)[k.at];
      expect(fileChoice(e)).toBe(k.expect);
      if (k.series) expect(seriesChoice(e)).toBe(k.series);
      expect(seriesChoiceKey(e)).toBe(k.seriesKey ?? null);
    });
    for (const k of c.pair) it(`pair: ${k.name}`, () => expect(pairEpisodes((k.lists as J[][]).map((l) => l.map(entry))).map(refs)).toEqual(k.expect));
    for (const k of c.next) it(`next: ${k.name}`, () => expect(refs(nextFiles(entry(k.current), k.own.map(entry), k.others.map(entry)))).toEqual(k.expect));
    for (const k of c.started) it(`started: ${k.name}`, () => expect(startedEntry(items(k.group))?.id ?? null).toBe(k.expect));
    for (const k of c.sameCut) it(`sameCut: ${k.a} ${k.b}`, () => expect(sameCut(k.a ?? undefined, k.b ?? undefined)).toBe(k.expect));
  });

  describe("version-ranking", () => {
    const c = load("version-ranking");
    for (const k of c.score) it(`score ${JSON.stringify(k.version)}`, () => expect(versionScore(k.version as MediaInfo | null)).toBe(k.expect));
    for (const k of c.pick) it(`pick: ${k.name}`, () => {
      const copies = (k.versions as J[]).map((v, i) => ({ ...item({ ref: `v${i}`, server: v.server, title: "T" }), media: v.version ?? undefined }));
      expect(pickFile(copies, k.remembered)).toBe(k.expect);
    });
  });

  describe("episode-shelf", () => {
    const c = load("episode-shelf");
    for (const k of c.order) it(`order: ${k.name}`, () => {
      const row = shelfOrder(items(k.episodes), item(k.current), k.limit ?? SHELF_MAX_CARDS);
      const cards = row.cards;
      expect(cards.map((x) => x.id)).toEqual(k.expect);
      expect(row.playing).toBe(k.playing);
      expect(shelfSeasonLabels(cards)).toEqual(k.labels);
    });
    for (const k of c.seasonStart) it(`seasonStart: ${k.name}`, () => expect(shelfSeasonStart(item(k.current))).toBe(k.expect));
    for (const k of c.nextSeasonNeed) it(`nextSeasonNeed: ${k.name}`, () => {
      expect(shelfNextSeasonNeed(items(k.season), item(k.current), k.limit ?? SHELF_MAX_CARDS)).toBe(k.expect);
    });
  });

  describe("season-tabs", () => {
    const c = load("season-tabs");
    for (const k of c.tabs) it(`tabs: ${k.name}`, () => {
      const tabs = seasonTabs(items(k.children));
      expect(tabs.map((t) => t.id)).toEqual(k.expect);
      expect(tabs.map((t) => t.label)).toEqual(k.labels);
      expect(initialTab(tabs, item(k.item))).toBe(k.initial);
      expect(showTabs(tabs)).toBe(k.show);
    });
    for (const k of c.playTarget) it(`playTarget: ${k.name}`, () => {
      const t = playTarget(items(k.episodes));
      expect(t ? t.id : null).toBe(k.expect);
    });
  });

  describe("missing-episodes", () => {
    const c = load("missing-episodes");
    const missing = (a: J[]): MissingEpisode[] => a.map((o) => {
      const [kind, serverId] = String(o.server).split(":") as [ServerKind, string];
      return { key: `missing:${o.server}:${o.ref}`, kind, serverId, id: o.ref, title: o.ref, season: o.season, episode: o.episode, episodeEnd: o.end };
    });
    const tab = (n: number) => ({ id: `s${n}`, number: n, label: seasonLabel(n), unwatched: true });
    for (const k of c.select) it(`select: ${k.name}`, () => expect(selectMissing(missing(k.candidates), items(k.present), k.season).map((m) => m.id)).toEqual(k.expect));
    for (const k of c.row) it(`row: ${k.name}`, () => expect(episodeCells(items(k.real), missing(k.missing)).map((x) => (x.missing ?? x.real).id)).toEqual(k.expect));
    for (const k of c.air) it(`air: ${k.name}`, () => expect(airOf(k.premiere, k.nowMs, () => k.offsetMin)).toEqual(k.expect));
    for (const k of c.tabs) it(`tabs: ${k.name}`, () => {
      const out = withMissingSeasons(k.tabs.map(tab), k.missing.map(tab));
      expect(out.map((t) => t.label)).toEqual(k.expect);
      expect(out.filter((t) => t.unwatched).map((t) => t.number)).toEqual(out.map((t) => t.number).filter((n) => k.tabs.indexOf(n) >= 0));
    });
  });

  describe("seek-ramp", () => {
    const c = load("seek-ramp");
    for (const k of c.step) it(`step ${k.baseMs} held ${k.heldMs} of ${k.durationMs}`, () => expect(seekStepMs(k.baseMs, k.heldMs, k.durationMs)).toBe(k.expect));
    for (const k of c.speed) it(`speed ${k.baseMs} held ${k.heldMs} of ${k.durationMs}`, () => expect(Math.round(seekSpeed(k.baseMs, k.heldMs, k.durationMs) * 1000)).toBe(k.expectMsPerSec));
  });

  describe("subtitle-timing", () => {
    const c = load("subtitle-timing");
    it("constants", () => expect({ stepMs: TIMING_STEP_MS, maxMs: MAX_OFFSET_MS, holdEveryMs: HOLD_EVERY_MS, holdDelayMs: HOLD_DELAY_MS }).toEqual(c.constants));
    it("text", () => expect({ row: TIMING_TEXT.row, title: TIMING_TEXT.title, reset: TIMING_TEXT.reset }).toEqual(c.text));
    for (const k of c.label) it(`label ${k.ms}`, () => { expect(offsetLabel(k.ms)).toBe(k.expect); expect(offsetDirection(k.ms)).toBe(k.direction); });
    for (const k of c.clamp) it(`clamp ${k.ms}`, () => expect(clampOffset(k.ms)).toBe(k.expect));
    for (const k of c.holdStep) it(`hold step ${k.nth}`, () => expect(holdStepMs(k.nth)).toBe(k.expect));
    for (const k of c.hold) it(`hold: ${k.name}`, () => {
      const hold = new TimingHold();
      expect(k.keys.map((p: [boolean, number]) => hold.step(p[0], p[1]))).toEqual(k.expect);
    });
    for (const k of c.blocked) it(`blocked: ${k.name}`, () => expect(timingBlocked(k.burned, k.codec, k.supported)).toBe(k.expect));
    for (const k of c.offsets) it(`offsets: ${k.name}`, () => {
      const tracks = (l: J[]) => l.map((o) => ({ id: o.id, language: o.language, title: o.title, isForced: !!o.forced, isHearingImpaired: !!o.sdh }));
      const now = tracks(k.tracks);
      let all: SubtitleOffset[] = [];
      for (const [i, ms] of k.set as [number, number][]) all = withOffset(all, now[i], ms, now);
      const back = JSON.parse(JSON.stringify(all)) as SubtitleOffset[]; // through storage
      const later = k.later ? tracks(k.later) : now;
      expect(later.map((t) => findOffset(back, t, later))).toEqual(k.expect);
    });
  });

  describe("tap-seek", () => {
    const c = load("tap-seek");
    for (const k of c.step) it(`step ${k.baseMs} press ${k.press}`, () => expect(tapStepMs(k.baseMs, k.press)).toBe(k.expect));
    for (const k of c.streak) it(`streak: ${k.name}`, () => {
      const streak = new TapStreak();
      const got: number[] = [];
      for (const p of k.presses as (string | [number, number])[]) {
        if (typeof p === "string") streak.reset(); else got.push(streak.step(p[0], p[1], 10_000));
      }
      expect(got).toEqual(k.expect);
    });
  });

  describe("seek-glide", () => {
    const c = load("seek-glide");
    it("constants", () => expect({ glideMs: GLIDE_MS, jumpMs: JUMP_MS, windowMs: WINDOW_MS }).toEqual(c.constants));
    for (const r of c.runs) it(r.name, () => {
      const g = new SeekGlide();
      for (const k of r.steps) {
        if (k.seeked !== undefined) g.seeked(k.seeked);
        else if (k.place !== undefined) g.place(k.place, k.scale, k.now, !!k.follow, !!k.still);
        else if (k.at !== undefined) expect({ at: Math.round(g.at(k.at)), moving: g.moving(k.at) }).toEqual({ at: k.expect, moving: k.moving });
        else g.reset();
      }
    });
  });

  describe("home-load-window", () => {
    const c = load("home-load-window");
    it("constants", () => expect({ ahead: AHEAD, idleMs: IDLE_MS, tvVisible: TV_VISIBLE }).toEqual(c.constants));
    for (const k of c.next) it(`next ${k.name}`, () => expect(nextRow(k.keys, k.state, k.focus, k.visible, k.idle)).toBe(k.expect));
    for (const k of c.done) it(`done ${k.name}`, () => expect(loadDone(k.keys, k.state)).toBe(k.expect));
    for (const sc of c.scenarios) it(`scenario ${sc.name}`, () => {
      const st: Record<string, WindowRow> = {};
      for (const key of sc.keys) st[key] = sc.cached.indexOf(key) >= 0 ? "stale" : "unknown";
      sc.steps.forEach((step: J) => {
        const loaded: string[] = [];
        for (let key = nextRow(sc.keys, st, step.focus, sc.visible, step.idle); key !== null; key = nextRow(sc.keys, st, step.focus, sc.visible, step.idle)) {
          expect(loaded.length).toBeLessThanOrEqual(sc.keys.length);
          loaded.push(key);
          st[key] = sc.empty.indexOf(key) >= 0 ? "empty" : "filled";
        }
        expect(loaded).toEqual(step.expect);
      });
    });
  });

  describe("sleep-timer", () => {
    const c = load("sleep-timer");
    for (const k of c.volume) it(`volume ${k.remainingMs}`, () => expect(Math.round(sleepVolume(k.remainingMs) * 1000)).toBe(k.expectPermille));
    for (const k of c.expired) it(`expired ${k.atEnd} ${k.remainingMs}`, () => expect(sleepExpired(k.atEnd, k.remainingMs)).toBe(k.expect));
  });

  describe("player-quality", () => {
    const c = load("player-quality");
    const limit = (k: J) => ({ maxKbps: k.limitKbps, maxHeight: k.limitLines });
    for (const k of c.rows) it(`rows: ${k.name}`, () => {
      const got = qualityRows(k.lines ?? undefined, k.kbps ?? undefined, limit(k), k.maxLines);
      expect([got.length ? [got[0].label, got[0].tag] : null, got.slice(1).map((r) => r.pick)]).toEqual([k.first, k.picks]);
    });
    for (const k of c.now) it(`now: ${k.name}`, () =>
      expect([qualityChip(k.converted, k.lines ?? undefined, k.limitLines), qualityState(k.converted, k.lines ?? undefined, k.kbps ?? undefined, limit(k))]).toEqual([k.chip, k.state]));
    for (const k of c.refused) it(`refused: ${k.pick}`, () => expect(qualityRefused(k.pick, k.back)).toBe(k.expect));
  });

  describe("time-zone", () => {
    const c = load("time-zone");
    const at = (s: string) => Date.parse(s);
    it("cities", () => expect(CITIES.map(({ id }) => ({ zone: id, jan: offsetText(zoneOffset(at("2027-01-15T12:00:00Z"), id)), jul: offsetText(zoneOffset(at("2027-07-15T12:00:00Z"), id)) }))).toEqual(c.cities));
    for (const k of c.offsets) it(`offsets: ${k.zone} ${k.at}`, () => expect(offsetText(zoneOffset(at(k.at), k.zone))).toBe(k.expect));
    for (const k of c.days) it(`days: ${k.name}`, () => {
      expect(daysAhead(at(k.at), at(k.now), k.zone)).toBe(k.expect);
      expect(wallDate(at(k.at), k.zone).getUTCHours()).toBe(k.hour);
    });
    for (const k of c.texts) it(`texts: ${k.name}`, () => {
      expect(zoneValue(k.pick, k.device, k.offsetMin, k.time)).toBe(k.value);
      expect(zoneDetail(k.pick, k.device, k.offsetMin, k.time)).toBe(k.detail);
    });
    for (const k of c.known) it(`known: ${k.zone}`, () => expect(knownZone(k.zone)).toBe(k.expect));
    it("places", () => expect(CITIES.map(({ id }) => ({ zone: id, place: TIME_ZONE_PLACES[id] }))).toEqual(c.places));
    for (const k of c.labels) it(`labels: ${k.zone}`, () => expect(placeLabel(k.zone)).toBe(k.expect));
    for (const k of c.search) it(`search: ${k.query}`, () => expect(searchZones(k.query, k.all)).toEqual(k.expect));
    for (const k of c.order) it(`order: ${k.at}`, () => expect(cityZones(at(k.at)).filter((id) => k.of.indexOf(id) >= 0)).toEqual(k.expect));
  });

  describe("still-watching", () => {
    const c = load("still-watching");
    it("closes unanswered", () => expect(STILL_CLOSE_MS).toBe(c.closeAfterMs));
    for (const k of c.cases) it(k.name, () => {
      let run = 0;
      expect(k.steps.map((o: J) => {
        const n = stillWatchingNext({ limit: k.limit, run, touched: !!o.touched, together: !!o.together, timer: !!o.timer });
        run = n.run;
        return n.ask ? "ask" : "play";
      })).toEqual(k.expect);
    });
  });

  describe("update-notice", () => {
    const c = load("update-notice");
    for (const k of c.checkDue) it(`checkDue: ${k.name}`, () => expect(checkDue(k.on, k.kids, k.lastCheckMs, k.nowMs)).toBe(k.expect));
    for (const k of c.shows) it(`shows: ${k.name}`, () => expect(noticeShows(k.on, k.kids, k.place, k.version, { version: k.laterVersion, at: k.laterAtMs }, k.nowMs)).toBe(k.expect));
    for (const k of c.takesFocus) it(`takesFocus: ${k.name}`, () => expect(takesFocus(k.version, k.taken, k.clear, k.sinceKeyMs)).toBe(k.expect));
    for (const k of c.okCounts) it(`okCounts: ${k.name}`, () => expect(okCounts(k.sinceFocusMs, k.repeat)).toBe(k.expect));
  });

  describe("playback-speed", () => {
    const c = load("playback-speed");
    it("options", () => expect(SPEEDS).toEqual(c.options.map((k: J) => k.speed)));
    for (const k of c.options) it(`label ${k.speed}`, () => expect([speedLabel(k.speed), speedRowLabel(k.speed)]).toEqual([k.label, k.row]));
    for (const k of c.step) it(`step ${k.from} ${k.dir}`, () => expect(speedStep(k.from, k.dir)).toBe(k.expect));
    for (const k of c.wall) it(`wall ${k.mediaMs} ${k.speed}`, () => expect(wallMs(k.mediaMs, k.speed)).toBe(k.expect));
    for (const k of c.media) it(`media ${k.wallMs} ${k.speed}`, () => expect(mediaMs(k.wallMs, k.speed)).toBe(k.expect));
    for (const k of c.carry) it(`carry: ${k.name}`, () => expect(carrySpeed(k.speed, k.current ? item(k.current) : null, item(k.next))).toBe(k.expect));
    for (const k of c.skipWindow) it(`skipWindow ${k.sinceStartMs} ${k.speed}`, () =>
      expect(buttonVisible({ marker: { kind: "intro", startMs: 60_000, endMs: 200_000 }, auto: false }, 60_000 + k.sinceStartMs, k.speed)).toBe(k.expect));
    for (const k of c.upNextAt) it(`upNextAt: ${k.name}`, () =>
      expect(upNextAt(k.durationMs, k.creditsMs != null ? [{ kind: "credits", startMs: k.creditsMs, endMs: k.durationMs, final: true }] : [], k.countdownSec, k.speed)).toBe(k.expect));
    for (const k of c.sleepAtEnd) it(`sleepAtEnd ${k.positionMs} ${k.speed}`, () => expect(sleepEndLeft(k.positionMs, k.durationMs, k.speed)).toBe(k.expect));
  });

  describe("cleartext-hosts", () => {
    const c = load("cleartext-hosts");
    for (const k of c.isPrivate) it(`isPrivate ${k.name}`, () => expect(isPrivateHost(k.host)).toBe(k.expect));
  });

  describe("subtitle-search", () => {
    const c = load("subtitle-search");
    for (const k of c.rank) it(`rank: ${k.name}`, () => {
      const parse = k.server === "plex" ? parsePlexSubtitleSearch : parseRemoteSubtitles;
      const found = (k.answers as unknown[]).reduce((all: OnlineSubtitle[], a) => all.concat(parse(a)), [] as OnlineSubtitle[]);
      expect(rankRemoteSubtitles(distinctResults(found), k.languages).map((r) => r.id)).toEqual(k.expect);
    });
    for (const k of c.languages) it(`languages: ${k.name}`, () => {
      expect(k.server === "plex" ? plexSearchLanguages(k.input) : remoteSearchLanguages(k.input)).toEqual(k.expect);
    });
    for (const k of c.searchLanguages) it(`searchLanguages: ${k.name}`, () => {
      const got = searchLanguages(k.preferred, k.audio, k.subtitles, k.device, k.chosen);
      expect(got.searched).toEqual(k.searched);
      expect(got.choices.slice(0, k.first.length)).toEqual(k.first);
      expect(new Set(got.choices).size).toBe(k.count);
      expect(got.choices).toHaveLength(k.count);
      expect(got.selectedRow).toBe(k.row);
    });
    for (const k of c.text) it(`text: ${k.name}`, () => {
      const got = k.what === "nothingFound" ? subtitleSearchText.nothingFound(k.kind, k.server, k.languages)
        : k.what === "noPermission" ? subtitleSearchText.noPermission(k.kind, k.server) : subtitleSearchText.notListedYet(k.server);
      expect(got).toBe(k.expect);
    });
    for (const k of c.via) it(`via: ${k.kind}`, () => expect(searchVia(k.kind)).toBe(k.expect));
  });

  describe("server-marks", () => {
    const c = load("server-marks");
    for (const k of c.visible) it(`visible ${k.name}`, () => expect(serverMarksVisible(k.servers)).toBe(k.expect));
    for (const k of c.rowSubtitle) it(`rowSubtitle ${k.name}`, () => expect(rowSubtitle(k.kinds, k.named) ?? null).toBe(k.expect));
  });

  describe("title-meta", () => {
    const c = load("title-meta");
    for (const k of c.score) it(`score ${k.name}`, () => expect(scoreText(k.rating)).toBe(k.expect));
    for (const k of c.timeLeft) it(`timeLeft ${k.name}`, () => expect(timeLeftText(k.durationMs, k.positionMs)).toBe(k.expect));
  });

  describe("server-offline", () => {
    const c = load("server-offline");
    // one server per kind on the web: "plex:p" → plex
    const kinds = (list: string[]) => list.map((s) => s.split(":")[0] as ServerKind);
    for (const k of c.online) it(`online: ${k.name}`, () => {
      const titles = (k.titles as J[][]).map((t) => { const v = items(t); return { ...v[0], versions: v.length > 1 ? v : undefined }; });
      expect(groups(onlineItems(titles, kinds(k.offline)))).toEqual(k.expect);
    });
    for (const k of c.marks) it(`marks: ${k.name}`, () => {
      const off = kinds(k.offline);
      expect(serverMarksVisible(kinds(k.servers).filter((s) => off.indexOf(s) < 0))).toBe(k.expect);
    });
    // (the web can't tell refused from an unknown host: both are fetch failing to connect)
    const event: Record<string, () => unknown> = {
      timeout: () => new HttpError(0, "timeout"), reset: () => new NetworkError("read", "network error"),
      refused: () => new NetworkError("connect", "Failed to fetch"), dns: () => new NetworkError("connect", "Failed to fetch"),
      http: () => new HttpError(500, "HTTP 500"),
    };
    for (const k of c.strikes) it(`strikes: ${k.name}`, () => {
      resetOffline();
      for (const e of k.events as string[]) {
        if (e === "ok") reachable("plex:p");
        else failed("plex:p", event[e]());
      }
      expect(isServerOffline("plex:p")).toBe(k.expect);
      resetOffline();
    });
    it("timeouts", () => {
      expect({ checkMs: CHECK_TIMEOUT_MS, probeMs: PROBE_TIMEOUT_MS, probeEveryMs: PROBE_EVERY_MS, homeCallMs: HOME_CALL_TIMEOUT_MS }).toEqual(c.timeouts);
    });
  });

  describe("server-auth", () => {
    const c = load("server-auth");
    for (const k of c.classify) it(`classify: ${k.name}`, () => expect(classify(k.kind, k.method, k.path, k.status)).toBe(k.expect));
    const signal: Record<string, () => void> = {
      "401": () => observe("plex:p", "unauthorized"), "401-libraries": () => observe("plex:p", "decisive"),
      ok: () => observe("plex:p", "ok"), other: () => observe("plex:p", "ignore"), signin: () => signedIn("plex:p"),
    };
    for (const k of c.strikes) it(`strikes: ${k.name}`, () => {
      resetAuth();
      for (const e of k.events as string[]) signal[e]();
      expect(isSignedOut("plex:p")).toBe(k.expect);
      resetAuth();
    });
    // the listings leave out offline and signed-out servers alike (serverOffline's kinds: one server per kind on the web)
    for (const k of c.unavailable) it(`unavailable: ${k.name}`, () => {
      resetOffline(); resetAuth();
      for (const key of k.offline as string[]) failed(key, new NetworkError("connect", "Failed to fetch"));
      forceSignedOut(k.signedOut);
      const titles = (k.titles as J[][]).map((t) => { const v = items(t); return { ...v[0], versions: v.length > 1 ? v : undefined }; });
      expect(groups(onlineItems(titles, offlineKinds()))).toEqual(k.expect);
      resetOffline(); resetAuth();
    });
    it("recheck", () => expect({ everyMs: RECHECK_EVERY_MS, timeoutMs: RECHECK_TIMEOUT_MS }).toEqual(c.recheck));
  });

  describe("similar", () => {
    const c = load("similar");
    for (const k of c.build) it(`build: ${k.name}`, () => expect(groups(buildSimilar(items(k.versions), perServer(k.perServer), k.limit ?? SIMILAR_LIMIT))).toEqual(k.expect));
  });

  describe("extras", () => {
    const c = load("extras");
    const kindOf = (label: string) => EXTRA_KINDS.filter((k) => extraLabel(k) === label)[0];
    const extra = (o: J): Extra => ({ item: item({ type: "other", ...o }), kind: kindOf(o.kind) });
    it("order", () => expect(EXTRA_KINDS.map(extraLabel)).toEqual(c.order));
    for (const k of c.plexKind) it(`plexKind: ${k.subtype} / ${k.extraType}`, () => expect(extraLabel(plexExtraKind(k.subtype, k.extraType))).toBe(k.expect));
    for (const k of c.jellyfinKind) it(`jellyfinKind: ${k.extraType}`, () => { const g = jellyfinExtraKind(k.extraType); expect(g && extraLabel(g)).toBe(k.expect); });
    for (const k of c.length) it(`length: ${k.ms}`, () => expect(extraLength(k.ms)).toBe(k.expect));
    for (const k of c.texts) it(`texts: ${k.name}`, () => { const e = extra(k.extra); expect([extraTitle(e), extraLine(e)]).toEqual(k.expect); });
    for (const k of c.build) it(`build: ${k.name}`, () =>
      expect(buildExtras(k.perServer.map((l: J[]) => l.map(extra)), k.limit ?? EXTRAS_LIMIT).map((e) => [e.item.id, extraLabel(e.kind)])).toEqual(k.expect));
  });

  describe("home-rows", () => {
    const c = load("home-rows");
    for (const k of c.continueWatching) it(`continueWatching: ${k.name}`, () => expect(groups(mergeContinue(perServer(k.perServer), limitOf(k)))).toEqual(k.expect));
    for (const k of c.upNext) it(`upNext: ${k.name}`, () => expect(groups(upNextOf(k))).toEqual(k.expect));
    for (const k of c.recentlyAdded) it(`recentlyAdded: ${k.name}`, () => expect(groups(mergeRecent(perServer(k.perServer), limitOf(k)))).toEqual(k.expect));
    for (const k of c.byRelease) it(`byRelease: ${k.name}`, () => expect(groups(mergeByRelease(perServer(k.perServer), limitOf(k)))).toEqual(k.expect));
    for (const k of c.continueRow) it(`continueRow: ${k.name}`, () => {
      const r = mergeNextEpisodes(k.rows.map((x: J) => ({ id: x.key, title: x.key, items: items(x.items) })), k.pending);
      expect({ rows: r.rows.map((x) => ({ key: x.id, items: x.items.map((i) => i.id) })), pending: r.pending }).toEqual(k.expect);
    });
    for (const k of c.library) it(`library: ${k.name}`, () => expect(groups(mergeInOrder(items(k.items), limitOf(k)))).toEqual(k.expect));
  });

  // Identify / Fix Match (MatchQueryParser, PlexMatchParser, JellyfinMatchParser, MatchPlanner)
  describe("favorites", () => {
    const c = load("favorites");
    const book = (a: J[]): FavoritesBook => items(a).reduce((b, i) => b.withServer(`${i.kind}:${i.serverId}`, b.items.filter((x) => x.kind === i.kind && x.serverId === i.serverId).concat(i)), FavoritesBook.EMPTY);
    for (const k of c.ratingKey) it(`ratingKey ${k.guid}`, () => expect(plexRatingKey(k.guid)).toBe(k.expect));
    for (const k of c.targets) it(`targets: ${k.name}`, () => {
      expect(targets(items(k.copies), k.participating).map((t) => (t.skip ? { ref: t.item.id, server: `${t.item.kind}:${t.item.serverId}`, skip: t.skip } : { ref: t.item.id, server: `${t.item.kind}:${t.item.serverId}` }))).toEqual(k.expect);
    });
    for (const k of c.favorite) it(`favorite: ${k.name}`, () => expect(book(k.book).isFavorite(item(k.item))).toBe(k.expect));
    for (const k of c.toggle) it(`toggle: ${k.name}`, () => {
      const b = (k.steps as J[]).reduce((x: FavoritesBook, st: J) => x.set(item(st.item), st.on), book(k.book));
      expect(b.items.map((i) => `${i.kind}:${i.serverId}/${i.id}`).sort()).toEqual(k.expect);
    });
    for (const k of c.titles) it(`titles: ${k.name}`, () => expect(groups(book(k.book).titles())).toEqual(k.expect));
    for (const k of c.message) it(`message ${k.failed}`, () => expect(failureMessage(k.failed)).toBe(k.expect));
  });

  describe("delete", () => {
    const c: J = load("delete");
    const acc = (a: J): DeleteAccess => (a.access === "folders" ? { access: "folders", folders: a.folders } : a.access === "denied" ? { access: "denied", reason: a.reason } : { access: "everywhere" });
    for (const k of c.access) it(`access: ${k.name}`, () => expect(deleteAccess(k.kind, k.admin, k.deletion, k.folders)).toEqual(k.expect));
    for (const k of c.plexPrefs) it(`plexPrefs: ${k.name}`, () => expect(plexAllowsDeletion(k.input)).toBe(k.expect));
    for (const k of c.jellyfinUser) it(`jellyfinUser: ${k.name}`, () => expect(jellyfinDeleteAccess(k.kind, k.input)).toEqual(k.expect));
    for (const k of c.reason) it(`reason: ${k.name}`, () => expect(deleteReason(acc(k.access), k.libraryIds)).toBe(k.expect));
    for (const k of c.offer) it(`offer: ${k.name}`, () => expect(mayOfferDelete(k.access ? acc(k.access) : null, k.libraryId)).toBe(k.expect));
    for (const k of c.plan) it(`plan: ${k.name}`, () => {
      const copies: DeleteCopy[] = (k.copies as J[]).map((o) => (o.reason ? { item: item(o), reason: o.reason } : { item: item(o) }));
      const ticked = (k.ticked as string[]).map((r) => copies.filter((x) => x.item.id === r)[0].item.key);
      expect(planDelete(copies, ticked).map((s) => (s.step === "skip"
        ? { server: `${s.target.kind}:${s.target.serverId}`, ref: s.target.id, step: s.step, reason: s.reason }
        : { server: `${s.target.kind}:${s.target.serverId}`, ref: s.target.id, step: s.step }))).toEqual(k.expect);
    });
    const filed = (o: J): MediaItem => {
      const files = (o.files as J[] | undefined)?.map((m) => ({ mediaSourceId: m.id, media: m as MediaInfo }));
      return files ? { ...item(o), media: files[0].media, files: files.length > 1 ? files : undefined } : item(o);
    };
    for (const k of c.label) it(`label ${k.expect}`, () => expect(copyLabel(filed(k.item))).toBe(k.expect));
    for (const k of c.filesNote) it(`filesNote: ${k.name}`, () => expect(filesNote((k.items as J[]).map(filed), (k.kept as J[]).map(filed))).toBe(k.expect));
    for (const k of c.name) it(`name ${k.expect}`, () => expect(deleteName(item(k.item))).toBe(k.expect));
    for (const k of c.total) it(`total: ${k.name}`, () => expect(deleteTotal((k.items as J[]).map(filed))).toBe(k.expect));
    for (const k of c.summary) it(`summary ${k.expect}`, () => expect(deleteSummary(k.results)).toBe(k.expect));
    for (const k of c.message) it(`message ${k.reason} ${k.kind}`, () => expect(deleteMessage(k.reason, k.kind)).toBe(k.expect));
    for (const k of c.edit) it(`edit: ${k.name}`, () => {
      const cards = (k.titles as J[][]).map((g) => { const vs = items(g); return { ...vs[0], versions: vs }; });
      expect(groups(withoutDeleted(items(k.deleted), cards))).toEqual(k.expect);
    });
  });

  (has("identify") ? describe : describe.skip)("identify", () => {
    const c: J = has("identify") ? JSON.parse(readFileSync(pendingFile("identify"), "utf8")) : {};
    /** A candidate as the cases write it (null-valued keys left out; Jellyfin's ref not compared). */
    const shape = (x: MatchCandidate, withRef: boolean): J => {
      const o: J = { name: x.name };
      if (x.year != null) o.year = x.year;
      if (x.overview != null) o.overview = x.overview;
      if (x.poster != null) o.poster = x.poster;
      o.source = x.source;
      o.ids = x.ids;
      if (withRef) o.ref = x.ref;
      return o;
    };
    const cand = (o: J): MatchCandidate => ({ server: o.server ?? "plex:p", name: o.name, ids: { ...(o.ids ?? {}) }, source: o.source ?? "x", ref: o.ref ?? o.name });
    const editable = (list: string[]) => (server: string) => list.indexOf(server) >= 0;
    const step = (p: PlanStep): J => {
      const o: J = { server: `${p.target.kind}:${p.target.serverId}`, ref: p.target.id, step: p.step };
      if (p.step === "lookup") o.ids = p.ids;
      if (p.step === "skip") o.reason = p.reason;
      return o;
    };
    for (const k of c.query ?? []) it(`query ${JSON.stringify(k.input)}`, () => expect(parseMatchQuery(k.input)).toEqual(k.expect));
    for (const k of c.prefill ?? []) it(`prefill ${k.title} ${k.year}`, () => expect(prefillQuery(k.title, k.year)).toBe(k.expect));
    for (const k of c.plexCandidates ?? []) it(`plexCandidates: ${k.name}`, () => expect(parsePlexMatches(k.input, k.server).map((x) => shape(x, true))).toEqual(k.expect));
    for (const k of c.jellyfinCandidates ?? []) it(`jellyfinCandidates: ${k.name}`, () => expect(parseRemoteSearch(k.input, k.server).map((x) => shape(x, false))).toEqual(k.expect));
    for (const k of c.targets ?? []) it(`targets: ${k.name}`, () => {
      expect(matchTargets(items(k.versions)).map((t) => ({ server: `${t.kind}:${t.serverId}`, ref: t.id, type: t.type, title: t.title }))).toEqual(k.expect);
    });
    for (const k of c.lead ?? []) it(`lead: ${k.name}`, () => {
      const lead = matchLead(items(k.targets), editable(k.editable));
      expect(lead ? `${lead.kind}:${lead.serverId}` : null).toBe(k.expect);
    });
    for (const k of c.pick ?? []) it(`pick: ${k.name}`, () => {
      const cands = (k.candidates as J[]).map(cand);
      const p = pickCandidate(k.wanted, cands);
      expect(p ? cands.indexOf(p) : null).toBe(k.expect);
    });
    for (const k of c.plan ?? []) it(`plan: ${k.name}`, () => {
      expect(planMatch(k.action, items(k.targets), editable(k.editable), k.chosen ? cand(k.chosen) : undefined).map(step)).toEqual(k.expect);
    });
    for (const k of c.summary ?? []) it(`summary ${k.expect}`, () => expect(matchSummary(k.results)).toBe(k.expect));
  });
});

describe("profiles", () => {
  const spec = load("profiles");
  const user = (kind: ServerKind, a?: string[]) => (a ? { kind, id: a[0], name: a[1] } : undefined);
  it("one list of people", () => {
    for (const k of spec.build) {
      const usernames: Record<string, string> = {};
      for (const u of k.home) if (u.username) usernames[u.id] = u.username;
      const got = buildProfiles({
        owner: { plex: user("plex", k.owner.plex), jellyfin: user("jellyfin", k.owner.jellyfin) },
        home: k.home.map((u: J) => ({ kind: "plex", id: u.id, name: u.name, needsPin: u.pin })), usernames, jellyfin: k.jellyfin.map((u: string[]) => user("jellyfin", u)), emby: [],
      }).map((p) => ({ id: p.id, name: p.name, plex: p.plex?.id, jellyfin: p.jellyfin?.id, pin: needsPin(p) }));
      expect([k.name, JSON.parse(JSON.stringify(got))]).toEqual([k.name, k.profiles]);
    }
  });
  it("where what is theirs is kept", () => { for (const k of spec.keys) expect(profileKey(k.key, k.id)).toBe(k.is); });
});
