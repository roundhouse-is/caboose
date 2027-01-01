package app.caboose.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.agent.SearchKind
import app.caboose.agent.TempChat
import app.caboose.agent.TempChatPrivacyState
import app.caboose.agent.TempChatSwitches
import app.caboose.agent.RedactionAction
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.docs.DocText
import app.caboose.net.PrivacyHeaders
import app.caboose.net.RhModel
import app.caboose.turns.Away
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TempChatVmTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = ViewModelStore()
    private val savedSettings = Prefs.get(app).value

    private fun vm(): ChatVm = ViewModelProvider(store, object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
    }).get("temp-chat", ChatVm::class.java)

    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            check(System.nanoTime() < end) { "not reached in 10 s" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        }
    }

    private fun tempSession(chat: ChatVm): TempChat.Session {
        val field = ChatVm::class.java.getDeclaredField("temp")
        field.isAccessible = true
        return field.get(chat) as TempChat.Session
    }

    @Before fun setUp() = runBlocking {
        TestKeyStore.install()
        Away.attach(app)
        AppDb.get(app).dao().clearMessages()
        AppDb.get(app).dao().clearConversations()
    }

    @After fun tearDown() {
        store.end()
        Prefs.get(app).update { savedSettings }
    }

    @Test fun tempSwitchesInitializesFromRememberedPreference() {
        Prefs.get(app).update { it.copy(tempWebSearch = false) }
        val chat = vm()
        assertFalse(chat.tempSwitches.value.webSearch)
    }

    @Test fun sendRedactsTextAboutAndOptedInDocsWithLocalFallback() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/").toString().trimEnd('/')
            val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"Hi [NAME_1]\"},\"finish_reason\":\"stop\"}],\"model\":\"chat-a\"}\n\ndata: [DONE]\n\n"
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
            Prefs.get(app).update {
                it.copy(
                    servers = listOf(ModelServer(ModelServer.FIRST, url, "RH", key = "k")),
                    jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")),
                    onboarded = true,
                    tempWebSearch = true,
                )
            }
            val chat = vm()
            chat.newTemporaryChat()
            val session = tempSession(chat)
            val optedInDoc = Attachment.Doc("notes.pdf", DocText.ofPages(listOf("Page one for Nora Lind", "Call +49 30 555 0194")))
            val skippedDoc = Attachment.Doc("plain.pdf", DocText.ofPages(listOf("Mail nora.lind@example.test")))
            chat.setTempAttachmentRedact(optedInDoc.id, true)

            assertTrue(
                chat.send(
                    text = "Write to Nora Lind (nora.lind@example.test)",
                    attach = listOf(optedInDoc, skippedDoc),
                    mode = "Text",
                    about = "Quote from Nora Lind",
                ),
            )
            until { server.requestCount >= 1 && !chat.busy }

            val reqBody = server.takeRequest().body.readUtf8()
            assertFalse("Nora Lind" in reqBody)
            assertFalse("+49 30 555 0194" in reqBody)
            assertTrue("Quote from [NAME_1]" in reqBody)
            assertTrue("Write to [NAME_1] ([EMAIL_1])" in reqBody)
            assertTrue("[PHONE_1]" in reqBody)
            // Unchecked attachment stays untouched.
            assertTrue("Mail nora.lind@example.test" in reqBody)

            val savedOpted = DocText.decode(File(session.files.dir, optedInDoc.id).readText())!!
            assertEquals(2, savedOpted.pages.size)
            assertFalse("Nora Lind" in savedOpted.pages[0])
            assertFalse("+49 30 555 0194" in savedOpted.pages[1])
            assertTrue("[NAME_1]" in savedOpted.pages[0])
            assertTrue("[PHONE_1]" in savedOpted.pages[1])

            val savedSkipped = DocText.decode(File(session.files.dir, skippedDoc.id).readText())!!
            assertTrue("nora.lind@example.test" in savedSkipped.pages[0])
            assertEquals("Hi Nora Lind", chat.restoreTempDisplayText("Hi [NAME_1]"))
        }
    }

    @Test fun sendHonorsReviewedDraftAndOptedInDocsEvenWhenTextRedactOff() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/").toString().trimEnd('/')
            val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"Ok\"},\"finish_reason\":\"stop\"}],\"model\":\"chat-a\"}\n\ndata: [DONE]\n\n"
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
            Prefs.get(app).update {
                it.copy(
                    servers = listOf(ModelServer(ModelServer.FIRST, url, "RH", key = "k")),
                    jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")),
                    onboarded = true,
                )
            }
            val chat = vm()
            chat.newTemporaryChat()
            val session = tempSession(chat)

            // Reviewed draft: edit name to [CLIENT], keep email.
            val doc = Attachment.Doc("brief.pdf", DocText.ofPages(listOf("Call +49 30 555 0194")))
            chat.setTempAttachmentRedact(doc.id, true)
            val draft = chat.prepareTempRedaction("For Nora Lind (nora.lind@example.test)", listOf(doc))
            val nameItem = draft.text.items.first { it.original == "Nora Lind" }
            val emailItem = draft.text.items.first { it.original == "nora.lind@example.test" }
            val edited = draft.copy(
                text = draft.text
                    .editPlaceholder(nameItem.id, "[CLIENT]")
                    .setAction(emailItem.id, RedactionAction.Keep),
            )
            assertTrue(chat.send("For Nora Lind (nora.lind@example.test)", listOf(doc), "Text", redaction = edited))
            until { server.requestCount >= 1 && !chat.busy }
            val firstBody = server.takeRequest().body.readUtf8()
            assertTrue("[CLIENT]" in firstBody)
            assertTrue("nora.lind@example.test" in firstBody)
            assertFalse("+49 30 555 0194" in firstBody)
            assertEquals("Nora Lind", chat.restoreTempDisplayText("[CLIENT]"))

            // Text redaction OFF, attachment toggle still ON: text stays raw, attachment is still redacted.
            chat.setTempRedact(false)
            val doc2 = Attachment.Doc("second.pdf", DocText.ofPages(listOf("IBAN DE12 0000 0000 0000 1234 56")))
            chat.setTempAttachmentRedact(doc2.id, true)
            assertTrue(chat.send("Note for Nora Lind", listOf(doc2), "Text"))
            until { server.requestCount >= 2 && !chat.busy }
            val secondBody = server.takeRequest().body.readUtf8()
            assertTrue("Note for Nora Lind" in secondBody)
            assertFalse("DE12 0000 0000 0000 1234 56" in secondBody)
            assertTrue("[IBAN_1]" in File(session.files.dir, doc2.id).readText())
        }
    }

    @Test fun sendImageRejectedWhenResearchAndToolsOffOrLocalOnlyAndUsesEphemeralHeadersWhenAllowed() {
        val savedList = Catalog.lists.value[ModelServer.FIRST]
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/").toString().trimEnd('/')
            server.enqueue(MockResponse().setBody("""{"data":[{"b64_json":"AQI="}]}"""))
            Catalog.put(
                ModelServer.FIRST,
                SavedList(listOf(RhModel("img-a", "image_generation", "img-a", false)), roundhouse = true, url = url),
                keep = false,
            )
            Prefs.get(app).update {
                it.copy(
                    servers = listOf(ModelServer(ModelServer.FIRST, url, "RH", key = "k")),
                    jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a"), ModelJob.Images to JobPick("", "img-a")),
                    onboarded = true,
                )
            }
            try {
                val chat = vm()
                chat.newTemporaryChat()
                val session = tempSession(chat)

                assertFalse(chat.send("A red fox for Nora Lind", emptyList(), mode = "Image"))
                assertEquals("Images are off while research and tools are off in this temporary chat.", chat.notice.replayCache.lastOrNull())
                assertEquals(0, server.requestCount)
                assertEquals("[NAME_1]", chat.restoreTempDisplayText("[NAME_1]"))

                val switchesField = TempChatPrivacyState::class.java.getDeclaredField("_switches")
                switchesField.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                val switchesFlow = switchesField.get(session.privacy) as MutableStateFlow<TempChatSwitches>
                switchesFlow.value = switchesFlow.value.copy(researchAndTools = true, localOnly = true, localOnlyAvailable = true)

                assertFalse(chat.send("A red fox", emptyList(), mode = "Image"))
                assertEquals("Images are off while Local only is on.", chat.notice.replayCache.lastOrNull())
                assertEquals(0, server.requestCount)

                chat.setTempLocalOnly(false)
                assertTrue(chat.send("A red fox", emptyList(), mode = "Image"))
                until { server.requestCount >= 1 && !chat.busy }

                val req = server.takeRequest()
                assertEquals("/v1/images/generations", req.path)
                assertEquals("no-store", req.getHeader("Cache-Control"))
                assertEquals("1", req.getHeader("DNT"))
                assertEquals("1", req.getHeader(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL))
            } finally {
                savedList?.let { Catalog.put(ModelServer.FIRST, it, keep = false) } ?: Catalog.forget(ModelServer.FIRST)
            }
        }
    }

    @Test fun uiPrivacyHelpersTrackAttachmentToggleHiddenCountAndDiscardMap() = runBlocking {
        val chat = vm()
        chat.newTemporaryChat()
        val session = tempSession(chat)

        val doc = Attachment.Doc("notes.pdf", DocText.ofPages(listOf("Mail nora.lind@example.test")))
        chat.setTempAttachmentRedact(doc.id, true)
        assertTrue(chat.tempSwitches.value.shouldRedactAttachment(doc.id))

        chat.removeTempAttachment(doc.id)
        assertFalse(chat.tempSwitches.value.shouldRedactAttachment(doc.id))

        val draft = chat.prepareTempRedaction("Write to Nora Lind", emptyList())
        assertEquals(0, session.redaction.size)
        assertEquals(0, chat.tempHiddenCount("Write to [NAME_1]"))

        val applied = chat.applyTempRedaction(draft)
        assertEquals("Write to [NAME_1]", applied.first)
        assertEquals(1, chat.tempHiddenCount(applied.first))
        assertEquals("Hi Nora Lind" to true, chat.tempRestoreResult("Hi [NAME_1]"))

        val prevSearch = Prefs.get(app).value.searchBy
        try {
            Prefs.get(app).update { it.copy(searchBy = SearchKind.Searxng.id) }
            chat.refreshTempPrivacy()
            assertTrue(chat.tempPrivacy.value!!.statusLine.contains("SearXNG"))
        } finally {
            Prefs.get(app).update { it.copy(searchBy = prevSearch) }
        }

        chat.newChat()
        assertEquals(0, session.redaction.size)
        assertEquals(0, chat.tempHiddenCount("[NAME_1]"))
        assertEquals("[NAME_1]" to false, chat.tempRestoreResult("[NAME_1]"))
    }
}
