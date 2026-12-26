package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.calendar.ProtonLinks
import app.caboose.calendar.RemoteCalendar
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.mail.AccountKind
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailState
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Verifies that only the tool group holding calendar reading shows calendar choices,
 * and that calendar rows show mailbox labels or providers instead of email addresses.
 */
class CalendarPageUiTest {
    @get:Rule val rule = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    @Before fun seed(): Unit = runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearServers() }
        Catalog.forget(ModelServer.FIRST)
        val server = ModelServer(ModelServer.FIRST, "https://roundhouse.invalid", "Roundhouse")
        val models = listOf(RhModel("chat", "text", "Chat", alias = false, tools = true))
        Catalog.put(ModelServer.FIRST, SavedList(models = models, state = ListState.Full), keep = false)
        Prefs.get(ctx).update {
            it.copy(
                servers = listOf(server),
                autoMode = false,
                calendarsOff = emptySet(),
                remoteCalendarsOff = emptySet(),
            ).choose(ModelJob.Chat, "chat")
        }
        val now = System.currentTimeMillis()
        val mails = MailHub.accounts(ctx)
        mails.all.toList().forEach { mails.remove(it.id) }
        ProtonLinks.of(ctx).all().forEach { ProtonLinks.of(ctx).remove(it.id) }

        val alex = mails.save(
            MailAccount(kind = AccountKind.imap_password, address = "alex@example.com", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "pw-1", provider = "Fastmail"),
            target = "", now = now,
        )
        alex.setState(MailState.Connected, now)
        alex.store.update {
            it.copy(
                caldavCalendars = listOf(
                    RemoteCalendar("work", "Work", "https://caldav.example.test/alex/work/", writable = true, account = "alex@example.com"),
                    RemoteCalendar("family", "Family", "https://caldav.example.test/alex/family/", writable = false, account = "alex@example.com"),
                ),
                calendarState = "found",
            )
        }
        val sam = mails.save(
            MailAccount(kind = AccountKind.imap_password, address = "sam@example.com", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "pw-2", provider = "Fastmail"),
            target = "", now = now,
        )
        sam.setState(MailState.Connected, now)
        sam.store.update {
            it.copy(
                caldavCalendars = listOf(
                    RemoteCalendar("work", "Work", "https://caldav.example.test/sam/work/", writable = true, account = "sam@example.com"),
                ),
                calendarState = "found",
            )
        }
        val jordan = mails.save(
            MailAccount(kind = AccountKind.imap_password, address = "jordan@gmail.com", imapHost = "imap.gmail.com", smtpHost = "smtp.gmail.com", secret = "pw-3", provider = "Gmail"),
            target = "", now = now,
        )
        jordan.setState(MailState.Connected, now)
        jordan.store.update {
            it.copy(
                caldavCalendars = listOf(
                    RemoteCalendar("shared", "Shared", "https://caldav.example.test/jordan/shared/", writable = false, account = "jordan@gmail.com"),
                ),
                calendarState = "found",
            )
        }
        ProtonLinks.of(ctx).add("Family", "https://calendar.proton.me/share/invented-link", now)
    }

    @After fun clean(): Unit = runBlocking {
        val mails = MailHub.accounts(ctx)
        mails.all.toList().forEach { mails.remove(it.id) }
        ProtonLinks.of(ctx).all().forEach { ProtonLinks.of(ctx).remove(it.id) }
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearServers() }
        Catalog.forget(ModelServer.FIRST)
    }

    private fun shot(name: String) {
        if (!shots) return
        rule.waitForIdle()
        val b = rule.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use {
            b.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun allVisibleTexts(): List<String> =
        rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("any text") { true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { node ->
                buildList {
                    node.config.getOrNull(SemanticsProperties.Text)?.forEach { add(it.text) }
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { add(it) }
                }
            }

    private fun showAndCheck(theme: String, scale: Float, tag: String) {
        lateinit var vmApp: AppVm
        rule.runOnIdle { vmApp = AppVm(app).withPage() }
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
                        ToolsScreen(app = vmApp, win = Win(411, 900, 1f), onSettings = {}, part = "may-do")
                    }
                }
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("About Caboose").fetchSemanticsNodes().isNotEmpty() }

        // About Caboose must never show Calendars or any calendar row.
        rule.onNodeWithText("About Caboose").performScrollTo().performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Look at this phone").fetchSemanticsNodes().isEmpty() &&
                rule.onAllNodesWithText("More").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("About Caboose").assertExists()
        rule.onAllNodesWithText("CALENDARS").assertCountEquals(0)
        rule.onAllNodesWithText("Work").assertCountEquals(0)
        rule.onAllNodesWithText("Shared").assertCountEquals(0)
        assertTrue("Email address appeared on About Caboose: ${allVisibleTexts().filter { '@' in it }}", allVisibleTexts().none { '@' in it })
        shot("android-about-caboose-$tag")

        // Look at this phone holds calendar_read and shows all calendars without email addresses.
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Look at this phone").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Look at this phone").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("CALENDARS").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("CALENDARS").performScrollTo()
        rule.onAllNodesWithText("Work").assertCountEquals(2)
        rule.onNodeWithText("Fastmail, alex").performScrollTo().assertExists()
        rule.onNodeWithText("Fastmail, sam").performScrollTo().assertExists()
        rule.onNodeWithText("Fastmail, alex, read only").performScrollTo().assertExists()
        rule.onNodeWithText("Gmail, read only").performScrollTo().assertExists()
        assertTrue("Email address appeared on calendar group page: ${allVisibleTexts().filter { '@' in it }}", allVisibleTexts().none { '@' in it })
        rule.onNodeWithText("CALENDARS").performScrollTo()
        shot("android-calendar-group-$tag")
    }

    @Test fun lightNormal() = showAndCheck("light", 1f, "light")
    @Test fun darkNormal() = showAndCheck("dark", 1f, "dark")
    @Test fun lightLargest() = showAndCheck("light", 2f, "light-large")
    @Test fun darkLargest() = showAndCheck("dark", 2f, "dark-large")
}
