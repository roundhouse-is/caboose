package app.caboose.ui

import app.caboose.agent.AgentEvent
import app.caboose.agent.PartWords
import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolStep
import app.caboose.agent.UiShow
import app.caboose.bills.BillNote
import app.caboose.bills.BillSay
import app.caboose.data.ChatFiles
import app.caboose.data.Message
import app.caboose.documents.DocCard
import app.caboose.documents.DocKind
import app.caboose.documents.DocWrite
import app.caboose.letters.LetterNote
import app.caboose.letters.LetterSay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.time.LocalDate
import kotlin.math.min

/** Shared numbers and exact copy for rich results and the working row in Live. Matches `live-room.json` `rich`. */
internal object LiveRich {
    const val CARD_GAP = 8f
    const val ROW = 56f
    const val ROW_TWO = 72f
    const val ROW_THUMB = 40f
    const val PICTURE_MAX = 196f
    const val PICTURE_LOW = 140f
    const val PICTURE_BIG = 168f
    const val PICTURE_MIN = 120f
    const val PICTURE_BADGE_INSET = 6f
    const val WORK_WAIT_MS = 1_000L
    const val WORK_STILL_MS = 10_000L
    const val WORK_LONG_MS = 45_000L
    const val STOPPED_SHOW_MS = 1_500L
    const val HANDOFF_MS = 120

    const val DRAWING = "Drawing an image\u2026"
    const val STILL_DRAWING = "Still drawing."
    const val LONG_DRAWING = "Still drawing. This is taking longer than usual."
    const val STOP = "Stop"
    const val STOP_DRAWING = "Stop drawing"
    const val STOPPING = "Stopping\u2026"
    const val STOPPED = "Stopped"
    const val NO_IMAGE = "No image was made."
    const val NO_IMAGE_SUB = "Ask again to try."
    const val IMAGE_GONE = "The picture is no longer on this phone."
    const val IMAGE_READY = "Image ready."
    const val WORKING = "Working\u2026"
    const val OPENS_LARGE = "Opens large"

    const val IMAGE_TOOL = "image.generate"

    fun pictureCap(windowHeight: Float, short: Boolean, big: Boolean): Float = when {
        big -> PICTURE_BIG
        short || windowHeight < LiveRoom.LOW -> PICTURE_LOW
        else -> PICTURE_MAX
    }

    /** Vertical chrome outside the preview frame: 2 dp top and bottom borders, plus caption bar when present. */
    fun pictureChrome(hasCaption: Boolean, fontScale: Float, big: Boolean): Float {
        val border = 4f
        if (!hasCaption) return border
        val lines = if (big) 2 else 1
        return border + 16f + (20f * fontScale * lines)
    }

    /** Fixed preview frame height for the window, or null when below [PICTURE_MIN] (compact row fallback). */
    fun pictureFrameHeight(cap: Float, availRest: Float, hasCaption: Boolean, fontScale: Float, big: Boolean): Float? {
        val h = if (availRest.isFinite()) min(cap, availRest - pictureChrome(hasCaption, fontScale, big)) else cap
        return if (h < PICTURE_MIN) null else h
    }

    fun badgeText(shownIndex: Int, readyCount: Int): String = "${shownIndex + 1} of $readyCount"
    fun compactTitle(readyCount: Int): String = if (readyCount <= 1) "Picture" else "$readyCount pictures"

    fun pictureAccessibilityLabel(readyCount: Int, shownIndex: Int, caption: String): String {
        val clean = caption.trim()
        return when {
            readyCount > 1 && clean.isNotEmpty() -> "Generated images, ${badgeText(shownIndex, readyCount)}. $clean."
            readyCount > 1 -> "Generated images, ${badgeText(shownIndex, readyCount)}."
            clean.isNotEmpty() -> "Generated image. $clean."
            else -> "Generated image"
        }
    }

    fun failedAccessibilityLabel(): String = "$NO_IMAGE $NO_IMAGE_SUB"
    fun deletedAccessibilityLabel(): String = IMAGE_GONE
    fun resultAccessibilityLabel(title: String, subtitle: String, open: Boolean): String =
        if (open && subtitle.isNotBlank()) "$title. $subtitle." else title
}

