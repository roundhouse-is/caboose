package app.caboose.agent

/** The words a spoken Live turn adds, the same bytes on both apps (`live.json`). */
object LiveText {
    /** The fixed line at the tail of the loop's spoken user message. */
    const val TAIL = "[Live: the person is talking to you by voice in Live on their phone. Their words were heard through the microphone and written down by speech recognition, and your answer will be spoken aloud. Answer as in a spoken conversation, briefly. Never say you cannot hear them; a word that looks wrong may be misheard.]"
    /** The line in the instructions of a realtime session, which hears the person's audio directly. */
    const val INSTRUCTIONS = "The person is talking to you by voice in Live on their phone. Their words are heard through the microphone, and your answer is spoken aloud. Answer as in a spoken conversation, briefly. Never say you cannot hear them; a word that looks wrong may be misheard."
    /** A realtime turn whose transcript was not written down. */
    const val NO_TRANSCRIPT = "[Spoken]"
    /** How that turn reads to the model, so it knows the person spoke in Live. */
    const val SPOKEN_TURN = "[The person spoke in Live, and speech recognition did not write down their words.]"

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
