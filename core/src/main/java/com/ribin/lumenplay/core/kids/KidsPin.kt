package com.ribin.lumenplay.core.kids

import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The Kids PIN, kept only as a salted slow hash: `pbkdf2-sha256$<iterations>$<salt hex>$<hash hex>`
 * (the web app writes the same form). Four digits are few, so the wait after wrong tries
 * ([KidsTries]) and the encrypted storage matter as much as the hash.
 */
object KidsPin {
    const val LENGTH = 4
    const val ITERATIONS = 100_000
    private const val PREFIX = "pbkdf2-sha256"

    fun valid(pin: String) = pin.length == LENGTH && pin.all { it in '0'..'9' }

    /** Slow on purpose: call off the main thread. */
    fun hash(pin: String, salt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }, iterations: Int = ITERATIONS): String =
        "$PREFIX$$iterations$${hex(salt)}$${hex(derive(pin, salt, iterations))}"

    /** False for a wrong PIN and for a record that can't be read. */
    fun verify(pin: String, record: String?): Boolean {
        val p = record?.split('$') ?: return false
        if (!valid(pin) || p.size != 4 || p[0] != PREFIX) return false
        val iterations = p[1].toIntOrNull()?.takeIf { it in 1..10_000_000 } ?: return false
        val salt = unhex(p[2]) ?: return false
        val want = unhex(p[3])?.takeIf { it.size == 32 } ?: return false
        return MessageDigest.isEqual(derive(pin, salt, iterations), want)
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String): ByteArray? {
        if (s.isEmpty() || s.length % 2 != 0) return null
        return ByteArray(s.length / 2) { i -> (s.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null).toByte() }
    }
}

/**
 * Wrong PIN tries: five are free, then each further one waits longer. Stored, so a restart
 * doesn't clear it. A try is counted BEFORE the PIN is checked (killing the app mid-check
 * doesn't give it back); the right PIN starts over.
 */
data class KidsTries(val fails: Int = 0, val at: Long = 0L, val waitMs: Long = 0L) {
    /** One more try at [now]. */
    fun tried(now: Long) = KidsTries(fails + 1, now, waitAfter(fails + 1))

    /** How long until the next try is taken (a clock set back waits the full time again). */
    fun remainingMs(now: Long): Long = when {
        waitMs <= 0L -> 0L
        now < at -> waitMs
        else -> (waitMs - (now - at)).coerceAtLeast(0L)
    }

    fun encode(): String = buildJsonObject { put("fails", fails); put("at", at); put("waitMs", waitMs) }.toString()

    companion object {
        const val FREE = 5
        private val WAITS = longArrayOf(30_000L, 60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)

        fun waitAfter(fails: Int): Long = if (fails < FREE) 0L else WAITS[(fails - FREE).coerceAtMost(WAITS.size - 1)]

        fun decode(text: String?): KidsTries {
            if (text.isNullOrBlank()) return KidsTries()
            return runCatching {
                val o = Js.parseObject(text)
                KidsTries(o.int("fails")!!, o.long("at")!!, o.long("waitMs")!!)
            }.getOrElse { KidsTries(FREE, 0L, 0L) }
        }

        /** "30 s", "5 min", "1 h" (rounded up). */
        fun waitText(ms: Long): String {
            val s = (ms + 999L) / 1000L
            return when {
                s <= 90L -> "$s s"
                s < 3600L -> "${(s + 59L) / 60L} min"
                else -> "${(s + 3599L) / 3600L} h"
            }
        }
    }
}

/** The words both apps use (spec/cases/kids.json). */
object KidsCopy {
    const val NAME = "Kids"
    const val SECTION = "A profile that only shows titles up to an age you choose."
    const val HONEST = "This is a filter inside LumenPlay, not a lock on your server or on other apps."
    const val TOGGLE = "Kids profile"
    const val TOGGLE_SUMMARY = "Adds Kids to “Who's watching?”. Leaving it needs the PIN."
    const val AGE = "Highest age rating"
    const val AGE_SUMMARY = "Titles rated for older viewers are hidden."
    const val UNRATED = "Show titles without a rating"
    const val UNRATED_SUMMARY = "Includes ratings LumenPlay doesn't recognise. Off: they stay hidden."
    const val CHANGE_PIN = "Change PIN"
    const val SWITCH = "Switch to Kids"
    const val SWITCH_SUMMARY = "Hand over the remote: Settings and other profiles then need the PIN."
    const val ENTER = "Enter the Kids PIN"
    const val CHOOSE = "Choose a PIN"
    const val CHOOSE_SUB = "4 digits. You need it to leave Kids."
    const val AGAIN = "Enter it again"
    const val AGAIN_SUB = "The same 4 digits"
    const val MISMATCH = "The PINs don't match. Choose one again."
    const val WRONG = "Wrong PIN. Try again."
    const val FORGOT = "Forgot PIN?"
    const val FORGOT_TITLE = "Remove Kids?"
    const val FORGOT_TEXT = "Without the PIN, Kids can only be removed by signing out of all servers. You then sign in again."
    const val FORGOT_ACTION = "Sign out and remove Kids"
    const val BLOCKED = "This title isn't available in Kids."
    const val BROKEN = "The Kids setup can't be read on this device."
    const val PIN_PROFILE = "Kids can't be set up from a profile with its own PIN. Switch to another profile first."

    fun wait(ms: Long) = "Too many tries. Wait ${KidsTries.waitText(ms)}."
}
