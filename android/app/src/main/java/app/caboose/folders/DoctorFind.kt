package app.caboose.folders

import app.caboose.agent.ResearchGround
import app.caboose.place.Spot
import app.caboose.place.PlaceText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.util.Locale
import kotlin.math.roundToInt

/** Round 2d: finding a doctor, pure rules for queries, quoted facts, flags, cards, sorting and expiry. */
object DoctorFind {
    @Serializable
    data class ReviewInfo(
        val site: String = "", val stars: String = "", val of: String = "",
        val count: Int = 0, val recent: Int = 0,
    )

    @Serializable
    data class ThemeInfo(val theme: String = "", val count: Int = 0, val quote: String = "")

    @Serializable
    data class DoctorPageInfo(
        val url: String = "", val host: String = "", val kind: String = "official", val read: String = "",
        val ok: Boolean = true,
        val facts: Map<String, String> = emptyMap(),
        val lists: Map<String, List<String>> = emptyMap(),
        val quotes: Map<String, String> = emptyMap(),
        val reviews: ReviewInfo? = null,
        val themes: List<ThemeInfo> = emptyList(),
    )

    @Serializable
    data class CandidateInfo(
        val name: String = "", val kind: String = "", val practice: String = "", val address: String = "",
        val lat: Double? = null, val lon: Double? = null,
        @SerialName("origin_lat") val originLat: Double? = null,
        @SerialName("origin_lon") val originLon: Double? = null,
        val insurance: String = "",
        @SerialName("soonest_days") val soonestDays: Int? = null,
        val read: String = "",
        @SerialName("register_url") val registerUrl: String = "",
        val pages: List<DoctorPageInfo> = emptyList(),
        /** The kind key of the search that found it: gp, dentist and the others of Find a doctor. */
        val searched: String = "",
    )

    data class Flag(val title: String = "", val detail: String = "")

    data class CardRows(
        val who: String = "", val register: String = "", val distance: String = "",
        val newPatients: String = "", val insurance: String = "", val languages: String = "",
        val booking: String = "", val hours: String = "",
        val reviews: List<String> = emptyList(), val themes: List<String> = emptyList(),
        val flags: List<Flag> = emptyList(), val flagsLine: String? = null, val notKnown: String = "",
        val rowFlags: Map<String, Flag> = emptyMap(),
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    private val deKinds = mapOf(
        "gp" to "Hausarzt", "dermatologist" to "Dermatologe", "eye_doctor" to "Augenarzt", "dentist" to "Zahnarzt",
        "gynaecologist" to "Frauenarzt", "psychotherapist" to "Psychotherapeut", "cardiologist" to "Kardiologe",
        "orthopaedist" to "Orthopaedist", "ent_doctor" to "HNO-Arzt", "paediatrician" to "Kinderarzt",
    )
    private val enKinds = mapOf(
        "gp" to "GP", "dermatologist" to "dermatologist", "eye_doctor" to "eye doctor", "dentist" to "dentist",
        "gynaecologist" to "gynaecologist", "psychotherapist" to "psychotherapist", "cardiologist" to "cardiologist",
        "orthopaedist" to "orthopaedist", "ent_doctor" to "ENT doctor", "paediatrician" to "paediatrician",
    )

    fun kindWord(region: String, kind: String, custom: String): String {
        val k = kind.trim().lowercase()
        val own = custom.trim()
        if (k == "other") return own
        return if (region.trim().uppercase() == "DE") deKinds[k] ?: own.ifEmpty { kind.trim() } else enKinds[k] ?: own.ifEmpty { kind.trim() }
    }

    fun queries(region: String, kind: String, town: String, language: String, custom: String): List<String> {
        val t = town.trim()
        if (t.isEmpty()) return emptyList()
        val k = kindWord(region, kind, custom)
        if (k.isEmpty()) return emptyList()
        val lang = language.trim().ifEmpty { "English" }
        return if (region.trim().uppercase() == "DE") {
            listOf("$k $t neue Patienten", "$k $t $lang", "116117 Arztsuche $k $t")
        } else {
            listOf("$k $t new patients", "$k $t $lang")
        }
    }

    private fun objectOf(raw: String): JsonObject? {
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b < a) return null
        return runCatching { Json.parseToJsonElement(raw.substring(a, b + 1)).jsonObject }.getOrNull()
    }

