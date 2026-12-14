package app.caboose.folders

import android.content.Context
import app.caboose.agent.*
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.mail.MailException
import app.caboose.mail.MailHub
import app.caboose.mail.MailToolException
import app.caboose.net.Rh
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the app does for a folder right now. [fault] is why it stopped before the end. */
data class FolderBusy(val done: Int = 0, val of: Int = 0, val fault: String = "") { val running get() = fault.isEmpty() }

/** The folders of the app: their work goes on when the page is closed. What was not finished goes on when the page is opened again. */
object FolderDesk {
    val busy = MutableStateFlow<Map<Long, FolderBusy>>(emptyMap())
    private val turns = java.util.concurrent.ConcurrentHashMap<Long, Mutex>()
    private const val OFFER_MS = 86_400_000L

    fun dao(ctx: Context) = AppDb.get(ctx).folders()

    fun work(ctx: Context) = FolderWork(dao(ctx), { MailHub.linkedAll(ctx) }, {
        val s = Prefs.get(ctx).value; val pick = Router.pick(Action.Background, s)
        val b = Budget.forCtx(ContextWindow.of(ctx, s.url, pick.model, Catalog.find(pick.model)))
        // The same share of the window that a file of a chat may take whole.
        FolderModel(b.part * 36 / 10) { system, user -> Rh(s).ask(pick.model, system, user, "folder", pick.intent, b.maxOut ?: 8_192, Tally(Int.MAX_VALUE)) }
    })

    /** Does [step], and then reads what is not read yet. One at a time for each folder. */
    fun run(ctx: Context, id: Long, step: suspend (FolderWork) -> Unit = {}) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch {
            turns.getOrPut(id) { Mutex() }.withLock {
                fun said(b: FolderBusy?) = busy.update { if (b == null) it - id else it + (id to b) }
                said(FolderBusy())
                try { val w = work(app); step(w); w.read(id) { done, of -> said(FolderBusy(done, of)) }; said(null) }
                catch (e: CancellationException) { said(null); throw e }
                catch (e: Exception) { said(FolderBusy(fault = if (e is MailException || e is MailToolException) e.message.orEmpty() else e.told("The mails could not be read."))) }
            }
        }
    }

    /** Goes on where the app was closed. */
    fun resume(ctx: Context, id: Long) {
        if (busy.value[id] == null) ContextEngine.scope.launch {
            val d = dao(ctx)
            if (d.one(id)?.state == Folder.KEPT && d.mailsOnce(id).any { it.place == FolderMail.IN && it.readAt == 0L }) run(ctx, id)
        }
    }

    fun purge(ctx: Context, id: Long) { ContextEngine.scope.launch { dao(ctx).purge(id) } }
    fun sweep(ctx: Context) { ContextEngine.scope.launch { dao(ctx).sweep(System.currentTimeMillis() - OFFER_MS) } }
}
