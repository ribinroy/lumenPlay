/**
 * Polling a sign-in code until it is approved (Plex PIN, Jellyfin Quick Connect) — port of core
 * net/SignInPoll.kt. A poll that fails transiently — no answer (Wi-Fi blip, a server restarting,
 * our timeout) or a 5xx / 408 / 429 — is ridden out, up to MAX_POLL_FAILURES in a row; a 404 / 410
 * means the code is gone ("expired": a new code, as when its time runs out); anything else (401,
 * 403, a garbled answer) ends the poll at once. Pure.
 */
import { HttpError, NetworkError } from "./http";

/** Transient failures in a row that are ridden out; one more ends the poll. */
export const MAX_POLL_FAILURES = 5;

export type PollVerdict = "transient" | "expired" | "fatal";

export function pollVerdict(e: unknown): PollVerdict {
  if (e instanceof HttpError) {
    if (e.status === 404 || e.status === 410) return "expired";
    return e.status === 0 || e.status >= 500 || e.status === 408 || e.status === 429 ? "transient" : "fatal";
  }
  return e instanceof NetworkError ? "transient" : "fatal";
}

/** Counts a poll's failures in a row: [failed] says whether to poll "again", get a new code ("expired") or stop ("fatal"). */
export class PollFailures {
  private inARow = 0;

  ok(): void { this.inARow = 0; }

  failed(e: unknown): "again" | "expired" | "fatal" {
    const v = pollVerdict(e);
    if (v !== "transient") return v;
    this.inARow++;
    return this.inARow > MAX_POLL_FAILURES ? "fatal" : "again";
  }
}
