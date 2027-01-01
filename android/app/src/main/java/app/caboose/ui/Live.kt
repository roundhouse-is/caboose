package app.caboose.ui

import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.CornerRadius
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderTool
import app.caboose.folders.HealthChats
import app.caboose.folders.HealthWords
import app.caboose.folders.PrivateNotes
import app.caboose.surfaces.Links
import app.caboose.surfaces.LiveBus
import app.caboose.surfaces.Place
import app.caboose.agent.PartWords
import app.caboose.agent.ToolNames
import app.caboose.agent.Action
import app.caboose.agent.Catalog
import app.caboose.agent.Router
import app.caboose.agent.RtRoutes
import app.caboose.agent.SendQueue
import app.caboose.speech.EarCan
import app.caboose.speech.PhoneEar
import app.caboose.speech.SystemEar
import app.caboose.speech.WhoHears
import app.caboose.speech.Who
import app.caboose.speech.WhoSpeaks
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.draw.alpha
import android.view.HapticFeedbackConstants
import kotlin.math.cos
import kotlin.math.sin

/** With motion off the ring stays put, so the level reads from a bar below it, which takes this much more height. */
internal const val LEVEL_DP = 20

/** The least ms between two pictures of the wave: with the next frame of the screen that is 30 in a second. */
private const val WAVE_MS = 25L

/**
 * The turntable, with [size] across, and [shown] where what is around it makes it smaller still. [tapOver] is on the turntable alone, not on
 * the bar below it. [loud] is asked for each picture, and [LiveWave] says what the picture is. Only the drawing reads it, so nothing
 * is composed anew for it.
 */
@Composable
internal fun Turntable(loud: () -> Float, phase: LivePhase, muted: Boolean, still: Boolean, size: Dp = Adaptive.DIAL_DP.dp, tapOver: (() -> Unit)? = null, shown: Dp = size, wave: LiveWave = remember { LiveWave() }) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val state = WaveState.of(phase, muted); val small = shown.value < LiveWave.SMALL_UNDER
    val hears by rememberUpdatedState(loud)
    var look by remember { mutableStateOf(wave.look(0.0)) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    // With the screen off or another app in front nothing is drawn. Another page takes this one out of the composition.
    LaunchedEffect(state, still, small, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            fun show(nanos: Long) { val t = nanos / 1e9; wave.hear(t, hears().toDouble(), state); look = wave.look(t, small, still) }
            show(System.nanoTime())
            while (true) { delay(WAVE_MS); withInfiniteAnimationFrameNanos(::show) }
        }
    }
    // The turntable swings into place once when the screen opens.
    val enter = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { if (!still) enter.animateTo(1f, tween(600, easing = FastOutSlowInEasing)) }
    val accent = C.accent
    val tap = if (tapOver != null) Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Speak over the answer") { tapOver() } else Modifier
    Box(Modifier.testTag("live-dial").then(tap).size(size).alpha(enter.value).drawBehind {
        val basePx = Adaptive.DIAL_DP.dp.toPx()
        val k = (0.8f + 0.2f * enter.value) * (this.size.minDimension / basePx)
        withTransform({ scale(k, k) }) {
            val r = basePx / 2f; val now = look
            rotate(now.turn.toFloat() + (1f - enter.value) * -120f) {
                drawCircle(DarkC.line, r - 1.5.dp.toPx(), style = Stroke(2.dp.toPx()))
                for (i in 0 until 24) {
                    val a = Math.toRadians(i * 15.0)
                    drawLine(DarkC.line, Offset(center.x + (r * 0.8f) * cos(a).toFloat(), center.y + (r * 0.8f) * sin(a).toFloat()), Offset(center.x + (r - 2.dp.toPx()) * cos(a).toFloat(), center.y + (r - 2.dp.toPx()) * sin(a).toFloat()), 3.dp.toPx())
                }
            }
            val red = if (still) 186.dp else 172.dp + 28.dp * now.ring.toFloat()
            drawCircle(accent.copy(alpha = if (muted) 0.3f else 0.9f), (red / 2 - 1.5.dp).toPx(), style = Stroke(3.dp.toPx()))
            drawCircle(DarkC.text, 87.dp.toPx(), style = Stroke(2.dp.toPx()))
            for (b in now.boxes) drawRoundRect(if (b.red) accent else DarkC.text, center + Offset(b.x.dp.toPx(), b.y.dp.toPx()), Size(b.w.dp.toPx(), b.h.dp.toPx()), CornerRadius(if (b.round) minOf(2.0, b.h / 2).dp.toPx() else 0f))
        }
    })
    if (still) Box(Modifier.padding(top = (LEVEL_DP - 8).dp).testTag("live-level").widthIn(max = size).width(200.dp).height(8.dp).clip(CircleShape).background(DarkC.line).drawBehind { drawRect(accent, size = Size(this.size.width * look.level.toFloat(), this.size.height)) })
}

