package app.caboose.shop

import android.content.Context
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderFiles
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.mail.Fault
import app.caboose.mail.MailException
import app.caboose.mail.MailText
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.Unreachable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One thing that the server still has to read: what it is, since when, how often it failed and when it is next. Never the request. */
@Serializable
@Entity(tableName = "waiting")
data class WaitingItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    /** The folder whose receipt waits, or the shopping folder whose order mail waits. */
    val ref: Long,
    /** The same file or mail is one entry. For mail this holds where the mail is, never its text. */
    val key: String,
    val since: Long,
    val failures: Int = 0,
    /** When the next try is due. 0 once it stopped after the last failure. */
    val nextAt: Long = 0,
    val lastAt: Long = 0,
)

/** Where a mail that waits is in the mailbox. Only where, never its text. */
@Serializable
data class MailLocator(val account: String, val box: String, val uid: Long, val at: Long, val messageId: String)

object ShopMailKey {
    fun key(m: FolderMail): String = "mail:" + Json.encodeToString(MailLocator(m.account, m.box, m.uid, m.at, m.messageId))
    fun locator(key: String): MailLocator? {
        if (!key.startsWith("mail:")) return null
        return runCatching { Json.decodeFromString<MailLocator>(key.removePrefix("mail:")) }.getOrNull()
    }
}

sealed interface WaitOutcome {
    /** Writes the result together with taking the entry off the list. */
    data class Done(val apply: suspend (drop: suspend () -> Unit) -> Unit) : WaitOutcome
    /** The server did not answer: nothing counts as a failure and the round ends. */
    data object Away : WaitOutcome
    /** The server was there but this item could not be read. */
    data object NoUse : WaitOutcome
}

object WaitingDesk {
    const val RECEIPT = "receipt"
    const val MAIL = "mail"
    const val HOUR = 3_600_000L
    const val DAY = 86_400_000L
    const val MAX_FAILURES = 3
    const val TIMEOUT_MS = 90_000L

    enum class Round { EMPTY, DONE, AWAY }

    /** A bad item is tried again after an hour, then after a day, then it stops. */
    fun retryDelay(failures: Int): Long = if (failures <= 0) HOUR else DAY

    fun afterNoUse(item: WaitingItem, now: Long): WaitingItem {
        val next = item.failures + 1
        return if (next >= MAX_FAILURES) item.copy(failures = MAX_FAILURES, nextAt = 0, lastAt = now)
        else item.copy(failures = next, nextAt = now + retryDelay(item.failures), lastAt = now)
    }

    fun due(item: WaitingItem, now: Long): Boolean = item.failures < MAX_FAILURES && item.nextAt in 1..now

    /** What the person gave before what was found, oldest first. */
    fun ordered(items: List<WaitingItem>): List<WaitingItem> =
        items.sortedWith(compareBy<WaitingItem> { if (it.kind == RECEIPT) 0 else 1 }.thenBy { it.since }.thenBy { it.id })

    /** One round: a short check first, then due items in order, one at a time. A server that is away ends it without a failure. */
    suspend fun round(
        items: List<WaitingItem>,
        now: Long,
        reachable: suspend () -> Boolean,
        read: suspend (WaitingItem) -> WaitOutcome,
        onDone: suspend (WaitingItem, WaitOutcome.Done) -> Unit,
        onNoUse: suspend (WaitingItem, WaitingItem) -> Unit,
        onBegin: suspend (WaitingItem, WaitingItem) -> Unit = { _, _ -> },
        onAway: suspend (WaitingItem) -> Unit = {},
        onCancel: suspend (WaitingItem, WaitingItem) -> Unit = { _, _ -> },
    ): Round {
        val due = ordered(items.filter { due(it, now) })
        if (due.isEmpty()) return Round.EMPTY
        if (!reachable()) return Round.AWAY
        for (item in due) {
            // Counted before the work starts, so a crash or a cancelled run still counts one failure.
            val started = afterNoUse(item, now)
            onBegin(item, started)
            active += item.id
            val out = try {
                try {
                    read(item)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    WaitOutcome.NoUse
                }
            } catch (e: CancellationException) {
                active -= item.id
                // Android ending the job is no failure of the item: give the try back.
                onCancel(item, item)
                throw e
            }
            active -= item.id
            try {
                when (out) {
                    is WaitOutcome.Done -> onDone(item, out)
                    WaitOutcome.Away -> { onAway(item); return Round.AWAY }
                    WaitOutcome.NoUse -> onNoUse(item, started)
                }
            } catch (e: CancellationException) {
                onCancel(item, item)
                throw e
            }
        }
        return Round.DONE
    }

