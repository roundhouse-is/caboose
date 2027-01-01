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
    /** The page of a folder, at one part of it when [at] is not blank. */
    data class Folder(val id: Long, val at: String = "") : Place
    /** The page of a browser task over its chat. [chat] is blank for one without a name to go by, such as a temporary one. */
    data class Page(val task: String, val chat: String = "") : Place
    data object Temporary : Place
    /** The search over the chats, ready to type in. */
    data object Search : Place
    /** The Connections list in Tools, optionally opening a sub-page (search, mem, mail_add). */
    data class Connections(val target: String = "") : Place
    /** Your shopping, at one deal when [deal] is not 0. */
    data class Shop(val deal: Long = 0) : Place
    /** The page of a parcel, or its code. */
    data class Parcel(val id: String, val code: Boolean = false) : Place
    /** The Settings screen, scrolled to [at] when not blank. */
    data class Settings(val at: String = "") : Place
    /** All folders on the Folders page. */
    data object Folders : Place
    /** All standing watches screen. */
    data object Watches : Place
    /** Detail screen for a single standing watch. */
    data class Watch(val id: Long) : Place
}

/** Links from notifications to the place they are about. The app takes the place from [wanted] once its screens are up. */
object Links {
    private const val ROOT = "is.roundhouse.caboose://"
    private const val CHAT = ROOT + "chat/"
    private const val MAIL = ROOT + "mail"
    private const val SKILL = ROOT + "skill/"
    private const val FOLDER = ROOT + "folder/"
    private const val PAGE = ROOT + "page/"
    private const val TEMPORARY = ROOT + "temporary"
    private const val SEARCH = ROOT + "search"
    private const val CONNECTIONS = ROOT + "connections"
    private const val SHOP = ROOT + "shop"
    private const val PARCEL = ROOT + "parcel/"
    private const val SETTINGS = ROOT + "settings"
    private const val FOLDERS = ROOT + "folders"
    private const val WATCHES = ROOT + "watches"
    private const val WATCH = ROOT + "watch/"
    private val id = Regex("[A-Za-z0-9-]{1,80}")

    val wanted = MutableStateFlow<Place?>(null)

    fun of(p: Place) = when (p) { is Place.Parcel -> PARCEL + p.id + if (p.code) "/code" else ""; is Place.Chat -> CHAT + p.id; is Place.Mail -> if (p.account.isBlank()) MAIL else "$MAIL/${p.account}"; is Place.Skill -> SKILL + p.id + if (p.name.isBlank()) "" else "/${p.name}"; is Place.Folder -> FOLDER + p.id + if (p.at.isBlank()) "" else "/${p.at}"; is Place.Page -> PAGE + p.task + if (p.chat.isBlank()) "" else "/${p.chat}"; Place.Temporary -> TEMPORARY; Place.Search -> SEARCH; is Place.Connections -> if (p.target.isBlank()) CONNECTIONS else "$CONNECTIONS/${p.target}"; is Place.Shop -> if (p.deal > 0) "$SHOP/deal/${p.deal}" else SHOP; is Place.Settings -> if (p.at.isBlank()) SETTINGS else "$SETTINGS/${p.at}"; Place.Folders -> FOLDERS; Place.Watches -> WATCHES; is Place.Watch -> WATCH + p.id }

    fun place(uri: String?): Place? = when {
        uri == MAIL -> Place.Mail()
        uri == TEMPORARY -> Place.Temporary
        uri == SEARCH -> Place.Search
        uri == CONNECTIONS -> Place.Connections()
        uri == SHOP -> Place.Shop()
        uri == FOLDERS -> Place.Folders
        uri == WATCHES -> Place.Watches
        uri?.startsWith(WATCH) == true -> uri.removePrefix(WATCH).toLongOrNull()?.let { Place.Watch(it) }
        uri?.startsWith("$SHOP/deal/") == true -> uri.removePrefix("$SHOP/deal/").toLongOrNull()?.let { Place.Shop(it) }
        uri?.startsWith("$CONNECTIONS/") == true -> uri.removePrefix("$CONNECTIONS/").takeIf { id.matches(it) }?.let { Place.Connections(it) }
        uri?.startsWith("$MAIL/") == true -> uri.removePrefix("$MAIL/").takeIf { id.matches(it) }?.let { Place.Mail(it) }
        uri?.startsWith(PARCEL) == true -> uri.removePrefix(PARCEL).split('/').takeIf { it.size <= 2 && it.all(id::matches) }?.let { Place.Parcel(it[0], it.getOrNull(1) == "code") }
        uri?.startsWith(CHAT) == true -> uri.removePrefix(CHAT).takeIf { id.matches(it) }?.let { Place.Chat(it) }
        uri?.startsWith(SKILL) == true -> uri.removePrefix(SKILL).split('/').takeIf { it.size <= 2 && it.all(id::matches) }?.let { Place.Skill(it[0], it.getOrElse(1) { "" }) }
        uri?.startsWith(PAGE) == true -> uri.removePrefix(PAGE).split('/').takeIf { it.size <= 2 && it.all(id::matches) }?.let { Place.Page(it[0], it.getOrElse(1) { "" }) }
        uri?.startsWith(FOLDER) == true -> uri.removePrefix(FOLDER).split('/').takeIf { it.size <= 2 }?.let { l -> l[0].toLongOrNull()?.let { n -> Place.Folder(n, l.getOrElse(1) { "" }.takeIf(id::matches).orEmpty()) } }
        else -> null
    }

    /** From inside the app. [start] is an id or its start, and comes from an answer, so it can be anything. */
    fun toChat(start: String) { if (id.matches(start)) wanted.value = Place.Chat(start) }

    /** Called for every intent the app is opened with. One replayed from the recent apps list is old news. */
    fun handle(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        place(intent.data?.toString())?.let { wanted.value = it }
    }

    /** Opens the app, at [uri] when there is one. A file picker or camera that was left open on top goes, or it would hide the place. */
    fun open(ctx: Context, uri: String? = null): Intent = (if (uri == null) Intent() else Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
        .setClass(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun pending(ctx: Context, code: Int, uri: String? = null): PendingIntent = PendingIntent.getActivity(ctx, code, open(ctx, uri), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** The app as it was left. */
    fun app(ctx: Context, code: Int): PendingIntent = pending(ctx, code)
    fun chat(ctx: Context, code: Int, conv: String): PendingIntent = pending(ctx, code, of(Place.Chat(conv)))
    fun mail(ctx: Context, code: Int, account: String): PendingIntent = pending(ctx, code, of(Place.Mail(account)))
    fun timetable(ctx: Context, code: Int): PendingIntent = pending(ctx, code, ROOT + "timetable")
}
