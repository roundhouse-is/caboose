package app.caboose.agent

/**
 * The words of one answer, across its rounds. Words followed by more calls are taken back with [aside] and go to the step list, so
 * mostly the last round is the answer. Where a round is added to what stands, a paragraph break goes between them. Only what is shown
 * and stored has it: [KeptRound.text] stays as it came.
 */
class Said {
    /** All words so far, as they are shown. */
    val text = StringBuilder()
    /** Whether there are words yet. */
    var any = false; private set
    /** Line ends that the words so far end with. */
    private var ends = 0
    /** Both as they were before this round, and how many characters of it are out. */
    private var anyBefore = false
    private var endsBefore = 0
    private var out = 0
    private var begun = false

    /** The next request begins. */
    fun round() { anyBefore = any; endsBefore = ends; out = 0; begun = false }

    /** What to show for [delta]. It is empty for blank signs at the start of a later round. */
    fun add(delta: String): String {
        var t = delta
        if (!begun && anyBefore) { t = t.trimStart(); if (t.isNotEmpty()) t = "\n".repeat(maxOf(0, 2 - endsBefore)) + t }
        if (t.isEmpty()) return t
        if (t.isNotBlank()) { any = true; begun = true; ends = 0 }
        ends += t.takeLastWhile { it.isWhitespace() }.count { it == '\n' }
        out += t.length
        text.append(t)
        return t
    }

    /** The words of this round were thinking. Returns how many characters to take back. */
    fun unsay(): Int = out.also { text.setLength(text.length - out); any = anyBefore; ends = endsBefore; out = 0; begun = false }

    /** More calls follow the words of this round, so they are the model at work and leave the answer. Returns them, and how many characters to take back. */
    fun aside(): Pair<String, Int> = text.substring(text.length - out).trim() to unsay()
}
