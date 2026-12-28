package app.caboose.asks

import app.caboose.realtime.RtWire

/** What words heard while a card asks are for it. [NAMED] is a yes that says itself what is to be done, such as "send it". [LATE]: the server did not judge them in time. */
enum class Reply { YES, NAMED, NO, CHANGE, OTHER, UNCLEAR, NOTHING, LATE }

/**
 * A card that asks, for the voice. [say]: its own facts and the question. [short]: the question alone, in the app's own words. [name]: what it is
 * about. [read]: a long text that is only read aloud after a yes to that. Without [voice] only the eyes can answer it, such as a password.
 * [light]: a yes can be taken back on the card and reaches nobody else, so one check of the answer is enough.
 */
data class AskedCard(val id: String, val version: Int, val say: String, val short: String, val name: String, val read: String = "", val voice: Boolean = true, val light: Boolean = false)

sealed interface AskIn {
    data class Ask(val card: AskedCard) : AskIn
    /** The words of [AskOut.Say] number [ticket] were heard to their end. */
    data class Said(val ticket: Int) : AskIn
    /** Somebody began to speak, or ended. [Heard] follows an end, empty when it was no words. */
    data class Speaks(val on: Boolean) : AskIn
    /** [over]: they began while the app still spoke. [after]: ms from the end of its words to the beginning of these. [more]: somebody still speaks, so nothing is settled yet. */
    data class Heard(val words: String, val over: Boolean, val after: Long, val more: Boolean = false) : AskIn
    data class Judged(val of: Int, val reply: Reply) : AskIn
    /** The card has other values now, by voice or by hand. Its [AskedCard.say] names only what changed. */
    data class Changed(val card: AskedCard) : AskIn
    data class Unchanged(val id: String) : AskIn
    /** The card was answered or ended some other way. */
    data class Done(val id: String) : AskIn
    /** The answer to an [AskOut.Aside] was spoken. */
    data object AsideOver : AskIn
    /** The connection is gone, or a phone call has the microphone. */
    data object Lost : AskIn
    data object Back : AskIn
}

sealed interface AskOut {
    /** Speak [text], in place of what is still spoken. */
    data class Say(val ticket: Int, val text: String) : AskOut
    /** What are [words] as an answer to [asked]? [asked] is never a text of the card: that can be somebody else's. [light]: one check is enough. */
    data class Judge(val of: Int, val asked: String, val words: String, val light: Boolean = false) : AskOut
    /** The person said yes to version [version] of the card, and to no other. */
    data class Allow(val id: String, val version: Int) : AskOut
    data class Deny(val id: String) : AskOut
    data class Change(val id: String, val version: Int, val words: String) : AskOut
    /** Words that are no answer to a card: a request of their own. */
    data class Aside(val words: String) : AskOut
}

/**
 * The rule for a spoken yes in Live, as a pure state machine. Both apps run the same cases, `spoken-ask.json`. One card is asked at a time. A yes
 * counts only for the question asked last, after it was spoken whole, with nothing else said since, and for the card as it is at that moment. The
 * voice model has no part in it: it can neither give these inputs nor see these outputs. See docs/architecture/spoken-asks.md.
 */
class SpokenAsk {
    private val queue = ArrayDeque<AskedCard>()
    private var card: AskedCard? = null
    /** Counts what was spoken. [whole]: the newest was heard to its end. [spoken]: its words. */
    private var ticket = 0
    private var whole = false
    private var spoken = ""
    /** The question is still whether to read the text aloud. */
    private var reads = false
    /** Something else was said since the question, so a bare yes may be for that. */
    private var strayed = false
    /** How many times an unclear answer was told: with the question once more, then with the way out, then no more. */
    private var again = 0
    /** Counts the judgements. [words] wait for the newest, [early]: a part of them began before the question was out. */
    private var judge = 0
    private var words = ""
    private var early = false
    private var late = false
    /** A judgement of the newest words that waits until the person has stopped speaking. */
    private var speaking = false
    private var held: Reply? = null
    /** The card is being changed: no yes fits it until that is over. */
    private var changing = false
    private var lost = false

    /** The card that is asked now. */
    val asking get() = card
    /** Answers to it are listened for. */
    val hears get() = card?.voice == true && !lost
    val waiting get() = queue.size

