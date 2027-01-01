package app.caboose.actions

import app.caboose.folders.FolderRemind
import app.caboose.folders.FolderShelfRules
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ActionKind(val key: String) {
    APPROVAL("approval"),
    RUN("run"),
    FOLDER_STEP("folder_step"),
    FOLDER_REPLY("folder_reply"),
    FOLDER_DECIDE("folder_decide"),
    FOLDER_SILENCE("folder_silence"),
    LETTER_STEP("letter_step"),
    BILL("bill"),
    REMINDER("reminder"),
    MAIL_REMINDER("mail_reminder"),
    REPLY_DRAFT("reply_draft"),
    PARCEL_TODAY("parcel_today"),
    RETURN_DAY("return_day"),
    DEAL("deal"),
    ORDER_LATE("order_late"),
    ORDER_MISSING("order_missing"),
    CARRIER_ASKS("carrier_asks"),
    WATCH_STILL("watch_still"),
    /** A parcel that waits at a shop or a locker, see [app.caboose.parcel.Parcel]. */
    PICKUP("pickup"),
    SUBSCRIPTION_CANCEL("subscription_cancel"),
    GIFT("gift"),
    WATCH_ACTION("watch_action"),
    WATCH_BLOCKED("watch_blocked"),
    WATCH_FAILED("watch_failed"),
    WATCH_CHECK_IN("watch_check_in");

    companion object {
        fun of(key: String): ActionKind? = entries.firstOrNull { it.key == key }
    }
}

enum class ActionGroup(val key: String, val title: String) {
    OK("ok", "Waiting for you"),
    OVERDUE("overdue", "Overdue"),
    TODAY("today", "Today"),
    TOMORROW("tomorrow", "Tomorrow"),
    LATER("later", "Later"),
    NO_DAY("noday", "No day"),
    LOOK("look", "To look at"),
}

sealed interface ActionTarget {
    data class ChatGate(val gateId: String, val chatId: String?, val temporary: Boolean) : ActionTarget
    /** [asks]: its answer only asks, so it waits for words and not for an OK. */
    data class RunStop(val automationId: Long, val chatId: String?, val asks: Boolean = false) : ActionTarget
    data class FolderStep(val folderId: Long, val entryId: Long, /** Of Your people: it opens the page of the person. */ val people: Boolean = false) : ActionTarget
    /** A birthday of Your people, [entryId], on [day]. */
    data class Birthday(val folderId: Long, val entryId: Long, val day: String) : ActionTarget
    data class FolderReply(val folderId: Long, val entryId: Long) : ActionTarget
    data class Medicine(val folderId: Long, val entryId: Long, val stage: String) : ActionTarget
    data class FolderDecide(val folderId: Long, val entryId: Long) : ActionTarget
    data class FolderSilence(val folderId: Long, val about: String) : ActionTarget
    data class LetterStep(val messageId: Long, val itemIndex: Int, val folderId: Long) : ActionTarget
    data class BillPay(val messageId: Long) : ActionTarget
    data class Plain(val reminderId: Long) : ActionTarget
    data class Mail(val accountId: String, val reminderId: String) : ActionTarget
    data class ReplyDraft(val draftId: String, val chatId: String?) : ActionTarget
    data class ParcelToday(val orderId: Long, val trackingUrl: String = "") : ActionTarget
    data class ReturnDay(val orderId: Long, val returnUrl: String = "") : ActionTarget
    data class Deal(val watchId: Long, val dealId: Long) : ActionTarget
    data class OrderLate(val orderId: Long) : ActionTarget
    data class OrderMissing(val orderId: Long) : ActionTarget
    data class CarrierAsks(val orderId: Long, val entryId: Long, val trackingUrl: String = "") : ActionTarget
    data class WatchStill(val watchId: Long) : ActionTarget
    /** [last]: it is the last day. [ask]: that was yesterday. */
    data class Pickup(val parcelId: String, val last: Boolean = false, val ask: Boolean = false, val unsure: Boolean = false) : ActionTarget
    data class SubscriptionCancel(val folderId: Long, val entryId: Long, val cancelBy: String) : ActionTarget
    data class Gift(val occasion: String, val title: String, val day: String, val eventKey: String, val person: String) : ActionTarget
    data class WatchAction(val watchId: Long, val eventId: Long, val url: String = "") : ActionTarget
    data class WatchIssue(val watchId: Long, val url: String = "") : ActionTarget
    data class WatchCheckIn(val watchId: Long, val eventId: Long = 0L) : ActionTarget
    data object None : ActionTarget
}

