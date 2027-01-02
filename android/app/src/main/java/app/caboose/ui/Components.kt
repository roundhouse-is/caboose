package app.caboose.ui

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import app.caboose.documents.DocCharts
import app.caboose.surfaces.Approvals
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.composed
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt

val ArchShape: Shape = RoundedCornerShape(androidx.compose.foundation.shape.CornerSize(50), androidx.compose.foundation.shape.CornerSize(50), androidx.compose.foundation.shape.CornerSize(6.dp), androidx.compose.foundation.shape.CornerSize(6.dp))
val CardShape = RoundedCornerShape(14.dp)
val ButtonShape = RoundedCornerShape(50)
val PillShape = RoundedCornerShape(percent = 50)

/** True when the user turned animations off in system settings. Loops and rotations then become static. */
@Composable fun reducedMotion(): Boolean {
    val ctx = LocalContext.current
    fun read() = runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    var off by remember { mutableStateOf(read()) }
    DisposableEffect(ctx) {
        val uri = android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ANIMATOR_DURATION_SCALE)
        val o = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) { override fun onChange(selfChange: Boolean) { off = read() } }
        ctx.contentResolver.registerContentObserver(uri, false, o)
        onDispose { ctx.contentResolver.unregisterContentObserver(o) }
    }
    return off
}

/** For a sheet that opens to its full height and closes from there, with no stop in between. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun wholeSheet() = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))

/**
 * A [ModalBottomSheet] with one steady height (nearly the whole window) so switching tabs, steps or choices never moves it.
 * Pass a [sheetState] that allows [SheetValue.PartiallyExpanded] with [halfway] = true to open about halfway and pull up to nearly
 * the whole; [bottomCut] then keeps the foot of the inner scroll area in view while half-open.
 * Captures the outer density and configuration before entering the sheet window.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SteadyModalBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = wholeSheet(),
    halfway: Boolean = false,
    containerColor: Color = C.bg,
    shape: Shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(bottomCut: () -> Float) -> Unit,
) {
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = sheetState, containerColor = containerColor, contentColor = C.text, shape = shape) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            val bounded = constraints.hasBoundedHeight
            val heightPx = if (bounded) (constraints.maxHeight * 0.94f).roundToInt() else 0
            val gapPx = if (bounded) (constraints.maxHeight - heightPx).toFloat() else 0f
            val bottomCut: () -> Float = if (!halfway) ({ 0f }) else ({
                val offset = try { sheetState.requireOffset() } catch (_: IllegalStateException) { null }
                if (offset == null) 0f else (offset - gapPx).coerceAtLeast(0f)
            })
            CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
                Column(
                    modifier.fillMaxWidth().then(if (bounded) Modifier.height(with(density) { heightPx.toDp() }) else Modifier),
                ) {
                    content(bottomCut)
                }
            }
        }
    }
}

/** Cuts [bottomCut] pixels off the bottom of this child's measurement without changing the outer container's height. */
internal fun Modifier.cutBottom(bottomCut: () -> Float): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedHeight) {
        val p = measurable.measure(constraints)
        layout(p.width, p.height) { p.placeRelative(0, 0) }
    } else {
        val cut = bottomCut().roundToInt().coerceAtLeast(0)
        val h = (constraints.maxHeight - cut).coerceAtLeast(0)
        val p = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
        layout(p.width, constraints.maxHeight) { p.placeRelative(0, 0) }
    }
}

/** A 3dp amber outline while the element has keyboard or switch focus. Place it before the clickable. */
fun Modifier.focusRing(shape: Shape = PillShape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    onFocusChanged { focused = it.isFocused }.then(if (focused) Modifier.border(3.dp, C.amber, shape) else Modifier)
}

/** For a question that stops the work: it takes the focus of the keyboard. A screen reader keeps its place and hears it, as the card says itself. */
fun Modifier.asksNow(): Modifier = composed {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    focusRequester(focus).focusRing(CardShape).focusTarget()
}

@Composable fun Lamp(color: Color, size: Dp = 9.dp, pulse: Boolean = false) {
    Box(Modifier.size(size).then(dot(color, pulse)))
}

/** A screen reader says these words when they come or change, wherever it stands. */
internal val Told = Modifier.semantics { liveRegion = LiveRegionMode.Polite }

