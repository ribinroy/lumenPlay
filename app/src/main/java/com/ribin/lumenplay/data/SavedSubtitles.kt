package com.ribin.lumenplay.data

import android.content.Context
import android.net.Uri
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.prefs.Languages
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Subtitle files earlier versions downloaded to this device (one folder per title, from the
 * OpenSubtitles search the app had before subtitle search moved to the servers). Read-only:
 * still offered as tracks of their titles; nothing new is written here.
 */
class SavedSubtitles(context: Context) {
    private val root = File(context.applicationContext.filesDir, "subtitles")

    /** Subtitles downloaded earlier for [item] (newest first). */
    fun saved(item: MediaItem): List<SubtitleTrack> {
        val dir = dirFor(item)
        val files = dir.listFiles { f -> f.name.endsWith(".srt") } ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.mapNotNull { track(dir, it.nameWithoutExtension) }
    }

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

    companion object {
        /** Track ids of these files (saved subtitle choices refer to them). */
        const val ID_PREFIX = "os:"
    }
}
