package app.caboose.audio

import app.caboose.net.RhException
import app.caboose.net.Unreachable
import app.caboose.speech.PhoneSilent
import java.io.IOException
import java.text.BreakIterator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Reads a text of any length aloud, in parts the speech model can take. */
object ReadAloud {
    /** Speech for a part is made in one request, so the first is short to be heard soon. Sizes are in [cost]. */
    const val FIRST = 120
    const val PART = 1_200
    /** The most between two marks that a voice can breathe at. Models cap this in tokens, and 160 is below the 215 English letters measured. */
    const val STRETCH = 160
    /** A part plays several times longer than it takes to make, so the next one may be this much larger. */
    private const val GROWTH = 3

    /** How much a speech model has to take in, with an English letter as 1. Digits and other scripts cost it more. */
    fun cost(text: String): Int { var n = 0; each(text) { _, c -> n += cost(c) }; return n }

    private fun cost(c: Int) = when {
        Character.isDigit(c) || Character.isIdeographic(c) || c in 0x3040..0x30FF || c in 0xAC00..0xD7AF -> 5
        c < 0x80 || Character.isWhitespace(c) -> 1
        c < 0x250 -> 2
        c >= 0x1F000 -> 5
        Character.isLetter(c) || Character.getType(c).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() } -> 3
        else -> 1
    }

    private inline fun each(text: String, f: (Int, Int) -> Unit) { var i = 0; while (i < text.length) { val c = text.codePointAt(i); f(i, c); i += Character.charCount(c) } }

    /** The index up to which [text] costs at most [max]. */
    private fun reach(text: String, max: Int): Int { var n = 0; each(text) { i, c -> n += cost(c); if (n > max) return i }; return text.length }

    /** Never inside a letter: not through a surrogate pair, and not between a letter and its marks. */
    private fun letterEnd(text: String, at: Int): Int {
        val it = BreakIterator.getCharacterInstance().apply { setText(text) }
        return if (it.isBoundary(at)) at else it.preceding(at).takeIf { n -> n > 0 } ?: it.following(at).takeIf { n -> n > 0 } ?: at
    }

    // Not after "1.", which starts a list item.
    private val sentenceEnd = Regex("(?<!(?:^|\\s)\\d{1,3})[.!?\u2026]+[\"')\\]]*\\s|[\u3002\uFF01\uFF1F][\"')\\]\u300D\u300F]*")
    private val clauseEnd = Regex("[,;:][\"')\\]]*\\s|[\uFF0C\u3001\uFF1B\uFF1A]|\u2014")

    /** Parts that grow from [first] to [max], cut at the last line, sentence, clause or word that fits. Nothing is left out. */
    fun parts(text: String, max: Int = PART, first: Int = minOf(FIRST, max)): List<String> {
        val out = mutableListOf<String>()
        var rest = text.trim(); var size = first
        while (rest.isNotEmpty()) {
            var head = rest.substring(0, reach(rest, size))
            var at = if (head.length == rest.length) head.length else natural(head)
            // A little more wait is better than a first part that stops in the middle of a clause.
            if (at == 0 && out.isEmpty() && size < max) { head = rest.substring(0, reach(rest, minOf(size * 2, max))); at = if (head.length == rest.length) head.length else natural(head) }
            if (at == 0) at = head.indexOfLast { it.isWhitespace() } + 1
            if (at <= 0) at = letterEnd(rest, maxOf(head.length, 1))
            val part = rest.substring(0, at).trim()
            out += part; rest = rest.substring(at).trim()
            size = (cost(part) * GROWTH).coerceIn(first, max)
        }
        return out
    }

    private fun natural(head: String): Int {
        val from = head.length / 3
        return (head.lastIndexOf('\n') + 1).takeIf { it > head.length / 2 }
            ?: listOf(sentenceEnd, clauseEnd).firstNotNullOfOrNull { r -> r.findAll(head).lastOrNull()?.let { it.range.last + 1 }?.takeIf { it >= from } } ?: 0
    }

    private val mark = Regex("[.!?;:,][\"')\\]]*(?:\\s+|$)")
    /** Places to breathe that not every model knows, with the mark that every model does. */
    private val soft = Regex("\\s*\u2014\\s*|\\s+[\u2013-]\\s+|[\u3002\uFF0E\u0964\u0965\uFF0C\u3001\u060C\u061F\uFF1F\uFF01\u061B\uFF1B\uFF1A\u2026]\\s*|\\s+(?=\\()|(?<=\\))\\s+")
    private fun known(m: String) = when (m.trim()) {
        "\u3002", "\uFF0E", "\u0964", "\u0965" -> "."; "\u061F", "\uFF1F" -> "?"; "\uFF01" -> "!"; "\u061B", "\uFF1B" -> ";"; "\uFF1A" -> ":"; "\u2026" -> "..."; else -> ","
    }

    /** How fine a text is cut, as halvings of [STRETCH]. Other scripts have their own, so that one hard line does not chop up the rest. */
    internal data class Breath(val latin: Int = 0, val other: Int = 0)

    /** [text] with a comma where it runs on for too long, at the dash, bracket or word nearest to the middle. Only marks change, never words. */
    internal fun breaths(text: String, b: Breath = Breath()): String = buildString {
        var from = 0
        fun run(to: Int) { val s = text.substring(from, to); append(shorten(s, STRETCH shr if (other(s)) b.other else b.latin)); from = to }
        mark.findAll(text).forEach { run(it.range.last + 1) }
        if (from < text.length) run(text.length)
    }

    private fun other(s: String): Boolean { var all = 0; var n = 0; each(s) { _, c -> if (Character.isLetter(c)) { all++; if (c >= 0x250) n++ } }; return n * 2 > all }

    private fun shorten(s: String, max: Int): String = buildString {
        var rest = s
        while (true) {
            val total = cost(rest.trimEnd())
            if (total <= max) { append(rest); return@buildString }
            val goal = total / ((total + max - 1) / max)
            val to = reach(rest, max); val mid = reach(rest, goal); val from = mid / 2
            fun best(r: Regex) = r.findAll(rest.substring(0, minOf(to + 1, rest.length))).map { it.range }.filter { it.first in maxOf(from, 1)..to && it.last + 1 < rest.length }.minByOrNull { kotlin.math.abs(it.first - mid) }
            val gap = best(soft) ?: best(space)
            if (gap != null) { append(rest, 0, gap.first).append(known(rest.substring(gap))).append(' '); rest = rest.substring(gap.last + 1) }
            else { val at = letterEnd(rest, maxOf(to, 1)); if (at >= rest.length) { append(rest); return@buildString }; append(rest, 0, at).append(", "); rest = rest.substring(at) }
        }
    }
    private val space = Regex("\\s+")

    /** Makes the next part while one plays, so there is no gap. Cancelling stops both. */
    suspend fun <T> run(parts: List<String>, make: suspend (String) -> T, play: suspend (T) -> Unit) = coroutineScope {
        var next = parts.firstOrNull()?.let { async { make(it) } }
        parts.indices.forEach { i ->
            val now = next!!.await()
            next = parts.getOrNull(i + 1)?.let { async { make(it) } }
            play(now)
        }
    }

    private suspend fun words(markdown: String, language: suspend (String) -> NumberWords?) = Speakable.of(markdown, if (markdown.any { it.isDigit() }) language(markdown) else null)

    /** Reads a whole answer. It fails when nothing of it could be read; [why] has the words for that. */
    suspend fun <T> read(markdown: String, voice: String, ask: suspend (String) -> T, language: suspend (String) -> NumberWords? = { null }, play: suspend (T) -> Unit) = read(markdown, SpeechMaker(voice, ask = ask), language, play)

    /** The same with a [maker] that knows who speaks. */
    suspend fun <T> read(markdown: String, maker: SpeechMaker<T>, language: suspend (String) -> NumberWords? = { null }, play: suspend (T) -> Unit) {
        val parts = parts(words(markdown, language)).ifEmpty { throw NoWords() }
        run(parts, maker::make) { it.forEach { sound -> play(sound) } }
        maker.check()
    }

    /**
     * Writes [words] of any length as sound to [wav], part by part, the first one short, and says how many bytes there are after each.
     * True when all of it was said. Fails when nothing could be.
     */
    suspend fun keep(words: String, maker: SpeechMaker<Pair<ByteArray, Int>>, wav: GrowingWav, made: (Long) -> Unit = {}): Boolean {
        val parts = parts(words).ifEmpty { throw NoWords() }
        run(parts, maker::make) { sounds -> sounds.forEach { (pcm, rate) -> wav.add(pcm, rate) }; made(wav.bytes) }
        maker.check()
        return maker.skipped == 0
    }

    /**
     * Reads chunks one after another into the same file. A chunk is made when the voice reaches it, so a picture's look
     * starts ahead of its place and is used only if it is ready then.
     */
    suspend fun keepChunks(chunks: List<suspend () -> String>, maker: SpeechMaker<Pair<ByteArray, Int>>, wav: GrowingWav, numbers: NumberWords? = null, made: (Long) -> Unit = {}): Boolean {
        var first = true; var any = false
        for (chunk in chunks) {
            val spoken = Speakable.of(chunk(), numbers)
            if (spoken.isBlank()) continue
            any = true
            val parts = parts(spoken, PART, if (first) minOf(FIRST, PART) else PART)
            first = false
            run(parts, maker::make) { sounds -> sounds.forEach { (pcm, rate) -> wav.add(pcm, rate) }; made(wav.bytes) }
        }
        if (!any) throw NoWords()
        maker.check()
        return maker.skipped == 0
    }

    class Clip(val sound: Pair<ByteArray, Int>, val whole: Boolean)

    /** One clip of 16-bit PCM and its rate. Nobody waits for a first part here, so there are fewer and larger ones. */
    suspend fun clip(markdown: String, voice: String, language: suspend (String) -> NumberWords? = { null }, ask: suspend (String) -> Pair<ByteArray, Int>): Clip {
        val maker = SpeechMaker(voice, ask = ask)
        val made = parts(words(markdown, language), PART, PART).ifEmpty { throw NoWords() }.flatMap { maker.make(it) }
        maker.check()
        val pcm = java.io.ByteArrayOutputStream(); made.forEach { pcm.write(it.first) }
        return Clip(pcm.toByteArray() to made.first().second, maker.skipped == 0)
    }

    internal class NoWords : IOException("There is nothing to read aloud here.")
    internal const val UNREADABLE = "The server could not read this aloud."

    /** What went wrong in plain words. The text of a speech engine is never among them. */
    fun why(e: Throwable, voice: String): String = when {
        e is Unreachable || e is NoWords || e is PhoneSilent -> e.message!!
        e is RhException && aboutVoice(e, voice) -> "The server does not have the voice $voice. Pick another one in Settings."
        // These are the app's own words. Only the one about credit goes on to quote the server.
        e is RhException && e.code in setOf(0, 401, 402, 403, 404, 429) -> e.message.orEmpty().substringBefore(" It said:").ifBlank { UNREADABLE }
        e is RhException -> UNREADABLE
        e is IOException -> "The sound did not arrive. Try again."
        else -> UNREADABLE
    }

    internal fun aboutVoice(e: RhException, voice: String, text: String = ""): Boolean {
        val name = Regex("(?<![\\p{L}\\p{N}_])" + Regex.escape(voice) + "(?![\\p{L}\\p{N}_])")
        return voice.isNotBlank() && e.code in SpeechMaker.INVALID && name.containsMatchIn(e.said) && !name.containsMatchIn(text)
    }
}