data class ActionInput(
    val id: String,
    val kind: ActionKind,
    val title: String,
    val fromKind: String,
    val fromName: String,
    val at: Long,
    val dueDay: LocalDate? = null,
    val dueTime: LocalTime? = null,
    val folderId: String = "",
    val folderName: String = "",
    /** A second line under the row, such as how to redeem a repeat in Germany. */
    val note: String = "",
    val snoozedUntil: LocalDate? = null,
    val excluded: Boolean = false,
    val primaryButton: String = "",
    val target: ActionTarget = ActionTarget.None,
    val gateSummary: String = "",
    val gateTool: String = "",
    val gateRisk: String = "",
    val gateYes: String = "Allow once",
    /** The name of the health folder that it is of, itself or by its chat. While the lock is shut a question says no more than that, and nor does any other row on Chats. */
    val health: String = "",
    /** The paper it stands on. Null when that is not known, and then it is no other row's twin. */
    val page: ActionPage? = null,
    /** The same letter, scanned in a chat, asks for the same thing. It has no row of its own, and Done ends both. */
    val twin: ActionTarget.LetterStep? = null,
)

/** The [text] of a paper, and the sentence of it that asks. */
data class ActionPage(val quote: String, val text: String) {
    /** Every number of the page tells one letter from another, such as that of an invoice. The sentence is what two readings of one letter share. */
    fun same(o: ActionPage): Boolean = plain(text).isNotEmpty() && (plain(text) == plain(o.text) || numbers(text) == numbers(o.text) && plain(quote).isNotEmpty() && plain(quote) == plain(o.quote))
    private fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()
    private fun numbers(s: String) = long.findAll(s).map { it.value }.toSet()
    private companion object { val long = Regex("[0-9]{4,}") }
}

data class ActionRow(
    val id: String,
    val kind: ActionKind,
    val group: ActionGroup,
    val title: String,
    val whenText: String,
    val fromText: String,
    val note: String = "",
    val overdue: Boolean,
    val button: String,
    val menu: List<String>,
    val input: ActionInput,
)

data class ActionSection(val group: ActionGroup, val rows: List<ActionRow>)

data class ActionBoard(
    val sections: List<ActionSection>,
    val count: Int,
    val overdueCount: Int,
) {
    val rows: List<ActionRow> get() = sections.flatMap { it.rows }
    val empty: Boolean get() = sections.isEmpty()
}

data class MorningCandidate(
    val id: String,
    /** What to do with its day, as a title: "Send the signed form today". */
    val label: String,
    /** Its folder or who it is from. */
    val place: String = "",
    /** The day it ends. Null when it has none. */
    val day: LocalDate? = null,
    /** False for what costs nothing when it waits: it stands under Your turn and never rings. */
    val rings: Boolean = true,
    val ownTime: Boolean = false,
    val done: Boolean = false,
    val snoozedUntil: LocalDate? = null,
    /** The day from which it is worth saying once more. Null when once is enough. */
    val again: LocalDate? = null,
    /** The person moved it to this evening, see [MorningNotice.later]. It then speaks beside the one notice of the day. */
    val evening: Boolean = false,
    /** It is of a folder, which says it in a notice of its own when nothing else rings. */
    val own: Boolean = false,
    /** The name of its health folder while the lock is on, or blank. The notice then says no more than that something is there. */
    val health: String = "",
    /** What it is about when several candidates are one thing for the person, or blank when it is one by itself. */
    val thing: String = "",
    /** The link that opens it. Blank leads to Your turn. */
    val link: String = "",
)

/**
 * What the gathered notice said last: its day, and for each thing the day on which it was said. Days as they are written, see [LocalDate.toString].
 * [shown] are the things of that notice, which Later moves, with the day each ends or blank.
 */
