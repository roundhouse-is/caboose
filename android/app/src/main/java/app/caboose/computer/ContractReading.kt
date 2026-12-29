package app.caboose.computer

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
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
     * Every number is brought into its limits and every name is made fit to be shown, here and nowhere else. Ids and paths stay as they are,
     * because the computer gets them back: see [RequestId.fits] and [shown].
     *
     * The contract may get another word or another kind of thing without another number. One that this app does not know becomes the one that
     * says least, which is the one that the computer itself puts there for an older phone. Otherwise one file with a new reason would make the
     * whole state unreadable. A work of such a kind is left out, and so is a part of a page. A question never is, because the computer waits for an answer: see [NOT_KNOWN].
     *
     * An AI is switched off only when the computer says `true`. Anything else there is the same as nothing.
     */
    fun known(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { (key, value) ->
            if (key == SWITCHED_OFF) value.takeIf { it is JsonPrimitive && !it.isString && it.content == "true" } ?: JsonNull
            else if (value is JsonPrimitive && !value.isString && value.doubleOrNull != null) number(key, value)
            else if (key in TEXTS && value is JsonPrimitive && value.isString) JsonPrimitive(ComputerText.clean(value.content, most(key, e)))
            else if (key in TEXTS && value is JsonArray) JsonArray(value.map { if (it is JsonPrimitive && it.isString) JsonPrimitive(ComputerText.clean(it.content, ComputerText.FILE)) else known(it) })
            else if (key == "content" && value is JsonObject && e.type() == "looked") looked(value)
            else if (key == "why" && "service" !in e && "at" !in e && value is JsonPrimitive && value.isString && value.content !in whys) JsonPrimitive(ComputerWhy.Failed.string)
            else if (key == "works" && value is JsonArray) JsonArray(value.map(::known).filter { reads(serializer<ComputerWork>(), it) })
            // A number that is left out here is one that nobody can press.
            else if (key == "things" && value is JsonArray) JsonArray(value.map(::known).filter { reads(serializer<ComputerWebThing>(), it) })
            else least(key, e)?.let { l -> known(value).takeIf { it is JsonNull || reads(l.type, it) } ?: l.instead } ?: known(value)
        })
        is JsonArray -> JsonArray(e.map(::known))
        else -> e
    }

    private fun reads(type: KSerializer<*>, e: JsonElement) = runCatching { json.decodeFromJsonElement(type, e) }.isSuccess

    /** Stands for a question of a kind that this app does not know: one about a service that has no id and no name, which no computer sends. */
    val NOT_KNOWN: ComputerAskAbout = ComputerAskAbout.UseService(ComputerAskAboutUseServiceInner("", ""))

    private class Least<T>(val type: KSerializer<T>, instead: T) { val instead = json.encodeToJsonElement(type, instead) }
    private val nobody = Least(serializer<ComputerDoer>(), ComputerDoer.Nobody); private val noAnswer = Least(serializer<ComputerEnded>(), ComputerEnded.NoAnswer)
    private val leasts = mapOf("system" to Least(serializer(), ComputerSystem.Linux), "may" to Least(serializer<ComputerMay>(), ComputerMay.OnlyAi),
        "whose" to Least(serializer<ComputerWhose>(), ComputerWhose.Everyone(ComputerWhoseEveryoneInner())), "about" to Least(serializer(), NOT_KNOWN),
        "answers" to nobody, "photos" to nobody, "voice" to nobody, "aloud" to nobody, "pictures" to nobody, "decisions" to nobody, "search" to nobody,
        // Without a word for where it stands only its name is shown. Whatever was not searched, it says that something was not.
        "runs" to Least(serializer<ComputerRuns?>(), null), "notAll" to Least(serializer(), ComputerNotAll.Place))
    private val end = Least(serializer(), ComputerTerminalEnd.ByItself)
    private val aiState = Least(serializer<ComputerAiState>(), ComputerAiState.Nobody)
    /** Some of these names have another meaning elsewhere, so it counts what stands beside them. No page shows why a service ended. */
    private fun least(key: String, of: JsonObject): Least<*>? = when (key) {
        "state" -> aiState.takeIf { "answers" in of }
        "ended", "why" -> noAnswer.takeIf { "service" in of } ?: end.takeIf { key == "why" && "at" in of }
        else -> leasts[key]
    }

    /** The one name of a field that this app looks for by itself. */
    private val SWITCHED_OFF = ComputerAi::computerSwitchedOff.name
    /** What is only shown. `from` and `to` are texts where a file is moved. */
    private val TEXTS = setOf("name", "thing", "place", "inside", "title", "note", "by", "from", "to", "words", "app", "language", "host")
    /** A file has a longer name than a person or a computer. */
    private fun most(key: String, of: JsonObject) =
        if (key in setOf("thing", "by") || key == "name" && listOf("path", "sha256", "file").none { it in of }) ComputerText.NAME else ComputerText.FILE

    private val times = setOf("until", "undoUntil", "at", "started", "changed", "leaves", "from", "to", "signedIn", "asksAgain")
    private val large = setOf("bytes", "bytesBefore", "news", "n", "next")
    private fun number(key: String, value: JsonPrimitive): JsonPrimitive {
        val most = when (key) {
            // The last second of the year 9999, seven days, and a place in a queue that nobody waits for.
            in times -> 253_402_300_799
            "seconds" -> 7 * 24 * 60 * 60L
            "place" -> 99
            in large -> (1L shl 53) - 1
            else -> Int.MAX_VALUE.toLong()
        }
        return JsonPrimitive((value.longOrNull ?: value.double.toLong()).coerceIn(0, most))
    }

    private val looks = setOf("willLose", "inTheWay", "notLookedAt")
    private fun JsonElement.type() = ((this as? JsonObject)?.get("type") as? JsonPrimitive)?.content

    /** A look of a kind that this app does not know says nothing about its file, and the others still count. */
    private fun looked(e: JsonObject) = JsonObject(e.mapValues { (key, value) ->
        if (key == "files" && value is JsonArray) JsonArray(value.map { if (it.type() in looks) known(it) else JsonObject(mapOf("type" to JsonPrimitive("notLookedAt"))) }) else value
    })
}

