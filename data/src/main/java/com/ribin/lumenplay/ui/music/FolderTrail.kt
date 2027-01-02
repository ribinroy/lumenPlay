package com.ribin.lumenplay.ui.music

import android.net.Uri
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.Folder
import com.ribin.lumenplay.core.music.MusicRef

/** A folder and those above it, as the page's route has them: id/title/id/title…, each encoded. */
object FolderTrail {
    fun write(trail: List<Folder>): String = trail.joinToString("/") { "${Uri.encode(it.ref.id)}/${Uri.encode(it.title)}" }
    fun read(serverKey: String, text: String): List<Folder> {
        val kind = ServerKind.entries.firstOrNull { it.name == serverKey.substringBefore(':') } ?: return emptyList()
        return text.split('/').map(Uri::decode).chunked(2).filter { it.size == 2 }.map { (id, title) -> Folder(MusicRef(kind, serverKey.substringAfter(':'), id), title) }
    }
}
