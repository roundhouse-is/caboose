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

    private val everything = Fixtures.builtins + MemTools.defs()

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
        val planned = planTools(offered, listOf("remember that I like tea", "what do you remember about me"), Budget.forCtx(32_768))
        assertTrue(planned.none { it.name in TempChat.memoryTools })
        assertTrue(planned.any { it.name == "web_search" })
    }

    @Test fun helpersOfATemporaryChatCannotSearchMemory() {
        val workers = SubAgent.readOnly(TempChat.offer(Fixtures.builtins, true))
        assertTrue(workers.none { it.name == "memory_search" })
        assertTrue(SubAgent.readOnly(Fixtures.builtins).any { it.name == "memory_search" })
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
        assertTrue(NoRecall.local().isEmpty())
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
        assertTrue(m.extras("other").isEmpty())
    }
}
