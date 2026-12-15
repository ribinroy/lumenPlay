/**
 * Approving another device's Jellyfin Quick Connect code (Settings → Servers → Jellyfin → "Sign in a
 * device"): the other device (Jellyfin web, a TV app, another LumenPlay) shows a code; typing it here
 * signs that device in as this LumenPlay's Jellyfin user. Pure rules — the code clean-up, what the
 * server's answer means, what the user is told. Port of the Android :core QuickConnectApproval,
 * bound by spec/cases/quick-connect-approve.json; the call is api/jellyfin.ts approveQuickConnect.
 *
 * Server side (Jellyfin QuickConnectController.AuthorizeQuickConnect): `POST /QuickConnect/Authorize
 * ?code=…` with the user's token → 200 `true`; unknown / expired code → 404; Quick Connect off → 401
 * (as a revoked token: told apart by `GET /QuickConnect/Enabled`); no access to the user → 403; an
 * already approved code → a server error.
 */

export type ApproveOutcome = "approved" | "empty" | "unknown_code" | "disabled" | "signed_out" | "not_allowed" | "network" | "failed";

export interface ApproveResult { outcome: ApproveOutcome; status?: number }

export const APPROVE_COPY = {
  action: "Sign in a device",
  title: "Sign in another device",
  hint: "On the other device choose Quick Connect, then type the code it shows.",
  field: "Quick Connect code",
  placeholder: "123456",
  submit: "Approve",
  busy: "Approving…",
  doneTitle: "Device signed in",
  doneText: "The other device is now signed in to Jellyfin as you.",
} as const;

/** The code as sent: whitespace and dashes dropped, letters upper-cased ("482 913" → "482913"). */
export function normalizeApproveCode(raw: string): string {
  return raw.replace(/[\s-]+/g, "").toUpperCase();
}

/** The sheet's subtitle: the hint + who the device signs in as. */
export function approveHint(user: string | null | undefined): string {
  const who = user && user.trim() ? user : "your Jellyfin user";
  return `${APPROVE_COPY.hint} It signs in as ${who}.`;
}

/**
 * What an answer to `POST /QuickConnect/Authorize` means; [enabled] = the `GET /QuickConnect/Enabled`
 * answer after a 401 (null when not asked or unanswered).
 */
export function classifyApprove(status: number, body: string, enabled: boolean | null): ApproveOutcome {
  if (status >= 200 && status <= 299) return body.trim().toLowerCase() === "true" ? "approved" : "unknown_code";
  if (status === 404) return "unknown_code";
  if (status === 401) return enabled === false ? "disabled" : "signed_out";
  if (status === 403) return "not_allowed";
  return "failed";
}

/** The line the sheet shows (null once approved: the sheet shows its done state). */
export function approveMessage(outcome: ApproveOutcome, status?: number | null): string | null {
  switch (outcome) {
    case "approved": return null;
    case "empty": return "Type the code the other device shows.";
    case "unknown_code": return "That code isn't valid or has expired. Check it, or get a new one on the other device.";
    case "disabled": return "Quick Connect is turned off on this Jellyfin server. An admin can turn it on in Dashboard → General.";
    case "signed_out": return "Jellyfin no longer accepts LumenPlay's sign-in. Sign in again, then try once more.";
    case "not_allowed": return "Your Jellyfin user isn't allowed to approve this code.";
    case "network": return "Couldn't reach the Jellyfin server.";
    case "failed": return `Jellyfin couldn't approve the code${status != null ? ` (HTTP ${status})` : ""}. If it was approved already, the other device is signed in.`;
  }
}
