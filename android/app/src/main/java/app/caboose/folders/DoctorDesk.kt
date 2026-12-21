package app.caboose.folders

import android.content.Context
import app.caboose.agent.Builtins
import app.caboose.agent.Ssrf
import app.caboose.agent.ContextEngine
import app.caboose.agent.WebSearch
import app.caboose.data.AppDb
import app.caboose.net.PoliteFetch
import app.caboose.net.Robots
import app.caboose.place.Position
import app.caboose.place.Spot
import app.caboose.shop.DbShopStore
import app.caboose.shop.ShopFetch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** Runs a Find a doctor search for a health folder and leaves one candidate card per doctor it could check. */
object DoctorDesk {
    data class Spec(
        val kind: String = "", val custom: String = "", val town: String = "",
        val region: String = "DE", val insurance: String = "", val languages: List<String> = emptyList(),
        val depth: Int = 6, val language: String = "English", val nearHere: Boolean = false,
    )

    data class Status(
        val running: Boolean = false, val done: Int = 0, val total: Int = 0, val line: String = "",
        val fault: String = "", val noResults: String = "", val spec: Spec? = null,
    )

    data class Outcome(
        val cards: List<DoctorFind.CandidateInfo> = emptyList(),
        val fault: String = "", val noResults: String = "",
    )

    val states = MutableStateFlow<Map<Long, Status>>(emptyMap())
    private val jobs = ConcurrentHashMap<Long, Job>()
    fun state(id: Long): Status? = states.value[id]
    fun clear(id: Long) { jobs.remove(id)?.cancel(); states.update { it - id } }

    fun stop(id: Long) {
        jobs.remove(id)?.cancel()
        states.update { map -> map + (id to Status(running = false, spec = map[id]?.spec)) }
    }

    fun find(ctx: Context, id: Long, spec: Spec, origin: Spot? = null) {
        val app = ctx.applicationContext
        jobs.remove(id)?.cancel()
        states.update { it + (id to Status(running = true, line = "${HealthWords.FINDING_DOCTORS}...", spec = spec)) }
        val job = ContextEngine.scope.launch(Dispatchers.IO) {
            try {
                run(app, id, spec, origin, { s -> states.update { it + (id to s) } }, store = true)
            } catch (e: CancellationException) {
                states.update { it + (id to Status(running = false, spec = spec)) }; throw e
            } catch (e: Exception) {
                states.update { it + (id to Status(fault = e.message.orEmpty().ifBlank { HealthWords.FINDING_DOCTORS }, spec = spec)) }
            }
        }
        jobs[id] = job
        job.invokeOnCompletion { jobs.remove(id, job) }
    }

    suspend fun search(ctx: Context, spec: Spec, origin: Spot? = null, report: (Status) -> Unit = {}): Outcome =
        run(ctx.applicationContext, 0L, spec, origin, report, store = false)

