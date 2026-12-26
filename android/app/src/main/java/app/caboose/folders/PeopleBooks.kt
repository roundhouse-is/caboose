package app.caboose.folders

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Contacts.Entity
import android.provider.ContactsContract.Data
import app.caboose.calendar.CalendarAccess
import app.caboose.shop.GiftCalendar
import app.caboose.shop.ShopBuild
import java.time.LocalDate

/** Reads for [PeopleTake] the contact that was picked and the yearly days of the calendars. Nothing of it is kept until the person says so. */
object PeopleBooks {
    /** The picked contact. Some phones give the birthday along with it. Others give the name alone, and then the page of the person asks for the day. */
    fun contact(ctx: Context, uri: Uri, today: LocalDate): PeopleTake.Found? {
        val (id, name) = runCatching { ctx.contentResolver.query(uri, arrayOf(Contacts._ID, Contacts.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) to c.getString(1).orEmpty() else null } }.getOrNull() ?: return null
        fun day(from: Uri, id: String, args: Array<String>) = runCatching { ctx.contentResolver.query(from, arrayOf(Event.START_DATE), "$id${Data.MIMETYPE} = ? AND ${Event.TYPE} = ${Event.TYPE_BIRTHDAY}", args, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
        val date = day(Uri.withAppendedPath(uri, Entity.CONTENT_DIRECTORY), "", arrayOf(Event.CONTENT_ITEM_TYPE)) ?: day(Data.CONTENT_URI, "${Data.CONTACT_ID} = ? AND ", arrayOf("$id", Event.CONTENT_ITEM_TYPE))
        return name.takeIf { it.isNotBlank() }?.let { PeopleTake.Found(PeopleTake.name(it), PeopleTake.birth(date.orEmpty(), today)) }
    }

    /** The birthdays in the calendars of this phone, by name. The year of an event is seldom that of the birth, so it is left out. */
    suspend fun birthdays(ctx: Context): List<PeopleTake.Found> {
        val events = ShopBuild.giftEvents(ctx) ?: if (CalendarAccess.has(ctx)) GiftCalendar.events(ctx, GiftCalendar.calendars(ctx).map { it.id }.toSet()) else return emptyList()
        return events.filter { it.yearly && it.allDay }.mapNotNull { e -> PeopleTake.whose(e.title)?.let { PeopleTake.Found(it, "--" + e.day.takeLast(5)) } }.sortedBy { it.name.lowercase() }
    }
}
