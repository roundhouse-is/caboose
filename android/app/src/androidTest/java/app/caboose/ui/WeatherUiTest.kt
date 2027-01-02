package app.caboose.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.weather.WeatherBuild
import app.caboose.weather.WeatherTool
import app.caboose.weather.WeatherWords
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant

/** The weather card under an answer: one sentence for a screen reader, no step line, the row that opens, and the step behind the source. Invented data. */
class WeatherUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val card = WeatherBuild.card()

    private fun seed(failed: Boolean = false) = runBlocking {
        val now = System.currentTimeMillis()
        AppDb.get(app).dao().let { d ->
            d.clearMessages(); d.clearConversations()
            d.upsert(Conversation(CHAT, "Weather today", now - 60_000, now))
            d.insert(Message(conversationId = CHAT, role = "user", content = "What is the weather today?", createdAt = now - 50_000))
            val steps = if (failed) listOf(ToolStep("w1", WeatherTool.LABEL, "{\"place\":\"Ostrelde\"}", "done", "Weather for Ostrelde, Nordmark from a web search, because MET Norway did not answer. No card is shown, so give the main numbers in the answer and name the site.\n\nSearch results:\n1. Ostrelde weather - https://example.org/ostrelde", 6_600))
            else listOf(ToolStep("w1", WeatherTool.LABEL, "{}", "done", WeatherWords.text(card), 420, weather = card))
            d.insert(Message(conversationId = CHAT, role = "assistant", content = if (failed) "Light rain in Ostrelde this morning, about 4°, then dry after 14:00." else ANSWER,
                createdAt = now - 40_000, toolJson = SavedSteps.encode(steps)))
        }
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), onboarded = true, theme = "light", connectedLine = false) }
    }

    @After fun tidy() = runBlocking { fontScale(1f); AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() } }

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

    private fun chat(theme: String, failed: Boolean = false) {
        seed(failed)
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent { CabooseTheme(theme) { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
        page.runOnIdle { vmChat.open(CHAT) }
        page.waitUntil(10_000) { page.onAllNodesWithText("What is the weather today?").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun theCardIsTheAnswerAndOpens() {
        chat("light")
        page.waitUntil(10_000) { page.onAllNodesWithText(ANSWER).fetchSemanticsNodes().isNotEmpty() }
        val node = page.onNodeWithTag("weather-card").performScrollTo()
        node.assertIsDisplayed()
        // The only step needs no line: the card says where the numbers come from.
        assertEquals(0, page.onAllNodesWithText("Weather for Ostrelde").fetchSemanticsNodes().size)
        val said = page.onAllNodesWithText("Feels like", substring = true).fetchSemanticsNodes().size
        assertEquals("the words are in the one sentence, not read one by one", 0, said)
        // The card has the hours in the form of the phone, 12 or 24.
        val hour24 = android.text.format.DateFormat.is24HourFormat(ctx)
        assertEquals(1, page.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(WeatherWords.spoken(card, Instant.now(), hour24)))).fetchSemanticsNodes().size)
        page.onNodeWithText("Hours and 6 days").scrollOverTheBox(page).performClick()
        page.onNodeWithText("COMING DAYS").performScrollTo().assertIsDisplayed()
        page.onNode(hasText("Rain", ignoreCase = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).scrollOverTheBox(page).performClick()
        assertTrue(page.onAllNodesWithContentDescription("20 percent chance", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals("day row text is cleared for single TalkBack speech", 0, page.onAllNodesWithText("20% chance", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        page.onNode(hasText("Wind", ignoreCase = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).scrollOverTheBox(page).performClick()
        page.onAllNodesWithContentDescription("gusts ", substring = true).onFirst().performScrollTo().assertIsDisplayed()
        page.onNode(hasText("Temperature", ignoreCase = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).scrollOverTheBox(page).performClick()
        val tomorrowShort = WeatherWords.dayShortText(card.days.first().date)
        val tomorrowSpoken = WeatherWords.daySpokenText(card.days.first().date)
        assertEquals("day row text is cleared for single TalkBack speech", 0, page.onAllNodesWithText(tomorrowShort, useUnmergedTree = true).fetchSemanticsNodes().size)
        page.onNodeWithContentDescription(tomorrowSpoken, substring = true).scrollOverTheBox(page).performClick()
        page.onNodeWithText("Show all 24 hours").scrollOverTheBox(page).performClick()
        assertEquals("collapse button text is cleared for single TalkBack speech", 0, page.onAllNodesWithText("Collapse $tomorrowShort", useUnmergedTree = true).fetchSemanticsNodes().size)
        page.onNodeWithContentDescription("Collapse $tomorrowSpoken").scrollOverTheBox(page).performClick()
        page.onNodeWithText(WeatherWords.CREDIT).scrollOverTheBox(page).performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Weather for Ostrelde", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun focusCardAutoExpandsFocusDayInlineWithoutTopNextHours() {
        val focusDay = card.days[3]
        val focused = card.copy(focus = focusDay.date)
        page.setContent {
            CabooseTheme("light") {
                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    WeatherCardView(focused)
                }
            }
        }
        page.onNodeWithText("Hours and 6 days").performScrollTo().performClick()
        assertEquals(0, page.onAllNodesWithText("Next hours", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        page.onNodeWithText(WeatherWords.timelineHeader(focusDay).uppercase()).performScrollTo().assertIsDisplayed()
    }

    @Test fun legacyCardHidesDeadChevronsAndExplainsMissingWind() {
        val legacy = card.copy(
            today = card.today.copy(amountMm = null, gust = null, steps = emptyList()),
            days = card.days.map { it.copy(amountMm = null, gust = null, steps = emptyList()) },
        )
        page.setContent {
            CabooseTheme("light") {
                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    WeatherCardView(legacy)
                }
            }
        }
        page.onNodeWithText("Hours and 6 days").performScrollTo().performClick()
        page.onNodeWithText("Step timelines were not saved in this older forecast.", substring = true).assertIsDisplayed()
        assertEquals(0, page.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed")).fetchSemanticsNodes().size)
        page.onNode(hasText("Wind", ignoreCase = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performScrollTo().performClick()
        page.onNodeWithText("Hourly wind was not saved in this older forecast.").assertIsDisplayed()
    }

    private fun shots(scale: Float, tag: String) {
        fontScale(scale)
        chat("light")
        page.waitUntil(10_000) { page.onAllNodesWithText(ANSWER).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithTag("weather-card").performScrollTo()
        shot("android-chat-card-$tag")
        page.onNodeWithText("Hours and 6 days").scrollOverTheBox(page).performClick()
        page.onNodeWithText("COMING DAYS").performScrollTo()
        shot("android-chat-open-$tag")
        // The place under the last day is behind the message box after a scroll to it, so the way to the end shows the foot with its line.
        page.onNodeWithText(WeatherWords.CREDIT).performScrollTo(); page.waitForIdle()
        page.onNodeWithContentDescription("To the newest message").performClick()
        page.waitForIdle(); page.onNodeWithText(WeatherWords.CREDIT).assertIsDisplayed()
        shot("android-chat-days-$tag")
    }

    private fun failed(scale: Float, tag: String) {
        fontScale(scale)
        chat("light", failed = true)
        page.waitUntil(10_000) { page.onAllNodesWithText("Weather for Ostrelde", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, page.onAllNodes(androidx.compose.ui.test.hasTestTag("weather-card")).fetchSemanticsNodes().size)
        shot("android-failed-$tag")
    }

    /** Live is dark: the card as it stands there, in place of the finished steps. */
    private fun live(scale: Float, tag: String) {
        fontScale(scale)
        page.setContent {
            CabooseTheme("dark") {
                CompositionLocalProvider(LocalC provides DarkC) {
                    Box(Modifier.fillMaxSize().background(DarkC.bg).statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        WeatherCardView(card, listOf(ToolStep("w1", WeatherTool.LABEL, "{}", "done", "", 420, weather = card)), talk = true)
                    }
                }
            }
        }
        assertEquals("the source stands in the head only", 0, page.onAllNodesWithText("Data from MET Norway").fetchSemanticsNodes().size)
        page.onNodeWithText("show").assertDoesNotExist()
        // In the largest text the row is under the edge of the screen. A tap there would reach nothing.
        page.onNodeWithText("Hours and 6 days").performScrollTo().performClick()
        page.onNodeWithText("COMING DAYS").performScrollTo().assertIsDisplayed()
        shot("android-live-card-$tag")
    }

    @Test fun shotsNormal() { if (!shots) return; shots(1f, "normal"); }
    @Test fun shotsLargest() { if (!shots) return; shots(2f, "largest") }
    @Test fun failedNormal() { if (!shots) return; failed(1f, "normal") }
    @Test fun failedLargest() { if (!shots) return; failed(2f, "largest") }
    @Test fun liveNormal() { if (!shots) return; live(1f, "normal") }
    @Test fun liveLargest() { if (!shots) return; live(2f, "largest") }

    private companion object {
        const val CHAT = "weather-today"
        const val ANSWER = "Light rain in Ostrelde until about 14:00, then dry and colder tonight, down to 1°. Take a jacket."
    }
}
