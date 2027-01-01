package app.caboose.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.RhModel
import app.caboose.scan.DocumentScanner
import app.caboose.scan.MlKitDocumentScanner
import app.caboose.scan.ScanOutcome
import app.caboose.scan.ScanRequest
import app.caboose.scan.ScanResult
import app.caboose.scan.ScannerHub
import app.caboose.share.forgetProviderPaths
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** Tapping Camera in Chat's AddSheet opens the plain camera even when Google's document scanner is on. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h1800dp")
class ChatCameraTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(app)
    private val store = ViewModelStore()
    private var savedPrefs: Settings? = null
    private var savedCatalog: SavedList? = null
    private lateinit var scanner: RecordingScanner
    private val launched = mutableListOf<ActivityResultContract<*, *>>()

    private class RecordingScanner : DocumentScanner {
        val startCalls = AtomicInteger(0)
        override fun playServicesReady(ctx: Context): Boolean = true
        override fun moduleAvailable(): Boolean? = true
        override fun warmUp(ctx: Context) = Unit
        override fun start(
            ctx: Context,
            req: ScanRequest,
            launchSender: (IntentSenderRequest) -> Unit,
            onDirect: (ScanOutcome, ScanResult?) -> Unit,
        ) {
            startCalls.incrementAndGet()
            onDirect(ScanOutcome.Cancelled, null)
        }
        override fun parse(resultCode: Int, data: Intent?): Pair<ScanOutcome, ScanResult?> = ScanOutcome.Cancelled to null
    }

    private val registryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                launched += contract
            }
        }
    }

    @Before fun setUp() {
        forgetProviderPaths()
        savedPrefs = prefs.value
        savedCatalog = Catalog.lists.value[ModelServer.FIRST]
        launched.clear()
        scanner = RecordingScanner()
        ScannerHub.current = scanner
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        prefs.update {
            it.copy(
                servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1", "Test")),
                googleScanner = true,
                onboarded = true,
            )
        }
        Catalog.put(
            ModelServer.FIRST,
            SavedList(
                models = listOf(RhModel("chat", "text", "chat", alias = true, vision = true)),
                roundhouse = false,
                url = "http://127.0.0.1:1",
            ),
            keep = false,
        )
    }

    @After fun tearDown() {
        store.end()
        GatewayLink.forget(ModelServer.FIRST)
        forgetProviderPaths()
        ScannerHub.current = MlKitDocumentScanner
        savedPrefs?.let { old -> prefs.update { old } }
        savedPrefs = null
        val prev = savedCatalog
        if (prev != null) Catalog.put(ModelServer.FIRST, prev, keep = false)
        else Catalog.forget(ModelServer.FIRST)
        savedCatalog = null
    }

    @Test fun addSheetCameraUsesPlainCameraWhenScannerEnabled() {
        lateinit var appVm: AppVm
        lateinit var chatVm: ChatVm
        rule.runOnUiThread {
            val provider = ViewModelProvider(
                store,
                viewModelFactory {
                    initializer { AppVm(app) }
                    initializer { ChatVm(app, SavedStateHandle()) }
                },
            )
            appVm = provider[AppVm::class.java]
            chatVm = provider[ChatVm::class.java]
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                CabooseTheme("light") {
                    ChatScreen(chatVm, appVm, onLibrary = {})
                }
            }
        }
        rule.onNodeWithContentDescription("Add").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Camera").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Camera").performClick()
        rule.waitForIdle()
        assertEquals(0, scanner.startCalls.get())
        assertTrue(launched.any { it is ActivityResultContracts.TakePicture })
    }
}