@kotlinx.serialization.Serializable
data class MorningSaid(val day: String = "", val items: Map<String, String> = emptyMap(), val shown: Map<String, String> = emptyMap())

data class MorningGathered(
    val title: String,
    val body: String,
    /** The one line under the title while the notice is closed. */
    val closed: String,
    val count: Int,
    val lockedTitle: String,
    val lockedBody: String,
    val items: List<MorningCandidate>,
)

/** [waits]: how many things can wait, which is the last line of whatever notice rings. */
data class MorningPlan(
    val gathered: MorningGathered?,
    val separate: List<MorningCandidate>,
    val waits: Int = 0,
)

/** Pure rules for Your turn, morning notice gathering, and count-only widget text. Tested against actions.json. */
object ActionRules {
    private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    private fun asks(i: ActionInput) = i.title.trim().lowercase() to i.dueDay

    /** Fills in [ActionInput.page] from [pages], by the ids of the rows, only where a letter and a folder ask for the same thing: it reads files. */
    fun paged(all: List<ActionInput>, pages: Map<String, () -> ActionPage>): List<ActionInput> {
        val had = all.filter { it.id in pages }; val both = had.filter { it.kind == ActionKind.LETTER_STEP }.map(::asks).toSet() intersect had.filter { it.kind != ActionKind.LETTER_STEP }.map(::asks).toSet()
        return all.map { i -> pages[i.id]?.takeIf { asks(i) in both }?.let { i.copy(page = it()) } ?: i }
    }

    /**
     * One row for a letter that was scanned in a chat and then put into a folder, where it was read again: the folder's, when both say the
     * same words for the same day and stand on one [ActionPage]. Two letters can ask for the same thing on one day, and Done must not end both.
     * A letter that is kept in a folder from its card is told by [ActionInput.folderId].
     */
    private fun paired(inputs: List<ActionInput>): List<ActionInput> {
        val letters = inputs.filterTo(ArrayList()) { !it.excluded && it.kind == ActionKind.LETTER_STEP && it.folderId.isEmpty() && it.dueDay != null && it.page != null }
        val gone = HashSet<String>()
        val out = inputs.map { i ->
            if (i.excluded || i.kind != ActionKind.FOLDER_STEP && i.kind != ActionKind.FOLDER_REPLY) return@map i
            val letter = letters.firstOrNull { asks(it) == asks(i) && i.page?.same(it.page!!) == true } ?: return@map i
            letters -= letter
            gone += letter.id
            i.copy(twin = letter.target as? ActionTarget.LetterStep)
        }
        return out.filter { it.id !in gone }
    }

    fun build(all: List<ActionInput>, today: LocalDate): ActionBoard {
        val inputs = paired(all)
        val letterFolders = inputs
            .filter { !it.excluded && it.kind == ActionKind.LETTER_STEP && it.folderId.isNotEmpty() }
            .map { it.folderId }
            .toSet()

        val active = inputs.filter { item ->
            if (item.excluded) return@filter false
            if (item.snoozedUntil != null && item.snoozedUntil > today) return@filter false
            if ((item.kind == ActionKind.FOLDER_STEP || item.kind == ActionKind.FOLDER_REPLY) && item.folderId.isNotEmpty() && item.folderId in letterFolders) return@filter false
            if ((item.kind == ActionKind.REMINDER || item.kind == ActionKind.MAIL_REMINDER) && item.dueDay != null && item.dueDay > today) return@filter false
            true
        }

        val classified = active.map { item ->
            val group = groupOf(item, today)
            val overdue = group == ActionGroup.OVERDUE
            val whenText = whenLabel(item, group)
            val fromText = fromLabel(item)
            val title = when (item.kind) {
                ActionKind.FOLDER_SILENCE -> FolderRemind.askTitle(item.fromName)
                ActionKind.MAIL_REMINDER -> FolderRemind.mailAskTitle(item.title)
                else -> item.title
            }
            val note = when (item.kind) {
                ActionKind.FOLDER_SILENCE -> FolderRemind.newsLine(item.title, item.folderName)
                else -> item.note
            }
            val button = item.primaryButton.ifEmpty { if (item.kind == ActionKind.BILL && (overdue || group == ActionGroup.TODAY)) "Pay" else defaultButton(item.kind) }
            val menu = when (val t = item.target) {
                is ActionTarget.Gift -> listOf(app.caboose.shop.GiftStop.of(t.occasion, t.title).menu)
                is ActionTarget.Birthday -> listOf("Open the folder")
                else -> menuFor(item.kind).let { if (item.kind == ActionKind.ORDER_MISSING) it - "Done" else it }
            }
            ActionRow(
                id = item.id,
                kind = item.kind,
                group = group,
                title = title,
                whenText = whenText,
                fromText = fromText,
                note = note,
                overdue = overdue,
                button = button,
                menu = menu,
                input = item,
            )
        }

        val byGroup = classified.groupBy { it.group }
        val sections = ActionGroup.entries.mapNotNull { g ->
            val rows = byGroup[g]?.let { sortGroup(g, it) }.orEmpty()
            if (rows.isEmpty()) null else ActionSection(g, rows)
        }

        val count = sections
            .filter { it.group == ActionGroup.OK || it.group == ActionGroup.OVERDUE || it.group == ActionGroup.TODAY }
            .sumOf { s -> s.rows.count { it.kind != ActionKind.PARCEL_TODAY && (it.input.target as? ActionTarget.Pickup)?.last != false } }
        val overdueCount = byGroup[ActionGroup.OVERDUE]?.size ?: 0
        return ActionBoard(sections, count, overdueCount)
    }

