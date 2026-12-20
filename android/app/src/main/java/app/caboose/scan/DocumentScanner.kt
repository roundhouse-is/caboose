package app.caboose.scan

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class ScanResult(val pages: List<Uri>, val pdf: Uri? = null)

/** Small boundary over the document scanner UI so callers and tests stay decoupled from Play services. */
interface DocumentScanner {
    fun playServicesReady(ctx: Context): Boolean
    fun moduleAvailable(): Boolean?
    fun warmUp(ctx: Context)
    fun start(
        ctx: Context,
        req: ScanRequest,
        launchSender: (IntentSenderRequest) -> Unit,
        onDirect: (ScanOutcome, ScanResult?) -> Unit,
    )
    fun parse(resultCode: Int, data: Intent?): Pair<ScanOutcome, ScanResult?>
}

object ScannerHub {
    @Volatile var current: DocumentScanner = MlKitDocumentScanner
}

object MlKitDocumentScanner : DocumentScanner {
    private val warmUpStarted = AtomicBoolean(false)
    private val moduleReady = AtomicReference<Boolean?>(null)

    private fun options(req: ScanRequest): GmsDocumentScannerOptions =
        GmsDocumentScannerOptions.Builder()
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .setGalleryImportAllowed(false)
            .setPageLimit(req.pageLimit.coerceAtLeast(1))
            .apply {
                if (req.wantPdf) {
                    setResultFormats(
                        GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                        GmsDocumentScannerOptions.RESULT_FORMAT_PDF,
                    )
                } else {
                    setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                }
            }
            .build()

    override fun playServicesReady(ctx: Context): Boolean = runCatching {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx.applicationContext) == ConnectionResult.SUCCESS
    }.getOrDefault(false)

    override fun moduleAvailable(): Boolean? = moduleReady.get()

    override fun warmUp(ctx: Context) {
        val app = ctx.applicationContext
        val ready = playServicesReady(app)
        if (!ScanPlan.shouldWarmUp(settingOn = true, playServicesReady = ready, started = warmUpStarted.get())) return
        if (!warmUpStarted.compareAndSet(false, true)) return
        runCatching {
            val api = GmsDocumentScanning.getClient(options(ScanRequest(pageLimit = 1, wantPdf = true)))
            val client = ModuleInstall.getClient(app)
            client.areModulesAvailable(api)
                .addOnSuccessListener { res ->
                    if (res.areModulesAvailable()) {
                        moduleReady.set(true)
                        return@addOnSuccessListener
                    }
                    moduleReady.set(false)
                    lateinit var listener: InstallStatusListener
                    listener = InstallStatusListener { update ->
                        when (update.installState) {
                            InstallState.STATE_COMPLETED -> {
                                moduleReady.set(true)
                                runCatching { client.unregisterListener(listener) }
                            }
                            InstallState.STATE_FAILED,
                            InstallState.STATE_CANCELED,
                            -> runCatching { client.unregisterListener(listener) }
                            else -> Unit
                        }
                    }
                    val req = ModuleInstallRequest.newBuilder()
                        .addApi(api)
                        .setListener(listener)
                        .build()
                    client.installModules(req)
                        .addOnSuccessListener { response ->
                            if (response.areModulesAlreadyInstalled()) {
                                moduleReady.set(true)
                                runCatching { client.unregisterListener(listener) }
                            }
                        }
                        .addOnFailureListener {
                            runCatching { client.unregisterListener(listener) }
                        }
                }
                .addOnFailureListener {
                    // Leave moduleReady null so a later scan attempt can still ask Play services directly.
                    warmUpStarted.set(false)
                }
        }.onFailure {
            warmUpStarted.set(false)
        }
    }

    override fun start(
        ctx: Context,
        req: ScanRequest,
        launchSender: (IntentSenderRequest) -> Unit,
        onDirect: (ScanOutcome, ScanResult?) -> Unit,
    ) {
        val path = ScanPlan.choose(
            settingOn = true,
            playServicesReady = playServicesReady(ctx),
            moduleAvailable = moduleAvailable(),
        )
        if (path == ScanPath.PlainCamera) {
            onDirect(ScanOutcome.Fallback, null)
            return
        }
        val activity = ctx.findActivity()
        if (activity == null) {
            onDirect(ScanOutcome.Fallback, null)
            return
        }
        try {
            val client = GmsDocumentScanning.getClient(options(req))
            client.getStartScanIntent(activity)
                .addOnSuccessListener(activity) { sender ->
                    try {
                        launchSender(IntentSenderRequest.Builder(sender).build())
                    } catch (_: Exception) {
                        onDirect(ScanOutcome.Fallback, null)
                    }
                }
                .addOnFailureListener(activity) {
                    onDirect(ScanOutcome.Fallback, null)
                }
        } catch (_: Exception) {
            onDirect(ScanOutcome.Fallback, null)
        }
    }

    override fun parse(resultCode: Int, data: Intent?): Pair<ScanOutcome, ScanResult?> {
        val status = when (resultCode) {
            Activity.RESULT_CANCELED -> LaunchResult.Cancelled
            Activity.RESULT_OK -> if (data != null) LaunchResult.Ok else LaunchResult.Error
            else -> LaunchResult.Error
        }
        if (status != LaunchResult.Ok) return ScanPlan.outcome(status, 0, false) to null
        val parsed = runCatching { GmsDocumentScanningResult.fromActivityResultIntent(data) }.getOrNull()
        val pages = parsed?.pages?.map { it.imageUri }.orEmpty()
        val pdf = parsed?.pdf?.uri
        val outcome = ScanPlan.outcome(LaunchResult.Ok, pages.size, hasPdf = pdf != null)
        return outcome to if (outcome == ScanOutcome.Delivered) ScanResult(pages, pdf) else null
    }
}

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Pre-installs the Google scanner module in the background when enabled; never touches ML Kit when off. */
@Composable
fun WarmUpScanner() {
    val ctx = LocalContext.current
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    LaunchedEffect(settings.googleScanner) {
        if (ScanPlan.shouldCheckPlayServices(settings.googleScanner)) {
            val scanner = ScannerHub.current
            if (scanner.playServicesReady(ctx)) scanner.warmUp(ctx)
        }
    }
}

