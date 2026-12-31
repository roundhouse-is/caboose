package app.caboose.agent

/** The words a spoken Live turn adds, the same bytes on both apps (`live.json`). */
object LiveText {
    /** The fixed line at the tail of the loop's spoken user message. */
    const val TAIL = "[Live: the person said this by voice in Live on their phone, and speech recognition wrote it down, so a word that looks wrong may be misheard. First do what it asks with the tools, as in a written chat. For a calendar entry ask only for a day or a time that is missing, never for a place, a name, an end or notes. The words you say after that are spoken aloud: keep them brief, as in a spoken conversation. Never say you cannot hear the person.]"
    /**
     * A look-up of a voice model ends here, about nine minutes of speech: a model that goes round in circles kept the person waiting for two and
     * a half minutes.
     */
    const val ASK_MOST = 6_000
    const val TOO_LONG = "The model did not come to an answer. Nothing was done after its last step."
    /** The line in the instructions of a realtime session, which hears the person's audio directly. */
    const val INSTRUCTIONS = "The person is talking to you by voice in Live on their phone. Their words are heard through the microphone, and your answer is spoken aloud. Answer as in a spoken conversation, briefly. Never say you cannot hear them; a word that looks wrong may be misheard. For any request that needs reasoning, calculation, planning, general knowledge, current facts, tools or actions, call ask once with the whole request, even if you think you know the answer. Answer only greetings, thanks, short social replies and simple clarifications yourself."
    /** A realtime turn whose transcript was not written down. */
    const val NO_TRANSCRIPT = "[Spoken]"
    /** How that turn reads to the model, so it knows the person spoke in Live. */
    const val SPOKEN_TURN = "[The person spoke in Live, and speech recognition did not write down their words.]"

    /** What the chat model gets with the [question] of a voice model, which makes 4:30 of "quarter past eight". The person's words come first: behind the question they were not believed. */
    private const val MADE = "The voice model that talks with them made this of it: \""
    private const val SAID = "[That is what the person said, written down by speech recognition. "
    /** After a pause the voice model asked "What time?" of an order that had one in its second half, and the chat model asked it too. */
    private const val GOES_ON = "It goes on from their message before, so take both as one. "
    private const val WRONG = "\". It often gets times, days, numbers and names wrong and adds what nobody said, so take those from the person's words. Where those make no sense or only answer a question, go by the other.]"
    private const val DID = "[Your answer before this did:\n"
    private const val DID_THAT = "\nWhen they go on about it or correct it, call calendar_change for that one and add no second one. It is changed only once that call has run.]"
    /** How the line of a reminder begins in what was done. */
    const val REMINDER = "Reminder "
    private const val REMINDS = " When they now say what the reminder is for, call reminder_add with that and with the day and time above, and ask nothing. It takes the place of the reminder above, and it is no event."
    /** [did]: see [CalendarAdd.did][app.caboose.calendar.CalendarAdd.did]. A model that did not have the name of the event made one up, or added a second one. */
    fun asked(question: String, heard: String, goesOn: Boolean = false, did: String = ""): String = heard.trim().take(1_500).let { if (it.isEmpty() || it == NO_TRANSCRIPT || it == question) question else "$it\n\n$SAID${if (goesOn) GOES_ON else ""}$MADE$question$WRONG" } +
        (if (did.isEmpty()) "" else "\n\n$DID$did${if ("- $REMINDER" in did) DID_THAT.replace("]", "$REMINDS]") else DID_THAT}")
    fun shown(text: String) = if (text == NO_TRANSCRIPT) SPOKEN_TURN else text
    fun instructions(system: String) = "$system\n\n$INSTRUCTIONS"

    /** The line before [earlier]. */
    const val EARLIER = "What was said in this chat before, oldest first. \"You\" is you:"
    /** The most of [earlier] and of one turn in it, in code points. */
    const val EARLIER_MOST = 6_000
    const val EARLIER_TURN = 800

    /**
     * The turns of the chat as a part of the instructions, for a realtime server that takes no answers as items. Only what the session
     * would send as items: the newest that fit, each on one line.
     */
    fun earlier(history: List<Pair<String, String>>): String {
        var room = EARLIER_MOST
        val lines = history.map { (role, text) -> role to text.split(' ', '\n', '\r', '\t').filter { it.isNotEmpty() }.joinToString(" ") }.filter { it.second.isNotEmpty() }
            .asReversed().map { (role, text) -> (if (role == "user") "User: " else "You: ") + short(text) }
            .takeWhile { room -= it.codePointCount(0, it.length); room >= 0 }.asReversed()
        return if (lines.isEmpty()) "" else "\n\n$EARLIER\n" + lines.joinToString("\n")
    }
    private fun short(s: String) = if (s.codePointCount(0, s.length) <= EARLIER_TURN) s else s.substring(0, s.offsetByCodePoints(0, EARLIER_TURN)) + "…"
}

/** In a turn of `ask`, what the person said. The question stays the message, for all that reads it; only the chat model is sent both, see [LiveText.asked]. */
class OwnWords(val words: String) : kotlin.coroutines.AbstractCoroutineContextElement(OwnWords) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<OwnWords> {
        suspend fun now(): String = kotlinx.coroutines.currentCoroutineContext()[OwnWords]?.words.orEmpty().trim().takeIf { it != LiveText.NO_TRANSCRIPT }.orEmpty()
    }
}