    private fun str(o: JsonObject, k: String): String = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun quoted(page: String, quotes: Map<String, String>, field: String): String? {
        val q = quotes[field].orEmpty().trim()
        if (q.isEmpty() || !ResearchGround.quoteFound(page, q)) return null
        return q
    }

    fun read(page: String, answer: String, url: String, readDay: String, kind: String = "official"): DoctorPageInfo {
        val host = runCatching { java.net.URI(url).host?.lowercase()?.removePrefix("www.") }.getOrNull().orEmpty()
        val o = objectOf(answer) ?: return DoctorPageInfo(url = url, host = host, kind = kind, read = readDay)
        val quotes = (o["quotes"] as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull?.trim().orEmpty() }
        val facts = LinkedHashMap<String, String>()
        for (field in listOf("name", "kind", "practice", "address", "new_patients", "phone", "mail", "hours", "open_now", "closed", "wait")) {
            val v = str(o, field)
            if (v.isNotEmpty() && quoted(page, quotes, field) != null) facts[field] = v
        }
        val lists = LinkedHashMap<String, List<String>>()
        if (quoted(page, quotes, "insurance") != null) {
            val allowed = setOf("public", "private", "self_pay")
            val l = (o["insurance"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }
                .filter { it in allowed }.distinct()
            if (l.isNotEmpty()) lists["insurance"] = l
        }
        if (quoted(page, quotes, "languages") != null) {
            val l = (o["languages"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { it.isNotEmpty() }.distinct()
            if (l.isNotEmpty()) lists["languages"] = l
        }
        if (quoted(page, quotes, "booking") != null) {
            val allowed = setOf("online", "phone", "form", "mail")
            val l = (o["booking"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { s -> s.split(Regex("\\s+")).firstOrNull()?.lowercase() in allowed }.distinct()
            if (l.isNotEmpty()) lists["booking"] = l
        }
        val reviews = (o["reviews"] as? JsonObject)?.let { r ->
            if (quoted(page, quotes, "reviews") == null) null else {
                val site = str(r, "site"); val stars = str(r, "stars"); val of = str(r, "of")
                val count = str(r, "count").toIntOrNull() ?: 0
                val recent = str(r, "recent").toIntOrNull() ?: 0
                if (site.isNotEmpty() && count > 0) ReviewInfo(site, stars, of, count, recent) else null
            }
        }
        val allowedThemes = setOf("waiting", "phone", "time", "friendliness", "language", "booking", "treatment")
        val themes = (o["themes"] as? JsonArray).orEmpty().mapNotNull { el ->
            val t = el as? JsonObject ?: return@mapNotNull null
            val theme = str(t, "theme").lowercase()
            val count = str(t, "count").toIntOrNull() ?: return@mapNotNull null
            val quote = str(t, "quote")
            if (theme !in allowedThemes || count < 0 || quote.isEmpty() || !ResearchGround.quoteFound(page, quote)) return@mapNotNull null
            ThemeInfo(theme, count, quote)
        }
        val keptQuotes = quotes.filterKeys { it in facts.keys || it in lists.keys || it == "reviews" }
        return DoctorPageInfo(url = url, host = host, kind = kind, read = readDay, ok = true, facts = facts, lists = lists, quotes = keptQuotes, reviews = reviews, themes = themes)
    }

    fun merge(info: CandidateInfo, page: DoctorPageInfo): CandidateInfo {
        var out = info
        if (page.ok) {
            val f = page.facts
            out = out.copy(
                name = out.name.ifBlank { f["name"].orEmpty() },
                kind = out.kind.ifBlank { f["kind"].orEmpty() },
                practice = out.practice.ifBlank { f["practice"].orEmpty() },
                address = out.address.ifBlank { f["address"].orEmpty() },
                registerUrl = out.registerUrl.ifBlank { if (page.kind == "register") page.url else "" },
                read = out.read.ifBlank { page.read },
            )
            if (page.kind == "register" && page.url.isNotBlank()) out = out.copy(registerUrl = page.url)
        }
        return out.copy(pages = out.pages + page)
    }

    fun decodeCandidate(text: String): CandidateInfo {
        val t = text.trim()
        if (!t.startsWith("{")) return CandidateInfo()
        return runCatching { json.decodeFromString<CandidateInfo>(t) }.getOrNull() ?: CandidateInfo()
    }

    fun encodeCandidate(info: CandidateInfo): String = json.encodeToString(info)

    private fun priority(kind: String): Int = when (kind) { "official", "register" -> 0; "booking" -> 1; "press" -> 1; else -> 2 }

    private fun pagesFor(info: CandidateInfo, vararg kinds: String): List<DoctorPageInfo> =
        info.pages.filter { it.ok && it.kind in kinds }.sortedBy { priority(it.kind) }

    private fun fact(info: CandidateInfo, field: String, vararg kinds: String = arrayOf("official", "register", "booking", "press", "reviews", "people")): Pair<String, DoctorPageInfo>? {
        for (p in pagesFor(info, *kinds)) {
            val v = p.facts[field].orEmpty().trim()
            if (v.isNotEmpty()) return v to p
        }
        return null
    }

    private fun list(info: CandidateInfo, field: String, vararg kinds: String): List<String> {
        val out = ArrayList<String>()
        for (p in pagesFor(info, *kinds)) for (v in p.lists[field].orEmpty()) if (v.trim().isNotEmpty() && v !in out) out += v.trim()
        return out
    }

    private fun insuredValues(info: CandidateInfo): List<String> {
        val primary = list(info, "insurance", "official", "register")
        return if (primary.isNotEmpty()) primary else list(info, "insurance", "booking")
    }

    private fun cap(s: String): String = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ENGLISH) else it.toString() }

    private fun hostOf(p: DoctorPageInfo): String {
        if ('.' in p.host) return p.host
        return runCatching { java.net.URI(p.url).host?.lowercase()?.removePrefix("www.") }.getOrNull().orEmpty().ifBlank { p.host }
    }

    private val excludedFlags = setOf("Closed or moving", "Not for your insurance", "No new patients")

    /** True when the doctor cannot currently take this person for this search. */
    fun isExcluded(info: CandidateInfo): Boolean = flags(info).any { it.title in excludedFlags }

    fun flags(info: CandidateInfo): List<Flag> {
        val out = ArrayList<Flag>()
        val npYes = pagesFor(info, "official", "booking", "register").any { it.facts["new_patients"]?.trim()?.equals("yes", true) == true }
        val npNo = pagesFor(info, "official", "booking", "register").any { it.facts["new_patients"]?.trim()?.equals("no", true) == true }
        if (npNo) {
            val p = pagesFor(info, "official", "booking", "register").first { it.facts["new_patients"]?.trim()?.equals("no", true) == true }
            out += Flag("No new patients", "From ${hostOf(p)}")
        }
        val insured = insuredValues(info)
        val mine = info.insurance.trim().lowercase()
        if (insured.isNotEmpty() && mine.isNotEmpty()) {
            val ok = when (mine) {
                "public", "nhs" -> "public" in insured
                "private" -> "private" in insured
                "self_pay" -> "self_pay" in insured
                else -> true
            }
            if (!ok) {
                val p = pagesFor(info, "official", "register", "booking").firstOrNull { it.lists["insurance"].orEmpty().isNotEmpty() }
                out += Flag("Not for your insurance", p?.let { "From ${hostOf(it)}" }.orEmpty())
            }
        }
        fact(info, "closed", "official", "press")?.let { (_, p) -> out += Flag("Closed or moving", "From ${hostOf(p)}") }
        for (p in info.pages.filter { it.ok }) {
            val r = p.reviews ?: continue
            if (r.recent < 5) continue
            val practical = setOf("waiting", "phone", "time", "friendliness", "language", "booking")
            for (t in p.themes) {
                if (t.theme in practical && t.count > 0 && t.count * 3 >= r.recent) {
                    out += Flag("Many recent complaints about ${t.theme}", "${t.count} of the ${r.recent} recent reviews on ${r.site}")
                }
            }
        }
        for (field in listOf("name", "address", "kind")) {
            val vals = pagesFor(info, "official", "register", "booking", "press", "reviews", "people")
                .mapNotNull { it.facts[field]?.trim()?.
                    let { v -> v.lowercase().replace(Regex("\\s+"), " ") } }
                .filter { it.isNotEmpty() }.distinct()
            if (vals.size > 1) {
                out += Flag("Identity unclear", field)
                break
            }
        }
        if (out.none { it.title == "Identity unclear" }) {
            val publicClaim = pagesFor(info, "official").any { it.lists["insurance"].orEmpty().any { v -> v.equals("public", true) } }
            if (publicClaim && info.registerUrl.isBlank() && info.pages.none { it.kind == "register" && it.ok }) {
                out += Flag("Identity unclear", "No register entry")
            }
        }
        if (npYes && npNo) out += Flag("Sources disagree", "New patients")
        return out.distinctBy { it.title }
    }

    private fun formatDistance(m: Double): String =
        if (m >= 1000) "%.1f km in a straight line".format(Locale.ENGLISH, m / 1000.0)
        else "${(m / 10).roundToInt() * 10} m in a straight line"

    private fun insuranceWords(vals: List<String>): String {
        val order = listOf("public", "private", "self_pay")
        val words = vals.map { it.lowercase() }.distinct().sortedBy { order.indexOf(it).let { i -> if (i < 0) 99 else i } }
            .map { when (it) { "public" -> "public"; "private" -> "private"; "self_pay" -> "self-pay"; else -> it } }
        return when (words.size) {
            0 -> ""
            1 -> cap(words[0])
            2 -> cap("${words[0]} and ${words[1]}")
            else -> cap(words.dropLast(1).joinToString(", ") + " and " + words.last())
        }
    }

    fun card(info: CandidateInfo, origin: Spot? = null): CardRows {
        val who = listOf(info.name, info.kind, info.practice, info.address).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
        val register = if (info.registerUrl.isNotBlank() || info.pages.any { it.kind == "register" && it.ok }) HealthWords.IN_REGISTER else ""
        val base = origin ?: if (info.originLat != null && info.originLon != null) Spot(info.originLat, info.originLon) else null
        val distance = if (base != null && info.lat != null && info.lon != null) {
            formatDistance(PlaceText.distance(base, Spot(info.lat, info.lon)))
        } else {
            HealthWords.DISTANCE_UNKNOWN
        }
        val newPatients = when (val np = fact(info, "new_patients", "official", "register", "booking")) {
            null -> HealthWords.NEW_PATIENTS_UNKNOWN
            else -> when (np.first.trim().lowercase()) {
                "yes" -> HealthWords.TAKES_NEW
                "no" -> HealthWords.NO_NEW
                else -> np.first
            }
        }
        val ins = insuranceWords(insuredValues(info))
        val insurance = if (ins.isEmpty()) HealthWords.NOT_STATED else ins
        val langs = list(info, "languages", "official", "register", "booking")
        val languages = if (langs.isEmpty()) HealthWords.NOT_STATED else langs.joinToString(", ")
        val hoursFact = fact(info, "hours", "official", "register", "booking")?.first.orEmpty().trim()
        val closedFact = fact(info, "closed", "official", "press")?.first.orEmpty().trim()
        val hours = when {
            closedFact.isNotEmpty() -> "Closed $closedFact"
            hoursFact.isNotEmpty() -> HealthHours.display(hoursFact)
            else -> HealthWords.HOURS_NOT_FOUND
        }
        val ways = list(info, "booking", "official", "register", "booking")
        val phoneFact = fact(info, "phone", "official", "register", "booking")?.first.orEmpty().trim()
        val booking = if (ways.isNotEmpty()) {
            ways.map { raw ->
                val l = raw.trim(); val w = l.substringBefore(' ').lowercase()
                when (w) {
                    "online" -> HealthWords.BOOK_ONLINE.lowercase(Locale.ENGLISH)
                    "form" -> HealthWords.BOOK_FORM.lowercase(Locale.ENGLISH)
                    "mail" -> HealthWords.BOOK_MAIL.lowercase(Locale.ENGLISH)
                    "phone" -> "phone"
                    else -> l
                }
            }.joinToString(", ").replaceFirstChar { it.titlecase(Locale.ENGLISH) }
        } else if (phoneFact.isNotEmpty()) "Phone: $phoneFact" else HealthWords.NOT_STATED
        val reviewLines = ArrayList<String>()
        val themeLines = ArrayList<String>()
        for (p in info.pages.filter { it.ok }) {
            val r = p.reviews
            if (r != null) {
                reviewLines += "${r.stars} of ${r.of} from ${r.count} reviews on ${r.site}, ${r.recent} in the last 12 months"
                for (t in p.themes) if (t.count > 0) themeLines += "${cap(t.theme)}: ${t.count} of the ${r.recent} recent reviews"
            }
        }
        val reviews = if (reviewLines.isEmpty()) listOf(HealthWords.NO_REVIEWS) else reviewLines
        val allFlags = flags(info)
        val rowValues = listOf(
            "new_patients" to newPatients,
            "insurance" to insurance,
            "languages" to languages,
            "booking" to booking,
            "hours" to hours,
        )
        val rowFlags = LinkedHashMap<String, Flag>()
        val remainingFlags = ArrayList<Flag>()
        for (f in allFlags) {
            val hit = rowValues.firstOrNull { (k, v) -> k !in rowFlags && f.title.equals(v, ignoreCase = true) }
            if (hit != null) rowFlags[hit.first] = f else remainingFlags += f
        }
        val pagesRead = info.pages.count { it.ok }
        val flagsLine = if (allFlags.isEmpty()) {
            if (pagesRead == 1) "Nothing found against it in 1 page read" else "Nothing found against it in $pagesRead pages read"
        } else null
        return CardRows(who = who, register = register, distance = distance, newPatients = newPatients, insurance = insurance,
            languages = languages, booking = booking, hours = hours, reviews = reviews, themes = themeLines,
            flags = remainingFlags, flagsLine = flagsLine, notKnown = "", rowFlags = rowFlags)
    }

    private fun distanceTo(info: CandidateInfo, origin: Spot?): Double? {
        val base = origin ?: if (info.originLat != null && info.originLon != null) Spot(info.originLat, info.originLon) else null
        return if (base != null && info.lat != null && info.lon != null) PlaceText.distance(base, Spot(info.lat, info.lon)) else null
    }

    fun sortNearest(list: List<CandidateInfo>, origin: Spot?): List<CandidateInfo> =
        list.withIndex().sortedWith(compareBy({ isExcluded(it.value) }, { distanceTo(it.value, origin) ?: Double.MAX_VALUE }, { it.index })).map { it.value }

    fun sortSoonest(list: List<CandidateInfo>): List<CandidateInfo> =
        list.withIndex().sortedWith(compareBy({ isExcluded(it.value) }, { it.value.soonestDays ?: Int.MAX_VALUE }, { it.index })).map { it.value }

    fun expired(at: Long, now: Long, kept: Boolean): Boolean = !kept && now - at > 30L * 86_400_000L

    /** The found list as shown: own doctors and places not for the person left out, sorted, then folded. [hidden] are the places the list hid. */
    data class Shown<T>(val rows: List<T>, val fold: app.caboose.notforme.NotForMe.Fold, val hidden: List<app.caboose.notforme.NotForMe.Place>)

    fun <T> arrange(
        items: List<T>, info: (T) -> CandidateInfo, notForMe: List<app.caboose.notforme.NotForMe.Place>, own: List<app.caboose.notforme.NotForMe.Place>,
        origin: Spot?, soonest: Boolean, radiusKm: Double = app.caboose.notforme.NotForMe.RADIUS_KM,
    ): Shown<T> {
        val hidden = ArrayList<app.caboose.notforme.NotForMe.Place>()
        val left = items.filter { t ->
            val p = place(info(t))
            if (app.caboose.notforme.NotForMe.find(p, own) != null) return@filter false
            val n = app.caboose.notforme.NotForMe.find(p, notForMe)
            if (n != null) { if (n !in hidden) hidden += n; false } else true
        }
        val infos = left.map(info)
        val order = if (soonest) sortSoonest(infos) else sortNearest(infos, origin)
        val used = BooleanArray(left.size)
        val rows = order.map { o -> val i = infos.indices.first { !used[it] && infos[it] === o }; used[i] = true; left[i] }
        return Shown(rows, app.caboose.notforme.NotForMe.fold(rows.map { km(info(it), origin) }, radiusKm), hidden)
    }

    /** The doctor by identity, for Not for me and for matching Your doctors. */
    fun place(info: CandidateInfo): app.caboose.notforme.NotForMe.Place {
        val site = pagesFor(info, "official").firstOrNull()?.let { hostOf(it) }.orEmpty()
        return app.caboose.notforme.NotForMe.Place(info.name.trim().ifBlank { info.practice.trim() }, info.address.trim(), site, phone(info))
    }

    /** The official page of the doctor, for Your doctors. */
    fun site(info: CandidateInfo): String = pagesFor(info, "official").firstOrNull()?.url.orEmpty()

    /** Kilometres from where the search was made, null when not known. */
    fun km(info: CandidateInfo, origin: Spot? = null): Double? = distanceTo(info, origin)?.let { it / 1000.0 }

    /** A folded row: the name, one line of distance and known facts, and the first red flag. */
    data class Folded(val name: String, val line: String, val flag: String)

    fun folded(info: CandidateInfo, origin: Spot? = null): Folded {
        val m = distanceTo(info, origin)
        val facts = ArrayList<String>()
        when (fact(info, "new_patients", "official", "register", "booking")?.first?.trim()?.lowercase()) {
            "yes" -> facts += HealthWords.TAKES_NEW
            "no" -> facts += HealthWords.NO_NEW
        }
        openNow(info).takeIf { it.isNotBlank() }?.let { facts += cap(it) }
        info.soonestDays?.let { facts += HealthWords.soonestIn(it) }
        val flag = flags(info).firstOrNull()?.title.orEmpty()
        val name = info.name.trim().ifBlank { info.practice.trim() }
        return Folded(name, app.caboose.notforme.NotForMe.foldedLine(m?.let { app.caboose.notforme.NotForMe.km(it) }.orEmpty(), facts, flag), flag)
    }

    /** The words of the fields an opened doctor has no fact for, in the card's order. */
    fun missing(info: CandidateInfo, rows: CardRows): List<String> = buildList {
        if (rows.newPatients == HealthWords.NEW_PATIENTS_UNKNOWN) add("new patients")
        if (rows.insurance == HealthWords.NOT_STATED) add("insurance")
        if (rows.languages == HealthWords.NOT_STATED) add("languages")
        if (rows.booking == HealthWords.NOT_STATED) add("how to book")
        if (rows.hours == HealthWords.HOURS_NOT_FOUND && openNow(info).isBlank()) add("hours")
    }

    /** The quiet line under an opened doctor's facts. */
    fun notFound(info: CandidateInfo, rows: CardRows): String = app.caboose.notforme.NotForMe.notFoundLine(
        missing(info, rows), info.pages.count { it.ok }, rows.flags.isNotEmpty() || rows.rowFlags.isNotEmpty(),
        runCatching { java.time.LocalDate.parse(info.read) }.getOrNull(),
    )

    /** The opened doctor's kind line: "Family doctor, in the 116117 register". */
    fun kindLine(info: CandidateInfo, rows: CardRows): String {
        val kind = info.kind.trim().ifBlank { HealthWords.kindLabel(info.searched) }
        val reg = if (rows.register.isNotBlank()) "in the 116117 register" else ""
        return listOf(cap(kind), reg).filter { it.isNotEmpty() }.joinToString(", ")
    }

    fun phone(info: CandidateInfo): String = fact(info, "phone", "official", "register", "booking")?.first.orEmpty().trim()

    fun mail(info: CandidateInfo): String = fact(info, "mail", "official", "register", "booking")?.first.orEmpty().trim()

    fun hours(info: CandidateInfo): String = HealthHours.display(fact(info, "hours", "official", "register", "booking")?.first.orEmpty().trim())

    fun openNow(info: CandidateInfo): String = fact(info, "open_now", "official", "register", "booking")?.first.orEmpty().trim()

    fun bookingEntries(info: CandidateInfo): List<String> = list(info, "booking", "official", "register", "booking")

    fun bookingUrl(info: CandidateInfo, way: String): String? {
        val prefix = way.trim().lowercase()
        val raw = bookingEntries(info).firstOrNull { it.trim().split(Regex("\\s+")).firstOrNull()?.lowercase() == prefix } ?: return null
        val url = raw.trim().substringAfter(' ', "").trim()
        return url.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    fun bookingWays(info: CandidateInfo): List<String> {
        val found = bookingEntries(info).mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull()?.lowercase() }.toSet()
        return listOf("online", "phone", "form", "mail").filter { it in found }
    }
}
