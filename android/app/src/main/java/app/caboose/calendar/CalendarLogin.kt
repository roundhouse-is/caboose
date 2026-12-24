package app.caboose.calendar

import app.caboose.BuildConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Where the login of one mailbox may go: to its mail provider, and to the places the person [agreed] to. [mail] is the host of the mail
 * server, which has the login already. Without both nothing gets it. The shared cases are in `calendar-login.json`.
 */
data class LoginHosts(val mail: String = "", val agreed: Set<String> = emptySet()) {
    /**
     * The one question before each request with a login: may this address get it? In doubt it may not. Outside the table only the mail
     * server's own name counts: some hosters rent out names below their mail domain, and no list knows them all.
     */
    fun may(url: HttpUrl): Boolean {
        // The stand-in servers of tests. A released app has no such exception.
        if (BuildConfig.DEBUG && url.host in LOOPBACK) return true
        if (!url.isHttps) return false
        if (place(url) in agreed) return true
        // Another port can be another service of someone else.
        if (url.port != 443) return false
        val own = "https://${mail.trim()}/".toHttpUrlOrNull() ?: return false
        return url.host == own.host || PROVIDERS[own.host]?.let { under(url.host, it) } == true
    }

    companion object {
        private val LOOPBACK = setOf("127.0.0.1", "localhost")
        /** The mail servers of [app.caboose.mail.Providers] whose calendars are at another name of the same company. */
        private val PROVIDERS = mapOf(
            "imap.mail.me.com" to "icloud.com", "imap.fastmail.com" to "fastmail.com",
            "imap.mail.yahoo.com" to "yahoo.com", "mail.kagimail.com" to "kagimail.com",
        )

        private fun under(host: String, domain: String) = host == domain || host.endsWith(".$domain")

        /** What the person is asked about and agrees to: the host, with its port when that is not the usual one. */
        fun place(url: HttpUrl) = url.host + if (url.port == 443) "" else ":${url.port}"
        fun place(url: String) = url.toHttpUrlOrNull()?.let(::place).orEmpty()

        /** Google opens calendars only to its own sign-in, never to an app password: https://developers.google.com/workspace/calendar/caldav/v2/guide */
        fun google(mail: String) = mail.trim().lowercase().let { h -> listOf("gmail.com", "googlemail.com", "google.com").any { under(h, it) } }
    }
}

/** The question whether the login of a mailbox may go to [place]. [names] are calendars that were read there before, never what a server says that nobody agreed to. */
data class CalendarAsk(val place: String, val address: String, val mail: String, val names: List<String> = emptyList()) {
    // The marks show where the words of the server end, so it cannot close them itself.
    private fun few() = names.take(3).joinToString(", ") { "\"${it.replace('"', '\'')}\"" } + if (names.size > 3) " and ${names.size - 3} more" else ""
    val title get() = "Send your mail password to $place?"
    val line get() = (if (names.isEmpty()) "A calendar server answered there. " else "Your calendars are there: ${few()}. ") +
        "Your mail is at $mail, so this may be another company. To read calendars there, Caboose has to send it the password of $address." +
        if (names.isEmpty()) "" else " If you say no, they leave this list. Nothing is deleted there."
}
