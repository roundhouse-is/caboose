package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.TestKeyStore
import app.caboose.actions.ActionRow
import app.caboose.actions.ActionsStore
import app.caboose.data.AppDb
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** I have one on the step for a train that the ticket does not cover, from the store to the page and Your turn. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TicketHaveStoreTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = FolderDesk.dao(ctx)
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.parse("2027-02-09")
    private val now = ZonedDateTime.of(today, LocalTime.of(10, 0), zone)

    @Before fun clean() = runBlocking {
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        TestKeyStore.install(); dao.clear(); AppDb.get(ctx).reminders().clear()
    }
    @After fun tidy() = runBlocking { dao.clear(); AppDb.get(ctx).reminders().clear() }

    private suspend fun rows(): List<ActionRow> = ActionsStore.snapshot(ctx, AppDb.get(ctx), now, emptyList(), emptyList()).rows

    @Test fun iHaveOneEndsTheStepAndTheSentenceAndUndoBringsBothBack() = runBlocking {
        val at = 1_700_000_000_000L; val cover = "The ticket is not valid on this section."
        val id = dao.insert(Folder(name = "Trip", given = "Trip", state = Folder.KEPT, kind = Folder.TRIP, createdAt = at, checkedAt = at, seenAt = at, said = Folder.NONE))
        val paper = dao.insertMail(FolderPapers.added(id, FolderMail.SHARED, "way-out.pdf", at, "Ticket").copy(readAt = at, filesAt = at))
        val leg = Leg(Leg.TRAIN, "RE96", "", "700100200300", Spot("Nordhafen Hbf"), Spot("Tindvik"), "2027-02-09T20:47", notCovered = true, coverQuote = cover); val start = "2027-02-09T18:09"
        dao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = paper, kind = Leg.KIND, words = "Train to Tindvik", value = start, quote = cover, at = at, plan = leg.text),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = paper, kind = "step", label = CoverPart.LABEL, who = "person", words = leg.coverStep(start), quote = cover, at = at, plan = CoverPart(start, "Nordhafen Hbf", "Tindvik").text()),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = paper, kind = "step", who = "person", words = "Print the ticket", quote = cover, at = at),
        ))
        suspend fun state() = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        suspend fun line() = state().dayTrip!!.stops.single().coverLine
        val step = "Get a ticket for the 18:09 train to Tindvik"

        assertEquals(mapOf(step to "I have one", "Print the ticket" to "Done"), state().openSteps.associate { it.words to CoverPart.button(it) })
        assertEquals(mapOf(step to "I have one", "Print the ticket" to "Done"), rows().associate { it.title to it.button })
        assertEquals("This ticket does not cover the 18:09 train to Tindvik. You need another one.", line())

        val undo = ActionsStore.done(ctx, rows().first { it.title == step })
        assertNotNull(undo)
        assertEquals(listOf("Print the ticket"), state().openSteps.map { it.words })
        assertEquals("", line())

        undo!!.invoke()
        assertEquals(setOf(step, "Print the ticket"), state().openSteps.map { it.words }.toSet())
        assertEquals("This ticket does not cover the 18:09 train to Tindvik. You need another one.", line())
    }
}
