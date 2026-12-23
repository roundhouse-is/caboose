package app.caboose.folders

import kotlinx.serialization.json.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What Tidy up proposes, from the rules and the decision model's sure answers. */
enum class TidyVerb(val word: String) { MOVE("Move"), TAKE_OUT("Take out"), PUT_TOGETHER("Put together"), SPLIT("Split"), CLOSE("Close") }

data class TidyFolder(val folder: Folder, val mails: List<FolderMail>, val entries: List<FolderEntry>)

data class TidyProposal(
    val key: String,
    val verb: TidyVerb,
    val folderId: Long,
    val folderName: String,
    val mailId: Long = 0,
    val title: String,
    val meta: String = "",
    val toId: Long = 0,
    val toName: String = "",
    val otherId: Long = 0,
    val otherName: String = "",
    val numbers: List<String> = emptyList(),
    val reason: String,
    val mark: String,
)

/** The questions asked of the decision model. Null means it did not answer. */
class TidyAsks(
    val belongs: suspend (TidyFolder, FolderMail) -> Boolean? = { _, _ -> null },
    val sameMatter: suspend (TidyFolder, TidyFolder) -> Boolean? = { _, _ -> null },
    val sameMatterGroups: suspend (TidyFolder, List<FolderMail>, List<FolderMail>) -> Boolean? = { _, _, _ -> null },
    val receipt: suspend (TidyFolder, FolderMail) -> Boolean? = { _, _ -> null },
)

/** Tidy up: pure proposals from the rules and the sure answers of the decision model. */
object FolderTidy {
    private val dayFmt = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
    private val longDayFmt = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private fun date(ms: Long, zone: ZoneId): String = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().format(dayFmt)
    private fun date(d: LocalDate): String = d.format(dayFmt)
    private fun title(m: FolderMail): String = Conversations.subject(m.subject).ifBlank { m.subject.ifBlank { "Mail" } }
    private fun from(m: FolderMail): String = if (m.own) "You" else m.senderName.ifBlank { m.sender }
    private fun meta(m: FolderMail, zone: ZoneId): String = "${from(m)}, ${date(m.at, zone)}"

    fun mark(f: TidyFolder): String = buildString {
        append(f.folder.id).append(':').append(f.folder.shown).append(':').append(f.folder.state).append(':')
        f.mails.sortedBy { it.id }.forEach { append(it.id).append('/').append(it.place).append(it.byPerson).append(it.messageId).append(',') }
        append(';')
        f.entries.sortedBy { it.id }.forEach { append(it.id).append('/').append(it.fix).append(it.replacedBy).append(',') }
    }
    fun marks(vararg fs: TidyFolder): String = fs.joinToString("|") { mark(it) }
    fun closeMarker(f: TidyFolder): String {
        val last = f.mails.filter { it.place == FolderMail.IN && !it.isPaper }.maxOfOrNull { it.at } ?: 0L
        return "${f.mails.size}:${f.entries.size}:$last"
    }

    private fun numberLabel(f: TidyFolder, value: String, fallback: String): String {
        val e = FolderPapers.counted(f.mails, f.entries).firstOrNull { it.kind == "number" && it.value.equals(value, true) }
        val l = e?.label ?: return fallback
        return when (l) { "phone" -> "phone"; "address" -> "address"; else -> "$l number" }
    }

    private fun tripDays(f: TidyFolder, zone: ZoneId): List<LocalDate> {
        val s = FolderState(f.mails, f.entries, zone)
        val t = s.trip ?: return emptyList()
        return (t.days.map { it.day } + t.stops.flatMap { listOfNotNull(it.day, it.endDay) }).distinct().sorted()
    }

    /** The most mails of each answer the person gave that the server's check sees as examples. */
    private const val DECIDED = 6

