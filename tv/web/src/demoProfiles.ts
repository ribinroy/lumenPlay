import { demoServers } from "./demoHome";
import { DEMO_JF_CODE } from "./demoSignIn";
import { activeProfile } from "./profileScope";
import { buildProfiles, type Profile, type ProfileUser } from "./profiles";
import { WrongPin, type ProfileServers } from "./profileServers";
import type { ServerConfig } from "./store";

/** `?demo&people`: a household (Mia's PIN is 1234; Ravi signs in with a code, which is "approved" after a moment). Without it: one user, as before. */
const jf = (id: string, name: string): ProfileUser => ({ kind: "jellyfin", id, name });
const HOME: ProfileUser[] = [
  { kind: "plex", id: "alex", name: "Alex" }, { kind: "plex", id: "sam", name: "Sam" }, { kind: "plex", id: "mia", name: "Mia", needsPin: true },
];
const JF: ProfileUser[] = [jf("alex", "Alex"), jf("sam", "sam"), jf("ravi", "Ravi")];
const people = (): Profile[] => buildProfiles({ owner: { plex: HOME[0], jellyfin: JF[0] }, home: HOME, usernames: {}, jellyfin: JF, emby: [] });

export function demoHousehold(): { profiles: Profile[]; configs: ServerConfig[]; servers: ProfileServers } {
  const wait = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));
  return {
    profiles: /[?&]people\b/.test(location.search) ? people() : [],
    configs: demoServers(),
    servers: {
      plexHome: () => Promise.reject(new Error("demo")),
      async plexSwitch(_c, u, pin) { await wait(500); if (u.needsPin && pin !== "1234") throw new WrongPin(); return { token: "demo", userName: u.name }; },
      publicUsers: () => Promise.resolve([]),
      works: () => Promise.resolve("yes" as const),
    },
  };
}
/** The demo's user name in the header. */
export function demoWatcher(): string { const id = activeProfile(); return people().filter((p) => p.id === id)[0]?.name ?? "Alex"; }
export const demoCode = (): Promise<string> => new Promise((r) => setTimeout(() => r(DEMO_JF_CODE), 500));
/** The demo's code is approved as [user]. */
export const demoApproval = (user: ProfileUser | null): Promise<{ token: string; userId: string; userName: string; serverId: string }> =>
  new Promise((r) => setTimeout(() => r({ token: "demo", userId: user ? user.id : "noor", userName: user ? user.name : "Noor", serverId: "demo-jellyfin" }), 4000));
