package app.caboose.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.calendar.CalendarSeed
import app.caboose.mail.Fault
import app.caboose.mail.Faults
import app.caboose.mail.MailAccount
import app.caboose.mail.MailAuthStore
import app.caboose.mail.MailHub
import app.caboose.mail.MailState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The page of a mailbox that was refused, once and for good, and of one whose saved password does not open any more. All data is invented. */
class MailRefusedShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private var vm by mutableStateOf<AppVm?>(null)
    private var look by mutableStateOf(Triple("light", 1f, 0))
    private var replace = 0

    private val system = Faults.online
    @Before @After fun clean() { Faults.online = system; CalendarSeed.active = false; MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) } }

    // Nothing listens there, so a try ends at once: the phone has a network, and the mail server does not answer.
    private fun box() = MailHub.accounts(ctx).save(MailAccount(address = "mara@post.example", imapHost = "127.0.0.1", imapPort = 1, smtpHost = "127.0.0.1", secret = "s", provider = "Fastmail"), "", System.currentTimeMillis())
        .also { c -> c.store.update { it.copy(calendarState = "none", caldavCalendars = listOf(app.caboose.calendar.RemoteCalendar("c", "Home", "https://dav.post.example/c/"))) } }
    private fun count(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().size
    private fun spoken(s: String) = page.onAllNodesWithContentDescription(s, substring = true).fetchSemanticsNodes().size

    private fun show(id: String) {
        page.runOnUiThread { vm = AppVm(ctx.applicationContext as Application).withPage() }
        page.setContent {
            val (theme, scale, n) = look
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) { key(n) { vm?.let { MailDetailScreen(it, id, onBack = {}, onSignIn = { replace++ }) } } }
            }
        }
    }

    private fun shots(name: String) {
        for (theme in listOf("light", "dark")) for ((size, scale) in listOf("normal" to 1f, "largest" to 2f)) {
            look = Triple(theme, scale, look.third + 1); page.waitForIdle()
            val b = page.onRoot().captureToImage().asAndroidBitmap()
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$name-$theme-$size.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        look = Triple("light", 1f, look.third + 1); page.waitForIdle()
    }

    @Test fun refusedForGoodOffersATryAndANewPassword() {
        val c = box(); c.store.update { it.copy(refusals = 2, state = MailState.write(MailState.Failed(Fault.PasswordRefused)), checkedAt = System.currentTimeMillis()) }
        show(c.id); page.waitUntil(8_000) { count("Replace password") == 1 }
        shots("refused")
        page.onNodeWithText("Replace password").performClick(); page.waitForIdle(); assertEquals(1, replace)
        Faults.online = { true }
        page.onNodeWithText("Try again").performClick()
        page.waitUntil(20_000) { spoken("did not answer") == 1 }
        assertEquals(0, count("Replace password")); assertEquals(1, count("Try again"))
    }

    @Test fun refusedOnceIsNoAlarm() {
        val c = box(); c.store.update { it.copy(refusals = 1, refusedAt = System.currentTimeMillis(), state = MailState.write(MailState.Failed(Fault.RefusedOnce))) }
        show(c.id); page.waitUntil(8_000) { spoken("tries again soon") == 1 }
        assertEquals(0, count("Replace password"))
        shots("once")
        c.store.update { it.copy(state = MailState.write(MailState.Checking)) }; page.waitUntil(8_000) { spoken("Checking the account") == 1 }
        shots("checking")
    }

    @Test fun noWordForHoursOffersBothWaysWithoutBlame() {
        val c = box(); val now = System.currentTimeMillis()
        c.store.update { it.copy(silentSince = now - 9 * 3_600_000L, state = MailState.write(MailState.Failed(Fault.Other)), checkedAt = now, nextAt = now + 86_400_000L) }
        // The mail job of the test before and opening the page would both try, and find no connection.
        CalendarSeed.active = true
        show(c.id); page.waitUntil(8_000) { spoken("has not answered since") == 1 }
        assertEquals(1, count("Try again")); assertEquals(0, spoken("refused"))
        shots("silent")
        page.onNodeWithText("Replace password").performClick(); page.waitForIdle(); assertEquals(1, replace)
    }

    @Test fun aRecordThatIsGoneIsAskedForInPlainWords() {
        val c = box()
        ctx.getSharedPreferences(MailAuthStore.FILE, Context.MODE_PRIVATE).edit().putString(if (c.id == "1") "account" else "account.${c.id}", java.util.Base64.getEncoder().encodeToString(ByteArray(64) { it.toByte() })).commit()
        show(c.id); page.waitUntil(8_000) { spoken("can no longer open the saved password") == 1 }
        assertEquals(1, count("Sign in"))
        shots("gone")
    }
}
