package app.caboose

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.app.NotificationCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navDeepLink
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.caboose.browser.BrowserPanelHost
import app.caboose.data.Prefs
import app.caboose.ui.*
import app.caboose.surfaces.Handoff
import app.caboose.surfaces.LiveBus
import app.caboose.surfaces.LiveCmd
import app.caboose.widget.WidgetSync
import app.caboose.work.Notif
import app.caboose.work.Scheduler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class CabooseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notif.channels(this)
        Scheduler.scheduleBackup(this)
        WidgetSync.watch(this)
        app.caboose.mem.MemSync.watch(this)
        app.caboose.agent.TempChat.sweep(this)
    }
}

// Lint in the full flavor reports a missing type although the merged manifest has one (microphone).
@android.annotation.SuppressLint("ForegroundServiceType")
class LiveService : Service() {
    private var watch: kotlinx.coroutines.Job? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The notification's Mute and End buttons come back here and are passed on to the Live screen.
        when (intent?.action) {
            LiveBus.ACTION_MUTE -> { LiveBus.commands.tryEmit(LiveCmd.Mute); return START_NOT_STICKY }
            LiveBus.ACTION_END -> { LiveBus.commands.tryEmit(LiveCmd.End); stopSelf(); return START_NOT_STICKY }
        }
        LiveBus.startedAt = System.currentTimeMillis()
        val n = LiveBus.build(this, LiveBus.muted.value)
        if (Build.VERSION.SDK_INT >= 29) startForeground(LiveBus.NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(LiveBus.NOTIF_ID, n)
        watch?.cancel(); watch = LiveBus.watch(this)
        return START_NOT_STICKY
    }
    override fun onDestroy() { watch?.cancel(); super.onDestroy() }
}

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) WidgetSync.handle(intent)
        app.caboose.mail.MailIdle.resume(this)
        app.caboose.skills.SkillMem.open(this)
        // Debug builds only: preload a gateway from adb so a test device skips typing.
        if (BuildConfig.DEBUG) intent?.let { i ->
            val u = i.getStringExtra("rh_url"); val k = i.getStringExtra("rh_key")
            i.getStringExtra("rh_drop")?.let { app.caboose.ui.DebugDrop.modalities = it.split(',').toSet() }
            if (!u.isNullOrBlank() && !k.isNullOrBlank()) Prefs.get(this).update { it.copy(url = u, key = k, onboarded = true) }
        }
        // Debug builds only: compact the newest chat as if it were on an 8k model, to exercise the summary path.
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("rh_compact", false) == true) {
            app.caboose.agent.ContextEngine.scope.launch {
                val dao = app.caboose.data.AppDb.get(this@MainActivity).dao()
                dao.conversations().first().firstOrNull()?.let { c ->
                    runCatching { app.caboose.agent.ContextEngine(this@MainActivity).compact(c.id, app.caboose.agent.Budget.forCtx(8192)) }
                        .onFailure { android.util.Log.e("CabooseCompact", "failed", it) }
                    android.util.Log.d("CabooseCompact", "summary=" + dao.conversation(c.id)?.summary?.length + " upTo=" + dao.conversation(c.id)?.summaryUpTo)
                }
            }
        }
        setContent {
            val app: AppVm = viewModel()
            val caps by app.caps.collectAsStateWithLifecycle()
            val settings by app.settings.collectAsStateWithLifecycle()
            CabooseTheme(settings.theme) {
                val chat: ChatVm = viewModel()
                val live: LiveVm = viewModel()
                val nav = rememberNavController()
                val back by nav.currentBackStackEntryAsState()
                val route = back?.destination?.route ?: "chat"
                val imeUp = WindowInsets.isImeVisible
                // Surfaces (share, tiles, notification links) arrive as new intents on the single top activity.
                LaunchedEffect(caps.live) { WidgetSync.setLive(this@MainActivity, caps.live) }
                DisposableEffect(nav) {
                    val l = androidx.core.util.Consumer<Intent> { WidgetSync.handle(it); nav.handleDeepLink(it) }
                    addOnNewIntentListener(l); onDispose { removeOnNewIntentListener(l) }
                }
                LaunchedEffect(Unit) { Handoff.pending.collect { if (it != null && nav.currentDestination?.route != "chat") nav.navigate("chat") { popUpTo("chat") } } }
                LaunchedEffect(live) {
                    launch { live.muted.collect { LiveBus.muted.value = it } }
                    LiveBus.commands.collect { c ->
                        when (c) {
                            LiveCmd.Mute -> live.toggleMute()
                            LiveCmd.End -> { live.end(); if (nav.currentDestination?.route == "live") nav.navigate("chat") { popUpTo("chat") { inclusive = true } } }
                        }
                    }
                }
                BrowserPanelHost()
                if (!settings.onboarded) {
                    SetupScreen(app) { }
                } else Row(Modifier.fillMaxSize().background(C.bg)) {
                    val win = rememberWin()
                    val goDest = { d: Dest -> nav.navigate(d.route) { popUpTo("chat") { saveState = true }; launchSingleTop = true; restoreState = true } }
                    val chrome = route != "live" && route != "settings"
                    val convId by chat.convId.collectAsStateWithLifecycle()
                    if (chrome && win.nav == NavKind.Rail) NavRail(route, caps.live, goDest)
                    if (chrome && win.nav == NavKind.Sidebar) NavSidebar(route, caps.live, convId, goDest,
                        onNewChat = { chat.newChat(); nav.navigate("chat") { popUpTo("chat") { inclusive = true } } },
                        onOpen = { id -> chat.open(id); nav.navigate("chat") { popUpTo("chat") { inclusive = true } } })
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                    NavHost(nav, startDestination = "chat", modifier = Modifier.weight(1f)) {
                        composable("chat") { Constrained(win) { ChatScreen(chat, app, onSkills = { nav.navigate("skills") }) { nav.navigate("library") { launchSingleTop = true } } } }
                        composable("library", deepLinks = listOf(navDeepLink { uriPattern = "app://library" })) {
                            @Composable fun library(onOpen: () -> Unit) = LibraryScreen(chat, onOpenChat = onOpen, onSettings = { nav.navigate("settings") })
                            // Split: the list picks a chat and the thread shows beside it, so opening needs no navigation.
                            if (win.split) TwoPane(win, "Library", "Thread", { library {} }, { ChatScreen(chat, app, onSkills = { nav.navigate("skills") }) { } })
                            else Constrained(win) { library { nav.navigate("chat") { popUpTo("chat") { inclusive = true } } } }
                        }
                        composable("live", deepLinks = listOf(navDeepLink { uriPattern = "is.roundhouse.caboose://live" })) { LiveScreen(live, look = caps.vision) { nav.navigate("chat") { popUpTo("chat") { inclusive = true } } } }
                        composable("timetable", deepLinks = listOf(navDeepLink { uriPattern = "is.roundhouse.caboose://timetable" })) { Constrained(win) { TimetableScreen(app) } }
                        composable("tools") { Constrained(win) { ToolsScreen(app, { nav.navigate("settings") }, { nav.navigate("skills") }) } }
                        composable("skills") { Constrained(win) { SkillsScreen { nav.popBackStack() } } }
                        composable("settings") { Constrained(win) { SettingsScreen(app, onBack = { nav.popBackStack() }, onSignedOut = { }) } }
                    }
                    LaunchedEffect(caps.live, route) { if (!caps.live && route == "live") nav.navigate("chat") { popUpTo("chat") { inclusive = true } } }
                    if (chrome && win.nav == NavKind.Bar && !imeUp) NavBar(route, live = caps.live) { d -> goDest(d) }
                    }
                }
            }
        }
    }
}
