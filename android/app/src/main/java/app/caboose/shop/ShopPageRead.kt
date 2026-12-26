package app.caboose.shop

import android.content.Context
import app.caboose.folders.FolderDesk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** One separate request with no tools reads a page's visible text into fields checked against that text. */
object ShopPageRead {
    suspend fun ask(ctx: Context, text: String): PageRead.Result? = json(ctx, PageRead.ASK, PageRead.input(text))?.let { PageRead.accept(text, it) }

    /** The JSON object of the model's answer, or null when none came. */
    suspend fun json(ctx: Context, ask: String, input: String): JsonObject? {
        val raw = runCatching { FolderDesk.work(ctx).model().ask(ask, input) }.getOrNull() ?: return null
        return runCatching {
            val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
            if (from < 0 || to < from) null else Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject
        }.getOrNull()
    }
}