    private val runLock = Mutex()
    private val active: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** True while a round is reading the entry [id]. */
    internal fun isReading(id: Long): Boolean = id in active

    /** Undo restores an entry taken out during a read without the try that the read counted. */
    internal fun withoutCountedTry(item: WaitingItem): WaitingItem {
        if (item.id !in active || item.failures <= 0) return item
        return item.copy(failures = item.failures - 1, nextAt = if (item.lastAt > 0) item.lastAt else item.since)
    }

    private suspend fun defaultReachable(app: Context): Boolean =
        runCatching { Rh(Prefs.get(app).value).reachable() }.getOrDefault(false)

    suspend fun run(
        ctx: Context,
        now: Long = System.currentTimeMillis(),
        reachable: (suspend () -> Boolean)? = null,
        read: (suspend (WaitingItem) -> WaitOutcome)? = null,
    ): Round = runLock.withLock {
        val app = ctx.applicationContext
        val dao = ShopDesk.dao(app)
        val items = dao.allWaiting()
        val check: suspend () -> Boolean = reachable ?: { defaultReachable(app) }
        round(items, now,
            reachable = check,
            read = { item -> if (read != null) read(item) else readItem(app, item, check) },
            onBegin = { _, started -> dao.updateWaiting(started) },
            onAway = { item -> dao.updateWaiting(item) },
            onCancel = { _, old ->
                withContext(NonCancellable) {
                    val cur = dao.waiting(old.id)
                    if (cur != null && cur.key == old.key && cur.ref == old.ref) dao.updateWaiting(old)
                }
            },
            onDone = { item, out ->
                val folderOk = when (item.kind) {
                    RECEIPT -> FolderDesk.dao(app).one(item.ref)?.state == Folder.KEPT
                    MAIL -> FolderDesk.dao(app).one(item.ref)?.state == Folder.KEPT
                    else -> true
                }
                if (folderOk) out.apply { dao.dropWaiting(item.id) } else dao.dropWaiting(item.id)
            },
            onNoUse = { _, next -> dao.updateWaiting(next) },
        )
    }

    internal suspend fun readItem(ctx: Context, item: WaitingItem, reachable: suspend () -> Boolean): WaitOutcome =
        if (item.kind == MAIL) readMail(ctx, item, reachable) else readReceipt(ctx, item, reachable)

