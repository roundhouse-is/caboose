package app.caboose.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.caboose.vision.Indicator
import app.caboose.vision.Look
import app.caboose.vision.LookNotice
import app.caboose.vision.LookSession
import app.caboose.vision.LookState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long a note about the camera stays: long enough to be read once. */
private const val LOOK_NOTE_MS = 4_000L

private val Paper = DarkC.text
private val Dim = DarkC.text2
private val CameraRed = DarkC.accent

/** Where a permission can still be allowed after Android stops asking. */
internal fun openAppSettings(ctx: android.content.Context) = ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

/**
 * The camera controls of the Live screen. Live calls the pieces where they sit; each one draws nothing while
 * the camera is off or the server has no vision model, so a hidden feature leaves no trace.
 */
@Stable
class LookUi(val session: LookSession, private val ctx: android.content.Context, private val askPermission: () -> Unit) {
    var sheet by mutableStateOf(false)
    var declined by mutableStateOf(false)
    var blocked by mutableStateOf(false)
    var front by mutableStateOf(false)
    var big by mutableStateOf(false)
    var note by mutableStateOf("")

    fun toggle(state: LookState) {
        if (state.camera) { session.cameraOff(); return }
        blocked = false
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) session.cameraOn() else sheet = true
    }
    fun accept() { sheet = false; askPermission() }
    fun decline() { sheet = false; declined = true }
    fun granted(ok: Boolean) { if (ok) session.cameraOn() else { blocked = true; declined = true } }
    fun openSettings() = openAppSettings(ctx)
}

@Composable
fun rememberLookUi(session: LookSession): LookUi {
    val ctx = LocalContext.current
    lateinit var ui: LookUi
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> ui.granted(ok) }
    ui = remember(session) { LookUi(session, ctx) { perm.launch(Manifest.permission.CAMERA) } }
    val state by session.state.collectAsStateWithLifecycle()
    val notice by session.notice.collectAsStateWithLifecycle()
    val view = LocalView.current
    // The camera is never held in the background: the app stopping or the screen closing turns it off and drops the frame.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.cameraOff() }
    DisposableEffect(session) { onDispose { session.cameraOff() } }
    var wasOn by remember { mutableStateOf(false) }
    LaunchedEffect(state.camera) {
        if (wasOn && !state.camera) view.announceForAccessibility("Camera off")
        wasOn = state.camera
    }
    LaunchedEffect(notice) {
        when (notice) {
            LookNotice.AutoOff -> android.widget.Toast.makeText(ctx, Look.autoOffLine(session.state.value), android.widget.Toast.LENGTH_SHORT).show()
            LookNotice.FrameDropped -> ui.note = "That picture got lost. It was not sent."
            LookNotice.Unavailable -> ui.note = "Camera unavailable"
            null -> {}
        }
        if (notice != null) { session.notice.value = null; if (notice != LookNotice.AutoOff) { delay(LOOK_NOTE_MS); ui.note = "" } }
    }
    return ui
}

@Composable
private fun collect(ui: LookUi): LookState = ui.session.state.collectAsStateWithLifecycle().value

/** Beside ON AIR in the top rule, text and lamp, never colour alone. */
@Composable
fun LookUi.IndicatorPill() {
    val s = collect(this)
    val ind = Look.indicator(s)
    if (ind == Indicator.Off) return
    val sending = ind == Indicator.Sending
    val text = if (sending) "CAMERA SENDING" else "CAMERA ON"
    Row(Modifier.padding(top = 6.dp).clearAndSetSemantics { liveRegion = LiveRegionMode.Polite; contentDescription = if (sending) "Camera sending" else "Camera on" },
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Lamp(if (sending) DarkC.amber else CameraRed, pulse = sending)
        Text(text, style = T.label.copy(letterSpacing = 1.6.sp), color = if (sending) DarkC.amber else Paper)
    }
}

/** Whether the camera is on and its picture is shown. */
@Composable
fun LookUi.filming(): Boolean = collect(this).camera

/** In a [short] window it is as high as the room it is given. */
@Composable
fun LookUi.Preview(short: Boolean = false, modifier: Modifier = Modifier.fillMaxWidth()) {
    val s = collect(this)
    if (!s.camera) return
    val small = LocalDensity.current.fontScale > 1.3f
    val flash = remember { Animatable(0f) }
    LaunchedEffect(s.lastLookAt) { if (s.frameAt != null) { flash.snapTo(0.8f); flash.animateTo(0f, tween(120)) } }
    Row(modifier.padding(top = 8.dp), horizontalArrangement = if (short) Arrangement.Center else Arrangement.End) {
        val size = when { short -> Modifier.fillMaxHeight().aspectRatio(3f / 4f, matchHeightConstraintsFirst = true); big -> Modifier.fillMaxWidth(0.6f).aspectRatio(3f / 4f); small -> Modifier.size(72.dp, 96.dp); else -> Modifier.size(96.dp, 128.dp) }
        Box(size.clip(RoundedCornerShape(12.dp)).border(2.dp, DarkC.line, RoundedCornerShape(12.dp))
            .clickable(enabled = !short, role = Role.Button, onClickLabel = if (big) "Shrink preview" else "Enlarge preview") { big = !big }
            .semantics { contentDescription = "Camera preview" }) {
            LiveCamera(front, onGrabber = { session.grabber = it }, onFailed = { session.failed() })
            Box(Modifier.matchParentSize().alpha(flash.value).background(Color.White))
            Box(Modifier.align(Alignment.BottomStart).size(48.dp).clickable(role = Role.Button) { front = !front }.semantics { contentDescription = if (front) "Use rear camera" else "Use front camera" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(Coal950), contentAlignment = Alignment.Center) {
                    Text("F", style = T.monoB, color = Paper)
                }
            }
        }
    }
}