    private fun groupOf(item: ActionInput, today: LocalDate): ActionGroup = when {
        item.kind == ActionKind.APPROVAL || item.kind == ActionKind.RUN -> ActionGroup.OK
        item.kind == ActionKind.REPLY_DRAFT || item.kind == ActionKind.PARCEL_TODAY || item.kind == ActionKind.DEAL -> ActionGroup.TODAY
        item.kind == ActionKind.WATCH_BLOCKED || item.kind == ActionKind.WATCH_FAILED -> ActionGroup.TODAY
        item.kind == ActionKind.WATCH_ACTION && item.dueDay == null -> ActionGroup.TODAY
        item.kind == ActionKind.WATCH_STILL || item.kind == ActionKind.WATCH_CHECK_IN -> ActionGroup.LOOK
        // A parcel lies under Today for as long as it waits, and never as overdue.
        item.target is ActionTarget.Pickup -> if (item.target.unsure) ActionGroup.LOOK else ActionGroup.TODAY
        item.dueDay == null -> ActionGroup.NO_DAY
        item.dueDay < today -> ActionGroup.OVERDUE
        item.dueDay == today -> ActionGroup.TODAY
        item.dueDay == today.plusDays(1) -> ActionGroup.TOMORROW
        else -> ActionGroup.LATER
    }

    private fun sortGroup(group: ActionGroup, rows: List<ActionRow>): List<ActionRow> = when (group) {
        ActionGroup.OK, ActionGroup.NO_DAY -> rows.sortedWith(compareBy({ it.input.at }, { it.id }))
        ActionGroup.OVERDUE, ActionGroup.TODAY, ActionGroup.TOMORROW, ActionGroup.LATER, ActionGroup.LOOK -> rows.sortedWith(
            compareBy<ActionRow>(
                { it.input.dueDay ?: LocalDate.MAX },
                { it.input.dueTime ?: LocalTime.MAX },
                { it.input.at },
                { it.id },
            ),
        )
    }

    fun whenLabel(item: ActionInput, group: ActionGroup): String = when {
        item.kind == ActionKind.APPROVAL -> ""
        // A birthday row has its day in the title; the end-of-year row shows it here.
        item.kind == ActionKind.GIFT && (item.target as? ActionTarget.Gift)?.occasion != app.caboose.shop.ShopGift.CHRISTMAS -> ""
        item.kind == ActionKind.RUN -> item.dueTime?.let { "Run at ${it.format(timeFmt)}" } ?: ""
        item.kind == ActionKind.REPLY_DRAFT -> item.dueTime?.let { "Today ${it.format(timeFmt)}" } ?: "Today"
        group == ActionGroup.OVERDUE && item.dueDay != null -> "Was due ${item.dueDay.format(dayFmt)}"
        group == ActionGroup.TODAY -> item.dueTime?.let { "Today ${it.format(timeFmt)}" } ?: "Today"
        group == ActionGroup.TOMORROW -> item.dueTime?.let { "Tomorrow ${it.format(timeFmt)}" } ?: "Tomorrow"
        group == ActionGroup.LATER && item.dueDay != null ->
            "By ${item.dueDay.format(dayFmt)}" + (item.dueTime?.let { " ${it.format(timeFmt)}" } ?: "")
        item.kind == ActionKind.FOLDER_DECIDE -> "You decide"
        else -> ""
    }

