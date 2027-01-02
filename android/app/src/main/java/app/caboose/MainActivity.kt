package app.caboose

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.annotation.SuppressLint
import android.os.IBinder
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navDeepLink
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import app.caboose.actions.ActionBoard
import app.caboose.actions.ActionsBuild
import app.caboose.automation.ScreenRouteBuild
import app.caboose.calendar.CalendarSeed
import app.caboose.calendar.LookupBuild
import app.caboose.actions.ActionsStore
import app.caboose.browser.Browser
import app.caboose.browser.BrowserApprovalBuild
import app.caboose.browser.BrowserPanelHost
import app.caboose.browser.BrowserPrivateBuild
import app.caboose.data.AppDb
import app.caboose.data.News
import app.caboose.data.Prefs
import app.caboose.documents.DocWrite
import app.caboose.folders.Exchanges
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderSpot
import app.caboose.folders.HealthWords
import app.caboose.shop.ShopBuild
import app.caboose.shop.ShopDesk
import app.caboose.shop.GiftDesk
import app.caboose.shop.GiftCalendarHost
import app.caboose.shop.GiftPageHost
import app.caboose.shop.WatchPageHost
import app.caboose.shop.ShopWatchHost
import app.caboose.parcel.ParcelBuild
import app.caboose.parcel.ParcelDesk
import app.caboose.parcel.ParcelHost
import app.caboose.shop.OrderParcelHost
import app.caboose.net.ChatGptSignIn
import app.caboose.net.KagiSignIn
import app.caboose.net.ModelSignIn
import app.caboose.net.Service as ModelService
import app.caboose.net.ServiceBuild
import app.caboose.ui.*
import app.caboose.agent.ResearchSeed
import app.caboose.agent.SearchBuild
import app.caboose.agent.OrderBuild
import app.caboose.agent.PagesBuild
import app.caboose.agent.PartsBuild
import app.caboose.agent.PictureBuild
import app.caboose.bills.BillBuild
import app.caboose.connections.ConnSeed
import app.caboose.agent.SelfHelpBuild
import app.caboose.agent.SlashBuild
import app.caboose.contacts.ContactsBuild
import app.caboose.weather.WeatherBuild
import app.caboose.agent.HealthBuild
import app.caboose.agent.TripBuild
import app.caboose.agent.TidyBuild
import app.caboose.agent.WorkBuild
import app.caboose.agent.ProbeBuild
import app.caboose.scan.ScannerBuild
import app.caboose.scan.ScanWords
import app.caboose.agent.SelfHelp
import app.caboose.agent.SelfHelpTail
import app.caboose.agent.TempResidue
import app.caboose.surfaces.Handoff
import app.caboose.surfaces.IconMenu
import app.caboose.surfaces.Links
import app.caboose.surfaces.LiveBus
import app.caboose.surfaces.LiveCmd
import app.caboose.surfaces.Place
import app.caboose.watch.WatchDesk
import app.caboose.watch.WatchHost
import app.caboose.widget.WidgetSync
import app.caboose.work.Notif
import app.caboose.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class CabooseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (app.caboose.speech.EarService.isHere()) return
        // First: Python and Settings also reach the web engine, and whoever comes first fixes the cookie folder.
        app.caboose.browser.BrowserStore.prepareJar()
        if (app.caboose.browser.PrivateJar.hasPending(this)) {
            app.caboose.agent.ContextEngine.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
                runCatching { app.caboose.browser.PrivateJar.sweep(this@CabooseApp) }
            }
        }
        Notif.channels(this)
        ServiceBuild.attach(this)
        app.caboose.computer.ComputerBuild.attach(this)
        app.caboose.computer.ComputerCatchUp.start(this)
        app.caboose.computer.ComputerAsServer.start(this, app.caboose.agent.ContextEngine.scope)
        app.caboose.net.KagiSignIn.attach(this)
        app.caboose.net.ChatGptSignIn.attach(this)
        app.caboose.turns.Away.attach(this)
        app.caboose.mail.Faults.attach(this)
        app.caboose.data.AppLock.attach(this)
        app.caboose.agent.Catalog.attach(this, Prefs.get(this).value.servers)
        app.caboose.agent.PageReading.install(this)
        app.caboose.browser.PageBrowser.attach(this)
        app.caboose.speech.PhoneVoice.attach(this)
        app.caboose.speech.PhoneEar.attach(this)
        app.caboose.speech.SystemEar.attach(this)
        app.caboose.agent.ToolNames.attach(getSharedPreferences("tool_titles", MODE_PRIVATE))
        Scheduler.scheduleBackup(this)
        WidgetSync.watch(this)
        app.caboose.mem.MemSync.watch(this)
        app.caboose.agent.Meaning.watch(this)
        app.caboose.agent.TempChat.sweep(this)
        app.caboose.folders.FolderDesk.sweep(this)
        app.caboose.folders.FolderWatch.watch(this)
        app.caboose.folders.AheadWatch.watch(this)
        app.caboose.agent.ContextEngine.scope.launch { runCatching { app.caboose.mail.MailHub.recheck(this@CabooseApp, start = true) } }
        app.caboose.agent.ContextEngine.scope.launch { runCatching { app.caboose.shop.WaitingJob.resume(this@CabooseApp) }; runCatching { app.caboose.shop.PriceWatches.resume(this@CabooseApp) } }
        runCatching {
            getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) { app.caboose.folders.FolderWatch.wake(this@CabooseApp); app.caboose.agent.ContextEngine.scope.launch { runCatching { app.caboose.shop.WaitingJob.resume(this@CabooseApp) }; runCatching { app.caboose.shop.PriceWatches.resume(this@CabooseApp) } } }
            })
        }
        app.caboose.shop.ShopCheckRunner.schedule(this)
        app.caboose.watch.WatchScheduler.schedule(this)
        app.caboose.folders.HealthPageRunner.schedule(this)
        app.caboose.share.ShareFiles.clearOnStart(this)
        app.caboose.folders.FolderPdf.clearPages(this)
        // A forced stop takes the alarms away, and only the next start can bring them back.
        app.caboose.agent.ContextEngine.scope.launch { runCatching { app.caboose.remind.Reminders.restore(this@CabooseApp, again = false) } }
        if (!getSharedPreferences("caboose", MODE_PRIVATE).contains("seenFloor")) {
            app.caboose.agent.ContextEngine.scope.launch {
                val newest = AppDb.get(this@CabooseApp).dao().lastMessageId().first() ?: 0L
                Prefs.get(this@CabooseApp).update { it.copy(seenFloor = maxOf(it.seenFloor, newest)) }
            }
        }
        app.caboose.agent.ContextEngine.scope.launch { runCatching { app.caboose.data.ChatFiles.sweep(this@CabooseApp) }; app.caboose.data.AppDb.get(this@CabooseApp).dao().let { d -> Drafts.sweep(Drafts.dir(noBackupFilesDir)) { d.conversation(it) != null } }; runCatching { app.caboose.shop.GiftDesk.settle(this@CabooseApp) }; runCatching { app.caboose.data.SavedSteps.tidyOnce(this@CabooseApp) }; runCatching { app.caboose.documents.Reports.adoptOnce(this@CabooseApp) }; runCatching { app.caboose.work.RunSteps.sweep(this@CabooseApp) } }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            app.caboose.agent.TempResidue.onBackground(cacheDir)
        }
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
        val n = LiveBus.build(this, LiveBus.mic.value)
        if (Build.VERSION.SDK_INT >= 29) startForeground(LiveBus.NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(LiveBus.NOTIF_ID, n)
        if (!LiveBus.front()) { stopSelf(startId); return START_NOT_STICKY }
        watch?.cancel(); watch = LiveBus.watch(this)
        return START_NOT_STICKY
    }
    override fun onDestroy() { watch?.cancel(); super.onDestroy() }
}

