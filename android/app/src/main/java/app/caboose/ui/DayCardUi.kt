package app.caboose.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.caboose.calendar.CalendarAccess
import app.caboose.calendar.Moments
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.cards.FactRow
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderSpot
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Where a row leads, and whether that is still the same thing: a chat can come from another phone, where the numbers belong to others. */
internal object CardTargets {
    suspend fun there(ctx: Context, r: FactRow): Boolean = try {
        withContext(Dispatchers.IO) {
            val folder = r.folder.toLongOrNull(); val id = r.ref.toLongOrNull()
            if (folder != null) {
                val dao = AppDb.get(ctx).folders()
                dao.one(folder)?.let { f -> f.state != Folder.REMOVED && (r.kind == "private" || id == null || dao.entriesOnce(folder).any { e -> e.id == id && !e.gone && (r.start.isEmpty() || e.value.take(10) == r.start.take(10) || e.replacedBy != null) }) } == true
            } else if (r.kind == "event" && id != null && CalendarAccess.has(ctx))
                ctx.contentResolver.query(uri(id), arrayOf(CalendarContract.Events.TITLE), null, null, null)?.use { c -> c.moveToFirst() && Moments.flat(c.getString(0).orEmpty().ifBlank { "(no title)" }) == r.text } == true
            else false
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { false }

    private fun uri(id: Long) = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)

    /** The calendar app at the [day]. */
    fun calendar(ctx: Context, day: String): Boolean {
        val at = runCatching { LocalDate.parse(day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrElse { System.currentTimeMillis() }
        return ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build(), at)), false)
    }

    /** A folder asks for its lock itself. Nothing of what it opens comes back to the chat. */
    fun open(ctx: Context, r: FactRow): Boolean {
        val folder = r.folder.toLongOrNull(); val id = r.ref.toLongOrNull()
        if (folder != null) { Links.wanted.value = Place.Folder(folder, if (id == null) "" else FolderSpot.entry(id)); return true }
        val i = Intent(Intent.ACTION_VIEW, uri(id ?: return false))
        fun ms(s: String) = runCatching { LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
        // The time names the one day of an event that repeats.
        ms(r.start)?.let { a -> i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, a); ms(r.end)?.let { i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) } }
        return ShareFiles.start(ctx, i, false)
    }
}

/** The entries of a day or of several, with the free time between two of them. */
@Composable
internal fun DayRows(c: FactCard, acts: CardActs) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val now = rememberClock(c)
    val free = remember(c) { FactCards.free(c, now, ZoneId.systemDefault()).associateBy { it.after } }
    val there by produceState(emptySet<Int>(), c) { value = c.rows.indices.filter { CardTargets.there(ctx, c.rows[it]) }.toSet() }
    val many = c.first != c.last
    Few(c, c.rows, more = {
        // Those that the card does not have are after its last row.
        TextAction("Open the calendar", C.text) { if (!CardTargets.calendar(ctx, c.rows.last().start.take(10))) acts.say("No calendar app opened.") }
    }) { i, r ->
        if (many && (i == 0 || c.rows[i - 1].start.take(10) != r.start.take(10))) { Rule(); Text(FactCards.dayHead(r, c, now.toLocalDate()), style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp)) }
        val private = r.kind == "private"
        CardRow(FactCards.times(r), r.text, if (private && i in there) FactCards.UNLOCK else r.sub, onClick = if (i !in there) null else ({
            scope.launch { if (!CardTargets.there(ctx, r) || !CardTargets.open(ctx, r)) acts.say(FactCards.GONE) }
        }))
        free[i]?.let { f -> CardRow("", FactCards.freeWords(f), "", quiet = true, rule = false) { acts.ask(FactCards.freeChip(f, LocalDate.now())) } }
    }
}
