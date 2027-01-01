package app.caboose.folders

import app.caboose.agent.ExplainInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure grouping, labeling, and lifecycle helpers for the health Overview hub, Review from papers,
 * Medicines groups, Conditions & findings, Care episodes, and Explain card headers.
 */
object HealthHub {
    const val VIEW_OVERVIEW = "overview"
    const val VIEW_REVIEW = "review"
    const val VIEW_MEDICINES = "medicines"
    const val VIEW_CONDITIONS = "conditions"
    const val VIEW_CARE_TEAM = "care_team"
    const val VIEW_DOCUMENTS = "documents"
    const val VIEW_EPISODE_PREFIX = "episode:"

    private val shortDateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val refGroup = Regex("[ \\t]*\\[(\\d+(?:\\s*,\\s*\\d+)*)](?!\\()")
    private val itemLine = Regex("^\\s*(?:[-*\\u2022]|\\d+[.)])\\s+(.+)$")
    private val standsOutPrefix = Regex("(?i)^(?:\\*\\*|__)?stands out:(?:\\*\\*|__)?\\s*(.*)$")
    private val notSeenPrefix = Regex("(?i)^(?:\\*\\*|__)?not seen(?: in this report)?(?:\\s*/\\s*ruled out)?:(?:\\*\\*|__)?\\s*(.*)$")
    private val reviewKinds = setOf("medicine", "diagnosis", "finding", "care_step", "safety_net")

    data class ReviewBadge(val label: String, val destination: String, val destinationBucket: String)

    data class ReviewGroup(
        val sourceId: Long,
        val title: String,
        val paperKind: String,
        val date: LocalDate?,
        val paper: FolderMail?,
        val entries: List<FolderEntry>,
    )

    data class MedicineGroups(
        val ongoing: List<FolderEntry>,
        val shortCourses: List<FolderEntry>,
        val asNeeded: List<FolderEntry>,
        val past: List<FolderEntry>,
    ) {
        val activeCount: Int get() = ongoing.size + shortCourses.size + asNeeded.size
    }

    sealed interface NextAction {
        val id: String
        val due: LocalDate?
        val title: String
        val tag: String
        val entry: FolderEntry

        data class RepeatOrder(
            override val entry: FolderEntry,
            override val title: String,
            override val due: LocalDate?,
            override val tag: String,
            val collect: Boolean,
            val note: String?,
        ) : NextAction {
            override val id: String get() = "med:${entry.id}:${if (collect) "collect" else "order"}"
        }

        data class FollowUp(
            override val entry: FolderEntry,
            override val title: String,
            override val due: LocalDate?,
            override val tag: String,
            val translation: String,
        ) : NextAction {
            override val id: String get() = "care:${entry.id}"
        }

        data class AdminStep(
            override val entry: FolderEntry,
            override val title: String,
            override val due: LocalDate?,
            override val tag: String,
        ) : NextAction {
            override val id: String get() = "step:${entry.id}"
        }
    }

    data class FindingGroup(
        val sourceId: Long,
        val title: String,
        val paperKind: String,
        val date: LocalDate?,
        val paper: FolderMail?,
        val entries: List<FolderEntry>,
    )

    data class EpisodeView(
        val episode: HealthEpisodes.Episode,
        val displayTitle: String,
        val archived: Boolean,
        val keptActive: Boolean,
        val shouldOfferArchive: Boolean,
        val visibleSafetyNets: List<FolderEntry>,
        val hiddenSafetyNets: List<FolderEntry>,
    )

    data class GlanceSplit(
        val standsOut: List<String>,
        val notSeen: List<String>,
        val other: List<String>,
    )

    fun paperTitle(paper: FolderMail?, paperKind: String, date: LocalDate?): String {
        val kindTitle = HealthEpisodes.paperKindTitle(paperKind)
        val rawTitle = paper?.title?.trim().orEmpty()
        val rawSubject = paper?.subject?.trim().orEmpty()
        val dateStr = date?.format(shortDateFmt).orEmpty()
        val base = when {
            kindTitle.isNotEmpty() -> kindTitle
            rawTitle.isNotEmpty() -> rawTitle
            rawSubject.isNotEmpty() -> rawSubject
            else -> "Paper"
        }
        return when {
            dateStr.isEmpty() -> base
            base.contains(dateStr, ignoreCase = true) -> base
            else -> "$base \u00B7 $dateStr"
        }
    }

