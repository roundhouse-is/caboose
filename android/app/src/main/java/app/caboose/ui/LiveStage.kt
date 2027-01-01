package app.caboose.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Who gets the height of Live between the head and the buttons, once a word was said. The words start at one place and the cards stand on
 * the buttons, so neither pushes the other. Both phones follow it: `live-room.json` holds them to the same numbers.
 */
internal object LiveRoom {
    const val GAP = 14f
    /** Under this height of the window the turntable is smaller and the words keep fewer lines. */
    internal const val LOW = 700f
    /** What is lower than this shows nothing of a card. */
    private const val LEAST = 48f
    /** The turntable beside the words. In the largest text it goes. */
    fun dial(window: Float, big: Boolean) = if (big) 0f else if (window < LOW) 72f else 96f
    /** So many lines of the words stay in sight whatever card stands under them, as long as there is room for it. */
    fun lines(window: Float) = if (window < LOW) FEW else 3
    /** What a card that asks needs to say what the yes is for, over its buttons. */
    private const val NEEDS = 250f
    private const val FEW = 2

    /** [picture] is false when the turntable, or the picture of the camera, gives way. [top] is where the words start. */
    data class Place(val picture: Boolean, val top: Float, val words: Float, val rest: Float)

    private fun top(picture: Float, tag: Float) = max(picture, tag).let { if (it > 0) it + GAP else 0f }
    /** The most that a card that asks may have. Then its own words scroll, and its buttons stay whole. In the largest text it may have all of the room, or the day and the time would not be seen. */
    fun most(room: Float, tag: Float, line: Float, big: Boolean) = (room - top(0f, tag)).let { max(it - GAP - FEW * line, if (big) it else min(it, NEEDS)) }

    /** [tag] is the height of the state and of what the person said, beside the [picture]. [asks] is the card that asks, [rest] are the other ones. */
    fun place(room: Float, picture: Float, tag: Float, line: Float, lines: Int, asks: Float, rest: Float): Place {
        val pin = if (asks > 0) asks + GAP else 0f
        fun left(p: Boolean) = room - top(if (p) picture else 0f, tag) - pin
        val ways = listOfNotNull(true to lines, true to FEW, (false to FEW).takeIf { asks > 0 })
        val (shown, n) = ways.firstOrNull { (p, n) -> left(p) >= n * line } ?: ways.last()
        val more = min(rest, left(shown) - n * line - GAP).let { if (it < min(rest, LEAST)) 0f else it }
        return Place(shown, top(if (shown) picture else 0f, tag), max(0f, left(shown) - if (more > 0) more + GAP else 0f).let { if (it < line && asks > 0) 0f else it }, more)
    }
}

private const val MOVE_MS = 300
private val Move = CubicBezierEasing(.2f, .7f, .2f, 1f)

