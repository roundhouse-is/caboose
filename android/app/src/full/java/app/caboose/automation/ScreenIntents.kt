package app.caboose.automation

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import app.caboose.net.RhException
import java.net.URI
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Kinds of direct intent or deep-link route tried before driving an app on screen. */
enum class DirectKind(val id: String, val asks: Boolean) {
    Link("link", false),
    Maps("maps", false),
    Url("url", false),
    Dial("dial", true),
    Mail("mail", true),
    Message("message", true),
    Alarm("alarm", true),
    Timer("timer", true),
    Calendar("calendar", true),
    Share("share", true),
}

/** Validated direct-route request parsed from [ScreenCall]. */
data class DirectRequest(
    val kind: DirectKind,
    val target: String = "",
    val subject: String = "",
    val text: String = "",
    val time: String = "",
)

/** One resolvable Android activity reported by PackageManager for a direct route. */
data class ResolvedHandler(val pkg: String, val label: String, val isDefault: Boolean = false)

/**
 * Pure parsing, PackageManager handler selection, approval card construction, and intent building for direct routes.
 * Pure functions stay free of android.net.Uri and android.content.Intent so JVM unit tests run without Android stubs.
 */
object ScreenIntents {
    val routes: List<String> = DirectKind.entries.map { it.id }

