package app.caboose.agent

import android.content.Context
import app.caboose.data.Message
import app.caboose.net.RhModel
import app.caboose.skills.SkillSessions

/**
 * The window a model really has. The gateway's number wins when it gives one; a model that does not say
 * is trusted only as far as the last overflow showed. Unknown stays 0 so the UI can hide what it cannot size.
 */
object ContextWindow {
    const val MIN = 2_048
    const val TTL_MS = 7L * 86_400_000

    /** Server and learned values together: the smaller wins, 0 means neither knows. */
    fun resolve(server: Int, learned: Int): Int = when {
        server > 0 && learned > 0 -> minOf(server, learned)
        server > 0 -> server
        else -> maxOf(learned, 0)
    }

    /** What to remember after an overflow: the limit the error named, else 75% of what was sent, never above what was known. */
    fun learnFrom(named: Int?, sentEst: Int, known: Int): Int {
        val v = (named ?: (sentEst * 3 / 4)).coerceAtLeast(MIN)
        return if (known > 0) minOf(v, known) else v
    }

    fun read(raw: String?, now: Long): Int {
        raw ?: return 0
        val (v, until) = raw.split('|').let { (it[0].toIntOrNull() ?: 0) to (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
        return if (now > until) 0 else v
    }
    fun write(v: Int, now: Long) = "$v|${now + TTL_MS}"

    private fun sp(ctx: Context) = ctx.getSharedPreferences("learned", Context.MODE_PRIVATE)
    private fun k(url: String, model: String) = "ctx:${url.trimEnd('/')}:$model"

    fun learned(ctx: Context, url: String, model: String) = read(sp(ctx).getString(k(url, model), null), System.currentTimeMillis())
    fun record(ctx: Context, url: String, model: String, v: Int) { sp(ctx).edit().putString(k(url, model), write(v, System.currentTimeMillis())).apply() }

    /** The window of a loaded model is what it got, so an older refusal says nothing: somebody may have given it more room since. */
    fun resolve(m: RhModel?, learned: Int): Int = if (m?.loaded == true && m.ctx > 0) m.ctx else resolve(m?.ctx ?: 0, learned)

    fun of(ctx: Context, url: String, model: String, m: RhModel?) = resolve(m, learned(ctx, url, model))
}

/** A gateway error that says the prompt did not fit. [limit] is the window the error names, when it names one. */
data class Overflow(val limit: Int?) {
    companion object {
        private val phrases = listOf("context length", "context_length", "context window", "context size", "maximum context", "prompt is too long", "too many tokens", "reduce the length", "exceeds the model")
        private val named = Regex("(?:maximum|max|limit|window|context size)[^0-9]{0,40}(\\d{3,7})", RegexOption.IGNORE_CASE)

        fun parse(code: Int, message: String?): Overflow? {
            // LM Studio sends it in a stream, where it gives no code.
            if (code !in setOf(0, 400, 413, 422)) return null
            val m = message?.lowercase() ?: return null
            if (phrases.none { it in m }) return null
            return Overflow(named.find(message)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it >= ContextWindow.MIN })
        }
    }
}

/** An error that says the model takes no photos. One about the size or format of a picture says nothing about the model. */
object PhotoRefusal {
    private val about = Regex("image|vision|multi-?modal", RegexOption.IGNORE_CASE)
    private val cannot = Regex("(not|n.t) support(ed)?\\b|no endpoints found that support|not enabled|not a multi-?modal|at most 0 image|unknown variant", RegexOption.IGNORE_CASE)
    private val file = Regex("format|too large|size|resolution|mime|media type|webp|corrupt", RegexOption.IGNORE_CASE)
    fun told(code: Int, said: String) = code !in setOf(401, 402, 403, 408, 429) && about.containsMatchIn(said) && cannot.containsMatchIn(said) && !file.containsMatchIn(said)
}

/**
 * What compaction must not paraphrase. It is stored after the summary text in the same column, below a fixed
 * line, and rewritten at each compaction: the summarizer only ever sees the text above the line.
 */
object Survivors {
    const val LINE = "\n\nKept as it was:\n"
    private const val SKILLS = "Skills loaded earlier (load again with the skill tool if needed): "
    private const val FILES = "Files attached to this chat (read them with ${app.caboose.docs.DocTool.NAME}): "
    private const val DOCS = "Documents of this chat (read them with ${app.caboose.docs.DocTool.NAME}): "
    private const val BRIEF = "Research brief in progress: "
    const val MAX_SKILLS = 12
    const val BRIEF_CHARS = 800

    data class Parts(val text: String, val skills: List<Pair<String, Int>>, val brief: String)

    fun split(summary: String): Parts {
        val i = summary.lastIndexOf(LINE)
        if (i < 0) return Parts(summary, emptyList(), "")
        val lines = summary.substring(i + LINE.length).lines()
        val skills = lines.firstOrNull { it.startsWith(SKILLS) }?.removePrefix(SKILLS)?.split(", ")?.mapNotNull { e ->
            val t = e.trim(); val i = t.lastIndexOf(" v")
            if (i <= 0) null else t.substring(i + 2).toIntOrNull()?.let { t.substring(0, i) to it }
        }.orEmpty()
        val brief = lines.firstOrNull { it.startsWith(BRIEF) }?.removePrefix(BRIEF).orEmpty()
        return Parts(summary.substring(0, i), skills, brief)
    }

