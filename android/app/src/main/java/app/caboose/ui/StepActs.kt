package app.caboose.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import app.caboose.actions.ActionKind
import app.caboose.actions.ActionRow
import app.caboose.actions.ActionTarget
import app.caboose.actions.ActionsStore
import app.caboose.actions.MorningNotice
import app.caboose.agent.Gates
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderPapers
import app.caboose.folders.BillSubs
import app.caboose.folders.FolderRemind
import app.caboose.folders.FolderSpot
import app.caboose.messages.MessagesActivity
import app.caboose.share.ShareFiles
import app.caboose.shop.GiftDesk
import app.caboose.shop.GiftStop
import app.caboose.shop.GiftTarget
import app.caboose.shop.OrderMailDraft
import app.caboose.shop.PriceWatches
import app.caboose.parcel.Parcel
import app.caboose.parcel.ParcelDesk
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopOrderActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** What can be done with a step of the list by day. As it is here it does nothing. */
open class StepActs {
    /** Marked done, and shown for as long as it can be undone. */
    open val struck: Map<String, StruckAction> = emptyMap()
    open fun primary(row: ActionRow) {}
    open fun haveIt(row: ActionRow) {}
    open fun undo(row: ActionRow) {}
    open fun menu(row: ActionRow, choice: String) {}
    open fun open(row: ActionRow) {}
    open fun gate(id: String, allow: Boolean, always: Boolean, picksOpen: Boolean, chat: String?) {}
}

/** Where a step leads. [reply] opens a chat to write in it at once, and [run] shows the run of that number. */
class StepWays(val chat: (String) -> Unit, val at: (String, Long) -> Unit, val folder: (Long, String) -> Unit, val mail: (String) -> Unit, val goOn: (Long, String?) -> Unit, val reply: (String) -> Unit, val run: (Long) -> Unit)

/** The steps on Chats and on the Timetable. What it says stands in [snack], and [StepSheets] shows what it opens. */
class StepDesk(private val ctx: Context, private val scope: CoroutineScope, private val view: View, private val snack: SnackbarHostState) : StepActs() {
    internal lateinit var go: StepWays
    override val struck = mutableStateMapOf<String, StruckAction>()
    private val undoJobs = HashMap<String, Job>()
    /** The folder and the entry that a reply is written for, and whether it is of Your health. */
    var replying by mutableStateOf<Triple<Long, Long, Boolean>?>(null)
    /** What to know of the mail that was opened to write. */
    var note by mutableStateOf<String?>(null)

    override fun primary(row: ActionRow) {
        when (row.kind) {
            ActionKind.FOLDER_REPLY -> (row.input.target as? ActionTarget.FolderReply)?.let { t -> scope.launch { val health = FolderDesk.dao(ctx).one(t.folderId)?.kind == Folder.HEALTH; AppLockUi.unlocked(ctx, health) { replying = Triple(t.folderId, t.entryId, health) } } }
            ActionKind.ORDER_MISSING, ActionKind.ORDER_LATE -> writeOrderMail(row)
            ActionKind.CARRIER_ASKS -> openAsks(row)
            ActionKind.PARCEL_TODAY -> haveIt(row)
            ActionKind.WATCH_STILL -> keepStill(row)
            ActionKind.WATCH_ACTION, ActionKind.WATCH_BLOCKED -> {
                val url = when (val t = row.input.target) {
                    is ActionTarget.WatchAction -> t.url
                    is ActionTarget.WatchIssue -> t.url
                    else -> ""
                }
                if (url.isNotBlank()) openUrl(url) else open(row)
            }
            ActionKind.WATCH_FAILED -> {
                val t = row.input.target as? ActionTarget.WatchIssue ?: return
                scope.launch { app.caboose.watch.WatchDesk.checkNow(ctx, t.watchId) }
            }
            ActionKind.WATCH_CHECK_IN -> keepCheckIn(row)
            ActionKind.PICKUP -> pickup(row)
            ActionKind.FOLDER_STEP, ActionKind.LETTER_STEP, ActionKind.REMINDER, ActionKind.RETURN_DAY -> done(row)
            ActionKind.GIFT -> openGift(row)
            ActionKind.BILL, ActionKind.FOLDER_DECIDE, ActionKind.MAIL_REMINDER, ActionKind.FOLDER_SILENCE, ActionKind.RUN, ActionKind.DEAL, ActionKind.SUBSCRIPTION_CANCEL, ActionKind.REPLY_DRAFT -> open(row)
            ActionKind.APPROVAL -> {}
        }
    }

