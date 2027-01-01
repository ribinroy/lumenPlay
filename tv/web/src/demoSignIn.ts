import type { RecentServer } from "./recentServers";
import type { FoundServer } from "./signIn";

/** Demo mode: fictional servers and codes (screenshots), nothing on the network. */
export const DEMO_JF: FoundServer = { name: "Media Room", url: "http://192.168.0.20:8096", address: "192.168.0.20:8096", emby: false };
/** Demo mode's recent servers (Android JellyfinConnect.DEMO_RECENTS). */
export const DEMO_RECENTS: RecentServer[] = [
  { kind: "jellyfin", url: "https://jellyfin.example.com", name: "Cloud Library", id: "demo-cloud" },
  { kind: "jellyfin", url: "http://192.168.0.31:8096", name: "Grandma's House", id: "demo-grandma" },
];
export const DEMO_PLEX_CODE = "N687";
export const DEMO_JF_CODE = "427143";