/**
 * Returns a launcher that invokes the document scanner when enabled and available,
 * or calls [onFallback] immediately for the plain camera. Off makes no ML Kit call.
 */
@Composable
fun rememberPaperScanner(
    onDelivered: (ScanResult) -> Unit,
    onFallback: () -> Unit,
): (ScanRequest) -> Unit {
    val ctx = LocalContext.current
    val deliveredNow by rememberUpdatedState(onDelivered)
    val fallbackNow by rememberUpdatedState(onFallback)
    WarmUpScanner()
    val senderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { ar ->
        val (outcome, res) = ScannerHub.current.parse(ar.resultCode, ar.data)
        when (outcome) {
            ScanOutcome.Delivered -> if (res != null) deliveredNow(res) else fallbackNow()
            ScanOutcome.Cancelled -> Unit
            ScanOutcome.Fallback -> fallbackNow()
        }
    }
    return { req ->
        if (!ScanPlan.shouldCheckPlayServices(Prefs.get(ctx).value.googleScanner)) {
            fallbackNow()
        } else {
            ScannerHub.current.start(
                ctx = ctx,
                req = req,
                launchSender = { request ->
                    try {
                        senderLauncher.launch(request)
                    } catch (_: Exception) {
                        fallbackNow()
                    }
                },
                onDirect = { outcome, res ->
                    when (outcome) {
                        ScanOutcome.Delivered -> if (res != null) deliveredNow(res) else fallbackNow()
                        ScanOutcome.Cancelled -> Unit
                        ScanOutcome.Fallback -> fallbackNow()
                    }
                },
            )
        }
    }
}
