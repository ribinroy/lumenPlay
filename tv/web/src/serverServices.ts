/** One service per signed-in, shown server (Identify, Delete), kept while the sign-ins don't change. */
import type { Identity } from "./api/jellyfin";
import type { App } from "./app";
import { signInKey, type ServerConfig } from "./store";

export function servicesPerServer<T>(make: (c: ServerConfig, id: Identity) => T): { of(app: App): T[]; forget(): void } {
  let made: { sig: string; list: T[] } | null = null;
  return {
    of(app) {
      const hidden = app.store.settings().hidden ?? [];
      const cfgs = app.store.servers().filter((c) => hidden.indexOf(c.kind) < 0);
      const sig = cfgs.map(signInKey).join(",");
      if (!made || made.sig !== sig) made = { sig, list: cfgs.map((c) => make(c, app.identity)) };
      return made.list;
    },
    forget() { made = null; },
  };
}