    /**
     * What BELONGS reads. The folder comes first, then the mail, and last the mails the person kept in or took out of this folder, so the
     * check learns from them. Those change only when the person decides, never from turn to turn.
     */
    fun belongsState(f: TidyFolder, m: FolderMail, zone: ZoneId): JsonObject = buildJsonObject {
        val senders = FolderKey.of(f.mails.filter { it.id != m.id }).senders.sorted()
        put("folder", buildJsonObject {
            put("name", f.folder.shown)
            put("said", f.folder.said.trim())
            put("numbers", JsonArray(FolderPapers.counted(f.mails, f.entries).filter { it.kind == "number" && !it.gone }.map { JsonPrimitive(it.value) }))
            put("senders", JsonArray(senders.take(12).map { JsonPrimitive(it) }))
        })
        put("mail", buildJsonObject {
            put("subject", m.subject)
            put("sender", if (m.senderName.isBlank()) m.sender else "${m.senderName} <${m.sender}>")
            put("known_sender", FolderFit.sender(m.sender) in senders)
            put("text", app.caboose.mail.MailText.clean(FolderRead.fresh(m.text)).take(600))
        })
        put("decided", JsonArray(decided(f, m).map { d ->
            buildJsonObject {
                put("subject", d.subject)
                put("sender", if (d.senderName.isBlank()) d.sender else "${d.senderName} <${d.sender}>")
                put("belongs", d.place == FolderMail.IN)
            }
        }))
    }

    /** The mails of [f] that the person kept in or took out, newest of each first, without [m]. */
    internal fun decided(f: TidyFolder, m: FolderMail): List<FolderMail> {
        val mine = f.mails.filter { it.byPerson && it.id != m.id && !it.own && !it.isPaper && (it.place == FolderMail.IN || it.place == FolderMail.OUT) }
            .sortedWith(compareByDescending<FolderMail> { it.at }.thenBy { it.id })
        return mine.filter { it.place == FolderMail.IN }.take(DECIDED) + mine.filter { it.place == FolderMail.OUT }.take(DECIDED)
    }

    fun sameMatterState(a: TidyFolder, b: TidyFolder): JsonObject = buildJsonObject {
        fun one(f: TidyFolder) = buildJsonObject {
            put("name", f.folder.shown)
            put("said", f.folder.said)
            put("numbers", JsonArray(FolderPapers.counted(f.mails, f.entries).filter { it.kind == "number" && !it.gone }.map { JsonPrimitive(it.value) }))
        }
        put("first", one(a)); put("second", one(b))
    }

    fun sameMatterGroupsState(f: TidyFolder, a: List<FolderMail>, b: List<FolderMail>): JsonObject = buildJsonObject {
        put("folder", f.folder.shown)
        put("first", buildJsonArray { a.take(12).forEach { add(JsonPrimitive(it.subject)) } })
        put("second", buildJsonArray { b.take(12).forEach { add(JsonPrimitive(it.subject)) } })
    }

    internal fun receiptDateReason(day: LocalDate, first: LocalDate, last: LocalDate, today: LocalDate): String {
        val showYear = day.year != first.year || first.year != last.year
        val fmt = if (showYear) longDayFmt else dayFmt
        val d = day.format(fmt)
        val range = if (first.month == last.month && first.year == last.year) "${first.dayOfMonth} to ${last.format(fmt)}" else "${first.format(fmt)} to ${last.format(fmt)}"
        val tense = if (last.isAfter(today)) "is" else "was"
        return "Dated $d; the trip $tense $range"
    }

    internal fun doneLine(made: Int, skipped: Int): String {
        val base = if (made == 1) "1 change made." else "$made changes made."
        val left = when (skipped) {
            0 -> ""
            1 -> " 1 was left: its folder changed."
            else -> " $skipped were left: their folders changed."
        }
        return base + left
    }

    /** The word for leaving a proposal as it is, the other answer of its row. */
    fun keepWord(v: TidyVerb): String = when (v) {
        TidyVerb.MOVE -> "Keep here"
        TidyVerb.TAKE_OUT -> "Keep in this folder"
        TidyVerb.PUT_TOGETHER -> "Keep apart"
        TidyVerb.SPLIT -> "Keep whole"
        TidyVerb.CLOSE -> "Keep open"
    }

