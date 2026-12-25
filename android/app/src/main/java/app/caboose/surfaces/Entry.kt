package app.caboose.surfaces

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.caboose.ui.MAX_ATTACH
import app.caboose.widget.WidgetSync
import java.io.File
import kotlin.concurrent.thread

/** A file that comes at once needs no note, so it shows only when the fetch takes longer. */
private const val FETCH_NOTE_MS = 700L

/**
 * Trampoline for the share sheet and for text selection ("Summarise", "Ask Caboose", "Keep in About me").
 * It hands the content to the chat as a draft and finishes. The user reads it and presses send.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = intent
        val mode = when (i?.component?.className?.substringAfterLast('.')) {
            "SummariseAlias" -> Handoff.SUMMARISE
            "SaveAlias" -> Handoff.SAVE
            else -> Handoff.ASK
        }
        val text = i?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            ?: Handoff.titled(i?.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString().orEmpty(), i?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())
        val streams = if (i == null) emptyList() else streams(i)
        if (streams.isEmpty()) { finishWith(Handoff.start(mode, text)); return }
        // A file from a cloud app is fetched now, and until then there is nothing on the screen.
        window.decorView.postDelayed({ if (!isFinishing) say("Getting what you shared…") }, FETCH_NOTE_MS)
        // The grant on a shared picture or file ends with this activity, so keep a private copy for the chat.
        thread {
            // Only what an app hands over, never a path, which could name a file of Caboose itself.
            val got = streams.take(MAX_ATTACH).mapNotNull { stream -> runCatching {
                require(stream.scheme == "content")
                val f = File(cacheDir, "${app.caboose.agent.TempChat.SHARED}${System.nanoTime()}")
                runCatching { contentResolver.openInputStream(stream)!!.use { inp -> f.outputStream().use { inp.copyTo(it) } } }.onFailure { f.delete() }.getOrThrow()
                SharedFile(Uri.fromFile(f), runCatching {
                    contentResolver.query(stream, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.getOrNull() ?: stream.lastPathSegment?.substringAfterLast('/') ?: "file", contentResolver.getType(stream) ?: i?.type)
            }.getOrNull() }
            val (images, files) = got.partition { it.mime?.startsWith("image/") == true }
            runOnUiThread {
                Handoff.missed(streams.size, got.size, MAX_ATTACH)?.let(::say)
                finishWith(Handoff.start(mode, text, images.map { it.uri }, files))
            }
        }
    }

    private fun say(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()

    private fun streams(i: Intent): List<Uri> = if (i.action == Intent.ACTION_SEND_MULTIPLE)
        (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
    else listOfNotNull(if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM))

    private fun finishWith(p: Prefill) {
        Handoff.offer(p)
        startActivity(Links.open(this))
        finish()
    }
}

@android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
private fun TileService.open(intent: Intent) {
    if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
}

/** Opens a new chat with the keyboard up. What was being written stays. */
class AskTile : TileService() {
    override fun onStartListening() { qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() } }
    override fun onClick() {
        Handoff.offer(Prefill(""))
        open(Links.open(this))
    }
}

/** Opens Live. It is grey when the server has no models for it, as the widget then has no button. */
class LiveTile : TileService() {
    override fun onStartListening() { qsTile?.apply { state = if (WidgetSync.live(this@LiveTile)) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE; updateTile() } }
    override fun onClick() {
        open(Links.open(this, WidgetSync.LIVE_LINK))
    }
}
