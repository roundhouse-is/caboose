package app.caboose.surfaces

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.caboose.MainActivity
import java.io.File
import kotlin.concurrent.thread

/**
 * Trampoline for the share sheet and for text selection ("Summarise", "Ask Caboose", "Save to memory").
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
        val text = (i?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: i?.getCharSequenceExtra(Intent.EXTRA_TEXT))?.toString().orEmpty()
        val stream: Uri? = if (Build.VERSION.SDK_INT >= 33) i?.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i?.getParcelableExtra(Intent.EXTRA_STREAM)
        val isImage = i?.type?.startsWith("image/") == true && stream != null
        if (!isImage) { finishWith(Prefill(Handoff.compose(mode, text), null, true)); return }
        // The grant on a shared image ends with this activity, so keep a private copy for the chat.
        thread {
            val copy = runCatching {
                val f = File(cacheDir, "${app.caboose.agent.TempChat.SHARED}${System.nanoTime()}")
                contentResolver.openInputStream(stream!!)!!.use { inp -> f.outputStream().use { inp.copyTo(it) } }
                Uri.fromFile(f)
            }.getOrNull()
            runOnUiThread { finishWith(Prefill(Handoff.compose(mode, text), copy, true)) }
        }
    }

    private fun finishWith(p: Prefill) {
        Handoff.offer(p)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}

@android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
private fun TileService.open(intent: Intent) {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
}

/** Opens a new chat with the keyboard up. */
class AskTile : TileService() {
    override fun onStartListening() { qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() } }
    override fun onClick() {
        Handoff.offer(Prefill("", null, true))
        open(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}

/** Opens Live. The turntable starts when the user taps it, as always. */
class LiveTile : TileService() {
    override fun onStartListening() { qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() } }
    override fun onClick() {
        open(Intent(Intent.ACTION_VIEW, Uri.parse("is.roundhouse.caboose://live"), this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