    fun fromLabel(item: ActionInput): String {
        val kind = item.fromKind
        val name = item.fromName
        return when {
            item.kind == ActionKind.FOLDER_SILENCE -> ""
            item.kind == ActionKind.PICKUP -> name
            // The title already says it is a gift and for whom.
            item.kind == ActionKind.GIFT -> ""
            item.kind == ActionKind.LETTER_STEP && item.folderName.isNotEmpty() ->
                "Letter from $name (${item.folderName})"
            item.kind == ActionKind.REMINDER -> "Reminder"
            item.kind == ActionKind.RUN -> "Timetable"
            kind == "Mail" && name.isNotEmpty() -> "Mail from $name"
            kind == "Letter" && name.isNotEmpty() -> "Letter from $name"
            kind == "Folder" && name.isNotEmpty() -> name
            name.isNotEmpty() -> "$kind $name"
            else -> kind
        }
    }

    fun defaultButton(kind: ActionKind): String = when (kind) {
        ActionKind.APPROVAL -> "Allow once"
        ActionKind.RUN -> "Go on"
        ActionKind.FOLDER_STEP, ActionKind.LETTER_STEP, ActionKind.REMINDER -> "Done"
        ActionKind.FOLDER_REPLY -> "Reply"
        ActionKind.BILL, ActionKind.FOLDER_DECIDE -> "Open"
        ActionKind.MAIL_REMINDER, ActionKind.FOLDER_SILENCE -> FolderRemind.mailButton(false)
        ActionKind.REPLY_DRAFT -> "Open"
        ActionKind.PARCEL_TODAY -> "I have it"
        ActionKind.RETURN_DAY -> "Keeping it"
        ActionKind.DEAL -> "Look"
        ActionKind.ORDER_LATE -> "Write the mail"
        ActionKind.ORDER_MISSING -> "Write the mail"
        ActionKind.CARRIER_ASKS -> "Track"
        ActionKind.WATCH_STILL -> "Keep watching"
        ActionKind.PICKUP -> "Picked up"
        ActionKind.SUBSCRIPTION_CANCEL -> "Write to cancel"
        ActionKind.GIFT -> "Gift ideas"
        ActionKind.WATCH_ACTION -> "Open page"
        ActionKind.WATCH_BLOCKED -> "Open page"
        ActionKind.WATCH_FAILED -> "Check now"
        ActionKind.WATCH_CHECK_IN -> "Keep watching"
    }

    fun menuFor(kind: ActionKind): List<String> = when (kind) {
        ActionKind.APPROVAL -> listOf("Open the chat")
        ActionKind.RUN -> listOf("Open the run")
        ActionKind.FOLDER_STEP -> listOf("Later", "Open the folder")
        ActionKind.FOLDER_REPLY -> listOf("Done", "Later", "Open the folder")
        ActionKind.LETTER_STEP -> listOf("Later", "Open the letter")
        ActionKind.BILL, ActionKind.MAIL_REMINDER -> listOf("Done", "Later")
        ActionKind.FOLDER_SILENCE -> listOf(FolderRemind.NOT_NEEDED, "Later")
        ActionKind.REMINDER -> listOf("Later")
        ActionKind.FOLDER_DECIDE -> emptyList()
        ActionKind.REPLY_DRAFT -> listOf("Dismiss")
        ActionKind.PARCEL_TODAY -> listOf("Track")
        ActionKind.RETURN_DAY -> listOf("Return it")
        ActionKind.DEAL -> listOf("Later")
        ActionKind.ORDER_LATE -> listOf("Later")
        ActionKind.ORDER_MISSING -> listOf("Done")
        ActionKind.CARRIER_ASKS -> listOf("Done")
        ActionKind.WATCH_STILL -> listOf("Stop watching")
        ActionKind.PICKUP -> listOf("Picked up", "Not my parcel", "Open mail")
        ActionKind.SUBSCRIPTION_CANCEL -> listOf("Open the folder")
        ActionKind.GIFT -> emptyList()
        ActionKind.WATCH_ACTION -> listOf("Open watch")
        ActionKind.WATCH_BLOCKED -> listOf("Open watch", "Pause", "Stop watching")
        ActionKind.WATCH_FAILED -> listOf("Open watch", "Pause", "Stop watching")
        ActionKind.WATCH_CHECK_IN -> listOf("Stop watching", "Open watch")
    }

