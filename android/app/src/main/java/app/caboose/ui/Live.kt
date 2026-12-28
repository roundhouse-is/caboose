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
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.ui.draw.scale
import android.view.HapticFeedbackConstants
import kotlin.math.cos
import kotlin.math.sin

/** With motion off the ring stays put, so the level reads from a bar below it, which takes this much more height. */
private const val LEVEL_DP = 20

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
    Box(Modifier.testTag("live-dial").then(tap).size(size).wrapContentSize(unbounded = true).size(Adaptive.DIAL_DP.dp).alpha(enter.value).scale((0.8f + 0.2f * enter.value) * (size / Adaptive.DIAL_DP.dp)).drawBehind {
        val r = this.size.minDimension / 2; val now = look
        rotate(now.turn.toFloat() + (1f - enter.value) * -120f) {
            drawCircle(DarkC.line, r - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
            for (i in 0 until 24) {
                val a = Math.toRadians(i * 15.0)
                drawLine(DarkC.line, Offset(center.x + (r * 0.8f) * cos(a).toFloat(), center.y + (r * 0.8f) * sin(a).toFloat()), Offset(center.x + (r - 2.dp.toPx()) * cos(a).toFloat(), center.y + (r - 2.dp.toPx()) * sin(a).toFloat()), 3.dp.toPx())
            }
        }
        val red = if (still) 186.dp else 172.dp + 28.dp * now.ring.toFloat()
        drawCircle(accent.copy(alpha = if (muted) 0.3f else 0.9f), (red / 2 - 1.5.dp).toPx(), style = Stroke(3.dp.toPx()))
        drawCircle(DarkC.text, 87.dp.toPx(), style = Stroke(2.dp.toPx()))
        for (b in now.boxes) drawRoundRect(if (b.red) accent else DarkC.text, center + Offset(b.x.dp.toPx(), b.y.dp.toPx()), Size(b.w.dp.toPx(), b.h.dp.toPx()), CornerRadius(if (b.round) minOf(2.0, b.h / 2).dp.toPx() else 0f))
    })
    if (still) Box(Modifier.padding(top = (LEVEL_DP - 8).dp).testTag("live-level").widthIn(max = size).width(200.dp).height(8.dp).clip(CircleShape).background(DarkC.line).drawBehind { drawRect(accent, size = Size(this.size.width * look.level.toFloat(), this.size.height)) })
}

/** What back does in Live: an open sheet closes first, else the talk ends. A card that waits then gets no yes. */
internal enum class LiveBack { Sheet, End }
internal fun liveBackAction(sheetOpen: Boolean): LiveBack = if (sheetOpen) LiveBack.Sheet else LiveBack.End

/** The line that says which chat the words go to. */
internal fun liveWhere(open: Boolean, temporary: Boolean = false, title: String = ""): String = when { !open -> "New chat"; temporary -> "In your temporary chat"; title.isBlank() -> "In this chat"; else -> "In the chat: $title" }

/** A screen reader says these by itself. The words of the talk are not among them: the app speaks those. */