    internal suspend fun readReceipt(ctx: Context, item: WaitingItem, reachable: suspend () -> Boolean): WaitOutcome {
        val app = ctx.applicationContext
        val dao = FolderDesk.dao(app)
        val shop = ShopDesk.dao(app)
        val dropOnly = WaitOutcome.Done { drop -> drop() }
        val folder = dao.one(item.ref) ?: return dropOnly
        if (folder.state != Folder.KEPT) return dropOnly
        val page = shop.page(item.ref) ?: return dropOnly
        val paper = dao.mailsOnce(item.ref).filter { it.isPaper && it.added && it.place == FolderMail.IN }.maxByOrNull { it.at } ?: return WaitOutcome.NoUse
        if (!FolderPapers.terms(paper)) {
            val at = System.currentTimeMillis()
            dao.updateMails(dao.mailsOnce(item.ref).filter { it.id == paper.id }.map { it.copy(readAt = at) })
            return dropOnly
        }
        if (paper.text.isBlank()) {
            val read = withContext(Dispatchers.IO) { runCatching { FolderFiles.readOne(app, dao, item.ref, paper.id) }.getOrDefault(false) }
            val nowPaper = dao.mailsOnce(item.ref).firstOrNull { it.id == paper.id } ?: return WaitOutcome.NoUse
            if (nowPaper.text.isBlank() || !read) {
                // If the server went away while reading the picture, that is no failure of the receipt.
                return if (reachable()) WaitOutcome.NoUse else WaitOutcome.Away
            }
        }
        val cur = dao.mailsOnce(item.ref).firstOrNull { it.id == paper.id } ?: return WaitOutcome.NoUse
        val model = try {
            FolderDesk.work(app).model()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Unreachable) {
            return WaitOutcome.Away
        } catch (e: RhException) {
            return WaitOutcome.NoUse
        } catch (e: IOException) {
            return WaitOutcome.Away
        } catch (e: Exception) {
            return WaitOutcome.NoUse
        }
        val input = ReceiptRead.input(cur.text)
        val raw = try {
            withTimeoutOrNull(TIMEOUT_MS) { model.ask(ReceiptRead.ASK, input) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Unreachable) {
            return WaitOutcome.Away
        } catch (e: RhException) {
            return WaitOutcome.NoUse
        } catch (e: IOException) {
            return WaitOutcome.Away
        } catch (e: Exception) {
            return WaitOutcome.NoUse
        } ?: return WaitOutcome.NoUse
        val answer = ReceiptRead.decode(raw) ?: return WaitOutcome.NoUse
        val accepted = ReceiptRead.accept(cur.text, answer, item.ref, cur.id, cur.at)
        if (accepted.entries.isEmpty() && accepted.shop.isBlank()) return WaitOutcome.NoUse
        val orderNo = accepted.entries.firstOrNull { it.kind == "number" && it.label == "order" }?.value.orEmpty()
        val target = if (orderNo.isNotBlank()) shop.ordersOnce(page.parentId).firstOrNull { it.folderId != item.ref && it.number == orderNo } else null
        val done: suspend (suspend () -> Unit) -> Unit = { drop ->
            AppDb.get(app).withTransaction {
                if (shop.waiting(item.id) == null) return@withTransaction
                val fd = FolderDesk.dao(app)
                val at = System.currentTimeMillis()
                if (target != null) {
                    val papers = fd.mailsOnce(item.ref).filter { it.isPaper }
                    val fileIds = papers.map { it.file }.filter { it > 0 }.toSet()
                    fd.updateMails(papers.map { it.copy(folderId = target.folderId, readAt = it.readAt.takeIf { r -> r > 0 } ?: at) })
                    if (fileIds.isNotEmpty()) fd.updateFiles(fd.allFiles().filter { it.id in fileIds }.map { it.copy(folderId = target.folderId) })
                    fd.insertEntries(accepted.entries.map { it.copy(folderId = target.folderId) })
                    if (target.number.isBlank()) shop.setOrder(target.folderId, orderNo, target.shop, page.parentId)
                    if (target.receiptKey.isBlank()) shop.setReceiptKey(target.folderId, item.key)
                    fd.setState(item.ref, Folder.REMOVED)
                } else {
                    val papers = fd.mailsOnce(item.ref).filter { it.isPaper }
                    fd.updateMails(papers.map { it.copy(readAt = it.readAt.takeIf { r -> r > 0 } ?: at) })
                    fd.insertEntries(accepted.entries)
                    val itemName = accepted.entries.firstOrNull { it.kind == "item" }?.words.orEmpty()
                    val shown = listOf(accepted.shop.ifBlank { "Receipt" }, itemName.takeIf { it.isNotBlank() }).filterNotNull().joinToString(": ").take(120)
                    fd.setName(item.ref, shown)
                    fd.setSaid(item.ref, Folder.NONE)
                    if (orderNo.isNotBlank()) shop.setOrder(item.ref, orderNo, page.shop, page.parentId)
                }
                drop()
            }
        }
        return WaitOutcome.Done(done)
    }

    internal suspend fun readMail(ctx: Context, item: WaitingItem, reachable: suspend () -> Boolean): WaitOutcome {
        val app = ctx.applicationContext
        val loc = ShopMailKey.locator(item.key) ?: return WaitOutcome.NoUse
        val work = FolderDesk.work(app)
        val mail = try {
            work.mailAt(loc.account, loc.box, loc.uid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: MailException) {
            return if (e.fault == Fault.Offline) WaitOutcome.Away else WaitOutcome.NoUse
        } catch (e: IOException) {
            return WaitOutcome.Away
        } catch (e: Exception) {
            return WaitOutcome.NoUse
        } ?: return WaitOutcome.NoUse
        if (mail.own || mail.failed || MailText.suspicious(mail.subject, mail.text)) return WaitOutcome.Done { drop -> drop() }
        val model = try {
            work.model()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Unreachable) {
            return WaitOutcome.Away
        } catch (e: RhException) {
            return WaitOutcome.NoUse
        } catch (e: IOException) {
            return WaitOutcome.Away
        } catch (e: Exception) {
            return WaitOutcome.NoUse
        }
        val r = try {
            ShopReader.read(work, mail) { system, user ->
                withTimeoutOrNull(TIMEOUT_MS) { model.ask(system, user) } ?: throw java.util.concurrent.TimeoutException()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Unreachable) {
            return WaitOutcome.Away
        } catch (e: RhException) {
            return WaitOutcome.NoUse
        } catch (e: IOException) {
            return WaitOutcome.Away
        } catch (e: Exception) {
            return WaitOutcome.NoUse
        } ?: return WaitOutcome.NoUse
        if (r.kind == "alert") return WaitOutcome.Done { drop ->
            runCatching { ShopAlerts.look(app, r.mail, System.currentTimeMillis()) }
            AppDb.get(app).withTransaction { drop() }
        }
        return WaitOutcome.Done { drop -> ShopLook.applyReads(app, item.ref, listOf(r), System.currentTimeMillis(), waitingId = item.id, commit = drop) }
    }

    internal suspend fun enqueueMail(ctx: Context, shoppingId: Long, mail: FolderMail, now: Long): Boolean {
        val dao = ShopDesk.dao(ctx.applicationContext)
        val key = ShopMailKey.key(mail)
        if (dao.waitingByKey(key) != null) return false
        dao.insertWaiting(WaitingItem(kind = MAIL, ref = shoppingId, key = key, since = now, failures = 0, nextAt = now))
        return true
    }
}

/** The one job that reads what waits, run by the platform with a network, and rescheduled from events and the retry ladder. */
object WaitingJob {
    /** The one unique work that runs a round. KEEP leaves a running read alone. */
    private const val WORK = "shop-waiting-now"
    /** A delayed trigger that only asks for a round; replacing it never cancels a running read. */
    private const val LATER = "shop-waiting-later"
    private const val PREF = "shop_waiting"
    private val ladder = listOf(60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L, 6 * 60 * 60_000L)

    private fun net() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private fun delayed(delay: Long) = OneTimeWorkRequestBuilder<WaitingTriggerWorker>()
        .setInitialDelay(delay, TimeUnit.MILLISECONDS).setConstraints(net()).build()

    private fun kv(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun kick(ctx: Context) {
        val app = ctx.applicationContext
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<WaitingWorker>().setConstraints(net()).build())
        }
    }

    /** After a run: retries a failed item at its time, and a server that is away on its own ladder. */
    suspend fun schedule(ctx: Context, now: Long = System.currentTimeMillis(), away: Boolean = false) {
        val app = ctx.applicationContext
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
        val items = ShopDesk.dao(app).allWaiting()
        val li = items.filter { it.failures < WaitingDesk.MAX_FAILURES && it.nextAt > 0 }
        if (li.isEmpty()) {
            wm.cancelUniqueWork(LATER)
            kv(app).edit().remove("laterAt").apply()
            return
        }
        val old = if (away) kv(app).getInt("away", 0).coerceIn(0, ladder.lastIndex) else 0
        if (away) kv(app).edit().putInt("away", (old + 1).coerceAtMost(ladder.lastIndex)).apply() else kv(app).edit().putInt("away", 0).apply()
        val dueAt = li.minOf { it.nextAt }
        val delay = if (away) ladder[old] else (dueAt - now).coerceAtLeast(0L)
        val whenAt = now + delay
        val pending = kv(app).getLong("laterAt", 0)
        // An earlier or equal trigger already stands. Do not replace it, so a running read keeps its work.
        if (pending in 1..whenAt) return
        runCatching {
            wm.enqueueUniqueWork(LATER, ExistingWorkPolicy.REPLACE, delayed(delay))
            kv(app).edit().putLong("laterAt", whenAt).apply()
        }
    }

    /** Called when the app comes to the screen, the network or the server comes back, or at start. */
    suspend fun resume(ctx: Context) {
        val app = ctx.applicationContext
        runCatching { ShopReceipt.repair(app) }
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
        val items = ShopDesk.dao(app).allWaiting()
        if (items.isEmpty()) { wm.cancelUniqueWork(LATER); kv(app).edit().remove("laterAt").apply(); return }
        if (items.any { WaitingDesk.due(it, System.currentTimeMillis()) }) kick(app) else schedule(app)
    }

    suspend fun runNow(ctx: Context, now: Long, away: Boolean = false) {
        schedule(ctx, now, away)
    }
}

/** Wakes the one waiting job at its next due time. */
class WaitingTriggerWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val app = ctx.applicationContext
        app.getSharedPreferences("shop_waiting", Context.MODE_PRIVATE).edit().remove("laterAt").apply()
        WaitingJob.kick(app)
        return Result.success()
    }
}

class WaitingWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val app = ctx.applicationContext
        var now = System.currentTimeMillis()
        var away = false
        return try {
            while (true) {
                now = System.currentTimeMillis()
                val round = WaitingDesk.run(app, now)
                away = round == WaitingDesk.Round.AWAY
                if (away) break
                if (round == WaitingDesk.Round.DONE) {
                    val at = System.currentTimeMillis()
                    if (ShopDesk.dao(app).allWaiting().any { WaitingDesk.due(it, at) }) continue
                }
                break
            }
            WaitingJob.runNow(app, now, away = away)
            Result.success()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                runCatching { WaitingJob.schedule(app, System.currentTimeMillis()) }
            }
            throw e
        } catch (e: Exception) {
            WaitingJob.schedule(app, now, away = true)
            Result.retry()
        }
    }
}