    /** The second button beside the main one, for a parcel that came without a mail. */
    fun secondButton(kind: ActionKind): String? = when (kind) {
        ActionKind.ORDER_LATE, ActionKind.ORDER_MISSING -> "I have it"
        ActionKind.SUBSCRIPTION_CANCEL -> "Keep it"
        ActionKind.GIFT -> "No gift this year"
        ActionKind.WATCH_ACTION -> "Done"
        ActionKind.WATCH_CHECK_IN -> "Pause"
        else -> null
    }

    /** What a locked phone says for a row of this kind, with no product or shop. */
    fun lockedWords(kind: ActionKind): String = when (kind) {
        ActionKind.PARCEL_TODAY -> "A parcel today"
        ActionKind.RETURN_DAY -> "A day to return something"
        ActionKind.DEAL -> "A deal from your watches"
        ActionKind.ORDER_LATE -> "An order to ask about"
        ActionKind.ORDER_MISSING -> "An order to ask about"
        ActionKind.CARRIER_ASKS -> "A parcel needs you"
        ActionKind.WATCH_STILL -> "A watch to look at"
        ActionKind.PICKUP -> "A parcel to pick up"
        ActionKind.SUBSCRIPTION_CANCEL -> "A subscription to cancel"
        ActionKind.GIFT -> "A gift to think about"
        ActionKind.WATCH_ACTION, ActionKind.WATCH_BLOCKED, ActionKind.WATCH_FAILED, ActionKind.WATCH_CHECK_IN -> app.caboose.watch.WatchNoticePolicy.LOCKED_TEXT
        else -> MorningNotice.LOCKED_TITLE
    }

    fun widgetLine(count: Int, overdue: Int): String = when {
        count <= 0 -> ""
        overdue > 0 -> "Your turn: $count for today, $overdue overdue"
        else -> "Your turn: $count for today"
    }

    /** Whether the groups get headings under Your turn. A lone Later group would stand as a second heading with nothing between, and its rows carry their days. */
    fun groupHeadings(board: ActionBoard): Boolean = board.sections.size != 1 || board.sections.single().group != ActionGroup.LATER

    fun displayWhen(row: ActionRow, grouped: Boolean = true): String {
        if (!grouped) return row.whenText
        return when (row.group) {
            ActionGroup.TODAY -> when {
                row.whenText == "Today" -> ""
                row.whenText.startsWith("Today ") -> row.whenText.removePrefix("Today ")
                else -> row.whenText
            }
            ActionGroup.TOMORROW -> when {
                row.whenText == "Tomorrow" -> ""
                row.whenText.startsWith("Tomorrow ") -> row.whenText.removePrefix("Tomorrow ")
                else -> row.whenText
            }
            else -> row.whenText
        }
    }

    fun showChatNudge(emptyChat: Boolean, temporary: Boolean, count: Int, typing: Boolean, draft: String): Boolean =
        emptyChat && !temporary && count > 0 && !typing && draft.isEmpty()

    fun nudgeSpoken(count: Int, overdue: Int): String = when {
        count <= 0 -> ""
        overdue > 0 -> "Your turn: $count for today, $overdue overdue"
        else -> "Your turn: $count for today"
    }