    override fun menu(row: ActionRow, choice: String) {
        when (choice) {
            "Done" -> done(row)
            FolderRemind.NOT_NEEDED -> notNeeded(row)
            "Later" -> markLater(row)
            "Open the run" -> (row.input.target as? ActionTarget.RunStop)?.automationId?.let(go.run)
            "Dismiss" -> { ActionsStore.dismissDraft(ctx, row); open(row) }
            "Return it" -> returnIt(row)
            "Track" -> openAsks(row)
            "Picked up" -> sayParcel(row, Parcel.PICKED, "Picked up")
            "Not my parcel" -> sayParcel(row, Parcel.NOT_MINE, "Not your parcel")
            "Open mail" -> (row.input.target as? ActionTarget.Pickup)?.let { t -> ParcelDesk.open.value = ParcelDesk.Open(t.parcelId, mail = true) }
            "Stop watching" -> when (row.input.target) {
                is ActionTarget.WatchIssue -> stopWatchIssue(row)
                is ActionTarget.WatchCheckIn -> stopCheckIn(row)
                else -> stopStill(row)
            }
            "Pause" -> if (row.input.target is ActionTarget.WatchCheckIn) pauseCheckIn(row) else pauseWatchIssue(row)
            "Open watch" -> open(row)
            "No gift this year" -> markGift(row, "No gift this year")
            else -> if (row.kind == ActionKind.GIFT) stopGift(row) else open(row)
        }
    }

    override fun gate(id: String, allow: Boolean, always: Boolean, picksOpen: Boolean, chat: String?) {
        if (picksOpen && chat != null) go.chat(chat)
        else if (!Gates.resolve(id, allow, always, Prefs.get(ctx))) scope.launch { snack.showSnackbar("Already answered") }
    }

    private fun done(row: ActionRow) {
        scope.launch {
            val undo = ActionsStore.done(ctx, row) ?: return@launch
            struck[row.id] = StruckAction(row, undo)
            view.announceForAccessibility("${row.title}, done. Undo is in the bar")
            undoJobs[row.id]?.cancel()
            undoJobs[row.id] = scope.launch {
                val took = try { snack.offerUndo(ctx, "${row.title} marked done.") } finally { struck.remove(row.id) }
                if (took) undo()
            }
        }
    }

    override fun undo(row: ActionRow) {
        val s = struck.remove(row.id) ?: return
        undoJobs.remove(row.id)?.cancel()
        snack.currentSnackbarData?.dismiss()
        scope.launch { s.undo() }
    }

    private fun pickup(row: ActionRow) {
        val t = row.input.target as? ActionTarget.Pickup ?: return
        when { t.unsure -> open(row); row.button == "Picked up" -> sayParcel(row, Parcel.PICKED, "Picked up"); else -> ParcelDesk.open.value = ParcelDesk.Open(t.parcelId, code = true) }
    }
    private fun sayParcel(row: ActionRow, state: String, said: String) {
        val t = row.input.target as? ActionTarget.Pickup ?: return
        scope.launch {
            val undo = ParcelDesk.say(ctx, t.parcelId, state) ?: return@launch
            view.announceForAccessibility("$said. Undo is in the bar")
            if (snack.offerUndo(ctx, said)) undo()
        }
    }

