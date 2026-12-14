package app.caboose.folders

import android.content.Context
import app.caboose.agent.*
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.mail.Fault
import app.caboose.mail.MailException
import app.caboose.mail.MailHub
import app.caboose.mail.MailToolException
import app.caboose.net.Rh
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the app does for a folder right now. [fault] is why it stopped before the end, and [mail] says that a mailbox is the reason. */
data class FolderBusy(val done: Int = 0, val of: Int = 0, val fault: String = "", val looking: Boolean = false, val mail: Boolean = false) { val running get() = fault.isEmpty() }

/** The folders of the app: their work goes on when the page is closed. */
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

    /** The running jobs, which end when a restore puts other folders in their place. */
    @Volatile private var jobs = SupervisorJob()

    /** Opens the page of a folder, or the person asks for it [now]: looks for new mails, reads them, and goes on where the app was closed. */
    fun look(ctx: Context, id: Long, now: Boolean = false) = run(ctx, id) { w, said ->
        if (w.due(id, now)) {
            said(FolderBusy(looking = true))
            try { w.look(id).joinToString(" ") } catch (e: MailToolException) { e.message.orEmpty() } catch (e: MailException) { if (e.fault == Fault.Offline) "Your mailbox could not be reached." else e.message.orEmpty() }
        } else ""
    }

    /** Does [word], a decision of the person, at once, and then reads what it brought in. */
    fun word(ctx: Context, id: Long, word: suspend (FolderWork) -> Unit) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch(jobs) { word(work(app)); run(app, id) { _, _ -> busy.value[id]?.takeIf { it.mail }?.fault.orEmpty() } }
    }

    /** Does [step], which gives what kept it from the mailbox, and then reads what is not read yet. One at a time for each folder. */
    private fun run(ctx: Context, id: Long, step: suspend (FolderWork, (FolderBusy) -> Unit) -> String) {
        val app = ctx.applicationContext
        fun said(b: FolderBusy?) = busy.update { if (b == null) it - id else it + (id to b) }
        ContextEngine.scope.launch(jobs) {
            turns.getOrPut(id) { Mutex() }.withLock {
                try {
                    val w = work(app); val fault = step(w, ::said)
                    w.read(id) { done, of -> said(FolderBusy(done, of)) }
                    said(if (fault.isEmpty()) null else FolderBusy(fault = fault, mail = true))
                }
                catch (e: CancellationException) { said(null); throw e }
                catch (e: Exception) { said(FolderBusy(fault = e.told("The mails could not be read."))) }
            }
        }
    }

    /** The folders of a backup in place of those on the phone. */
    suspend fun replace(ctx: Context, c: FolderCopy) { jobs.cancel(); jobs = SupervisorJob(); busy.value = emptyMap(); FolderWork.replace(dao(ctx), c) }

    fun purge(ctx: Context, id: Long) { ContextEngine.scope.launch { dao(ctx).purge(id) } }
    fun sweep(ctx: Context) { ContextEngine.scope.launch { dao(ctx).sweep(System.currentTimeMillis() - OFFER_MS) } }
}
