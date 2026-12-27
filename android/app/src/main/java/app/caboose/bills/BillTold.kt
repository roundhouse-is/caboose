package app.caboose.bills

import android.content.Context
import app.caboose.actions.ActionsStore
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.folders.BillPaid
import app.caboose.folders.FolderWatch
import app.caboose.remind.Reminders
import java.time.LocalDate

/** What the person says of the payment of a bill on its card, or on its row, for the card and for its bill in Your bills. */
object BillTold {
    /** The card [n] as it is once the person paid it on [today]: its picture in the photos goes. A card of a temporary chat, without [db], tells nothing to anybody. */
    suspend fun card(ctx: Context, db: AppDb?, n: BillNote, today: LocalDate, chat: String): BillNote {
        if (db != null) BillMemory.note(db.bills(), n.bill, today, System.currentTimeMillis(), chat)
        BankApps.unsave(ctx, n.saved)
        val next = n.copy(paidOn = "$today", saved = "", notYet = false, owed = false)
        // Elsewhere the reminder stays and says nothing while the bill is paid, see [BillPaid.quiet].
        return if (db != null || n.reminder == 0L) next else { Reminders.done(ctx, n.reminder); next.copy(remindOn = null, reminder = 0) }
    }

    /** Marks the card [m] with its note [old] as paid, and its bill in Your bills with it. Gives the way back. */
    suspend fun paid(ctx: Context, db: AppDb, m: Message, old: BillNote, today: LocalDate): suspend () -> Unit {
        val told = BillPaid.tell(ctx, old)
        db.dao().update(card(ctx, db, old, today, m.conversationId).on(m))
        if (told != null) FolderWatch.refresh(ctx) else Reminders.hush(ctx)
        return {
            BillMemory.unpaid(db.bills(), old.bill)
            // The card first: one that still says paid would tell Your bills again, see [BillPaid.carry].
            db.dao().message(m.id)?.let { cur -> db.dao().update(old.copy(saved = "").on(cur)) }
            if (told != null) { told(); FolderWatch.refresh(ctx) }
        }
    }

    /** The card whose reminder is [id], or null for a reminder of something else. */
    suspend fun reminded(ctx: Context, id: Long): Message? = AppDb.get(ctx).dao().ofKind(BillNote.KIND).firstOrNull { BillNote.of(it)?.reminder == id }

    /** **I paid it** on the notice [id] of a bill. */
    suspend fun noticed(ctx: Context, id: Long) {
        val m = reminded(ctx, id) ?: return; val n = BillNote.of(m) ?: return
        if (!BillPaid.shelf(ctx).of(n).closed(n.paidOn)) { paid(ctx, AppDb.get(ctx), m, n, LocalDate.now()); ActionsStore.bump() }
    }

    /** "Not paid after all" on the card [m] with its note [old], and its bill in Your bills is open again. */
    suspend fun unpaid(ctx: Context, db: AppDb, m: Message, old: BillNote): BillNote {
        var next = open(old); db.dao().update(next.on(m)); BillMemory.unpaid(db.bills(), old.bill)
        if (BillPaid.untell(ctx, old)) FolderWatch.refresh(ctx)
        // A receipt can be matched to the wrong bill, so the person has the last word on the card.
        if (BillPaid.shelf(ctx).of(next).say == BillPaid.Say.paid) { next = next.copy(owed = true); db.dao().update(next.on(m)) }
        return next
    }
    fun open(n: BillNote): BillNote = n.copy(paidOn = null, way = null, took = null)
}
