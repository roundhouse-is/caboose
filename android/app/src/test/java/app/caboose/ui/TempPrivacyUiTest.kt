package app.caboose.ui

import app.caboose.agent.MemoryResetResult
import app.caboose.agent.MemorySummary
import app.caboose.agent.MemorySummaryDesk
import app.caboose.agent.PastChats
import app.caboose.agent.RedactionAction
import app.caboose.agent.RedactionEngine
import app.caboose.agent.RedactionKind
import app.caboose.agent.RedactionMap
import app.caboose.agent.RedactionProposal
import app.caboose.agent.SearchKind
import app.caboose.agent.TempChatPrivacy
import app.caboose.agent.TempChatSwitches
import app.caboose.agent.TempResidue
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.NetworkProxyConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TempPrivacyUiTest {
    @Test fun switchesSubtitleMatchesActiveFlags() {
        assertEquals("Web on · Tools off", TempPrivacyUiLogic.switchesSubtitle(TempChatSwitches()))
        assertEquals("Web off · Tools off", TempPrivacyUiLogic.switchesSubtitle(TempChatSwitches(webSearch = false)))
        assertEquals(
            "Web on · Tools on",
            TempPrivacyUiLogic.switchesSubtitle(TempChatSwitches(webSearch = true, researchAndTools = true)),
        )
        assertEquals(
            "Local only",
            TempPrivacyUiLogic.switchesSubtitle(TempChatSwitches(localOnly = true, webSearch = true, researchAndTools = true)),
        )
    }

    @Test fun statusIsCalmOnlyWhenLocalOnlyOrWebOff() {
        assertFalse(TempPrivacyUiLogic.statusIsCalm(TempChatSwitches(webSearch = true, localOnly = false)))
        assertTrue(TempPrivacyUiLogic.statusIsCalm(TempChatSwitches(webSearch = false, localOnly = false)))
        assertTrue(TempPrivacyUiLogic.statusIsCalm(TempChatSwitches(webSearch = true, localOnly = true)))
    }

    @Test fun proxyAndSearchSummariesStayHonest() {
        val noProxy = NetworkProxyConfig.parse("")
        assertEquals("No proxy · IP visible", TempPrivacyUiLogic.proxySubtitle(noProxy))

        val withProxy = NetworkProxyConfig.parse("http://127.0.0.1:8080")
        assertEquals("http://127.0.0.1:8080", TempPrivacyUiLogic.proxySubtitle(withProxy))

        val webOn = TempChatPrivacy.snapshot(TempChatSwitches(webSearch = true), Settings(searchBy = SearchKind.Searxng.id))
        assertTrue(TempPrivacyUiLogic.searchStatusSummary(webOn).contains("SearXNG"))
        assertTrue(TempPrivacyUiLogic.searchStatusSummary(webOn).contains("IP address is visible"))

        val local = TempChatPrivacy.snapshot(TempChatSwitches(localOnly = true), Settings(searchBy = SearchKind.Searxng.id))
        assertEquals("Local only is on. Search and network calls are off.", TempPrivacyUiLogic.searchStatusSummary(local))
    }

    @Test fun redactionPreviewAndCountsNeverMutateSessionAndHandleEditKeepRemove() {
        val text = "Write to Nora Lind (nora.lind@example.test) at +49 30 555 0194."
        val prop = RedactionEngine.proposeLocal(text, enabled = true)
        val attProp = RedactionEngine.proposeLocal("IBAN DE12 0000 0000 0000 1234 56", enabled = true)
        var draft = ChatVm.TempRedactionDraft(prop, mapOf("doc-1" to attProp))

        assertEquals(4, TempPrivacyUiLogic.totalFoundItems(draft))
        assertEquals(4, TempPrivacyUiLogic.totalActiveRedactions(draft))
        assertTrue(TempPrivacyUiLogic.needsRedactionReview(draft))
        assertEquals("Send with placeholders", TempPrivacyUiLogic.sendButtonLabel(draft))

        val nameItem = draft.text.items.first { it.kind == RedactionKind.NAME }
        val emailItem = draft.text.items.first { it.kind == RedactionKind.EMAIL }
        val phoneItem = draft.text.items.first { it.kind == RedactionKind.PHONE }

        draft = TempPrivacyUiLogic.updateTextProposal(draft) { it.editPlaceholder(nameItem.id, "[CLIENT]") }
        draft = TempPrivacyUiLogic.updateTextProposal(draft) { it.setAction(emailItem.id, RedactionAction.Keep) }
        draft = TempPrivacyUiLogic.updateTextProposal(draft) { it.setAction(phoneItem.id, RedactionAction.Remove) }

        val preview = TempPrivacyUiLogic.previewOutgoingText(draft.text)
        assertTrue("[CLIENT]" in preview)
        assertTrue("nora.lind@example.test" in preview)
        assertFalse("Nora Lind" in preview)
        assertFalse("+49 30 555 0194" in preview)
        assertEquals(2, TempPrivacyUiLogic.totalActiveRedactions(draft))
        assertEquals(1, TempPrivacyUiLogic.totalRemovedItems(draft))

        val disabled = TempPrivacyUiLogic.updateTextProposal(draft) { it.copy(enabled = false) }
        assertEquals(text, TempPrivacyUiLogic.previewOutgoingText(disabled.text))
        val textOnlyDisabled = ChatVm.TempRedactionDraft(disabled.text, emptyMap())
        assertEquals("Send as typed", TempPrivacyUiLogic.sendButtonLabel(textOnlyDisabled))
    }

    @Test fun fallbackNoteWithoutItemsStillTriggersReview() {
        val draft = ChatVm.TempRedactionDraft(
            text = RedactionProposal(
                originalText = "Hello",
                enabled = true,
                items = emptyList(),
                usedFallback = true,
                fallbackNote = "Automatic detection failed. Review before sending.",
            ),
            attachments = emptyMap(),
        )
        assertTrue(TempPrivacyUiLogic.needsRedactionReview(draft))
    }

    @Test fun hiddenPlaceholderCountAndRestoredFlagWorkOnExactMap() {
        val text = "For Nora Lind (nora.lind@example.test), Nora Lind."
        val res = RedactionEngine.proposeLocal(text, enabled = true).apply(RedactionMap())
        assertEquals(2, TempPrivacyUiLogic.hiddenPlaceholderCount(res.outgoingText, res.map))
        assertEquals("2 details hidden before send", TempPrivacyUiLogic.hiddenCountLine(2))
        assertEquals("1 detail hidden before send", TempPrivacyUiLogic.hiddenCountLine(1))

        val (restored, didRestore) = TempPrivacyUiLogic.restoredDisplay("Hi [NAME_1], sent to [EMAIL_1].", res.map)
        assertTrue(didRestore)
        assertEquals("Hi Nora Lind, sent to nora.lind@example.test.", restored)

        val (unchanged, didChange) = TempPrivacyUiLogic.restoredDisplay("Nothing to swap.", res.map)
        assertFalse(didChange)
        assertEquals("Nothing to swap.", unchanged)
    }

    @Test fun copyWarningConfirmLabelsAndMemoryResetLineMatchVoice() {
        val copyAsk = TempResidue.warningFor(1, TempResidue.ExportKind.COPY) {}
        val shareAsk = TempResidue.warningFor(2, TempResidue.ExportKind.SHARE) {}
        val saveAsk = TempResidue.warningFor(3, TempResidue.ExportKind.SAVE) {}
        val notice = TempResidue.warningFor(4, TempResidue.ExportKind.COPY, onConfirm = null)
        assertEquals("Copy text", TempPrivacyUiLogic.copyWarningConfirmLabel(copyAsk))
        assertEquals("Share", TempPrivacyUiLogic.copyWarningConfirmLabel(shareAsk))
        assertEquals("Save", TempPrivacyUiLogic.copyWarningConfirmLabel(saveAsk))
        assertEquals("OK", TempPrivacyUiLogic.copyWarningConfirmLabel(notice))

        val summary = MemorySummary(
            aboutEnabled = false,
            aboutStateLabel = "Nothing",
            aboutFactCount = 0,
            aboutActiveCount = 0,
            aboutTurnedDownCount = 0,
            memEnabled = true,
            memSyncEnabled = false,
            memStateLabel = "Reads in ordinary chats only",
            pastChatsEnabled = true,
            pastChatsStateLabel = "Finds ordinary chats only",
        )
        val result = MemoryResetResult(
            deletedCount = 3,
            activeDeletedCount = 2,
            turnedDownDeletedCount = 1,
            aboutSetToNothing = true,
            memUntouched = true,
            chatsUntouched = true,
            providerLimitNote = MemorySummaryDesk.PROVIDER_LIMIT_NOTE,
            summary = summary,
        )
        val line = TempPrivacyUiLogic.memoryResetLine(result)
        assertEquals(
            "About me is set to Nothing. Deleted 3 saved facts (2 active, 1 turned down). Chats and Nowledge Mem were not changed.",
            line,
        )
        assertEquals("1 saved fact", TempPrivacyUiLogic.pluralFacts(1))
        assertEquals("0 saved facts", TempPrivacyUiLogic.pluralFacts(0))
    }

    @Test fun serverSummaryNameUsesChatJobServerNotMain() {
        val main = ModelServer(ModelServer.FIRST, "https://main.example.test", "Main Host", key = "k")
        val chat = ModelServer("srv-2", "https://chat.example.test", "Chat Host", key = "k")
        val settings = Settings(
            servers = listOf(main, chat),
            jobs = mapOf(ModelJob.Chat to JobPick(chat.id, "chat-model")),
        )
        assertEquals("Chat Host", TempPrivacyUiLogic.serverSummaryName(settings))

        val unnamedChat = chat.copy(name = "")
        val unnamedSettings = settings.copy(servers = listOf(main, unnamedChat))
        assertEquals("chat.example.test", TempPrivacyUiLogic.serverSummaryName(unnamedSettings))
    }

    @Test fun pillInBarStaysConsistentAcrossWidthsAndLargeText() {
        assertTrue(TempPrivacyUiLogic.pillInBar(temporary = true, big = false, widthDp = 412))
        assertFalse(TempPrivacyUiLogic.pillInBar(temporary = true, big = false, widthDp = 360))
        assertFalse(TempPrivacyUiLogic.pillInBar(temporary = true, big = true, widthDp = 412))
        assertFalse(TempPrivacyUiLogic.pillInBar(temporary = false, big = false, widthDp = 412))
    }

    @Test fun memorySwitchHelpersHonorHttpUrlAndToolPerm() {
        assertFalse(TempPrivacyUiLogic.memSwitchAvailable(Settings(memUrl = "")))
        assertFalse(TempPrivacyUiLogic.memSwitchAvailable(Settings(memUrl = "ftp://mem.example.test")))
        assertTrue(TempPrivacyUiLogic.memSwitchAvailable(Settings(memUrl = "https://mem.example.test")))

        val permOff = Settings(toolOn = mapOf(PastChats.NAME to true), toolPerm = mapOf(PastChats.NAME to "off"))
        assertFalse(TempPrivacyUiLogic.pastChatsEnabled(permOff))

        val reEnabled = TempPrivacyUiLogic.withPastChatsEnabled(permOff, true)
        assertTrue(TempPrivacyUiLogic.pastChatsEnabled(reEnabled))
        assertEquals(true, reEnabled.toolOn[PastChats.NAME])
        assertEquals("ask", reEnabled.toolPerm[PastChats.NAME])

        val turnedOff = TempPrivacyUiLogic.withPastChatsEnabled(reEnabled, false)
        assertFalse(TempPrivacyUiLogic.pastChatsEnabled(turnedOff))
        assertEquals(false, turnedOff.toolOn[PastChats.NAME])
    }

    @Test fun tempActionGatesFollowEffectiveSwitches() {
        val defaults = TempChatSwitches()
        assertTrue(TempPrivacyUiLogic.tempSearchAllowed(temporary = true, defaults))
        assertFalse(TempPrivacyUiLogic.tempToolsAllowed(temporary = true, defaults))

        val webOff = defaults.copy(webSearch = false, researchAndTools = true)
        assertFalse(TempPrivacyUiLogic.tempSearchAllowed(temporary = true, webOff))
        assertTrue(TempPrivacyUiLogic.tempToolsAllowed(temporary = true, webOff))

        val localOnly = defaults.copy(webSearch = true, researchAndTools = true, localOnly = true)
        assertFalse(TempPrivacyUiLogic.tempSearchAllowed(temporary = true, localOnly))
        assertFalse(TempPrivacyUiLogic.tempToolsAllowed(temporary = true, localOnly))

        assertTrue(TempPrivacyUiLogic.tempSearchAllowed(temporary = false, localOnly))
        assertTrue(TempPrivacyUiLogic.tempToolsAllowed(temporary = false, localOnly))
    }

    @Test fun copyShareWarningHostsSuppressRootWhileModalActive() {
        CopyShareWarningHosts.resetForTest()
        try {
            assertTrue(CopyShareWarningHosts.shouldShow(root = true))
            assertTrue(CopyShareWarningHosts.shouldShow(root = false))

            CopyShareWarningHosts.enterModal()
            assertFalse(CopyShareWarningHosts.shouldShow(root = true))
            assertTrue(CopyShareWarningHosts.shouldShow(root = false))

            CopyShareWarningHosts.exitModal()
            assertTrue(CopyShareWarningHosts.shouldShow(root = true))
        } finally {
            CopyShareWarningHosts.resetForTest()
        }
    }

    @Test fun tempPrivacyUiHasNoHardcodedVendorsEmDashesOrFakeAnonymityClaims() {
        val candidates = listOf(
            File("src/main/java/app/caboose/ui/TempPrivacyUi.kt"),
            File("android/app/src/main/java/app/caboose/ui/TempPrivacyUi.kt"),
        )
        val src = candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Could not locate TempPrivacyUi.kt from ${File(".").absolutePath}")

        assertFalse("em dash forbidden", src.contains('\u2014'))
        assertFalse("en dash forbidden", src.contains('\u2013'))

        val lower = src.lowercase()
        val forbiddenPromises = listOf("anonymous", "untraceable", "fully private", "zero logs everywhere")
        forbiddenPromises.forEach { phrase ->
            assertFalse("fake privacy promise found: $phrase", phrase in lower)
        }

        val hardcodedVendors = listOf(
            "parallel", "firecrawl", "exa", "brave", "mojeek", "kagi",
            "staan", "tavily", "duckduckgo", "testflight", "google", "apple",
        )
        hardcodedVendors.forEach { vendor ->
            assertFalse("hardcoded vendor name found: $vendor", Regex("""\b$vendor\b""").containsMatchIn(lower))
        }
        assertFalse("FLAG_SECURE forbidden", "FLAG_SECURE" in src)
    }
}
