package app.caboose.ui

import androidx.compose.ui.test.assertCountEquals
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

    /** A trip whose line names its place has two steps: step 2 offers Your calendar, off, and gathers from there. */
    @Test fun aTripWithItsPlaceHasTwoSteps() {
        val before = FolderDesk.places
        FolderDesk.places = { _, w -> w == "Selvhaven" }
        try {
            FolderDesk.start.value = FolderStart(step = 2, about = "Selvhaven Trip December 2026", trip = true)
            rule.setContent { CabooseTheme("light") { NewFolderHost() } }
            rule.waitUntil(5_000) { rule.onAllNodesWithText("STEP 2 OF 2").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Read your calendar for the trip's days").assertExists()
            rule.onAllNodesWithText("How far back?", ignoreCase = true).assertCountEquals(0)
            rule.onNodeWithText("Make the folder").performClick()
            rule.waitUntil(10_000) { runBlocking { FolderDesk.dao(ctx).allOnce().any { it.kind == app.caboose.folders.Folder.TRIP } } }
            val f = runBlocking { FolderDesk.dao(ctx).allOnce().first { it.kind == app.caboose.folders.Folder.TRIP } }
            assertTrue(app.caboose.folders.TripData.of(f.trip).stops.any { it.place == "Selvhaven" })
            assertTrue(!app.caboose.folders.TripData.of(f.trip).calendar)
        } finally { FolderDesk.places = before }
    }

    /** "Trip" names no place: step 3 asks Where to?, and Not sure yet makes the folder with no place. */
    @Test fun aTripWithNoPlaceAsksWhereTo() {
        val before = FolderDesk.places
        FolderDesk.places = { _, _ -> false }
        try {
            FolderDesk.start.value = FolderStart(step = 2, about = "Trip", trip = true)
            rule.setContent { CabooseTheme("light") { NewFolderHost() } }
            rule.waitUntil(5_000) { rule.onAllNodesWithText("STEP 2 OF 3").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Next").performClick()
            rule.waitUntil(5_000) { rule.onAllNodesWithText("WHERE TO?").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Not sure yet").performScrollTo().performClick()
            rule.waitUntil(10_000) { runBlocking { FolderDesk.dao(ctx).allOnce().any { it.kind == app.caboose.folders.Folder.TRIP } } }
            val f = runBlocking { FolderDesk.dao(ctx).allOnce().first { it.kind == app.caboose.folders.Folder.TRIP } }
            assertTrue(app.caboose.folders.TripData.of(f.trip).stops.isEmpty())
        } finally { FolderDesk.places = before }
    }

    /** After the first look the card asks When? with Not sure yet, and comes back once with the days a booking gave. */
    @Test fun theCardAsksWhenThenComesBackOnce() {
        var unsure = false; var kept = false
        val card = androidx.compose.runtime.mutableStateOf<app.caboose.folders.TripSetup.Card>(app.caboose.folders.TripSetup.Card.When)
        rule.setContent { CabooseTheme("light") { TripSetupCard(card.value, null, java.time.LocalDate.of(2026, 12, 19), onDays = { _, _ -> }, onUnsure = { unsure = true }, onKeep = { kept = true }, onChange = {}) } }
        rule.onNodeWithText("When?").assertExists()
        rule.onNodeWithText("Not sure yet").performClick()
        assertTrue(unsure)
        card.value = app.caboose.folders.TripSetup.Card.Known(app.caboose.folders.TripSetup.KNOWN)
        rule.onNodeWithText(app.caboose.folders.TripSetup.KNOWN).assertExists()
        rule.onNodeWithText("Keep these").performClick()
        assertTrue(kept)
    }
}