/**
 * Asks for speech, and when the server refuses a text as invalid or too long, asks again with more places to breathe and then in
 * smaller pieces. What worked is kept for the next text, so a limit is met once. A text that is still refused is skipped.
 * With a [spare] nothing is skipped: the first failure of any kind hands it this text and all that follow, and [fell] hears about it.
 */
class SpeechMaker<T>(private val voice: String, private val spare: (suspend (String) -> T)? = null, private val fell: (Exception) -> Unit = {}, private val ask: suspend (String) -> T) {
    private var moved = false
    private var breath = ReadAloud.Breath()
    private var size = Int.MAX_VALUE
    private var last: RhException? = null
    var made = 0; private set
    /** Texts that were left out, in whole or in part. */
    var skipped = 0; private set

    suspend fun make(text: String): List<T> {
        val out = mutableListOf<T>()
        if (moved) { out += spare!!(text); made++; return out }
        var left = REFUSALS
        /** What could not be said so far. Only called with a spare. */
        suspend fun move(rest: List<String>, e: Exception): List<T> {
            val more = try { rest.map { spare!!(it) } } catch (stop: CancellationException) { throw stop } catch (other: Exception) { e.addSuppressed(other); throw e }
            moved = true; made += more.size; fell(e)
            return out + more
        }
        val todo = ArrayDeque(listOf(text to false)); var whole = true
        while (todo.isNotEmpty()) {
            val (t, piece) = todo.removeFirst()
            fun split(to: Int) = todo.addAll(0, ReadAloud.parts(t, to, to).map { it to true })
            // One letter with very many marks stays one piece, whatever its size.
            if (ReadAloud.cost(t) > size && ReadAloud.parts(t, size, size).size > 1) { split(size); continue }
            val seen = mutableSetOf<String>(); var sound: T? = null
            for (b in if (piece) listOf(breath) else finer()) {
                val words = ReadAloud.breaths(t, b)
                if (!seen.add(words)) continue
                try { sound = ask(words); breath = b; break } catch (e: RhException) {
                    if (e.code !in INVALID || ReadAloud.aboutVoice(e, voice, t)) { if (spare == null) throw e; return move(listOf(t) + todo.map { it.first }, e) }
                    last = e; if (--left <= 0) break
                } catch (e: CancellationException) { throw e } catch (e: Exception) { if (spare == null) throw e; return move(listOf(t) + todo.map { it.first }, e) }
            }
            val cost = ReadAloud.cost(t)
            when {
                sound != null -> { out += sound; made++; if (piece) size = minOf(size, maxOf(cost, SMALL)) }
                left > 0 && cost > SMALL -> split(cost / 2)
                spare != null -> return move(listOf(t) + todo.map { it.first }, last!!)
                else -> { whole = false; if (left <= 0) todo.clear() }
            }
        }
        if (!whole) skipped++
        if (made == 0 && skipped >= GIVE_UP) check()
        return out
    }

    /** Throws when all that was asked for was refused. */
    fun check() { if (made == 0 && skipped > 0) throw last!! }

    private fun finer() = sequence {
        yield(breath)
        for (n in breath.other + 1..FINEST) yield(breath.copy(other = n))
        for (n in breath.latin + 1..FINEST) yield(breath.copy(latin = n))
    }.asIterable()

    internal companion object {
        /** The answers that a shorter text can change. */
        val INVALID = setOf(400, 413, 422)
        private const val REFUSALS = 8
        private const val GIVE_UP = 3
        private const val FINEST = 3
        private const val SMALL = 60
    }
}
