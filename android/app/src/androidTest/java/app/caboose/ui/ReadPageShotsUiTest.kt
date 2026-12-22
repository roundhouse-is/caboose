package app.caboose.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.ReadOut
import app.caboose.agent.ToolStep
import app.caboose.audio.AudioStore
import app.caboose.browser.ReadPageCard
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Shots of a page read aloud in the chat and of a page that was only a form. Invented data. */
class ReadPageShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val harbor = "https://example.org/harbour"
    private val signin = "https://example.org/signin"

    @After fun tidy() {
        runBlocking {
            fontScale(1f)
            AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() }
            File(ctx.filesDir, "read-page-harbour.wav").delete()
        }
    }

    private fun fontScale(value: Float) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $value")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - value) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "font_scale $value" }; SystemClock.sleep(40) }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun seed(theme: String, player: Boolean) = runBlocking {
        val now = System.currentTimeMillis()
        AppDb.get(app).dao().let { d ->
            d.clearMessages(); d.clearConversations()
            d.upsert(Conversation(CHAT, if (player) "Harbour news" else "Sign in page", now - 60_000, now))
            if (player) {
                val wav = File(ctx.filesDir, "read-page-harbour.wav")
                wav.writeBytes(AudioStore.wav(ByteArray(16_000 * 2 * 3), 16_000))
                d.insert(Message(conversationId = CHAT, role = "user", content = "Read me $harbor", createdAt = now - 50_000))
                d.insert(Message(conversationId = CHAT, role = "assistant", content = "Harbour news", createdAt = now - 40_000,
                    kind = "audio", mediaPath = wav.absolutePath, made = ReadOut.note(ReadOut.Source.Page(harbor))))
                d.insert(Message(conversationId = CHAT, role = "assistant", content = "Playing the article.", createdAt = now - 30_000))
            } else {
                d.insert(Message(conversationId = CHAT, role = "user", content = "Read me $signin", createdAt = now - 50_000))
                val step = ToolStep("read-1", "web_fetch", """{"url":"$signin"}""", status = "failed", ms = 520,
                    result = "Error: Could not read the page at $signin: It needs a sign-in. Search results are not this page and must not be presented as it. Say one short sentence; the card offers Open in browser.",
                    readPage = ReadPageCard.failed(signin, detail = "It needs a sign-in."))
                d.insert(Message(conversationId = CHAT, role = "assistant", content = "I could not read that page.", createdAt = now - 40_000, toolJson = SavedSteps.encode(listOf(step))))
            }
        }
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), onboarded = true, theme = theme, connectedLine = false) }
    }

    private fun render(theme: String, scale: Float, tag: String, player: Boolean) {
        fontScale(scale)
        seed(theme, player)
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app); vmChat = ChatVm(app, SavedStateHandle()) }
        page.setContent { CabooseTheme(theme) { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
        page.runOnIdle { vmChat.open(CHAT) }
        if (player) {
            page.waitUntil(10_000) { page.onAllNodesWithText("Harbour news", substring = true).fetchSemanticsNodes().isNotEmpty() }
            runCatching { page.onNodeWithText("Harbour news", substring = true).performScrollTo() }
            shot("android-player-$tag")
        } else {
            page.waitUntil(10_000) { page.onAllNodesWithText("Open in browser", substring = true).fetchSemanticsNodes().isNotEmpty() }
            page.onAllNodesWithText("Open in browser", substring = true)[0].performScrollTo()
            shot("android-could-not-$tag")
        }
    }

    @Test fun playerNormalLight() { if (shots) render("light", 1f, "normal-light", true) }
    @Test fun playerNormalDark() { if (shots) render("dark", 1f, "normal-dark", true) }
    @Test fun playerLargestLight() { if (shots) render("light", 2f, "largest-light", true) }
    @Test fun playerLargestDark() { if (shots) render("dark", 2f, "largest-dark", true) }
    @Test fun failedNormalLight() { if (shots) render("light", 1f, "normal-light", false) }
    @Test fun failedNormalDark() { if (shots) render("dark", 1f, "normal-dark", false) }
    @Test fun failedLargestLight() { if (shots) render("light", 2f, "largest-light", false) }
    @Test fun failedLargestDark() { if (shots) render("dark", 2f, "largest-dark", false) }

    private companion object { const val CHAT = "read-page-shots" }
}