/** Text of the computer as it may be shown: one line, nothing that turns the direction or cannot be seen, and not without end. */
object ComputerText {
    const val NAME = 80
    /** The longest name of a file on most systems. */
    const val FILE = 255

    fun clean(text: String, most: Int): String {
        val out = StringBuilder()
        text.codePoints().forEach { c ->
            // Emoji and some languages need the two joiners.
            if (c in 9..13 || c == 0x85 || Character.isSpaceChar(c)) { if (out.isNotEmpty() && !out.endsWith(' ')) out.append(' ') }
            else if (c == 0x200C || c == 0x200D || Character.getType(c) != Character.CONTROL.toInt() && Character.getType(c) != Character.FORMAT.toInt()) out.appendCodePoint(c)
        }
        val line = out.trimEnd().toString()
        return if (line.codePointCount(0, line.length) <= most) line else line.substring(0, line.offsetByCodePoints(0, most - 1)).trimEnd() + "\u2026"
    }
}

/** For the eye. The computer gets [ComputerPick.path] back as it came. */
val ComputerPick.shown get() = ComputerText.clean(path, ComputerText.FILE)
val ComputerItem.shown get() = ComputerText.clean(path, ComputerText.FILE)

/** What a phone may ask this computer for. A word that this app does not know is left out. */
enum class ComputerCan(val word: String) {
    Chat("chat"), Services("services"), Folders("folders"), Fetch("fetch"), Jobs("jobs"), Sort("sort"),
    /** Sorting a folder inside a shared one, or in Caboose's own. */
    SortInside("sortInside"),
    LookInto("lookInto"),
    /** Reading the websites that somebody added there. */
    Websites("websites"),
    /** Typing and pressing on them. */
    ActOnWebsites("actOnWebsites"),
    /** Saying on which of them somebody signed in, and which asked for a password since. */
    SignIns("signIns"),
    /** Showing the links to browsers there. Only a tap of the person asks for it, see [BrowserLinks]. */
    ShowBrowsers("showBrowsers");

    companion object {
        /** What this app can use, said to each computer. A new word stands here only once the app does it. */
        val USES = entries.map { it.word }
        fun read(words: List<String>): Set<ComputerCan> = entries.filterTo(mutableSetOf()) { it.word in words }
        /**
         * What the app shows. The phone has an AI of its own, so that of a computer, with the services there, is left out until the person has
         * turned it on. A computer that gets one later changes nothing here by itself.
         */
        fun offered(words: List<String>, aiTurnedOn: Boolean = false): Set<ComputerCan> = if (aiTurnedOn) read(words) else read(words) - setOf(Chat, Services)
    }
}

/** What an old file had and the new one has not. */
enum class LeftBehind(val word: String) {
    Chapters("chapters"), Attachments("attachments"), FormFields("formFields"), ReadingMarks("readingMarks"), Signatures("signatures"), Media("media"),
    /** More full pictures in the file of one photo. */
    OtherPictures("otherPictures"),
    /** The short film in a moving photo. */
    Motion("motion"),
    /** Something that this app has no word for. Leaving it out would say that nothing is lost. */
    SomethingElse("somethingElse");

    companion object { fun read(words: List<String>?): Set<LeftBehind> = words.orEmpty().map { w -> entries.firstOrNull { it.word == w } ?: SomethingElse }.toSortedSet() }
}
