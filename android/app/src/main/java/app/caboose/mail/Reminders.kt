package app.caboose.mail

/** The rules around a reply reminder: which message it follows, and what a check of the mailbox says. */
object Reminders {
    /** How long a reminder waits for a search that works before it says that it could not look. */
    const val UNCHECKED_MS = 24 * 3_600_000L
    private val short = Regex("^[ia]\\d+$")

    enum class Verdict { Answered, Silent, Unknown }

    /** True for the id email.search gives a message. It means nothing to a mail server, so it cannot be searched for. */
    fun isShort(ref: String) = short.matches(ref.trim())
    fun folder(ref: String) = if (ref.trim().startsWith("a")) "all" else "inbox"
    fun uid(ref: String) = ref.trim().drop(1).toLong()

    /** Replaces a short id with the Message-ID it stands for. Null from [messageId] leaves the reminder as it is. */
    fun repair(r: Reminder, messageId: (folder: String, uid: Long) -> String?): Reminder {
        if (!isShort(r.threadRef)) return r
        val id = messageId(folder(r.threadRef), uid(r.threadRef))?.trim().orEmpty()
        return if (id.isBlank()) r else r.copy(threadRef = id)
    }

    /** A search that failed is [Verdict.Unknown], never "nobody replied". */
    fun check(r: Reminder, own: String, search: (String) -> List<Header>): Verdict {
        if (isShort(r.threadRef)) return Verdict.Unknown
        val found = runCatching { search(r.threadRef) }.getOrElse { return Verdict.Unknown }
        return if (Rules.replied(found, own)) Verdict.Answered else Verdict.Silent
    }

    /** What the reminder says when it is time to speak, or null to look again at the next job. */
    fun label(r: Reminder, v: Verdict, now: Long): String? = when (v) {
        Verdict.Answered -> null
        Verdict.Silent -> r.label.ifBlank { "No reply yet" }
        Verdict.Unknown -> if (now - r.due >= UNCHECKED_MS) "Could not check for a reply from ${r.person.substringBefore('@')}" else null
    }
}
