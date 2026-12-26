package app.caboose.actions

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Ahead
import app.caboose.folders.AheadWatch
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.ZonedDateTime

/** Reads the one list by day, see [DayList]. It keeps nothing: the steps come from [ActionsStore] and the bookings from the folders. */
object DayDesk {
    /** What it is made of. The list itself follows from this and the time, so that it can go on without a new look at the folders. */
    data class Known(val board: ActionBoard = ActionBoard(emptyList(), 0, 0), val booked: List<Ahead.One> = emptyList(), val lost: List<Ahead.One> = emptyList(), val read: Boolean = false) {
        fun at(now: ZonedDateTime, steps: ActionBoard = board): DayList.Board = DayList.build(steps, booked, lost.filter { now.toInstant() < it.card.past }, now)
    }

    @OptIn(FlowPreview::class)
    fun flow(ctx: Context): Flow<Known> {
        val app = ctx.applicationContext
        val booked = combine(AppDb.get(app).invalidationTracker.createFlow("folders", "folder_mails", "folder_entries"), Prefs.get(app).flow.map { it.lockOn }.distinctUntilChanged()) { _, _ -> }
            .debounce(80).map { AheadWatch.day(app, now()) }.flowOn(Dispatchers.IO)
        return combine(ActionsStore.flow(app), booked) { b, (ones, lost) -> Known(b, ones, lost, true) }
    }

    suspend fun known(ctx: Context, now: ZonedDateTime = now()): Known = AheadWatch.day(ctx, now).let { (ones, lost) -> Known(ActionsStore.snapshot(ctx, now = now), ones, lost, true) }

    /** The list as Live and a chat read it: the same things in the same order. Blank when it is empty. [health] is called when something of a folder about health is in it. */
    suspend fun said(ctx: Context, now: ZonedDateTime, health: () -> Unit = {}): String {
        val board = known(ctx, now).at(now); val l = DayList.lines(board, now)
        if (l.isEmpty()) return ""
        val dao = FolderDesk.dao(ctx)
        if (board.items.any { i -> i.row?.input?.health?.isNotEmpty() == true || (i.one?.card?.folderId ?: i.row?.input?.folderId?.toLongOrNull())?.let { dao.one(it)?.kind } == Folder.HEALTH }) health()
        return "\n${DayList.ORDER}\n" + l.joinToString("\n")
    }

    /** The clock of the list, which a debug build can stop. */
    fun now(): ZonedDateTime = app.caboose.agent.TripBuild.now().atZone(java.time.ZoneId.systemDefault())
}
