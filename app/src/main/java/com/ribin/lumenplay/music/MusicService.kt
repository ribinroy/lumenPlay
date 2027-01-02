package com.ribin.lumenplay.music

import com.ribin.lumenplay.ui.music.noCoverBitmap
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.core.content.IntentCompat
import android.view.KeyEvent
import androidx.media3.session.MediaSessionService
import coil3.SingletonImageLoader
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.MainActivity
import com.ribin.lumenplay.R
import com.ribin.lumenplay.core.music.MusicPic
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.ui.components.ArtworkResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Keeps the process awake while music plays with LumenPlay out of sight, and shows it to the system: the
 * media notification, the lock screen, headset and media keys all come from its [MediaSession]. It owns no
 * music: [Music] plays with or without it. It starts when something plays and ends when the queue is gone
 * (Stop, Kids). Not exported: no other app can bind to it; the system talks to the session.
 */
@OptIn(UnstableApi::class)
class MusicService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val music = (application as LumenPlayApp).graph.music
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).setChannelName(R.string.music_channel).build().apply { setSmallIcon(R.drawable.ic_music_note) },
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val player = MusicSessionPlayer(music)
        val s = MediaSession.Builder(this, player).setId("lumenplay-music").setSessionActivity(open).setCallback(Keys(music)).build()
        session = s
        addSession(s)
        scope.launch { combine(music.player.state, music.player.queue, music.player.now, music.player.seeks) { _, _, _, _ -> }.collect { player.changed() } }
        scope.launch {
            music.player.now.map { it?.track?.pic }.distinctUntilChanged().collectLatest { pic ->
                player.cover = null
                player.cover = pictureOr(pic, { noCover() }) { jpeg(it) }
            }
        }
        scope.launch { music.player.state.first { it == PlayState.IDLE }; stopSelf() }
    }

    /** A Stop key ends the music as the bar's Stop does ("Undo" included); the notification swiped away only pauses it. */
    private class Keys(private val music: Music) : MediaSession.Callback {
        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
            if (key.keyCode != KeyEvent.KEYCODE_MEDIA_STOP || intent.getBooleanExtra(MediaNotification.NOTIFICATION_DISMISSED_EVENT_KEY, false)) return false
            if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) music.stop()
            return true
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        scope.cancel()
        session?.let { removeSession(it); it.release(); it.player.release() }
        session = null
        super.onDestroy()
    }

    private suspend fun jpeg(pic: MusicPic): ByteArray? {
        val graph = (application as LumenPlayApp).graph
        val server = graph.serverStore.read().sessions.firstOrNull { it.server.key == pic.serverKey } ?: return null
        val req = ArtworkResolver(mapOf(server.server.key to server)).coil(this, server.server, pic.art, COVER_PX, COVER_PX) ?: return null
        val r = SingletonImageLoader.get(this).execute(req.newBuilder().allowHardware(false).build()) as? SuccessResult ?: return null
        return withContext(Dispatchers.Default) { jpeg(r.image.toBitmap()) }
    }

    private fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()

    private var blank: ByteArray? = null
    /** The note the covers show without a picture, drawn when a song first needs it. */
    private suspend fun noCover(): ByteArray = blank ?: withContext(Dispatchers.Default) { jpeg(noCoverBitmap(COVER_PX)) }.also { blank = it }

    companion object {
        private const val COVER_PX = 480

        /** Something plays: be there for it. Only possible while LumenPlay is on screen or the service runs already; else the music goes without. */
        fun start(context: Context) {
            runCatching { context.startService(Intent(context, MusicService::class.java)) }
                .onFailure { if (BuildConfig.DEV_LOGS) Log.w("LumenMusic", "no service: ${it.javaClass.simpleName}") }
        }
    }
}

/** [pic]'s picture as [load] reads it; [none] without one, or when it can't be read. */
internal suspend fun <P : Any, R : Any> pictureOr(pic: P?, none: suspend () -> R, load: suspend (P) -> R?): R = pic?.let { load(it) } ?: none()
