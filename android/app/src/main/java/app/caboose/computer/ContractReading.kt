package app.caboose.computer

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.serializer

/** Reads what a computer says. The iPhone app has the same rules, held by `computer/works.json`. */
object ContractReading {
    private val json = Json { ignoreUnknownKeys = true }
    private val whys = ComputerWhy.entries.map { it.string }.toSet()

    /** Null when it cannot be read: then the phone takes the state again. The decoder's own error is dropped, because it quotes names of files. */
    inline fun <reified T> read(text: String): T? = read(serializer<T>(), text)

    fun <T> read(type: KSerializer<T>, text: String): T? =
        runCatching { json.decodeFromJsonElement(type, known(json.parseToJsonElement(text))) }.getOrNull()

    /**
     * The contract may get another reason without another number, and one that this app does not know means `failed`. Otherwise one file
     * with a new reason would make the whole state unreadable. The end of a service has reasons of its own under the same name.
     */
    private fun known(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { (key, value) ->
            if (key == "content" && value is JsonObject && e.type() == "looked") looked(value)
            else if (key == "why" && "service" !in e && value is JsonPrimitive && value.isString && value.content !in whys) JsonPrimitive(ComputerWhy.Failed.string) else known(value)
        })
        is JsonArray -> JsonArray(e.map(::known))
        else -> e
    }

    private val looks = setOf("willLose", "inTheWay", "notLookedAt")
    private fun JsonElement.type() = ((this as? JsonObject)?.get("type") as? JsonPrimitive)?.content

    /** A look of a kind that this app does not know says nothing about its file, and the others still count. */
    private fun looked(e: JsonObject) = JsonObject(e.mapValues { (key, value) ->
        if (key == "files" && value is JsonArray) JsonArray(value.map { if (it.type() in looks) known(it) else JsonObject(mapOf("type" to JsonPrimitive("notLookedAt"))) }) else value
    })
}

/** What a phone may ask this computer for. A word that this app does not know is left out. */
enum class ComputerCan(val word: String) {
    Chat("chat"), Services("services"), Folders("folders"), Fetch("fetch"), Jobs("jobs"), Sort("sort"), LookInto("lookInto");

    companion object { fun read(words: List<String>): Set<ComputerCan> = entries.filterTo(mutableSetOf()) { it.word in words } }
}

/** What an old file had and the new one has not. A word that this app does not know is left out. */
enum class LeftBehind(val word: String) {
    Chapters("chapters"), Attachments("attachments"), FormFields("formFields"), ReadingMarks("readingMarks"), Signatures("signatures"), Media("media");

    companion object { fun read(words: List<String>?): Set<LeftBehind> = entries.filterTo(mutableSetOf()) { it.word in words.orEmpty() } }
}