    private fun keepStill(row: ActionRow) {
        val t = row.input.target as? ActionTarget.WatchStill ?: return
        scope.launch {
            val dao = ShopDesk.dao(ctx)
            val before = dao.priceWatch(t.watchId)?.stillAt ?: 0
            dao.setStillAt(t.watchId, System.currentTimeMillis())
            ActionsStore.bump()
            view.announceForAccessibility("Keeping the watch")
            if (snack.offerUndo(ctx, "Still watching")) dao.setStillAt(t.watchId, before)
        }
    }

    private fun keepCheckIn(row: ActionRow) {
        val t = row.input.target as? ActionTarget.WatchCheckIn ?: return
        scope.launch {
            val back = app.caboose.watch.WatchDesk.keepStillWatching(ctx, t.watchId, t.eventId) ?: return@launch
            view.announceForAccessibility("Keeping the watch")
            if (snack.offerUndo(ctx, "Still watching")) back()
        }
    }

    private fun pauseCheckIn(row: ActionRow) {
        val t = row.input.target as? ActionTarget.WatchCheckIn ?: return
        scope.launch {
            val back = app.caboose.watch.WatchDesk.pauseStillWatching(ctx, t.watchId, t.eventId) ?: return@launch
            view.announceForAccessibility("Watch paused")
            if (snack.offerUndo(ctx, "Watch paused")) back()
        }
    }

    private fun stopCheckIn(row: ActionRow) {
        val t = row.input.target as? ActionTarget.WatchCheckIn ?: return
        scope.launch {
            val back = app.caboose.watch.WatchDesk.stopStillWatching(ctx, t.watchId, t.eventId) ?: return@launch
            view.announceForAccessibility("Stopped watching")
            if (snack.offerUndo(ctx, "Watch stopped")) back()
        }
    }

    private fun stopStill(row: ActionRow) {
        val t = row.input.target as? ActionTarget.WatchStill ?: return
        scope.launch {
            val back = PriceWatches.stop(ctx, t.watchId)
            ActionsStore.bump()
            view.announceForAccessibility("Stopped watching")
            if (snack.offerUndo(ctx, "Watch stopped")) back()
        }
    }

    private fun pauseWatchIssue(row: ActionRow) {
        val t = row.input.target as? ActionTarget.WatchIssue ?: return
        scope.launch {
            app.caboose.watch.WatchDesk.pause(ctx, t.watchId)
            ActionsStore.bump()
            if (snack.offerUndo(ctx, "Watch paused")) app.caboose.watch.WatchDesk.resume(ctx, t.watchId)
        }
    }

    private fun stopWatchIssue(row: ActionRow) {
        val t = row.input.target as? ActionTarget.WatchIssue ?: return
        scope.launch {
            app.caboose.watch.WatchDesk.stop(ctx, t.watchId)
            ActionsStore.bump()
            if (snack.offerUndo(ctx, "Watch stopped")) app.caboose.watch.WatchDesk.undoStop(ctx, t.watchId)
        }
    }

    private fun markGift(row: ActionRow, said: String) {
        scope.launch {
            val undo = ActionsStore.skipGift(ctx, row) ?: return@launch
            view.announceForAccessibility("$said. Undo is in the bar")
            if (snack.offerUndo(ctx, said)) undo()
        }
    }

    private fun stopGift(row: ActionRow) {
        val t = row.input.target as? ActionTarget.Gift ?: return
        val said = GiftStop.of(t.occasion, t.title).said
        scope.launch {
            val undo = ActionsStore.stopGift(ctx, row) ?: return@launch
            view.announceForAccessibility("$said. Undo is in the bar")
            if (snack.offerUndo(ctx, said)) undo()
        }
    }

    private fun openGift(row: ActionRow) {
        val t = row.input.target as? ActionTarget.Gift ?: return
        GiftDesk.startIdea.value = GiftTarget(t.occasion, t.title, t.day, t.eventKey, t.person)
    }

