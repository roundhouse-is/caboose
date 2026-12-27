package app.caboose.folders

import android.content.Context
import app.caboose.calendar.MomentCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.time.ZonedDateTime

/**
 * The ticket of a booking for a notice. It reads only the codes that [TravelCodeStore] kept when the paper came in, and never scans a file:
 * a notice must not wait for that. Codes that are not kept give no ticket, and the notice keeps its other button.
 */
object TicketKept {
    private val json = Json { ignoreUnknownKeys = true }

    /** The id of the ticket that the next booking card shows for [card], or null. Tickets are in the folders of trips, as on their page. */
    suspend fun of(ctx: Context, card: MomentCard.Card, now: ZonedDateTime): String? = withContext(Dispatchers.IO) {
        if (card.legType !in Leg.ways) return@withContext null
        val dao = FolderDesk.dao(ctx); val f = dao.one(card.folderId)?.takeIf { it.kind == Folder.TRIP } ?: return@withContext null
        val mails = dao.mailsOnce(f.id); val state = FolderState(mails, FolderPapers.counted(mails, dao.entriesOnce(f.id)), now.zone, cancels = FolderTold.of(f).cancels)
        val codes = codes(ctx, f.id, state)
        if (codes.isEmpty()) return@withContext null
        val today = now.toLocalDate()
        // With what was said of a cancelled ticket, as on the page: its train may run, and the ticket is no good.
        val terms = AgreementTerms.of(state.given, mails, now.zone, FolderTold.of(f).cancels)
        TicketDesk.of(state, codes, state.dayTrip, state.frame(TripData.of(f.trip), f.shown, today), terms, now.toInstant(), today).on(card).firstOrNull()?.id
    }

    /** The codes that are kept of the papers in the folder [id], by the paper. */
    internal suspend fun codes(ctx: Context, id: Long, state: FolderState): Map<Long, List<DetectedCode>> {
        val papers = state.papers.filter { it.place == FolderMail.IN }.ifEmpty { return emptyMap() }
        val files = FolderDesk.dao(ctx).allFiles().filter { it.folderId == id && FolderFiles.file(ctx, it).isFile }.associateBy { it.id }
        return papers.mapNotNull { p -> files[p.file]?.let { codes(ctx, it) }?.takeIf { it.isNotEmpty() }?.let { p.id to it } }.toMap()
    }

    /** What [TravelCodeStore.scan] left for [f]. A picture that is gone would be cut out anew on the page, so its codes do not count here. */
    internal fun codes(ctx: Context, f: FolderFile): List<DetectedCode> =
        runCatching { json.decodeFromString<List<DetectedCode>>(File(File(ctx.cacheDir, "boarding-codes"), "${f.id}-${f.size}.json").readText()) }.getOrNull()
            ?.takeIf { all -> all.all { it.cropPath.isEmpty() || File(it.cropPath).isFile } }.orEmpty()
}