/** What is being done right now. [told] is false for a number that counts up. */
@Composable fun TaskLine(text: String, told: Boolean = true) =
    Row(Modifier.semantics(mergeDescendants = true) { if (told) liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(C.amber, 10.dp, pulse = true); Text(text, style = T.body, color = C.text) }

/** The light comes and goes in the drawing alone. A layer that fades tells a screen reader of a change with every frame, and it says the card around it without end. */
@Composable private fun dot(color: Color, pulse: Boolean): Modifier {
    val a = if (pulse && !reducedMotion()) rememberInfiniteTransition(label = "lamp").animateFloat(1f, 0.35f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a") else null
    return Modifier.drawBehind { drawCircle(color, alpha = a?.value ?: 1f) }
}

@Composable fun Stencil(text: String, color: Color = C.text3, modifier: Modifier = Modifier) =
    // Large letters need no air between them, and without it a long word stays in one piece on a small phone.
    Text(text.uppercase(), style = if (bigText()) T.label.copy(fontSize = 11.sp, letterSpacing = 0.4.sp) else T.label, color = color, modifier = modifier)

/** A [Stencil] over a part of a page. A screen reader goes from one to the next. */
@Composable fun Section(text: String, modifier: Modifier = Modifier) = Stencil(text, modifier = modifier.semantics { heading() })

/** A heading and the action beside it: side by side when both fit, else the action on its own line under the heading. The heading keeps its size.
 *  With large text the heading takes the whole line and the action stands under it, so neither word is broken. */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun HeadingAction(modifier: Modifier = Modifier, heading: @Composable () -> Unit, action: (@Composable () -> Unit)? = null) {
    if (action == null) { Box(modifier) { heading() }; return }
    if (bigText()) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.fillMaxWidth()) { heading() }
            // The action keeps its 48 dp target, and its words start where the heading starts.
            Box(Modifier.offset(x = (-8).dp)) { action() }
        }
        return
    }
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(end = 8.dp)) { heading() }
        Box { action() }
    }
}

/**
 * A list row with a leading icon and controls at the end. When the words beside the icon would get less than about 12
 * characters, the icon stands above them so the words get the width.
 */
@Composable internal fun IconListRow(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = C.text,
    trailing: @Composable () -> Unit = {},
    trailingReserve: Dp = 48.dp,
    spacing: Dp = 12.dp,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(2.dp),
    contentModifier: Modifier = Modifier,
    alignTop: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier) {
        val fontScale = androidx.compose.ui.platform.LocalConfiguration.current.fontScale
        val iconDp = iconSize()
        val gaps = if (trailingReserve > 0.dp) spacing * 2 else spacing
        val room = maxWidth - iconDp - gaps - trailingReserve
        val least = (12f * 16f * 0.55f * fontScale).dp
        val above = room < least
        if (above) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f).then(contentModifier), verticalArrangement = verticalArrangement) {
                    Image(rememberVectorPainter(icon), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint), modifier = Modifier.size(iconSize()))
                    Spacer(Modifier.height(4.dp))
                    content()
                }
                trailing()
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = if (alignTop) Alignment.Top else Alignment.CenterVertically) {
                Image(rememberVectorPainter(icon), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint), modifier = Modifier.padding(top = if (alignTop) 2.dp else 0.dp).size(iconSize()))
                Column(Modifier.weight(1f).then(contentModifier), verticalArrangement = verticalArrangement, content = content)
                trailing()
            }
        }
    }
}

/** The title of a page or a sheet. */
@Composable fun Display(text: String, size: Int, color: Color = C.text, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, align: TextAlign? = null, caps: Boolean = true) =
    Text(if (caps) text.uppercase() else text, style = T.display(Adaptive.headingSp(size, androidx.compose.ui.platform.LocalConfiguration.current.fontScale)), color = color, modifier = modifier.semantics { heading() }, maxLines = maxLines, textAlign = align, overflow = TextOverflow.Ellipsis)

@Composable fun Rule(thick: Boolean = false, color: Color = if (thick) C.text else C.line) =
    Box(Modifier.fillMaxWidth().height(if (thick) 2.dp else 1.dp).background(color))

/** The line under the bar of a screen. In a centred screen it runs on over the free room at the sides, up to the edge where [Constrained] cuts it. */
@Composable fun BarLine() {
    val ink = C.text; val past = if (LocalCentred.current) 4 else 0
    Box(Modifier.fillMaxWidth().height(2.dp).drawBehind { drawRect(ink, Offset(-past * size.width, 0f), Size((2 * past + 1) * size.width, size.height)) })
}