/** Wording, safe-stop rules, and timing helpers for the Live working row. */
internal object LiveWork {
    private data class Copy(val main: String, val stop: String, val safeStop: Boolean = true)

    private val phrases = mapOf(
        "image.generate" to Copy(LiveRich.DRAWING, LiveRich.STOP_DRAWING),
        "document.write" to Copy("Writing the document\u2026", "Stop writing the document"),
        "research" to Copy("Researching\u2026", "Stop researching"),
        "web.search" to Copy("Searching the web\u2026", "Stop searching the web"),
        "web.fetch" to Copy("Reading\u2026", "Stop reading"),
        "document.read" to Copy("Reading\u2026", "Stop reading"),
        "bill.read" to Copy("Reading\u2026", "Stop reading"),
        "letter.read" to Copy("Reading\u2026", "Stop reading"),
        "browser.read" to Copy("Reading\u2026", "Stop reading"),
        "email.read" to Copy("Reading\u2026", "Stop reading"),
        "code.run" to Copy("Running code\u2026", "Stop running code"),
        "screen" to Copy("Using your computer\u2026", "Stop using your computer"),
    )

    private val safeExtra = setOf(
        "email.search",
        "chats.search",
        "memory.search",
        "computer.files",
        "computer.job",
        "computer.website",
    )

    private val neverStop = setOf(
        "email.send",
        "email.draft",
        "email.watch",
        "calendar.add",
        "calendar.change",
        "reminder.add",
        "alarm.set",
        "timer.set",
        "message.draft",
        "messages.draft",
        "memory.save",
        "app.change",
        "folder",
        "computer.act",
        "computer.sort",
        "nowledge mem/save",
    )

    private fun norm(name: String): String {
        val lower = name.trim().lowercase()
        return when {
            lower.startsWith("computer_") -> "computer." + lower.removePrefix("computer_")
            '/' in lower -> lower
            else -> lower.replaceFirst('_', '.')
        }
    }

    fun isImage(name: String): Boolean = norm(name) == LiveRich.IMAGE_TOOL

    fun isNoImageModelOrUnavailable(result: String): Boolean {
        val r = result.lowercase()
        return "no image model" in r || "not available" in r || "choose an image model" in r || "pick one in settings" in r
    }

    private fun entry(name: String): Copy? {
        val n = norm(name)
        phrases[n]?.let { return it }
        if (n.startsWith("computer.")) return Copy("Using your computer\u2026", "Stop using your computer", safeStop = n !in neverStop)
        return null
    }

    fun phrase(name: String): String = entry(name)?.main ?: LiveRich.WORKING

    fun stopDesc(name: String): String {
        entry(name)?.let { return it.stop }
        val plain = ToolNames.plain(name).trim().lowercase()
        return if (plain.isEmpty() || plain == name.lowercase()) "Stop work" else "Stop $plain"
    }

    /** Stop is offered only for work safe to abandon, never for tools that send, add, or change external state. */
    fun canStop(step: ToolStep): Boolean {
        val n = norm(step.name)
        if (n in neverStop) return false
        entry(n)?.let { return it.safeStop }
        if (n in safeExtra) return true
        return step.risk == "read"
    }

    fun mainLine(step: ToolStep): String =
        if (step.status == "running" && step.result.isNotBlank()) step.result.trim() else phrase(step.name)

    fun partsLine(step: ToolStep): String =
        if (step.parts.isNotEmpty()) PartWords.quiet(listOf(step)).orEmpty() else ""

    fun secondLine(step: ToolStep, elapsedMs: Long): String {
        val parts = partsLine(step)
        if (parts.isNotEmpty()) return parts
        if (isImage(step.name)) return when {
            elapsedMs >= LiveRich.WORK_LONG_MS -> LiveRich.LONG_DRAWING
            elapsedMs >= LiveRich.WORK_STILL_MS -> LiveRich.STILL_DRAWING
            else -> ""
        }
        return if (entry(step.name) == null) ToolNames.plain(step.name) else ""
    }

