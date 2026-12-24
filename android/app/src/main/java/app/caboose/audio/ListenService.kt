package app.caboose.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.caboose.R
import app.caboose.surfaces.Links
import app.caboose.turns.Away
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps what [Listen] plays going with the screen off and the app in the background, and gives it controls on the lock screen, in the
 * notice and on a headset. It is in front while something plays, and only shows the notice while it is paused.
 */
class ListenService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var session: MediaSession
    private var front = false

    private val noisy = object : BroadcastReceiver() {
        // A headset that is pulled out would play the rest out loud.
        override fun onReceive(c: Context, i: Intent) { if (i.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) Listen.pause() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "Caboose").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Listen.resume(this@ListenService)
                override fun onPause() = Listen.pause()
                override fun onStop() = Listen.stop(this@ListenService)
                override fun onSeekTo(pos: Long) = Listen.seek(pos)
                override fun onFastForward() = Listen.skip(SKIP_MS)
                override fun onRewind() = Listen.skip(-SKIP_MS)
            })
            isActive = true
        }
        ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch {
            Listen.now.map { n -> n?.chat.let { if (it != asked) { quiet = it != null && Away.underLock(this@ListenService, it); asked = it } }; n?.let(::shown) }.distinctUntilChanged().collect { show(it) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android ends an app that does not come to the front soon after it was asked to, also when there is nothing to play any more.
        front(notice(Listen.now.value?.let(::shown) ?: Shown("", false, 0, 0, false, 0)))
        when (intent?.action) {
            TOGGLE -> Listen.toggle(this)
            STOP -> Listen.stop(this)
        }
        if (Listen.now.value == null) stop()
        return START_NOT_STICKY
    }

    /** The place in it is told when it plays, pauses or jumps. In between the lock screen counts on by itself. */
    private data class Shown(val title: String, val playing: Boolean, val length: Long, val paused: Long, val making: Boolean, val jumps: Int)
    /** Whether the chat [asked] is under the lock. The controls stand on the lock screen, so they do not name what is read from it. */
    private var quiet = false
    private var asked: String? = null
    private fun shown(n: Listen.Now) = Shown(if (n.chat == null || n.chat == asked && !quiet) n.title else "", n.playing, n.length / SECOND, if (n.playing) -1 else n.at, n.making, n.jumps)

    private fun show(s: Shown?) {
        if (s == null) { stop(); return }
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, s.title.ifBlank { "Caboose" }).putString(MediaMetadata.METADATA_KEY_ARTIST, "Caboose")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, s.length * SECOND).build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND)
            .setState(if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, Listen.now.value?.at ?: 0, if (s.playing) Listen.speed.value else 0f).build())
        val n = notice(s)
        if (s.playing) front(n)
        else {
            // Paused, the notice stays and can be swiped away.
            if (front) { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH); front = false }
            getSystemService(NotificationManager::class.java).notify(ID, n)
        }
    }

    private fun front(n: Notification) {
        try { ServiceCompat.startForeground(this, ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK); front = true }
        catch (_: Exception) { getSystemService(NotificationManager::class.java).notify(ID, n) }
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); front = false
        getSystemService(NotificationManager::class.java).cancel(ID)
        stopSelf()
    }

    private fun notice(s: Shown): Notification {
        channel(this)
        fun act(action: String, code: Int) = PendingIntent.getService(this, code, Intent(this, ListenService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val chat = Listen.now.value?.chat
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(s.title.ifBlank { "Caboose" })
            .setContentText(if (s.making) "Still making the rest" else null)
            .setContentIntent(if (chat != null) Links.chat(this, ID, chat) else Links.app(this, ID))
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true).setShowWhen(false)
            .setDeleteIntent(act(STOP, ID + 2))
            .addAction(Notification.Action.Builder(null, if (s.playing) "Pause" else "Play", act(TOGGLE, ID + 1)).build())
            .addAction(Notification.Action.Builder(null, "Stop", act(STOP, ID + 2)).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { unregisterReceiver(noisy) }
        session.isActive = false; session.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "listen"
        private const val ID = 7831
        private const val TOGGLE = "app.caboose.listen.TOGGLE"
        private const val STOP = "app.caboose.listen.STOP"
        const val SKIP_MS = 15_000L
        private const val SECOND = 1_000L

        private fun channel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Playing", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while Caboose plays a page, a file or a clip"; setShowBadge(false) })

        /** Android may refuse while the app is in the background. The sound goes on then for as long as Android lets it. */
        fun start(ctx: Context) { runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, ListenService::class.java)) } }
    }
}