    fun sourceDate(e: FolderEntry, paper: FolderMail?, zone: ZoneId): LocalDate? {
        val raw = when (e.kind) {
            "diagnosis" -> FolderCheck.date(HealthOrders.parseDiagnosis(e).date)
            "finding" -> FolderCheck.date(HealthOrders.parseFinding(e).date)
            "care_step", "safety_net" -> FolderCheck.date(HealthOrders.parseCareStep(e).date)
            "medicine" -> FolderCheck.date(HealthOrders.parseInfo(e).written)
            else -> null
        }
        if (raw != null) return raw
        val ms = paper?.at ?: e.at
        return if (ms > 0L) Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() else null
    }

    private fun entryPaperKind(e: FolderEntry): String = when (e.kind) {
        "care_step", "safety_net" -> HealthOrders.parseCareStep(e).paper_kind
        "finding" -> HealthOrders.parseFinding(e).paper_kind
        "diagnosis" -> HealthOrders.parseDiagnosis(e).paper_kind
        else -> ""
    }

    fun waitingEntries(entries: List<FolderEntry>): List<FolderEntry> =
        entries.filter { it.kind in reviewKinds && it.doubt == FolderEntry.AWAITS && !it.confirmed && !it.gone }

    fun reviewGroups(mails: List<FolderMail>, entries: List<FolderEntry>, zone: ZoneId = ZoneId.systemDefault()): List<ReviewGroup> {
        val waiting = waitingEntries(entries)
        if (waiting.isEmpty()) return emptyList()
        val mailById = mails.associateBy { it.id }
        val grouped = LinkedHashMap<Long, MutableList<FolderEntry>>()
        for (e in waiting) {
            val key = if (e.source == FolderEntry.MAIL && e.sourceId > 0L) e.sourceId else 0L
            grouped.getOrPut(key) { ArrayList() } += e
        }
        return grouped.map { (sourceId, list) ->
            val paper = if (sourceId > 0L) mailById[sourceId] else null
            val paperKind = list.firstNotNullOfOrNull { entryPaperKind(it).takeIf(String::isNotEmpty) }.orEmpty()
            val date = list.firstNotNullOfOrNull { sourceDate(it, paper, zone) }
            val title = paperTitle(paper, paperKind, date)
            val sorted = list.sortedWith(compareBy<FolderEntry>({ reviewSortRank(it) }, { it.id }))
            ReviewGroup(sourceId, title, paperKind, date, paper, sorted)
        }.sortedWith(compareByDescending<ReviewGroup> { it.date ?: LocalDate.MIN }.thenByDescending { it.sourceId })
    }

    private fun reviewSortRank(e: FolderEntry): Int = when (e.kind) {
        "medicine" -> 0
        "diagnosis" -> 1
        "finding" -> 2
        "care_step" -> if (e.label == "follow_up" || e.label == "appointment") 3 else 4
        "safety_net" -> 5
        else -> 6
    }

