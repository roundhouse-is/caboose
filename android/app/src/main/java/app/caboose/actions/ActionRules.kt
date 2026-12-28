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
    GIFT("gift");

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

/** How soon a thing of the morning is lost, the soonest first. */
enum class MorningRank { LATE, DAY, ASK, OFFER }

data class MorningCandidate(
    val id: String,
    val label: String,
    val at: LocalDateTime,
    val overdue: Boolean,
    val ownTime: Boolean,
    val done: Boolean = false,
    val snoozedUntil: LocalDate? = null,
    /** The day from which it is worth saying once more. Null when once is enough. */
    val again: LocalDate? = null,
    /** What it says when it is the only morning item, or null when it only joins the gathered notice. */
    val alone: String? = null,
    val aloneLocked: String = "",
    /** The name of its health folder while the lock is on, or blank. The notice then says no more than that something is there. */
    val health: String = "",
    val rank: MorningRank = MorningRank.DAY,
    /** What it is about when several candidates are one thing for the person, or blank when it is one by itself. */
    val thing: String = "",
)

/** What the gathered notice said last: its day, and for each thing the day on which it was said. Days as they are written, see [LocalDate.toString]. */
@kotlinx.serialization.Serializable
data class MorningSaid(val day: String = "", val items: Map<String, String> = emptyMap())

data class MorningGathered(
    val title: String,
    val body: String,
    val at: LocalDateTime,
    val count: Int,
    val lockedTitle: String,
    val lockedBody: String,
    val items: List<MorningCandidate>,
)

data class MorningPlan(
    val gathered: MorningGathered?,
    val separate: List<MorningCandidate>,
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
        item.kind == ActionKind.WATCH_STILL -> ActionGroup.LOOK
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
    }

    /** The second button beside the main one, for a parcel that came without a mail. */
    fun secondButton(kind: ActionKind): String? = when (kind) {
        ActionKind.ORDER_LATE, ActionKind.ORDER_MISSING -> "I have it"
        ActionKind.SUBSCRIPTION_CANCEL -> "Keep it"
        ActionKind.GIFT -> "No gift this year"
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

/** What the morning notice says of a thing. There it stands without its row, so it says who, what and where. */
object MorningWords {
    /** [words] on one line, and [where] they belong. */
    fun placed(words: String, where: String): String {
        val line = words.replace(Regex("\\s+"), " ").trim()
        return if (where.isBlank()) line else "${line.trimEnd('.')} · ${where.trim()}"
    }

    /** The wait of a [folder] for [who], who last wrote on the day [since]. Without a look into the mailbox, [looked], nobody can say that nothing came. */
    fun news(who: String?, since: String?, folder: String, ready: Boolean, looked: Boolean): String {
        val wait = (if (since == null) "no answer yet" else if (looked) "nothing since $since" else "nothing seen since $since") + if (ready) ", a mail is ready" else ""
        return placed("${FolderRemind.askTitle(who)} ($wait)", if (who.isNullOrBlank()) folder else "")
    }

    /** What to do about an order, with what was ordered. A [folder] of one is named "Shop: thing". */
    fun order(title: String, folder: String): String = placed(title, folder.substringAfter(": "))
    fun letter(words: String, sender: String): String = placed(words.ifBlank { "A letter to look at" }, sender)
    fun bill(payee: String?): String = if (payee.isNullOrBlank()) "Pay a bill" else placed("Pay $payee", "")
}

object MorningNotice {
    const val LOCKED_TITLE = "Reminder"
    const val LOCKED_BODY = "Unlock to read it"

    /**
     * True when [g] tells the person something new. It speaks once a day at most, and only for a thing that was not said yet or whose
     * [MorningCandidate.again] has come since. The mail is checked many times a day, and without this each check would ring.
     */
    fun speaks(g: MorningGathered, said: MorningSaid, today: LocalDate): Boolean = said.day != today.toString() && g.items.any { c ->
        val last = said.items[c.id] ?: return@any true
        c.again != null && c.again <= today && last < c.again.toString()
    }

    /** What is kept once [g] was said. A thing that is no longer there is forgotten. */
    fun said(g: MorningGathered, today: LocalDate) = MorningSaid(today.toString(), g.items.associate { it.id to today.toString() })

    /** The notice of one morning item that speaks on its own, as a gift does when it is the only one. */
    fun solo(c: MorningCandidate) = MorningGathered(
        title = c.label,
        body = c.alone.orEmpty(),
        at = c.at,
        count = 1,
        lockedTitle = c.aloneLocked.ifEmpty { LOCKED_TITLE },
        lockedBody = LOCKED_BODY,
        items = listOf(c),
    )

    fun plan(candidates: List<MorningCandidate>, today: LocalDate): MorningPlan {
        val active = candidates.filter { !it.done && (it.snoozedUntil == null || it.snoozedUntil <= today) }
        val (timed, morning) = active.partition { it.ownTime }
        // All of one health folder is one line, which does not say what it is.
        val said = morning.sortedBy { if (it.overdue) MorningRank.LATE else it.rank }
            .distinctBy { c -> if (c.health.isNotEmpty()) "health:${c.health}" else if (c.thing.isNotEmpty()) "thing:${c.thing}" else "id:${c.id}" }
        if (said.size < 2) return MorningPlan(gathered = null, separate = active)
        val earliest = morning.minOf { it.at }
        val lines = said.map { c -> if (c.health.isNotEmpty()) "${c.health}: ${FolderShelfRules.ONE_TODAY}" else if (c.overdue) "${c.label}, overdue" else c.label }
            .groupingBy { it }.eachCount().map { (line, n) -> if (n > 1) "$n × $line" else line }
        return MorningPlan(
            gathered = MorningGathered(
                title = "${said.size} things for you",
                body = lines.joinToString("\n") { "- $it" },
                at = earliest,
                count = said.size,
                lockedTitle = LOCKED_TITLE,
                lockedBody = LOCKED_BODY,
                items = morning,
            ),
            separate = timed,
        )
    }
}
