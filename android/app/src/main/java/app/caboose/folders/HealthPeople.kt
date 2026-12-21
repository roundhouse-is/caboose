package app.caboose.folders

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Round 2d: People roles and away notices. Pure. */
object HealthPeople {
    @Serializable
    data class PersonInfo(val role: String = "", val phone: String = "", val place: String = "", val code: String = "", val address: String = "", val site: String = "")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    /** The fields Paste their details fills. Empty where the text has none. */
    data class Pasted(val kind: String = "", val name: String = "", val practice: String = "", val address: String = "", val phone: String = "", val site: String = "")

    const val PASTE_SYSTEM = """Read the details of one doctor or practice from the text: a page, a letter or a signature. Answer with one JSON object and nothing else: {"kind":"","name":"","practice":"","address":"","phone":"","site":""}. kind is what they are, in English, like Dentist or Family doctor. name is the doctor's name, practice the practice's name, address the street and town, phone one number, site the web address. Copy each value as the text writes it. Leave out what the text does not say."""

    /** Reads the server's answer. A value the text does not hold word for word is dropped, so nothing is made up. */
    fun pasted(text: String, answer: String): Pasted {
        val a = answer.indexOf('{'); val b = answer.lastIndexOf('}')
        if (a < 0 || b < a) return Pasted()
        val o = runCatching { Json.parseToJsonElement(answer.substring(a, b + 1)) as? kotlinx.serialization.json.JsonObject }.getOrNull() ?: return Pasted()
        fun v(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        val flatText = " " + app.caboose.notforme.NotForMe.flat(text) + " "
        fun held(k: String) = v(k).takeIf { val f = app.caboose.notforme.NotForMe.flat(it); f.isNotEmpty() && flatText.contains(" $f ") }.orEmpty()
        return Pasted(kind = v("kind"), name = held("name"), practice = held("practice"), address = held("address"), phone = held("phone"), site = held("site"))
    }

    fun parse(e: FolderEntry): PersonInfo {
        val raw = e.plan.trim()
        if (!raw.startsWith("{")) return PersonInfo()
        return runCatching { json.decodeFromString<PersonInfo>(raw) }.getOrNull() ?: PersonInfo()
    }

    fun encode(info: PersonInfo): String {
        if (info == PersonInfo()) return ""
        return json.encodeToString(info)
    }

    fun roleLabel(role: String): String = when (role.trim().lowercase()) {
        "gp" -> HealthWords.ROLE_GP
        "preferred" -> HealthWords.ROLE_PREFERRED
        "pharmacy" -> HealthWords.ROLE_PHARMACY
        else -> HealthWords.kindLabel(role)
    }

    private fun flat(s: String): String = s.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").replace(Regex("\\s+"), " ").trim()

    private fun sameName(a: String, b: String): Boolean {
        val x = flat(a); val y = flat(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return x == y || x.contains(y) || y.contains(x)
    }

    private fun dateDay(d: LocalDate, other: LocalDate): String = d.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))

    /** "Away 4 to 15 Jan" or "Away 30 Dec to 2 Jan 2027", for a preferred doctor a kept away notice names in its quote. */
    fun awayLine(person: FolderEntry, notices: List<FolderEntry>, zone: ZoneId = ZoneId.systemDefault()): String? {
        val info = parse(person)
        if (info.role.trim().lowercase() != "preferred") return null
        val name = person.value.trim()
        if (name.isEmpty()) return null
        for (n in notices) {
            if (n.kind != "notice" || n.gone || !n.sure) continue
            val ni = HealthOrders.parseNotice(n)
            if (ni.kind != "away" || ni.doctor.isBlank()) continue
            if (!sameName(name, ni.doctor)) continue
            if (!sameName(n.quote, ni.doctor)) continue
            val from = FolderCheck.date(ni.from) ?: continue
            val to = FolderCheck.date(ni.to) ?: continue
            val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
            val range = if (from.year == to.year && from.month == to.month) {
                "${from.dayOfMonth} to ${to.format(fmt)}"
            } else if (from.year == to.year) {
                "${from.format(fmt)} to ${to.format(fmt)}"
            } else {
                "${dateDay(from, to)} to ${dateDay(to, from)}"
            }
            return "Away $range, the practice's page says"
        }
        return null
    }

    fun placeLine(words: String, place: String): String {
        val p = place.trim()
        return if (p.isEmpty() || words.contains(p, ignoreCase = true)) "" else p
    }

    /** A person the person set as one of their doctors: any role but pharmacy. */
    fun isOwnDoctor(e: FolderEntry): Boolean = isPersonRow(e) && e.label != "referral" && parse(e).role.trim().let { it.isNotEmpty() && it != "pharmacy" }

    /** Your practice, then the own doctors, by identity: for leaving them out of found lists. */
    fun ownPlaces(entries: List<FolderEntry>): List<app.caboose.notforme.NotForMe.Place> = entries.mapNotNull { e ->
        when {
            e.kind == "person" && e.label == "practice" && !e.gone && e.value.isNotBlank() -> HealthOrders.parsePractice(e).let { p ->
                app.caboose.notforme.NotForMe.Place(e.value, p.address, p.site.ifBlank { p.page }, p.phone)
            }
            isOwnDoctor(e) -> parse(e).let { i -> app.caboose.notforme.NotForMe.Place(e.value, i.address, i.site, i.phone) }
            else -> null
        }
    }

    /** Your doctors in one line of the folder card: kind, name, address, phone and page of each. Null when there are none. */
    fun cardLine(entries: List<FolderEntry>): String? {
        val rows = entries.distinctBy { it.id }.mapNotNull { e ->
            when {
                e.kind == "person" && e.label == "practice" && !e.gone && e.value.isNotBlank() -> HealthOrders.parsePractice(e).let { p ->
                    listOf(HealthWords.YOUR_PRACTICE + ": " + e.value, e.words, p.address, p.phone, app.caboose.notforme.NotForMe.host(p.site.ifBlank { p.page }))
                }
                isOwnDoctor(e) -> parse(e).let { i -> listOf(roleLabel(i.role) + ": " + e.value, e.words, i.address, i.phone, app.caboose.notforme.NotForMe.host(i.site)) }
                else -> null
            }?.map { it.trim() }?.filter { it.isNotEmpty() }?.joinToString(", ")
        }
        return if (rows.isEmpty()) null else "Your doctors: " + rows.joinToString("; ")
    }

    fun isPersonRow(e: FolderEntry): Boolean = e.kind == "person" && !e.gone && e.label != "practice" && e.label != "patient"

    fun isReferral(e: FolderEntry): Boolean = e.kind == "person" && e.label == "referral" && !e.gone

    fun referralCode(e: FolderEntry): String = parse(e).code
}
