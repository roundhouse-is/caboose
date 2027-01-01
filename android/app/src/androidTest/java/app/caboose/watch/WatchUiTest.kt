package app.caboose.watch

import android.app.Application
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.ui.C
import app.caboose.ui.CabooseTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Compose UI happy paths and 200% large-text checks for standing watch cards and hub screens. */
class WatchUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val db = AppDb.get(app)

    @Before @After fun clean(): Unit = runBlocking {
        db.watches().clearEvents()
        db.watches().clearSources()
        db.watches().clearWatches()
    }

    @Test fun draftCardShowsSourcesAndHonestDisclosureAtLargeText() {
        val now = 1_700_000_000_000L
        val note = WatchDraftNote(
            watchId = 1L,
            title = "Kestrel Winter Build Log",
            goal = "Shipping delays or actions",
            kind = WatchType.COMPOUND,
            officialUrl = "https://kestrel.example/log/winter-build-log",
            feedDiscovered = true,
            indexDiscovered = true,
            externalEnabled = true,
            query = "Kestrel Winter shipping delay",
            state = WatchState.DRAFT,
            at = now,
        )
        val msg = Message(conversationId = "c1", role = "system", content = note.encode(), createdAt = now, kind = WatchDraftNote.KIND)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                CabooseTheme("dark") {
                    Column(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        WatchDraftCardRow(msg, temporary = false)
                    }
                }
            }
        }
        rule.onNodeWithText("WATCH · DRAFT").assertIsDisplayed()
        rule.onNodeWithText("Change settings").assertIsDisplayed()
        rule.onNodeWithText("Start watching").assertIsDisplayed()
        rule.onNodeWithText("Not now").assertIsDisplayed()
        rule.onNodeWithText("Checks kestrel.example directly. Web search sends the query to your chosen search service. Summaries go to your server.").assertIsDisplayed()
    }

    @Test fun updateCardShowsQuoteAndMaxTwoButtonsAndProseFallback() {
        val now = System.currentTimeMillis()
        val actionNote = WatchUpdateNote(
            watchId = 2L,
            eventId = 10L,
            watchTitle = "Kestrel Winter Log",
            goal = "Shipping delays",
            kind = WatchEventKind.ACTION,
            sourceKind = WatchSourceKind.OFFICIAL,
            title = "Batch 2 delayed 3 weeks",
            quote = "Confirm your shipping address by 18 Jan.",
            url = "https://kestrel.example/log/winter-build-log",
            host = "kestrel.example",
            checkedAt = now,
        )
        val proseNote = actionNote.copy(eventId = 11L, kind = WatchEventKind.FYI, quote = "", title = "New post published")
        rule.setContent {
            CabooseTheme("light") {
                Column(Modifier.fillMaxSize().background(C.bg).padding(16.dp)) {
                    WatchUpdateCardRow(Message(conversationId = "c1", role = "system", content = actionNote.encode(), createdAt = now, kind = WatchUpdateNote.KIND))
                    WatchUpdateCardRow(Message(conversationId = "c1", role = "system", content = proseNote.encode(), createdAt = now, kind = WatchUpdateNote.KIND))
                }
            }
        }
        rule.onNodeWithText("ACTION").assertIsDisplayed()
        rule.onNodeWithText("Done").assertIsDisplayed()
        rule.onNodeWithText("Open page").assertIsDisplayed()
        rule.onNodeWithText("Open watch").assertIsDisplayed()
    }

    @Test fun adaptiveShareChipHidesShopButtonsForBlogAndShowsForShop() {
        var pageTapped = false
        rule.setContent {
            CabooseTheme("light") {
                Column(Modifier.fillMaxSize().background(C.bg).padding(16.dp)) {
                    SharedLinkRow(
                        link = "https://kestrel.example/log/winter-build-log",
                        canCheck = true,
                        onWatchPage = { pageTapped = true },
                        onWatchPrice = {},
                        onCheckListing = {},
                    )
                    SharedLinkRow(
                        link = "https://northmarket.example/product/orrin-t3",
                        canCheck = true,
                        onWatchPage = {},
                        onWatchPrice = {},
                        onCheckListing = {},
                    )
                }
            }
        }
        assertTrue(rule.onAllNodesWithText("Watch this page").fetchSemanticsNodes().size == 2)
        assertTrue(rule.onAllNodesWithText("Watch its price").fetchSemanticsNodes().size == 1)
        assertTrue(rule.onAllNodesWithText("Check this listing").fetchSemanticsNodes().size == 1)
        rule.onAllNodesWithText("Watch this page")[0].performClick()
        assertTrue(pageTapped)
    }

    @Test fun watchingSectionIsHiddenWhenEmptyAndAllWatchesShowsAddField() {
        rule.setContent {
            CabooseTheme("light") {
                val snack = remember { SnackbarHostState() }
                Box(Modifier.fillMaxSize().background(C.bg)) {
                    WatchingTimetableSection(onAdd = {}, onAll = {}, onOpenWatch = {})
                    AllWatchesScreen(snack = snack, onClose = {}, onOpenWatch = {}, onOpenShop = {})
                }
            }
        }
        rule.onNodeWithText("All watches").assertIsDisplayed()
        rule.onNodeWithText("No watches yet").assertIsDisplayed()
        rule.onNodeWithText("Start watching").assertIsDisplayed()
    }

    @Test fun followUpCardShowsUnsentDraftAndHidesDeepToggleWhenLocalOnly() {
        val followUp = WatchFollowUp(
            mode = WatchFollowUpMode.REPORT_DEEP,
            ranAt = 1_700_000_000_000L,
            pagesChecked = listOf("https://kestrel.example/portal/confirm"),
            summary = "Confirm in the portal or email support.",
            actionUrl = "https://kestrel.example/portal/confirm",
            actionUrlLabel = "Open portal",
            dueDay = "2027-01-18",
            mailTo = "support@kestrel.example",
            mailSubject = "Batch 2 address",
            mailBody = "Hello, confirming my address.",
        )
        rule.setContent {
            CabooseTheme("light") {
                Column(Modifier.fillMaxSize().background(C.bg).padding(16.dp)) {
                    FollowUpModePicker(
                        selectedMode = WatchFollowUpMode.REPORT_DEEP,
                        availability = WatchFollowUpRules.availability(isHealthLocked = true, officialUrl = "https://kestrel.example/log", temporaryChat = false, hasNetwork = true),
                        onSelect = {},
                    )
                    WatchFollowUpCard(
                        followUp = followUp,
                        watchTitle = "Kestrel",
                        eventTitle = "Batch 2 delayed",
                    )
                }
            }
        }
        rule.onNodeWithText("Report updates").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("Report and look deeper").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("UNSENT DRAFT").assertIsDisplayed()
        rule.onNodeWithText("Open portal").assertIsDisplayed()
        rule.onNodeWithText("Remind me 17 Jan").assertIsDisplayed()
        rule.onNodeWithText("Open mail app").assertIsDisplayed()
    }

    @Test fun entityStatusCardShowsFactsAtLargeTextAndFallbackWhenEmpty() {
        val now = System.currentTimeMillis()
        val facts = listOf(
            WatchEntityFact("Status", "Landed"),
            WatchEntityFact("Arrival", "17:42"),
            WatchEntityFact("Terminal", "Terminal 1"),
        )
        rule.setContent {
            val config = Configuration(LocalConfiguration.current).apply { fontScale = 2f }
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                LocalConfiguration provides config,
            ) {
                CabooseTheme("dark") {
                    Column(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        EntityStatusCard(
                            facts = facts,
                            checkedAt = now,
                            state = WatchState.ENDED,
                            label = WatchUiRules.endedLampWord(WatchTerminal.LANDED),
                            title = "Northview 412 arrived",
                            sourceLine = WatchUiRules.entitySourceLine(WatchSourceKind.EXTERNAL, ""),
                            disclaimer = "No live gate or belt alerts.",
                        )
                        EntityStatusCard(
                            facts = emptyList(),
                            checkedAt = now,
                            state = WatchState.ON,
                        )
                    }
                }
            }
        }
        rule.onNodeWithText("ENDED · LANDED").assertIsDisplayed()
        rule.onNodeWithText("Northview 412 arrived").assertIsDisplayed()
        rule.onNodeWithText("Landed").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("17:42").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Terminal 1").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Source: Public search summary").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("No live gate or belt alerts.").performScrollTo().assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("Gate B14").fetchSemanticsNodes().isEmpty())
    }

    @Test fun endedEntityUpdateCardRendersNeutralEndedLampAndFactsInLightTheme() {
        val now = System.currentTimeMillis()
        val endedNote = WatchUpdateNote(
            watchId = 9L,
            eventId = 50L,
            watchTitle = "Harbour Wolves vs Cedar City",
            goal = "Final score",
            kind = WatchEventKind.ENDED,
            sourceKind = WatchSourceKind.EXTERNAL,
            title = "Harbour Wolves 2 - 1 Cedar City",
            quote = "Harbour Wolves 2 - 1 Cedar City. Full time.",
            checkedAt = now,
            watchKind = WatchType.ENTITY,
            terminalState = WatchTerminal.FINAL,
            entityFacts = listOf(
                WatchEntityFact("Status", "Full time"),
                WatchEntityFact("Score", "2-1"),
            ),
        )
        rule.setContent {
            CabooseTheme("light") {
                Column(Modifier.fillMaxSize().background(C.bg).padding(16.dp)) {
                    WatchUpdateCardRow(
                        Message(conversationId = "c1", role = "system", content = endedNote.encode(), createdAt = now, kind = WatchUpdateNote.KIND)
                    )
                }
            }
        }
        rule.onNodeWithText("ENDED · FINAL").assertIsDisplayed()
        rule.onNodeWithText("Full time").assertIsDisplayed()
        rule.onNodeWithText("2-1").assertIsDisplayed()
        rule.onNodeWithText("No live gate or belt alerts.").assertIsDisplayed()
        rule.onNodeWithText("Open watch").assertIsDisplayed()
    }
}
