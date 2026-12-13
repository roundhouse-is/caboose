package app.caboose.ui

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext

val ArchShape: Shape = RoundedCornerShape(androidx.compose.foundation.shape.CornerSize(50), androidx.compose.foundation.shape.CornerSize(50), androidx.compose.foundation.shape.CornerSize(6.dp), androidx.compose.foundation.shape.CornerSize(6.dp))
val CardShape = RoundedCornerShape(14.dp)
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

/** A 3dp amber outline while the element has keyboard or switch focus. Place it before the clickable. */
fun Modifier.focusRing(shape: Shape = PillShape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    onFocusChanged { focused = it.isFocused }.then(if (focused) Modifier.border(3.dp, C.amber, shape) else Modifier)
}

@Composable fun Lamp(color: Color, size: Dp = 9.dp, pulse: Boolean = false) {
    val a by if (pulse && !reducedMotion()) rememberInfiniteTransition(label = "lamp").animateFloat(1f, 0.35f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a") else remember { mutableStateOf(1f) }
    Box(Modifier.size(size).alpha(a).clip(CircleShape).background(color))
}

@Composable fun Stencil(text: String, color: Color = C.text3, modifier: Modifier = Modifier) =
    Text(text.uppercase(), style = T.label, color = color, modifier = modifier)

@Composable fun Display(text: String, size: Int, color: Color = C.text, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) =
    Text(text.uppercase(), style = T.display(size), color = color, modifier = modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable fun Rule(thick: Boolean = false, color: Color = if (thick) C.text else C.line) =
    Box(Modifier.fillMaxWidth().height(if (thick) 2.dp else 1.dp).background(color))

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

@Composable fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 52.dp).clip(PillShape).background(if (enabled) C.accent else C.line)
        .focusRing().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = T.bold.copy(fontWeight = FontWeight.ExtraBold), color = if (enabled) C.onAccent else C.text3)
    }
}

@Composable fun OutlineButton(text: String, modifier: Modifier = Modifier, color: Color = C.text, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 48.dp).clip(PillShape).border(2.dp, if (enabled) color else C.line, PillShape)
        .focusRing().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        Text(text, style = T.bold.copy(fontWeight = FontWeight.ExtraBold), color = if (enabled) color else C.text3)
    }
}

/** The answers on an approval card: no and yes side by side at the same size, the lasting yes below and quieter. */
@Composable fun ApprovalButtons(modifier: Modifier = Modifier, always: String?, onNo: () -> Unit, onAlways: () -> Unit, onYes: () -> Unit) =
    Column(modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = if (always == null) 14.dp else 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton("Not now", Modifier.weight(1f).fillMaxHeight().heightIn(min = 52.dp), onClick = onNo)
            PrimaryButton("Allow once", Modifier.weight(1f).fillMaxHeight(), onClick = onYes)
        }
        if (always != null) TextAction(always, C.text, onClick = onAlways)
    }

@Composable fun TextAction(text: String, color: Color = C.accentText, onClick: () -> Unit) =
    Box(Modifier.heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, style = T.bold.copy(fontWeight = FontWeight.ExtraBold, fontSize = 14.sp), color = color)
    }

/**
 * The one switch of the app. On is a filled track with the knob at the end, like the picked part of [Segmented]. Off is an
 * outline with a smaller knob at the start. Red stays with the main action, and the two states differ without colour.
 */
@Composable fun SwitchMark(checked: Boolean) {
    val at by animateFloatAsState(if (checked) 1f else 0f, if (reducedMotion()) snap() else tween(160), label = "switch")
    val knob = 14.dp + 6.dp * at
    Box(Modifier.size(52.dp, 30.dp).clip(PillShape).background(C.text.copy(alpha = at)).border(2.dp, androidx.compose.ui.graphics.lerp(C.text3, C.text, at), PillShape), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.offset(x = 8.dp + 19.dp * at).size(knob).clip(CircleShape).background(androidx.compose.ui.graphics.lerp(C.text3, C.bg, at)))
    }
}