    private val dangerousSchemes = setOf("file", "content", "intent", "javascript", "data", "android-app", "blob", "about")
    private val schemeRx = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):([^\\s].*)$")
    private val coordRx = Regex("^\\s*(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)\\s*$")
    private val clockRx = Regex("^(\\d{1,2}):(\\d{2})$")
    private val timerRx = Regex("^(\\d+)\\s*([smh])?$", RegexOption.IGNORE_CASE)

    fun schemeOf(raw: String): String? = schemeRx.matchEntire(raw.trim())?.groupValues?.get(1)?.lowercase()

    fun parse(c: ScreenCall): DirectRequest? {
        val rawRoute = c.route.trim().lowercase()
        val target = c.target.trim()
        val subject = c.subject.trim()
        val text = c.text.trim()
        val time = c.time.trim()
        if (rawRoute.isEmpty() && target.isEmpty()) return null

        var kind = if (rawRoute.isNotEmpty()) {
            DirectKind.entries.firstOrNull { it.id == rawRoute }
                ?: throw RhException("Unknown route. Use one of: ${routes.joinToString(", ")}.")
        } else {
            val s = schemeOf(target) ?: return null
            kindForScheme(s)
        }

        val scheme = schemeOf(target)
        if (scheme != null && scheme in dangerousSchemes) {
            throw RhException("That link scheme is not allowed.")
        }

        // Prevent bypassing approval gates by sending tel:, mailto:, or smsto: under route="link".
        if (kind == DirectKind.Link && scheme != null) {
            kind = kindForScheme(scheme)
        }

        return when (kind) {
            DirectKind.Link -> {
                if (target.isEmpty() || scheme == null) throw RhException("Give a deep link with a scheme, like myapp://open.")
                DirectRequest(kind, target, subject, text, time)
            }
            DirectKind.Url -> {
                if (target.isEmpty()) throw RhException("Give a web address in target.")
                val normalized = if (scheme == null && !target.contains(' ')) "https://$target" else target
                val u = runCatching { URI(normalized) }.getOrNull()
                val s = u?.scheme?.lowercase()
                if (s !in setOf("http", "https") || u?.host.isNullOrBlank()) {
                    throw RhException("Give a valid http or https web address in target.")
                }
                DirectRequest(kind, normalized, subject, text, time)
            }
            DirectKind.Maps -> {
                if (target.isEmpty()) throw RhException("Give a place, address, or geo URI in target.")
                DirectRequest(kind, target, subject, text, time)
            }
            DirectKind.Dial -> {
                val number = stripScheme(target, setOf("tel"))
                if (number.isEmpty() || number.none { it.isDigit() }) throw RhException("Give a phone number to dial in target.")
                DirectRequest(kind, number, subject, text, time)
            }
            DirectKind.Mail -> {
                val to = stripScheme(target, setOf("mailto")).substringBefore('?').trim()
                if (to.isEmpty()) throw RhException("Give an email recipient in target.")
                DirectRequest(kind, if (scheme == "mailto" && '?' in target) target else to, subject, text, time)
            }
            DirectKind.Message -> {
                val to = stripScheme(target, setOf("sms", "smsto", "mms", "mmsto")).substringBefore('?').trim()
                if (to.isEmpty()) throw RhException("Give a recipient for the message in target.")
                DirectRequest(kind, to, subject, text, time)
            }
            DirectKind.Alarm -> {
                val rawTime = time.ifEmpty { target }
                val (h, m) = parseClock(rawTime) ?: throw RhException("Give the alarm time in time as HH:MM.")
                DirectRequest(kind, target, subject, text.ifEmpty { subject }, "%02d:%02d".format(h, m))
            }
            DirectKind.Timer -> {
                val rawTime = time.ifEmpty { target }
                val secs = parseSeconds(rawTime) ?: throw RhException("Give a positive timer length in time, like 300 or 5m.")
                DirectRequest(kind, target, subject, text.ifEmpty { subject }, "${secs}s")
            }
            DirectKind.Calendar -> {
                if (target.isEmpty()) throw RhException("Give an event title in target.")
                if (time.isNotEmpty()) {
                    val (start, _) = parseWindow(time)
                    if (start == null) throw RhException("Give calendar time as ISO date or datetime, like 2026-12-19T14:00.")
                }
                DirectRequest(kind, target, subject, text, time)
            }
            DirectKind.Share -> {
                val body = text.ifEmpty { target }
                if (body.isEmpty()) throw RhException("Give the text to share in text.")
                DirectRequest(kind, target, subject, body, time)
            }
        }
    }

    private fun kindForScheme(scheme: String): DirectKind = when (scheme) {
        "http", "https" -> DirectKind.Url
        "geo" -> DirectKind.Maps
        "tel" -> DirectKind.Dial
        "mailto" -> DirectKind.Mail
        "sms", "smsto", "mms", "mmsto" -> DirectKind.Message
        else -> DirectKind.Link
    }

    private fun stripScheme(raw: String, names: Set<String>): String {
        val s = schemeOf(raw) ?: return raw.trim()
        return if (s in names) raw.trim().substringAfter(':').trimStart('/').trim() else raw.trim()
    }

    fun parseClock(raw: String): Pair<Int, Int>? {
        val m = clockRx.matchEntire(raw.trim()) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        return if (h in 0..23 && min in 0..59) h to min else null
    }

    fun parseSeconds(raw: String): Int? {
        val m = timerRx.matchEntire(raw.trim()) ?: return null
        val v = m.groupValues[1].toLongOrNull() ?: return null
        val mult = when (m.groupValues[2].lowercase()) {
            "h" -> 3600L
            "m" -> 60L
            else -> 1L
        }
        val total = v * mult
        return if (total in 1..86400) total.toInt() else null
    }

    fun parseWindow(raw: String): Pair<Long?, Long?> {
        val s = raw.trim()
        if (s.isEmpty()) return null to null
        val parts = s.split('/', limit = 2)
        val start = parseInstantMs(parts[0]) ?: return null to null
        val end = parts.getOrNull(1)?.let(::parseInstantMs)
        return start to end
    }

    private fun parseInstantMs(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val zone = ZoneId.systemDefault()
        return runCatching { LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli() }
            .recoverCatching { LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli() }
            .getOrNull()
    }

    /**
     * Chooses one allowed handler solely from [handlers] reported by PackageManager.
     * Excludes Caboose itself, blocked apps, and apps marked Off. When [preferredApp] names a known
     * installed app that is not in [handlers], returns null so the engine can fall back to screen control.
     */
    fun pick(
        handlers: List<ResolvedHandler>,
        preferredApp: String,
        installed: List<Pair<String, String>>,
        book: ScreenData,
        ownPkg: String,
    ): ResolvedHandler? {
        val allowed = handlers.filter { h ->
            !ScreenPolicy.blocked(h.pkg, h.label, ownPkg) && ScreenRules.rule(book, h.pkg)?.mode != AppMode.Off
        }
        if (allowed.isEmpty()) return null
        val want = preferredApp.trim()
        if (want.isNotEmpty()) {
            val matched = ScreenRules.match(allowed.map { it.pkg to it.label }, want)
            if (matched != null) return allowed.first { it.pkg == matched.first }
            // Caller named a specific installed app that cannot handle this intent: let the engine fall back to it.
            if (ScreenRules.match(installed, want) != null) return null
        }
        return allowed.firstOrNull { it.isDefault } ?: allowed.first()
    }

    fun attemptLabel(req: DirectRequest): String = when (req.kind) {
        DirectKind.Maps -> "Maps at ${cleanGeo(req.target).take(60)}"
        DirectKind.Url -> "Open ${hostOf(req.target)}"
        DirectKind.Link -> "Deep link ${req.target.take(60)}"
        DirectKind.Dial -> "Dial ${req.target.take(40)}"
        DirectKind.Mail -> "Compose mail to ${req.target.substringBefore('?').take(60)}"
        DirectKind.Message -> "Compose message to ${req.target.take(60)}"
        DirectKind.Alarm -> "Set alarm for ${req.time}"
        DirectKind.Timer -> "Set timer for ${req.time}"
        DirectKind.Calendar -> "Add event ${req.target.take(60)}"
        DirectKind.Share -> "Share text"
    }

    fun summary(req: DirectRequest, appLabel: String): String = when (req.kind) {
        DirectKind.Maps -> "Opened $appLabel at ${cleanGeo(req.target).take(80)}"
        DirectKind.Url -> "Opened $appLabel at ${hostOf(req.target)}"
        DirectKind.Link -> "Opened link in $appLabel"
        DirectKind.Dial -> "Opened $appLabel to dial ${req.target.take(40)}"
        DirectKind.Mail -> "Opened $appLabel to compose mail to ${req.target.substringBefore('?').take(60)}"
        DirectKind.Message -> "Opened $appLabel to compose message to ${req.target.take(60)}"
        DirectKind.Alarm -> "Set alarm in $appLabel for ${req.time}"
        DirectKind.Timer -> "Set timer in $appLabel for ${req.time}"
        DirectKind.Calendar -> "Opened $appLabel to add ${req.target.take(60)}"
        DirectKind.Share -> "Shared text with $appLabel"
    }

    fun acted(req: DirectRequest, appLabel: String): String = when (req.kind) {
        DirectKind.Dial -> "opened dialer in $appLabel"
        DirectKind.Mail -> "opened mail draft in $appLabel"
        DirectKind.Message -> "opened message draft in $appLabel"
        DirectKind.Alarm -> "set alarm in $appLabel"
        DirectKind.Timer -> "set timer in $appLabel"
        DirectKind.Calendar -> "opened calendar event in $appLabel"
        DirectKind.Share -> "shared text with $appLabel"
        else -> "opened $appLabel"
    }

    fun card(req: DirectRequest, handler: ResolvedHandler): ScreenCard {
        val (title, lines, note) = when (req.kind) {
            DirectKind.Dial -> Triple(
                "DIAL - NEEDS YOUR OK",
                listOf("Number: ${req.target}"),
                "This opens the phone app with this number ready to dial.",
            )
            DirectKind.Mail -> Triple(
                "COMPOSE MAIL - NEEDS YOUR OK",
                listOfNotNull(
                    "To: ${req.target.substringBefore('?')}",
                    req.subject.takeIf { it.isNotEmpty() }?.let { "Subject: ${it.take(80)}" },
                    req.text.takeIf { it.isNotEmpty() }?.let { "Body: ${it.take(120)}" },
                ),
                "This opens ${handler.label} with this email draft.",
            )
            DirectKind.Message -> Triple(
                "COMPOSE MESSAGE - NEEDS YOUR OK",
                listOfNotNull(
                    "To: ${req.target}",
                    req.text.takeIf { it.isNotEmpty() }?.let { "Message: ${it.take(120)}" },
                ),
                "This opens ${handler.label} with this message draft.",
            )
            DirectKind.Alarm -> Triple(
                "SET ALARM - NEEDS YOUR OK",
                listOfNotNull(
                    "Time: ${req.time}",
                    req.text.takeIf { it.isNotEmpty() }?.let { "Label: ${it.take(80)}" },
                ),
                "This asks ${handler.label} to set an alarm.",
            )
            DirectKind.Timer -> Triple(
                "SET TIMER - NEEDS YOUR OK",
                listOfNotNull(
                    "Length: ${req.time}",
                    req.text.takeIf { it.isNotEmpty() }?.let { "Label: ${it.take(80)}" },
                ),
                "This asks ${handler.label} to start a timer.",
            )
            DirectKind.Calendar -> Triple(
                "ADD EVENT - NEEDS YOUR OK",
                listOfNotNull(
                    "Event: ${req.target.take(80)}",
                    req.time.takeIf { it.isNotEmpty() }?.let { "When: $it" },
                    req.subject.takeIf { it.isNotEmpty() }?.let { "Where: ${it.take(80)}" },
                ),
                "This opens ${handler.label} to add this event.",
            )
            DirectKind.Share -> Triple(
                "SHARE TEXT - NEEDS YOUR OK",
                listOfNotNull(
                    req.subject.takeIf { it.isNotEmpty() }?.let { "Subject: ${it.take(80)}" },
                    "Text: ${req.text.take(120)}",
                ),
                "This shares this text with ${handler.label}.",
            )
            else -> Triple("OPEN - NEEDS YOUR OK", listOf(req.target), "This opens ${handler.label}.")
        }
        return ScreenCard(
            title = title,
            app = handler.label,
            lines = lines,
            consequence = note,
            choices = listOf(
                Choice("no", "Not now"),
                Choice("always", "Always in this app"),
                Choice("once", "Allow once", main = true),
            ),
        )
    }

    private fun cleanGeo(target: String): String {
        val t = target.trim()
        if (!t.startsWith("geo:", ignoreCase = true)) return t
        val q = t.substringAfter("?q=", "")
        if (q.isNotEmpty()) return runCatching { java.net.URLDecoder.decode(q, "UTF-8") }.getOrDefault(q)
        return t.removePrefix("geo:").removePrefix("GEO:").substringBefore('?').ifEmpty { t }
    }

    private fun hostOf(url: String): String =
        runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotBlank() } ?: url.take(60)

    /** Builds the implicit intent used to query Android's PackageManager. */
    fun probeIntent(req: DirectRequest): Intent = when (req.kind) {
        DirectKind.Link -> Intent(Intent.ACTION_VIEW, Uri.parse(req.target)).addCategory(Intent.CATEGORY_BROWSABLE)
        DirectKind.Url -> Intent(Intent.ACTION_VIEW, Uri.parse(req.target))
        DirectKind.Maps -> {
            val uri = if (req.target.startsWith("geo:", ignoreCase = true)) {
                Uri.parse(req.target)
            } else {
                val coords = coordRx.matchEntire(req.target)
                if (coords != null) {
                    val lat = coords.groupValues[1]
                    val lon = coords.groupValues[2]
                    Uri.parse("geo:$lat,$lon?q=$lat,$lon")
                } else {
                    Uri.parse("geo:0,0?q=${Uri.encode(req.target)}")
                }
            }
            Intent(Intent.ACTION_VIEW, uri)
        }
        DirectKind.Dial -> Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(req.target)}"))
        DirectKind.Mail -> {
            val uri = if (req.target.startsWith("mailto:", ignoreCase = true)) Uri.parse(req.target) else Uri.parse("mailto:${Uri.encode(req.target)}")
            Intent(Intent.ACTION_SENDTO, uri).apply {
                if (req.subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, req.subject)
                if (req.text.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, req.text)
            }
        }
        DirectKind.Message -> Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(req.target)}")).apply {
            if (req.text.isNotEmpty()) putExtra("sms_body", req.text)
        }
        DirectKind.Alarm -> {
            val (h, m) = parseClock(req.time) ?: (0 to 0)
            Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m).apply {
                if (req.text.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, req.text)
            }
        }
        DirectKind.Timer -> {
            val secs = parseSeconds(req.time) ?: 1
            Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, secs).apply {
                if (req.text.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, req.text)
            }
        }
        DirectKind.Calendar -> {
            val (start, end) = parseWindow(req.time)
            Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, req.target).apply {
                if (req.subject.isNotEmpty()) putExtra(CalendarContract.Events.EVENT_LOCATION, req.subject)
                if (req.text.isNotEmpty()) putExtra(CalendarContract.Events.DESCRIPTION, req.text)
                if (start != null) putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                if (end != null) putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            }
        }
        DirectKind.Share -> Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, req.text).apply {
            if (req.subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, req.subject)
        }
    }

    /** Targets a specific PackageManager-resolved [pkg] without showing a chooser. */
    fun buildIntent(req: DirectRequest, pkg: String): Intent = probeIntent(req).setPackage(pkg)
}
