package app.caboose.surfaces

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.caboose.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow

/** Where a notification or an icon on the home screen leads inside the app. */
sealed interface Place {
    data class Chat(val id: String) : Place
    /** The page of a mail account under Tools, or of the first one when [account] is blank. */
    data class Mail(val account: String = "") : Place
    /** A new chat with this skill loaded. [name] finds a skill that was imported again under another id. */
    data class Skill(val id: String, val name: String = "") : Place
}

/** Links from notifications to the place they are about. The app takes the place from [wanted] once its screens are up. */
object Links {
    private const val ROOT = "is.roundhouse.caboose://"
    private const val CHAT = ROOT + "chat/"
    private const val MAIL = ROOT + "mail"
    private const val SKILL = ROOT + "skill/"
    private val id = Regex("[A-Za-z0-9-]{1,80}")

    val wanted = MutableStateFlow<Place?>(null)

    fun of(p: Place) = when (p) { is Place.Chat -> CHAT + p.id; is Place.Mail -> if (p.account.isBlank()) MAIL else "$MAIL/${p.account}"; is Place.Skill -> SKILL + p.id + if (p.name.isBlank()) "" else "/${p.name}" }

    fun place(uri: String?): Place? = when {
        uri == MAIL -> Place.Mail()
        uri?.startsWith("$MAIL/") == true -> uri.removePrefix("$MAIL/").takeIf { id.matches(it) }?.let { Place.Mail(it) }
        uri?.startsWith(CHAT) == true -> uri.removePrefix(CHAT).takeIf { id.matches(it) }?.let { Place.Chat(it) }
        uri?.startsWith(SKILL) == true -> uri.removePrefix(SKILL).split('/').takeIf { it.size <= 2 && it.all(id::matches) }?.let { Place.Skill(it[0], it.getOrElse(1) { "" }) }
        else -> null
    }

    /** From inside the app. [start] is an id or its start, and comes from an answer, so it can be anything. */
    fun toChat(start: String) { if (id.matches(start)) wanted.value = Place.Chat(start) }

    /** Called for every intent the app is opened with. One replayed from the recent apps list is old news. */
    fun handle(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        place(intent.data?.toString())?.let { wanted.value = it }
    }

    private fun pending(ctx: Context, code: Int, i: Intent) = PendingIntent.getActivity(ctx, code,
        i.setClass(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun view(uri: String) = Intent(Intent.ACTION_VIEW, Uri.parse(uri))

    /** The app as it was left. */
    fun app(ctx: Context, code: Int): PendingIntent = pending(ctx, code, Intent())
    fun chat(ctx: Context, code: Int, conv: String): PendingIntent = pending(ctx, code, view(of(Place.Chat(conv))))
    fun mail(ctx: Context, code: Int, account: String): PendingIntent = pending(ctx, code, view(of(Place.Mail(account))))
    fun timetable(ctx: Context, code: Int): PendingIntent = pending(ctx, code, view(ROOT + "timetable"))
}
