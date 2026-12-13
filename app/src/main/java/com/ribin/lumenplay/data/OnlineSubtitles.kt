package com.ribin.lumenplay.data

import android.content.Context
import android.net.Uri
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.store.SubtitleAccountStore
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.core.subtitles.OpenSubtitlesAccount
import com.ribin.lumenplay.core.subtitles.OpenSubtitlesClient
import com.ribin.lumenplay.core.subtitles.SubtitleQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * On-demand subtitles for the player: search / download through OpenSubtitles.com and keep
 * the files on this device (one folder per title), so a downloaded subtitle is offered again
 * the next time the title plays. Nothing is ever uploaded to Plex or Jellyfin.
 */
class OnlineSubtitles(context: Context, private val accounts: SubtitleAccountStore) {
    private val root = File(context.applicationContext.filesDir, "subtitles")

    /** One client per account (keeps the sign-in token while the account is unchanged). */
    @Volatile private var cached: Pair<OpenSubtitlesAccount, OpenSubtitlesClient>? = null

    private fun clientFor(stored: OpenSubtitlesAccount): OpenSubtitlesClient {
        val a = effective(stored)
        return cached?.takeIf { it.first == a }?.second
            ?: OpenSubtitlesClient(a, USER_AGENT).also { cached = a to it }
    }

    /** True when the build carries LumenPlay's own key (no setup needed). */
    val hasBuiltInKey: Boolean get() = BuildConfig.OPENSUBTITLES_API_KEY.isNotBlank()

    /** A key entered in Settings wins; otherwise the built-in one. */
    fun effective(a: OpenSubtitlesAccount): OpenSubtitlesAccount =
        if (a.apiKey.isBlank()) a.copy(apiKey = BuildConfig.OPENSUBTITLES_API_KEY) else a

    suspend fun configured(): Boolean = effective(accounts.read()).configured

    suspend fun search(item: MediaItem, languages: List<String>): List<OnlineSubtitle> =
        clientFor(accounts.read()).search(SubtitleQuery.of(item), languages)

    /** Download [s] for [item], store it, and return it as a playable local track. */
    suspend fun download(item: MediaItem, s: OnlineSubtitle): SubtitleTrack {
        val d = clientFor(accounts.read()).download(s.fileId)
        return withContext(Dispatchers.IO) {
            val dir = dirFor(item).apply { mkdirs() }
            File(dir, "${s.fileId}.srt").writeText(d.text, Charsets.UTF_8)
            File(dir, "${s.fileId}.json").writeText(
                JSONObject().put("lang", s.languageCode).put("release", s.release).put("hi", s.hearingImpaired).toString(),
            )
            dir.setLastModified(System.currentTimeMillis())
            prune()
            track(dir, s.fileId.toString()) ?: error("saved subtitle unreadable")
        }
    }

    /** Subtitles downloaded earlier for [item] (newest first). */
    fun saved(item: MediaItem): List<SubtitleTrack> {
        val dir = dirFor(item)
        val files = dir.listFiles { f -> f.name.endsWith(".srt") } ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.mapNotNull { track(dir, it.nameWithoutExtension) }
    }

    /** Check an account before saving it: null = fine, else a message. */
    suspend fun verify(a: OpenSubtitlesAccount): String? =
        runSuspendCatching { OpenSubtitlesClient(effective(a), USER_AGENT).verify() }.exceptionOrNull()?.let { it.message ?: "Couldn't reach OpenSubtitles." }

    private fun track(dir: File, id: String): SubtitleTrack? {
        val srt = File(dir, "$id.srt").takeIf { it.isFile } ?: return null
        val meta = runCatching { JSONObject(File(dir, "$id.json").readText()) }.getOrNull()
        val code = meta?.optString("lang")?.takeIf { it.isNotBlank() }
        return SubtitleTrack(
            id = "$ID_PREFIX$id",
            ordinal = -1,
            codec = "srt",
            language = Languages.normalize(code) ?: code,
            languageName = code,
            title = meta?.optString("release")?.takeIf { it.isNotBlank() },
            isHearingImpaired = meta?.optBoolean("hi") == true,
            external = true,
            localUri = Uri.fromFile(srt).toString(),
        )
    }

    private fun dirFor(item: MediaItem): File {
        val h = MessageDigest.getInstance("SHA-1").digest(item.key.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
        return File(root, h)
    }

    /** Keep the most recently used [MAX_TITLES] titles' folders. */
    private fun prune() {
        val dirs = root.listFiles { f -> f.isDirectory } ?: return
        if (dirs.size <= MAX_TITLES) return
        dirs.sortedByDescending { it.lastModified() }.drop(MAX_TITLES).forEach { it.deleteRecursively() }
    }

    companion object {
        const val ID_PREFIX = "os:"
        private const val MAX_TITLES = 100
        private val USER_AGENT = "LumenPlay v${BuildConfig.VERSION_NAME}"
    }
}