@Composable fun Arch(modifier: Modifier = Modifier, color: Color = C.accent, content: @Composable BoxScope.() -> Unit = {}) =
    Box(modifier.clip(ArchShape).background(color), contentAlignment = Alignment.BottomCenter, content = content)

@Composable fun ArchMark(width: Dp = 32.dp) {
    Arch(Modifier.size(width, width * 1.19f)) {
        Column(Modifier.padding(bottom = width * 0.2f), verticalArrangement = Arrangement.spacedBy(width * 0.09f)) {
            Box(Modifier.size(width * 0.31f, width * 0.09f).background(C.onAccent))
            Box(Modifier.size(width * 0.31f, width * 0.09f).background(C.onAccent))
        }
    }
}

/** On the words themselves. On the button around them it would be spoken beside them. */
private fun Modifier.heardAs(text: String, spoken: String) = if (spoken == text) this else semantics { contentDescription = spoken }

@Composable fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, spoken: String = text, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 52.dp).clip(ButtonShape).background(if (enabled) C.accentFill else C.surface2)
        .then(if (!enabled) Modifier.border(2.dp, C.edge, ButtonShape) else Modifier)
        .focusRing().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, style = T.bold.copy(fontWeight = FontWeight.ExtraBold), color = if (enabled) C.onAccent else C.text3, textAlign = TextAlign.Center, modifier = Modifier.heardAs(text, spoken))
    }
}

@Composable fun OutlineButton(text: String, modifier: Modifier = Modifier, color: Color = C.text, enabled: Boolean = true, spoken: String = text, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 48.dp).clip(ButtonShape).border(2.dp, if (enabled) color else C.edge, ButtonShape)
        .focusRing().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = if (bigText()) 24.dp else 20.dp, vertical = if (bigText()) 16.dp else 10.dp), contentAlignment = Alignment.Center) {
        Text(text, style = T.bold.copy(fontWeight = FontWeight.ExtraBold), color = if (enabled) color else C.text3, textAlign = TextAlign.Center, modifier = Modifier.heardAs(text, spoken))
    }
}

/**
 * Buttons side by side at the same size, or one above the other as soon as one label does not fit on a line. So no word is ever broken.
 * Without [even] each gets what its label needs and the last one the rest, so a long label can stand beside a short one.
 * When stacked, the last (main) button goes on top unless [keepOrder] is true, for peer choices such as Arrive and Leave.
 */
@Composable fun ButtonPair(modifier: Modifier = Modifier, gap: Dp = 8.dp, even: Boolean = true, keepOrder: Boolean = false, content: @Composable () -> Unit) {
    // Large text stacks every pair, with the main action (the last one) on top unless keepOrder.
    val stack = bigText()
    androidx.compose.ui.layout.Layout(content, modifier.fillMaxWidth()) { all, c ->
        val space = gap.roundToPx(); val w = c.maxWidth; val half = (w - space * (all.size - 1)) / all.size.coerceAtLeast(1)
        val needs = all.map { it.maxIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) }; val spare = w - needs.sum() - space * (all.size - 1)
        val aside = !stack && if (even) needs.all { it <= half } else spare >= 0
        val wide = needs.mapIndexed { i, n -> if (!aside) w else if (even) half else if (i == all.lastIndex) n + spare else n }
        val tall = if (aside) all.zip(wide).maxOfOrNull { (b, x) -> b.minIntrinsicHeight(x) } ?: 0 else 0
        val put = all.zip(wide) { b, x -> b.measure(androidx.compose.ui.unit.Constraints(x, x, tall)) }
        val h = if (aside) put.maxOfOrNull { it.height } ?: 0 else put.sumOf { it.height } + space * (put.size - 1).coerceAtLeast(0)
        layout(w, c.constrainHeight(h)) {
            val order = if (aside || keepOrder) put.indices.toList() else put.indices.reversed().toList()
            var at = 0
            order.forEach { i ->
                val p = put[i]
                if (aside) { p.placeRelative(at, 0); at += p.width + space } else { p.placeRelative(0, at); at += p.height + space }
            }
        }
    }
}

/** The answers on an approval card: no and yes at the same size, the lasting yes below and quieter. */
@Composable fun ApprovalButtons(modifier: Modifier = Modifier, always: String?, yes: String = Approvals.YES, ready: Boolean = true, onNo: () -> Unit, onAlways: () -> Unit, onYes: () -> Unit) =
    Column(modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = if (always == null) 14.dp else 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ButtonPair {
            OutlineButton("Not now", Modifier.heightIn(min = 52.dp), onClick = onNo)
            PrimaryButton(yes, enabled = ready, onClick = onYes)
        }
        if (always != null) TextAction(always, C.text, onClick = onAlways)
    }

