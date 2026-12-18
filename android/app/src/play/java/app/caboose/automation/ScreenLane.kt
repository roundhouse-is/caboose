package app.caboose.automation

import android.content.Context
import androidx.compose.runtime.Composable
import app.caboose.agent.ToolDef

/** The play flavor has no such lane: every answer is empty, and nothing is declared, shown or mentioned. */
object ScreenLane {
    const val available = false
    val intents: List<Pair<String, Regex>> = emptyList()
    val phoneTools: List<String> = emptyList()
    @Suppress("UNUSED_PARAMETER") fun tools(ctx: Context, chat: String, first: Boolean, temporary: Boolean): List<ToolDef> = emptyList()
    @Suppress("UNUSED_PARAMETER") fun rounds(tool: String, ctx: Int, resultChars: Int): Int = 0

    @Suppress("UNUSED_PARAMETER") fun question(chat: String, open: Boolean) {}
    @Suppress("UNUSED_PARAMETER") fun answered(chat: String) {}

    @Suppress("UNUSED_PARAMETER") fun state(ctx: Context): String = ""
    @Suppress("UNUSED_PARAMETER") fun open(ctx: Context) {}
    @Suppress("UNUSED_PARAMETER") fun stepTitle(s: app.caboose.agent.ToolStep): String? = null

    @Composable
    fun SettingsRow() {}

    @Composable
    fun TaskCard(@Suppress("UNUSED_PARAMETER") chat: String? = null) {}
}
