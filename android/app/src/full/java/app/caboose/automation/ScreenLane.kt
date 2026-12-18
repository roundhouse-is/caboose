package app.caboose.automation

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolStep
import app.caboose.ui.C
import app.caboose.ui.Lamp
import app.caboose.ui.OutlineButton
import app.caboose.ui.Panel
import app.caboose.ui.ButtonPair
import app.caboose.ui.rememberWin
import app.caboose.ui.PrimaryButton
import app.caboose.ui.Stencil
import app.caboose.ui.T
import app.caboose.ui.TextAction
import app.caboose.ui.Track
import app.caboose.ui.TrackStop
import kotlinx.coroutines.delay

/** The time on the lane is shown in whole minutes, so a look every few seconds keeps it right. */
private const val LANE_TICK_MS = 5_000L

/** What the shared code may ask of the screen lane. The play flavor answers the same calls with nothing. */
object ScreenLane {
    const val available = true
    /** Words that bring the lane's tool into a chat. */
    val intents: List<Pair<String, Regex>> = listOf(ScreenTool.NAME to ScreenTool.intent)
    /** What the Phone mode adds. */
    val phoneTools: List<String> = listOf(ScreenTool.NAME)

    /** The tool for this chat, or none. [first]: the chat has no reply yet. */
    fun tools(ctx: Context, chat: String, first: Boolean, temporary: Boolean): List<ToolDef> {
        val store = ScreenStore.get(ctx)
        val on = ScreenHub.live.value != null && store.data.value.consented
        return if (store.offers(chat, first, temporary, on)) listOf(ScreenTool.def) else emptyList()
    }

    /** Rounds this turn may take after a call to [tool], or 0 when the ordinary limit holds. */
    fun rounds(tool: String, ctx: Int, resultChars: Int): Int = if (tool == ScreenTool.NAME) ScreenTool.rounds(ctx, resultChars) else 0

    /** [chat] asks the user something, or has the answer. The user may be in the app this lane drives. */
    fun question(chat: String, open: Boolean) { ScreenHub.running()?.question(chat, open) }
    /** [chat] has written its answer. */
    fun answered(chat: String) { ScreenHub.running()?.answered(chat) }

    /** On or off, for the Settings list. */
    fun state(ctx: Context): String = if (ScreenHub.live.value != null && ScreenStore.get(ctx).data.value.consented) "On" else "Off"
    fun open(ctx: Context) = ctx.startActivity(Intent(ctx, ScreenConsentActivity::class.java))

    @Composable
    fun SettingsRow() {
        val ctx = LocalContext.current
        val live by ScreenHub.live.collectAsState()
        val data by remember { ScreenStore.get(ctx) }.data.collectAsState()
        val on = live != null && data.consented
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { open(ctx) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(if (on) C.green else C.text3)
            Text("Screen control", style = T.bold, color = C.text, modifier = Modifier.weight(1f))
            Stencil(if (on) "On" else "Off")
        }
    }

    /** Short route-aware summary for a saved [ToolStep] of the screen tool. */
    fun stepTitle(s: ToolStep): String? {
        if (s.name != ScreenTool.NAME) return null
        val first = s.result.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (first.isEmpty()) return null
        return when {
            first.endsWith(" (direct route).") -> first.removeSuffix(" (direct route).")
            first.contains("Used the screen") -> "Used the screen"
            first.startsWith("Opened ") -> "Used the screen: " + first.removeSuffix(".")
            else -> null
        }
    }

    /** The task as the chat shows it: state, steps and a Stop. The steps also stay in the thread as tool steps. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun TaskCard(chat: String? = null) {
        val ctx = LocalContext.current
        val engine = remember { ScreenHub.engine(ctx) }
        val ui by engine.ui.collectAsState()
        if (!ui.showCard(chat.orEmpty())) return
        var now by remember { mutableStateOf(System.currentTimeMillis()) }
        LaunchedEffect(ui.startedAt, ui.cardDone) { if (!ui.cardDone) while (true) { now = System.currentTimeMillis(); delay(LANE_TICK_MS) } }
        var open by remember { mutableStateOf(false) }
        // The text gives way and scrolls, so that Stop and the box below stay whole on a small screen with large text.
        val win = rememberWin()
        val high = LocalConfiguration.current.screenHeightDp.dp * if (win.bigFont) 0.62f else 0.5f
        val direct = ui.route?.kind == RouteKind.Direct
        val done = ui.cardDone
        val tag = ui.cardTag
        val lamp = if (done) C.green else C.amber
        val border = if (done) C.green else C.amber
        Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).heightIn(max = high), border = border) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val headerText = if (direct) "Direct route" else "Using ${ui.app.ifBlank { "an app" }}"
                    val spoken = if (direct) "${ui.route?.line.orEmpty()}. $tag" else "Using ${ui.app}. $tag"
                    Row(
                        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; contentDescription = spoken },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Lamp(lamp, pulse = !done && ui.mode == ScreenMode.Running)
                        FlowRow(
                            Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Stencil(headerText, color = C.text)
                            Stencil(tag)
                        }
                    }
                    when (ui.route?.kind) {
                        RouteKind.Direct -> {
                            Text(ui.route!!.line, style = T.bold, color = C.text)
                            Text("Opened directly without screen control.", style = T.small, color = C.text2)
                        }
                        RouteKind.Fallback -> {
                            Text("Used the screen", style = T.bold, color = C.text)
                            Text(ui.route!!.line.removePrefix("Used the screen. ").ifBlank { "Fell back to screen control." }, style = T.small, color = C.text2)
                            Text(if (now - ui.startedAt > 180_000) "Step ${ui.step}. Taking longer than expected." else "Step ${ui.step}. About 1 to 2 minutes. You can leave. Stop is on the overlay.", style = T.small, color = C.text2)
                        }
                        RouteKind.Screen, null -> {
                            Text(if (now - ui.startedAt > 180_000) "Step ${ui.step}. Taking longer than expected." else "Step ${ui.step}. About 1 to 2 minutes. You can leave. Stop is on the overlay.", style = T.small, color = C.text2)
                        }
                    }
                    if (ui.trace.isNotEmpty()) {
                        Track {
                            ui.trace.takeLast(if (open) 12 else 3).forEach { s ->
                                TrackStop(when (s.state) { "running" -> C.amber; "done" -> C.green; "failed" -> C.accent; else -> C.text3 }) {
                                    Text(s.label().take(140) + "  " + if (s.ms > 0) "%.1fs".format(s.ms / 1000f) else s.state, style = T.mono, color = C.text2)
                                }
                            }
                        }
                        if (ui.trace.size > 3) TextAction(if (open) "Hide steps" else "Show steps") { open = !open }
                    }
                }
                if (ui.showStop) {
                    ButtonPair {
                        if (ui.mode == ScreenMode.Yours) OutlineButton("Hand back") { engine.handBack() }
                        PrimaryButton("Stop", spoken = "Stop Caboose") { engine.stop(toApp = false) }
                    }
                }
            }
        }
    }
}
