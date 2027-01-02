package com.ribin.lumenplay.cast

import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.kids.KidsBlockedException
import com.ribin.lumenplay.core.cast.CastMedia
import com.ribin.lumenplay.core.cast.CastPlan
import com.ribin.lumenplay.core.cast.CastStreams
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.PlaybackReporter
import com.ribin.lumenplay.core.playback.ResumePolicy
import com.ribin.lumenplay.core.playback.StartDecision
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.VideoDecoder
import com.ribin.lumenplay.core.player.ProgressReporter
import com.ribin.lumenplay.core.cast.CastFormats
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.ui.player.PlayerText
import com.ribin.lumenplay.ui.player.TitleResolver

/** A title ready for the receiver: what to load, and where its reports go. */
class CastJob(
    val media: CastMedia,
    val item: MediaItem,
    val session: ServerSession,
    /** Progress / stopped to the owning server (null: Settings → Sync progress off, or no write access). */
    val reporter: PlaybackReporter?,
)

/** Thrown with a sentence for the user ("Couldn't cast …"). */
class CastFailure(message: String) : Exception(message)

/**
 * Prepares a title for a Cast receiver with the same steps as local playback: the title from
 * its server, the version + tracks [TitleResolver] picks (Settings' languages, the subtitle
 * chosen last time) — judged by what a receiver plays ([RECEIVER]) — the resume point
 * ([ResumePolicy]; "Ask" resumes, there's no dialog on the TV), then [CastPlan] / [CastStreams].
 */
class CastLauncher(private val graph: AppGraph) {
    /**
     * [positionMs] = [ResumePolicy.AUTO] for the saved position. [audio] / [subtitle] override the
     * picked tracks (a hand-over from the phone's player: what was playing there); [keepSubtitle]
     * = true makes a null [subtitle] mean "off" rather than "pick one".
     */
    suspend fun prepare(item: MediaItem, positionMs: Long, audio: AudioTrack? = null, subtitle: SubtitleTrack? = null, keepSubtitle: Boolean = false): CastJob {
        val servers = graph.serverStore.read()
        val s = servers.sessions.firstOrNull { it.server.key == item.server.key }
            ?: throw CastFailure("This server isn't set up any more.")
        val repo = graph.playback()
        val loaded = repo.load(s, item.id).getOrElse { throw CastFailure(if (it is KidsBlockedException) KidsCopy.BLOCKED else "Couldn't load this title from ${s.server.name}.") }
        val settings = graph.settings.read()
        val res = TitleResolver(graph).resolve(s, item.id, loaded, settings, RECEIVER, item.fileId) ?: throw CastFailure("This title has no playable file.")
        val src = res.src
        val a = audio?.let { want -> src.audio.firstOrNull { it.id == want.id } } ?: res.audio
        val sub = if (keepSubtitle) subtitle?.let { want -> src.subtitles.firstOrNull { it.id == want.id } } else res.subtitle
        val m = res.loaded.item
        val duration = src.durationMs ?: m.durationMs
        val start = when (val d = ResumePolicy.start(positionMs, m.resumePositionMs, duration, settings.playback.resume)) {
            is StartDecision.At -> d.positionMs
            is StartDecision.Ask -> d.resumeMs
        }
        val decision = CastPlan.decide(CastPlan.input(s.server.kind, src, a, sub))
        val identity = graph.identity()
        // Plex: a transient token for the receiver where the server gives one
        val token = (s as? PlexSession)?.let { CastStreams.plexTransientToken(it, identity) } ?: s.token
        val media = CastStreams.build(
            session = s, serverKey = s.server.key, item = res.loaded, source = src, audio = a, subtitle = sub,
            decision = decision, startMs = start, playSessionId = ProgressReporter.newSessionId(), identity = identity,
            token = token, isLocal = PlaybackRepository.isLocal(s), title = PlayerText.title(m), subtitleLine = PlayerText.subtitle(m),
        )
        val sync = settings.servers.reportProgress && servers.config(s.server.kind)?.capabilities?.canWrite == true
        return CastJob(media, m, s, repo.reporter(s, enabled = sync && m.type != com.ribin.lumenplay.core.model.MediaType.OTHER))
    }

    companion object {
        /** What a Default Media Receiver decodes (for picking the version that casts best). */
        val RECEIVER = DeviceCaps(
            video = mapOf("h264" to VideoDecoder("h264", CastFormats.MAX_WIDTH, CastFormats.MAX_HEIGHT)),
            audioDecoders = CastFormats.AUDIO,
            maxPcmChannels = CastFormats.AUDIO_CHANNELS,
            displayMaxHeight = CastFormats.MAX_HEIGHT,
        )
    }
}