/** What back does in Live: an open sheet closes first, else the talk ends. A card that waits then gets no yes. */
internal enum class LiveBack { Sheet, End }
internal fun liveBackAction(sheetOpen: Boolean): LiveBack = if (sheetOpen) LiveBack.Sheet else LiveBack.End

/** The line that says which chat the words go to. */
internal fun liveWhere(open: Boolean, temporary: Boolean = false, title: String = ""): String = when { !open -> "New chat"; temporary -> "In your temporary chat"; title.isBlank() -> "In this chat"; else -> "In the chat: $title" }

/** A screen reader says these by itself. The words of the talk are not among them: the app speaks those. */

/** Before the first word only: that is when a person needs to know it. */
private const val BACKGROUND_NOTE = "Goes on with the screen off."

private fun hapticFor(phase: LivePhase): Int? = when (phase) {
    LivePhase.Listening -> HapticFeedbackConstants.CLOCK_TICK
    LivePhase.Thinking -> HapticFeedbackConstants.VIRTUAL_KEY
    LivePhase.Speaking -> HapticFeedbackConstants.CONTEXT_CLICK
    else -> null
}

/**
 * Whether [chat] is on a health folder, null while that is looked up. [about] is the folder of a chat without a message, see
 * [app.caboose.turns.Turn.about]. A talk that ends lets go of its chat before its screen is gone, so the folder counts until then.
 */
@Composable
internal fun liveHealth(chat: String?, about: String): Boolean? {
    val ctx = LocalContext.current
    val now = remember(chat, about) { HealthChats.folderId(ctx, chat).takeIf { it > 0L } ?: if (about.isEmpty()) 0L else FolderTool.folder(about) }
    val last = remember { longArrayOf(0L) }; if (now > 0L) last[0] = now
    val id = last[0]; val secret = remember(id) { PrivateNotes.of(ctx, chat) > 0 || FolderTool.secret(about) > 0 }
    var health by remember(id) { mutableStateOf(if (id > 0L) null else false) }
    LaunchedEffect(id) { if (id > 0L) health = secret || FolderDesk.dao(ctx).one(id)?.kind == Folder.HEALTH }
    return health
}

/**
 * The words of a talk. While the lock is shut over a chat on a health folder one line stands in their place, and the talk goes on. [asks] is
 * true while a question waits for the person.
 */
