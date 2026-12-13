package app.caboose.messages

import android.app.Notification
import android.content.Context
import android.os.Build
import android.service.notification.StatusBarNotification

/**
 * From Android 15 the system replaces the content of a notification it marks sensitive before a listener gets it: the title
 * becomes the name of the app and the text a fixed line. That happens to every message and call from a number that has no
 * contact, and to a message with a code or a long number in it. Only the app, the time and the conversation id are left.
 */
object Hidden {
    const val SINCE = 35

    /** Whether this phone does so at all. */
    val here get() = Build.VERSION.SDK_INT >= SINCE

    fun of(ctx: Context, sbn: StatusBarNotification): Boolean {
        if (!here) return false
        val x = sbn.notification.extras
        // The line the system puts in. It is not part of the SDK, so it is looked up by name, in the language of the phone.
        val line = ctx.resources.getIdentifier("redacted_notification_message", "string", "android").let { if (it == 0) "" else ctx.getString(it) }
        val app = runCatching { ctx.packageManager.run { getApplicationLabel(getApplicationInfo(sbn.packageName, 0)).toString() } }.getOrDefault("")
        return hides(x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(), x.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(), app, line)
    }

    /** With no [line] known, a title that is only the name of the app has to do. */
    fun hides(title: String, text: String, app: String, line: String) = if (line.isNotBlank()) text == line else title.isNotBlank() && title == app

    /** A number where a name should be, on a phone that hides those. */
    fun warns(name: String) = here && Names.isPhone(name)

    const val NUMBER = "Android hides who is writing or calling when the number has no name. Save the number as a contact first, then add that person."

    /** The line on the page, or null when nothing was hidden today. */
    fun today(n: Int, what: String): String? = if (n <= 0) null else
        "Android hid ${if (n == 1) "1 $what" else "$n ${what}s"} today, so Caboose could not see who ${if (n == 1) "it was" else "they were"} from."

    /** Apps post old entries again with each new one, so only one whose own time is recent is new. */
    fun fresh(whenMs: Long, now: Long) = whenMs <= 0 || now - whenMs <= 120_000
}