@Composable fun CabooseSwitch(checked: Boolean, label: String, onChange: (Boolean) -> Unit) =
    Box(Modifier.size(width = 60.dp, height = 48.dp).focusRing().semantics { contentDescription = label; stateDescription = if (checked) "On" else "Off" }
        .toggleable(checked, role = Role.Switch, onValueChange = onChange), contentAlignment = Alignment.Center) { SwitchMark(checked) }

/** A setting on one line: its name, what it does, and the switch. The whole line is the target. */
@Composable fun SwitchRow(title: String, checked: Boolean, detail: String = "", strong: Boolean = false, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).toggleable(checked, role = Role.Switch, onValueChange = onChange).semantics { stateDescription = if (checked) "On" else "Off" }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TitleAndDetail(title, detail, Modifier.weight(1f), strong)
        SwitchMark(checked)
    }

/** A button that checks something, with the result centred beside it, or under it when the text needs the room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun ButtonWithStatus(button: String, status: String, lamp: Color, enabled: Boolean = true, pulse: Boolean = false, onClick: () -> Unit) =
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlineButton(button, enabled = enabled, onClick = onClick)
        if (status.isNotEmpty()) Row(Modifier.align(Alignment.CenterVertically), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Lamp(lamp, pulse = pulse); Text(status, style = T.small, color = C.text2)
        }
    }

@Composable fun TitleAndDetail(title: String, detail: String, modifier: Modifier = Modifier, strong: Boolean = false, alert: Boolean = false) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = if (strong) T.bold else T.body, color = C.text)
        if (detail.isNotEmpty()) Text(detail, style = T.small, color = if (alert) C.accentText else C.text3)
    }

@Composable fun Segmented(options: List<String>, selected: String, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    Row(modifier.fillMaxWidth().clip(PillShape).border(2.dp, C.text, PillShape)) {
        options.forEach { o ->
            val on = o == selected
            Box(Modifier.weight(1f).heightIn(min = 48.dp).background(if (on) C.text else Color.Transparent)
                .semantics { this.selected = on }.focusRing(RoundedCornerShape(0.dp)).clickable(role = Role.Tab) { onSelect(o) }, contentAlignment = Alignment.Center) {
                FitLabel(o.uppercase(), T.label.copy(letterSpacing = 1.sp), if (on) C.bg else C.text)
            }
        }
    }
}

@Composable fun ScreenBar(title: String, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Column(modifier.fillMaxWidth().background(C.bg).statusBarsPadding()) {
        // A bar with no buttons is as tall as one with, so the bars of two panes line up.
        Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(start = if (leading != null) 4.dp else 16.dp, end = 4.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            leading?.invoke()
            Display(title, 30, modifier = Modifier.weight(1f).padding(start = if (leading != null) 4.dp else 0.dp), maxLines = 1)
            actions()
        }
        Rule(thick = true)
    }
}

@Composable fun IconBtn(icon: ImageVector, label: String, tint: Color = C.text, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).focusRing(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Image(rememberVectorPainter(icon), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint), modifier = Modifier.size(24.dp))
    }

/** An [IconBtn] with a second action on long press, also offered to screen readers under [longLabel]. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable fun IconBtnLong(icon: ImageVector, label: String, longLabel: String, onLongClick: () -> Unit, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).focusRing(CircleShape).combinedClickable(role = Role.Button, onLongClickLabel = longLabel, onLongClick = onLongClick, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Image(rememberVectorPainter(icon), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text), modifier = Modifier.size(24.dp))
    }

@Composable fun Panel(modifier: Modifier = Modifier, border: Color = C.line, fill: Color = C.surface, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(CardShape).background(fill).border(2.dp, border, CardShape), content = content)

@Composable fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, lines: Int = 1, onClick: () -> Unit) {
    val shape = if (lines == 1) PillShape else RoundedCornerShape(20.dp)
    // 40dp to look at, 48dp to touch.
    Box(modifier.heightIn(min = 48.dp).clip(shape).semantics { selected = on }.focusRing().clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.heightIn(min = 40.dp).clip(shape).background(if (on) C.text else Color.Transparent).border(2.dp, if (on) C.text else C.line, shape).padding(horizontal = 14.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            Text(text, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = if (on) C.bg else C.text, maxLines = lines, softWrap = lines > 1, overflow = TextOverflow.Ellipsis)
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
        val a by if (pulse && !reducedMotion()) rememberInfiniteTransition(label = "stop").animateFloat(1f, 0.35f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a") else remember { mutableStateOf(1f) }
        Box(Modifier.offset(x = (-26).dp, y = 5.dp).size(11.dp).alpha(a).clip(CircleShape).background(color))
        content()
    }
}

// ---------- Markdown (small, safe subset) ----------

@Composable fun Markdown(text: String, modifier: Modifier = Modifier, color: Color = C.text) {
    val blocks = remember(text) { parseBlocks(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { b ->
            when (b) {
                is Block.Code -> Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.surface2).horizontalScroll(rememberScrollState()).padding(12.dp)) {
                    Text(b.text, style = T.mono.copy(fontSize = 12.5.sp), color = C.text)
                }
                is Block.Heading -> Text(inline(b.text, color), style = T.bold.copy(fontSize = if (b.level == 1) 20.sp else 17.sp, lineHeight = 24.sp), color = color)
                is Block.Bullet -> Row {
                    Text(b.marker, style = T.body, color = C.text3, modifier = Modifier.width(22.dp))
                    Text(inline(b.text, color), style = T.body, color = color, modifier = Modifier.weight(1f))
                }
                is Block.Para -> Text(inline(b.text, color), style = T.body, color = color)
            }
        }
    }
}

private sealed interface Block {
    data class Code(val text: String) : Block
    data class Heading(val level: Int, val text: String) : Block
    data class Bullet(val marker: String, val text: String) : Block
    data class Para(val text: String) : Block
}

private fun parseBlocks(src: String): List<Block> {
    val out = mutableListOf<Block>()
    val lines = src.replace("\r", "").split("\n")
    var i = 0
    val para = StringBuilder()
    fun flush() { if (para.isNotBlank()) out += Block.Para(para.toString().trim()); para.clear() }
    while (i < lines.size) {
        val l = lines[i]
        when {
            l.trimStart().startsWith("```") -> {
                flush(); val code = StringBuilder(); i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) { code.appendLine(lines[i]); i++ }
                out += Block.Code(code.toString().trimEnd())
            }
            Regex("^#{1,3} ").containsMatchIn(l) -> { flush(); out += Block.Heading(l.takeWhile { it == '#' }.length, l.trimStart('#').trim()) }
            Regex("^\\s*[-*] ").containsMatchIn(l) -> { flush(); out += Block.Bullet("•", l.replaceFirst(Regex("^\\s*[-*] "), "")) }
            Regex("^\\s*\\d+[.)] ").containsMatchIn(l) -> { flush(); val n = Regex("\\d+").find(l)!!.value; out += Block.Bullet("$n.", l.replaceFirst(Regex("^\\s*\\d+[.)] "), "")) }
            l.isBlank() -> flush()
            else -> { if (para.isNotEmpty()) para.append('\n'); para.append(l) }
        }
        i++
    }
    flush()
    return out
}

private fun inline(s: String, base: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        when {
            s.startsWith("**", i) && s.indexOf("**", i + 2) > 0 -> {
                val e = s.indexOf("**", i + 2); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(i + 2, e)) }; i = e + 2
            }
            s[i] == '`' && s.indexOf('`', i + 1) > 0 -> {
                val e = s.indexOf('`', i + 1); withStyle(SpanStyle(fontFamily = Mono, fontSize = 14.sp, background = Color(0x22888880))) { append(s.substring(i + 1, e)) }; i = e + 1
            }
            s[i] == '*' && i + 1 < s.length && s[i + 1] != ' ' && s.indexOf('*', i + 1) > 0 && !s.startsWith("**", i) -> {
                val e = s.indexOf('*', i + 1); withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(s.substring(i + 1, e)) }; i = e + 1
            }
            else -> { append(s[i]); i++ }
        }
    }
}