/**
 * The middle of Live. Before the first word ([up] is false) the turntable is large and [words] have all of the room. With it the turntable
 * goes to the top left, once. [picture] stands in its place. [dial] draws it in the size that it is given, and [start] is its first size.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveStage(
    up: Boolean, still: Boolean, big: Boolean, start: Dp, small: Dp, line: Dp, lines: Int, scroll: ScrollState, modifier: Modifier = Modifier,
    dial: (@Composable (Dp) -> Unit)?, picture: (@Composable () -> Unit)?, tag: @Composable () -> Unit, words: @Composable () -> Unit, rest: @Composable () -> Unit, pin: @Composable () -> Unit,
) {
    val gone by animateFloatAsState(if (up) 1f else 0f, if (still) snap() else tween(MOVE_MS, easing = Move), label = "dial")
    // The words come where the turntable has left.
    val seen = Modifier.graphicsLayer { alpha = if (up) ((gone - 0.85f) / 0.15f).coerceIn(0f, 1f) else 1f }
    // In large text a card with a field needs all of what the keyboard leaves.
    val types = big && WindowInsets.isImeVisible
    Layout({
        Box { if (picture != null) picture() else if (dial != null) androidx.compose.ui.unit.lerp(start, small, gone).let { if (it > 0.dp) dial(it) } }
        Box(seen) { if (up && !types) tag() }
        Box(seen.testTag("live-words")) { if (!types) words() }
        Box(Modifier.testTag("live-cards")) { if (up) rest() }
        Box { if (up) pin() }
    }, modifier.clipToBounds()) { (dials, tags, wordings, rests, pins), c ->
        val w = c.maxWidth; val h = c.maxHeight; val loose = Constraints(maxWidth = w, maxHeight = h)
        val d = dials.measure(loose); val gap = (LiveRoom.GAP + 2).dp.roundToPx()
        if (!up) {
            val t = wordings.measure(Constraints.fixed(w, h)); listOf(tags, rests, pins).forEach { it.measure(loose) }
            return@Layout layout(w, h) { t.place(0, 0); if (picture == null) d.place((w - d.width) / 2, START_TOP.roundToPx() - scroll.value) else d.place(0, 0) }
        }
        val own = if (picture != null) d.width else small.roundToPx()
        val beside = max(0, if (own > 0) w - own - gap else w)
        // While it moves the turntable is larger than its place.
        // The picture of the camera keeps the place of the turntable with its bar, so the words stay where they are.
        val high = max(if (picture != null) d.height else 0, if (small > 0.dp) (small + if (still) LEVEL_DP.dp else 0.dp).roundToPx() else 0)
        fun Int.f() = this / density
        val room = h.f(); val guess = tags.minIntrinsicHeight(beside).f()
        // Where the card needs it the picture goes, and the state has the whole width.
        val p = pins.measure(loose.copy(maxHeight = min(h, (LiveRoom.most(room, tags.minIntrinsicHeight(w).f(), line.value, big) * density).toInt())))
        val shown = LiveRoom.place(room, high.f(), guess, line.value, lines, p.height.f(), 0f).picture
        // Without the picture beside it the state has the whole width.
        val g = tags.measure(Constraints(maxWidth = if (shown) beside else w, maxHeight = h)); val tall = g.height.f()
        fun place(rest: Float) = LiveRoom.place(room, if (shown) high.f() else 0f, tall, line.value, lines, p.height.f(), rest)
        val r = rests.measure(loose.copy(maxHeight = (place(room).rest * density).toInt()))
        val at = place(r.height.f()); val top = (at.top * density).roundToInt()
        val t = wordings.measure(Constraints.fixed(w, (at.words * density).toInt()))
        val strip = max(0, top - (LiveRoom.GAP * density).roundToInt())
        layout(w, h) {
            if (shown) d.place(if (picture != null) 0 else lerp((w - d.width) / 2, 0, gone), if (picture != null) 0 else lerp(START_TOP.roundToPx(), liveDialTop(strip, high, d.height), gone))
            g.place(if (shown && own > 0) own + gap else 0, (strip - g.height) / 2)
            t.place(0, top)
            if (at.rest > 0) r.place(0, h - p.height - (if (p.height > 0) (LiveRoom.GAP * density).roundToInt() else 0) - r.height)
            p.place(0, h - p.height)
        }
    }
}
private val FADE = 28.dp
private val SIGN = 28.dp
/** Free under the arrow, so that a slip on it does not reach the yes of the card. */
private val AIR = 8.dp
/** So far the arrow stands over the edge where the words fade out, or a small card would show less of them. */
private val OVER = 6.dp

/** [content] scrolls when it has less room than it needs. Then an arrow under it says that there is more, and goes on by a page. */
@Composable
internal fun ScrollsWithSign(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState(); val scope = rememberCoroutineScope()
    Layout({
        Column(Modifier.fades(scroll).verticalScroll(scroll), content = content)
        val end = scroll.value >= scroll.maxValue
        Box(Modifier.fillMaxWidth().height(SIGN).clickable(role = Role.Button) { scope.launch { scroll.animateScrollTo(if (end) 0 else min(scroll.maxValue, scroll.value + scroll.viewportSize * 3 / 4)) } }
            .semantics { contentDescription = if (end) "Back to the top" else "More below" }, contentAlignment = Alignment.Center) {
            Icon(Ic.Down, null, Modifier.size(22.dp).rotate(if (end) 180f else 0f), tint = C.amber)
        }
    }, modifier.clipToBounds()) { (words, sign), c ->
        val more = c.hasBoundedHeight && words.maxIntrinsicHeight(c.maxWidth) > c.maxHeight
        val s = if (more) sign.measure(Constraints(maxWidth = c.maxWidth)) else null
        val foot = if (s != null) s.height + AIR.roundToPx() - OVER.roundToPx() else 0
        val w = words.measure(c.copy(minHeight = 0, maxHeight = if (more) max(0, c.maxHeight - foot) else c.maxHeight))
        layout(w.width, w.height + foot) { w.place(0, 0); s?.place(0, w.height - OVER.roundToPx()) }
    }
}
/** Top offset of the settled turntable inside [strip], never negative even when [dialHeight] exceeds [high]. */
internal fun liveDialTop(strip: Int, high: Int, dialHeight: Int): Int = max(0, strip - max(high, dialHeight)) / 2