    /** The main button, which makes the [changes] and keeps the rest. */
    fun makeLabel(changes: Int, keeps: Int): String = when {
        changes == 0 -> "Keep as it is"
        keeps == 0 -> if (changes == 1) "Make 1 change" else "Make $changes changes"
        else -> "Make $changes, keep $keeps"
    }

    /** The same for a screen reader, with nothing left to guess. */
    fun makeSpoken(changes: Int, keeps: Int): String = when {
        changes == 0 || keeps == 0 -> makeLabel(changes, keeps)
        else -> "${if (changes == 1) "Make 1 change" else "Make $changes changes"}, keep $keeps as ${if (keeps == 1) "it is" else "they are"}"
    }

    internal fun doneSummary(applied: List<TidyVerb>, kept: Int = 0): String {
        if (applied.isEmpty() && kept == 0) return ""
        val labels = listOf(
            TidyVerb.MOVE to "moved",
            TidyVerb.TAKE_OUT to "taken out",
            TidyVerb.PUT_TOGETHER to "put together",
            TidyVerb.SPLIT to "split",
            TidyVerb.CLOSE to "closed",
        )
        val parts = labels.mapNotNull { (verb, label) ->
            val count = applied.count { it == verb }
            if (count > 0) "$count $label" else null
        } + listOfNotNull(if (kept > 0) "$kept kept" else null)
        return if (parts.isEmpty()) "" else parts.joinToString(", ") + "."
    }

