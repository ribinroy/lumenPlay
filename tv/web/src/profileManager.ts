/**
 * Switching between the people of the household (Android data/ProfileManager.kt): the list, who is
 * watching, and everything that changes hands with them. Screens only ask [select] and follow its
 * answer: a PIN, a sign-in, or done. Somebody is switched to only once every sign-in they need is
 * there, so the last person's servers stay in use until then.
 */
import type { App } from "./app";
import { demoHousehold } from "./demoProfiles";
import { DEMO_BUILD } from "./buildTarget";
import { forgetFavorites } from "./favoritesStore";
import { clearHomeCache } from "./homeCache";
import { HttpError } from "./http";
import { resetMatchCaps } from "./identify";
import { kidsActive, kidsBase, kidsConfig, setKidsActive, setKidsBase } from "./kidsState";
import { onServersChanged, serversChanged } from "./libraryEvents";
import { forgetDeleteAccess } from "./mediaDelete";
import type { ServerKind } from "./model";
import { liveTv } from "./live/store";
import { music } from "./music/store";
import { activeProfile, OWNER, setActiveProfile, setProfileCount } from "./profileScope";
import { buildProfiles, LIKE, needsPin, norm, PROFILE_COPY, usersOf, type Household, type LikeKind, type Profile, type ProfileUser } from "./profiles";
import { PlexSignInGone, profileServers, WrongPin, type ProfileServers } from "./profileServers";
import { ProfileStore, type LikeAs, type ServerKeys, type SignIns } from "./profileStore";
import { requestsHub } from "./requests/hub";
import { isSignedOut } from "./serverAuth";
import { togetherOf } from "./watchTogether/appHub";
import { configKey, memoryKV, serverKeys, type JellyfinLikeConfig, type PlexConfig, type ServerConfig } from "./store";

export type SelectResult =
  | { t: "done" }
  /** Kids is watching: its PIN first ([SelectOpts.leaveKids] once it was given). */
  | { t: "kidsPin" }
  | { t: "pin"; wrong: boolean }
  /** [user] has never signed in here: [Profiles.signedIn] goes on. */
  | { t: "signIn"; kind: LikeKind; user: ProfileUser }
  | { t: "failed"; message: string }
  /** Another pick came meanwhile. */
  | { t: "gone" };
export interface SelectOpts { pin?: string; leaveKids?: boolean }
interface Pending { p: Profile; as: SignIns; skipped: LikeKind[] }

const LONG_AGO_MS = 60_000;

export class Profiles {
  list: Profile[] = [];
  private store: ProfileStore;
  private servers: ProfileServers;
  private run = 0;
  private asked = 0;
  private askedAt = 0;
  private pending: Pending | null = null;
  /** The sign-ins in use (null: the owner's). */
  private as: SignIns | null = null;
  private signature: string;
  private listeners: Array<() => void> = [];
  /** Who was watching (or whose servers Kids showed) isn't in the household any more: the owner is, or Kids waits for its PIN. */
  onGone?: () => void;

  constructor(private app: App, servers?: ProfileServers) {
    const demo = DEMO_BUILD && app.demo ? demoHousehold() : null;
    this.store = app.demo ? new ProfileStore(memoryKV(), null) : app.store.people;
    this.servers = servers || (demo ? demo.servers : profileServers(app.identity));
    this.demoServers = demo ? demo.configs : null;
    this.signature = this.sign();
    this.show(demo ? demo.profiles : app.demo ? [] : this.store.list());
    if (!app.demo) onServersChanged(() => this.serversMayHaveChanged());
  }
  private demoServers: ServerConfig[] | null;

  /** The signed-in servers, whoever is watching. */
  owners(): ServerConfig[] { return this.demoServers || this.app.store.ownerServers(); }
  private config(kind: ServerKind): ServerConfig | undefined { return this.owners().filter((c) => c.kind === kind)[0]; }
  private keys(): ServerKeys { return serverKeys(this.owners()); }
  private sign(): string { return this.owners().map((c) => `${configKey(c)}@${c.kind === "plex" ? c.token : c.userId}`).join("|"); }

  get several(): boolean { return this.list.length > 1; }
  find(id: string): Profile | undefined { return this.list.filter((p) => p.id === id)[0]; }
  /** Who is watching (in Kids: whose servers it shows). */
  get active(): Profile | undefined { return this.find(activeProfile()) || this.list[0]; }
  /** [p] was signed in here. */
  signedInHere(p: Profile): boolean { return p.id !== OWNER && (Object.keys(this.store.signIns(p.id, this.keys())).length > 0 || LIKE.some((k) => { const c = this.config(k), u = p[k]; return !!c && !!u && this.store.added(k, configKey(c)).some((x) => x.id === u.id); })); }

