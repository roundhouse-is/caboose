package app.caboose.folders

import app.caboose.ui.FolderWords
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** Which days a folder tells as to come, and which as over. A repair with a promise of November and a pickup in December. */
class FolderDaysTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.parse("2026-12-16")
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private fun mail(id: Long, at: String, text: String) = FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id, sender = "help@tern-repairs.example", senderName = "Tern Repairs",
        subject = "Your repair TR-5521", at = ms(at), text = text, place = FolderMail.IN, readAt = ms(at))
    private fun step(id: Long, m: FolderMail, words: String, who: String) = FolderEntry(id = id, folderId = 1, kind = "step", words = words, who = who, quote = words, sourceId = m.id, at = m.at)

    private val first = mail(1, "2026-11-20T09:00:00+01:00", "We will call you by 26 November. The courier contacts you.")
    private val second = mail(2, "2026-12-15T09:00:00+01:00", "The courier collects the laptop on 17 December. Back up your files. Take out the passwords. Pack the charger.")
    private fun promise(day: String) = FolderEntry(id = 1, folderId = 1, kind = "deadline", words = "They call you", value = day, quote = "We will call you by 26 November.", sourceId = 1, at = first.at)
    private val courier = step(2, first, "The courier contacts you", "them")
    private val pickup = FolderEntry(id = 3, folderId = 1, kind = "appointment", words = "The courier collects the laptop", value = "2026-12-17", quote = "The courier collects the laptop on 17 December.", sourceId = 2, at = second.at)
    private val asked = listOf(step(4, second, "Back up your files", "person"), step(5, second, "Take out the passwords", "person"), step(6, second, "Pack the charger", "person"))
    private val did = ms("2026-12-16T10:00:00+01:00").let { at -> FolderEntry(id = 7, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did("Back up your files"), quote = "Done", source = FolderEntry.SAID, sourceId = -at, at = at, fix = FolderEntry.MINE, fixedAt = at) }

    private val dids = asked.mapIndexed { i, a -> did.copy(id = 7L + i, words = FolderState.did(a.words)) }
    private fun state(promised: String = "2026-11-26", done: Boolean = true): FolderState {
        val mails = listOf(first, second)
        return FolderState(mails, FolderState.settle(listOf(promise(promised), courier, pickup) + asked + if (done) dids else emptyList(), mails, zone), zone)
    }

    @Test fun aPromiseThatWasOverWhenThePersonDidTheirPartIsNoDayToWaitFor() {
        val n = state().next!!
        assertEquals("You did your part. Wait for Tern Repairs", n.words); assertFalse(n.yours)
        assertNull("26 November was over when they did their part on 16 December", n.by)
        assertFalse("the app's own words leave the old promise out", "26 November" in state().own())
    }

    @Test fun aPromiseStillAheadWhenThePersonActedStays() {
        assertEquals(LocalDate.parse("2026-12-20"), state(promised = "2026-12-20").next!!.by)
        assertTrue(state(promised = "2026-12-20").own().endsWith("They call you: Sunday 20 December 2026."))
    }

    @Test fun theFactsSayTodayAndMarkWhatIsOver() {
        val f = state().facts("Laptop repair", today)
        assertTrue(f, f.startsWith("Today: Wednesday 16 December 2026\n"))
        assertTrue(f, "They call you: Thursday 26 November 2026 (over)" in f)
        assertTrue(f, "The courier collects the laptop: Thursday 17 December 2026\n" in f)
        assertFalse("no turn words of the page that the model could take as what was done", "did your part" in f)
        assertFalse(f, "by Thursday 26 November" in f)
    }

    @Test fun aDayThatWentBySinceTheLastLookIsSeen() {
        val s = state()
        assertTrue(s.passed(LocalDate.parse("2026-12-16"), LocalDate.parse("2026-12-18")))
        assertFalse(s.passed(LocalDate.parse("2026-12-18"), LocalDate.parse("2026-12-19")))
        assertFalse("the same day", s.passed(today, today))
    }

    @Test fun aNewStepOfTheOtherSideIsNoNewVersionOfAnOldOne() {
        val s = state(done = false)
        assertTrue("a step of the other side never takes the place of the person's", s.timeline.first { it.id == courier.id }.current)
        asked.forEach { assertNull("${it.words} took the place of nothing, it is not the same task", s.before(s.timeline.first { e -> e.id == it.id })) }
    }

    @Test fun aStepToldAnewShowsWhatItWasBefore() {
        val again = step(8, second, "The courier calls you first", "them")
        val mails = listOf(first, second); val s = FolderState(mails, FolderState.settle(listOf(courier, again), mails, zone), zone)
        assertEquals(courier.words, s.before(s.timeline.first { it.id == again.id })?.words)
    }

    @Test fun aRowSaysWhereItsDayComesFrom() {
        val now = ms("2026-12-16T12:00:00+01:00")
        assertTrue(FolderWords.came(pickup, paper = false, now = now).matches(Regex("Mail of 1[45] Dec")))
        assertTrue(FolderWords.came(pickup, paper = true, now = now).matches(Regex("Paper added 1[45] Dec")))
        assertTrue(FolderWords.came(did, paper = false, now = now).startsWith("Said on "))
        assertTrue(FolderWords.came(pickup.copy(source = FolderEntry.LETTER), paper = false, now = now).startsWith("Letter of "))
    }
}
