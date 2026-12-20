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
    data class PersonInfo(val role: String = "", val phone: String = "", val place: String = "", val code: String = "")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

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
        else -> ""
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

    fun isPersonRow(e: FolderEntry): Boolean = e.kind == "person" && !e.gone && e.label != "practice" && e.label != "patient"

    fun isReferral(e: FolderEntry): Boolean = e.kind == "person" && e.label == "referral" && !e.gone

    fun referralCode(e: FolderEntry): String = parse(e).code
}
