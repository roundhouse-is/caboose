package app.caboose.ui

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderSpot
import app.caboose.folders.Leg
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The page goes to the booking of a notice once, also when a mail puts another booking in its place while the page is open. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SpotScrollTest {
    @get:Rule val rule = createComposeRule()

    private fun booking(id: Long, by: Long? = null) = FolderEntry(id = id, folderId = 1, kind = Leg.KIND, words = "Train", value = "2026-03-17T10:00", quote = "", replacedBy = by)

    @Test fun aNewMailDoesNotMoveThePageAgain() {
        var entries by mutableStateOf(listOf(booking(1))); val scroll = ScrollState(0)
        rule.setContent {
            val spot = rememberSpot(1, FolderSpot.entry(1), scroll, true, entries)
            Column(Modifier.height(400.dp).then(spot.top).verticalScroll(scroll)) {
                Box(Modifier.height(900.dp)); Box(Modifier.height(50.dp).then(spot.mark(FolderSpot.entry(entries.last().id)))); Box(Modifier.height(900.dp))
            }
        }
        rule.waitForIdle(); assertTrue("it goes there once: ${scroll.value}", scroll.value > 0)
        rule.runOnIdle { runBlocking { scroll.scrollTo(0) } }
        rule.runOnIdle { entries = listOf(booking(1, by = 2), booking(2)) }
        rule.waitForIdle(); assertEquals("the person reads on where they are", 0, scroll.value)
    }
}
