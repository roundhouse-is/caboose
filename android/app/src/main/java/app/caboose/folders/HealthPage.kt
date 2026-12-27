package app.caboose.folders

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.caboose.agent.ContextEngine
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

import app.caboose.agent.HtmlText
import app.caboose.agent.WebSearch
import app.caboose.net.PoliteFetch
import app.caboose.net.RhException
import app.caboose.net.Robots
import app.caboose.shop.ShopFetch
import app.caboose.shop.ShopStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.Random

/** Polite reading of a practice's own page, and the useful pure choices around it. */
object HealthPage {
    const val ROBOTS = "robots"
    const val ANSWERED = "answered"

    @Serializable
    data class Preview(
        val hit: HealthRead.PracticeHit, val page: String, val title: String,
        val wayQuote: String = "", val ways: List<String> = emptyList(), val mail: String = "", val phone: String = "",
    )

    data class Fetched(val status: Int, val body: String, val etag: String, val modified: String, val url: String, val fault: String = "")

    /** A minute between 07:00 and 09:59, kept in the practice's plan. */
    fun minuteFor(random: Random = Random()): Int = 7 * 60 + random.nextInt(180)

    fun minute(info: PracticeInfo): Int = if (info.minute in 420..599) info.minute else minuteFor()

    fun nextRun(now: LocalDateTime, minute: Int): LocalDateTime {
        val m = minute.coerceIn(420, 599)
        val at = now.toLocalDate().atTime(LocalTime.of(m / 60, m % 60))
        return if (at.isAfter(now)) at else at.plusDays(1)
    }

    /** Whether a practice page read is due on opening the folder, or at its kept daily minute. */
    fun due(info: PracticeInfo, nowMs: Long, zone: ZoneId, force: Boolean = false): Boolean {
        if (info.page.isBlank()) return false
        if (force) return true
        if (info.checked <= 0L) return true
        if (nowMs - info.checked >= 12 * 3_600_000L) return true
        val now = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDateTime()
        val last = Instant.ofEpochMilli(info.checked).atZone(zone).toLocalDateTime()
        val at = nextRun(last, minute(info))
        return !now.isBefore(at)
    }

    fun seenDay(info: PracticeInfo, zone: ZoneId): LocalDate? =
        if (info.checked <= 0L) null else Instant.ofEpochMilli(info.checked).atZone(zone).toLocalDate()

    fun faultDay(info: PracticeInfo, zone: ZoneId): LocalDate? =
        if (info.faultSince <= 0L) null else Instant.ofEpochMilli(info.faultSince).atZone(zone).toLocalDate()