    override fun haveIt(row: ActionRow) {
        if (row.kind == ActionKind.GIFT) { markGift(row, "No gift this year"); return }
        if (row.kind == ActionKind.WATCH_ACTION) { done(row); return }
        if (row.kind == ActionKind.WATCH_CHECK_IN) { pauseCheckIn(row); return }
        if (row.kind == ActionKind.SUBSCRIPTION_CANCEL) {
            scope.launch {
                val undo = ActionsStore.keepCancel(ctx, row) ?: return@launch
                val said = BillSubs.kept(row.title); view.announceForAccessibility("$said. Undo is in the bar")
                if (snack.offerUndo(ctx, said)) { undo(); ActionsStore.bump() }
            }
            return
        }
        scope.launch {
            val undo = ActionsStore.markOrderReceived(ctx, row) ?: return@launch
            view.announceForAccessibility("${row.title}, marked received. Undo is in the bar")
            if (snack.offerUndo(ctx, "Marked received")) undo()
        }
    }

    private fun notNeeded(row: ActionRow) {
        scope.launch {
            val undo = ActionsStore.done(ctx, row) ?: return@launch
            view.announceForAccessibility("${row.title}, not needed. Undo is in the bar")
            if (snack.offerUndo(ctx, FolderRemind.NOT_NEEDED)) { undo(); ActionsStore.bump() }
        }
    }

    private fun markLater(row: ActionRow) {
        scope.launch {
            val to = if (row.kind in ActionsStore.TO_EVENING && MorningNotice.toEvening(row.input.dueDay)) "this evening" else "tomorrow"
            val undo = ActionsStore.later(ctx, row) ?: return@launch
            view.announceForAccessibility("${row.title}, moved to $to")
            if (snack.offerUndo(ctx, "${row.title} moved to $to.")) undo()
        }
    }