    fun step(input: AskIn): List<AskOut> {
        val out = mutableListOf<AskOut>()
        when (input) {
            is AskIn.Ask -> { queue += input.card; next(out) }
            is AskIn.Said -> if (input.ticket == ticket && spoken.isNotEmpty()) whole = true
            is AskIn.Speaks -> speaking = input.on
            is AskIn.Heard -> heard(input, out)
            is AskIn.Judged -> if (input.of == judge && words.isNotEmpty()) { if (speaking) held = input.reply else judged(input.reply, out) }
            is AskIn.Changed -> if (input.card.id == card?.id) { card = input.card; reads = input.card.read.isNotEmpty(); changing = false; forget(); again = 0; if (!lost) say(input.card.say, out) }
                else queue.replaceAll { if (it.id == input.card.id) input.card else it }
            is AskIn.Unchanged -> if (input.id == card?.id && changing) { changing = false; forget(); if (!lost) say("$NOT_CHANGED ${question()}", out) }
            is AskIn.Done -> { queue.removeAll { it.id == input.id }; if (input.id == card?.id) end(out) }
            AskIn.AsideOver -> card?.takeIf { !lost }?.let { c -> val was = strayed; say("${c.name.replaceFirstChar(Char::uppercase)} $WAITS", out); strayed = was }
            AskIn.Lost -> { lost = true; whole = false; spoken = ""; speaking = false; forget() }
            AskIn.Back -> if (lost) { lost = false; card?.let { ask(it, out) } ?: next(out) }
        }
        return out
    }

    private fun question() = card?.let { if (reads) READ else it.short }.orEmpty()
    private fun say(text: String, out: MutableList<AskOut>) { ticket++; whole = false; strayed = false; spoken = text; out += AskOut.Say(ticket, text) }
    /** What was heard so far is judged for nothing any more. */
    private fun forget() { words = ""; early = false; late = false; held = null }
    private fun ask(c: AskedCard, out: MutableList<AskOut>) { reads = c.read.isNotEmpty(); again = 0; changing = false; say(c.say, out) }
    private fun next(out: MutableList<AskOut>) { if (card != null || lost) return; card = queue.removeFirstOrNull()?.also { ask(it, out) } }
    private fun end(out: MutableList<AskOut>) { card = null; forget(); spoken = ""; whole = false; next(out) }

    private fun heard(h: AskIn.Heard, out: MutableList<AskOut>) {
        speaking = h.more
        if (lost) return
        val said = h.words.trim()
        if (said.isEmpty()) { settle(out); return }
        // The app hears itself: the words of the card are no answer to it, whatever they say.
        if (echo(said, h)) { settle(out); return }
        if (card?.voice != true) { out += AskOut.Aside(said); return }
        held = null
        words = if (words.isEmpty()) said else "$words $said"
        if (h.over || !whole) early = true
        if (h.after > RtWire.ANSWER_MS) late = true
        out += AskOut.Judge(++judge, question(), words, card?.light == true || reads)
    }

    private fun settle(out: MutableList<AskOut>) { if (!speaking) held?.let { held = null; judged(it, out) } }

    /** Only near the app's own words: later, "send it" is the person who takes up the question. */
    private fun echo(said: String, h: AskIn.Heard): Boolean {
        if (spoken.isEmpty() || !h.over && h.after > RtWire.ECHO_MS) return false
        val p = RtWire.letters(said)
        return RtWire.repeats(said, spoken, h.after) || p.length >= RtWire.ECHO_LETTERS && p in RtWire.letters(spoken) || RtWire.closeness(said, spoken, spoken.length) >= RtWire.ECHO_SIMILAR
    }

    private fun judged(reply: Reply, out: MutableList<AskOut>) {
        val c = card ?: return
        val said = words; val soon = early || !whole; val stale = strayed || late
        words = ""; early = false; late = false
        // Its values are about to be others.
        if (changing && reply != Reply.NO) { if (reply == Reply.OTHER) out += AskOut.Aside(said); return }
        when (reply) {
            Reply.YES, Reply.NAMED -> when {
                soon -> say(question(), out)
                stale && reply == Reply.YES -> say("$MEAN ${c.name}?", out)
                reads -> { reads = false; again = 0; say("${c.read} ${c.short}", out) }
                else -> { out += AskOut.Allow(c.id, c.version); end(out) }
            }
            Reply.NO -> if (reads) { reads = false; again = 0; say(c.short, out) } else { out += AskOut.Deny(c.id); end(out) }
            Reply.CHANGE -> { changing = true; out += AskOut.Change(c.id, c.version, said) }
            Reply.OTHER -> { strayed = true; out += AskOut.Aside(said) }
            Reply.NOTHING -> strayed = true
            Reply.UNCLEAR -> when (again++) { 0 -> say(question(), out); 1 -> { say(UNSURE, out); strayed = stale } }
            // The person hears each time that nothing was done. A question that was not out is asked first.
            Reply.LATE -> if (soon) say(question(), out) else { say(LATE, out); strayed = stale }
        }
    }

    companion object {
        const val READ = "Shall I read it to you?"
        const val MEAN = "Do you mean"
        const val NOT_CHANGED = "I could not change that."
        const val WAITS = "still waits."
        const val UNSURE = "I am not sure what you mean. The button on the card works too."
        const val LATE = "I could not check that, so nothing was done. Say it again, or tap the button."
    }
}