    fun liveAnnouncement(main: String, canStop: Boolean, stopDesc: String): String {
        val spokenMain = main.removeSuffix("\u2026").trimEnd('.')
        return if (canStop) "$spokenMain. ${LiveRich.STOP}, button. $stopDesc." else "$spokenMain."
    }
}

internal enum class LiveResultKind { Chart, Page, Document, Bill, Letter }

internal sealed interface LiveResultPayload {
    data class Chart(val chart: UiShow.Chart) : LiveResultPayload
    data class Document(val docId: Long, val web: Boolean, val name: String, val about: String) : LiveResultPayload
    data class Bill(val message: Message, val note: BillNote, val filePath: String) : LiveResultPayload
    data class Letter(val message: Message, val note: LetterNote) : LiveResultPayload
}

internal sealed interface LiveRichItem {
    val seq: Long
    val turnId: Long
    val stepId: String
    val key: String

    /** Model/route name is intentionally omitted so technical labels never reach Live. */
    data class Picture(
        override val seq: Long,
        override val turnId: Long,
        override val stepId: String,
        val messageId: Long,
        val paths: List<String>,
        val caption: String,
        val shownIndex: Int = 0,
        val fromWork: Boolean = false,
    ) : LiveRichItem {
        override val key: String get() = "pic:$seq"
    }

    data class FailedImage(
        override val seq: Long,
        override val turnId: Long,
        override val stepId: String,
    ) : LiveRichItem {
        override val key: String get() = "img-fail:$seq"
    }

    data class DeletedImage(
        override val seq: Long,
        override val turnId: Long,
        override val stepId: String,
    ) : LiveRichItem {
        override val key: String get() = "img-gone:$seq"
    }

    data class Result(
        override val seq: Long,
        override val turnId: Long,
        override val stepId: String,
        val kind: LiveResultKind,
        val title: String,
        val subtitle: String,
        val payload: LiveResultPayload,
    ) : LiveRichItem {
        override val key: String get() = "res:$seq"
    }
}

internal sealed interface LiveWorkState {
    data object Idle : LiveWorkState
    data class Active(val step: ToolStep, val startedAtMs: Long, val turnId: Long, val seq: Long) : LiveWorkState
    data class Stopping(val step: ToolStep, val turnId: Long, val seq: Long) : LiveWorkState
    data class Stopped(val step: ToolStep, val stoppedAtMs: Long, val turnId: Long, val seq: Long) : LiveWorkState
}

internal data class LiveWorkView(
    val key: String,
    val stepId: String,
    val turnId: Long,
    val main: String,
    val second: String,
    val canStop: Boolean,
    val stopDesc: String,
    val isStopping: Boolean,
    val isStopped: Boolean,
    val isImage: Boolean,
    val elapsedMs: Long,
) {
    val announcement: String
        get() = when {
            isStopped -> LiveRich.STOPPED
            isStopping -> LiveRich.STOPPING
            else -> LiveWork.liveAnnouncement(main, canStop, stopDesc)
        }
}

internal data class LiveRichState(
    val work: LiveWorkState = LiveWorkState.Idle,
    val items: List<LiveRichItem> = emptyList(),
    val supersededTurns: Set<Long> = emptySet(),
    val stoppedTurns: Set<Long> = emptySet(),
    val readySeq: Long = 0L,
    val lastTurnId: Long = 0L,
    val nextSeq: Long = 1L,
    val lastItemAtMs: Long = 0L,
    /** Latest step ids seen per turn, used to link emitted results to their step so duplicate step lines disappear. */
    val stepIdsByTurn: Map<Long, List<ToolStep>> = emptyMap(),
)

internal data class LiveRichView(
    val work: LiveWorkView?,
    val items: List<LiveRichItem>,
    val openKey: String?,
    val claimedStepIds: Set<String>,
    val newestKey: String?,
    val nextDelayMs: Long?,
    val lastItemAtMs: Long = 0L,
)

/**
 * Pure state machine for Live's working row, picture cards, and compact result rows.
 * Safe to unit test directly without Compose or Android framework calls.
 */