class MainActivity : ComponentActivity() {
    /** Set while the app shows its screens. Returns whether the shortcut did something. */
    private var shortcuts: ((Shortcut) -> Boolean)? = null
    /** Pause-only overlay cover for temporary chats. Never sets FLAG_SECURE, so screenshots keep working. */
    private val tempOverlay by lazy { TempRecentsOverlay(this) }

    override fun onStart() { super.onStart(); app.caboose.computer.ComputerBuild.real?.front(); app.caboose.folders.PeopleDesk.open(applicationContext)
        app.caboose.folders.FolderWatch.wake(applicationContext)
        app.caboose.watch.WatchScheduler.dueOnOpen(applicationContext)
    }
    override fun onUserLeaveHint() {
        if (!isChangingConfigurations) { app.caboose.agent.TempResidue.onPause(); tempOverlay.sync() }
        super.onUserLeaveHint()
    }
    override fun onPause() {
        if (!isChangingConfigurations) { app.caboose.agent.TempResidue.onPause(); tempOverlay.sync() }
        super.onPause()
    }
    /** A screen that is only turned leaves nothing. */
    override fun onStop() {
        if (!isChangingConfigurations) {
            app.caboose.computer.ComputerBuild.real?.away()
            app.caboose.agent.TempResidue.onBackground(cacheDir)
            tempOverlay.sync()
        }
        super.onStop()
    }
    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) app.caboose.agent.TempResidue.onTerminate(cacheDir)
        app.caboose.agent.RecentsGuard.clear(this)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        app.caboose.agent.TempResidue.onResume()
        tempOverlay.sync()
        // A Keystore that did not answer at the start of the app may answer now.
        app.caboose.agent.ContextEngine.scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.caboose.data.Prefs.get(this@MainActivity).reopen(); app.caboose.drive.DriveStore.get(this@MainActivity).reopen(); app.caboose.net.KagiSignIn.controller(this@MainActivity).reopen(); app.caboose.net.ChatGptAccounts.here.reopen()
            app.caboose.net.McpAuth.get(this@MainActivity).reopen(); app.caboose.mail.MailHub.accounts(this@MainActivity).all.forEach { it.auth.again() } } }
        app.caboose.agent.ContextEngine.scope.launch { runCatching { app.caboose.shop.WaitingJob.resume(this@MainActivity) } }
        app.caboose.agent.ContextEngine.scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.caboose.work.ResearchWorker.wake(applicationContext) } }
        app.caboose.computer.ComputerDesk.wake(applicationContext)
    }

    // Here and not on a composable: key events reach a composable only while something in it has focus.
    // A public call of Activity. Lint objects only because ComponentActivity marks its own override as internal.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        Shortcut.of(event)?.let { shortcuts?.invoke(it) } == true || super.dispatchKeyEvent(event)

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data.add(Shortcut.group())
    }

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) { WidgetSync.handle(intent); Links.handle(intent) }
        // Not on the first frame: an app that Android had killed gets the tapped notification before there is one.
        addOnNewIntentListener { WidgetSync.handle(it); Links.handle(it) }
        app.caboose.mail.MailIdle.resume(this)
        app.caboose.skills.SkillMem.open(this)
        // Before the first page is chosen: whoever closed the app after a restore is not asked to set it up again.
        Prefs.get(this).update { it.goOn() }
        // Debug builds only: preload a gateway from adb so a test device skips typing.
        var researchSeed: String? = null
        var connSeed: String? = null
        var connScreen: String? = null
        var selfHelpSeed: String? = null
        var slashSeed: String? = null
        var contactsSeed: String? = null
        var weatherSeed: String? = null
        var probeSeed: String? = null
        var probeTheme: String? = null
        var messagesChat: String? = null
        var searchSeed: String? = null
        var healthSeed: String? = null
        var healthTheme: String? = null
        var healthRegion: String? = null
        var searchTheme: String? = null
        var searchDetail: String? = null
        var pagesSeed: String? = null
        var pagesTheme: String? = null
        var partsSeed: String? = null
        var billSeed: String? = null
        var billTheme: String? = null
        var partsTheme: String? = null
        var orderSeed: String? = null
        var orderTheme: String? = null
        var screenRouteSeed: String? = null
        var screenRouteTheme: String? = null
        var browserPrivateSeed: String? = null
        var browserPrivateTheme: String? = null
        var browserApprovalSeed: String? = null
        var browserApprovalTheme: String? = null
        var calendarScreen: String? = null
        var shopSeed: String? = null
        var shopTheme: String? = null
        var tripSeed: String? = null
        var tripTheme: String? = null
        var scannerDest: String? = null
        var tidySeed: String? = null
        var tidyTheme: String? = null
        var pictureSeed: String? = null
        var parcelFolder = 0L
        var pictureTheme: String? = null
        var workSeed: String? = null
        var workTheme: String? = null
        var lookupSeed: String? = null
        if (BuildConfig.DEBUG) intent?.let { i ->
            DoorBuild.read(this, i)
            app.caboose.speech.PhoneEar.attach(this)
            app.caboose.speech.PhoneEar.refresh()
            app.caboose.speech.SystemEar.refresh()
            i.getStringExtra("rh_drop")?.let { app.caboose.ui.DebugDrop.modalities = it.split(',').toSet() }
            i.getStringExtra("news_had")?.let { had -> Prefs.get(this).run { update { it.copy(newsSeen = had) }; keep(ran.copy(before = had)); clearNewsWindow() } }
            ActionsBuild.read(this, i)
            parcelFolder = ParcelBuild.read(this, i)
            researchSeed = i.getStringExtra("rh_research_seed")?.takeIf { it.isNotBlank() }
            if (researchSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            connSeed = i.getStringExtra("seed_connections")?.takeIf { it.isNotBlank() }
            connScreen = i.getStringExtra("seed_screen")?.takeIf { it.isNotBlank() }
            selfHelpSeed = i.getStringExtra("seed_selfhelp")?.takeIf { it.isNotBlank() }
            slashSeed = i.getStringExtra("seed_slash")?.takeIf { it.isNotBlank() }
            contactsSeed = ContactsBuild.prep(this, i)
            weatherSeed = WeatherBuild.prep(this, i)
            probeSeed = i.getStringExtra("seed_probe")?.takeIf { it.isNotBlank() }
            probeTheme = i.getStringExtra("seed_probe_theme")?.takeIf { it.isNotBlank() }
            if (probeSeed != null) ProbeBuild.apply(this, probeSeed!!, probeTheme)
            searchSeed = i.getStringExtra("seed_search")?.takeIf { it.isNotBlank() }
            healthSeed = i.getStringExtra("seed_health")?.takeIf { it.isNotBlank() }
            healthTheme = i.getStringExtra("seed_health_theme")?.takeIf { it.isNotBlank() }
            healthRegion = i.getStringExtra("seed_health_region")?.takeIf { it.isNotBlank() }
            if (healthSeed != null) Prefs.get(this).update { st ->
                val base = if (st.servers.isEmpty()) st.at("http://127.0.0.1:1/", "k").let { at -> at.copy(servers = at.servers.map { it.copy(name = "Roundhouse") }) } else st
                base.copy(onboarded = true, theme = healthTheme ?: st.theme, saidIn = app.caboose.data.PersonLanguage.name(st.language))
            }
            searchTheme = i.getStringExtra("seed_search_theme")?.takeIf { it.isNotBlank() }
            searchDetail = i.getStringExtra("seed_search_detail")?.takeIf { it.isNotBlank() }
            pagesSeed = i.getStringExtra("seed_pages")?.takeIf { it.isNotBlank() }
            pagesTheme = i.getStringExtra("seed_pages_theme")?.takeIf { it.isNotBlank() }
            billSeed = i.getStringExtra("seed_bill")?.takeIf { it.isNotBlank() }
            billTheme = i.getStringExtra("seed_bill_theme")?.takeIf { it.isNotBlank() }
            partsSeed = i.getStringExtra("seed_parts")?.takeIf { it.isNotBlank() }
            partsTheme = i.getStringExtra("parts_theme")?.takeIf { it.isNotBlank() }
            orderSeed = i.getStringExtra("seed_order")?.takeIf { it.isNotBlank() }
            orderTheme = i.getStringExtra("order_theme")?.takeIf { it.isNotBlank() }
            shopSeed = i.getStringExtra("seed_shop")?.takeIf { it.isNotBlank() }
            shopTheme = i.getStringExtra("seed_shop_theme")?.takeIf { it.isNotBlank() }
            TripBuild.read(i)?.let { (mode, theme) ->
                tripSeed = mode; tripTheme = theme
                Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true, theme = theme ?: it.theme) else it.copy(onboarded = true, theme = theme ?: it.theme) }
            }
            WorkBuild.read(i)?.let { (mode, theme) -> workSeed = mode; workTheme = theme }
            lookupSeed = LookupBuild.read(i)
            TidyBuild.read(i)?.let { (mode, theme) ->
                tidySeed = mode; tidyTheme = theme
                Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true, theme = theme ?: it.theme) else it.copy(onboarded = true, theme = theme ?: it.theme) }
            }
            PictureBuild.read(i)?.let { (mode, theme) -> pictureSeed = mode; pictureTheme = theme }
            if (shopSeed != null) Prefs.get(this).update { it.copy(onboarded = true, theme = shopTheme ?: it.theme) }
            if (orderSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            screenRouteSeed = i.getStringExtra("seed_screen_route")?.takeIf { it.isNotBlank() }
            screenRouteTheme = i.getStringExtra("screen_route_theme")?.takeIf { it.isNotBlank() }
            browserPrivateSeed = i.getStringExtra("seed_browser_private")?.takeIf { it.isNotBlank() }
            browserPrivateTheme = i.getStringExtra("browser_private_theme")?.takeIf { it.isNotBlank() }
            browserApprovalSeed = i.getStringExtra("seed_browser_approval")?.takeIf { it.isNotBlank() }
            browserApprovalTheme = i.getStringExtra("browser_approval_theme")?.takeIf { it.isNotBlank() }
            if (searchSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            if (pagesSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            if (partsSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            if (billSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            if (screenRouteSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            if (browserPrivateSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            if (browserApprovalSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            CalendarSeed.read(this, i)
            if (CalendarSeed.active) calendarScreen = i.getStringExtra("seed_calendar_screen")?.takeIf { it.isNotBlank() } ?: "tools"
            if (connSeed != null) Prefs.get(this).update { if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true) }
            scannerDest = ScannerBuild.read(this, i)
            i.getStringExtra("seed_messages")?.takeIf { it.isNotBlank() }?.let { mode ->
                messagesChat = app.caboose.messages.MessagesBuild.seed(this, mode, i.getStringExtra("messages_theme"))
                if (mode != "draft") startActivity(Intent(this, app.caboose.messages.MessagesActivity::class.java).putExtra("seed_page", i.getStringExtra("seed_page").orEmpty()))
            }
        }
        // Debug builds only: compact the newest chat as if it were on an 8k model, to exercise the summary path.
        if (BuildConfig.DEBUG && DoorBuild.open(intent) && intent.getBooleanExtra("rh_compact", false)) {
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
                val tempBg = C.bg.toArgb()
                val tempFg = C.text2.toArgb()
                val tempResidue by TempResidue.state.collectAsStateWithLifecycle()
                SideEffect { tempOverlay.setColors(tempBg, tempFg) }
                LaunchedEffect(tempResidue.overlayVisible) { tempOverlay.sync(tempResidue.overlayVisible) }
                LaunchedEffect(tempResidue.recentsHidden) {
                    TempResidue.syncRecentsProtection(this@MainActivity, tempResidue.recentsHidden)
                }
                CopyShareWarningDialog(root = true)
                val chat: ChatVm = viewModel()
                // The questions asked from a folder page, apart from the chat. See docs/design/folder-work.md.
                val exchange: ChatVm = viewModel(key = "exchange")
                val live: LiveVm = viewModel()
                val searchDetailState = remember { mutableStateOf("") }
                val searchSpikeState = remember { mutableStateOf(false) }
                val nav = rememberNavController()
                val back by nav.currentBackStackEntryAsState()
                val route = back?.destination?.route ?: ChatNav.CHATS
                LaunchedEffect(route, settings.onboarded) { if (settings.onboarded) ReportPlace.ofRoute(route)?.let(LastPages::at) }
                val markedChat = remember { mutableStateOf<String?>(null) }
                val recentOpen = remember { mutableStateOf(false) }
                val chatSearchFocus = remember { mutableStateOf(0) }
                LaunchedEffect(markedChat.value) {
                    val id = markedChat.value ?: return@LaunchedEffect
                    delay(10_000)
                    if (markedChat.value == id) markedChat.value = null
                }
                // A talk in an open chat ends where that chat was left. Any other lands on Chats with its row marked.
                val leaveLive: (Boolean, String?) -> Unit = { here, savedChat ->
                    if (here) {
                        if (!nav.popBackStack()) ChatNav.noticeChat(nav)
                    } else {
                        ChatNav.toChatList(nav)
                        markedChat.value = savedChat
                    }
                }
                val imeUp = WindowInsets.isImeVisible
                // Surfaces (share, tiles, notification links) arrive as new intents on the single top activity.
                LaunchedEffect(caps.live) { WidgetSync.setLive(this@MainActivity, caps.live) }
                // Before the setup is done there is nowhere to go.
                LaunchedEffect(settings.onboarded, caps.live) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { if (settings.onboarded) IconMenu.show(this@MainActivity, caps.live) else IconMenu.hide(this@MainActivity) } }
                DisposableEffect(nav) {
                    // During setup there are no screens to go to yet, and the controller would throw.
                    val l = androidx.core.util.Consumer<Intent> { if (it.data?.host == "live") live.about(null); if (nav.currentDestination != null) nav.handleDeepLink(it) }
                    addOnNewIntentListener(l); onDispose { removeOnNewIntentListener(l) }
                }
                // What is shared during setup waits: the chat is the first screen afterwards and takes it.
                LaunchedEffect(Unit) { Handoff.pending.collect { if (it != null && nav.currentDestination != null && nav.currentDestination?.route != ChatNav.CHAT) ChatNav.noticeChat(nav) } }
                LaunchedEffect(live) {
                    launch { live.mic.collect { LiveBus.mic.value = it } }
                    LiveBus.commands.collect { c ->
                        when (c) {
                            LiveCmd.Mute -> live.toggleMute()
                            LiveCmd.End -> {
                                val here = live.into.value != null
                                val savedChat = if (!here && live.savedTurns > 0) live.chat else null
                                live.end()
                                if (nav.currentDestination?.route == "live") leaveLive(here, savedChat)
                            }
                        }
                    }
                }
                BrowserPanelHost()
                SignOutUnsure()
                if (!settings.onboarded) {
                    SetupScreen(app) { }
                } else Box(Modifier.fillMaxSize().background(C.bg).then(if (route == "live") Modifier else Modifier.windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(WindowInsetsSides.Horizontal)))) {
                    val win = rememberWin()
                    val sidebar = win.nav == NavKind.Sidebar
                    val goChat = { ChatNav.goChat(nav) }
                    val goChatsList = { focus: Boolean -> ChatNav.toChatList(nav); if (focus) chatSearchFocus.value += 1 }
                    val goConnectionsRoute = { nav.navigate("settings/connections") { launchSingleTop = true } }
                    val goTools = { goConnectionsRoute() }
                    val backFromChat = { if (!nav.popBackStack()) goChatsList(false); Unit }
                    val noticeChat = { ChatNav.noticeChat(nav) }
                    val talk = { live.about(chat.talkHere()); nav.navigate("live") { launchSingleTop = true } }
                    val goDest = { d: Dest ->
                        when (d) {
                            Dest.Live -> {
                                live.about(null)
                                if (sidebar) { if (route != "live") nav.navigate("live") { launchSingleTop = true } } else ChatNav.toTab(nav, "live")
                            }
                            Dest.Chat -> if (sidebar) { if (route != ChatNav.CHATS) ChatNav.toChatList(nav) } else ChatNav.toChatList(nav)
                            else -> ChatNav.toTab(nav, d.route)
                        }
                    }
                    val page by chat.papers.page.collectAsStateWithLifecycle()
                    val beside = page != null && route == "chat" && DocRules.beside(win)
                    // Over the chat it belongs to that place. Going elsewhere with the keyboard or a notification closes it, a detour does not.
                    var place by remember { mutableStateOf(route) }
                    LaunchedEffect(route) { if (ChatNav.detour(route)) return@LaunchedEffect; if (place != route && (route == "library" || !DocRules.beside(win))) chat.papers.close(); place = route }
                    // Where a document has room beside the chat, opening one leads there from Library too.
                    LaunchedEffect(page != null, DocRules.beside(win)) { if (page != null && route == "library" && DocRules.beside(win)) goChat() }
                    val canAsk = caps.tools && settings.toolOn[DocWrite.NAME] != false && settings.toolPerm[DocWrite.NAME] != "off"
                    val chrome = route != "live" && route != ChatNav.NEW_FOLDER && ((!route.startsWith("settings") && route != SERVER_ROUTE) || sidebar)
                    val newChat = { chat.newChat(); goChat() }
                    val palette = rememberSaveable { mutableStateOf(false) }
                    val listed by rememberUpdatedState(sidebar)
                    val panel = rememberSaveable(saver = PanelState.Saver) { PanelState() }
                    var settingsAt by rememberSaveable { mutableStateOf("") }
                    val goSettings = { at: String -> settingsAt = at; nav.navigate("settings") { launchSingleTop = true } }
                    val goConnections = { target: String -> Links.wanted.value = Place.Connections(target); goConnectionsRoute() }
                    val openSelfHelp = { screen: String ->
                        when {
                            screen.startsWith("server:") -> nav.navigate("server/${screen.removePrefix("server:")}") { launchSingleTop = true }
                            screen == "models" -> goSettings("Models")
                            screen == "search" -> goConnections("search")
                            screen.startsWith("services") -> goConnections("")
                            screen.startsWith("mail:") -> { val id = screen.removePrefix("mail:"); if (id.isNotEmpty()) Links.wanted.value = Place.Mail(id); goConnectionsRoute() }
                            screen == "memory" -> goConnections("mem")
                            screen.startsWith("run:") || screen == "timetable" -> goDest(Dest.Timetable)
                            screen == "phone" -> startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
                            screen == "tools" -> goConnectionsRoute()
                        }
                        Unit
                    }
                    LaunchedEffect(Unit) { ChatNav.holdStart(nav, FolderDesk.start) }
                    LaunchedEffect(Unit) {
                        Links.wanted.filterNotNull().collect { p ->
                            ChatNav.closeStarted(nav, FolderDesk.start.value)
                            when (p) { is Place.Chat -> { Links.wanted.value = null
                                // A question asked from a folder page opens in that page's sheet, as long as the folder is there.
                                val sheet = withContext(Dispatchers.IO) { AppDb.get(this@MainActivity).dao().conversation(p.id)?.folder?.takeIf { it > 0 }?.let { f -> Exchanges.opens(p.id, f, FolderDesk.dao(this@MainActivity).one(f)?.state) } }
                                if (sheet != null) ChatNav.openFolder(nav, sheet.first, sheet.second) else { chat.openSaved(p.id); noticeChat() } }; is Place.Mail -> goConnectionsRoute()
                                is Place.Connections -> goConnectionsRoute()
                                is Place.Skill -> { Links.wanted.value = null; goChat(); if (chat.startWith(p.id, p.name)) nav.navigate("skills") { launchSingleTop = true } }
                                is Place.Folder -> { Links.wanted.value = null; FolderSpot.ticketOf(p.at)?.let { FolderDesk.openTicket.value = p.id to it }; ChatNav.openFolder(nav, p.id, p.at) }
                                is Place.Page -> { Links.wanted.value = null
                                    // Another chat would end an open temporary one, so there only the page comes up.
                                    if (p.chat.isNotBlank() && !chat.temporary.value) { chat.openSaved(p.chat); noticeChat() }
                                    Browser.find(p.task)?.let(Browser::show) }
                                Place.Temporary -> { Links.wanted.value = null; chat.newTemporaryChat(); if (route != ChatNav.CHAT) goChat(); ComposerFocus.wanted.value = true }
                                is Place.Shop -> { Links.wanted.value = null; val f = ShopDesk.shopping(this@MainActivity); if (f != null) { if (p.deal > 0) ShopDesk.dealOpen.value = p.deal; ChatNav.openFolder(nav, f.id) } }
                                is Place.Parcel -> { Links.wanted.value = null; ParcelDesk.open.value = ParcelDesk.Open(p.id, p.code) }
                                is Place.Settings -> { Links.wanted.value = null; goSettings(p.at) }
                                Place.Folders -> { Links.wanted.value = null; nav.navigate("folders") { launchSingleTop = true } }
                                Place.Watches -> { Links.wanted.value = null; WatchDesk.openHub.value = true }
                                is Place.Watch -> { Links.wanted.value = null; WatchDesk.openWatch.value = p.id }
                                // Beside the list of chats the palette finds them; on a phone the search box on Chats does.
                                Place.Search -> if (listed) { Links.wanted.value = null; if (route != ChatNav.CHAT) goChat(); palette.value = true } else { Links.wanted.value = null; goChatsList(true) } }
                        }
                    }
                    LaunchedEffect(Unit) {
                        ShopDesk.returnOrder.filterNotNull().collect { oid ->
                            ShopDesk.returnOrder.value = null
                            val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { FolderDesk.dao(this@MainActivity).one(oid) }
                            if (f != null) { chat.returnDraft(f); goChat() }
                        }
                    }
                    LaunchedEffect(Unit) {
                        FolderDesk.question.filterNotNull().collect { (id, words) ->
                            FolderDesk.question.value = null
                            val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { FolderDesk.dao(this@MainActivity).one(id) }
                            if (f != null) { chat.folderDraft(f, words); goChat() }
                        }
                    }
                    // Its own effect: a collect never returns, so one placed after another collect is never reached.
                    LaunchedEffect(Unit) {
                        GiftDesk.startIdea.filterNotNull().collect { target ->
                            GiftDesk.startIdea.value = null
                            chat.giftIdeas(target); goChat()
                        }
                    }
                    val convId by chat.convId.collectAsStateWithLifecycle()
                    val watchSelfHelp = { parts: List<String>? -> convId?.takeIf { it.isNotBlank() }?.let { SelfHelpTail.watch(this@MainActivity, it, parts ?: SelfHelp.PARTS) } }
                    val actions by remember { ActionsStore.flow(this@MainActivity) }.collectAsStateWithLifecycle(ActionBoard(emptyList(), 0, 0))
                    // Over the chat where there is no room beside it. What is under it is not read out.
                    val over = page?.takeIf { !DocRules.beside(win) && (route == "chat" || route == "library") }
                    Row(Modifier.fillMaxSize().then(if (over != null) Modifier.clearAndSetSemantics {} else Modifier)) {
                    KeyHost(win, route, caps, chat, live, panel, palette, nav, newChat, goChat, goDest) { shortcuts = it }
                    if (chrome && (win.nav == NavKind.Rail || sidebar && beside)) NavRail(route, caps.live, actions.count, actions.overdueCount, goDest)
                    if (chrome && sidebar && !beside) NavSidebar(route, caps.live, convId, actions.count, actions.overdueCount, goDest,
                        onPalette = { palette.value = true }, onNewChat = newChat, onOpen = { id -> chat.open(id); goChat() }, onTrack = if (remember { chat.tracks() }) ({ id -> chat.open(id); goChat(); chat.keepTrack() }) else null, onDelete = { chat.deleteChat(it) }, onNews = { goSettings(News.TITLE) })
                    // The bar carries the gesture inset on a phone. Beside a rail or sidebar nothing does, so the screens get it here.
                    Column(Modifier.weight(1f).fillMaxHeight().semantics { isTraversalGroup = true }.then(if (route != "live" && win.nav != NavKind.Bar) Modifier.navigationBarsPadding() else Modifier)) {
                    if (researchSeed != null) LaunchedEffect(researchSeed) { ResearchSeed.apply(this@MainActivity, researchSeed!!, chat) }
                    selfHelpSeed?.let { seedKind -> LaunchedEffect(seedKind) {
                        SelfHelpBuild.read(this@MainActivity, intent, chat)
                        goChat()
                    } }
                    slashSeed?.let { mode -> LaunchedEffect(mode) {
                        SlashBuild.read(this@MainActivity, intent, chat)
                        goChat()
                    } }
                    weatherSeed?.let { seedKind -> LaunchedEffect(seedKind) { WeatherBuild.read(this@MainActivity, intent, chat); goChat() } }
                    lookupSeed?.let { mode -> LaunchedEffect(mode) {
                        val (_, result) = LookupBuild.apply(this@MainActivity, mode, chat)
                        if (result.contains("folder Trip to Kornmark")) goChat()
                    } }
                    contactsSeed?.let { seedKind -> LaunchedEffect(seedKind) {
                        val id = ContactsBuild.read(this@MainActivity, intent, chat)
                        goChat()
                        if (seedKind == "ask" && id != null) {
                            nav.currentBackStackEntryFlow.first { it.destination.route == ChatNav.CHAT }
                            chat.messages.first { list -> list.any { it.conversationId == id } }
                            androidx.compose.runtime.withFrameNanos { }
                            androidx.compose.runtime.withFrameNanos { }
                            ContactsBuild.ask(this@MainActivity)
                        }
                    } }
                    probeSeed?.let { mode -> LaunchedEffect(mode) { goSettings("Models") } }
                    scannerDest?.let { dest -> LaunchedEffect(dest) {
                        when {
                            dest == "settings" -> goSettings(ScanWords.SECTION)
                            dest == "chat" -> goChat()
                            dest.startsWith("folder:") -> dest.substringAfter(':').toLongOrNull()?.let { ChatNav.openFolder(nav, it) }
                        }
                    } }
                    messagesChat?.let { id -> LaunchedEffect(id) { chat.open(id); goChat() } }
                    pagesSeed?.let { mode -> LaunchedEffect(mode, pagesTheme) {
                        PagesBuild.apply(this@MainActivity, mode, pagesTheme, chat)
                        goChat()
                    } }
                    billSeed?.let { mode -> LaunchedEffect(mode, billTheme) {
                        if (mode == "yours" || mode == "medical" || mode == "join" || mode == "subscriptions" || mode == "subscriptions_turn" || mode == "bills-paid") {
                            val id = BillBuild.yoursFolder(this@MainActivity, billTheme, medical = mode == "medical", join = mode == "join", subs = mode.startsWith("subscriptions"), paidMode = mode == "bills-paid")
                            if (mode == "subscriptions_turn") goDest(Dest.Timetable) else if (id > 0) nav.navigate("folder/$id") { launchSingleTop = true }
                        } else if (mode in setOf("mail", "mail-slow", "mail-where", "statement", "start-mail")) {
                            val id = BillBuild.mailFolder(this@MainActivity, mode, billTheme)
                            if (id > 0) nav.navigate("folder/$id") { launchSingleTop = true }
                        }
                        else if (mode == "folder" || mode == "changed") { val id = BillBuild.folder(this@MainActivity, billTheme, changed = mode == "changed"); if (id > 0) nav.navigate("folder/$id") { launchSingleTop = true } }
                        else { BillBuild.apply(this@MainActivity, mode, billTheme, chat); goChat() }
                    } }
                    partsSeed?.let { mode -> LaunchedEffect(mode, partsTheme) {
                        PartsBuild.apply(this@MainActivity, mode, partsTheme, chat)
                        goChat()
                    } }
                    orderSeed?.let { mode -> LaunchedEffect(mode, orderTheme) {
                        OrderBuild.apply(this@MainActivity, mode, orderTheme, chat)
                        goChat()
                    } }
                    healthSeed?.let { mode -> LaunchedEffect(mode, healthTheme, healthRegion) {
                        val turn = HealthBuild.read(this@MainActivity, intent, chat)
                        when {
                            turn -> goDest(Dest.Timetable)
                            mode == "explain" -> goChat()
                            mode == "lock-settings" -> goSettings(HealthWords.LOCK_SECTION)
                            mode == "locked" -> { androidx.compose.runtime.withFrameNanos { }; nav.navigate(ChatNav.CHATS) { popUpTo(0) { inclusive = true }; launchSingleTop = true } }
                        }
                    } }
                    tripSeed?.let { mode -> LaunchedEffect(mode, tripTheme) {
                        val id = TripBuild.apply(this@MainActivity, mode, tripTheme)
                        if (mode == "terms_chat") { chat.open("seed-terms"); goChat() }
                        else if (id > 0) ChatNav.openFolder(nav, id)
                    } }
                    if (parcelFolder > 0) LaunchedEffect(parcelFolder) { ChatNav.openFolder(nav, parcelFolder) }
                    workSeed?.let { mode -> LaunchedEffect(mode, workTheme) {
                        val (id, at) = WorkBuild.apply(this@MainActivity, mode, workTheme)
                        if (id > 0L) ChatNav.openFolder(nav, id, at)
                    } }
                    tidySeed?.let { mode -> LaunchedEffect(mode, tidyTheme) {
                        val id = TidyBuild.apply(this@MainActivity, mode, tidyTheme)
                        if (id > 0L) ChatNav.openFolder(nav, id)
                    } }
                    pictureSeed?.let { mode -> LaunchedEffect(mode, pictureTheme) {
                        val (id, paper) = PictureBuild.apply(this@MainActivity, mode, pictureTheme)
                        if (id > 0L) {
                            if (paper > 0L) FolderDesk.openPaper.value = paper
                            if (mode == "add" || mode == "add_see") FolderDesk.addPaper.value = id
                            ChatNav.openFolder(nav, id)
                        }
                    } }
                    shopSeed?.let { mode -> LaunchedEffect(mode, shopTheme) {
                        val dest = ShopBuild.apply(this@MainActivity, mode, shopTheme, chat)
                        // Under a Compose UI test the effect resumes where the seed's IO work ended; navigation needs the main thread.
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { when {
                            dest.startsWith("folder:") -> { val id = dest.substringAfter(':').toLongOrNull() ?: 0L; if (id > 0) ChatNav.openFolder(nav, id) }
                            dest == "timetable" -> goDest(Dest.Timetable)
                            dest.startsWith("settings:") -> goSettings(dest.substringAfter(':'))
                            dest == "chat" || dest == "start" -> goChat()
                        } }
                    } }
                    screenRouteSeed?.let { mode -> LaunchedEffect(mode, screenRouteTheme) {
                        ScreenRouteBuild.apply(this@MainActivity, mode, screenRouteTheme, chat)
                        goChat()
                    } }
                    browserPrivateSeed?.let { mode -> LaunchedEffect(mode, browserPrivateTheme) {
                        BrowserPrivateBuild.apply(this@MainActivity, mode, browserPrivateTheme, chat)
                        goChat()
                    } }
                    browserApprovalSeed?.let { mode -> LaunchedEffect(mode, browserApprovalTheme) {
                        BrowserApprovalBuild.apply(this@MainActivity, mode, browserApprovalTheme, chat)
                        goChat()
                    } }
                    searchSeed?.let { mode -> LaunchedEffect(mode, searchTheme, searchDetail) {
                        SearchBuild.apply(this@MainActivity, mode, searchTheme, chat)
                        if (mode == "source") goChat()
                        else {
                            searchDetailState.value = when (mode) {
                                "service" -> searchDetail ?: "brave"
                                "kagi_before", "kagi_signed_in", "kagi_family", "kagi_spike" -> "kagi"
                                else -> ""
                            }
                            searchSpikeState.value = mode == "kagi_spike"
                            Links.wanted.value = Place.Connections("search")
                            goConnectionsRoute()
                        }
                    } }
                    connSeed?.let { seedKind -> LaunchedEffect(seedKind, connScreen) {
                        ConnSeed.apply(this@MainActivity, seedKind, chat)
                        when (connScreen) {
                            "tools" -> goConnectionsRoute()
                            "settings" -> goSettings("")
                            "settings_suggestions" -> goSettings("Suggestions")
                            "chat" -> goChat()
                        }
                    } }
                    calendarScreen?.let { dest -> LaunchedEffect(dest) {
                        when (dest) {
                            "account" -> { Links.wanted.value = Place.Mail(CalendarSeed.accountId); goConnectionsRoute() }
                            "timetable" -> goDest(Dest.Timetable)
                            else -> goConnectionsRoute()
                        }
                    } }
                    CabooseNavHost(nav, startDestination = if (sidebar) ChatNav.CHAT else ChatNav.CHATS, modifier = Modifier.weight(1f)) {
                        composable(ChatNav.CHATS) {
                            Constrained(win) { ChatsScreen(chat, markedId = markedChat.value, focusSearch = chatSearchFocus.value,
                                onOpenChat = { goChat() },
                                onOpenTemporary = { goChat() },
                                onNewChat = newChat,
                                onDocument = { d -> chat.open(d.chat); chat.papers.open(d.chat, d.id); goChat() },
                                onOpenFolder = { fid, at -> ChatNav.openFolder(nav, fid, at) },
                                onOpenTimetable = { goDest(Dest.Timetable) },
                                onOpenMail = { goConnectionsRoute() },
                                onOpenMemory = { nav.navigate("memory") { launchSingleTop = true } },
                                onOpenFiles = { nav.navigate("files") { launchSingleTop = true } },
                                onNews = { goSettings(News.TITLE) },
                                onSettings = { watchSelfHelp(null); goSettings("") }) }
                        }
                        composable(ChatNav.CHAT) { ThreadWithPanel(win, chat, panel, page, canAsk, onModels = { watchSelfHelp(listOf("models")); goSettings("Models") }) { ChatScreen(chat, app, onSkills = { watchSelfHelp(listOf("tools")); nav.navigate("skills") }, onSettings = { watchSelfHelp(null); goSettings("") }, onModels = { watchSelfHelp(listOf("models")); goSettings("Models") }, onConnections = { t -> watchSelfHelp(when { t == "search" -> listOf("search"); t == "mem" -> listOf("memory"); t.startsWith("mail") -> listOf("mail"); else -> SelfHelp.PARTS }); goConnections(t) }, onPage = { id -> watchSelfHelp(listOf("server")); nav.navigate("server/$id") { launchSingleTop = true } }, onTalk = talk, onLibrary = if (win.nav != NavKind.Bar) null else backFromChat, actions = actions, onYourTurn = { watchSelfHelp(listOf("runs")); goDest(Dest.Timetable) }, onSelfHelp = { screen -> watchSelfHelp(SelfHelpTail.partsForScreen(screen)); openSelfHelp(screen) }) } }
                        composable("memory", deepLinks = listOf(navDeepLink { uriPattern = "app://library" })) {
                            Constrained(win) { AboutMePage(onBack = { if (!nav.popBackStack()) goChatsList(false); Unit }, onBackup = { goSettings("Backup") }, onInstructions = { goSettings("Your instructions") }, onChat = { chat.open(it); goChat() }) }
                        }
                        composable("files") {
                            Constrained(win) { FilesPage(chat, onBack = { if (!nav.popBackStack()) goChatsList(false); Unit }, onDocument = { d -> chat.open(d.chat); chat.papers.open(d.chat, d.id); goChat() }, onOpenChat = { goChat() }) }
                        }
                        composable("library") { LaunchedEffect(Unit) { nav.navigate("memory") { popUpTo("library") { inclusive = true }; launchSingleTop = true } } }
                        composable("live", deepLinks = listOf(navDeepLink { uriPattern = "is.roundhouse.caboose://live" })) { LiveScreen(live, look = caps.vision, onService = { nav.navigate("server/$ADD_SERVER") { launchSingleTop = true } }, onEnd = leaveLive) }
                        composable("timetable", deepLinks = listOf(navDeepLink { uriPattern = "is.roundhouse.caboose://timetable" })) {
                            TimetableScreen(
                                app, win, { goSettings("") },
                                onOpenChat = { id -> chat.open(id); goChat() },
                                onOpenAt = { id, msgId -> chat.openAt(Place(id, msgId)); goChat() },
                                onOpenFolder = { fid, at -> ChatNav.openFolder(nav, fid, at) },
                                onOpenMail = { _ -> goConnectionsRoute() },
                                onGoOnRun = { _, conv -> if (conv != null) { chat.goOnRun(conv); goChat() } },
                                onReply = { id -> chat.open(id); goChat(); ComposerFocus.wanted.value = true },
                            )
                        }
                        composable("folder/{id}?at={at}") { e -> val id = e.arguments?.getString("id")?.toLongOrNull() ?: 0; Constrained(win) { key(id) { FolderPage(id, e.arguments?.getString("at").orEmpty(), exchange, app, onExplain = { paper, files -> chat.explainPaper(id, paper, files); goChat() }, onPay = { file, words, said, medical -> chat.payPaper(file, words, said, medical); goChat() }, onOpenFolder = { nav.navigate("folder/$it") }) { nav.popBackStack() } } } }
                        composable("tools") { LaunchedEffect(Unit) { nav.navigate("settings/connections") { popUpTo("tools") { inclusive = true }; launchSingleTop = true } } }
                        composable("settings/connections") { SettingsPanes(win, app, start = "Connections", onBack = { if (!nav.popBackStack()) goChatsList(false); Unit }, onServer = { nav.navigate("server/$it") { launchSingleTop = true } }) }
                        composable("settings/may-do") { SettingsPanes(win, app, start = "What Caboose may do", onBack = { if (!nav.popBackStack()) goChatsList(false); Unit }, onServer = { nav.navigate("server/$it") { launchSingleTop = true } }) }
                        composable("settings/more") { SettingsPanes(win, app, start = "More", onBack = { if (!nav.popBackStack()) goChatsList(false); Unit }, onServer = { nav.navigate("server/$it") { launchSingleTop = true } }) }
                        composable("folders") { Constrained(win) { FoldersPage { if (!nav.popBackStack()) goChatsList(false); Unit } } }
                        composable(ChatNav.NEW_FOLDER) { NewFolderPage() }
                        composable("skills") { Constrained(win) { SkillsScreen(onBack = { nav.popBackStack() }) } }
                        composable("settings") { SettingsPanes(win, app, start = settingsAt, onBack = { nav.popBackStack() }, onServer = { nav.navigate("server/$it") { launchSingleTop = true } }, onConnections = { goConnections("") }); LaunchedEffect(settingsAt) { settingsAt = "" } }
                        composable(SERVER_ROUTE) { e ->
                            val id = e.arguments?.getString("id").orEmpty()
                            val back = { nav.popBackStack(); Unit }
                            // Opened from a chat or Live there are no settings to go back to, so the page takes the place of this one.
                            val open = { to: String -> nav.navigate("server/$to") { popUpTo("settings"); launchSingleTop = true } }
                            val on = { to: String -> nav.navigate("server/$to") { launchSingleTop = true } }
                            Constrained(win) { when { id.startsWith(ADD_SERVER) -> AddServerScreen(app, id, back, open); id.startsWith(SERVICE_PAGE) -> ServiceScreen(app, id.removePrefix(SERVICE_PAGE), back, on); id.startsWith(JOB_PAGE) -> JobScreen(app, id.removePrefix(JOB_PAGE), back, on); else -> ServerScreen(app, id, back, open) } }
                        }
                    }
                    // The row of the chat just left is marked when the list comes back after back or the arrow.
                    var prevRoute by remember { mutableStateOf(route) }
                    val leavingId by chat.convId.collectAsStateWithLifecycle()
                    LaunchedEffect(route, leavingId) {
                        if (prevRoute == ChatNav.CHAT && route == ChatNav.CHATS && leavingId != null) markedChat.value = leavingId
                        prevRoute = route
                    }
                    // Android closed the app behind the browser: the sign-in goes on where it was.
                    LaunchedEffect(Unit) { ModelSignIn.resume(this@MainActivity); if ((ModelSignIn.status.value as? ModelSignIn.Status.Waiting)?.again == true) nav.navigate("server/" + SERVICE_PAGE + ModelService.OpenRouter.id) }
                    LaunchedEffect(Unit) { ChatGptSignIn.resume(this@MainActivity); (ChatGptSignIn.status.value as? ChatGptSignIn.Status.Waiting)?.takeIf { it.again }?.let { nav.navigate("server/" + chatGptPage(it.server)) } }
                    LaunchedEffect(Unit) { if (KagiSignIn.resume(this@MainActivity)) { searchDetailState.value = "kagi"; Links.wanted.value = Place.Connections("search"); goConnectionsRoute() } }
                    LaunchedEffect(caps.live, route) { if (!caps.live && route == "live") { if (!nav.popBackStack()) ChatNav.noticeChat(nav) } }
                    if (chrome && win.nav == NavKind.Bar && !imeUp && Chrome.tabsVisible(route, win.bigFont)) NavBar(route, live = caps.live, timetableCount = actions.count, timetableOverdue = actions.overdueCount, onRecent = { recentOpen.value = true }) { d -> goDest(d) }
                    }
                    }
                    over?.let { p -> Box(Modifier.fillMaxSize().pointerInput(Unit) {}) { Constrained(win) { DocumentOver(chat, p, canAsk, onChat = { if (route != "chat") goChat() }, onModels = { goSettings("Models") }) } } }
                    if (recentOpen.value) RecentChatsSheet(currentId = convId,
                        onDismiss = { recentOpen.value = false },
                        onOpenChat = { id -> chat.open(id); if (route != ChatNav.CHAT) goChat(); recentOpen.value = false },
                        onSearch = { recentOpen.value = false; goChatsList(true) },
                        onAll = { recentOpen.value = false; goChatsList(false) })
                    ShopWatchHost()
                    OrderParcelHost()
                    ParcelHost()
                    WatchPageHost()
                    WatchHost(
                        onOpenChat = { id -> chat.open(id); goChat() },
                        onOpenShop = { Links.wanted.value = Place.Shop() },
                    )
                    GiftCalendarHost()
                    GiftPageHost()
                    ReportHost()
                }
            }
        }
    }
}