    fun rowSpoken(row: ActionRow): String = buildString {
        val whenShown = displayWhen(row, grouped = true)
        if (row.overdue) append("Overdue since ").append(whenShown.removePrefix("Was due ")).append(". ")
        else if (whenShown.isNotEmpty()) append(whenShown).append(". ")
        append(row.title)
        if (!row.title.endsWith(".") && !row.title.endsWith("?")) append(".")
        val second = row.note.ifBlank { row.fromText }
        if (second.isNotEmpty()) append(" ").append(second).append(if (second.endsWith(".") || second.endsWith("?")) "" else ".")
        if (row.button.isNotEmpty()) append(" ").append(row.button).append(".")
    }
}

/** What a notice says of a thing. There it stands without its row, so it says what to do and until when. The same words on both phones, see morningWords in actions.json. */
object MorningWords {
    private val near = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
    private val far = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private fun line(words: String) = words.replace(Regex("\\s+"), " ").trim()

    /** "today", "tomorrow", "yesterday" or [on] with the date. */
    fun day(d: LocalDate, today: LocalDate, on: String = "on "): String = when (d) {
        today -> "today"
        today.plusDays(1) -> "tomorrow"
        today.minusDays(1) -> "yesterday"
        else -> on + d.format(if (d.year == today.year || d > today && d < today.plusMonths(6)) near else far)
    }

    /** [words] on one line, and [where] they belong. */
    fun placed(words: String, where: String): String = line(words).let { if (where.isBlank()) it else "${it.trimEnd('.')} · ${where.trim()}" }

    /** What to do and its last day. */
    fun step(words: String, by: LocalDate, today: LocalDate): String {
        val what = line(words).trimEnd('.').ifEmpty { "A letter to look at" }
        return if (by == today) "$what today" else if (by < today) "$what, was due ${day(by, today)}" else "$what by ${day(by, today, "")}"
    }

    /** A bill with who it is to, the sum and the day. One that is [medical] is not named. */
    fun bill(from: String, sum: String, by: LocalDate?, today: LocalDate, medical: Boolean = false): String {
        if (medical) return "A bill" + by?.let { " ${if (it < today) "was" else "is"} due ${day(it, today)}" }.orEmpty()
        return listOf(line(from).ifEmpty { "A bill" }, sum, by?.let { "${if (it < today) "was " else ""}due ${day(it, today)}" }.orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")
    }

    /** The question about a bill of which nobody knows whether it is the one that was paid. It never says that it is owed. */
    fun paid(from: String, sum: String, by: LocalDate?, today: LocalDate, medical: Boolean = false): String =
        if (medical) "Is this bill paid?" + by?.let { " It ${if (it < today) "was" else "is"} due ${day(it, today)}" }.orEmpty() else "${bill(from, sum, by, today)}. Is it paid?"

    fun returns(item: String, last: LocalDate, today: LocalDate): String = "Last day to return: ${line(item)}" + if (last == today) "" else ", ${day(last, today)}"
    /** The [title] of a cancel row, as said on the last days. */
    fun cancel(title: String, by: LocalDate, today: LocalDate): String =
        if (by > today.plusDays(1) || " by " !in title) title else "${title.substringBeforeLast(" by ")} ${if (by == today) "today" else "by ${day(by, today)}"}, if you want to"
}

object MorningNotice {
    const val LOCKED_TITLE = "Reminder"
    const val LOCKED_BODY = "Unlock to read it"
    val MORNING: LocalTime = LocalTime.of(9, 0)
    val EVENING: LocalTime = LocalTime.of(18, 0)
    /** What the id of a thing that was moved to the evening ends with, so that it is said once more on its day. */
    const val AT_EVENING = "@18"

    /** When Later brings back a thing that ends on [day]: what ends today comes the same evening, all else tomorrow morning. */
    fun later(day: LocalDate?, now: LocalDateTime): LocalDateTime =
        now.toLocalDate().let { today -> if (day == today && now.toLocalTime() < EVENING) today.atTime(EVENING) else today.plusDays(1).atTime(MORNING) }

    fun toEvening(day: LocalDate?, now: LocalDateTime = LocalDateTime.now()) = later(day, now).toLocalDate() == now.toLocalDate()