internal class LiveRichTracker(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val fileExists: (String) -> Boolean = { File(it).isFile },
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    private val lock = Any()
    private val _state = MutableStateFlow(LiveRichState())
    val state: StateFlow<LiveRichState> = _state

    fun beginTurn(): Long = synchronized(lock) {
        val st = _state.value
        val newTurn = st.lastTurnId + 1L
        val sup = st.supersededTurns.toMutableSet()
        val oldWorkTurn = when (val w = st.work) {
            is LiveWorkState.Active -> w.turnId
            is LiveWorkState.Stopping -> w.turnId
            else -> null
        }
        if (oldWorkTurn != null) sup += oldWorkTurn
        val nextWork = when (st.work) {
            is LiveWorkState.Stopped -> st.work
            else -> LiveWorkState.Idle
        }
        _state.value = st.copy(
            work = nextWork,
            items = st.items.filterNot { it is LiveRichItem.FailedImage },
            supersededTurns = sup,
            lastTurnId = newTurn,
        )
        newTurn
    }

    /** Marks any currently active turn work superseded (for example when new speech arrives before a tool call). */
    fun supersedeActive() = synchronized(lock) {
        val st = _state.value
        val oldTurn = when (val w = st.work) {
            is LiveWorkState.Active -> w.turnId
            is LiveWorkState.Stopping -> w.turnId
            else -> return@synchronized
        }
        _state.value = st.copy(
            work = LiveWorkState.Idle,
            supersededTurns = st.supersededTurns + oldTurn,
        )
    }

    fun supersede(turnId: Long) = synchronized(lock) {
        val st = _state.value
        val clearWork = when (val w = st.work) {
            is LiveWorkState.Active -> w.turnId == turnId
            is LiveWorkState.Stopping -> w.turnId == turnId
            else -> false
        }
        _state.value = st.copy(
            work = if (clearWork) LiveWorkState.Idle else st.work,
            supersededTurns = st.supersededTurns + turnId,
            // Drop uncommitted items from a turn that is being restarted/superseded.
            items = st.items.filterNot { it.turnId == turnId },
        )
    }

    fun acceptsTurn(turnId: Long): Boolean = synchronized(lock) {
        val st = _state.value
        turnId !in st.supersededTurns && turnId !in st.stoppedTurns
    }

    fun onSteps(turnId: Long, steps: List<ToolStep>) = synchronized(lock) {
        val st = _state.value
        if (turnId in st.supersededTurns || turnId in st.stoppedTurns) return@synchronized
        val now = clock()
        val updatedSteps = st.stepIdsByTurn + (turnId to steps)
        val running = steps.lastOrNull { it.status == "running" }
        var seq = st.nextSeq
        var work = st.work
        var items = st.items

        // Handle image tool failures (excluding no-model/unavailable and denied/skipped).
        val existingImgSteps = items.filter { it.turnId == turnId }.map { it.stepId }.toSet()
        for (s in steps) {
            if (LiveWork.isImage(s.name) && s.status == "failed" && s.id !in existingImgSteps && !LiveWork.isNoImageModelOrUnavailable(s.result)) {
                items = items + LiveRichItem.FailedImage(seq++, turnId, s.id)
            }
        }

        if (running != null) {
            work = when (val w = work) {
                is LiveWorkState.Active -> if (w.turnId == turnId && w.step.id == running.id) {
                    w.copy(step = running)
                } else {
                    LiveWorkState.Active(running, now, turnId, seq++)
                }
                is LiveWorkState.Stopping -> if (w.turnId == turnId) w else LiveWorkState.Active(running, now, turnId, seq++)
                is LiveWorkState.Stopped, LiveWorkState.Idle -> LiveWorkState.Active(running, now, turnId, seq++)
            }
        } else {
            work = when (val w = work) {
                is LiveWorkState.Active -> if (w.turnId == turnId) LiveWorkState.Idle else w
                is LiveWorkState.Stopping -> if (w.turnId == turnId) LiveWorkState.Stopped(w.step, now, turnId, w.seq) else w
                is LiveWorkState.Stopped, LiveWorkState.Idle -> w
            }
        }

        _state.value = st.copy(
            work = work,
            items = items,
            nextSeq = seq,
            stepIdsByTurn = updatedSteps,
        )
    }

    /** Returns true if the image was accepted into Live, false if ignored (stopped, superseded, or blank). */
    fun onImage(turnId: Long, ev: AgentEvent.Image, messageId: Long = 0L, explicitStepId: String = ""): Boolean = synchronized(lock) {
        val st = _state.value
        if (turnId in st.supersededTurns || turnId in st.stoppedTurns) return@synchronized false
        val now = clock()
        val stepId = explicitStepId.ifBlank { linkedImageStepId(st.stepIdsByTurn[turnId].orEmpty()) }
        val fromWork = when (val w = st.work) {
            is LiveWorkState.Active -> w.turnId == turnId && (stepId.isEmpty() || w.step.id == stepId)
            else -> false
        }
        val wasShownWork = fromWork && (now - (st.work as LiveWorkState.Active).startedAtMs) >= LiveRich.WORK_WAIT_MS
        val nextWork = if (fromWork) LiveWorkState.Idle else st.work
        val decoded = if (ev.tiles != null) Tiles.decode(ev.tiles) else null
        val readyPaths: List<String>
        val deletedOnly: Boolean
        if (decoded != null) {
            val ready = decoded.filter { it.state == Tile.READY && it.path.isNotBlank() }
            if (ready.isEmpty()) {
                if (decoded.any { it.state == Tile.DELETED }) {
                    _state.value = st.copy(
                        work = nextWork,
                        items = replaceOrAppend(st.items, turnId, stepId, LiveRichItem.DeletedImage(st.nextSeq, turnId, stepId)),
                        nextSeq = st.nextSeq + 1L,
                    )
                    return@synchronized true
                }
                return@synchronized false
            }
            val existing = ready.map { it.path }.filter { it != ChatFiles.DELETED && fileExists(it) }
            if (existing.isEmpty()) {
                _state.value = st.copy(
                    work = nextWork,
                    items = replaceOrAppend(st.items, turnId, stepId, LiveRichItem.DeletedImage(st.nextSeq, turnId, stepId)),
                    nextSeq = st.nextSeq + 1L,
                )
                return@synchronized true
            }
            readyPaths = existing
            deletedOnly = false
        } else {
            if (ev.path.isBlank()) return@synchronized false
            deletedOnly = ev.path == ChatFiles.DELETED || !fileExists(ev.path)
            readyPaths = if (deletedOnly) emptyList() else listOf(ev.path)
        }

        if (deletedOnly) {
            _state.value = st.copy(
                work = nextWork,
                items = replaceOrAppend(st.items, turnId, stepId, LiveRichItem.DeletedImage(st.nextSeq, turnId, stepId)),
                nextSeq = st.nextSeq + 1L,
            )
            return@synchronized true
        }

        val caption = ev.prompt.trim()
        val matchIdx = if (stepId.isNotEmpty()) st.items.indexOfLast { it is LiveRichItem.Picture && it.turnId == turnId && it.stepId == stepId } else -1
        if (matchIdx >= 0) {
            val prev = st.items[matchIdx] as LiveRichItem.Picture
            val updated = prev.copy(
                messageId = if (messageId > 0L) messageId else prev.messageId,
                paths = readyPaths,
                caption = caption.ifBlank { prev.caption },
                shownIndex = prev.shownIndex.coerceIn(0, (readyPaths.size - 1).coerceAtLeast(0)),
            )
            val copy = st.items.toMutableList().also { it[matchIdx] = updated }
            _state.value = st.copy(work = nextWork, items = copy)
            return@synchronized true
        }

        // Retry after a failure replaces the failed row in place (including a new stepId in the same turn).
        val failIdx = st.items.indexOfLast { it is LiveRichItem.FailedImage && it.turnId == turnId }
        val item = LiveRichItem.Picture(
            seq = st.nextSeq,
            turnId = turnId,
            stepId = stepId,
            messageId = messageId,
            paths = readyPaths,
            caption = caption,
            shownIndex = 0,
            fromWork = wasShownWork,
        )
        val items = if (failIdx >= 0) {
            st.items.toMutableList().also { it[failIdx] = item }
        } else {
            st.items + item
        }
        _state.value = st.copy(
            work = nextWork,
            items = items,
            readySeq = st.readySeq + 1L,
            nextSeq = st.nextSeq + 1L,
            lastItemAtMs = now,
        )
        return@synchronized true
    }

    /** Only charts get a result row from `ui_show`; tables, notes, departures, code, and receipts stay step lines. */
    fun onCard(turnId: Long, ev: AgentEvent.Card, explicitStepId: String = ""): Boolean = synchronized(lock) {
        val st = _state.value
        if (turnId in st.supersededTurns || turnId in st.stoppedTurns) return@synchronized false
        val stored = ev.stored ?: return@synchronized false
        val chart = (UiShow.load(stored) as? UiShow.Loaded.Shown)?.card as? UiShow.Chart ?: return@synchronized false
        val stepId = explicitStepId.ifBlank { linkedStepId(st.stepIdsByTurn[turnId].orEmpty(), setOf(UiShow.LABEL, UiShow.NAME)) }
        val title = if (chart.title.isNotBlank()) "Chart \u00b7 ${chart.title}" else "Chart"
        val subtitle = chart.alt.trim().takeIf { it.isNotBlank() && it != chart.title }
            ?: "${chart.kind.replaceFirstChar { it.uppercase() }} chart"
        val item = LiveRichItem.Result(
            seq = st.nextSeq,
            turnId = turnId,
            stepId = stepId,
            kind = LiveResultKind.Chart,
            title = title,
            subtitle = subtitle,
            payload = LiveResultPayload.Chart(chart),
        )
        _state.value = st.copy(items = st.items + item, nextSeq = st.nextSeq + 1L, lastItemAtMs = clock())
        return@synchronized true
    }

    fun onDoc(turnId: Long, card: DocCard, explicitStepId: String = ""): Boolean = synchronized(lock) {
        val st = _state.value
        if (turnId in st.supersededTurns || turnId in st.stoppedTurns) return@synchronized false
        val stepId = explicitStepId.ifBlank { linkedStepId(st.stepIdsByTurn[turnId].orEmpty(), setOf(DocWrite.LABEL, DocWrite.NAME, "research")) }
        val web = card.kind == DocKind.WEB
        val prefix = if (web) "Page" else "Document"
        val title = if (card.name.isNotBlank()) "$prefix \u00b7 ${card.name}" else prefix
        val subtitle = card.about.trim().ifBlank { DocWords.line("", card.version, card.whole) }
        val item = LiveRichItem.Result(
            seq = st.nextSeq,
            turnId = turnId,
            stepId = stepId,
            kind = if (web) LiveResultKind.Page else LiveResultKind.Document,
            title = title,
            subtitle = subtitle,
            payload = LiveResultPayload.Document(card.doc, web, card.name, card.about),
        )
        val existingIdx = st.items.indexOfLast {
            it is LiveRichItem.Result && (it.payload as? LiveResultPayload.Document)?.docId == card.doc
        }
        val items = if (existingIdx >= 0) {
            st.items.toMutableList().also { it[existingIdx] = item.copy(seq = it[existingIdx].seq) }
        } else {
            st.items + item
        }
        _state.value = st.copy(
            items = items,
            nextSeq = if (existingIdx >= 0) st.nextSeq else st.nextSeq + 1L,
            lastItemAtMs = clock(),
        )
        return@synchronized true
    }

    /** Only bills with an existing scanned file get a result row (they open `PagesViewer` over Live). */
    fun onBill(turnId: Long, note: BillNote, row: Message, explicitStepId: String = ""): Boolean = synchronized(lock) {
        val st = _state.value
        if (turnId in st.supersededTurns || turnId in st.stoppedTurns) return@synchronized false
        val path = row.mediaPath?.takeIf { it.isNotBlank() && it != ChatFiles.DELETED && fileExists(it) } ?: return@synchronized false
        val stepId = explicitStepId.ifBlank { linkedStepId(st.stepIdsByTurn[turnId].orEmpty(), setOf(app.caboose.bills.BillTool.LABEL, app.caboose.bills.BillTool.NAME)) }
        val payee = note.bill.payee?.trim().orEmpty()
        val title = if (payee.isNotEmpty()) "Bill \u00b7 $payee" else "Bill"
        val subtitle = listOfNotNull(
            note.bill.amount?.let { BillSay.amount(it, note.bill.currency) },
            note.bill.due?.takeIf { it.isNotBlank() }?.let { "Due $it" },
        ).joinToString(" \u00b7 ")
        val item = LiveRichItem.Result(
            seq = st.nextSeq,
            turnId = turnId,
            stepId = stepId,
            kind = LiveResultKind.Bill,
            title = title,
            subtitle = subtitle,
            payload = LiveResultPayload.Bill(row, note, path),
        )
        _state.value = st.copy(items = st.items + item, nextSeq = st.nextSeq + 1L, lastItemAtMs = clock())
        return@synchronized true
    }

    /** Only letters with at least one existing file get a result row (they open `PagesViewer` over Live). */
    fun onLetter(turnId: Long, note: LetterNote, row: Message, explicitStepId: String = ""): Boolean = synchronized(lock) {
        val st = _state.value
        if (turnId in st.supersededTurns || turnId in st.stoppedTurns) return@synchronized false
        val hasFile = LetterNote.pages(row, note).any { it.isNotBlank() && fileExists(it) }
        if (!hasFile) return@synchronized false
        val stepId = explicitStepId.ifBlank { linkedStepId(st.stepIdsByTurn[turnId].orEmpty(), setOf(app.caboose.letters.LetterTool.LABEL, app.caboose.letters.LetterTool.NAME)) }
        val sender = note.letter.sender.trim()
        val title = if (sender.isNotEmpty()) "Letter \u00b7 $sender" else "Letter"
        val subtitle = LetterSay.title(note.letter, today())
        val item = LiveRichItem.Result(
            seq = st.nextSeq,
            turnId = turnId,
            stepId = stepId,
            kind = LiveResultKind.Letter,
            title = title,
            subtitle = subtitle,
            payload = LiveResultPayload.Letter(row, note),
        )
        _state.value = st.copy(items = st.items + item, nextSeq = st.nextSeq + 1L, lastItemAtMs = clock())
        return@synchronized true
    }

    fun markMissing(itemKey: String) = synchronized(lock) {
        val st = _state.value
        val idx = st.items.indexOfFirst { it.key == itemKey }
        if (idx < 0) return@synchronized
        val old = st.items[idx]
        if (old !is LiveRichItem.Picture) return@synchronized
        val copy = st.items.toMutableList()
        copy[idx] = LiveRichItem.DeletedImage(old.seq, old.turnId, old.stepId)
        _state.value = st.copy(items = copy)
    }

    /** Returns the turnId to cancel if Stop was accepted, or null when nothing stoppable is running. */
    fun requestStop(): Long? = synchronized(lock) {
        val st = _state.value
        val active = st.work as? LiveWorkState.Active ?: return@synchronized null
        if (!LiveWork.canStop(active.step)) return@synchronized null
        _state.value = st.copy(
            work = LiveWorkState.Stopping(active.step, active.turnId, active.seq),
            stoppedTurns = st.stoppedTurns + active.turnId,
        )
        active.turnId
    }

    fun finishStop(turnId: Long) = synchronized(lock) {
        val st = _state.value
        val stopping = st.work as? LiveWorkState.Stopping
        if (stopping != null && stopping.turnId == turnId) {
            _state.value = st.copy(work = LiveWorkState.Stopped(stopping.step, clock(), turnId, stopping.seq))
        }
    }

    /** Clears the Stopped row once [LiveRich.STOPPED_SHOW_MS] has elapsed. */
    fun tick(nowMs: Long = clock()) = synchronized(lock) {
        val st = _state.value
        val stopped = st.work as? LiveWorkState.Stopped ?: return@synchronized
        if (nowMs - stopped.stoppedAtMs >= LiveRich.STOPPED_SHOW_MS) {
            _state.value = st.copy(work = LiveWorkState.Idle)
        }
    }

    fun clear() = synchronized(lock) {
        _state.value = LiveRichState()
    }

    fun view(nowMs: Long = clock()): LiveRichView = synchronized(lock) {
        val st = _state.value
        var nextDelayMs: Long? = null
        val workView: LiveWorkView? = when (val w = st.work) {
            LiveWorkState.Idle -> null
            is LiveWorkState.Active -> {
                val elapsed = (nowMs - w.startedAtMs).coerceAtLeast(0L)
                if (elapsed < LiveRich.WORK_WAIT_MS) {
                    nextDelayMs = LiveRich.WORK_WAIT_MS - elapsed
                    null
                } else {
                    if (LiveWork.isImage(w.step.name)) {
                        nextDelayMs = when {
                            elapsed < LiveRich.WORK_STILL_MS -> LiveRich.WORK_STILL_MS - elapsed
                            elapsed < LiveRich.WORK_LONG_MS -> LiveRich.WORK_LONG_MS - elapsed
                            else -> null
                        }
                    }
                    LiveWorkView(
                        key = "work:${w.seq}",
                        stepId = w.step.id,
                        turnId = w.turnId,
                        main = LiveWork.mainLine(w.step),
                        second = LiveWork.secondLine(w.step, elapsed),
                        canStop = LiveWork.canStop(w.step),
                        stopDesc = LiveWork.stopDesc(w.step.name),
                        isStopping = false,
                        isStopped = false,
                        isImage = LiveWork.isImage(w.step.name),
                        elapsedMs = elapsed,
                    )
                }
            }
            is LiveWorkState.Stopping -> LiveWorkView(
                key = "work:${w.seq}",
                stepId = w.step.id,
                turnId = w.turnId,
                main = LiveRich.STOPPING,
                second = "",
                canStop = false,
                stopDesc = LiveWork.stopDesc(w.step.name),
                isStopping = true,
                isStopped = false,
                isImage = LiveWork.isImage(w.step.name),
                elapsedMs = 0L,
            )
            is LiveWorkState.Stopped -> {
                val elapsed = (nowMs - w.stoppedAtMs).coerceAtLeast(0L)
                if (elapsed >= LiveRich.STOPPED_SHOW_MS) null else {
                    nextDelayMs = LiveRich.STOPPED_SHOW_MS - elapsed
                    LiveWorkView(
                        key = "work:${w.seq}",
                        stepId = w.step.id,
                        turnId = w.turnId,
                        main = LiveRich.STOPPED,
                        second = "",
                        canStop = false,
                        stopDesc = LiveWork.stopDesc(w.step.name),
                        isStopping = false,
                        isStopped = true,
                        isImage = LiveWork.isImage(w.step.name),
                        elapsedMs = 0L,
                    )
                }
            }
        }

        // One open card at a time. When a new working row is active, older pictures fold to compact rows.
        val openKey = if (workView != null && !workView.isStopped && !workView.isStopping) {
            null
        } else {
            st.items.lastOrNull { it is LiveRichItem.Picture || it is LiveRichItem.Result }?.key
        }
        val claimed = buildSet {
            if (workView != null && workView.stepId.isNotEmpty()) add(workView.stepId)
            st.items.forEach { if (it.stepId.isNotEmpty()) add(it.stepId) }
        }
        val newestKey = workView?.key ?: st.items.lastOrNull()?.key
        LiveRichView(workView, st.items, openKey, claimed, newestKey, nextDelayMs, st.lastItemAtMs)
    }

    private fun replaceOrAppend(items: List<LiveRichItem>, turnId: Long, stepId: String, next: LiveRichItem): List<LiveRichItem> {
        val idx = if (stepId.isNotEmpty()) items.indexOfLast { it.turnId == turnId && it.stepId == stepId } else -1
        return if (idx >= 0) items.toMutableList().also { it[idx] = next } else items + next
    }

    private fun linkedImageStepId(steps: List<ToolStep>): String =
        steps.lastOrNull { LiveWork.isImage(it.name) }?.id
            ?: steps.lastOrNull { it.status == "running" }?.id
            .orEmpty()

    private fun linkedStepId(steps: List<ToolStep>, names: Set<String>): String =
        steps.lastOrNull { it.name in names }?.id
            ?: steps.lastOrNull { it.status == "running" }?.id
            .orEmpty()
}
