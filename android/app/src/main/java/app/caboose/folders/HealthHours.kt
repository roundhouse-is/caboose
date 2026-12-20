package app.caboose.folders

import java.util.Locale

/** Formats parsed practice hours in the app language, or labels raw words as practice text. Pure. */
object HealthHours {
    private val days = mapOf(
        "mo" to "Mon", "mon" to "Mon", "montag" to "Mon", "monday" to "Mon",
        "di" to "Tue", "die" to "Tue", "dienstag" to "Tue", "tue" to "Tue", "tuesday" to "Tue",
        "mi" to "Wed", "mit" to "Wed", "mittwoch" to "Wed", "wed" to "Wed", "wednesday" to "Wed",
        "do" to "Thu", "don" to "Thu", "donnerstag" to "Thu", "thu" to "Thu", "thursday" to "Thu",
        "fr" to "Fri", "fre" to "Fri", "freitag" to "Fri", "fri" to "Fri", "friday" to "Fri",
        "sa" to "Sat", "sam" to "Sat", "samstag" to "Sat", "sat" to "Sat", "saturday" to "Sat",
        "so" to "Sun", "son" to "Sun", "sonntag" to "Sun", "sun" to "Sun", "sunday" to "Sun",
    )

    fun display(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val segments = trimmed.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return ""
        val out = ArrayList<String>()
        for (segment in segments) {
            val at = segment.indexOfFirst { it.isDigit() }
            if (at <= 0) return "Practice hours: $trimmed"
            val left = segment.substring(0, at).trim()
            val right = segment.substring(at).trim()
            val dayParts = splitDays(left)
            if (dayParts.isEmpty() || dayParts.size > 2) return "Practice hours: $trimmed"
            val from = days[dayParts[0]] ?: return "Practice hours: $trimmed"
            val to = if (dayParts.size == 2) days[dayParts[1]] ?: return "Practice hours: $trimmed" else ""
            val timeParts = splitTimes(right)
            if (timeParts.size != 2) return "Practice hours: $trimmed"
            val open = clock(timeParts[0]) ?: return "Practice hours: $trimmed"
            val close = clock(timeParts[1]) ?: return "Practice hours: $trimmed"
            out += (if (dayParts.size == 2) "$from to $to" else from) + " $open-$close"
        }
        return out.joinToString(", ")
    }

    private fun splitDays(left: String): List<String> {
        var s = left.lowercase(Locale.ENGLISH).replace("–", "-")
        s = s.replace(Regex("\\s+(bis|to)\\s+"), "|")
        return s.split('-', '|').map { it.trim().trimEnd('.') }.filter { it.isNotEmpty() }
    }

    private fun splitTimes(right: String): List<String> {
        var s = right.lowercase(Locale.ENGLISH).replace("–", "-")
        s = s.replace(Regex("\\s*uhr\\b"), "")
        s = s.replace(Regex("\\s+(bis|to)\\s+"), "-")
        return s.split('-', '|').map { it.trim().trimEnd('.') }.filter { it.isNotEmpty() }
    }

    private fun clock(raw: String): String? {
        val t = raw.trim()
        val parts = when {
            ':' in t -> t.split(':')
            '.' in t -> t.split('.')
            else -> listOf(t)
        }
        if (parts.isEmpty() || parts.size > 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = if (parts.size == 2) parts[1].trim().toIntOrNull() ?: return null else 0
        if (h !in 0..23 || m !in 0..59) return null
        return "%d:%02d".format(Locale.ENGLISH, h, m)
    }
}
