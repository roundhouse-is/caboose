package app.caboose.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import android.content.res.Configuration
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.ReadCause
import app.caboose.folders.ReadState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The status line on a folder: words, one action, and no amber text. */
class FolderReadLineUiTest {
    @get:Rule val rule = createComposeRule()

    @Before fun clean() = FolderReadStatus.clear()
    @After fun tidy() = FolderReadStatus.clear()

    private fun show(status: ReadStatus, scale: Float = 1f) {
        FolderReadStatus.set(1, status)
        rule.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme("light") { Box(Modifier.width(274.dp).padding(16.dp)) { FolderReadLine(1) } }
            }
        }
        rule.waitForIdle()
    }

    @Test fun oneSlowMailboxShowsTryNow() {
        show(ReadStatus(ReadState.SOME_FAILING, ReadCause.SLOW, name = "Gmail", time = "18:40", others = "Posteo is read."))
        rule.onNodeWithText("Gmail is slow to answer").assertExists()
        rule.onNodeWithText("Posteo is read.", substring = true).assertExists()
        rule.onNodeWithText("Try now").assertExists()
        rule.onNodeWithText("Try again").assertDoesNotExist()
    }

    @Test fun noInternetHasNoButton() {
        show(ReadStatus(ReadState.SOME_FAILING, ReadCause.NO_INTERNET, name = "Gmail"))
        rule.onNodeWithText("No internet on this phone").assertExists()
        rule.onNodeWithText("Reading goes on when it is back.").assertExists()
        rule.onNodeWithText("Try now").assertDoesNotExist()
    }

    @Test fun theLargestTextStacksTheButton() {
        show(ReadStatus(ReadState.SOME_FAILING, ReadCause.SLOW, name = "Gmail", time = "18:40"), scale = 2f)
        val line = rule.onNodeWithText("Gmail is slow to answer").fetchSemanticsNode()
        val button = rule.onNode(hasText("Try now") and hasClickAction()).fetchSemanticsNode()
        val root = rule.onRoot().fetchSemanticsNode()
        assertTrue("the button stands under the words", button.boundsInRoot.top >= line.boundsInRoot.bottom - 1f)
        assertTrue("the button takes the width", button.boundsInRoot.width >= root.boundsInRoot.width * 0.7f)
    }

    @Test fun syncBillsReadStatusLeavesNonBillsStatusAlone() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dao = FolderDesk.dao(ctx)
        dao.clear()
        try {
            val now = System.currentTimeMillis()
            val shopping = dao.insert(Folder(name = "Your shopping", state = Folder.KEPT, createdAt = now, checkedAt = now))
            val bills = dao.insert(Folder(name = "Your bills", kind = Folder.BILLS, state = Folder.CLOSED, createdAt = now, checkedAt = now))
            val expected = ReadStatus(ReadState.SOME_FAILING, ReadCause.SLOW, name = "Gmail", time = "18:40", others = "Posteo is read.")
            FolderReadStatus.set(shopping, expected)
            FolderReadStatus.set(bills, ReadStatus(ReadState.ALL_WELL, time = "18:42"))

            FolderDesk.syncBillsReadStatus(ctx, shopping)
            assertEquals(expected, FolderReadStatus.one(shopping))

            FolderDesk.syncBillsReadStatus(ctx, bills)
            assertNull(FolderReadStatus.one(bills))
        } finally {
            dao.clear()
        }
    }
}
