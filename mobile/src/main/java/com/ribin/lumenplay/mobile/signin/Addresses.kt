package com.ribin.lumenplay.mobile.signin

import com.ribin.lumenplay.core.net.trimUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Typed server addresses (same rules as the TV app's sign-in). Pure: JVM-tested. */
object Addresses {
    /** "192.168.0.20" → "http://192.168.0.20:8096"; an explicit scheme / port is kept. Null = not an address. */
    fun normalize(raw: String): String? {
        val t = raw.trim().trimEnd('/')
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        val withScheme = if ("://" in t) t else "http://$t"
        val url = withScheme.toHttpUrlOrNull() ?: return null
        if (url.scheme != "http" && url.scheme != "https") return null
        val hasPort = Regex("^[a-zA-Z]+://[^/]+:\\d+").containsMatchIn(withScheme)
        val port = if (hasPort || "://" in t) url.port else 8096
        return url.newBuilder().port(port).build().toString().trimUrl()
    }
}
