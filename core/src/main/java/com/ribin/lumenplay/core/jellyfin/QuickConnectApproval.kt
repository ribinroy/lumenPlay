package com.ribin.lumenplay.core.jellyfin

/**
 * Approving another device's Jellyfin Quick Connect code from LumenPlay (Settings → Servers →
 * Jellyfin → "Sign in a device"): the other device (Jellyfin web, a TV app, another LumenPlay)
 * shows a code; typing it here signs that device in as this LumenPlay's Jellyfin user.
 *
 * Pure rules — how a typed code is cleaned up, what the server's answer means, what the user is
 * told — shared with the web app (`tv/web/src/quickConnectApproval.ts`) and bound by
 * `spec/cases/quick-connect-approve.json`. The call itself is [JellyfinAuth.approveQuickConnect].
 *
 * Server side (Jellyfin `QuickConnectController.AuthorizeQuickConnect` / `QuickConnectManager`):
 * `POST /QuickConnect/Authorize?code=…` with the user's token → 200 `true`; an unknown or
 * expired code → 404; Quick Connect turned off → 401 "Quick connect is disabled" (the same status
 * as a revoked token, told apart by `GET /QuickConnect/Enabled`); no access to the user → 403;
 * a code that was already approved → a server error. Codes are 6 digits today; anything the
 * user typed is sent as cleaned up here (spaces / dashes dropped), never further validated.
 */
object QuickConnectApproval {
    enum class Outcome { APPROVED, EMPTY, UNKNOWN_CODE, DISABLED, SIGNED_OUT, NOT_ALLOWED, NETWORK, FAILED }

    /** One attempt's outcome; [status] = the HTTP status when the server answered. */
    data class Result(val outcome: Outcome, val status: Int? = null) {
        val approved: Boolean get() = outcome == Outcome.APPROVED

        /** What the sheet says (null once approved). */
        val message: String? get() = message(outcome, status)
    }

    /** "Sign in a device": the action on a signed-in Jellyfin server. */
    const val ACTION = "Sign in a device"
    const val TITLE = "Sign in another device"
    const val HINT = "On the other device choose Quick Connect, then type the code it shows."
    const val FIELD = "Quick Connect code"
    const val PLACEHOLDER = "123456"
    const val SUBMIT = "Approve"
    const val BUSY = "Approving…"
    const val DONE_TITLE = "Device signed in"
    const val DONE_TEXT = "The other device is now signed in to Jellyfin as you."

    /** The sheet's subtitle: [HINT] + who the device signs in as ([user] = the signed-in Jellyfin user's name). */
    fun hint(user: String?): String = "$HINT It signs in as ${user?.takeIf { it.isNotBlank() } ?: "your Jellyfin user"}."

    /** The code as sent: whitespace and dashes dropped, letters upper-cased ("482 913" → "482913"). */
    fun normalize(raw: String): String = raw.filterNot { it.isWhitespace() || it == '-' }.uppercase()

    /**
     * What an answer to `POST /QuickConnect/Authorize` means. [enabled] is the follow-up
     * `GET /QuickConnect/Enabled` after a 401 (null when not asked or it failed).
     */
    fun classify(status: Int, body: String, enabled: Boolean?): Outcome = when {
        status in 200..299 -> if (body.trim().equals("true", ignoreCase = true)) Outcome.APPROVED else Outcome.UNKNOWN_CODE
        status == 404 -> Outcome.UNKNOWN_CODE
        status == 401 -> if (enabled == false) Outcome.DISABLED else Outcome.SIGNED_OUT
        status == 403 -> Outcome.NOT_ALLOWED
        else -> Outcome.FAILED
    }

    /** The line the sheet shows for [outcome] (null for [Outcome.APPROVED]: the sheet shows its done state). [app]: whose sign-in it is. */
    fun message(outcome: Outcome, status: Int? = null, app: String = "LumenPlay"): String? = when (outcome) {
        Outcome.APPROVED -> null
        Outcome.EMPTY -> "Type the code the other device shows."
        Outcome.UNKNOWN_CODE -> "That code isn't valid or has expired. Check it, or get a new one on the other device."
        Outcome.DISABLED -> "Quick Connect is turned off on this Jellyfin server. An admin can turn it on in Dashboard → General."
        Outcome.SIGNED_OUT -> "Jellyfin no longer accepts $app's sign-in. Sign in again, then try once more."
        Outcome.NOT_ALLOWED -> "Your Jellyfin user isn't allowed to approve this code."
        Outcome.NETWORK -> "Couldn't reach the Jellyfin server."
        Outcome.FAILED -> "Jellyfin couldn't approve the code${status?.let { " (HTTP $it)" } ?: ""}. If it was approved already, the other device is signed in."
    }
}