  listen(fn: () => void): () => void { this.listeners.push(fn); return () => { this.listeners = this.listeners.filter((x) => x !== fn); }; }
  private show(list: Profile[]): void {
    this.list = list;
    setProfileCount(list.length);
    for (const f of this.listeners.slice()) f();
  }

  /** At launch, from what is kept (nothing is asked). True = "Who's watching?" comes before Home. */
  start(remember: boolean): boolean {
    // Kids was on: straight back into it, with the servers it was set up with. Can't they be used: the
    // picker, where anybody else takes the Kids PIN
    if (kidsActive()) return !this.goOn(kidsBase());
    if (!this.several) return false;
    // a reload of the browser's tab isn't a launch
    const last = this.store.last(true) || (remember ? this.store.last() || OWNER : null);
    return !(last && this.goOn(last));
  }
  /** [restore], and whoever holds servers already takes theirs. */
  private goOn(id: string): boolean {
    const ok = this.restore(id);
    if (ok && id !== OWNER) serversChanged();
    return ok;
  }
  /** Back to [id] with the sign-ins kept; false: some person's PIN or sign-in is needed. */
  private restore(id: string): boolean {
    if (id === OWNER) { this.become(OWNER, null); return true; }
    if (!this.canRestore(id)) return false;
    this.become(id, this.store.signIns(id, this.keys()));
    return true;
  }
  private canRestore(id: string): boolean {
    if (id === OWNER) return true;
    const p = this.find(id);
    if (!p || needsPin(p)) return false;
    const as = this.store.signIns(id, this.keys());
    return !(p.plex && this.config("plex") && !as.plex) && Object.keys(as).length > 0;
  }
  /** Whose sign-ins and saved things are in use, from now. */
  private become(id: string, as: SignIns | null): void {
    setActiveProfile(id);
    this.store.remember(id);
    this.as = as;
    if (!this.app.demo) this.app.store.watchAs(as);
  }

  // ── picking somebody ────────────────────────────────────────────────────────────────────

  async select(p: Profile, o: SelectOpts = {}): Promise<SelectResult> {
    const run = ++this.run;
    this.pending = null;
    if (kidsActive() && !o.leaveKids) return { t: "kidsPin" };
    if (p.id === OWNER) return this.commit(p, null);
    const kept = this.store.signIns(p.id, this.keys()), as: SignIns = {};
    const plex = this.config("plex") as PlexConfig | undefined;
    if (plex && p.plex) {
      // the person already watching, picked again: a sign-in the server refuses isn't used again
      const stale = p.id === activeProfile() && isSignedOut(configKey(plex));
      as.plex = needsPin(p) || stale ? undefined : kept.plex;
      if (!as.plex) {
        if (needsPin(p) && !o.pin) return { t: "pin", wrong: false };
        try { as.plex = { ...await this.servers.plexSwitch(plex, p.plex, needsPin(p) ? o.pin : undefined), server: configKey(plex) }; } catch (e) {
          if (run !== this.run) return { t: "gone" };
          if (e instanceof WrongPin) return { t: "pin", wrong: true };
          const lapsed = e instanceof PlexSignInGone || (e instanceof HttpError && (e.status === 401 || e.status === 403) && !plex.accountToken);
          return { t: "failed", message: `${PROFILE_COPY.cantSwitch(p.name)}${lapsed ? " " + PROFILE_COPY.PLEX_AGAIN : ""}` };
        }
        if (run !== this.run) return { t: "gone" };
        // a PIN is asked every time: nothing that gets past it is kept
        if (!needsPin(p)) this.store.save(p.id, "plex", configKey(plex), as.plex);
      }
    }
    this.pending = { p, as, skipped: [] };
    return this.next(run);
  }
  /** The next server somebody needs a sign-in on, else the switch. */
  private async next(run: number): Promise<SelectResult> {
    const q = this.pending;
    if (!q || run !== this.run) return { t: "gone" };
    for (const kind of LIKE) {
      const c = this.config(kind) as JellyfinLikeConfig | undefined, user = q.p[kind];
      if (!c || !user || q.as[kind] || q.skipped.indexOf(kind) >= 0) continue;
      const kept = this.store.signIns(q.p.id, this.keys())[kind];
      const ok = kept && kept.userId === user.id ? await this.servers.works(c, kept.token, kept.userId) : "no";
      if (run !== this.run) return { t: "gone" };
      if (!kept || ok === "no") return { t: "signIn", kind, user };
      q.as[kind] = kept;
    }
    if (!Object.keys(q.as).length) return { t: "failed", message: PROFILE_COPY.noServer(q.p.name) };
    return this.commit(q.p, q.as);
  }
  /** The person asked for signed in on [kind]. */
  signedIn(kind: LikeKind, s: LikeAs): Promise<SelectResult> {
    const q = this.pending, c = this.config(kind), user = q && q.p[kind];
    if (!q || !c || !user) return Promise.resolve({ t: "gone" });
    const as = { token: s.token, userId: s.userId, userName: s.userName, server: configKey(c) };
    this.store.save(q.p.id, kind, configKey(c), as);
    this.store.add({ ...user, name: s.userName || user.name }, configKey(c));
    q.as[kind] = as;
    return this.next(this.run);
  }
  /**
   * Somebody signed in on [kind] who wasn't asked for. Jellyfin ends a user's older sign-in on this
   * device then, so for the owner and anyone kept here the new one takes its place; else it is dropped.
   */
  renew(kind: LikeKind, s: LikeAs): void {
    const c = this.config(kind) as JellyfinLikeConfig | undefined;
    if (!c || this.app.demo) return;
    if (c.userId === s.userId) { this.app.store.save({ ...c, token: s.token, userName: s.userName || c.userName }); return; }
    const p = this.list.filter((x) => x.id !== OWNER && x[kind] && x[kind]!.id === s.userId)[0];
    if (!p || !this.store.signIns(p.id, this.keys())[kind]) return;
    const as = { token: s.token, userId: s.userId, userName: s.userName };
    this.store.save(p.id, kind, configKey(c), as);
    if (p.id !== activeProfile() || !this.as) return;
    this.as = { ...this.as, [kind]: { ...as, server: configKey(c) } };
    this.app.store.watchAs(this.as);
    serversChanged();
  }
  /** "Continue without Jellyfin": only for now, and only with another server to use. */
  canSkip(): boolean { const q = this.pending; return !!q && (Object.keys(q.as).length > 0 || usersOf(q.p).filter((u) => u.kind !== "plex" && !!this.config(u.kind) && q.skipped.indexOf(u.kind as LikeKind) < 0).length > 1); }
  skip(kind: LikeKind): Promise<SelectResult> { if (this.pending) this.pending.skipped.push(kind); return this.next(this.run); }
  /** Nobody was picked after all. */
  cancel(): void { this.run++; this.pending = null; }

