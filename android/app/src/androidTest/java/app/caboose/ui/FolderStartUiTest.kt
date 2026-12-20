package app.caboose.ui

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderStart
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** New folder step 2 starts with every mailbox off, as one rule for every source. */
class FolderStartUiTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun clean() = runBlocking {
        FolderDesk.dao(ctx).clear(); FolderDesk.start.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }
    @After fun tidy() = runBlocking {
        FolderDesk.dao(ctx).clear(); FolderDesk.start.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }

    @Test fun stepTwoStartsOff() {
        runBlocking {
            val core = MailHub.accounts(ctx).save(MailAccount(address = "lena@posteo.example", imapHost = "imap.posteo.example", smtpHost = "smtp.posteo.example", secret = "invented", provider = "Posteo"), "", 1)
            core.store.update { it.copy(read = true) }
            FolderDesk.start.value = FolderStart(step = 2, about = "Flat deposit", months = 12)
        }
        rule.setContent { CabooseTheme("light") { NewFolderHost() } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("WHERE TO LOOK?").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(5_000) { rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size == 2 }
        rule.onAllNodes(isToggleable())[0].assertIsOff()
        rule.onNodeWithText("Look in Posteo").assertExists()
        rule.onAllNodes(isToggleable())[0].performClick()
        rule.onAllNodes(isToggleable())[0].assertIsOn()
    }

    /** The owner's line names a place the geocoder knows, so step 1 offers a trip to it. */
    @Test fun stepOneOffersATripToThePlaceOfTheLine() {
        val before = FolderDesk.places
        FolderDesk.places = { _, w -> w == "Selvhaven" }
        try {
            FolderDesk.start.value = FolderStart(step = 1, about = "Selvhaven Trip December 2026")
            rule.setContent { CabooseTheme("light") { NewFolderHost() } }
            rule.waitUntil(5_000) { rule.onAllNodesWithText("A trip to Selvhaven").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("A trip to Selvhaven").performScrollTo().performClick()
            rule.waitUntil(5_000) { rule.onAllNodesWithText("WHERE TO LOOK?").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(FolderDesk.start.value!!.trip)
        } finally { FolderDesk.places = before }
    }
}