    fun reviewBadge(e: FolderEntry): ReviewBadge = when (e.kind) {
        "medicine" -> {
            val info = HealthOrders.parseInfo(e)
            when (HealthOrders.effectiveCourse(info)) {
                HealthOrders.COURSE_SHORT_TERM -> ReviewBadge(HealthWords.MED_SHORT_COURSE, "${HealthWords.MED_SHORT_COURSE} -> ${HealthWords.DEST_MEDICINES}", HealthWords.DEST_MEDICINES)
                HealthOrders.COURSE_AS_NEEDED -> ReviewBadge(HealthWords.MED_AS_NEEDED_ROW, "${HealthWords.MED_AS_NEEDED_ROW} -> ${HealthWords.DEST_MEDICINES}", HealthWords.DEST_MEDICINES)
                HealthOrders.COURSE_UNKNOWN -> ReviewBadge(HealthWords.MED_COURSE_UNKNOWN, "${HealthWords.MED_COURSE_UNKNOWN} -> ${HealthWords.DEST_MEDICINES}", HealthWords.DEST_MEDICINES)
                else -> ReviewBadge(HealthWords.MED_ONGOING, "${HealthWords.MED_ONGOING} -> ${HealthWords.DEST_MEDICINES}", HealthWords.DEST_MEDICINES)
            }
        }
        "diagnosis" -> ReviewBadge(HealthWords.CATEGORY_DIAGNOSIS, "${HealthWords.CATEGORY_DIAGNOSIS} -> ${HealthWords.DEST_CONDITIONS}", HealthWords.DEST_CONDITIONS)
        "finding" -> ReviewBadge(HealthWords.CATEGORY_FINDING, "${HealthWords.CATEGORY_FINDING} -> ${HealthWords.DEST_CONDITIONS}", HealthWords.DEST_CONDITIONS)
        "safety_net" -> ReviewBadge(HealthWords.WHEN_TO_GET_HELP, "${HealthWords.WHEN_TO_GET_HELP} -> ${HealthWords.DEST_EPISODE}", HealthWords.DEST_EPISODE)
        "care_step" -> when (e.label) {
            "follow_up" -> ReviewBadge(HealthWords.FOLLOW_UP, "${HealthWords.FOLLOW_UP} -> ${HealthWords.DEST_TODAY_NEXT}", HealthWords.DEST_TODAY_NEXT)
            "appointment" -> ReviewBadge(HealthWords.TYPE_APPOINTMENT, "${HealthWords.TYPE_APPOINTMENT} -> ${HealthWords.DEST_TODAY_NEXT}", HealthWords.DEST_TODAY_NEXT)
            "device" -> ReviewBadge(HealthWords.TYPE_DEVICE, "${HealthWords.TYPE_DEVICE} -> ${HealthWords.DEST_EPISODE}", HealthWords.DEST_EPISODE)
            "self_care" -> ReviewBadge(HealthWords.TYPE_SELF_CARE, "${HealthWords.TYPE_SELF_CARE} -> ${HealthWords.DEST_EPISODE}", HealthWords.DEST_EPISODE)
            else -> ReviewBadge(HealthWords.TYPE_CARE_STEP, "${HealthWords.TYPE_CARE_STEP} -> ${HealthWords.DEST_EPISODE}", HealthWords.DEST_EPISODE)
        }
        else -> ReviewBadge(e.kind, e.kind, HealthWords.TITLE)
    }

    fun destinationFor(entries: List<FolderEntry>): String {
        val buckets = entries.map { reviewBadge(it).destinationBucket }.distinct()
        return if (buckets.size == 1) buckets.single() else HealthWords.TITLE
    }

    fun medicineGroups(
        entries: List<FolderEntry>,
        region: String,
        today: LocalDate,
        closed: List<HealthOrders.Closed> = emptyList(),
        trips: List<HealthOrders.Away> = emptyList(),
    ): MedicineGroups {
        val kept = entries.filter { it.kind == "medicine" && it.sure && !it.gone }
        val ongoing = ArrayList<FolderEntry>()
        val shortCourses = ArrayList<FolderEntry>()
        val asNeeded = ArrayList<FolderEntry>()
        val past = ArrayList<FolderEntry>()
        for (e in kept) {
            val info = HealthOrders.parseInfo(e)
            if (HealthOrders.isPast(info)) {
                past += e
                continue
            }
            when (HealthOrders.effectiveCourse(info)) {
                HealthOrders.COURSE_SHORT_TERM, HealthOrders.COURSE_UNKNOWN -> shortCourses += e
                HealthOrders.COURSE_AS_NEEDED -> asNeeded += e
                else -> ongoing += e
            }
        }
        val ongoingSorted = ongoing.sortedWith(compareBy<FolderEntry> {
            val info = HealthOrders.parseInfo(it)
            val o = HealthOrders.order(it.value, info, region, closed, trips = trips)
            (o.orderBy ?: o.turn?.due)?.toEpochDay() ?: Long.MAX_VALUE
        }.thenBy { it.id })
        val shortSorted = shortCourses.sortedWith(compareBy<FolderEntry> {
            val info = HealthOrders.parseInfo(it)
            FolderCheck.date(info.end_date)?.toEpochDay() ?: Long.MAX_VALUE
        }.thenBy { it.id })
        val prnSorted = asNeeded.sortedBy { it.value.lowercase() }
        val pastSorted = past.sortedWith(compareByDescending<FolderEntry> {
            FolderCheck.date(HealthOrders.parseInfo(it).ended)?.toEpochDay() ?: Long.MIN_VALUE
        }.thenByDescending { it.id })
        return MedicineGroups(ongoingSorted, shortSorted, prnSorted, pastSorted)
    }