    private suspend fun run(ctx: Context, id: Long, spec: Spec, originIn: Spot?, report: (Status) -> Unit, store: Boolean = true): Outcome {
        val w = FolderDesk.work(ctx)
        val today = LocalDate.now()
        val now = System.currentTimeMillis()
        if (store && spec.insurance.isNotBlank()) w.savePracticeInsurance(id, spec.insurance)
        var origin = originIn
        var town = spec.town.trim()
        if (town.isEmpty() && spec.nearHere) {
            origin = origin ?: Position.last(ctx, false)?.spot
            if (origin != null) town = withContext(Dispatchers.IO) { runCatching { Position.place(ctx, origin!!)?.area?.substringBefore(",")?.trim().orEmpty() }.getOrDefault("") }
        }
        if (origin == null && town.isNotEmpty()) origin = withContext(Dispatchers.IO) { runCatching { Position.coords(ctx, town) }.getOrNull() }
        val qlang = spec.language
        val custom = spec.custom.trim()
        val kindWord = DoctorFind.kindWord(spec.region, spec.kind, custom)
        val queries = DoctorFind.queries(spec.region, spec.kind, town, qlang, custom)
        val registerQuery = if (spec.region.uppercase() == "DE") queries.lastOrNull() else null
        val hits = ArrayList<Pair<Builtins.Hit, String>>()
        for (q in queries) {
            val got = try { WebSearch.hits(q, qlang) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            val sourceKind = if (q == registerQuery) "register" else "official"
            for (h in got) if (hits.none { it.first.url == h.url }) hits += h to sourceKind
            if (hits.size >= spec.depth * 2) break
        }
        if (hits.isEmpty()) {
            val none = HealthWords.noDoctors(plural(kindWord), spec.insurance)
            report(Status(running = false, spec = spec, noResults = none))
            return Outcome(noResults = none)
        }
        val m = w.model()
        val notForMe = app.caboose.notforme.NotSuggestedStore.list(ctx)
        val shopStore = DbShopStore(AppDb.get(ctx).shop())
        val cards = ArrayList<DoctorFind.CandidateInfo>()
        val seenNames = HashSet<String>()
        val total = minOf(hits.size, spec.depth * 2)
        for ((i, pair) in hits.withIndex()) {
            if (cards.size >= spec.depth) break
            val (hit, sourceKind) = pair
            // A place the person said is not for them is not read again.
            if (notForMe.any { app.caboose.notforme.NotForMe.hitIs(hit.title, hit.url, hit.snippet, it) }) continue
            val host = runCatching { URI(hit.url).host.lowercase().removePrefix("www.") }.getOrNull().orEmpty()
            report(Status(running = true, done = i + 1, total = total, line = "Reading $host...", spec = spec))
            val url = runCatching { Ssrf.check(hit.url).toString() }.getOrNull() ?: continue
            val (robots, path) = PoliteFetch.robotsFor(url, shopStore, now)
            if (Robots.allows(robots.body, robots.status, path) != "allowed") continue
            val res = try { ShopFetch.get(url) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            if (res.status !in 200..299) continue
            val base = res.url.ifBlank { url }
            val doc = HealthPage.readHtml(res.body, base)
            val text = doc.text.ifBlank { res.body }.take(12_000)
            if (text.isBlank()) continue
            val answer = try { m.ask(HealthRead.doctorFacts(kindWord, qlang), HealthRead.doctorInput(kindWord, text)) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val page = DoctorFind.read(text, answer, base, today.toString(), sourceKind)
            if (page.facts["name"].orEmpty().isBlank() && page.facts["practice"].orEmpty().isBlank()) continue
            val key = page.facts["name"].orEmpty().trim().lowercase().ifBlank { host }
            if (!seenNames.add(key)) continue
            var info = DoctorFind.merge(DoctorFind.CandidateInfo(insurance = spec.insurance, originLat = origin?.lat, originLon = origin?.lon, searched = spec.kind), page)
            if (app.caboose.notforme.NotForMe.find(DoctorFind.place(info), notForMe) != null) continue
            val addr = info.address.trim()
            if (addr.isNotEmpty()) {
                val spot = withContext(Dispatchers.IO) { runCatching { Position.coords(ctx, addr) }.getOrNull() }
                if (spot != null) info = info.copy(lat = spot.lat, lon = spot.lon)
            }
            cards += info
        }
        if (store) {
            for (info in cards) w.addCandidate(id, info, now)
            w.sweepCandidates(id, now)
        }
        if (cards.isEmpty()) {
            val none = HealthWords.noDoctors(plural(kindWord), spec.insurance)
            report(Status(running = false, spec = spec, noResults = none))
            return Outcome(noResults = none)
        }
        report(Status(running = false, done = cards.size, total = cards.size, spec = spec))
        return Outcome(cards = cards)
    }

    private fun plural(kind: String): String {
        val k = kind.trim()
        if (k.isEmpty()) return "doctors"
        return if (k.endsWith("s", true)) k else "${k}s"
    }
}