    /** Summary text from a model, a carry-over from before and this round's finds, as one stored summary. */
    fun join(text: String, skills: List<Pair<String, Int>>, brief: String, files: List<String> = emptyList(), docs: List<String> = emptyList()): String {
        val body = text.replace(LINE.trim(), "").trim()
        val sk = skills.distinctBy { it.first }.takeLast(MAX_SKILLS)
        val kept = buildList {
            if (sk.isNotEmpty()) add(SKILLS + sk.joinToString(", ") { "${it.first} v${it.second}" })
            if (files.isNotEmpty()) add(FILES + files.distinct().takeLast(MAX_SKILLS).joinToString(", "))
            if (docs.isNotEmpty()) add(DOCS + docs.distinct().takeLast(MAX_SKILLS).joinToString(", "))
            if (brief.isNotBlank()) add(BRIEF + brief.replace('\n', ' ').take(BRIEF_CHARS))
        }
        return if (kept.isEmpty()) body else body + LINE + kept.joinToString("\n")
    }

    /** Skills the dropped assistant turns loaded, in order, newest version winning. */
    fun skillsIn(steps: List<Pair<String, String>>): List<Pair<String, Int>> =
        steps.filter { it.first == "skill" }.mapNotNull { SkillSessions.parseLoad(it.second) }

    fun mergeSkills(old: List<Pair<String, Int>>, fresh: List<Pair<String, Int>>): List<Pair<String, Int>> {
        val m = LinkedHashMap<String, Int>()
        (old + fresh).forEach { m.remove(it.first); m[it.first] = it.second }
        return m.map { it.key to it.value }
    }

    /** The brief of a research run that has not finished, as one line, or blank. */
    fun briefOf(runs: List<ResearchRun>): String {
        val r = runs.lastOrNull { it.status in open } ?: return ""
        return buildString {
            append(ResearchJob.asked(r))
            if (r.subs.isNotEmpty()) append(" | Searches: ").append(r.subs.joinToString("; "))
            if (r.sources.isNotEmpty()) append(" | Sources: ").append(r.sources.joinToString("; "))
            if (r.expected.isNotBlank()) append(" | Expected: ").append(r.expected)
        }
    }
    private val open = setOf(ResearchRun.CLARIFY, ResearchRun.PLAN, ResearchRun.QUEUED, ResearchRun.WORKING, ResearchRun.WRITING)
}

/** Stands before words that are read again without their tail, so that "tomorrow" in them still means a day. It is the day they were said, so it never changes. */
fun saidOn(at: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
    "[" + java.time.Instant.ofEpochMilli(at).atZone(zone).format(SAID_ON) + "] "
private val SAID_ON = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy", java.util.Locale.ENGLISH)

/** One message as the summary is made from it. */
fun summaryLine(m: Message, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
    saidOn(m.createdAt, zone) + (if (m.role == "user") "User: " else "Assistant: ") + LiveText.shown(m.content).take(1_200)

/** The request for a summary. Approvals are named so the summary leaves them out: they live in settings, not in the chat. */
fun summaryPrompt(words: Int, soFar: String, transcript: String): String =
    "Update the running summary of this conversation in at most $words words. Keep facts, decisions, names, numbers, open tasks and the user's preferences. " +
        "Write a day as its date, never as today or tomorrow. Leave out which tools the user allowed or refused. No preamble.\n\n" +
        (if (soFar.isNotBlank()) "Summary so far:\n$soFar\n\n" else "") + "New messages:\n$transcript"

/** [lines] in pieces of about [tokens] each, so that a long chat also fits a model with a small window. One piece when nobody knows its window. */
fun portions(lines: List<String>, tokens: Int): List<String> {
    if (tokens <= 0) return listOf(lines.joinToString("\n"))
    val out = mutableListOf<StringBuilder>(); var left = 0
    for (l in lines) {
        val n = estTokens(l)
        if (out.isEmpty() || n > left) { out += StringBuilder(l); left = tokens - n } else { out.last().append('\n').append(l); left -= n }
    }
    return out.map { it.toString() }
}

/** The system message as the wire sees it. A pure function of the frozen text and the stored summary, so it only changes when the summary does. */
fun composeSystem(frozen: String, summary: String): String = if (summary.isBlank()) frozen else "$frozen\n\nEarlier in this chat:\n$summary"

/** Messages the model still sees: everything after the last summary. Nothing slides. */
fun liveWindow(history: List<Message>, summaryUpTo: Long?): List<Message> =
    history.filter { replayable(it) && (summaryUpTo == null || it.id <= 0 || it.id > summaryUpTo) }

/**
 * Whether to compact before sending. Past 85% of the window always. After a switch to a smaller window,
 * past the new working point too, since the old model's check no longer applies.
 */
fun compactFirst(b: Budget, est: Int, lastCtx: Int?): Boolean =
    b.overHardLimit(est) || (lastCtx != null && lastCtx > b.ctx && b.overCompactPoint(est))

object Meter {
    /** Estimated tokens a turn re-reads. [kept] is what tools said in the turns that are replayed. */
    fun used(frozen: String, summary: String, history: List<Message>, summaryUpTo: Long, kept: Int = 0): Int {
        val live = liveWindow(history, summaryUpTo)
        return estTokens(composeSystem(frozen, summary)) + kept + live.sumOf { estTokens(it.content) + 4 + (if (it.role == "user" && it.kind == "image") IMAGE_TOKENS else 0) }
    }
}