/** How much of the turntable is left beside a card, so that its buttons are in view without scrolling. */
private const val CARD_DIAL = 0.6f
private const val BACKGROUND_NOTE = "Runs with the screen off. A notification stays up while you are on air."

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
internal fun LiveWords(health: Boolean?, asks: Boolean, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    if (AppLockUi.hides(health != false) && health == true) {
        Text(if (asks) HealthWords.LIVE_HIDDEN_ASKS else HealthWords.LIVE_HIDDEN, style = T.body, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Told)
        CompositionLocalProvider(LocalC provides DarkC) { OutlineButton(HealthWords.UNLOCK, Modifier.padding(top = 12.dp)) { AppLockUi.unlocked(ctx, true) {} } }
    }
    AppLockUi.UnderLock(health != false) { content() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
/** [look] is false when the server has no model that reads images: the camera controls are then not drawn at all. */
fun LiveScreen(vm: LiveVm, look: Boolean = true, /** Adds a server that can listen. */ onService: () -> Unit, onEnd: (here: Boolean, /** The saved talk's chat, when Live was its own. */ savedChat: String?) -> Unit) {
    val ctx = LocalContext.current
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
    val err by vm.error.collectAsStateWithLifecycle()
    val secs by vm.seconds.collectAsStateWithLifecycle()
    val wait by vm.wait.collectAsStateWithLifecycle()
    // Kept here, so that the wave goes on when the turntable gets another size or place.
    val wave = remember { LiveWave() }
    val into by vm.into.collectAsStateWithLifecycle()
    // Kept while the screen closes, when the session has already let go of its chat.
    val name = remember { liveWhere(into != null, into?.turn?.temporary == true, into?.title.orEmpty()) }
    val health = liveHealth(vm.chat ?: into?.turn?.chat, into?.turn?.about.orEmpty()); val hidden = AppLockUi.hides(health != false)
    LaunchedEffect(hidden) { vm.cards.unlocked() }
    val where = if (hidden) liveWhere(true) else name
    // Nobody hears yet, and this phone can after a download.
    var earless by remember { mutableStateOf(WhoHears.now(vm.prefs.value).isEmpty() && PhoneEar.can == EarCan.Load && app.caboose.agent.RtRoutes.pick(vm.prefs.value) == null) }
    val firstTime = remember(earless) { val s = vm.prefs.value; val hears = WhoHears.now(s).firstOrNull(); val speaks = WhoSpeaks.now(s).firstOrNull()
        if ((hears == Who.Phone || hears == Who.System) && !s.phoneHearsTold || speaks == Who.Phone && !s.phoneSpeaksTold) WhoHears.live(hears, speaks, anytime = LiveWays.chosen(s) == LiveWay.Anytime && app.caboose.agent.RtRoutes.pick(s) != null) else "" }
    LaunchedEffect(heard) { if (firstTime.isNotEmpty() && heard.isNotBlank()) vm.prefs.update { it.copy(phoneSpeaksTold = true, phoneHearsTold = it.phoneHearsTold || WhoHears.now(it).firstOrNull() in listOf(Who.Phone, Who.System)) } }
    var denied by remember { mutableStateOf(false) }
    val view = androidx.compose.ui.platform.LocalView.current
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

    val short = rememberWin().short; val big = androidx.compose.ui.platform.LocalConfiguration.current.fontScale
    val failed = phase == LivePhase.Error
    val label = when { failed -> "MIC OFF"; muted -> "MUTED"; phase == LivePhase.Idle -> "READY"; else -> "ON AIR" }
    val phaseWord = if (muted) "" else when (phase) { LivePhase.Starting -> "STARTING"; LivePhase.Listening -> "LISTENING"; LivePhase.Thinking -> "THINKING"; LivePhase.Speaking -> "SPEAKING"; else -> "" }
    val clock = "%d:%02d".format(secs / 60, secs % 60)
    Column(Modifier.fillMaxSize().background(Coal950).systemBarsPadding().displayCutoutPadding().padding(horizontal = 20.dp, vertical = if (short) 0.dp else 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Lamp(if (muted) DarkC.amber else DarkC.accent, pulse = !muted && !failed)
                Text("$label · $clock", style = T.label.copy(letterSpacing = 1.6.sp), color = if (muted) DarkC.amber else DarkC.text)
            }
            if (look && short) lookUi.IndicatorPill()
            // The rest of the width and no more, so it never runs into the clock.
            if (choice && !bigText()) LiveWayChip(way, names, Modifier.padding(start = 12.dp).weight(1f, fill = false)) { choosing = true }
        }
        // Large text leaves no room beside the clock, so it has a line of its own.
        Text(where, style = T.small, color = DarkC.text2, maxLines = upTo(1), overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
        if (choice && bigText()) LiveWayChip(way, names, Modifier.padding(top = 8.dp).align(Alignment.Start)) { choosing = true }
        val filming = look && lookUi.filming()
        // In large text the picture of the camera would leave no room for a card and its buttons. That the camera is on stays said.
        val ready = !earless && !denied && needs.isEmpty()
        // Next to the picture of the camera the words of the talk stay in sight, whatever card comes under them.
        val beside = filming && ready && !short && !bigText() && !lookUi.big && cards.isNotEmpty()
        val talked: @Composable () -> Unit = {
            when {
                tookBack.isNotBlank() -> Text(tookBack.uppercase(), style = T.display(Adaptive.headingSp(if (tookBack.length > 110) 21 else 26, big)), color = DarkC.text, textAlign = TextAlign.Center, modifier = Told)
                err.isNotBlank() && said.isBlank() -> Text(err, style = T.body, color = DarkC.accentText, textAlign = TextAlign.Center, modifier = Told)
                said.isNotBlank() -> {
                    val words = liveCaption(said, saying, voice = err.isBlank())
                    Text(words.uppercase(), style = T.display(Adaptive.headingSp(if (words.length > 110) 21 else 26, big)), color = DarkC.text, textAlign = TextAlign.Center)
                }
                heard.isNotBlank() -> Text("“$heard”", style = T.body, color = DarkC.text2, textAlign = TextAlign.Center)
                else -> if (firstTime.isEmpty() || !bigText()) Text(if (phase == LivePhase.Starting) "One moment" else "Say something", style = T.display(Adaptive.headingSp(40, big)), color = DarkC.text, textAlign = TextAlign.Center)
            }
        }
        if (look && !short) {
            lookUi.IndicatorPill()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (beside) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { LiveWords(health, asks = asks) { talked() } }
                if (!bigText() || cards.isEmpty()) lookUi.Preview(modifier = if (beside) Modifier else Modifier.weight(1f))
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
        // A short window has no height for the turntable above the captions, so it goes beside them, scaled to fit. The camera takes its place.
        if (short && filming) Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { lookUi.Preview(short = true) }
        else if (short) BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            val high = 280.dp + if (still) LEVEL_DP.dp else 0.dp
            val fit = minOf(1f, maxHeight / high, maxWidth / 280.dp)
            Box(Modifier.requiredSize(280.dp, high).scale(fit)) { Turntable(vm::loud, phase, muted, still, tapOver = tapOver, shown = 280.dp * fit, wave = wave) }
        }
        // Scrolls so a large font size never pushes the controls off screen.
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
        // The camera takes height, and the words are what people are here for, so the turntable gives way to them.
        val dial = Adaptive.dialDp(maxHeight.value - if (still) LEVEL_DP.toFloat() else 0f, big).dp.let { if (cards.isEmpty()) it else it * CARD_DIAL }
        val scroll = rememberScrollState(); val large = bigText()
        // The newest words are at the end: as an answer grows past the room above the controls, the view follows it. The first line stays at the top.
        val follow = said.isNotBlank() || heard.isNotBlank() || steps.isNotEmpty() || cards.isNotEmpty() || folder != null || err.isNotBlank() || wait.isNotBlank()
        // Where the words of the talk stand in it. They are never cut through, unless a card asks: its buttons come first. Once something is taken back they come first.
        var words by remember { mutableStateOf(IntRange.EMPTY) }; val back = !asks && cards.lastOrNull()?.back?.isNotEmpty() == true
        LaunchedEffect(scroll, follow, asks, back, beside) { snapshotFlow { scroll.maxValue to words }.collect { (end, w) ->
            val to = if (cards.isNotEmpty() && !beside && !asks && !w.isEmpty() && (back || end < w.last)) (if (back && large) 0 else minOf(end, w.first)) else end
            if (end > 0 && follow) scroll.animateScrollTo(to)
        } }
        Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(16.dp))
            // In large text it would push the way out of a missing microphone below the screen.
            // In large text the words of an answer need the room more than the turntable does, and the card of events does at any size.
            if (!short && dial > 0.dp && folder == null && !beside && cards.none { it.gate?.card != null } && !(denied && bigText()) && !(bigText() && (cards.isNotEmpty() || said.isNotBlank() || firstTime.isNotEmpty())) && !earless) {
                Turntable(vm::loud, phase, muted, still, dial, tapOver, wave = wave)
                Spacer(Modifier.height(20.dp))
            }
            if (phaseWord.isNotEmpty()) Text(phaseWord, style = T.label.copy(letterSpacing = 1.6.sp), color = DarkC.text3, modifier = Modifier.padding(bottom = 8.dp))
            // Without echo cancelling the phone would hear its own answer, so it does not listen while it speaks.
            // The circle is not drawn in every layout, so the same is a button too.
            if (tapOver != null) CompositionLocalProvider(LocalC provides DarkC) { TextAction("Speak over the answer") { tapOver() } }
            when {
                earless -> CompositionLocalProvider(LocalC provides DarkC) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val ear by PhoneEar.state.collectAsStateWithLifecycle(); val s by vm.prefs.flow.collectAsStateWithLifecycle()
                        Display(earTitle(ear.at), 30)
                        EarChoice(s, "Start talking", onService) { earless = false }
                    }
                }
                denied -> { Text("MICROPHONE OFF", style = T.display(Adaptive.headingSp(36, big)), color = DarkC.text, textAlign = TextAlign.Center); Text("Caboose needs it to hear you.", style = T.body, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp, bottom = 16.dp))
                    CompositionLocalProvider(LocalC provides DarkC) { OutlineButton("Allow") { asked = true; perm.launch(Manifest.permission.RECORD_AUDIO) } } }
                needs.isNotEmpty() -> Text(needs, style = T.body, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Told)
            }
            if (hidden && ready && err.isNotBlank()) Text(err, style = T.body, color = DarkC.accentText, textAlign = TextAlign.Center, modifier = Told)
            if (failed && (hidden || !ready)) CompositionLocalProvider(LocalC provides DarkC) { TextAction("Try again") { begin() } }
            LiveWords(health, asks = asks) {
            if (ready && !beside) Column(Modifier.onPlaced { val y = it.positionInParent().y.toInt(); words = y..y + it.size.height }, horizontalAlignment = Alignment.CenterHorizontally) { talked() }
            if (firstTime.isNotEmpty() && !denied && !earless && needs.isEmpty() && heard.isBlank() && said.isBlank()) Text(firstTime, style = T.body, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
            // Beside the words, which are then the only answer there is.
            if (err.isNotBlank() && said.isNotBlank()) Text(err, style = T.small, color = DarkC.accentText, textAlign = TextAlign.Center, modifier = Told.padding(top = 10.dp))
            if (wait.isNotBlank()) Text(wait, style = T.small, color = DarkC.text2, textAlign = TextAlign.Center, modifier = Told.padding(top = 10.dp))
            if (failed && ready) CompositionLocalProvider(LocalC provides DarkC) { TextAction("Try again") { begin() } }
            if (heard.isNotBlank() && said.isNotBlank()) Text("“$heard”", style = T.small, color = DarkC.text3, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
            val weather = remember(steps) { weatherOf(steps).takeIf { steps.none { it.status == "running" || it.status == "waiting" } } }
            // What asks or was done has a card of its own.
            val track = steps.filter { s -> cards.none { it.id == s.id } }
            // The card takes the place of the finished steps.
            if (weather != null) CompositionLocalProvider(LocalC provides DarkC) { WeatherCardView(weather, steps, live = true, modifier = Modifier.padding(top = 14.dp)) }
            else if (track.isNotEmpty()) CompositionLocalProvider(LocalC provides DarkC) {
                // The last three calls, oldest first, so the newest sits nearest the caption.
                Track(Modifier.padding(top = 14.dp, start = 8.dp).fillMaxWidth()) {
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
            if (cards.isNotEmpty()) CompositionLocalProvider(LocalC provides DarkC) { LiveCardList(cards, Modifier.padding(top = 14.dp), vm.cards, onUndo = vm::undo) { id, allow, always -> vm.resolve(id, allow, always) } }
            folder?.let { f -> CompositionLocalProvider(LocalC provides DarkC) { Column(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                TalkFolder(f.content, { vm.undoNote(f) }, { vm.choosePerson(f, it) }) { to -> val place = to ?: vm.chat?.let { Place.Chat(it) }; val here = vm.into.value != null; val savedChat = if (!here && vm.savedTurns > 0) vm.chat else null; vm.end(); onEnd(here, savedChat); if (place != null) Links.wanted.value = place }
            } } }
            CompositionLocalProvider(LocalC provides DarkC) { PageButtons(steps, "", Modifier.padding(top = 14.dp)) }
            }
            if (look) lookUi.Receipt()
            // In large text its words are as high as the screen, so they scroll and the way out of Live stays.
            if (look && !earless && bigText() && cards.isEmpty()) lookUi.Bar(short)
            if ((short || bigText()) && !denied && !earless && cards.isEmpty() && !(bigText() && firstTime.isNotEmpty())) Text(if (bigText()) "Runs with the screen off." else BACKGROUND_NOTE, style = T.small, color = DarkC.text3, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
            Spacer(Modifier.height(12.dp))
        }
        }
        }
        if (look) lookUi.Sheet()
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
        if (look && !earless && !bigText()) lookUi.Bar(short)
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
            if (!earless) Box(Modifier.size(64.dp).clip(CircleShape).background(if (muted) DarkC.text else Color.Transparent).border(2.dp, DarkC.text, CircleShape).focusRing(CircleShape)
                .toggleable(muted, role = Role.Switch) { vm.toggleMute() }.semantics { contentDescription = "Mute microphone" }, contentAlignment = Alignment.Center) {
                Image(rememberVectorPainter(if (muted) Ic.MicOff else Ic.Mic), null, colorFilter = ColorFilter.tint(if (muted) Coal950 else DarkC.text), modifier = Modifier.size(26.dp))
            }
            Box(Modifier.size(80.dp).clip(CircleShape).background(DarkC.accent).focusRing(CircleShape).clickable(role = Role.Button) { finish() }.semantics { contentDescription = "End live session" }, contentAlignment = Alignment.Center) {
                Image(rememberVectorPainter(Ic.Close), null, colorFilter = ColorFilter.tint(DarkC.onAccent), modifier = Modifier.size(32.dp))
            }
            if (earless) Unit else if (look) lookUi.CameraToggle() else Spacer(Modifier.size(64.dp))
        }
        // In large text it is three lines that the words need, so it scrolls with them.
        if (!short && !bigText() && !denied && !earless) Text(BACKGROUND_NOTE, style = T.small, color = DarkC.text3, textAlign = TextAlign.Center)
    }
}
