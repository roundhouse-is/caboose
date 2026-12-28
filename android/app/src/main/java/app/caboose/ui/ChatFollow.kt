package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A scroll that lasts longer than this is a person's, since the app's own is one jump. */
private const val LONG_SCROLL_MS = 50L

/** What the thread looked like after a layout: how many items, the end of the last one that shows, its key, and the height it shows in. */
data class ThreadShape(val count: Int, val last: Any?, val end: Int, val height: Int)

/**
 * Whether the thread stays at its end. It does until the reader scrolls back, and again once the reader is at the end, sends a
 * message or has to decide something. Growth that the reader caused, such as opened steps, moves nothing.
 */
class Follow(on: Boolean = true) {
    var on by mutableStateOf(on); private set
    private var shape: ThreadShape? = null
    private var settling = 0L

    fun back() { on = false }
    fun toEnd() { on = true }
    /** The reader's own scrolling has come to rest. */
    fun rested(atEnd: Boolean) { on = atEnd }
    /** Takes the thread as it is now without moving it, after a chat has opened where it was told to. */
    fun park(s: ThreadShape) { shape = s; settling = 0L }

    /** True when the thread must move to its end after this layout. [live] is true while an answer is being written. */
    fun moves(s: ThreadShape, live: Boolean, now: Long): Boolean {
        val was = shape; shape = s
        // A picture or a table of the newest message gets its height a little later than the message itself.
        if (live || was == null || was.count != s.count || was.last != s.last || was.height != s.height) settling = now + SETTLE_MS
        return on && now < settling
    }

    companion object {
        const val SETTLE_MS = 1_200L
        val Saver = Saver<Follow, Boolean>({ it.on }, { Follow(it) })
    }
}

/** Far past the end of any answer, and small enough that the layout does not overflow on it. */
private const val END = 10_000_000

/** The height that the thread shows in, without its margins and the room for what lies over its end. */
internal val androidx.compose.foundation.lazy.LazyListLayoutInfo.free get() = viewportSize.height - beforeContentPadding - afterContentPadding

/** The end of the last message, not its top: a long answer is taller than the screen. */
suspend fun LazyListState.toEnd() { val n = layoutInfo.totalItemsCount; if (n > 0) scrollToItem(n - 1, END) }

private fun LazyListState.atEnd(slop: Int): Boolean {
    val i = layoutInfo; val l = i.visibleItemsInfo.lastOrNull() ?: return true
    return !canScrollForward || (l.index == i.totalItemsCount - 1 && l.offset + l.size - (i.viewportEndOffset - i.afterContentPadding) <= slop)
}

/**
 * Keeps [list] at its end while [Follow.on]. It answers to layouts and not to new messages: a message is in the data before it is
 * in the layout, and the keyboard changes the height with no new message at all. [sent] is the last thing the user sent, [ask] is
 * true while the user has something to approve. [keep] says that the newest message did not come from here, so it moves only a
 * reader who was at the end. [newestAnswer] is where a chat opens: a tall newest answer shows its start, not its tail.
 */