    suspend fun propose(
        folders: List<TidyFolder>,
        focus: Long? = null,
        today: LocalDate,
        nowMs: Long = today.atStartOfDay().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        zone: ZoneId = ZoneId.systemDefault(),
        asks: TidyAsks = TidyAsks(),
        excluded: Set<Long> = emptySet(),
    ): List<TidyProposal> {
        val open = folders.filter { it.folder.state == Folder.KEPT && it.folder.id !in excluded }
        val scope = if (focus == null) open else open.filter { it.folder.id == focus }
        val keys = folders.associate { it.folder.id to FolderKey.of(it.mails) }
        val out = ArrayList<TidyProposal>()
        val handled = HashSet<Pair<Long, Long>>()

        // 1. Moves and take-outs of each folder in scope.
        for (f in scope) {
            if (f.folder.kind == Folder.HEALTH) continue
            val others = open.filter { it.folder.id != f.folder.id && it.folder.kind != Folder.HEALTH }
            val twins = others.filter { FolderFit.twin(f.mails, it.mails) }.map { it.folder.id }.toSet()
            for (m in f.mails.filter { !it.isPaper && it.place == FolderMail.IN && !it.own && !it.byPerson }) {
                val ownOthers = FolderKey.of(f.mails.filter { it.id != m.id })
                // Its number stands in another folder and not in this one.
                var moved = false
                for (o in others) {
                    if (o.folder.id in twins) continue
                    val ok = keys.getValue(o.folder.id)
                    val n = ok.numbers.firstOrNull { FolderFit.has(m, it) } ?: continue
                    if (ownOthers.numbers.any { FolderFit.has(m, it) }) continue
                    out += TidyProposal("move:${f.folder.id}:${m.id}:${o.folder.id}", TidyVerb.MOVE, f.folder.id, f.folder.shown, m.id, title(m), meta(m, zone),
                        toId = o.folder.id, toName = o.folder.shown,
                        reason = "Its ${numberLabel(f, n, "booking number")} $n is the one in ${o.folder.shown}", mark = marks(f, o))
                    handled += f.folder.id to m.id; moved = true; break
                }
                if (moved) continue
                // A reply in a conversation of another folder.
                for (o in others) {
                    if (o.folder.id in twins) continue
                    val ok = keys.getValue(o.folder.id)
                    if (FolderFit.ids(m).any { it in ok.ids } && ownOthers.ids.none { it in ok.ids }) {
                        out += TidyProposal("move:${f.folder.id}:${m.id}:${o.folder.id}", TidyVerb.MOVE, f.folder.id, f.folder.shown, m.id, title(m), meta(m, zone),
                            toId = o.folder.id, toName = o.folder.shown,
                            reason = "A reply in a conversation of ${o.folder.shown}", mark = marks(f, o))
                        handled += f.folder.id to m.id; moved = true; break
                    }
                }
                if (moved) continue

                // The decision model, for a trip receipt or a matter it can name.
                val days = tripDays(f, zone)
                if (days.isNotEmpty()) {
                    val day = Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate()
                    val plan = FolderPapers.counted(f.mails, f.entries).any { it.source == FolderEntry.MAIL && it.sourceId == m.id && it.kind == Leg.KIND }
                    if ((day < days.first() || day > days.last()) && !plan) {
                        out += TidyProposal("take_out:${f.folder.id}:${m.id}", TidyVerb.TAKE_OUT, f.folder.id, f.folder.shown, m.id, title(m), meta(m, zone),
                            reason = receiptDateReason(day, days.first(), days.last(), today), mark = marks(f))
                        handled += f.folder.id to m.id; continue
                    }
                    when (asks.receipt(f, m)) {
                        false -> {
                            out += TidyProposal("take_out:${f.folder.id}:${m.id}", TidyVerb.TAKE_OUT, f.folder.id, f.folder.shown, m.id, title(m), meta(m, zone),
                                reason = "Your server's check: not from this trip", mark = marks(f))
                            handled += f.folder.id to m.id; continue
                        }
                        true -> { handled += f.folder.id to m.id; continue }
                        null -> Unit
                    }
                }
                if (m.fits == "no") continue
                val here = asks.belongs(f, m) ?: continue
                if (here) continue
                val sharing = others.filter { o ->
                    val ok = keys.getValue(o.folder.id)
                    FolderFit.sender(m.sender) in ok.senders || ok.numbers.any { FolderFit.has(m, it) }
                }
                val yes = ArrayList<TidyFolder>()
                for (o in sharing) if (asks.belongs(o, m) == true) yes += o
                when (yes.size) {
                    1 -> {
                        val o = yes[0]
                        out += TidyProposal("move:${f.folder.id}:${m.id}:${o.folder.id}", TidyVerb.MOVE, f.folder.id, f.folder.shown, m.id, title(m), meta(m, zone),
                            toId = o.folder.id, toName = o.folder.shown,
                            reason = "Your server's check: about ${o.folder.shown}, not this trip", mark = marks(f, o))
                        handled += f.folder.id to m.id
                    }
                    0 -> {
                        out += TidyProposal("take_out:${f.folder.id}:${m.id}", TidyVerb.TAKE_OUT, f.folder.id, f.folder.shown, m.id, title(m), meta(m, zone),
                            reason = "Your server's check: not about this folder", mark = marks(f))
                        handled += f.folder.id to m.id
                    }
                    else -> Unit
                }
            }
        }

        // 2. Put together, by numbers and mails or by the decision model.
        val pairs = ArrayList<Pair<TidyFolder, TidyFolder>>()
        for (i in open.indices) for (j in i + 1 until open.size) {
            val a = open[i]; val b = open[j]
            if (a.folder.kind == Folder.HEALTH || b.folder.kind == Folder.HEALTH) continue
            if (focus != null && a.folder.id != focus && b.folder.id != focus) continue
            pairs += a to b
        }
        for ((a, b) in pairs) {
            val key = FolderJoin.apartKey(a.folder.id, b.folder.id)
            if (key in FolderTold.of(a.folder).apart || key in FolderTold.of(b.folder).apart) continue
            val ka = keys.getValue(a.folder.id); val kb = keys.getValue(b.folder.id)
            if (FolderFit.twin(a.mails, b.mails)) {
                val common = ka.numbers.firstOrNull { n -> kb.numbers.any { it.equals(n, true) } }
                val reason = if (common != null) "Both have ${numberLabel(a, common, "case number")} $common" else "Most of their mails are the same"
                out += TidyProposal("put:${a.folder.id}:${b.folder.id}", TidyVerb.PUT_TOGETHER, a.folder.id, a.folder.shown,
                    title = "With ${b.folder.shown}", toId = a.folder.id, toName = "One folder, ${a.folder.shown}", otherId = b.folder.id, otherName = b.folder.shown,
                    reason = reason, mark = marks(a, b))
            } else {
                val sender = ka.senders.any { it in kb.senders }
                val num = ka.numbers.any { n -> kb.numbers.any { it.equals(n, true) } }
                val trips = tripDays(a, zone).toSet().any { it in tripDays(b, zone).toSet() }
                if ((sender || num || trips) && asks.sameMatter(a, b) == true) {
                    out += TidyProposal("put:${a.folder.id}:${b.folder.id}", TidyVerb.PUT_TOGETHER, a.folder.id, a.folder.shown,
                        title = "With ${b.folder.shown}", toId = a.folder.id, toName = "One folder, ${a.folder.shown}", otherId = b.folder.id, otherName = b.folder.shown,
                        reason = "Your server's check: both are about the same matter", mark = marks(a, b))
                }
            }
        }

        // 3. Split a folder that holds two numbers of two or more mails each.
        for (f in scope) {
            if (f.folder.kind == Folder.HEALTH) continue
            val mails = f.mails.filter { !it.isPaper && it.place == FolderMail.IN && !it.own && it.number.isNotEmpty() }
            val groups = mails.groupBy { it.number }
            if (groups.size != 2) continue
            val sorted = groups.entries.sortedBy { it.key }
            if (sorted.any { it.value.size < 2 }) continue
            val nums = sorted.map { it.key }
            if (FolderTold.of(f.folder).splitSkip == nums.joinToString(",")) continue
            val ans = asks.sameMatterGroups(f, sorted[0].value, sorted[1].value) ?: continue
            if (ans) continue
            val a = sorted[0]; val b = sorted[1]
            val each = if (a.value.size == b.value.size) "${a.value.size} mails each: ${a.key} and ${b.key}" else "${a.value.size} and ${b.value.size} mails: ${a.key} and ${b.key}"
            out += TidyProposal("split:${f.folder.id}:${nums.joinToString(",")}", TidyVerb.SPLIT, f.folder.id, f.folder.shown,
                title = f.folder.shown, toName = "A new folder for each number", numbers = nums,
                reason = "Two order numbers, $each", mark = marks(f))
        }

        // 4. Close a folder that is finished or quiet.
        for (f in scope) {
            if (f.folder.kind == Folder.HEALTH) continue
            val state = FolderState(f.mails, f.entries, zone)
            if (state.stepCards.isNotEmpty()) continue
            val future = state.timeline.any { e ->
                if (!e.current) return@any false
                val d = when (e.kind) {
                    "deadline", "appointment" -> FolderCheck.date(e.value)
                    Leg.KIND -> FolderCheck.date(e.value)
                    else -> null
                }
                d != null && d >= today
            }
            if (future) continue
            val days = tripDays(f, zone)
            val lastDay = days.lastOrNull()
            var reason: String? = null
            if (lastDay != null && today > lastDay) reason = "The trip ended on ${date(lastDay)}"
            else {
                val last = f.mails.filter { it.place == FolderMail.IN && !it.isPaper }.maxOfOrNull { it.at }
                if (last != null) {
                    val ld = Instant.ofEpochMilli(last).atZone(zone).toLocalDate()
                    if (!ld.isAfter(today.minusDays(30))) reason = "Nothing open, no mail since ${date(ld)}"
                }
            }
            if (reason == null) continue
            if (FolderTold.of(f.folder).closeSkip == closeMarker(f)) continue
            out += TidyProposal("close:${f.folder.id}", TidyVerb.CLOSE, f.folder.id, f.folder.shown,
                title = f.folder.shown, toName = "Closed, stays readable", reason = reason, mark = marks(f))
        }
        return out
    }

}
