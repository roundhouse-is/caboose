package app.caboose.asks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A card that waits, as [LiveAsk] needs it, whatever state is behind it. */
interface AskingCard {
    val id: String
    /** As it is now, null once it was answered. */
    fun asked(): AskedCard?
    /** Makes the change that [words] name. The card says what is different then. Null when nothing came of it. */
    suspend fun change(words: String): AskedCard?
    /** The yes to [version]. False when the card is another one by now, and then nothing runs. */
    fun allow(version: Int): Boolean
    fun deny()
}

/**
 * Asks the cards of a talk aloud and takes the answers, for both ways of Live. The rule is [SpokenAsk]. Only [step] touches it, and only what it
 * puts out reaches a card, so no tool call and no word of a model can give a permission here.
 */
class LiveAsk(
    private val scope: CoroutineScope,
    /** Says the words, and returns true once they were heard to their end. Cancelled when others take their place. */
    private val say: suspend (String) -> Boolean,
    private val judge: suspend (asked: String, words: String, light: Boolean) -> Reply,
    /** Answers a request of its own that was said while a card waits, and returns when that was spoken. */
    private val aside: suspend (String) -> Unit,
    /** The app makes any sound now, also one that is no question: a mail that is read aloud can say yes too. */
    private val plays: () -> Boolean = { false },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val rule = SpokenAsk()
    private val cards = LinkedHashMap<String, AskingCard>()
    private var saying: Job? = null
    /** When the app's last sound ended. */
    private var ended = 0L
    /** How many times somebody began to speak whose words did not come yet. */
    private var talking = 0
    /** When the connection was lost the last time. */
    private var lostAt = Long.MIN_VALUE
    /** How much the app says or answers now: while that is so, a phone that hears itself does not listen. */
    private val sounds = MutableStateFlow(0)
    private val _open = MutableStateFlow(false)
    /** A card waits for an answer, and words that are heard come here first. */
    val open: StateFlow<Boolean> = _open
    /** The app speaks a question now. */
    val speaks get() = saying?.isActive == true

    @Synchronized fun ask(card: AskingCard) { val now = card.asked() ?: return; cards[card.id] = card; step(AskIn.Ask(now)) }
    /** The card was answered by hand, or its turn ended. */
    @Synchronized fun done(id: String) { if (cards.remove(id) != null) step(AskIn.Done(id)) }
    /** The card was changed by hand. */
    @Synchronized fun changed(id: String) { cards[id]?.asked()?.let { step(AskIn.Changed(it)) } }
    /** Who spoke then may never be written down, and words from before it are for no card any more. */
    @Synchronized fun lost() { talking = 0; lostAt = clock(); step(AskIn.Lost) }
    @Synchronized fun back() = step(AskIn.Back)

    /** Somebody begins to speak. Until their words are here no yes from before counts. */
    @Synchronized fun began() { talking++; step(AskIn.Speaks(true)) }
    /** What was said from [since] on, by [clock], empty when it was nothing: whether the question was out by then is what counts. */
    @Synchronized fun heard(words: String, since: Long) {
        if (since < lostAt) return
        talking = maxOf(0, talking - 1)
        step(AskIn.Heard(words, sounding || plays() || since < ended, since - ended, more = talking > 0))
    }
    /** What began was no speech. */
    @Synchronized fun nothing() = heard("", clock())
    /** Another sound of the app ended just now. */
    @Synchronized fun sounded() { ended = clock() }
    /** Returns once the app is silent, or no card waits any more. */
    suspend fun silent() { sounds.first { it == 0 } }
    val sounding get() = sounds.value > 0
    fun now() = clock()

    private fun step(input: AskIn) {
        for (o in rule.step(input)) when (o) {
            is AskOut.Say -> speak(o)
            is AskOut.Judge -> scope.launch {
                val reply = try { judge(o.asked, o.words, o.light) } catch (e: CancellationException) { throw e } catch (e: Exception) { Reply.LATE }
                synchronized(this@LiveAsk) { step(AskIn.Judged(o.of, reply)) }
            }
            is AskOut.Allow -> { hush(); val c = cards.remove(o.id); if (c?.allow(o.version) == false) c.asked()?.let { cards[o.id] = c; step(AskIn.Ask(it)) } }
            is AskOut.Deny -> { hush(); cards.remove(o.id)?.deny() }
            is AskOut.Change -> { val c = cards[o.id]; if (c != null) scope.launch {
                val now = try { c.change(o.words) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                synchronized(this@LiveAsk) { step(if (now == null) AskIn.Unchanged(o.id) else AskIn.Changed(now)) }
            } }
            is AskOut.Aside -> { sounds.update { it + 1 }; scope.launch {
                try { aside(o.words) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* It says so itself, and the card waits on. */ }
                finally { sounded(); sounds.update { it - 1 } }
                synchronized(this@LiveAsk) { step(AskIn.AsideOver) }
            } }
        }
        if (rule.asking == null) hush()
        _open.value = rule.asking != null
    }

    private fun hush() { saying?.cancel(); saying = null }
    private fun speak(o: AskOut.Say) {
        val before = saying
        sounds.update { it + 1 }
        val mine = scope.launch(start = CoroutineStart.LAZY) {
            before?.cancel(); before?.join()
            val whole = try { say(o.text) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            synchronized(this@LiveAsk) { saying = null; ended = clock(); if (whole) step(AskIn.Said(o.ticket)) }
        }
        mine.invokeOnCompletion { sounds.update { it - 1 } }
        saying = mine; mine.start()
    }
}
