package app.caboose.data

import android.content.Context
import app.caboose.BuildConfig

/** What changed, version by version, from `WHATS-NEW.md` at the root of the repository. The same rules on both phones, see `whats-new.json` of the tests. */
object News {
    /** One version, with the lines as they stand in the file or, after [shown], as one phone shows them. */
    data class Release(val version: String, val date: String, val new: List<String> = emptyList(), val fixed: List<String> = emptyList())

    /** Where the rule on the page goes, and its words. */
    data class Had(val above: String, val words: String)

    const val TITLE = "What's new"
    const val UPDATED = "Caboose was updated."
    /** What a version says that has nothing to tell. */
    const val SMALL = "Small repairs. Nothing works differently."
    const val PHONE = "Android"
    /** The last version that did not keep what was seen. An app that kept nothing had this one or an older one, and nothing on the phone says which. */
    const val LAST_SILENT = "0.18.1"
    /** How long the update line stays on Chats from the first time it is shown for a version. */
    const val LINE_DAYS = 7L
    const val LINE_MS = LINE_DAYS * 24L * 60L * 60L * 1000L

    /** The local-only window during which the update line may show for [version], until epoch millis [until]. */
    data class Window(val version: String = "", val until: Long = 0L) {
        val empty: Boolean get() = version.isEmpty() || until <= 0L
        /** Collapses missing or invalid pairs to an empty window. */
        fun normalized(): Window = if (empty) Window() else this
    }

    private val HEAD = Regex("## (\\d+\\.\\d+\\.\\d+) \\((.+)\\)")

    /** Every version in the file, in its order. A heading that is no version ends the one before it, and what stands under it is left out. */
    fun read(text: String): List<Release> {
        val all = mutableListOf<Release>()
        var part = ""; var within = false
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("## ") -> { val head = HEAD.matchEntire(line); within = head != null; part = ""; head?.let { all += Release(it.groupValues[1], it.groupValues[2]) } }
                line.startsWith("### ") -> part = line.removePrefix("### ")
                line.startsWith("- ") && within -> {
                    val r = all.removeAt(all.lastIndex); val words = line.removePrefix("- ")
                    all += when (part) { "New" -> r.copy(new = r.new + words); "Fixed" -> r.copy(fixed = r.fixed + words); else -> r }
                }
            }
        }
        return all
    }

    /** What [phone] shows in version [app]: only its lines, without its name, and nothing of a version that is still to come. */
    fun shown(all: List<Release>, app: String, phone: String = PHONE): List<Release> {
        fun List<String>.mine() = mapNotNull { l -> PHONES.firstOrNull { l.startsWith("$it: ") }.let { of -> if (of == null) l else l.removePrefix("$of: ").takeIf { of == phone } } }
        return all.filter { order(it.version, app) <= 0 }.map { it.copy(new = it.new.mine(), fixed = it.fixed.mine()) }
    }
    private val PHONES = listOf("Android", "iPhone")

    /** Whether Chats says that the app was updated. [seen] is the last version whose news was seen, empty for an app that kept none. */
    fun line(shown: List<Release>, seen: String): Boolean = shown.any { it.new.isNotEmpty() && order(it.version, seen.ifEmpty { LAST_SILENT }) > 0 }

    /** Starts a 7-day window when due, keeps a newer window on !due, and clears same/older stale windows on !due. */
    fun startWindow(current: Window, app: String, due: Boolean, now: Long): Window {
        val kept = current.normalized()
        if (app.isEmpty()) return kept
        return if (due) {
            if (!kept.empty && kept.version == app) kept else Window(app, now + LINE_MS)
        } else {
            when {
                kept.empty -> Window()
                order(kept.version, app) > 0 -> kept
                else -> Window()
            }
        }
    }

    /** Whether the update line shows now: base rule is due, [window] belongs to [app], and [now] is before [Window.until]. */
    fun lineVisible(shown: List<Release>, seen: String, app: String, window: Window, now: Long): Boolean =
        app.isNotEmpty() && line(shown, seen) && window.version == app && window.until > 0L && now < window.until

    /** What is kept as seen when the news of [app] is. An older app than the kept one changes nothing, so a closed line stays closed when the newer one is back. */
    fun seen(kept: String, app: String): String = if (kept.isEmpty() || order(app, kept) > 0) app else kept

    /** What the phone keeps of the versions that ran: the one that did [last], and the one [before] it, empty when nobody knows it or its rule was seen. */
    data class Ran(val last: String, val before: String)

    /** At a start of [app]. A [fresh] one was never set up, so nothing ran before it. */
    fun start(ran: Ran, app: String, fresh: Boolean): Ran = if (fresh) Ran(app, "") else if (ran.last == app) ran else Ran(app, ran.last)

    /** The rule between what is new to this person and [had], the version that ran before. Null when nothing is new, when they had nothing on the page, or when nobody knows what they had. */
    fun had(shown: List<Release>, had: String): Had? {
        if (had.isEmpty() || shown.none { order(it.version, had) > 0 }) return null
        return shown.firstOrNull { order(it.version, had) <= 0 }?.let { Had(it.version, "You had $had before") }
    }

    /** Below zero when [a] is older than [b]. */
    fun order(a: String, b: String): Int {
        fun parts(v: String) = v.split(".").map { it.toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        return (0 until maxOf(x.size, y.size)).map { (x.getOrElse(it) { 0 }).compareTo(y.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } ?: 0
    }

    @Volatile private var kept: List<Release>? = null
    /** What this phone shows. */
    fun of(ctx: Context): List<Release> = kept ?: from { ctx.assets.open("WHATS-NEW.md").use { it.reader().readText() } }.also { kept = it }
    /** Empty when the file cannot be read: then nothing offers it. */
    internal fun from(file: () -> String): List<Release> = runCatching { shown(read(file()), BuildConfig.VERSION_NAME) }.getOrDefault(emptyList())
    /** What the row in Settings says beside its name. Empty leaves the row away. */
    fun row(news: List<Release>): String = if (news.isEmpty()) "" else BuildConfig.VERSION_NAME
}