    fun noticeTitle(e: FolderEntry, zone: ZoneId = ZoneId.systemDefault()): String {
        val n = HealthOrders.parseNotice(e)
        if (e.value.isNotBlank()) return e.value
        fun day(iso: String) = FolderCheck.date(iso)?.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) ?: iso
        return when (n.kind) {
            "offer" -> e.quote
            "away" -> listOf(n.doctor.ifBlank { "A doctor" }, "away", day(n.from), if (n.to.isNotBlank()) "to ${day(n.to)}" else "").filter { it.isNotBlank() }.joinToString(" ")
            "closed" -> listOf("Closed", day(n.from), if (n.to.isNotBlank()) "to ${day(n.to)}" else "").filter { it.isNotBlank() }.joinToString(" ")
            else -> e.quote
        }
    }

    fun currentNotices(entries: List<FolderEntry>, today: LocalDate): List<FolderEntry> =
        entries.filter { it.kind == "notice" && it.sure && !it.gone }.filter { e ->
            val n = HealthOrders.parseNotice(e)
            n.kind == "offer" || n.to.isBlank() || (FolderCheck.date(n.to)?.let { !it.isBefore(today) } ?: true)
        }.sortedWith(compareBy({ if (HealthOrders.parseNotice(it).kind == "offer") 1 else 0 }, { HealthOrders.parseNotice(it).from.ifBlank { "9999" } }, { it.id }))

    fun pastNotices(entries: List<FolderEntry>, today: LocalDate): List<FolderEntry> =
        entries.filter { it.kind == "notice" && it.sure && !it.gone }.filter { e ->
            val n = HealthOrders.parseNotice(e)
            n.kind != "offer" && n.to.isNotBlank() && (FolderCheck.date(n.to)?.let { it.isBefore(today) } == true)
        }

    /** The page text of a fetched site, with its title and links. */
    fun readHtml(body: String, url: String): HtmlText.Doc = HtmlText.convert(body, url, facts = true).let { it.copy(text = it.facts) }

    suspend fun fetch(url: String, info: PracticeInfo?, store: ShopStore, now: Long, conditional: Boolean): Fetched {
        val parsed = withContext(Dispatchers.IO) { runCatching { app.caboose.agent.Ssrf.check(url) }.getOrNull() }
            ?: return Fetched(0, "", "", "", url, ANSWERED)
        val (robots, path) = PoliteFetch.robotsFor(url, store, now)
        when (Robots.allows(robots.body, robots.status, path)) {
            "refused" -> return Fetched(0, "", "", "", url, ROBOTS)
            "notnow" -> return Fetched(0, "", "", "", url, ANSWERED)
        }
        val headers = LinkedHashMap<String, String>()
        if (conditional && info != null) {
            if (info.etag.isNotBlank()) headers["If-None-Match"] = info.etag
            if (info.modified.isNotBlank()) headers["If-Modified-Since"] = info.modified
        }
        val res = ShopFetch.get(parsed.toString(), headers)
        if (res.status == 304) return Fetched(304, "", res.etag, res.modified, res.url.ifBlank { parsed.toString() })
        if (res.status !in 200..299) return Fetched(res.status, "", res.etag, res.modified, res.url.ifBlank { parsed.toString() }, ANSWERED)
        return Fetched(res.status, res.body, res.etag, res.modified, res.url.ifBlank { parsed.toString() })
    }

    suspend fun preview(hit: HealthRead.PracticeHit, ask: suspend (String, String) -> String, language: String, store: ShopStore, now: Long): Preview {
        val site = hit.site.trim()
        if (site.isBlank()) throw RhException("This practice has no web page.")
        val home = fetch(site, null, store, now, conditional = false)
        if (home.fault == ROBOTS) throw RhException(HealthWords.ROBOTS_REFUSED)
        if (home.status !in 200..299) throw RhException("The practice's page could not be read.")
        val doc = readHtml(home.body, home.url)
        val links = doc.links
        val lines = links.joinToString("\n") { "${it.url}\t${it.label}" }
        val system = HealthRead.practicePage(language)
        val input = HealthRead.linksInput(lines)
        var page = HealthCheck.pageChoice(links.map { it.url }, site, ask(system, input))
        if (page.isBlank()) page = HealthCheck.pageChoice(links.map { it.url }, site, ask(system, input))
        val homeUrl = home.url.ifBlank { site }
        val chosen = if (page.isBlank()) homeUrl else page
        val chosenFetch = if (chosen == homeUrl) home else fetch(chosen, null, store, now, conditional = false)
        val chosenDoc = if (chosen == homeUrl) doc else readHtml(chosenFetch.body, chosenFetch.url.ifBlank { chosen })
        val title = chosenDoc.title.ifBlank { if (chosen == homeUrl) doc.title else "" }
        var read: HealthRead.PageResult? = null
        val text = chosenDoc.text.ifBlank { if (chosenFetch.status in 200..299) chosenFetch.body.trim() else "" }
        if (text.isNotBlank()) {
            val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            val pageSystem = HealthRead.pageRead(today.toString(), language)
            val pageInput = HealthRead.pageInput(text)
            try {
                var got = HealthCheck.page(text, ask(pageSystem, pageInput), today)
                if (got.notices.isEmpty() && got.order.ways.isEmpty() && got.order.quote.isEmpty() && got.orderMail.isEmpty() && got.phone.isEmpty()) {
                    got = HealthCheck.page(text, ask(pageSystem, pageInput), today)
                }
                read = got
            } catch (_: Exception) { }
        }
        return Preview(
            hit, chosen, title.ifBlank { runCatching { java.net.URI(chosen).host }.getOrNull().orEmpty() },
            wayQuote = read?.order?.quote.orEmpty(), ways = read?.order?.ways.orEmpty(),
            mail = read?.orderMail.orEmpty(), phone = read?.phone.orEmpty(),
        )
    }

    fun searchText(hits: List<app.caboose.agent.Builtins.Hit>): String = WebSearch.text(hits)
}


/** Schedules each due practice page at its kept minute and reads it politely when the work runs. */
object HealthPageRunner {
    const val WORK = "health-practice-page"

    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        val dao = FolderDesk.dao(app)
        ContextEngine.scope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            var earliest: Long? = null
            for (f in dao.allOnce()) {
                if (f.state != Folder.KEPT || f.kind != Folder.HEALTH) continue
                val mails = dao.mailsOnce(f.id)
                val p = FolderPapers.counted(mails, dao.entriesOnce(f.id)).firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone } ?: continue
                val info = HealthOrders.parsePractice(p)
                if (info.page.isBlank()) continue
                val at = if (info.checked > 0L) {
                    val last = Instant.ofEpochMilli(info.checked).atZone(zone).toLocalDateTime()
                    HealthPage.nextRun(last, HealthPage.minute(info)).atZone(zone).toInstant().toEpochMilli()
                } else {
                    val nowLdt = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
                    HealthPage.nextRun(nowLdt, HealthPage.minute(info)).atZone(zone).toInstant().toEpochMilli()
                }
                if (earliest == null || at < earliest) earliest = at
            }
            if (earliest == null) return@launch
            val delay = (earliest - now).coerceAtLeast(1_000L)
            val req = OneTimeWorkRequestBuilder<HealthPageWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(app).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
        }
    }

    fun dueOnOpen(ctx: Context, id: Long) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch(Dispatchers.IO) {
            val d = FolderDesk.dao(app); val mails = d.mailsOnce(id)
            val p = FolderPapers.counted(mails, d.entriesOnce(id)).firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone } ?: return@launch
            val info = HealthOrders.parsePractice(p)
            if (HealthPage.due(info, System.currentTimeMillis(), ZoneId.systemDefault())) FolderDesk.readPractice(app, id)
        }
    }
}

class HealthPageWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        FolderDesk.runPracticePages(applicationContext)
        HealthPageRunner.schedule(applicationContext)
        return Result.success()
    }
}