  private commit(p: Profile, as: SignIns | null): SelectResult {
    this.pending = null;
    this.handOver(() => { this.become(p.id, as); setKidsActive(false); });
    return { t: "done" };
  }
  /** Everything of who was watching goes from memory; [change] is the moment it is someone else. */
  private handOver(change: () => void): void {
    music(this.app).handOver();
    liveTv(this.app).handOver();
    const group = togetherOf(this.app);
    if (group.active) group.leave(null, true);
    change();
    clearHomeCache();
    forgetFavorites();
    forgetDeleteAccess();
    resetMatchCaps();
    requestsHub(this.app).personChanged();
    serversChanged();
  }

  // ── Kids ────────────────────────────────────────────────────────────────────────────────

  /** Kids starts, with the servers of the profile it was set up from. An error, or null. */
  toKids(): string | null {
    let base = kidsBase();
    if (base !== OWNER && !this.find(base)) {
      // that profile is gone: Kids goes on with the one that is watching, which took the PIN if Kids was on
      if (kidsActive()) return PROFILE_COPY.KIDS_GONE;
      const no = this.noKids();
      if (no) return no;
      base = activeProfile();
      setKidsBase(base);
    }
    if (base !== activeProfile()) {
      if (!this.canRestore(base)) return PROFILE_COPY.KIDS_BASE;
      this.handOver(() => { this.restore(base); setKidsActive(true); });
    }
    setActiveProfile(base); // (picked, if this is the launch)
    setKidsActive(true);
    return null;
  }
  /** Why Kids can't be set up now, or null: starting it later couldn't ask for a Plex PIN. */
  noKids(): string | null { const p = this.active; return p && needsPin(p) ? PROFILE_COPY.KIDS_PIN_PROFILE : null; }

  // ── who there is ────────────────────────────────────────────────────────────────────────