@Composable fun TextAction(text: String, color: Color = C.accentText, onClick: () -> Unit) = TextAction(text, color, text, onClick)

/** [spoken] is for a word that is enough only where the things around it are seen, as on the buttons. */
@Composable fun TextAction(text: String, color: Color, spoken: String, onClick: () -> Unit) =
    Box(Modifier.heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, style = T.bold.copy(fontWeight = FontWeight.ExtraBold, fontSize = 14.sp), color = color, modifier = Modifier.heardAs(text, spoken))
    }

/**
 * The one switch of the app. On is a filled track with the knob at the end, like the picked part of [Segmented]. Off is an
 * outline with a smaller knob at the start. Red stays with the main action, and the two states differ without colour.
 */
@Composable fun SwitchMark(checked: Boolean) {
    val at by animateFloatAsState(if (checked) 1f else 0f, if (reducedMotion()) snap() else tween(160), label = "switch")
    val knob = 14.dp + 6.dp * at
    Box(Modifier.size(52.dp, 30.dp).clip(PillShape).background(C.text.copy(alpha = at)).border(2.dp, androidx.compose.ui.graphics.lerp(C.text2, C.text, at), PillShape), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.offset(x = 8.dp + 19.dp * at).size(knob).clip(CircleShape).background(androidx.compose.ui.graphics.lerp(C.text2, C.bg, at)))
    }
}

@Composable fun CabooseSwitch(checked: Boolean, label: String, onChange: (Boolean) -> Unit) =
    Box(Modifier.size(width = 60.dp, height = 48.dp).focusRing().semantics { contentDescription = label; stateDescription = if (checked) "On" else "Off" }
        .toggleable(checked, role = Role.Switch, onValueChange = onChange), contentAlignment = Alignment.Center) { SwitchMark(checked) }

/** A setting on one line: its name, what it does, and the switch. The whole line is the target. */
@Composable fun SwitchRow(title: String, checked: Boolean, detail: String = "", strong: Boolean = false, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).semantics { stateDescription = if (checked) "On" else "Off"; if (!enabled) disabled() }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TitleAndDetail(title, detail, Modifier.weight(1f), strong)
        SwitchMark(checked)
    }

