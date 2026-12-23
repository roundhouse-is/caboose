package app.caboose.scan

import android.content.Context
import app.caboose.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Locale

object PictureLookMeasure {
    private const val TAG = "CabooseLook"
    const val COULD_NOT_LOOK = "could not look"
    private data class Expected(val kind: String, val lines: List<String>)

    private fun expected(dir: File): Map<String, Expected> = runCatching {
        val root = Json.parseToJsonElement(File(dir, "words.json").readText()).jsonObject
        root.mapValues { (_, v) ->
            val o = v.jsonObject
            Expected(o["kind"]!!.jsonPrimitive.content, o["lines"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty())
        }
    }.getOrDefault(emptyMap())

    internal fun tokens(lines: List<String>): List<String> = lines.flatMap { it.trim().split(Regex("\\s+")) }
        .map { it.trim { ch -> !ch.isLetterOrDigit() }.lowercase() }.filter { it.isNotEmpty() }

    internal fun cameBack(expected: List<String>, got: List<String>): Int {
        val left = got.toMutableList(); var n = 0
        for (w in expected) if (left.remove(w)) n++
        return n
    }

    fun run(ctx: Context, dir: String) {
        val app = ctx.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            val base = File(dir)
            val files = base.listFiles { f -> f.isFile && f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }?.sortedBy { it.name }.orEmpty()
            val expected = expected(base)
            val counts = LinkedHashMap<String, Int>(); val s = Prefs.get(app).value
            val looker = PaperServer.eyes(s)
            val model = (looker as? PaperServer.Eyes.Model)?.id ?: "none"
            val role = (looker as? PaperServer.Eyes.Model)?.role ?: "none"
            for (f in files) {
                val started = System.nanoTime()
                val outcome = runCatching { PaperPages.pictureJpeg(app, f) }.getOrNull()?.let { PictureLook.look(s, it) } ?: PictureLook.Outcome.CouldNotLook
                val seconds = String.format(Locale.US, "%.2f", (System.nanoTime() - started) / 1_000_000_000.0)
                val (kind, sentence, lines) = when (outcome) {
                    is PictureLook.Outcome.Stated -> Triple(outcome.look.kind, outcome.look.sentence, outcome.look.lines)
                    is PictureLook.Outcome.Plain -> Triple(PictureLook.UNSURE, "", emptyList<String>())
                    is PictureLook.Outcome.Refused, PictureLook.Outcome.CouldNotLook -> Triple(COULD_NOT_LOOK, "", emptyList<String>())
                }
                counts[kind] = (counts[kind] ?: 0) + 1
                val want = expected[f.name]
                val words = if (want != null && want.kind in setOf(PictureLook.PAPER, PictureLook.SCREEN, PictureLook.LABEL)) {
                    val total = tokens(want.lines)
                    " words=${cameBack(total, tokens(lines))}/${total.size}"
                } else ""
                android.util.Log.i(TAG, "LOOK file=${f.name} kind=$kind sentence=$sentence model=$model role=$role seconds=$seconds$words")
            }
            for ((k, n) in counts) android.util.Log.i(TAG, "LOOK total kind=$k n=$n")
        }
    }
}
