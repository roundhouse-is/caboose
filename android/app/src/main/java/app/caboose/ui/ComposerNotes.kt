package app.caboose.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What was picked from the menu for the next message, in the words of the line above the text box. Null when the app decides by itself. */
fun pickedLine(mode: String): String? = when (mode) {
    "Search" -> "Searches the web first"
    "Phone" -> "Does it on this phone"
    "Image" -> "Makes a picture of your words"
    "Research" -> "Plans the research first"
    "Audio" -> "Speaks your words in a clip"
    else -> null
}

/** Why the attachments cannot go with the pick, or null. Shown above the text box, and nothing is sent until it is solved. */
fun attachNote(mode: String, attached: Int): String? =
    if (attached > 0 && mode in setOf("Research", "Audio")) "${if (mode == "Audio") "A clip" else "Research"} does not use attachments. Remove them, or take back the pick." else null

/** Whether Read answers aloud and the Auto mode switch share one line. With large text or in a narrow window the first one is in the menu. */
fun bothFit(width: Float, fontScale: Float): Boolean = width >= 130 + 180 * fontScale

fun photoNote(bad: Int): String = if (bad == 1) "That photo could not be read." else "$bad photos could not be read."

/** Reads only the size of the picture. A file that is broken further in is found when it is sent. */
suspend fun readablePhoto(ctx: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        o.outWidth > 0
    }.getOrDefault(false)
}

/** [items] as saved by [save], or the ones that could not be. Either every photo of a message goes or none does. */
internal fun <T> allOrBad(items: List<T>, save: (T) -> String?, undo: (String) -> Unit): Pair<List<String>, List<T>> {
    val made = items.map { it to save(it) }
    val bad = made.filter { it.second == null }.map { it.first }
    val paths = made.mapNotNull { it.second }
    if (bad.isNotEmpty()) { paths.forEach(undo); return emptyList<String>() to bad }
    return paths to bad
}