    /**
     * True when [g] tells the person something new. It speaks once a day at most, and once more in the evening for what was moved there, and only
     * for a thing that rings and was not said yet or whose [MorningCandidate.again] has come since. The mail is checked many times a day, and
     * without this each check would ring.
     */
    fun speaks(g: MorningGathered, said: MorningSaid, today: LocalDate): Boolean = g.items.any { c ->
        if (!c.rings || said.day == "$today" && !c.evening) return@any false
        val last = said.items[c.id] ?: return@any true
        c.again != null && c.again <= today && last < "${c.again}"
    }

    /** What is kept once [g] was said. A thing that is no longer there is forgotten, except in the evening, when only a few were looked at. */
    fun said(g: MorningGathered, today: LocalDate, had: MorningSaid = MorningSaid()) =
        MorningSaid("$today", (if (had.day == "$today") had.items else emptyMap()) + g.items.associate { it.id to "$today" }, g.items.associate { it.id to it.day?.toString().orEmpty() })

    /** The text under the title: its [place], then the [others], then how many can wait. */
    fun body(place: String, others: List<String>, waits: Int): String =
        (listOf(place).filter { it.isNotBlank() } + others.map { "- $it" } + listOfNotNull(if (waits > 0) "$waits more can wait" else null)).joinToString("\n")

    /** The one line of the closed notice: its [place], and how many [others] there are, by the days they end. */
    fun closed(place: String, others: List<LocalDate?>, today: LocalDate): String {
        val n = others.size; if (n == 0) return place
        val more = "$n more" + if (others.all { it != null && it <= today }) " for today" else if (others.all { it == today.plusDays(1) }) " for tomorrow" else ""
        return if (place.isBlank()) more else "$place, and $more"
    }

    /**
     * One notice for the [candidates]: the most urgent thing that rings is the title, and what else is late or close stands under it. It is null
     * when nothing rings, and when the one thing there is has a folder that speaks for it. [evening]: the notice of the day has come, so only what
     * was moved to the evening counts.
     */
    fun plan(candidates: List<MorningCandidate>, today: LocalDate, evening: Boolean = false): MorningPlan {
        val active = candidates.filter { !it.done && (it.snoozedUntil == null || it.snoozedUntil <= today) }
        val (timed, morning) = active.partition { it.ownTime }
        // All of one health folder is one line, which does not say what it is.
        val things = morning.filter { !evening || it.evening }.groupBy { c -> if (c.health.isNotEmpty()) "health:${c.health}" else if (c.thing.isNotEmpty()) "thing:${c.thing}" else "id:${c.id}" }.values
            .map { l -> l.sortedWith(compareBy({ !it.rings }, { rank(it, today) })) }
        val (named, wait) = things.partition { it.first().rings || rank(it.first(), today) < REST }
        val waits = wait.size
        val lead = named.filter { it.first().rings }.minByOrNull { rank(it.first(), today) } ?: return MorningPlan(null, timed, things.size)
        val sorted = listOf(lead) + (named - setOf(lead)).sortedBy { rank(it.first(), today) }
        if (sorted.size == 1 && lead.first().own) return MorningPlan(null, active.filter { it.ownTime || it in lead }, waits)
        val lines = sorted.map { it.first() }.groupBy { c -> if (c.health.isNotEmpty()) "${c.health}: ${FolderShelfRules.ONE_TODAY}" to "" else c.label to c.place }
        val (title, place) = lines.keys.first(); fun many(n: Int, words: String) = if (n > 1) "$n × $words" else words
        val rest = lines.entries.drop(1)
        return MorningPlan(
            gathered = MorningGathered(
                title = many(lines.values.first().size, title),
                body = body(place, rest.map { (k, l) -> many(l.size, MorningWords.placed(k.first, k.second)) }, waits),
                closed = closed(place, rest.flatMap { it.value }.map { it.day }, today),
                count = sorted.size,
                lockedTitle = LOCKED_TITLE,
                lockedBody = LOCKED_BODY,
                items = sorted.flatten(),
            ),
            separate = timed,
            waits = waits,
        )
    }

    /** What is late comes first, then what ends today, then tomorrow, then the rest. */
    private const val REST = 3
    private fun rank(c: MorningCandidate, today: LocalDate): Int = c.day.let { d -> if (d == null || d > today.plusDays(1)) REST else if (d < today) 0 else if (d == today) 1 else 2 }
}