  /** Ask the servers who uses them ([soon]: not if they were asked a moment ago). One that doesn't answer keeps its people. */
  async refresh(soon = false): Promise<void> {
    if (this.app.demo || (soon && Date.now() - this.askedAt < LONG_AGO_MS)) return;
    const run = ++this.asked, signature = this.sign(), configs = this.owners();
    this.askedAt = Date.now();
    const before = this.list;
    const plex = configs.filter((c): c is PlexConfig => c.kind === "plex")[0];
    const like = (k: LikeKind): JellyfinLikeConfig | undefined => configs.filter((c): c is JellyfinLikeConfig => c.kind === k)[0];
    const none = (): null => null;
    const people = (k: LikeKind): Promise<ProfileUser[] | null> => { const c = like(k); return c ? this.servers.publicUsers(c).then((x) => x, none) : Promise.resolve([]); };
    const [home, jellyfin, emby] = await Promise.all([plex ? this.servers.plexHome(plex).then((x) => x, none) : Promise.resolve(null), people("jellyfin"), people("emby")]);
    if (run !== this.asked || signature !== this.sign()) return;
    const was = (k: ServerKind): ProfileUser[] => before.filter((p) => p.id !== OWNER).map((p) => p[k]).filter((u): u is ProfileUser => !!u);
    const first = before[0];
    const mine = (k: LikeKind): ProfileUser | undefined => { const c = like(k); return c && { kind: k, id: c.userId, name: c.userName }; };
    const h: Household = {
      owner: {
        plex: plex && { kind: "plex", id: home ? home.uuid : (first && first.plex && first.plex.id) || "?", name: plex.userName },
        jellyfin: mine("jellyfin"), emby: mine("emby"),
      },
      home: !plex ? [] : home ? home.users : was("plex"),
      usernames: home ? home.usernames : this.knownAs(before),
      jellyfin: this.with("jellyfin", jellyfin || was("jellyfin")), emby: this.with("emby", emby || was("emby")),
    };
    const next = buildProfiles(h);
    for (const p of before) if (p.id !== OWNER && !next.some((x) => x.id === p.id)) this.store.forget(p.id);
    this.store.saveList(next);
    const gone = activeProfile() !== OWNER && !next.some((p) => p.id === activeProfile());
    if (JSON.stringify(next) !== JSON.stringify(before)) this.show(next);
    if (gone) { this.handOver(() => this.become(OWNER, null)); if (this.onGone) this.onGone(); }
  }
  /** plex.tv didn't answer: by what other name each Plex user was found on the other servers. */
  private knownAs(list: Profile[]): Record<string, string> {
    const out: Record<string, string> = {};
    for (const p of list) if (p.plex) for (const k of LIKE) { const u = p[k]; if (u && norm(u.name) !== norm(p.plex.name)) out[p.plex.id] = u.name; }
    return out;
  }
  /** [list] and who signed in here by hand (a server may not list everybody). */
  private with(kind: LikeKind, list: ProfileUser[]): ProfileUser[] {
    const c = this.config(kind);
    return list.concat(c ? this.store.added(kind, configKey(c)).filter((u) => !list.some((x) => x.id === u.id)) : []);
  }

  /** Somebody signed in from Settings who no server lists: they get a tile. An error, or null. */
  async add(kind: LikeKind, s: LikeAs): Promise<string | null> {
    const c = this.config(kind) as JellyfinLikeConfig | undefined;
    if (!c) return "That server isn't signed in.";
    if (c.userId === s.userId) { this.renew(kind, s); return `${s.userName} is signed in here already.`; }
    const user: ProfileUser = { kind, id: s.userId, name: s.userName };
    let p = this.list.filter((x) => x[kind] && x[kind]!.id === s.userId)[0];
    if (!p) {
      this.store.add(user, configKey(c));
      await this.refresh();
      p = this.list.filter((x) => x[kind] && x[kind]!.id === s.userId)[0];
      if (!p) return "Couldn't add them. Try again.";
    }
    this.store.add(user, configKey(c));
    this.store.save(p.id, kind, configKey(c), { token: s.token, userId: s.userId, userName: s.userName });
    this.renew(kind, s);
    return null;
  }
  /** [p]'s sign-ins and everything kept for them go from this device. An error, or null. */
  async remove(p: Profile): Promise<string | null> {
    if (p.id === OWNER) return null;
    if (kidsConfig() && kidsBase() === p.id) return PROFILE_COPY.kidsUses(p.name);
    const gone = activeProfile() === p.id;
    if (gone) this.handOver(() => this.become(OWNER, null));
    this.store.forget(p.id);
    this.store.drop(usersOf(p));
    await this.refresh();
    if (gone && this.onGone) this.onGone();
    return null;
  }

  /** Signed in or out of a server (not: one went offline): sign-ins to what is gone go, and who there is may differ. */
  private serversMayHaveChanged(): void {
    const now = this.sign();
    if (now === this.signature) return;
    this.signature = now;
    this.store.prune(this.keys());
    if (!this.owners().length) { this.forgetEveryone(); return; }
    void this.refresh();
  }
  /** "Forgot PIN?" and signing out of the last server: nobody's sign-in stays. */
  forgetEveryone(): void {
    this.asked++; this.cancel();
    this.become(OWNER, null);
    for (const p of this.list) { this.store.forget(p.id); this.store.drop(usersOf(p)); }
    this.store.prune({});
    this.store.saveList([]);
    this.show([]);
  }
}

const all = new WeakMap<App, Profiles>();
export function profilesOf(app: App): Profiles {
  let p = all.get(app);
  if (!p) { p = new Profiles(app); all.set(app, p); }
  return p;
}
/** Tests: [servers] instead of the real ones. */
export function useProfileServers(app: App, servers: ProfileServers): Profiles { const p = new Profiles(app, servers); all.set(app, p); return p; }
