package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * A folder waiting for news, with the follow-up draft ready. The Timetable row names the ask, the wait and the folder, the folder card says
 * the same, and the sheet shows the draft as the one ask. With `shots`, the screens are kept in light and dark, normal and largest text.
 */
class FollowUpUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = ctx.applicationContext as Application
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val zone = ZoneId.systemDefault()
    private val screen = mutableStateOf("timetable")
    private var id = 0L
    private var account = ""
    private var sinceDay = LocalDate.now()
    private var draftBody = ""

    @Before fun seed(): Unit = runBlocking<Unit> {
        screen.value = "timetable"
        dao.clear(); FolderDesk.busy.value = emptyMap(); FolderDesk.start.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        Prefs.get(ctx).update { it.copy(toolPerm = emptyMap(), autoMode = false) }
        val now = System.currentTimeMillis()
        val open = java.net.ServerSocket(0).use { it.localPort }
        val core = MailHub.accounts(ctx).save(MailAccount(address = "mara@post.example", imapHost = "imap.post.example", smtpHost = "127.0.0.1", smtpPort = open, secret = "invented"), "", now)
        account = core.id
        core.store.update { it.copy(read = true, send = true) }
        val today = LocalDate.now(zone)
        sinceDay = today.minusDays(5)
        val mailAt = sinceDay.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        id = dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = now - 10 * 86_400_000L, checkedAt = now, seenAt = now, said = Folder.NONE))
        val mailId = dao.insertMail(FolderMail(folderId = id, account = account, box = "all", uid = 1, messageId = "<repair@kestrel.example>",
            sender = "support@kestrel-laptops.example", senderName = "Kestrel Laptops", subject = "Your repair KL-4471902",
            at = mailAt, text = "We opened repair case KL-4471902 for your laptop.", place = FolderMail.IN, fits = "yes", readAt = mailAt + 1000, byPerson = true))
        val promise = today.minusDays(2).toString()
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "deadline", words = "Repair ready", value = promise,
            quote = "Your laptop will be ready on ${FolderState.on(LocalDate.parse(promise))}.", sourceId = mailId, source = FolderEntry.MAIL, at = mailAt)))
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        val nowAt = ZonedDateTime.now(zone)
        val remind = FolderRemind(state, FolderTold(), now, nowAt)
        val quiet = remind.open(Nudge.Kind.Silence)!!
        val facts = FolderFollow.facts(state, "Laptop repair", remind.quiet(), remind.late).hashCode()
        draftBody = "Dear Kestrel Laptops,\n\nI am still waiting for my laptop, KL-4471902. Please tell me how the repair stands.\n\nKind regards"
        val draft = FolderDraft(quiet.about, facts, mailId, "support@kestrel-laptops.example", "Re: Your repair KL-4471902", draftBody)
        dao.setTold(id, FolderTold.write(FolderTold(draft = draft)))
    }

    @After fun clean(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.busy.value = emptyMap(); FolderDesk.start.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        Prefs.get(ctx).update { it.copy(toolPerm = emptyMap(), autoMode = false) }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitText(text: String, substring: Boolean = false) =
        page.waitUntil(10_000) { page.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun label(day: LocalDate) = "${day.dayOfMonth} ${day.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)}"

    private fun show(theme: String, scale: Float, spot: String = FolderSpot.READ) {
        lateinit var vmApp: AppVm
        page.runOnIdle { vmApp = AppVm(app).withPage() }
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    when (screen.value) {
                        "timetable" -> TimetableScreen(vmApp, Win(411, 900, scale), onSettings = {}, onOpenChat = {})
                        else -> FolderPage(id, spot) {}
                    }
                }
            }
        }
    }
    private fun asked() = runBlocking { FolderRemind(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), FolderTold.of(dao.one(id)!!), System.currentTimeMillis(), ZonedDateTime.now(zone)).open(Nudge.Kind.Silence) != null }

    /** The way out stands on the card and in the menu of the row, and Undo brings the ask back. */
    private fun ends(theme: String, scale: Float, tag: String) {
        show(theme, scale, FolderSpot.QUIET)
        waitText("Ask Kestrel Laptops for news")
        page.onNodeWithContentDescription("More for Ask Kestrel Laptops for news").performClick()
        waitText("Not needed"); page.onAllNodesWithText("Done").assertCountEquals(0); shot("notneeded-menu-$tag")
        page.onNodeWithText("Not needed").performClick()
        page.waitUntil(10_000) { !asked() }
        waitText("Undo"); shot("notneeded-row-undo-$tag"); page.onNodeWithText("Undo").performClick()
        page.waitUntil(10_000) { asked() }
        page.runOnUiThread { screen.value = "folder" }
        waitText("Check the mail")
        page.onNodeWithText("Not needed").performScrollTo(); shot("notneeded-card-$tag")
        page.onNodeWithText("Not needed").performClick()
        page.waitUntil(10_000) { !asked() }
        page.waitUntil(10_000) { page.onAllNodesWithText("Check the mail").fetchSemanticsNodes().isEmpty() }
        waitText("Undo"); shot("notneeded-card-undo-$tag"); page.onNodeWithText("Undo").performClick()
        waitText("Check the mail"); assertTrue(asked())
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        show(theme, scale)
        val spoken = "Ask Kestrel Laptops for news. No news since ${label(sinceDay)} · Laptop repair. Check the mail."
        waitText("Ask Kestrel Laptops for news")
        waitText("No news since ${label(sinceDay)} · Laptop repair")
        page.onNodeWithContentDescription(spoken).assertExists()
        shot("followup-timetable-$tag")
        page.runOnUiThread { screen.value = "folder" }
        waitText("Ask Kestrel Laptops for news")
        waitText("No news since ${label(sinceDay)} · Laptop repair")
        waitText("Check the mail")
        waitText("Send it")
        waitText("FROM")
        waitText("mara@post.example")
        waitText("TO")
        waitText("support@kestrel-laptops.example")
        waitText("Dear Kestrel Laptops,", substring = true)
        page.onAllNodesWithText("Send this email?", substring = true).assertCountEquals(0)
        shot("followup-draft-$tag")
    }

    @Test fun notNeededLightNormal() = ends("light", 1f, "light-normal")
    @Test fun notNeededDarkLargest() = ends("dark", 2f, "dark-largest")
    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