/** The camera switch for the control row, in the slot the mute button's mirror used to leave empty. */
@Composable
fun LookUi.CameraToggle() {
    val s = collect(this)
    if (declined && !s.camera) { Spacer(Modifier.size(64.dp)); return }
    Box(Modifier.size(64.dp).clip(CircleShape).background(if (s.camera) Paper else Color.Transparent).border(2.dp, Paper, CircleShape).focusRing(CircleShape)
        .toggleable(s.camera, role = Role.Switch) { toggle(s) }.semantics { contentDescription = "Camera"; stateDescription = if (s.camera) "On" else "Off" }, contentAlignment = Alignment.Center) {
        Image(rememberVectorPainter(Ic.Cam), null, colorFilter = ColorFilter.tint(if (s.camera) Coal950 else Paper), modifier = Modifier.size(26.dp))
    }
}

/** The chip, the Every turn switch and the Look button, above the control row. In a [short] window the last two share a line, else the way out would be pushed off the screen. */
@Composable
fun LookUi.Bar(short: Boolean = false) {
    val s = collect(this)
    // Clear of the words above, which scroll under this edge.
    Column(Modifier.fillMaxWidth().padding(top = if (s.camera) (if (short) 4.dp else 16.dp) else 0.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (blocked) Text("Camera is blocked. Open settings.", style = T.small, color = DarkC.amber, textAlign = TextAlign.Center,
            modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { openSettings() }.wrapContentHeight(Alignment.CenterVertically))
        if (note.isNotEmpty()) Text(note, style = T.small, color = Dim, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (!s.camera) return@Column
        Look.chip(s)?.let { Text(it, style = T.small, color = Paper, textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
        if (short) Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            EveryTurn(s, why = false, Modifier.weight(1f)); LookButton(s, Modifier.weight(1f))
        } else { EveryTurn(s, why = true); Spacer(Modifier.height(8.dp)); LookButton(s) }
    }
}

@Composable
private fun LookUi.EveryTurn(s: LookState, why: Boolean, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(s.everyTurn, role = Role.Switch) { session.everyTurn(it) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Send a picture each time I speak", style = T.small, color = Paper)
            if (why) Text("When you finish speaking, one picture goes with your words.", style = T.small, color = DarkC.text3)
        }
        SwitchMark(s.everyTurn)
    }
}

@Composable
private fun LookUi.LookButton(s: LookState, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val ready = s.frameAt != null
    val enabled = Look.canLook(s)
    Box(modifier.fillMaxWidth().heightIn(min = 48.dp).clip(PillShape).background(if (enabled) Paper else DarkC.surface2).focusRing(PillShape)
        .clickable(enabled = enabled, role = Role.Button) { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); session.look() }
        .semantics { contentDescription = "Look. Send a picture with your next words" }, contentAlignment = Alignment.Center) {
        Text(if (ready) "REPLACE" else "LOOK", style = T.label.copy(letterSpacing = 1.6.sp), color = if (enabled) Coal950 else DarkC.text3)
    }
}

/** A track stop after a turn that carried a frame. Text only: the frame is not kept to show again. */
@Composable
fun LookUi.Receipt() {
    val s = collect(this)
    if (s.sent == 0) return
    CompositionLocalProvider(LocalC provides DarkC) {
        Track(Modifier.padding(top = 10.dp, start = 8.dp).fillMaxWidth()) {
            TrackStop(DarkC.green) { Text("Looked at ${s.sent} ${if (s.sent == 1) "picture" else "pictures"}", style = T.mono, color = Dim, maxLines = 1) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookUi.Sheet() {
    if (!sheet) return
    ModalBottomSheet(onDismissRequest = { sheet = false }, containerColor = Coal950, contentColor = Paper) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("SHOW CABOOSE WHAT YOU SEE", style = T.display(Adaptive.headingSp(26, androidx.compose.ui.platform.LocalConfiguration.current.fontScale)), color = Paper)
            Text("The camera shows a preview on this phone. A picture goes to your server only when you tap Look, or each time you speak if you turn that on. Nothing is sent in the background. You can turn the camera off at any time.", style = T.body, color = Dim)
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(PillShape).background(Paper).clickable(role = Role.Button) { accept() }, contentAlignment = Alignment.Center) {
                Text("Turn on camera", style = T.label, color = Coal950)
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(PillShape).border(2.dp, DarkC.edge, PillShape).clickable(role = Role.Button) { decline() }, contentAlignment = Alignment.Center) {
                Text("Not now", style = T.label, color = Paper)
            }
        }
    }
}