/** A button that checks something, with the result centred beside it, or under it when the text needs the room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun ButtonWithStatus(button: String, status: String, lamp: Color, enabled: Boolean = true, pulse: Boolean = false, onClick: () -> Unit) =
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlineButton(button, enabled = enabled, onClick = onClick)
        if (status.isNotEmpty()) Row(Modifier.align(Alignment.CenterVertically).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Lamp(lamp, pulse = pulse); Text(status, style = T.small, color = C.text2)
        }
    }

@Composable fun TitleAndDetail(title: String, detail: String, modifier: Modifier = Modifier, strong: Boolean = false, alert: Boolean = false) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = if (strong) T.bold else T.body, color = C.text)
        if (detail.isNotEmpty()) Text(detail, style = T.small, color = if (alert) C.accentText else C.text3)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable fun Segmented(options: List<String>, selected: String, modifier: Modifier = Modifier, proportional: Boolean = false, onSelect: (String) -> Unit) {
    val big = bigText()
    // Large text is in normal case without extra space, so the letters are larger in the same width.
    val style = if (big) T.label.copy(fontSize = 15.sp, lineHeight = 19.sp, letterSpacing = 0.sp) else T.label.copy(letterSpacing = 1.sp)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer(); val d = LocalDensity.current
        val own = Density(d.density, Adaptive.navFontScale(d.fontScale))
        fun wide(text: String, st: TextStyle, density: Density) = with(density) { measurer.measure(text, st, maxLines = 1, softWrap = false, density = density).size.width.toDp() }
        // With large text (or when opted in) a long word gets more of the width than a short one.
        val weights = options.map { if (big || proportional) it.length + 2f else 1f }
        val room = maxWidth; val share = (room - 4.dp) / weights.sum()
        val together = options.indices.all { wide(if (big) options[it] else options[it].uppercase(), style, own) + 13.dp <= share * weights[it] }
        // Words that do not fit side by side in their own size stand in a flow, one under the other as far as they must. Many words in large letters do the same.
        if (!together || (big && (options.size > 3 || options.sumOf { it.length } > 20))) {
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { o -> Chip(o, o == selected, lines = if (wide(o, T.small.copy(fontWeight = FontWeight.SemiBold), d) + 30.dp > room) 3 else 1, role = Role.Tab) { onSelect(o) } }
            }
            return@BoxWithConstraints
        }
        Row(Modifier.fillMaxWidth().selectableGroup().clip(PillShape).border(2.dp, C.text, PillShape)) {
            options.forEachIndexed { i, o ->
                val on = o == selected
                Box(Modifier.weight(weights[i]).heightIn(min = 48.dp).background(if (on) C.text else Color.Transparent)
                    .semantics { this.selected = on }.focusRing(RoundedCornerShape(0.dp)).clickable(role = Role.Tab) { onSelect(o) }.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    CappedFont { Text(if (big) o else o.uppercase(), style = style, color = if (on) C.bg else C.text, maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

/** [calm]: words of a person, such as the name of a chat, in the letters of the text, on one line. [fit]: the title is set smaller before it is cut, for a few fixed words beside several buttons. Large text does so for every title, on one line. */
@Composable fun ScreenBar(title: String, modifier: Modifier = Modifier, fit: Boolean = false, calm: Boolean = false, leading: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Column(modifier.fillMaxWidth().background(C.bg).statusBarsPadding()) {
        // A bar with no buttons is as tall as one with, so the bars of two panes line up.
        Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(start = if (leading != null) 4.dp else 16.dp, end = if (bigText()) 16.dp else 4.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            leading?.invoke()
            BoxWithConstraints(Modifier.weight(1f).padding(start = if (leading != null) 4.dp else 0.dp, end = 12.dp)) {
                val measurer = rememberTextMeasurer(); val big = bigText()
                // A long name takes a second line: made to fit one it is too small to read.
                if (calm && fit) CappedFont { Text(title, style = T.bold.copy(lineHeight = 20.sp), color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) }
                else if (calm) CappedFont { Text(title, style = T.bold.copy(lineHeight = 20.sp), color = C.text, maxLines = if (big) 3 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) }
                else CappedFont {
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    fun fits(size: Int) = measurer.measure(title.uppercase(), T.display(size), maxLines = 1, softWrap = false, density = density).let { !it.hasVisualOverflow && it.size.width <= constraints.maxWidth }
                    val one = (30 downTo (if (fit) 14 else 20) step 2).firstOrNull(::fits)
                    val size = if (!fit && !big) 30 else one ?: (24 downTo 14 step 2).firstOrNull(::fits) ?: 14
                    Text(title.uppercase(), style = T.display(size), color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                }
            }
            actions()
        }
        BarLine()
    }
}

/** What stands under an answer starts where its words do. Large text needs the width, so there everything starts at the edge. */
@Composable fun gutter() = if (bigText()) 0.dp else 42.dp

/** The mark at the start of an answer, and its place in a row with a gap of 12 dp. Large text leaves both out. */
@Composable fun AnswerMark(shown: Boolean = true) { if (!bigText()) { if (shown) ArchMark(30.dp) else Spacer(Modifier.width(30.dp)) } }

/** An icon beside words, in step with their size. */
@Composable fun iconSize(size: Int = 24) = Adaptive.iconDp(size, androidx.compose.ui.platform.LocalConfiguration.current.fontScale).dp

@Composable fun IconBtn(icon: ImageVector, label: String, tint: Color = C.text, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).focusRing(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Image(rememberVectorPainter(icon), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint), modifier = Modifier.size(iconSize()))
    }

/** An [IconBtn] that stays on, filled like a chosen [Chip]. */
@Composable fun IconToggle(icon: ImageVector, label: String, on: Boolean, onChange: (Boolean) -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).focusRing(CircleShape).toggleable(on, role = Role.Switch, onValueChange = onChange).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(if (bigText()) 46.dp else 40.dp).clip(CircleShape).background(if (on) C.text else Color.Transparent), contentAlignment = Alignment.Center) {
            Image(rememberVectorPainter(icon), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (on) C.bg else C.text), modifier = Modifier.size(minOf(iconSize(), 30.dp)))
        }
    }