@Composable
internal fun LiveWords(health: Boolean?, asks: Boolean, align: TextAlign = TextAlign.Center, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    if (AppLockUi.hides(health != false) && health == true) {
        Text(if (asks) HealthWords.LIVE_HIDDEN_ASKS else HealthWords.LIVE_HIDDEN, style = T.body, color = DarkC.text2, textAlign = align, modifier = Told)
        CompositionLocalProvider(LocalC provides DarkC) { OutlineButton(HealthWords.UNLOCK, Modifier.padding(top = 12.dp)) { AppLockUi.unlocked(ctx, true) {} } }
    }
    AppLockUi.UnderLock(health != false) { content() }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
/** [look] is false when the server has no model that reads images: the camera controls are then not drawn at all. */
fun LiveScreen(vm: LiveVm, look: Boolean = true, /** Adds a server that can listen. */ onService: () -> Unit, onEnd: (here: Boolean, /** The saved talk's chat, when Live was its own. */ savedChat: String?) -> Unit) {
    val ctx = LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val lookUi = rememberLookUi(vm.look)
    LaunchedEffect(look) { if (!look) vm.look.cameraOff() }
    val phase by vm.phase.collectAsStateWithLifecycle()
    val muted by vm.muted.collectAsStateWithLifecycle()
    val heard by vm.heard.collectAsStateWithLifecycle()
    val said by vm.said.collectAsStateWithLifecycle()
    val saying by vm.saying.collectAsStateWithLifecycle()
    val tookBack by vm.tookBack.collectAsStateWithLifecycle()
    val steps by vm.steps.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val cards by vm.cards.list.collectAsStateWithLifecycle(); val asks = cards.any { it.asks }
    val richState by vm.rich.state.collectAsStateWithLifecycle()
    var richClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val richView = remember(richState, richClock) { vm.rich.view(richClock) }
    LaunchedEffect(richState) {
        val now = System.currentTimeMillis()
        richClock = now
        while (true) {
            val waitMs = vm.rich.view(System.currentTimeMillis()).nextDelayMs ?: break
            delay(waitMs.coerceAtLeast(16L))
            val t = System.currentTimeMillis()
            vm.rich.tick(t)
            richClock = t
        }
    }
    val err by vm.error.collectAsStateWithLifecycle()
    val secs by vm.seconds.collectAsStateWithLifecycle()
    val wait by vm.wait.collectAsStateWithLifecycle()
    // Kept here, so that the wave goes on when the turntable gets another size or place.
    val wave = remember { LiveWave() }
    val into by vm.into.collectAsStateWithLifecycle()
    // Kept while the screen closes, when the session has already let go of its chat.
    val name = remember { liveWhere(into != null, into?.turn?.temporary == true, into?.title.orEmpty()) }
    val health = liveHealth(vm.chat ?: into?.turn?.chat, into?.turn?.about.orEmpty()); val hidden = AppLockUi.hides(health != false)
    val temporary = into?.turn?.temporary == true
    var viewing by remember { mutableStateOf<Viewing?>(null) }
    var openResult by remember { mutableStateOf<LiveRichItem.Result?>(null) }
    LaunchedEffect(hidden) {
        if (hidden) { viewing = null; openResult = null }
        vm.cards.unlocked()
    }
    val readySeq = richState.readySeq
    var lastAnnounced by remember { mutableLongStateOf(readySeq) }
    LaunchedEffect(readySeq) {
        if (readySeq > lastAnnounced) {
            lastAnnounced = readySeq
            if (!hidden) view.announceForAccessibility(LiveRich.IMAGE_READY)
        }
    }
    val where = if (hidden) liveWhere(true) else name
    // Nobody hears yet, and this phone can after a download.
    var earless by remember { mutableStateOf(WhoHears.now(vm.prefs.value).isEmpty() && PhoneEar.can == EarCan.Load && app.caboose.agent.RtRoutes.pick(vm.prefs.value) == null) }
    val firstTime = remember(earless) { val s = vm.prefs.value; val hears = WhoHears.now(s).firstOrNull(); val speaks = WhoSpeaks.now(s).firstOrNull()
        if ((hears == Who.Phone || hears == Who.System) && !s.phoneHearsTold || speaks == Who.Phone && !s.phoneSpeaksTold) WhoHears.live(hears, speaks, anytime = LiveWays.chosen(s) == LiveWay.Anytime && app.caboose.agent.RtRoutes.pick(s) != null) else "" }
    LaunchedEffect(heard) { if (firstTime.isNotEmpty() && heard.isNotBlank()) vm.prefs.update { it.copy(phoneSpeaksTold = true, phoneHearsTold = it.phoneHearsTold || WhoHears.now(it).firstOrNull() in listOf(Who.Phone, Who.System)) } }
    var denied by remember { mutableStateOf(false) }
    val still = reducedMotion()
    val settings by vm.prefs.flow.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    // Only where both ways can run is there a choice (invariant 2). The way shown is the one that runs, else the one kept.
    val choice = remember(settings, lists) { LiveWays.offered(settings, lists) }
    val running by vm.drive.now.collectAsStateWithLifecycle()
    val way = running ?: LiveWays.chosen(settings)
    var choosing by remember { mutableStateOf(false) }
    var pickingModel by remember { mutableStateOf(false) }
    // Read again when the sheet opens, so an answer of this session can name the model an alias took.
    val answered by produceState<String?>(null, choosing) { value = vm.answeredBy() }
    val names = remember(settings, lists, answered) {
        val res = RtRoutes.route(settings, lists)?.second
        val route = res?.model
        LiveWayNames(route?.let { it.name.ifBlank { it.id } }.orEmpty(),
            LiveWays.turnsModel(Router.pick(Action.Live, settings, "").model, lists[settings.pick(app.caboose.data.ModelJob.Chat).server]?.models.orEmpty(), answered),
            from = route?.let { app.caboose.realtime.RtPicker.from(it.probed) }.orEmpty(),
            gone = res?.note.orEmpty())
    }
    val speakOver by vm.speakOver.collectAsStateWithLifecycle()
    val tapOver = speakOver.takeIf { phase == LivePhase.Speaking && !muted }
    var lastPhase by remember { mutableStateOf(LivePhase.Idle) }
    LaunchedEffect(phase, muted) {
        // Cues for turns the user can feel without looking. Muting stops them.
        if (!muted && phase != lastPhase) hapticFor(phase)?.let { view.performHapticFeedback(it) }
        lastPhase = phase
    }
    DisposableEffect(Unit) {
        val w = (view.context as android.app.Activity).window
        val c = androidx.core.view.WindowCompat.getInsetsController(w, view)
        val prev = c.isAppearanceLightStatusBars
        c.isAppearanceLightStatusBars = false
        onDispose { c.isAppearanceLightStatusBars = prev }
    }

    val links by GatewayLink.all.collectAsStateWithLifecycle()
    var needs by remember { mutableStateOf("") }
    fun begin() {
        needs = ServerLogic.liveNeeds(vm.prefs.value, GatewayLink.all.value)
        if (needs.isNotEmpty()) return
        LiveBus.start(ctx); vm.start()
    }
    var asked by remember { mutableStateOf(false) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // Android says no at once when it does not ask any more. Then only its settings help.
        if (ok) { denied = false; begin() } else { if (asked && !(view.context as android.app.Activity).shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) openAppSettings(ctx); denied = true }
        asked = false
    }
    // Back from the settings with the permission.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { if (denied && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { denied = false; begin() }; onPauseOrDispose { } }
    // Live cannot wait in a queue, so it starts by itself once its servers answer.
    LaunchedEffect(links) { if (needs.isNotEmpty() && links.values.none { it.link == Link.Checking } && ServerLogic.liveNeeds(vm.prefs.value, links).isEmpty()) begin() }
    LaunchedEffect(earless) {
        if (earless) return@LaunchedEffect
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin() else perm.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun finish() {
        // In an open chat the words are there to see.
        val here = vm.into.value != null
        val savedChat = if (!here && vm.savedTurns > 0) vm.chat else null
        vm.end()
        onEnd(here, savedChat)
    }
    androidx.activity.compose.BackHandler {
        when (liveBackAction(sheetOpen = choosing || lookUi.sheet)) {
            LiveBack.Sheet -> { if (choosing) choosing = false; if (lookUi.sheet) lookUi.sheet = false }
            LiveBack.End -> finish()
        }
    }

    val win = rememberWin(); val short = win.short; val big = bigText(); val font = win.fontScale
    val failed = phase == LivePhase.Error
    val label = when { failed -> "MIC OFF"; muted -> "MUTED"; phase == LivePhase.Idle -> "READY"; else -> "ON AIR" }
    val phaseWord = if (muted) "" else when (phase) { LivePhase.Starting -> "STARTING"; LivePhase.Listening -> "LISTENING"; LivePhase.Thinking -> "THINKING"; LivePhase.Speaking -> "SPEAKING"; else -> "" }
    val clock = "%d:%02d".format(secs / 60, secs % 60)
    val ready = !earless && !denied && needs.isEmpty()
    val filming = look && lookUi.filming()
    // From the first word of the talk on the turntable is small. It does not grow again, so nothing moves a second time.
    var begun by rememberSaveable { mutableStateOf(false) }
    val words = said.isNotBlank() || heard.isNotBlank() || tookBack.isNotBlank() || steps.isNotEmpty() || cards.isNotEmpty() || richView.work != null || richView.items.isNotEmpty() || folder != null || err.isNotBlank()
    if (words && ready) SideEffect { begun = true }
    val up = ready && (begun || words || filming)
    val asking = cards.firstOrNull { it.asks }
    // A picture or viewer that was made large would push the question away.
    LaunchedEffect(asking?.id) { if (asking != null) { lookUi.big = false; viewing = null; openResult = null } }
    val chip: @Composable (Modifier) -> Unit = { m -> if (choice) LiveWayChip(way, names, m) { choosing = true } }
    val head: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Lamp(if (muted) DarkC.amber else DarkC.accent, pulse = !muted && !failed)
                Text("$label · $clock", style = T.label.copy(letterSpacing = 1.6.sp), color = if (muted) DarkC.amber else DarkC.text)
            }
            // The rest of the width and no more, so it never runs into the clock. Large text leaves no room for it here, so it scrolls with the words.
            if (!big) chip(Modifier.padding(start = 12.dp).weight(1f, fill = false))
        }
        val place: @Composable (Modifier) -> Unit = { Text(where, style = T.small, color = DarkC.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = it) }
        // Beside the place, so that the camera moves nothing under it.
        if (!big) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { place(Modifier.weight(1f)); if (look) lookUi.IndicatorPill() }
        else { place(Modifier.fillMaxWidth()); if (look) Box(Modifier.fillMaxWidth()) { lookUi.IndicatorPill() } }
    }
    val controls: @Composable () -> Unit = {
        // On a narrow screen the gaps give way, so that every button stays round.
        Row(horizontalArrangement = Arrangement.spacedBy(((win.widthDp - 40 - 208) / 2).coerceIn(4, 20).dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = if (short) 0.dp else 12.dp, bottom = 8.dp)) {
            if (!earless) Box(Modifier.size(64.dp).clip(CircleShape).background(if (muted) DarkC.text else Color.Transparent).border(2.dp, DarkC.text, CircleShape).focusRing(CircleShape)
                .toggleable(muted, role = Role.Switch) { vm.toggleMute() }.semantics { contentDescription = "Mute microphone" }, contentAlignment = Alignment.Center) {
                Image(rememberVectorPainter(if (muted) Ic.MicOff else Ic.Mic), null, colorFilter = ColorFilter.tint(if (muted) Coal950 else DarkC.text), modifier = Modifier.size(26.dp))
            }
            Box(Modifier.size(80.dp).clip(CircleShape).background(DarkC.accent).focusRing(CircleShape).clickable(role = Role.Button) { finish() }.semantics { contentDescription = "End live session" }, contentAlignment = Alignment.Center) {
                Image(rememberVectorPainter(Ic.Close), null, colorFilter = ColorFilter.tint(DarkC.onAccent), modifier = Modifier.size(32.dp))
            }
            if (earless) Unit else if (look) lookUi.CameraToggle() else Spacer(Modifier.size(64.dp))
        }
    }
    val state: @Composable (Modifier) -> Unit = { m -> FitLabel(phaseWord, T.label.copy(letterSpacing = 1.6.sp), DarkC.text3, m) }
    // Without echo cancelling the phone would hear its own answer, so it does not listen while it speaks.
    // The circle is not drawn in every layout, so the same is a button too.
    val over: @Composable () -> Unit = { if (tapOver != null) CompositionLocalProvider(LocalC provides DarkC) { Box(Modifier.offset(x = (-8).dp)) { TextAction("Speak over the answer") { tapOver() } } } }
    val again: @Composable () -> Unit = { CompositionLocalProvider(LocalC provides DarkC) { TextAction("Try again") { begin() } } }
    val stage: @Composable (Modifier) -> Unit = { place ->
        BoxWithConstraints(place) {
            val scroll = rememberScrollState()
            val beside = LiveRoom.dial(win.heightDp.toFloat(), big)
            // What was heard stands beside the turntable. Where there is none it stands for the answer until that comes.
            val quoted = !short && !big
            val text = when {
                hidden || !up -> ""
                tookBack.isNotBlank() -> tookBack
                said.isNotBlank() -> liveCaption(said, saying, voice = err.isBlank())
                else -> ""
            }
            var answer by remember { mutableStateOf(LiveAnswer(text)) }
            val now = remember(text) { answer.next(text) }; SideEffect { answer = now }
            // Its first words give the size, so an answer that grows does not get smaller while somebody reads it.
            val size = if (big || short || win.heightDp < 700) 24 else if (now.first.length > 110) 22 else 28
            val sp = Adaptive.headingSp(size, font)
            val line = with(androidx.compose.ui.platform.LocalDensity.current) { (sp * 1.25f).sp.toDp() }
            var bottom by remember { mutableIntStateOf(0) }
            FollowWords(scroll, now, still) { bottom }
            val weather = remember(steps) { weatherOf(steps).takeIf { steps.none { it.status == "running" || it.status == "waiting" } } }
            // What asks, was done, is actively shown in the working row, or has a picture/result row leaves the step track.
            val track = steps.filter { s -> cards.none { it.id == s.id } && s.id !in richView.claimedStepIds }
            val others: @Composable (Dp) -> Unit = { availRest ->
                CompositionLocalProvider(LocalC provides DarkC) {
                    if (look) lookUi.Receipt()
                    // The card takes the place of the finished steps.
                    if (weather != null) WeatherCardView(weather, steps, talk = true)
                    else if (track.isNotEmpty()) {
                        // The last three calls, oldest first, so the newest sits nearest the buttons.
                        Track(Modifier.padding(start = 8.dp).fillMaxWidth()) {
                            track.takeLast(3).forEach { st ->
                                if (st.parts.isNotEmpty()) {
                                    TrackStop(if (st.status == "running") DarkC.amber else DarkC.green, pulse = st.status == "running") { Text(PartWords.quiet(listOf(st)) ?: PartWords.folded(st), style = T.small, color = Color(0xFFB9B7A9)) }
                                    return@forEach
                                }
                                val col = when (st.status) { "done" -> DarkC.green; "failed" -> DarkC.accent; "denied" -> DarkC.text3; else -> DarkC.amber }
                                TrackStop(col, pulse = st.status == "running") { Column { Text(ToolNames.full(st.name) + " · " + when (st.status) { "waiting" -> "needs approval"; "denied" -> "skipped"; else -> st.status }, style = T.small, color = DarkC.text2, maxLines = 1)
                                    if (st.status == "running" && st.result.isNotBlank()) Text(st.result, style = T.small, color = DarkC.text) } }
                            }
                        }
                    }
                    folder?.let { f -> TalkFolder(f.content, { vm.undoNote(f) }, { vm.choosePerson(f, it) }) { to -> val place = to ?: vm.chat?.let { Place.Chat(it) }; val here = vm.into.value != null; val savedChat = if (!here && vm.savedTurns > 0) vm.chat else null; vm.end(); onEnd(here, savedChat); if (place != null) Links.wanted.value = place } }
                    PageButtons(steps, "")
                    val done = cards.filter { it.id != asking?.id }
                    val richHasOpen = richView.openKey != null || (richView.work != null && !richView.work.isStopped)
                    val doneIsNewer = done.isNotEmpty() && (!richHasOpen || (richView.work == null && done.last().atMs > richView.lastItemAtMs))
                    val effectiveRich = if (doneIsNewer && richView.openKey != null) richView.copy(openKey = null) else richView
                    val renderDone: @Composable () -> Unit = {
                        if (done.isNotEmpty()) LiveCardList(done, by = vm.cards, openNewest = doneIsNewer, onUndo = vm::undo) { id, allow, always -> vm.resolve(id, allow, always) }
                    }
                    val renderRich: @Composable () -> Unit = {
                        LiveRichList(
                            view = effectiveRich,
                            availRest = availRest,
                            windowHeightDp = win.heightDp.toFloat(),
                            short = short,
                            big = big,
                            still = still,
                            onStop = vm::stopWork,
                            onOpenImage = { viewing = it },
                            onOpenResult = { openResult = it },
                            onMissing = vm.rich::markMissing,
                        )
                    }
                    if (doneIsNewer) { renderRich(); renderDone() } else { renderDone(); renderRich() }
                }
            }
            // The turntable at the start leaves the room that its words need.
            val first = if (short || earless || denied && big || big && firstTime.isNotEmpty()) 0.dp else minOf(Adaptive.dialDp(maxHeight.value - if (still) LEVEL_DP.toFloat() else 0f, font).dp, maxWidth)
            LiveStage(up, still, big, first, if (short) 0.dp else beside.dp, line, LiveRoom.lines(win.heightDp.toFloat()), scroll, Modifier.fillMaxSize(),
                dial = if (short) null else { s -> Turntable(vm::loud, phase, muted, still, s, tapOver, wave = wave) },
                picture = if (filming && !short) { { lookUi.Preview() } } else null,
                tag = { if (!short) Column {
                    if (phaseWord.isNotEmpty()) state(Modifier)
                    if (!big) over()
                    val lines = if (beside < 96 || font > 1.15f) 2 else 3
                    if (quoted && !hidden && heard.isNotBlank()) Text("“$heard”", style = T.small, color = DarkC.text2, maxLines = if (tapOver != null) lines - 2 + (if (beside < 96) 1 else 0) else lines, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                } },
                words = { Column(Modifier.fillMaxSize().fades(scroll).verticalScroll(scroll), horizontalAlignment = if (up) Alignment.Start else Alignment.CenterHorizontally) {
                    if (!up && first > 0.dp) Spacer(Modifier.height(START_TOP + first + (if (still) LEVEL_DP.dp else 0.dp) + 28.dp))
                    when {
                        earless -> CompositionLocalProvider(LocalC provides DarkC) {
                            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                val ear by PhoneEar.state.collectAsStateWithLifecycle(); val s by vm.prefs.flow.collectAsStateWithLifecycle()
                                Display(earTitle(ear.at), 30)
                                EarChoice(s, "Start talking", onService) { earless = false }
                            }
                        }
                        denied -> { Text("MICROPHONE OFF", style = T.display(Adaptive.headingSp(36, font)), color = DarkC.text, textAlign = TextAlign.Center); Text("Caboose needs it to hear you.", style = T.body, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp, bottom = 16.dp))
                            CompositionLocalProvider(LocalC provides DarkC) { OutlineButton("Allow") { asked = true; perm.launch(Manifest.permission.RECORD_AUDIO) } } }
                        needs.isNotEmpty() -> Text(needs, style = T.body, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Told)
                    }
                    if (hidden && ready && err.isNotBlank()) Text(err, style = T.body, color = DarkC.accentText, textAlign = TextAlign.Center, modifier = Told)
                    if (failed && (hidden || !ready)) again()
                    LiveWords(health, asks = asks, if (up) TextAlign.Start else TextAlign.Center) {
                        if (up) {
                            Column(Modifier.testTag("live-answer").fillMaxWidth().onSizeChanged { bottom = it.height }) {
                                // On its side the turntable strip is hidden, so keep what was heard above the answer.
                                if (short && !hidden && heard.isNotBlank()) Text("“$heard”", style = T.small, color = DarkC.text2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp))
                                if (text.isNotEmpty()) Text(text, style = T.body.copy(fontSize = sp.sp, lineHeight = (sp * 1.25f).sp, fontWeight = FontWeight.Bold, textDirection = TextDirection.Content), color = DarkC.text, modifier = (if (tookBack.isNotBlank()) Told else Modifier).fillMaxWidth())
                                else if (err.isNotBlank()) Text(err, style = T.body, color = DarkC.accentText, modifier = Told)
                                else if (heard.isNotBlank()) { if (!quoted && !short) Text("“$heard”", style = T.body, color = DarkC.text2) }
                                else if (!begun && cards.isEmpty()) Text(if (phase == LivePhase.Starting) "One moment" else "Say something", style = T.body.copy(fontSize = sp.sp, lineHeight = (sp * 1.25f).sp, fontWeight = FontWeight.Bold), color = DarkC.text)
                                // On its side there is no turntable to tap. It is followed with the words, or a long answer would hide it.
                                if (big || short) over()
                            }
                            // Beside the words, which are then the only answer there is.
                            if (err.isNotBlank() && text.isNotEmpty() && tookBack.isBlank()) Text(err, style = T.small, color = DarkC.accentText, modifier = Told.padding(top = 10.dp))
                            if (wait.isNotBlank()) Text(wait, style = T.small, color = DarkC.text2, modifier = Told.padding(top = 10.dp))
                            if (failed) again()
                            // In large text the cards are as high as the screen, so all of it scrolls as one.
                            if (big) Column(Modifier.padding(top = LiveRoom.GAP.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { others(Dp.Unspecified) }
                        } else if (ready) {
                            if (firstTime.isEmpty() || !big) Text(if (phase == LivePhase.Starting || phase == LivePhase.Thinking) "One moment" else "Say something", style = T.display(Adaptive.headingSp(40, font)), color = DarkC.text, textAlign = TextAlign.Center)
                            if (wait.isNotBlank()) Text(wait, style = T.small, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Told.padding(top = 10.dp))
                            if (firstTime.isNotEmpty()) Text(firstTime, style = T.body, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
                            if (!big || firstTime.isEmpty()) Text(BACKGROUND_NOTE, style = T.small, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
                        }
                    }
                    if (big && !earless) { chip(Modifier.padding(top = 12.dp)); if (look && asking == null) lookUi.Bar() }
                } },
                rest = { if (!big && !hidden) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val availRest = if (constraints.hasBoundedHeight) maxHeight else Dp.Unspecified
                        val list = rememberScrollState()
                        // The newest stands on the buttons, and that is where the eye is.
                        val newest = listOfNotNull(cards.lastOrNull()?.id, richView.newestKey).joinToString("|").ifEmpty { null }
                        // A part of a card that a tap opens grows under the finger, so from the first touch on the list stays where it is.
                        var held by remember(newest) { mutableStateOf(false) }
                        LaunchedEffect(newest) { if (newest != null) snapshotFlow { list.maxValue }.collect { if (!held && it != Int.MAX_VALUE) list.scrollTo(it) } }
                        Column(Modifier.fillMaxWidth().pointerInput(newest) { awaitPointerEventScope { while (true) { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); held = true } } }.fades(list).verticalScroll(list), verticalArrangement = Arrangement.spacedBy(8.dp)) { others(availRest) }
                    }
                } },
                pin = { if (!hidden) asking?.gate?.let { g -> CompositionLocalProvider(LocalC provides DarkC) { key(asking.id) { LiveAsks(asking.id, g) { id, allow, always -> vm.resolve(id, allow, always) } } } } })
        }
    }
    // Who types into a card needs its field and its button over the keyboard. The buttons of Live give their room to it and come back with the keyboard closed.
    val types = WindowInsets.isImeVisible
    val ground = Modifier.fillMaxSize().background(Coal950).systemBarsPadding().displayCutoutPadding().imePadding()
    // A short window has no height for all of it in one column: the buttons and the turntable go to the left, and the words have the whole height.
    if (short) Row(ground.padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(30.dp)) {
        Column(Modifier.width(300.dp).fillMaxHeight().semantics { isTraversalGroup = true }, horizontalAlignment = Alignment.CenterHorizontally) {
            head()
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = if (filming) 8.dp else 0.dp), contentAlignment = Alignment.Center) {
                val room = minOf(150.dp, maxHeight - 10.dp - (24 * font).dp - if (still) LEVEL_DP.dp else 0.dp)
                if (filming) lookUi.Preview(short = true)
                else if (!earless) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (room >= 60.dp) Turntable(vm::loud, phase, muted, still, room, tapOver, wave = wave)
                    if (phaseWord.isNotEmpty()) state(Modifier.padding(top = 6.dp))
                }
            }
            if (!types) controls()
        }
        Column(Modifier.weight(1f).fillMaxHeight().semantics { isTraversalGroup = true }) { stage(Modifier.weight(1f).fillMaxWidth()); if (look && !earless && !big) lookUi.Bar(true) }
    } else Column(ground.padding(horizontal = 20.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // In large text the name of the website would have no room over the field.
        if (!types || !big) head()
        stage(Modifier.weight(1f).fillMaxWidth().padding(top = 14.dp))
        if (look && !earless && !big && !types) lookUi.Bar()
        if (!types) controls()
    }
    if (look) lookUi.Sheet()
    viewing?.let { v -> CompositionLocalProvider(LocalC provides DarkC) { ImageViewer(v, canSave = !temporary, tempShareDir = vm.shareDir()) { viewing = null } } }
    openResult?.let { item -> LiveResultViewer(item, vm.dbNow(), vm.filesDir(), vm.shareDir(), health != false) { openResult = null } }
    if (choosing) LiveWaySheet(way, names, { choosing = false }, onPickModel = { pickingModel = true }) { vm.drive.pick(it); choosing = false }
    if (pickingModel) CompositionLocalProvider(LocalC provides DarkC) {
        val liveJob = app.caboose.data.ModelJob.Live
        val use = app.caboose.agent.Jobs.use(settings, liveJob, lists)
        val groups = pickGroups(settings, lists, liveJob)
        val current = app.caboose.data.JobPick(
            settings.of(liveJob).id,
            if (settings.pick(liveJob).model.isNotEmpty() && use?.gone.isNullOrEmpty()) use?.model.orEmpty() else "",
        )
        PickSheet(
            liveJob.label, groups, current, typeFor = false,
            none = app.caboose.realtime.RtPicker.CHOSEN,
            header = names.gone,
            onClose = { pickingModel = false },
        ) { chosen ->
            val before = RtRoutes.pick(vm.prefs.value, lists)?.let { it.server.id to it.model.id }
            vm.prefs.update { it.choose(liveJob, chosen.model, chosen.server) }
            val after = RtRoutes.pick(vm.prefs.value, lists)
            if (after != null && (after.server.id to after.model.id) != before) {
                vm.drive.restart("Now using ${app.caboose.realtime.RtPicker.displayName(after.model)}.")
            }
        }
    }
}
