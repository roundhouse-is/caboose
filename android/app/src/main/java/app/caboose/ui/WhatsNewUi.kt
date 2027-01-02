package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.BuildConfig
import app.caboose.data.News
import app.caboose.data.Prefs

/**
 * One line that says that the app was updated, until its news is opened, the line is closed, or its 7-day window expires.
 * With [keepsRoom] its room stays empty after closing for as long as this screen is open, so what is under it does not move under a finger.
 */
@Composable
fun NewsLine(inset: Dp = 0.dp, keepsRoom: Boolean = true, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    val s by prefs.flow.collectAsStateWithLifecycle()
    val window by prefs.newsWindowFlow.collectAsStateWithLifecycle()
    val news = remember { News.of(ctx) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumed++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val due = News.line(news, s.newsSeen)
    val now = remember(due, BuildConfig.VERSION_NAME, resumed) { System.currentTimeMillis() }
    val effective = News.startWindow(window, BuildConfig.VERSION_NAME, due, now)
    LaunchedEffect(due, BuildConfig.VERSION_NAME) { if (due) prefs.ensureNewsWindow(due = true, now = now) }
    val on = News.lineVisible(news, s.newsSeen, BuildConfig.VERSION_NAME, effective, now)
    val room = remember { on }
    var closed by remember { mutableStateOf(false) }
    if (!on && !(room && keepsRoom && closed)) return
    Column(Modifier.fillMaxWidth().then(if (on) Modifier else Modifier.clearAndSetSemantics {}.drawWithContent {})) {
        Rule()
        Row(Modifier.fillMaxWidth().padding(start = inset), verticalAlignment = if (bigText()) Alignment.Top else Alignment.CenterVertically) {
            Text(
                buildAnnotatedString {
                    withStyle(T.small.toSpanStyle().copy(color = C.text2, fontWeight = FontWeight.Normal)) { append(News.UPDATED) }
                    append(" ")
                    withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(News.TITLE.replace(' ', ' ')) }
                },
                style = T.bold, color = C.text,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRing(CardShape).clickable(enabled = on, role = Role.Button, onClick = onOpen).padding(vertical = 12.dp),
            )
            if (on) IconBtn(Ic.Close, "Close: Caboose was updated", C.text2) { closed = true; prefs.markNewsSeen() } else Spacer(Modifier.size(48.dp))
        }
        Rule()
    }
}

/** Settings, More, What's new: what changed on this phone, newest first. Opening it ends the line on Chats. */
@Composable
fun WhatsNewPage(news: List<News.Release> = News.of(LocalContext.current)) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    // As it was when the page was opened, so the rule stays for as long as somebody reads. The next time it is gone.
    val was = rememberSaveable { prefs.ran.before }
    LaunchedEffect(Unit) { prefs.markNewsSeen(); prefs.keep(prefs.ran.copy(before = "")) }
    val had = remember(news, was) { News.had(news, was) }
    val size = Adaptive.headingSp(24, LocalConfiguration.current.fontScale)
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        news.forEachIndexed { i, r ->
            if (had?.above == r.version) Column(Modifier.padding(top = 20.dp)) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(C.text))
                Text(had.words, style = T.bold.copy(fontSize = T.small.fontSize, lineHeight = T.small.lineHeight), color = C.text, modifier = Modifier.padding(top = 8.dp))
            } else if (i > 0) Box(Modifier.padding(top = 20.dp)) { Rule() }
            Text(r.version, style = T.bold.copy(fontSize = size.sp, lineHeight = (size * 1.2f).sp), color = C.text, modifier = Modifier.padding(top = 16.dp).semantics { heading() })
            Text(r.date, style = T.small, color = C.text2, modifier = Modifier.padding(top = 2.dp))
            if (r.new.isEmpty() && r.fixed.isEmpty()) Text(News.SMALL, style = T.body, color = C.text, modifier = Modifier.padding(top = 12.dp))
            Part("New", r.new)
            Part("Fixed", r.fixed)
        }
    }
}

@Composable
private fun Part(title: String, lines: List<String>) {
    if (lines.isEmpty()) return
    Text(title, style = T.bold, color = C.text, modifier = Modifier.padding(top = 14.dp).semantics { heading() })
    lines.forEach { l ->
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // The dot stands in the middle of the first line, at every text size.
            Box(Modifier.height(with(androidx.compose.ui.platform.LocalDensity.current) { T.body.lineHeight.toDp() }), contentAlignment = Alignment.Center) { Box(Modifier.size(6.dp).background(C.edge, CircleShape)) }
            Text(l, style = T.body, color = C.text, modifier = Modifier.weight(1f))
        }
    }
}
