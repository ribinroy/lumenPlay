/** `?demo&update=0.6.1`: that version is out (`&updatehow=reload` / `server`; else as on a TV). */
import type { Found } from "./updateNotice";

export function demoUpdate(search: string): Found | null {
  const p = new URLSearchParams(search), version = p.get("update");
  return version ? { version, how: (p.get("updatehow") || "tv") as Found["how"] } : null;
}
