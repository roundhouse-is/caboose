package app.caboose.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.util.Size as Pixels
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.caboose.computer.ComputerPageWords
import app.caboose.computer.ComputerStandIn
import app.caboose.scan.CodeEye
import app.caboose.scan.Grey
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** The grey points of a camera picture. A row can be longer in memory than the picture is wide. */
internal fun greyOf(plane: ByteBuffer, width: Int, height: Int, stride: Int): Grey {
    val out = ByteArray(width * height)
    for (y in 0 until height) { plane.position(y * stride); plane.get(out, y * width, width) }
    return Grey(width, height, out)
}

private fun mayLook(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** The window onto the square. It asks for the camera first when Caboose may not use it, and says so when it cannot. [onCode] gets what every code says that it sees. */
@Composable
fun ComputerCamera(standIn: ComputerStandIn?, onCode: (String) -> Unit) {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(if (standIn != null) !standIn.noCamera else mayLook(ctx)) }
    var refused by rememberSaveable { mutableStateOf(standIn?.noCamera == true) }
    var broken by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        allowed = ok
        // Android does not ask any more after the second no. Then only its settings help.
        refused = !ok && (ctx as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) != true
    }
    // Back from the settings with the permission.
    if (standIn == null) LifecycleResumeEffect(Unit) { allowed = mayLook(ctx); if (allowed) refused = false; onPauseOrDispose { } }
    when {
        !allowed -> CameraPanel(if (refused) ComputerPageWords.CAMERA_OFF else ComputerPageWords.CAMERA_ASK, if (refused) ComputerPageWords.OPEN_SETTINGS else ComputerPageWords.CAMERA_ALLOW) {
            if (refused) openAppSettings(ctx) else ask.launch(Manifest.permission.CAMERA)
        }
        broken -> CameraPanel(ComputerPageWords.CAMERA_BROKEN, ComputerPageWords.TRY_AGAIN) { broken = false }
        else -> Box(Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(1f).clip(CardShape).background(Color(0xFF0C0C0A)).border(2.dp, C.edge, CardShape)) {
            if (standIn != null) StandInPicture(standIn.code) { onCode(standIn.code) } else SquareCamera(onCode) { broken = true }
        }
    }
}

@Composable
private fun CameraPanel(words: String, button: String, onClick: () -> Unit) = Panel(border = C.edge) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(words, style = T.body, color = C.text, modifier = Told)
        PrimaryButton(button, Modifier.fillMaxWidth(), onClick = onClick)
    }
}

/** It binds to the screen, so the camera is let go as soon as the page or the app is left. */
@Composable
private fun SquareCamera(onCode: (String) -> Unit, onFailed: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val found by rememberUpdatedState(onCode)
    val view = remember { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    DisposableEffect(owner) {
        val main = ContextCompat.getMainExecutor(ctx)
        val eye = Executors.newSingleThreadExecutor()
        // A square with a long address needs more points than the size that is taken without asking.
        val sharp = ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Pixels(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
        val look = ImageAnalysis.Builder().setResolutionSelector(sharp).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        look.setAnalyzer(eye) { image ->
            val codes = image.use { p -> CodeEye.find(greyOf(p.planes[0].buffer, p.width, p.height, p.planes[0].rowStride)) }
            if (codes.isNotEmpty()) main.execute { codes.forEach { found(it) } }
        }
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        var left = false
        future.addListener({
            if (left) return@addListener
            try {
                val p = future.get(); provider = p
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, look)
            } catch (_: Exception) { onFailed() }
        }, main)
        onDispose { left = true; look.clearAnalyzer(); provider?.unbind(look); provider?.unbindAll(); eye.shutdown() }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

/** The square as a computer shows it. A tap stands for the camera that has read it. */
@Composable
private fun StandInPicture(code: String, onTap: () -> Unit) {
    val square = remember(code) { CodeEye.draw(code) }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "The square on the computer" }.clickable(onClick = onTap).padding(44.dp)) {
        drawRect(Color.White)
        val step = size.width / square.width
        for (y in 0 until square.height) for (x in 0 until square.width) if (square[x, y]) drawRect(Color.Black, Offset(x * step, y * step), Size(step + 0.5f, step + 0.5f))
    }
}