/** An [IconBtn] with a second action on long press, also offered to screen readers under [longLabel]. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable fun IconBtnLong(icon: ImageVector, label: String, longLabel: String, onLongClick: () -> Unit, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).focusRing(CircleShape).combinedClickable(role = Role.Button, onLongClickLabel = longLabel, onLongClick = onLongClick, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Image(rememberVectorPainter(icon), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text), modifier = Modifier.size(iconSize()))
    }

@Composable fun Panel(modifier: Modifier = Modifier, border: Color = C.line, fill: Color = C.surface, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(CardShape).background(fill).border(2.dp, border, CardShape), content = content)

/** [on] is null for one that does something and is never chosen. */
@Composable fun Chip(text: String, on: Boolean?, modifier: Modifier = Modifier, lines: Int = 1, role: Role = Role.Button, onClick: () -> Unit) {
    val shape = if (lines == 1) PillShape else RoundedCornerShape(20.dp)
    // 40dp to look at, 48dp to touch.
    Box(modifier.heightIn(min = 48.dp).clip(shape).semantics { if (on != null) selected = on }.focusRing().clickable(role = role, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.padding(vertical = 4.dp).heightIn(min = 40.dp).clip(shape).background(if (on == true) C.text else Color.Transparent).border(2.dp, if (on == true) C.text else C.edge, shape).padding(horizontal = 14.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            Text(text, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = if (on == true) C.bg else C.text, maxLines = lines, softWrap = lines > 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Vertical rail with ties; children are drawn at [stops]. */
@Composable fun Track(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val line = C.line
    Column(modifier.drawBehindRail(line).padding(start = 26.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}
private fun Modifier.drawBehindRail(color: Color) = this.then(Modifier.drawWithContent {
    drawContent()
}).drawBehind {
    val x = 6.dp.toPx()
    drawLine(color, androidx.compose.ui.geometry.Offset(x, 6.dp.toPx()), androidx.compose.ui.geometry.Offset(x, size.height - 6.dp.toPx()), 2.dp.toPx())
    drawLine(color, androidx.compose.ui.geometry.Offset(x + 5.dp.toPx(), 6.dp.toPx()), androidx.compose.ui.geometry.Offset(x + 5.dp.toPx(), size.height - 6.dp.toPx()), 2.dp.toPx())
}
@Composable fun TrackStop(color: Color, pulse: Boolean = false, content: @Composable () -> Unit) {
    Box {
        Box(Modifier.offset(x = (-26).dp, y = 5.dp).size(11.dp).then(dot(color, pulse)))
        content()
    }
}

// ---------- Markdown (small, safe subset) ----------

/** Addresses of one kind that the app opens itself, for a text that comes from the place they lead to. */
class OwnLinks(val start: String, val open: (String) -> Unit)
/** A saved chat that an answer names, see [app.caboose.agent.PastChats]. */
internal val ToChat = OwnLinks(app.caboose.agent.PastChats.SCHEME) { app.caboose.surfaces.Links.toChat(it.removePrefix(app.caboose.agent.PastChats.SCHEME)) }

/** [written]: the text is still coming in. [ended]: nothing more comes to its last line. */
@Composable fun Markdown(text: String, modifier: Modifier = Modifier, color: Color = C.text, own: OwnLinks? = ToChat, written: Boolean = false, ended: Boolean = false) =
    CompositionLocalProvider(LocalWritten provides written) { Blocks(remember(text, written, ended) { parseBlocks(if (written) TableShape.settled(text, ended) else text) }, modifier, color, own) }

private val Block.box get() = this is Block.Bullet && ticked != null

/** What a document adds to the drawing of an answer. [onTick] gets the number of the box, counted from [firstBox] on. */
internal class PageStyle(val firstBox: Int = 0, val onTick: ((Int) -> Unit)? = null, val picture: @Composable (Block.Picture) -> Unit)

@Composable internal fun Blocks(blocks: List<Block>, modifier: Modifier = Modifier, color: Color = C.text, own: OwnLinks? = ToChat, page: PageStyle? = null) {
    var opening by remember { mutableStateOf<String?>(null) }
    val link = C.accentText
    fun go(to: String) { if (own != null && to.startsWith(own.start)) own.open(to) else opening = to }
    @Composable fun line(t: String, links: Boolean = true) = remember(t, link, own, links) { inline(t, link, own?.start, if (links) ::go else null) }
    opening?.let { OpenLink(it) { opening = null } }
    // Words with a link in them are no stop of their own for a screen reader, which then leaves them out where they stand.
    val chips = LocalChips.current ?: rememberChips()
    chips.held?.let { h -> ChipSheet(h, chips) { chips.held = null } }
    val listed = LocalAnswerPlaces.current?.notForMe.orEmpty()
    // An item whose chip is a place not for the person greys, with a tag; the stored answer stays as it was.
    fun notForMe(t: String) = listed.isNotEmpty() && Chips.of(t).any { c -> listed.any { app.caboose.notforme.NotForMe.chipIs(c, it) } }
    @Composable fun stop(t: String) = Modifier.semantics(mergeDescendants = true) {}.askable(plain(t), remember(t, chips) { chips.actions(Chips.of(t)) })
    var box = page?.firstBox ?: 0
    CompositionLocalProvider(LocalChips provides chips) { Column(modifier, verticalArrangement = Arrangement.spacedBy(if (page == null) 8.dp else 0.dp)) {
        blocks.forEachIndexed { i, b ->
            // The boxes of a list are far enough apart by their own height.
            if (page != null && i > 0 && !(b.box && blocks[i - 1].box)) Spacer(Modifier.height(10.dp))
            when (b) {
                is Block.Code -> remember(b, page != null) { if (page != null) DocCharts.of(b.lang, b.text) else null }?.let { c -> androidx.compose.foundation.text.selection.DisableSelection { ChartView(c, LocalChartFiles.current ?: { null }) } } ?: Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.surface2).horizontalScroll(rememberScrollState()).padding(12.dp)) {
                    Text(b.text, style = T.mono.copy(fontSize = 12.5.sp), color = C.text, modifier = Modifier.askable(b.text))
                }
                is Block.Heading -> if (page != null) Words(line(b.text), style = T.bold.copy(fontSize = when (b.level) { 1 -> 24.sp; 2 -> 20.sp; else -> 17.sp }, lineHeight = when (b.level) { 1 -> 29.sp; 2 -> 25.sp; else -> 23.sp }), color = color, modifier = Modifier.padding(top = if (b.level < 3) 10.dp else 4.dp).then(stop(b.text)).semantics { heading() })
                    else Words(line(b.text), style = T.bold.copy(fontSize = if (b.level == 1) 20.sp else 17.sp, lineHeight = 24.sp), color = color, modifier = Modifier.then(stop(b.text)).semantics { heading() })
                is Block.Bullet -> if (b.ticked != null) { val n = box++; CheckItem(b, line(b.text), color, page?.onTick?.let { f -> { f(n) } }) } else Row(Modifier.padding(start = (b.depth * 18).dp).then(stop(b.text))) {
                    // The mark is put back by what copies a selection, see AnswerParts.kt.
                    androidx.compose.foundation.text.selection.DisableSelection { Text(b.marker, style = T.body, color = C.text3, maxLines = 1, softWrap = false, modifier = Modifier.widthIn(min = (22 * androidx.compose.ui.platform.LocalDensity.current.fontScale).dp)) }
                    if (notForMe(b.text)) Column(Modifier.weight(1f)) { NotForMeItem { Words(line(b.text), style = T.body, color = C.text2) } }
                    else Words(line(b.text), style = T.body, color = color, modifier = Modifier.weight(1f))
                }
                is Block.Quote -> {
                    val paper = b.text.trimStart().startsWith("\"")
                    if (paper) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(4.dp, 8.dp, 8.dp, 4.dp)).background(C.amberBg)) {
                        Box(Modifier.width(3.dp).fillMaxHeight().background(C.amber))
                        Words(line(b.text), style = T.body, color = C.text, modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp).then(stop(b.text)))
                    } else {
                        val bar = C.line
                        Words(line(b.text), style = T.body, color = C.text2, modifier = Modifier.drawBehind { drawRect(bar, size = Size(3.dp.toPx(), size.height)) }.padding(start = 14.dp).then(stop(b.text)))
                    }
                }
                is Block.Table -> TableBlock(b, own?.start, ::go) { t, links -> line(t, links) }
                is Block.Note -> Words(buildAnnotatedString { append(b.mark + " "); append(line(b.text)) }, style = T.small, color = C.text2, modifier = stop(b.text))
                is Block.Picture -> if (page != null) page.picture(b) else AnswerPicture(b) { Text(line(if (b.src.startsWith("http")) "[${b.alt}](${b.src})" else b.alt), style = T.body, color = color, modifier = stop(b.alt)) }
                Block.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(C.line))
                is Block.Para -> if (notForMe(b.text)) NotForMeItem { Words(line(b.text), style = T.body, color = C.text2, modifier = stop(b.text)) } else Words(line(b.text), style = T.body, color = color, modifier = stop(b.text))
            }
        }
    } }
}

/** An item of a checklist. Where it can be ticked, the whole line is the button. */
@Composable private fun NotForMeItem(words: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    words()
    Text(app.caboose.notforme.NotForMe.NOT_FOR_ME, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2,
        modifier = Modifier.border(1.dp, C.edge, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
}

@Composable private fun CheckItem(b: Block.Bullet, text: AnnotatedString, color: Color, onTick: (() -> Unit)?) {
    val on = b.ticked == true
    val tick = if (onTick == null) Modifier else Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).focusRing(RoundedCornerShape(8.dp)).toggleable(on, role = Role.Checkbox) { onTick() }
    Row(Modifier.fillMaxWidth().padding(start = (b.depth * 18).dp).then(tick).semantics(mergeDescendants = true) { if (onTick == null) stateDescription = if (on) "Ticked" else "Not ticked" }.askable(plain(b.text), LocalChips.current?.actions(Chips.of(b.text)).orEmpty()), verticalAlignment = if (onTick == null) Alignment.Top else Alignment.CenterVertically) {
        Box(Modifier.padding(top = if (onTick == null) 3.dp else 0.dp, end = 10.dp).size(20.dp).clip(RoundedCornerShape(5.dp)).background(if (on) C.text else Color.Transparent).border(2.dp, if (on) C.text else C.text3, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
            if (on) Image(rememberVectorPainter(Ic.Check), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.bg), modifier = Modifier.size(14.dp))
        }
        Words(text, style = T.body, color = if (on) C.text2 else color, modifier = Modifier.weight(1f))
    }
}

/** [link] styles a tappable address; [onLink] gets the whole of it. Without [onLink] an address is only its words. */
private fun inline(s: String, link: Color, own: String?, onLink: ((String) -> Unit)?): AnnotatedString = buildAnnotatedString {
    parseInline(s, own = own).forEach { r ->
        val url = r.url
        val chip = r.text.trim().takeIf { r.code && url == null && it.isNotEmpty() }
        val style = SpanStyle(fontWeight = if (r.bold && chip == null) FontWeight.Bold else null, fontStyle = if (r.italic && chip == null) FontStyle.Italic else null,
            fontFamily = if (r.code) Mono else null, fontSize = if (r.code) 0.9.em else TextUnit.Unspecified, background = if (r.code && chip == null) Color(0x22888880) else Color.Unspecified)
        // Its box is drawn by [Words], from where the words fall.
        if (chip != null) { pushStringAnnotation(CHIP, chip); withStyle(style) { append(CHIP_PAD); append(chip); append(CHIP_PAD) }; pop() }
        else if (url == null || onLink == null) withStyle(style) { append(r.text) }
        else withLink(LinkAnnotation.Clickable(url, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))) { onLink(url) }) { withStyle(style) { append(r.text) } }
    }
}

