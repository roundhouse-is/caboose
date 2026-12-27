package app.caboose.folders

/**
 * The mails of a folder as conversations, by their own headers, see "Mails as conversations" in `docs/design/folder-many.md`. Free of
 * Android. What is cleaned here is only for showing: the stored subject and what the model reads stay as they came.
 */
object Conversations {
    /** The marks that mail programs put before the subject of a reply or a forward, also numbered as `Re[2]:`. */
    private val mark = Regex("^\\s*(?:(?:re|fwd?|aw|wg|sv|vs|antw|tr|rv|enc|res|r|ynt|odp|vl|vb|rif|doorst)\\s*(?:\\[\\d+]|\\(\\d+\\))?\\s*[:：]\\s*)+", RegexOption.IGNORE_CASE)
    private val space = Regex("\\s+")

    /** [s] without the reply and forward marks in front. The subject as it came when nothing is left. */
    fun subject(s: String): String = mark.replace(s, "").replace(space, " ").trim().ifEmpty { s.trim() }
    /** The [subject] of [s], blank when it is nothing but marks. */
    fun title(s: String): String = subject(s).takeIf { mark.replace(it, "").isNotBlank() }.orEmpty()
    /** What [m] is called: its own subject, else that of the conversation it is in among [mails]. Blank when none of them has one. */
    fun title(m: FolderMail, mails: List<FolderMail>): String = title(m.subject).ifEmpty {
        val ids = FolderFit.ids(m).toSet()
        mails.filter { !it.isPaper && it.id != m.id && FolderFit.ids(it).any(ids::contains) }.sortedBy { it.at }.firstNotNullOfOrNull { title(it.subject).ifEmpty { null } }.orEmpty()
    }
    /** True when [s] begins with a reply or forward mark. */
    fun replied(s: String) = mark.containsMatchIn(s)

    /** One conversation: [mails] oldest first, [auto] the automatic replies among them. */
    class Thread(val mails: List<FolderMail>) {
        val people: List<FolderMail> get() = mails.filter { !it.auto }
        val auto: Int get() = mails.count { it.auto }
        /** The newest mail that a person wrote, or the newest of all when there is none. */
        val latest: FolderMail get() = people.lastOrNull() ?: mails.last()
        val at: Long get() = mails.maxOf { it.at }
        val subject: String get() = (listOfNotNull(people.firstOrNull()) + mails).firstNotNullOfOrNull { title(it.subject).ifEmpty { null } }.orEmpty()
        val id: Long get() = mails.first().id
    }

    /**
     * [mails] as conversations, the newest first. Two mails are in one when they share a Message-ID through In-Reply-To or References, also
     * the id of a parent that is not in the folder. A mail without those, whose subject has a reply mark, joins the one with its subject.
     */
    fun of(mails: List<FolderMail>): List<Thread> {
        val l = mails.sortedWith(compareBy({ it.at }, { it.id }))
        val up = IntArray(l.size) { it }
        fun root(i: Int): Int { var x = i; while (up[x] != x) { up[x] = up[up[x]]; x = up[x] }; return x }
        fun join(a: Int, b: Int) { val x = root(a); val y = root(b); if (x != y) up[maxOf(x, y)] = minOf(x, y) }
        val byId = HashMap<String, Int>()
        l.forEachIndexed { i, m -> (listOf(m.messageId) + m.refs.split(' ')).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.forEach { id -> byId[id]?.let { join(it, i) } ?: run { byId[id] = i } } }
        val bySubject = HashMap<String, Int>()
        l.forEachIndexed { i, m -> if (m.refs.isNotBlank() || !replied(m.subject)) bySubject.putIfAbsent(subject(m.subject).lowercase(), root(i)) }
        l.forEachIndexed { i, m -> if (m.refs.isBlank() && replied(m.subject)) bySubject[subject(m.subject).lowercase()]?.let { join(it, i) } ?: bySubject.putIfAbsent(subject(m.subject).lowercase(), root(i)) }
        return l.indices.groupBy(::root).values.map { ix -> Thread(ix.map { l[it] }) }.sortedWith(compareByDescending<Thread> { it.at }.thenByDescending { it.id })
    }

    /** True for an answer that a program sent by itself (RFC 3834), from the headers of the mail, lower case names. */
    fun auto(header: (String) -> String): Boolean = header("auto-submitted").trim().lowercase().let { it.isNotEmpty() && !it.startsWith("no") } || header("x-autoreply").isNotBlank()
}
