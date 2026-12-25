package app.caboose.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import app.caboose.folders.FolderStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The navigation of the Chat tab: the list is the root, the open chat is above it, and other tabs keep it as it was left. */
object ChatNav {
    const val CHATS = "chats"
    const val CHAT = "chat"
    const val NEW_FOLDER = "new-folder"

    /** NavHost fades screens over 700 ms by default, which holds the old screen on show for most of a second on back. */
    const val FADE_MS = 120

    /**
     * A back swipe plays this transition at the pace of the finger, and on release the rest of it. Navigation's own default shrinks
     * the page with a spring and never fades it, so after the release the shrunk page stays on show for about 300 ms and is then cut.
     */
    const val SWIPE_MS = 200

    fun current(nav: NavController): String = nav.currentDestination?.route ?: CHATS

    private fun has(nav: NavController, route: String) = runCatching { nav.getBackStackEntry(route) }.isSuccess

    /**
     * How often the person went elsewhere: a notice opened a chat, or a tap led to the list of chats or to a tab. What was half done ends
     * then. A new folder loses its page on the way back; what lies over a page that stays, see [TidyHeld], ends by this count.
     */
    var elsewhere by mutableIntStateOf(0)
        private set

    /** App start: a new chat over the list. */
    fun startChat(nav: NavController) {
        if (current(nav) == CHATS && !has(nav, CHAT)) nav.navigate(CHAT) { launchSingleTop = true }
    }

    /** Opens a chat over what is there, so back returns to where it came from. Already in a chat, its content changes in place. */
    fun goChat(nav: NavController) {
        if (current(nav) != CHAT) nav.navigate(CHAT) { launchSingleTop = true }
    }

    /** A notice, a widget or Share builds the list under the chat. */
    fun noticeChat(nav: NavController) {
        elsewhere++
        if (!has(nav, CHATS)) nav.navigate(CHATS) { popUpTo(0) { inclusive = true }; launchSingleTop = true }
        if (current(nav) == CHAT) nav.popBackStack(CHATS, inclusive = false, saveState = false)
        nav.navigate(CHAT) { popUpTo(CHATS) { inclusive = false }; launchSingleTop = true }
    }

    /**
     * Opens a folder over what is there. Single top only for the folder already on top, since Navigation would otherwise swap the
     * arguments of the top entry: an order opened from Your shopping would take its place and back would skip it.
     */
    fun openFolder(nav: NavController, id: Long, at: String = "") {
        val top = nav.currentBackStackEntry
        val same = top?.destination?.route?.startsWith("folder/") == true && top.arguments?.getString("id")?.toLongOrNull() == id
        nav.navigate("folder/$id?at=$at") { launchSingleTop = same }
    }

    /** A place to see to something and come back from. What is half done under it stays open: a new folder, or a document over a chat. */
    fun detour(route: String) = route == NEW_FOLDER || route == "settings" || route.startsWith("settings/") || route.startsWith("server/")

    /**
     * Keeps the page of the new folder and [start] together. A start opens the page, and the page without a start goes. When the page is
     * taken off the way back, by a notice that opens a chat or by another tab, the start ends with it, so it does not come up later.
     */
    suspend fun holdStart(nav: NavController, start: MutableStateFlow<FolderStart?>): Unit = coroutineScope {
        var there = has(nav, NEW_FOLDER)
        var left = false
        // A folder that is being made goes on without its page, and opens when it is there.
        fun end() { if (left && start.value?.line?.isEmpty() == true) start.value = null }
        launch {
            nav.currentBackStackEntryFlow.collect {
                val now = has(nav, NEW_FOLDER)
                if (there && !now && start.value != null) left = true
                there = now
                end(); closeStarted(nav, start.value)
            }
        }
        start.collect { s ->
            if (s == null) { left = false; closeStarted(nav, null) } else if (left) end()
            else if (!has(nav, NEW_FOLDER)) nav.navigate(NEW_FOLDER) { launchSingleTop = true }
        }
    }

    /** The page of a new folder that is made or closed is no place to go back to. */
    fun closeStarted(nav: NavController, start: FolderStart?) { if (start == null && current(nav) == NEW_FOLDER) nav.popBackStack() }

    /** The list, removing anything above it. */
    fun toChatList(nav: NavController) {
        elsewhere++
        if (current(nav) == CHATS) return
        if (!nav.popBackStack(CHATS, inclusive = false, saveState = false)) nav.navigate(CHATS) { popUpTo(0) { inclusive = true }; launchSingleTop = true }
    }

    /** Tapping the Chat tab: from a chat it goes to the list; elsewhere it returns to the chat if that is how the tab was left. */
    fun toChatTab(nav: NavController) {
        val cur = current(nav)
        if (cur == CHAT) { toChatList(nav); return }
        if (has(nav, CHAT)) { elsewhere++; nav.popBackStack(CHAT, inclusive = false, saveState = true); return }
        toChatList(nav)
    }

    /** A top-level tab over the Chat tab as it was left: list or open chat. */
    fun toTab(nav: NavController, route: String) {
        if (current(nav) == route) return
        elsewhere++
        val anchor = if (has(nav, CHAT)) CHAT else CHATS
        nav.navigate(route) {
            popUpTo(anchor) { inclusive = false; saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
}

/** The app's NavHost: screens swap with a short fade, forward and back alike; a back swipe shrinks the page and fades it out. */
@Composable
fun CabooseNavHost(nav: androidx.navigation.NavHostController, startDestination: String, modifier: Modifier = Modifier, builder: NavGraphBuilder.() -> Unit) {
    val into: EnterTransition = fadeIn(tween(ChatNav.FADE_MS)); val out: ExitTransition = fadeOut(tween(ChatNav.FADE_MS))
    // The page keeps most of its colour while the finger moves, and fades only on the way out.
    val swipeOut: ExitTransition = scaleOut(tween(ChatNav.SWIPE_MS), targetScale = 0.9f) + fadeOut(tween(ChatNav.SWIPE_MS, easing = CubicBezierEasing(0.7f, 0f, 1f, 1f)))
    val swipeIn: EnterTransition = fadeIn(tween(ChatNav.SWIPE_MS))
    NavHost(nav, startDestination, modifier, enterTransition = { into }, exitTransition = { out }, popEnterTransition = { into }, popExitTransition = { out },
        predictivePopEnterTransition = { swipeIn }, predictivePopExitTransition = { swipeOut }, builder = builder)
}