/** A link is never followed on sight: this shows the whole address first. */
@Composable internal fun OpenLink(url: String, onDone: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(onDismissRequest = onDone, containerColor = C.bg,
        title = { Text("Open ${shownUrl(url).substringBefore('/')} in your browser?", style = T.bold, color = C.text) },
        text = { androidx.compose.foundation.text.selection.SelectionContainer { Text(url, style = T.mono, color = C.text) } },
        confirmButton = { TextAction("Open") { onDone(); app.caboose.share.ShareFiles.startOrSay(ctx, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK), false) } },
        dismissButton = { TextAction("Cancel", C.text, onClick = onDone) })
}

/** A window to write a longer text in. A screen reader comes back from it to where it stood. [label] names the box, [no] leaves things as they are. */
@Composable
fun WriteDialog(title: String, label: String, start: String = "", no: String = "Cancel", onClose: () -> Unit, onSave: (String) -> Unit) {
    // One goes on writing where the text ends.
    var t by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text(title, style = T.bold, color = C.text) },
        text = { BasicTextField(t, { t = it }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), modifier = Modifier.fillMaxWidth().border(2.dp, C.edge, RoundedCornerShape(12.dp)).padding(12.dp).heightIn(min = 80.dp, max = 240.dp).semantics { contentDescription = label }) },
        confirmButton = { TextAction("Save") { onSave(t.text) } },
        dismissButton = { TextAction(no, C.text2, onClose) })
}