@Composable
fun rememberFollow(list: LazyListState, live: Boolean, sent: Any?, ask: Boolean, chat: String?, keep: () -> Boolean = { false }, newestAnswer: Int = -1): Follow {
    val f = rememberSaveable(saver = Follow.Saver) { Follow() }
    var seen by rememberSaveable { mutableStateOf<String?>(null) }
    var opened by rememberSaveable(chat) { mutableStateOf(false) }
    val key = "$chat/$sent"
    val asking by rememberUpdatedState(ask)
    val gap = -with(LocalDensity.current) { 16.dp.roundToPx() }
    LaunchedEffect(key) { if (seen != key) { seen = key; if (opened && (!keep() || f.on)) { f.toEnd(); list.toEnd() } } }
    LaunchedEffect(ask) {
        if (!ask) return@LaunchedEffect
        val n = snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > 0 }
        f.toEnd()
        list.scrollToItem(n - 1, gap)
    }
    val writing by rememberUpdatedState(live)
    LaunchedEffect(chat, opened, newestAnswer) {
        if (opened) return@LaunchedEffect
        val first = snapshotFlow { list.layoutInfo }.filter { it.totalItemsCount > 0 && it.visibleItemsInfo.isNotEmpty() }.first()
        var atStart = false
        if (asking && first.totalItemsCount > 0) {
            list.scrollToItem(first.totalItemsCount - 1, gap)
        } else if (newestAnswer >= 0 && newestAnswer == first.totalItemsCount - 1) {
            list.scrollToItem(newestAnswer, 0)
            val at = snapshotFlow { list.layoutInfo }.first { li -> li.visibleItemsInfo.any { it.index == newestAnswer } }
            val tall = at.visibleItemsInfo.first { it.index == newestAnswer }.size > at.free
            if (tall) atStart = true else list.toEnd()
        } else {
            list.toEnd()
        }
        withFrameNanos { }
        val s = list.layoutInfo.let { i -> val l = i.visibleItemsInfo.lastOrNull(); ThreadShape(i.totalItemsCount, l?.key, (l?.offset ?: 0) + (l?.size ?: 0), i.free) }
        f.park(s)
        if (atStart) f.back()
        opened = true
    }
    LaunchedEffect(list, opened) {
        if (!opened) return@LaunchedEffect
        snapshotFlow { list.layoutInfo.let { i -> val l = i.visibleItemsInfo.lastOrNull(); ThreadShape(i.totalItemsCount, l?.key, (l?.offset ?: 0) + (l?.size ?: 0), i.free) } }.collect { s ->
            // A waiting approval keeps its heading at the top, not the end of its card under the top bar.
            if (asking) { f.park(s); return@collect }
            if (!f.moves(s, writing, System.currentTimeMillis()) || !list.canScrollForward || list.isScrollInProgress) return@collect
            // A finger on the thread wins over this, and that must not end the watch.
            try { list.toEnd() } catch (e: CancellationException) { currentCoroutineContext().ensureActive() }
        }
    }
    // A scroll that takes time is never ours: ours is one jump. This also covers a screen reader, which scrolls past the hooks below.
    val slop = with(LocalDensity.current) { 24.dp.roundToPx() }
    LaunchedEffect(list) {
        var long = false
        snapshotFlow { list.isScrollInProgress }.collectLatest { moving ->
            if (moving) { delay(LONG_SCROLL_MS); long = true } else if (long) { long = false; f.rested(list.atEnd(slop)); if (f.on) list.toEnd() }
        }
    }
    return f
}

/** Lets go of the end as soon as a finger or a wheel moves back, so the thread does not pull against it. */
@Composable
fun rememberFollowScroll(f: Follow, list: LazyListState): NestedScrollConnection = remember(f, list) {
    object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y > 0 && list.canScrollBackward) f.back()
            return Offset.Zero
        }
    }
}

/** The way back down, shown only while there is something below. */
@Composable
fun JumpDown(f: Follow, list: LazyListState, modifier: Modifier = Modifier) {
    if (f.on || !list.canScrollForward) return
    val scope = rememberCoroutineScope()
    Box(modifier.clip(CircleShape).background(C.bg).border(2.dp, C.edge, CircleShape)) {
        IconBtn(Ic.Down, "To the newest message") { f.toEnd(); scope.launch { list.toEnd() } }
    }
}

/**
 * Lines that come over the thread after it was drawn, such as that the server does not answer. They cover its top and move nothing, so
 * that no button goes away under a finger. A pull brings back what they cover. Lines that were there first stand above the thread.
 * [covers] is false for TalkBack: it reaches only what is in sight, cannot pull further than the first message, and taps no moving place.
 */
class Steady(private val covers: Boolean = true) : NestedScrollConnection {
    /** How much of the thread is covered. */
    var covered by mutableIntStateOf(0); private set
    private var lines = 0
    private var before = -1

    /** For the lines. */
    fun lines(): Modifier = Modifier.layout { m, c -> val p = m.measure(c); lines = p.height; layout(p.width, p.height) { p.place(0, 0) } }
    /** For the thread, which is measured after them. */
    fun thread(): Modifier = Modifier.clipToBounds().layout { m, c ->
        val was = Snapshot.withoutReadObservation { covered }
        if (covers && before >= 0 && lines != before) covered = (was + lines - before).coerceIn(0, lines)
        before = lines
        val p = m.measure(c.copy(minHeight = c.maxHeight + covered, maxHeight = c.maxHeight + covered))
        layout(p.width, c.maxHeight) { p.place(0, -covered) }
    }.nestedScroll(this)

    /** Before the thread goes to a place at its top. */
    fun free() { covered = 0 }
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val by = available.y.toInt().coerceIn(0, covered); covered -= by
        return Offset(0f, by.toFloat())
    }
}
