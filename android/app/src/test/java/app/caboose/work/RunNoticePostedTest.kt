package app.caboose.work

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.text.Spanned
import android.text.style.StyleSpan
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The notice of a scheduled run as Android keeps it: the spans, buttons and group row that [RunNoticeTest] cannot see. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RunNoticePostedTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val garden = """
        **Garden check** - the tomatoes need water before noon.

        ## Beds
        - Bed 2 is dry, give it *two cans*
        - The basil is fine, see [the planting notes](https://example.org/notes)
        - Rain is not due until `Friday`

        The compost can wait until the weekend. It is still warm enough to turn it then, and the bin is only half full.
    """.trimIndent()

    @Before fun clean() {
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        nm.cancelAll()
        Notif.channels(ctx)
    }

    private fun shown(id: Int) = nm.activeNotifications.firstOrNull { it.id == id && it.tag == null }?.notification

    @Test fun resultIsFormattedAndCanBeAnswered() {
        Notif.post(ctx, 7 * 41 + 1, "Garden", garden, autoId = 41, chat = "auto-41-1", reply = RunReply.About(41, 1, "Garden", garden))
        Notif.post(ctx, 7 * 42 + 1, "Morning news", "- **Trains** run on time\n- The library opens at *ten*", autoId = 42, chat = "auto-42-1", reply = RunReply.About(42, 1, "Morning news", "x"))
        val n = shown(7 * 41 + 1)
        assertNotNull(n); n!!
        assertEquals("Garden check - the tomatoes need water before noon.", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        val big = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)!!
        assertFalse(big.contains('*') || big.contains('`') || big.contains("https"))
        assertTrue(big.toString().contains("• Bed 2 is dry, give it two cans"))
        assertTrue(big is Spanned && big.getSpans(0, big.length, StyleSpan::class.java).isNotEmpty())
        assertEquals(listOf("Reply", "Snooze 1h"), n.actions.map { it.title.toString() })
        assertEquals(1, n.actions[0].remoteInputs.size)
        // Both are folded under a row that names each.
        val row = nm.activeNotifications.first { it.notification.group == "timetable" && it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 }.notification
        assertEquals(listOf("Morning news: Trains run on time", "Garden: Garden check - the tomatoes need water before noon."), row.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)!!.map { it.toString() })
    }

    @Test fun withoutAServerThereIsNoReply() {
        Notif.post(ctx, 7 * 43 + 1, "Garden did not run", "No server is set up. Open Settings, then Models.", autoId = 43)
        assertEquals(listOf("Snooze 1h"), shown(7 * 43 + 1)!!.actions.map { it.title.toString() })
    }
}
