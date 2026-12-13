package app.caboose.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.caboose.agent.Caps

/** Runs keyboard shortcuts and draws the palette. [register] hands the activity the function its key events go to. */
@Composable
fun KeyHost(win: Win, route: String, caps: Caps, chat: ChatVm, live: LiveVm, panel: PanelState, palette: MutableState<Boolean>, nav: NavController,
    newChat: () -> Unit, goChat: () -> Unit, goDest: (Dest) -> Unit, register: (((Shortcut) -> Boolean)?) -> Unit) {
    val focus = LocalFocusManager.current
    val view = LocalView.current
    val messages by chat.messages.collectAsStateWithLifecycle()

    /** Whether the key was used up. One that was not goes on to the view. */
    fun run(k: Shortcut): Boolean {
        // Back would leave the app from Chat and end the call in Live, which is not what Esc asks for.
        if (!k.worksIn(route)) return k == Shortcut.Escape
        when (k) {
            Shortcut.Palette -> palette.value = true
            Shortcut.NewChat -> newChat()
            Shortcut.Composer -> { if (route != "chat" && !(route == "library" && win.split)) goDest(Dest.Chat); ComposerFocus.wanted.value = true }
            Shortcut.Details -> if (route == "chat") panel.toggle(win, messages.isNotEmpty())
            Shortcut.Mute -> live.toggleMute()
            Shortcut.Look -> if (caps.vision && live.look.state.value.camera) live.look.look()
            Shortcut.Escape -> when {
                view.onCheckIsTextEditor() -> focus.clearFocus()
                route == "chat" -> if (PanelRules.shown(win, panel.docked, messages.isNotEmpty())) panel.docked = false
                route == "settings" || route == SERVER_ROUTE -> nav.popBackStack()
                else -> return false
            }
            else -> k.dest?.let { if (it != Dest.Live || caps.live) goDest(it) }
        }
        return true
    }
    SideEffect { register(::run) }
    DisposableEffect(Unit) { onDispose { register(null) } }

    if (palette.value && route != "live") Palette(caps.live, caps.skills, onRun = { id ->
        palette.value = false
        when {
            id.startsWith(PaletteLogic.CHAT_PREFIX) -> { chat.open(id.removePrefix(PaletteLogic.CHAT_PREFIX)); goChat() }
            id == PaletteLogic.SETTINGS || id == PaletteLogic.SKILLS -> nav.navigate(id) { launchSingleTop = true }
            id == PaletteLogic.TEMPORARY -> { chat.newTemporaryChat(); chat.clearDraft(); goChat() }
            id == Shortcut.Details.name -> { if (route != "chat") goDest(Dest.Chat); panel.toggle(win, messages.isNotEmpty()) }
            else -> run(Shortcut.valueOf(id))
        }
    }) { palette.value = false }
}
