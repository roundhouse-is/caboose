package app.caboose.agent

import app.caboose.data.Settings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TempChatTest {
    @get:Rule val tmp = TemporaryFolder()

    private val everything = Fixtures.builtins + MemTools.defs() + app.caboose.browser.BrowserTools.all + Fixtures.tool(app.caboose.notforme.NotForMeTool.NAME)

    @Test fun aTemporaryChatCarriesNoMemoryTool() {
        val names = TempChat.offer(everything, true).map { it.name }
        assertTrue(names.none { it in TempChat.memoryTools })
        assertFalse("memory_save" in names || "memory_search" in names)
        assertFalse(MemTools.SAVE in names || MemTools.SEARCH in names)
    }

    @Test fun aSavedChatKeepsEveryTool() = assertEquals(everything, TempChat.offer(everything, false))

    @Test fun theOtherToolsKeepTheirOrderSoThePrefixStaysStable() {
        val kept = TempChat.offer(everything, true).map { it.name }
        assertEquals(everything.map { it.name }.filter { it !in TempChat.memoryTools }, kept)
        // Same input, same bytes: the tool block is a pure function of the chat.
        assertEquals(kept, TempChat.offer(everything, true).map { it.name })
    }

    @Test fun planningNeverAddsAMemoryToolBack() {
        val offered = TempChat.offer(everything, true)
        val planned = Fixtures.byWords(offered, listOf("remember that I like tea", "what do you remember about me"), Budget.forCtx(32_768))
        assertTrue(planned.none { it.name in TempChat.memoryTools })
        assertTrue(planned.any { it.name == "web_search" })
    }

    @Test fun onlyAChatThatHasNotStartedCanBecomeTemporary() {
        assertTrue(TempChat.canSwitch(null, busy = false))
        assertFalse(TempChat.canSwitch(null, busy = true))
        assertFalse(TempChat.canSwitch("c1", busy = false))
    }

    @Test fun helpersOfATemporaryChatCannotSearchMemory() {
        val workers = PartTools.of(TempChat.offer(Fixtures.builtins, true), { it.defaultPerm }, { true })
        assertTrue(workers.none { it.name == "memory_search" })
        assertTrue(PartTools.of(Fixtures.builtins, { it.defaultPerm }, { true }).any { it.name == "memory_search" })
    }

    @Test fun memIsOffLimitsEvenWhenTheSwitchIsOn() {
        val on = Settings(memOn = true, memUrl = "http://mem.invalid")
        assertTrue(TempChat.memActive(on, false))
        assertFalse(TempChat.memActive(on, true))
    }

    @Test fun theTemporaryPromptNamesNoMemoryTool() {
        for (tier in Tier.values()) {
            assertFalse(tier.name, ContextEngine.template(tier, true).contains("memory_save"))
            assertTrue(tier.name, ContextEngine.template(tier, true).contains("temporary"))
            assertTrue(tier.name, ContextEngine.template(tier, false).contains("memory_save"))
        }
    }

    @Test fun theSavedPromptIsUnchanged() {
        assertTrue(ContextEngine.template(Tier.Full).endsWith("call memory_save with one short sentence. Do not save passing details."))
        assertTrue(ContextEngine.template(Tier.Minimal).endsWith("Save lasting facts about the user with memory_save."))
    }

    @Test fun theTemporaryPromptIsTheSameEveryTime() =
        assertEquals(ContextEngine.template(Tier.Full, true), ContextEngine.template(Tier.Full, true))

    @Test fun noRecallAnswersWithoutAStore() = runBlocking {
        assertNull(NoRecall.bundle())
        assertTrue(NoRecall.matches("anything").isEmpty())
    }

    @Test fun filesOfATemporaryChatLiveUnderOneFolderAndGoWithIt() {
        val files = TempChat.Files(File(tmp.root, "c1"))
        val a = files.file("img", "png").also { it.writeBytes(byteArrayOf(1)) }
        val b = files.file("cam", "jpg").also { it.writeBytes(byteArrayOf(2)) }
        assertEquals(files.dir, a.parentFile)
        assertEquals(files.dir, b.parentFile)
        files.discard()
        assertFalse(a.exists() || b.exists() || files.dir.exists())
    }

    @Test fun mediaGoesToTheChatFolderWhenTemporaryAndToAppStorageOtherwise() {
        val filesDir = tmp.newFolder("files"); val chat = File(tmp.root, "chat")
        assertEquals(chat, TempChat.mediaDir(filesDir, chat))
        assertEquals(File(filesDir, "media"), TempChat.mediaDir(filesDir, null))
        assertTrue(chat.isDirectory)
    }

    @Test fun theSensorMemoKeepsItsNotesInMemoryOnly() {
        val m = TempChat.Memo()
        assertFalse(m.seen("c", "h1"))
        m.save("c", "h1", setOf("web_fetch"))
        assertTrue(m.seen("c", "h1"))
        assertEquals(setOf("web_fetch"), m.extras("c"))
        assertNull(m.extras("other"))
    }

    @Test fun nothingCanBeWrittenAfterTheChatCloses() {
        val files = TempChat.Files(File(tmp.root, "temp/c1")); files.file("cam", "jpg").writeText("x")
        files.discard()
        // A clip or a PDF page that was still being made when the chat closed.
        assertTrue(runCatching { files.file("clip", "wav").writeText("late") }.isFailure)
        assertFalse(files.dir.exists())
    }

    @Test fun aRestartLeavesNothingOfADraft() {
        val now = 1_000_000_000_000L; val cache = tmp.newFolder("cache")
        fun put(path: String, age: Long = 0) = File(cache, path).apply { parentFile!!.mkdirs(); writeText("x"); setLastModified(now - age) }
        val gone = listOf(put("temp/c1/page_1.jpg"), put("pdf/p_1.jpg"), put("share-1"), put("camera/cam_1.jpg", 2 * 86_400_000L))
        val stay = listOf(put("camera/cam_2.jpg"), put("audio/clip_1.wav"))
        TempChat.sweep(cache, now)
        assertTrue(gone.none { it.exists() }); assertTrue(stay.all { it.exists() })
    }

    @Test fun onlyTheCopiesOfADraftAreDroppedOnceSent() {
        val c = File("/cache")
        for (p in listOf("/cache/share-1", "/cache/pdf/p_1.jpg", "/cache/camera/cam_1.jpg")) assertEquals(File(p), TempChat.draftCopy(c, p))
        for (p in listOf("/data/files/media/up_1.jpg", "/cache/temp/c1/cam_1.jpg", "/sdcard/share-1", "/cache/audio/clip.wav", null)) assertNull(p, TempChat.draftCopy(c, p))
    }

    @Test fun switchesGateSearchPageReadingAndToolsWhileKeepingLocalTools() {
        val defaults = TempChatSwitches(webSearch = true, pageReading = false, researchAndTools = false, localOnly = false)
        val defaultNames = TempChat.offer(everything, true, defaults).map { it.name }
        assertTrue("web_search" in defaultNames)
        assertTrue("code_run" in defaultNames)
        assertTrue("ui_show" in defaultNames)
        assertTrue("device_info" in defaultNames)
        assertFalse("web_fetch" in defaultNames)
        assertFalse("open_url" in defaultNames)
        assertFalse("alarm_set" in defaultNames)
        assertFalse("image_generate" in defaultNames)
        assertTrue(defaultNames.none { it in TempChat.memoryTools })

        val webOff = defaults.copy(webSearch = false)
        assertFalse("web_search" in TempChat.offer(everything, true, webOff).map { it.name })

        val pagesOn = defaults.copy(pageReading = true)
        val pagesNames = TempChat.offer(everything, true, pagesOn).map { it.name }
        assertTrue("web_fetch" in pagesNames)
        assertFalse("open_url" in pagesNames)
        assertTrue(app.caboose.browser.BrowserTools.names.none { it in pagesNames })

        val toolsOn = defaults.copy(researchAndTools = true)
        val toolsNames = TempChat.offer(everything, true, toolsOn).map { it.name }
        assertTrue("alarm_set" in toolsNames)
        assertTrue("image_generate" in toolsNames)
        assertTrue("open_url" in toolsNames)
        assertTrue(app.caboose.browser.BrowserTools.names.all { it in toolsNames })
        assertFalse(app.caboose.notforme.NotForMeTool.NAME in toolsNames)
        assertTrue(toolsNames.none { it in TempChat.memoryTools })

        val localOnly = TempChatSwitches(webSearch = true, pageReading = true, researchAndTools = true, localOnly = true, localOnlyAvailable = true)
        val localNames = TempChat.offer(everything, true, localOnly).map { it.name }
        assertEquals(listOf("code_run", "device_info", "ui_show"), localNames)
    }

    @Test fun notForMeIsExcludedFromTemporaryChats() {
        assertTrue(app.caboose.notforme.NotForMeTool.NAME in TempChat.memoryTools)
        val allOn = TempChatSwitches(webSearch = true, pageReading = true, researchAndTools = true, localOnly = false)
        assertFalse(app.caboose.notforme.NotForMeTool.NAME in TempChat.offer(everything, true, allOn).map { it.name })
    }

    @Test fun researchRequiresBothToolsAndWebSearchSwitches() {
        val withResearch = everything + Fixtures.tool("research")
        assertFalse("research" in TempChat.offer(withResearch, true, TempChatSwitches(webSearch = true, researchAndTools = false)).map { it.name })
        assertFalse("research" in TempChat.offer(withResearch, true, TempChatSwitches(webSearch = false, researchAndTools = true)).map { it.name })
        assertTrue("research" in TempChat.offer(withResearch, true, TempChatSwitches(webSearch = true, researchAndTools = true)).map { it.name })
    }
}