    /** Returns up to [limit] actionable one-time items for Today & next. Safety-net warnings and short/as-needed meds never appear here. */
    fun todayAndNext(
        state: FolderState,
        region: String,
        today: LocalDate,
        closed: List<HealthOrders.Closed> = emptyList(),
        trips: List<HealthOrders.Away> = emptyList(),
        limit: Int = 3,
    ): List<NextAction> {
        val out = ArrayList<NextAction>()
        for (e in state.health) {
            if (e.gone || !e.sure) continue
            when (e.kind) {
                "medicine" -> {
                    val info = HealthOrders.parseInfo(e)
                    if (!HealthOrders.repeats(info)) continue
                    val order = HealthOrders.order(e.value, info, region, closed, state.patient, trips)
                    val turn = order.turn ?: continue
                    val collect = info.stage == "collect"
                    val tag = if (collect) {
                        if (region.equals("DE", true)) HealthWords.MED_REDEEM else HealthWords.MED_COLLECT
                    } else HealthWords.MED_ORDER_BY
                    out += NextAction.RepeatOrder(e, turn.title, turn.due, tag, collect, turn.line)
                }
                "care_step" -> {
                    if (e.label != "follow_up" && e.label != "appointment") continue
                    val info = HealthOrders.parseCareStep(e)
                    val due = FolderCheck.date(e.due.ifBlank { info.due })
                    val tag = if (e.label == "appointment") HealthWords.TYPE_APPOINTMENT else HealthWords.FOLLOW_UP
                    val title = e.words.ifBlank { e.value }.ifBlank { e.quote }
                    val trans = if (e.words.isNotBlank() && e.value.isNotBlank() && e.words != e.value) e.value else ""
                    out += NextAction.FollowUp(e, title, due, tag, trans)
                }
            }
        }
        for (e in state.stepCards) {
            if (e.kind == "safety_net" || e.gone) continue
            val tag = if (e.who == "person") HealthWords.FOLLOW_UP else HealthWords.WAITING_ON_PRACTICE
            out += NextAction.AdminStep(e, e.words, FolderCheck.date(e.due), tag)
        }
        return out.sortedWith(compareBy<NextAction>(
            { it.due?.toEpochDay() ?: Long.MAX_VALUE },
            { when (it) { is NextAction.RepeatOrder -> 0; is NextAction.FollowUp -> 1; is NextAction.AdminStep -> 2 } },
            { it.entry.id },
        )).take(limit)
    }

    fun findingsByPaper(mails: List<FolderMail>, entries: List<FolderEntry>, zone: ZoneId = ZoneId.systemDefault()): List<FindingGroup> {
        val kept = entries.filter { it.kind == "finding" && it.sure && !it.gone }
        if (kept.isEmpty()) return emptyList()
        val mailById = mails.associateBy { it.id }
        val grouped = LinkedHashMap<Long, MutableList<FolderEntry>>()
        for (e in kept) {
            val key = if (e.source == FolderEntry.MAIL && e.sourceId > 0L) e.sourceId else 0L
            grouped.getOrPut(key) { ArrayList() } += e
        }
        return grouped.map { (sourceId, list) ->
            val paper = if (sourceId > 0L) mailById[sourceId] else null
            val paperKind = list.firstNotNullOfOrNull { HealthOrders.parseFinding(it).paper_kind.takeIf(String::isNotEmpty) }.orEmpty()
            val date = list.firstNotNullOfOrNull { sourceDate(it, paper, zone) }
            FindingGroup(sourceId, paperTitle(paper, paperKind, date), paperKind, date, paper, list.sortedBy { it.id })
        }.sortedWith(compareByDescending<FindingGroup> { it.date ?: LocalDate.MIN }.thenByDescending { it.sourceId })
    }