    private fun openUrl(url: String) {
        val opened = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.isSuccess
        if (!opened) scope.launch { snack.showSnackbar("Could not open that page.") }
    }
    private fun returnIt(row: ActionRow) {
        val t = row.input.target as? ActionTarget.ReturnDay ?: return
        if (t.returnUrl.isNotBlank()) openUrl(t.returnUrl) else ShopDesk.returnOrder.value = t.orderId
    }
    private fun writeOrderMail(row: ActionRow) {
        val target = row.input.target
        val orderId = when (target) {
            is ActionTarget.OrderLate -> target.orderId
            is ActionTarget.OrderMissing -> target.orderId
            else -> return
        }
        scope.launch {
            val fdao = FolderDesk.dao(ctx); val shopDao = ShopDesk.dao(ctx)
            val folder = fdao.one(orderId) ?: return@launch
            val page = shopDao.page(orderId) ?: return@launch
            val isoDate: (Long) -> String = { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString() }
            val kind = if (target is ActionTarget.OrderLate) OrderMailDraft.LATE else OrderMailDraft.MISSING
            val mails = fdao.mailsOnce(orderId)
            val draft = ShopOrderActions.draft(folder.name, page, folder.createdAt, mails, FolderPapers.counted(mails, fdao.entriesOnce(orderId)), kind, isoDate)
            val opened = ShopOrderActions.openDraft(ctx, draft)
            if (opened) {
                if (draft.note.isNotBlank()) note = draft.note
                val undo = ShopDesk.markAsked(ctx, orderId)
                if (undo != null) {
                    ActionsStore.bump()
                    view.announceForAccessibility("Marked as asked")
                    if (snack.offerUndo(ctx, "Marked as asked")) { undo(); ActionsStore.bump() }
                } else snack.showSnackbar("Opened in your mail app")
            } else {
                ShopOrderActions.copyDraft(ctx, draft)
                snack.showSnackbar("${ShareFiles.NO_APP} The mail is copied.")
            }
        }
    }
    private fun openAsks(row: ActionRow) {
        val t = row.input.target as? ActionTarget.CarrierAsks ?: return
        if (t.trackingUrl.isNotBlank()) openUrl(t.trackingUrl) else go.folder(t.orderId, "")
    }
    override fun open(row: ActionRow) {
        when (val t = row.input.target) {
            is ActionTarget.ChatGate -> if (t.chatId != null) go.chat(t.chatId)
            is ActionTarget.RunStop -> if (t.asks) scope.launch { (ActionsStore.runToAnswer(AppDb.get(ctx), t.automationId) ?: t.chatId)?.let { go.reply(it) } } else {
                scope.launch { ActionsStore.clearRunOpen(AppDb.get(ctx), t.automationId) }
                go.goOn(t.automationId, t.chatId)
            }
            is ActionTarget.FolderStep -> go.folder(t.folderId, if (t.people) "person:${t.entryId}" else FolderSpot.NEXT)
            is ActionTarget.Birthday -> go.folder(t.folderId, "person:${t.entryId}")
            is ActionTarget.FolderReply -> go.folder(t.folderId, FolderSpot.entry(t.entryId))
            is ActionTarget.Medicine -> go.folder(t.folderId, FolderSpot.NEXT)
            is ActionTarget.FolderDecide -> go.folder(t.folderId, FolderSpot.entry(t.entryId))
            is ActionTarget.FolderSilence -> go.folder(t.folderId, FolderSpot.READ)
            is ActionTarget.LetterStep -> {
                scope.launch {
                    val m = AppDb.get(ctx).dao().message(t.messageId)
                    val chat = m?.conversationId
                    if (chat != null && AppDb.get(ctx).dao().conversation(chat) != null) go.at(chat, t.messageId)
                    else if (t.folderId > 0L) go.folder(t.folderId, "")
                }
            }
            is ActionTarget.BillPay -> {
                scope.launch {
                    val m = AppDb.get(ctx).dao().message(t.messageId)
                    if (m != null) go.at(m.conversationId, t.messageId)
                }
            }
            is ActionTarget.Plain -> {}
            is ActionTarget.Mail -> go.mail(t.accountId)
            is ActionTarget.ReplyDraft -> if (t.chatId != null) go.chat(t.chatId) else ctx.startActivity(Intent(ctx, MessagesActivity::class.java))
            is ActionTarget.ParcelToday -> if (t.trackingUrl.isNotBlank()) openUrl(t.trackingUrl) else go.folder(t.orderId, "")
            is ActionTarget.ReturnDay -> go.folder(t.orderId, "")
            is ActionTarget.Deal -> ShopDesk.dealOpen.value = t.dealId
            is ActionTarget.OrderLate -> go.folder(t.orderId, "")
            is ActionTarget.OrderMissing -> go.folder(t.orderId, "")
            is ActionTarget.CarrierAsks -> if (t.trackingUrl.isNotBlank()) openUrl(t.trackingUrl) else go.folder(t.orderId, "")
            is ActionTarget.Pickup -> ParcelDesk.open.value = ParcelDesk.Open(t.parcelId)
            is ActionTarget.WatchStill -> ShopDesk.watchOpen.value = t.watchId
            is ActionTarget.SubscriptionCancel -> go.folder(t.folderId, "cancel:${t.entryId}")
            is ActionTarget.Gift -> openGift(row)
            is ActionTarget.WatchAction -> app.caboose.watch.WatchDesk.openWatch.value = t.watchId
            is ActionTarget.WatchIssue -> app.caboose.watch.WatchDesk.openWatch.value = t.watchId
            is ActionTarget.WatchCheckIn -> app.caboose.watch.WatchDesk.openWatch.value = t.watchId
            ActionTarget.None -> {}
        }
    }
}

@Composable
fun rememberStepDesk(snack: SnackbarHostState, ways: StepWays): StepDesk {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val view = LocalView.current
    return remember(snack) { StepDesk(ctx, scope, view, snack) }.apply { go = ways }
}

/** The reply that a step opened. */
@Composable
fun StepSheets(desk: StepDesk, snack: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    desk.replying?.let { (fid, eid, health) -> AppLockUi.UnderLock(health) { ReplySheet(fid, eid, { desk.replying = null }) { said -> desk.replying = null; scope.launch { snack.showSnackbar(said) } } } }
}
