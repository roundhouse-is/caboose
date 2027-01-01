package app.caboose.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.MemorySummary
import app.caboose.agent.MemorySummaryDesk
import app.caboose.agent.RedactionAction
import app.caboose.agent.RedactionEngine
import app.caboose.agent.SearchKind
import app.caboose.agent.TempChatPrivacy
import app.caboose.agent.TempChatSwitches
import app.caboose.agent.TempResidue
import app.caboose.data.Prefs
import app.caboose.data.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TempPrivacyUiTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @After fun tidy() {
        TempResidue.dismissCopyShareWarning()
        CopyShareWarningHosts.resetForTest()
    }

    @Test fun privacyPillMeets48dpAndStatusLineUpdatesLive() {
        var opened = 0
        val settings = Settings(searchBy = SearchKind.Searxng.id)
        var switches by mutableStateOf(TempChatSwitches(webSearch = true, redact = true))

        rule.setContent {
            CabooseTheme("dark") {
                val snap = TempChatPrivacy.snapshot(switches, settings)
                Column {
                    TempPrivacyPill { opened++ }
                    TempStatusLine(snap) { opened++ }
                    TempEmptyState(settings, snap, compact = false)
                }
            }
        }

        rule.onNodeWithTag("temp-privacy-button")
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals(TempChatPrivacy.HEADER_A11Y)
            .performClick()
        assertEquals(1, opened)

        rule.onNodeWithText("No save · Web on (SearXNG) · Readers off · Tools off · Redact on")
            .assertHeightIsAtLeast(48.dp)
            .assertExists()
        rule.onNodeWithText("Nothing is saved here.").assertExists()
        rule.onNodeWithText(TempChatPrivacy.METADATA_NOTE, substring = true).assertExists()

        rule.runOnIdle { switches = switches.copy(webSearch = false) }
        rule.onNodeWithText("No save · Web off · Tools off · Redact on").assertExists()
    }

    @Test fun attachmentRedactChipDefaultsOffAndToggles() {
        var checked by mutableStateOf(false)
        rule.setContent {
            CabooseTheme("light") {
                AttachmentRedactChip("notes.pdf", checked) { checked = it }
            }
        }
        rule.onNodeWithContentDescription("Redact notes.pdf")
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))
            .performClick()
        assertTrue(checked)
        rule.onNodeWithContentDescription("Redact notes.pdf")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "On"))
    }

    @Test fun redactionSheetAllowsKeepRemoveExplainerAndTurnOff() {
        val text = "Write to Nora Lind (nora.lind@example.test) and +49 30 555 0194."
        val proposal = RedactionEngine.proposeLocal(text, enabled = true)
        val pending = PendingTempSend(text, emptyList(), "Text", 1, "", ChatVm.TempRedactionDraft(proposal, emptyMap()))
        var confirmedDraft: ChatVm.TempRedactionDraft? = null
        var confirmedOff = false

        rule.setContent {
            CabooseTheme("dark") {
                TempRedactionSheet(
                    pending = pending,
                    attachmentNames = emptyMap(),
                    onCancel = {},
                    onConfirm = { d, off ->
                        confirmedDraft = d
                        confirmedOff = off
                    },
                )
            }
        }

        rule.onNodeWithText(RedactionEngine.reviewTitle(3)).assertExists()
        rule.onNodeWithContentDescription("What is hidden?").performClick()
        rule.onNodeWithText("Hidden first").assertExists()
        rule.onNodeWithText("Still leaves").assertExists()

        rule.onNodeWithContentDescription("Keep Email as typed").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Remove Phone").performScrollTo().performClick()
        rule.onNodeWithText("Send with placeholders").performScrollTo().performClick()

        val draft = confirmedDraft!!
        assertFalse(confirmedOff)
        assertEquals(RedactionAction.Keep, draft.text.items.first { it.original == "nora.lind@example.test" }.action)
        assertEquals(RedactionAction.Remove, draft.text.items.first { it.original == "+49 30 555 0194" }.action)
    }

    @Test fun memorySummaryConfirmResetAndCopyWarningWorkAtLargeText() {
        var resets = 0
        var copied = 0
        val summary = MemorySummary(
            aboutEnabled = true,
            aboutStateLabel = "Only what comes up in chats",
            aboutFactCount = 14,
            aboutActiveCount = 14,
            aboutTurnedDownCount = 0,
            memEnabled = true,
            memSyncEnabled = false,
            memStateLabel = "Reads in ordinary chats only",
            pastChatsEnabled = true,
            pastChatsStateLabel = "Finds ordinary chats only",
        )
        val settings = Settings()
        val prefs = Prefs.get(ctx)

        rule.setContent {
            val baseConfig = LocalConfiguration.current
            val baseDensity = LocalDensity.current
            val largeConfig = android.content.res.Configuration(baseConfig).apply { fontScale = 2.0f }
            CompositionLocalProvider(
                LocalConfiguration provides largeConfig,
                LocalDensity provides Density(baseDensity.density, 2.0f),
            ) {
                CabooseTheme("light") {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        MemorySummaryContent(
                            summary = summary,
                            settings = settings,
                            prefs = prefs,
                            resetResult = null,
                            showBack = false,
                            onBack = {},
                            onClose = {},
                            onReset = { resets++ },
                            onPrefsChanged = {},
                        )
                        CopyShareWarningDialog()
                    }
                }
            }
        }

        rule.onNodeWithText("Memory summary").assertExists()
        rule.onNodeWithText(MemorySummaryDesk.PROVIDER_LIMIT_NOTE).assertExists()
        rule.onNodeWithText("Reset memory").performScrollTo().performClick()
        rule.onNodeWithText("Reset memory?").assertExists()
        rule.onNode(hasText("Reset memory") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(1, resets)

        rule.runOnIdle {
            TempResidue.requestCopyShareWarning(TempResidue.ExportKind.COPY, temporary = true) { copied++ }
        }
        rule.onNodeWithText("Copy outside chat?").assertExists()
        assertEquals(0, copied)
        rule.onNodeWithText("Copy text").performClick()
        assertEquals(1, copied)
    }

    @Test fun modalCopyShareWarningSuppressesRootDuplicate() {
        var ran = 0
        rule.setContent {
            CabooseTheme("dark") {
                CopyShareWarningDialog(root = true)
                CopyShareWarningDialog()
            }
        }
        rule.runOnIdle {
            TempResidue.requestCopyShareWarning(TempResidue.ExportKind.SHARE, temporary = true) { ran++ }
        }
        rule.onAllNodesWithTag("temp-copy-warning").assertCountEquals(1)
        rule.onNodeWithText("Share").performClick()
        assertEquals(1, ran)
    }
}