/** Over the large turntable. */
internal val START_TOP = 10.dp

private operator fun <T> List<T>.component5() = this[4]

/**
 * How tall the top and bottom fades may be in [viewport]: up to [maxFade], or a third of [viewport] when only one edge has hidden text
 * so a two-line view still shows there is more above or below. When both edges scroll, a fifth keeps both lines legible.
 */
internal fun fadeEdges(viewport: Float, overRaw: Float, underRaw: Float, maxFade: Float): Pair<Float, Float> {
    val overWant = max(0f, overRaw)
    val underWant = max(0f, underRaw)
    val most = min(maxFade, if (overWant > 0f && underWant > 0f) viewport / 5f else viewport / 3f)
    return min(most, overWant) to min(most, underWant)
}

/** What scrolls fades out at the edge where there is more of it. What does not scroll is whole. */
internal fun Modifier.fades(scroll: ScrollState, length: Dp = FADE) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val underRaw = if (scroll.maxValue == Int.MAX_VALUE) 0f else (scroll.maxValue - scroll.value).toFloat()
    val (over, under) = fadeEdges(size.height, scroll.value.toFloat(), underRaw, length.toPx())
    if (over > 0) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, over), size = Size(size.width, over), blendMode = BlendMode.DstIn)
    if (under > 0) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - under, size.height), Offset(0f, size.height - under), Size(size.width, under), blendMode = BlendMode.DstIn)
}

/** One answer as it comes in: [first] is what it began with, so its size stays while it grows. */
internal class LiveAnswer(val first: String) {
    var last = first; private set
    /** The same answer when [text] goes on with it, else a new one. */
    fun next(text: String) = if (last.isNotBlank() && text.startsWith(last)) also { it.last = text } else LiveAnswer(text)
    val grew get() = last.length > first.length
}

/**
 * Next `(held, lastAuto)` after a scroll observation. Detects non-drag scroll-back (such as TalkBack or a wheel), and lowers [lastAuto] when
 * the viewport grew and clamped [value] to a smaller [maxValue] so later growth does not look like a scroll-back.
 */
internal fun followScrollStep(value: Int, lastAuto: Int, maxValue: Int, autoScrolling: Boolean): Pair<Boolean, Int> = when {
    autoScrolling -> false to lastAuto
    maxValue != Int.MAX_VALUE && value == maxValue && value < lastAuto -> false to value
    else -> (value < lastAuto && (maxValue == Int.MAX_VALUE || value < maxValue)) to lastAuto
}

/**
 * Starts at the top with each new [answer]. While it grows the view follows its end, which is [bottom], until the person scrolls: then it
 * stays there. What came whole is read from its beginning.
 */
@Composable
internal fun FollowWords(scroll: ScrollState, answer: LiveAnswer, still: Boolean, bottom: () -> Int) {
    val edge = with(androidx.compose.ui.platform.LocalDensity.current) { FADE.roundToPx() }
    var held by remember(answer) { mutableStateOf(false) }
    LaunchedEffect(scroll, answer) { scroll.interactionSource.interactions.collect { if (it is DragInteraction.Start) held = true } }
    LaunchedEffect(scroll, answer) {
        val auto = mutableStateOf(true)
        var lastAuto = 0
        try { scroll.scrollTo(0) } finally { lastAuto = scroll.value; auto.value = false }
        val watch = launch {
            snapshotFlow { Triple(scroll.value, scroll.maxValue, auto.value) }.collect { (v, max, busy) ->
                val (away, nextLast) = followScrollStep(v, lastAuto, max, busy)
                lastAuto = nextLast
                if (away) held = true
            }
        }
        try {
            // The last line is clear of the edge, where what goes on fades out.
            snapshotFlow { (bottom() + edge - scroll.viewportSize).coerceIn(0, scroll.maxValue.takeIf { it != Int.MAX_VALUE } ?: 0) }.collect { to ->
                if (answer.grew && !held && to > scroll.value) {
                    auto.value = true
                    try {
                        if (still) scroll.scrollTo(to) else scroll.animateScrollTo(to)
                    } catch (e: CancellationException) {
                        if (!currentCoroutineContext().isActive) throw e
                        // Another scroll (for example TalkBack) interrupted the animation.
                        held = true
                    } finally {
                        lastAuto = scroll.value
                        auto.value = false
                    }
                }
            }
        } finally {
            watch.cancel()
        }
    }
}
