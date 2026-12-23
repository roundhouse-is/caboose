package app.caboose.folders

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Parses the shared entry vectors into stored folder entries, with every plan object kept as JSON text. */
object VectorEntries {
    fun of(o: JsonObject, folderId: Long = 1): FolderEntry {
        fun s(k: String) = o[k]?.let { if (it is JsonPrimitive) it.contentOrNull else null }.orEmpty()
        val plan = o["plan"]?.let { if (it is JsonObject) it.toString() else if (it is JsonPrimitive) it.contentOrNull.orEmpty() else "" }.orEmpty()
        val place = o["place"]?.let { if (it is JsonObject) it.toString() else if (it is JsonPrimitive) it.contentOrNull.orEmpty() else "" }.orEmpty()
        return FolderEntry(
            id = s("id").toLongOrNull() ?: 0L, folderId = folderId, kind = s("kind"), label = s("label"), words = s("words"),
            value = s("value"), quote = s("quote"), due = s("due"), source = s("source").ifBlank { FolderEntry.MAIL },
            sourceId = s("mail").toLongOrNull() ?: 0L, at = s("at").toLongOrNull() ?: 0L, doubt = s("doubt"),
            confirmed = o["confirmed"]?.jsonPrimitive?.booleanOrNull ?: false,
            replacedBy = s("replacedBy").toLongOrNull(), plan = plan, place = place,
        )
    }

    fun ofRows(a: JsonArray, folderId: Long = 1): List<FolderEntry> = a.map { of(it as JsonObject, folderId) }
}
