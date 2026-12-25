package app.caboose.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderState
import app.caboose.folders.HealthWords
import app.caboose.folders.PaperLock
import app.caboose.folders.PrivatePapers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The words of a private paper, the same on the iPhone. See docs/design/private-papers.md. */
internal object PrivateWords {
    const val MAKE = "Make private"; const val MAKE_NOTE = "Opens only with your screen lock"
    const val BACK = "Not private any more"; const val BACK_NOTE = "Opens without the lock again"
    const val DONE = "Private. It opens with your screen lock."; const val UNDONE = "Not private any more."
    const val PRIVATE = "Private"; const val UNLOCK = "Unlock private papers"; const val PHOTO = "Photo"
    const val NO_LOCK = "A private paper opens with the lock of your phone. This phone has none."
    const val OFF = "The lock is off"; const val OFF_LINE = "Private papers use it, and Your health does too."; const val TURN_ON = "Turn it on"; const val NOT_NOW = "Not now"
    const val UNREADABLE = "The file could not be read, so nothing was changed."
    /** "Private, PDF, 2 pages". */
    fun line(rest: String) = listOf(PRIVATE, rest).filter { it.isNotBlank() }.joinToString(", ")
    /** What a screen reader says of a paper that is shut. */
    fun locked(name: String) = "${name.trimEnd('.')}. Private, locked. Opens with your screen lock."
}

/** Makes papers private on one page, and takes it back. Null in [LocalPrivacy] where that is not offered: in a temporary chat, and in Your health, which is locked as a whole. */
internal class Privacy(private val ctx: Context, private val scope: CoroutineScope, private val undo: suspend (String) -> Boolean) {
    /** Which sheet stands before the word: the phone has no lock, or the lock of the app is off. */
    enum class Before { NO_LOCK, OFF }
    var before by mutableStateOf<Before?>(null)
    private var waiting: (() -> Unit)? = null

    /** The entry of a menu for a paper that is [on]. [keys] are its files, read away from the main thread. [close] shuts it where it is open. */
    fun action(on: Boolean, close: () -> Unit = {}, keys: suspend () -> List<PrivatePapers.Key>): MsgAction =
        if (on) MsgAction(PrivateWords.BACK, note = PrivateWords.BACK_NOTE) { AppLockUi.unlocked(ctx, true, PrivateWords.UNLOCK) { say(false, keys) } }
        else MsgAction(PrivateWords.MAKE, note = PrivateWords.MAKE_NOTE) { make { close(); say(true, keys) } }

    private fun make(mark: () -> Unit) {
        waiting = mark
        before = if (!AppLock.hasScreenLock(ctx)) Before.NO_LOCK else if (!Prefs.get(ctx).value.lockOn) Before.OFF else null
        if (before == null) go()
    }
    /** Back from the settings of the phone. With a screen lock there the question goes on, at what is still missing. */
    fun look() { if (before == Before.NO_LOCK) waiting?.let(::make) }
    /** The lock is there now. */
    fun go() { before = null; waiting?.invoke(); waiting = null }
    fun stop() { before = null; waiting = null }
    private fun say(on: Boolean, keys: suspend () -> List<PrivatePapers.Key>) { scope.launch {
        val l = withContext(Dispatchers.IO) { runCatching { keys() }.getOrNull() }.orEmpty()
        if (l.isEmpty()) { undo(PrivateWords.UNREADABLE); return@launch }
        val back = PrivatePapers.say(ctx, l, on)
        if (undo(if (on) PrivateWords.DONE else PrivateWords.UNDONE)) back()
    } }
}

internal val LocalPrivacy = staticCompositionLocalOf<Privacy?> { null }

/** What a page of a bill shows of its [papers] now, of which some are [covered]. It follows the lock and the setting that turns it off. */
@Composable
internal fun paperPage(papers: List<Long>, covered: Set<Long>): PaperLock.Page {
    val on by Prefs.get(LocalContext.current).flow.collectAsState(); val shut = AppLockUi.hides(papers.any { it in covered })
    return PaperLock.page(papers, covered, shut && on.lockOn)
}

/** The one of a page. [undo] says a line with Undo beside it, and is true when that was tapped. */
@Composable
internal fun rememberPrivacy(undo: suspend (String) -> Boolean): Privacy {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val p = remember(ctx, scope) { Privacy(ctx, scope, undo) }
    LifecycleResumeEffect(p) { p.look(); onPauseOrDispose { } }
    when (p.before) {
        Privacy.Before.NO_LOCK -> PickSheet(HealthWords.SET_LOCK_FIRST, p::stop, caps = false) {
            Text(PrivateWords.NO_LOCK, style = T.body, color = C.text)
            ButtonPair { OutlineButton(PrivateWords.NOT_NOW, onClick = p::stop); PrimaryButton(HealthWords.OPEN_SETTINGS) { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } } }
        }
        Privacy.Before.OFF -> PickSheet(PrivateWords.OFF, p::stop, caps = false) {
            Text(PrivateWords.OFF_LINE, style = T.body, color = C.text)
            ButtonPair { OutlineButton(PrivateWords.NOT_NOW, onClick = p::stop); PrimaryButton(PrivateWords.TURN_ON) { Prefs.get(ctx).update { it.copy(lockOn = true) }; p.go() } }
        }
        null -> {}
    }
    return p
}

/** True for a file that asks, also after a word that comes while it is on the page. */
@Composable internal fun asks(f: File, medical: Boolean = false): Boolean = LocalContext.current.let { PrivatePapers.asks(it, f, medical) }
/** What the person said about each paper of [state], asked again only when a paper or a word changes: it goes through the text of every paper. */
@Composable internal fun said(state: FolderState, files: List<FolderFile>): Map<Long, Boolean> { val ctx = LocalContext.current; return remember(state, files, PrivatePapers.turn) { PrivatePapers.said(ctx, state, files) } }

/** Stands in the place of a picture or of words that are under the lock. It says what it is, and nothing of what is in it. */
@Composable
internal fun LockTile(name: String, modifier: Modifier = Modifier, says: String = name, onClick: (() -> Unit)? = null) =
    BoxWithConstraints(modifier.background(C.surface2).then(if (onClick != null) Modifier.focusRing(CardShape).clickable(onClickLabel = "unlock and open", role = Role.Button, onClick = onClick) else Modifier)
        .clearAndSetSemantics { contentDescription = PrivateWords.locked(says); if (onClick != null) { role = Role.Button; onClick("unlock and open") { onClick(); true } } }, contentAlignment = Alignment.Center) {
        val small = maxWidth < 80.dp
        Column(Modifier.padding(if (small) 4.dp else 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Ic.Lock, null, tint = C.text, modifier = Modifier.size(iconSize(24)))
            if (!small && name.isNotEmpty()) Text(name, style = T.bold, color = C.text, textAlign = TextAlign.Center)
            if (!small) Text(PrivateWords.PRIVATE, style = T.small, color = C.text2, textAlign = TextAlign.Center)
        }
    }
