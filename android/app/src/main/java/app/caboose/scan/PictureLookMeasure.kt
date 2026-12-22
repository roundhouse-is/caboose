package app.caboose.scan

import android.content.Context
import app.caboose.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

object PictureLookMeasure {
    private const val TAG = "CabooseLook"
    const val COULD_NOT_LOOK = "could not look"
    fun run(ctx: Context, dir: String) {
        val app = ctx.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            val files = File(dir).listFiles { f -> f.isFile && f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }?.sortedBy { it.name }.orEmpty()
            val counts = LinkedHashMap<String, Int>(); val s = Prefs.get(app).value
            for (f in files) {
                val outcome = runCatching { PaperPages.pictureJpeg(app, f) }.getOrNull()?.let { PictureLook.look(s, it) } ?: PictureLook.Outcome.CouldNotLook
                val (kind, sentence) = when (outcome) {
                    is PictureLook.Outcome.Stated -> outcome.look.kind to outcome.look.sentence
                    is PictureLook.Outcome.Plain -> PictureLook.UNSURE to ""
                    is PictureLook.Outcome.Refused, PictureLook.Outcome.CouldNotLook -> COULD_NOT_LOOK to ""
                }
                counts[kind] = (counts[kind] ?: 0) + 1
                android.util.Log.i(TAG, "LOOK file=${f.name} kind=$kind sentence=$sentence")
            }
            for ((k, n) in counts) android.util.Log.i(TAG, "LOOK total kind=$k n=$n")
        }
    }
}