    fun episodeViews(
        mails: List<FolderMail>,
        entries: List<FolderEntry>,
        told: FolderTold,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<EpisodeView> {
        val keptOnly = entries.filter { !it.gone && it.sure }
        val episodes = HealthEpisodes.group(mails, keptOnly, zone)
        return episodes.map { ep ->
            val archived = ep.sourceId in told.archivedEpisodes
            val keptActive = ep.sourceId in told.keptActiveEpisodes
            val shortMedsDone = ep.medicines.all { e ->
                val info = HealthOrders.parseInfo(e)
                val days = info.duration_days.trim().toIntOrNull()?.takeIf { it > 0 }
                val baseStart = FolderCheck.date(info.written) ?: FolderCheck.date(info.began) ?: sourceDate(e, ep.paper, zone)
                val effectiveEnd = FolderCheck.date(info.end_date)
                    ?: if (baseStart != null && days != null) baseStart.plusDays((days - 1).toLong()) else null
                HealthOrders.isPast(info) || (effectiveEnd != null && effectiveEnd.isBefore(today))
            }
            val followUps = ep.careSteps.filter { it.label == "follow_up" || it.label == "appointment" || it.label == "booked" }
            val followUpsDone = followUps.all { e ->
                val due = FolderCheck.date(e.due.ifBlank { HealthOrders.parseCareStep(e).due })
                e.label == "booked" || (due != null && due.isBefore(today))
            }
            val hasCompletable = ep.medicines.isNotEmpty() || followUps.isNotEmpty()
            val shouldOffer = !archived && !keptActive && hasCompletable && shortMedsDone && followUpsDone
            val hiddenSet = told.hiddenSafetyNets.toSet()
            val visibleSafety = ep.safetyNets.filter { it.id !in hiddenSet }
            val hiddenSafety = ep.safetyNets.filter { it.id in hiddenSet }
            val displayTitle = paperTitle(ep.paper, ep.paperKind, ep.date)
            EpisodeView(ep, displayTitle, archived, keptActive, shouldOffer, visibleSafety, hiddenSafety)
        }
    }

    fun isSavedExplanation(m: FolderMail): Boolean = explainsPaperId(m) != null

    fun explainsPaperId(m: FolderMail): Long? {
        if (m.data.isBlank() || !m.data.trimStart().startsWith('{')) return null
        val o = runCatching { Json.parseToJsonElement(m.data) as? JsonObject }.getOrNull() ?: return null
        val p = o["explains"] as? JsonPrimitive ?: return null
        return p.longOrNull
    }

    fun stripParagraphRefs(text: String): String = refGroup.replace(text, "").trim()

    fun splitAtAGlance(section: ExplainParse.Section?): GlanceSplit {
        if (section == null) return GlanceSplit(emptyList(), emptyList(), emptyList())
        val standsOut = ArrayList<String>()
        val notSeen = ArrayList<String>()
        val other = ArrayList<String>()
        for (line in section.body.split('\n')) {
            val raw = itemLine.matchEntire(line)?.groupValues?.get(1)?.trim() ?: line.trim()
            if (raw.isEmpty()) continue
            val m1 = standsOutPrefix.matchEntire(raw)
            if (m1 != null) {
                val rest = stripParagraphRefs(m1.groupValues[1].trim())
                if (rest.isNotEmpty()) standsOut += rest
                continue
            }
            val m2 = notSeenPrefix.matchEntire(raw)
            if (m2 != null) {
                val rest = stripParagraphRefs(m2.groupValues[1].trim())
                if (rest.isNotEmpty()) notSeen += rest
                continue
            }
            other += stripParagraphRefs(raw)
        }
        return GlanceSplit(standsOut, notSeen, other)
    }

    fun paperHeaderLabel(info: ExplainInfo, paper: FolderMail?, zone: ZoneId = ZoneId.systemDefault()): String {
        val name = paper?.title?.trim().orEmpty()
            .ifEmpty { info.paperName.trim() }
            .ifEmpty { paper?.subject?.trim().orEmpty() }
            .ifEmpty { "Report" }
        val date = paper?.at?.takeIf { it > 0L }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val dateStr = date?.format(shortDateFmt).orEmpty()
        return when {
            dateStr.isEmpty() -> name
            name.contains(dateStr, ignoreCase = true) -> name
            else -> "$name \u00B7 $dateStr"
        }
    }
}
