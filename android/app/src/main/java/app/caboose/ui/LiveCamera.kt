package app.caboose.ui

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.caboose.vision.FrameEncoder
import app.caboose.vision.FrameGrabber
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume


/**
 * The live preview and the shutter. It binds to the screen's lifecycle, so the camera is released as soon as
 * the app stops. [onGrabber] is called with the shutter while the camera is open and with null when it closes.
 */
@Composable
fun LiveCamera(front: Boolean, modifier: Modifier = Modifier, onGrabber: (FrameGrabber?) -> Unit, onFailed: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    DisposableEffect(front, owner) {
        val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            try {
                val p = future.get(); provider = p
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                p.unbindAll()
                p.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                onGrabber { grab(ctx, capture)?.let { (jpeg, rot) -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { FrameEncoder.encode(jpeg, rot) } } }
            } catch (e: Exception) { onGrabber(null); onFailed() }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { onGrabber(null); provider?.unbindAll() }
    }
    AndroidView({ view }, modifier.fillMaxSize())
}

private suspend fun grab(ctx: Context, capture: ImageCapture): Pair<ByteArray, Int>? = suspendCancellableCoroutine { k ->
    capture.takePicture(ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageCapturedCallback() {
        override fun onCaptureSuccess(image: ImageProxy) {
            // The JPEG plane is read once and the proxy closed at once; only the re-encoded frame survives.
            val got = try { val b = image.planes[0].buffer; ByteArray(b.remaining()).also { b.get(it) } to image.imageInfo.rotationDegrees } finally { image.close() }
            k.resume(got)
        }
        override fun onError(e: ImageCaptureException) { k.resume(null) }
    })
}
